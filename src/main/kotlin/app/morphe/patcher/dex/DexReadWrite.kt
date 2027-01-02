/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import app.morphe.patcher.TaskProgress
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.FileUtils.safelyMoveTo
import app.morphe.patcher.util.mapInParallel
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.VersionMap
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.dexbacked.DexBackedMethodImplementation
import com.android.tools.smali.dexlib2.dexbacked.raw.HeaderItem
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.DexFile
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.logging.Logger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.min

/**
 * The result of reading a multidex file, containing both the merged [DexFile] view
 * and the names of each individual DEX entry within the container.
 *
 * Holds the underlying memory mappings of the extracted DEX files. Call [close] to
 * deterministically release them once the [dexFile] view is no longer needed; on
 * Windows this releases the locks that would otherwise prevent the extracted files
 * from being rewritten, renamed, or deleted.
 *
 * @param dexFile A merged [DexFile] containing all classes from all DEX entries.
 * @param entryClassCounts Maps each DEX entry name to the number of classes it contains.
 * @param mappedFiles The DEX files in the APK, already mapped into memory (classes.dex, classes2.dex, etc.).
 */
internal class MultidexReadResult(
    dexFile: DexFile,
    val entryClassCounts: Map<String, Int>,
    val mappedFiles: List<MappedFile>
) : Closeable {
    private var dexFileOrNull: DexFile? = dexFile

    val dexFile get() = checkNotNull(dexFileOrNull) { "The classes were released" }

    /**
     * Frees [dexFile], which holds a set of every class, once it is no longer needed.
     */
    fun releaseClasses() {
        dexFileOrNull = null
    }

    override fun close() {
        mappedFiles.forEach { it.close() }
    }
}

internal object DexReadWrite {
    private const val MIN_CLASSES_PER_SEGMENT = 250
    private const val MAX_THREADS = 4

    /** What writing a method costs besides its code, in code units. */
    private const val METHOD_WRITING_COST = 30
    private val DESUGAR_NAMESPACES = setOf(
        "Lj$/",
        $$"L$r8$"
    )

    /**
     * DEX versions that [writeDexCopy] copies. Version 41 can be a container of multiple DEX files.
     */
    private const val MIN_COPIED_DEX_VERSION = 35
    private const val MAX_COPIED_DEX_VERSION = 40

    /**
     * The first DEX version with call sites and method handles.
     */
    private const val METHOD_HANDLES_DEX_VERSION = 38

    /**
     * Reads a multidex file and returns a [MultidexReadResult] containing a merged [DexFile]
     * with all classes and the names of each DEX entry within the container.
     *
     * The DEX files are read in parallel. They are held on the heap as [MemoryDexFile]s if [inMemory]
     * and they fit, see [fitsInMemory], and otherwise extracted to [outputDir] and mapped from there.
     *
     * @param inputFile The multidex file to read.
     * @param outputDir The directory the DEX files are extracted to, or would be if they were not held in memory.
     * @param inMemory Whether the DEX files may be held in memory.
     * @param logger An optional logger to log the loading process.
     *
     * @return A [MultidexReadResult] with the merged DexFile and entry names.
     */
    internal fun readMultidexFileFromZip(
        inputFile: File,
        outputDir: File,
        inMemory: Boolean = false,
        logger: Logger? = null
    ): MultidexReadResult {
        require(inputFile.exists()) { "input file does not exist: $inputFile" }

        val mappedFiles = readDexEntries(inputFile, outputDir, inMemory)
        logger?.info("Loaded multidex file: $inputFile with ${mappedFiles.size} dex files")

        val memoryMappedDexFiles = mappedFiles.map { mappedFile ->
            CachingDexBackedDexFile(null, mappedFile.buffer)
        }
        val entryNames = mappedFiles.map { mappedFile -> mappedFile.originalFile.name }

        val entryClassCounts = entryNames.zip(memoryMappedDexFiles).associate { (name, dex) ->
            name to dex.classes.size
        }

        val opcodes = memoryMappedDexFiles.maxByOrNull { it.opcodes.api }?.opcodes
            ?: throw PatchException("APK contains no DEX files to patch")

        // The set needs the type of every class. The DEX files keep the types they decoded, so they are read
        // on all cores first.
        val classes = memoryMappedDexFiles.mapInParallel { dex -> dex.classes.toList().onEach { it.type } }
        val mergedClasses = classes.flatMapTo(LinkedHashSet(2 * classes.sumOf { it.size })) { it }

        val mergedDexFile = object : DexFile {
            override fun getClasses(): Set<ClassDef> {
                return mergedClasses
            }

            override fun getOpcodes(): Opcodes {
                return opcodes
            }
        }

        return MultidexReadResult(mergedDexFile, entryClassCounts, mappedFiles)
    }

    /**
     * Whether DEX files of [totalSize] bytes are held on the heap while they are patched, rather than
     * extracted to files: when they take at most a quarter of the largest heap the VM may use. A file is
     * written to storage and read back at least once more, and DEX files are read faster from the heap.
     */
    internal fun fitsInMemory(totalSize: Long) = totalSize * 4 <= Runtime.getRuntime().maxMemory()

    /**
     * The DEX files of [apkFile], held on the heap if [inMemory] and they fit, see [fitsInMemory], and
     * otherwise extracted to [outputDir] and mapped from there.
     */
    private fun readDexEntries(apkFile: File, outputDir: File, inMemory: Boolean): List<MappedFile> =
        (if (inMemory) readDexEntriesIntoMemory(apkFile, outputDir) else null)
            ?: extractDexEntries(apkFile, outputDir).map { file -> MappedFile.mapReadWrite(file) }

    /**
     * Reads the raw DEX entries of an APK onto the heap, in the order of the archive, as
     * [extractDexEntries] extracts them.
     *
     * @param apkFile The APK file to read from.
     * @param outputDir The directory the DEX files would be extracted to, which their [MemoryDexFile.originalFile]s are in.
     * @return The DEX files, or null if they do not fit, see [fitsInMemory].
     */
    private fun readDexEntriesIntoMemory(apkFile: File, outputDir: File): List<MemoryDexFile>? =
        ZipFile(apkFile).use { zip ->
            val entries = zip.dexEntries(outputDir)
            if (entries.any { (entry, _) -> entry.size !in 0..Int.MAX_VALUE }) return@use null
            if (!fitsInMemory(entries.sumOf { (entry, _) -> entry.size })) return@use null

            entries.readInParallel(zip) { entry, file, input ->
                MemoryDexFile(file, input.readFully(entry.size.toInt(), entry.name))
            }
        }

    /**
     * Extracts raw DEX entries from an APK/ZIP file directly to an output directory, in parallel.
     * This reads from the zip without dexlib2 parsing, so the output files are
     * byte-identical to the original DEX data in the APK.
     *
     * @param apkFile The APK file to extract from.
     * @param outputDir The directory to write the extracted DEX files to.
     * @return The extracted files, in the order of the archive.
     */
    internal fun extractDexEntries(apkFile: File, outputDir: File): List<File> {
        outputDir.mkdirs()
        return ZipFile(apkFile).use { zip ->
            zip.dexEntries(outputDir).readInParallel(zip) { _, file, input ->
                file.absoluteFile.parentFile?.mkdirs()
                file.outputStream().use { output -> input.copyTo(output, bufferSize = 256 * 1024) }
                file
            }
        }
    }

    /**
     * The DEX entries of the archive, in its order, each with the file it is extracted to in [outputDir].
     *
     * @throws SecurityException If an entry was extracted outside [outputDir].
     */
    private fun ZipFile.dexEntries(outputDir: File): List<Pair<ZipEntry, File>> =
        entries().asSequence()
            .filter { entry -> entry.name.startsWith("classes") && entry.name.endsWith(".dex") }
            .map { entry ->
                // An entry such as classes/../../x.dex would otherwise be written outside outputDir
                val file = outputDir.resolve(entry.name).normalize()
                if (!file.toPath().startsWith(outputDir.toPath().normalize())) {
                    throw SecurityException("DEX entry escapes the output directory: ${entry.name}")
                }
                entry to file
            }
            .toList()

    /**
     * Reads every entry in a task of its own, the largest first, and returns the results in the order
     * of the entries. A [ZipFile] can be read from several threads at a time.
     */
    private fun <T> List<Pair<ZipEntry, File>>.readInParallel(
        zip: ZipFile,
        read: (ZipEntry, File, InputStream) -> T
    ): List<T> {
        val largestFirst = indices.sortedByDescending { index -> this[index].first.size }
        val results = largestFirst.mapInParallel { index ->
            val (entry, file) = this[index]
            zip.getInputStream(entry).use { input -> read(entry, file, input) }
        }
        val byIndex = MutableList<T?>(size) { null }
        largestFirst.forEachIndexed { i, index -> byIndex[index] = results[i] }
        @Suppress("UNCHECKED_CAST")
        return byIndex as List<T>
    }

    /** Reads exactly [size] bytes, the whole of the entry [name]. */
    private fun InputStream.readFully(size: Int, name: String): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = read(bytes, offset, size - offset)
            if (count < 0) throw IOException("DEX entry $name ends after $offset of $size bytes")
            offset += count
        }
        if (read() != -1) throw IOException("DEX entry $name is longer than its $size bytes")
        return bytes
    }

    /**
     * Reads a dex file from an [InputStream] and returns a [DexFile] containing all classes from the dex file.
     *
     * The file is read onto the heap rather than mapped as [readMultidexFileFromZip] can, because:
     * - An extension is a resource of the patches, a stream inflated from their archive, and mapping it
     *   would first take writing it to a file and reading it back.
     * - The returned file keeps its [CachingDexBackedDexFile.bytes], which [writeDexCopy] copies the
     *   unchanged classes of an extension from. The classes of a mapped file are written by a [DexPool]
     *   instead, which takes longer.
     * - Extensions are small, a few MiB at most, next to the DEX files of an app.
     *
     * @param inputStream The [InputStream] to read the dex file from.
     *
     * @return A [DexFile] containing all classes from the dex file.
     */
    internal fun readDexStream(inputStream: InputStream): DexFile {
        // This doesn't handle ODEX/OAT files, but we don't need to handle those for our use case, so it's fine.
        // Normally DexFileFactory would take care of this, but it doesn't support reading from streams, so we have to do it ourselves.
        return CachingDexBackedDexFile(null, inputStream.readBytes())
    }

    /**
     * An original DEX file that [repackOriginalDex] rebuilt.
     *
     * @param strippedCount The number of class definitions left out.
     * @param contents The written DEX file, or null if no class was left and nothing was written.
     */
    internal class RepackedDex(val strippedCount: Int, val contents: ByteBuffer?)

    /**
     * Rebuilds an original DEX only if it contains an explicitly deleted class.
     * Modified classes are still written to new DEX files by the caller.
     * Returns null if no deleted class belongs to this DEX or it is an entry of a DEX container.
     * An entirely emptied DEX is not written.
     * If repacking fails, any partial [outputFile] is deleted before the exception is rethrown.
     */
    internal fun repackOriginalDex(
        mappedFile: MappedFile,
        deletedClasses: Set<String>,
        descriptorsToStrip: Set<String>,
        outputFile: File,
        progress: TaskProgress
    ): RepackedDex? {
        val dex = CachingDexBackedDexFile(null, mappedFile.buffer)
        val classes = dex.classes
        if (classes.none { it.type in deletedClasses }) return null
        // A single DexBackedDexFile view cannot rebuild the other entries of a DEX container,
        // so the caller strips it in place instead.
        if (!dex.isDexContainerLastEntry) return null

        val keptClasses = classes.filter { it.type !in descriptorsToStrip }
        val strippedCount = classes.size - keptClasses.size
        if (keptClasses.isEmpty()) return RepackedDex(strippedCount, null)

        val pool = DexPool(dex.opcodes)
        progress.expand(keptClasses.size.toLong())
        var interned = 0
        try {
            keptClasses.forEach { classDef ->
                pool.internClass(classDef)
                interned++
                progress.advance()
            }
            check(!pool.hasOverflowed()) { "Repacking ${mappedFile.originalFile.name} exceeded DEX index limits" }
            // Written in memory, so the caller can use the contents without reading the file back.
            // Sized for the original, so the buffer rarely has to grow.
            val store = MemoryDataStore(mappedFile.buffer.capacity())
            pool.writeTo(store)
            outputFile.outputStream().use { it.write(store.buffer, 0, store.size) }
            return RepackedDex(strippedCount, ByteBuffer.wrap(store.buffer, 0, store.size).slice())
        } catch (ex: Exception) {
            // The caller strips this DEX in place instead, so count the classes not interned as done.
            progress.advance((keptClasses.size - interned).toLong())
            outputFile.delete()
            throw ex
        }
    }

    /**
     * Writes a copy of a DEX file that has only some of its classes, instead of writing
     * the classes with a [DexPool].
     *
     * If the DEX version of the file is newer than the version a [DexPool] writes for [opcodes],
     * the copy has the version of the [DexPool], so the classes run on the same Android versions.
     * This requires the file to use no instructions and items the older version does not support.
     *
     * @param dexBytes The contents of the DEX file.
     * @param classTypes The types of all classes of the DEX file.
     * @param keptClasses The classes of the DEX file to keep.
     * @param opcodes The opcodes a [DexPool] writes the other classes with.
     * @param outputFile The file to write the copy to.
     * @return False if the copy cannot have the DEX version of the [DexPool], and nothing was written.
     */
    internal fun writeDexCopy(
        dexBytes: ByteArray,
        classTypes: Collection<String>,
        keptClasses: Collection<ClassDef>,
        opcodes: Opcodes,
        outputFile: File
    ): Boolean {
        // Newer versions can be a container of multiple DEX files.
        val dexVersion = HeaderItem.getVersion(dexBytes, 0)
        if (dexVersion !in MIN_COPIED_DEX_VERSION..MAX_COPIED_DEX_VERSION) return false

        val pooledDexVersion = VersionMap.mapApiToDexVersion(opcodes.api)
        if (pooledDexVersion == VersionMap.NO_VERSION) return false

        val lowerDexVersion = dexVersion > pooledDexVersion
        if (lowerDexVersion && !canLowerDexVersion(dexBytes, keptClasses, opcodes, pooledDexVersion)) return false

        val buffer = ByteBuffer.wrap(dexBytes.copyOf())
        val keptTypes = keptClasses.mapTo(HashSet()) { it.type }
        DexStripper.strip(buffer, classTypes.filterTo(HashSet()) { it !in keptTypes })
        if (lowerDexVersion) DexStripper.setDexVersion(buffer, pooledDexVersion)

        outputFile.writeBytes(buffer.array())
        return true
    }

    /**
     * If the DEX file and its kept classes use only items and instructions of [dexVersion] and [opcodes].
     */
    private fun canLowerDexVersion(
        dexBytes: ByteArray,
        keptClasses: Collection<ClassDef>,
        opcodes: Opcodes,
        dexVersion: Int
    ): Boolean {
        if (dexVersion < METHOD_HANDLES_DEX_VERSION) {
            val dexFile = DexBackedDexFile(null, ByteBuffer.wrap(dexBytes))
            if (dexFile.callSiteSection.isNotEmpty() || dexFile.methodHandleSection.isNotEmpty()) return false
        }

        return keptClasses.parallelStream().allMatch { classDef ->
            classDef.methods.all { method ->
                when (val implementation = method.implementation) {
                    null -> true
                    is CachingDexBackedDexFile.MethodImplementation -> hasOnlyOpcodesOf(implementation, opcodes)
                    else -> implementation.instructions.all { instruction ->
                        opcodes.getOpcodeValue(instruction.opcode) != null
                    }
                }
            }
        }
    }

    /**
     * If every instruction of a dex backed method has an opcode of [opcodes], read without creating the
     * instructions. An unknown opcode counts as the nop a dex backed instruction reads it as.
     */
    private fun hasOnlyOpcodesOf(implementation: CachingDexBackedDexFile.MethodImplementation, opcodes: Opcodes): Boolean {
        implementation.forEachInstruction { opcode, _ ->
            if (opcodes.getOpcodeValue(opcode ?: Opcode.NOP) == null) return false
            true
        }
        return true
    }

    /**
     * Writes a [DexFile] to the specified output directory.
     * The dex file will be split into multiple dex files if it exceeds the dex size limit.
     * @param outputDir The directory to write the multidex file to.
     * @param classDefs The class definitions to write. This collection will be cleared after splitting into segments.
     * @param opcodes The [Opcodes] to use for the dex files.
     * @param maxThreads The maximum number of threads to use for writing the dex files.
     * @param progress Counts the classes as they are written, after adding them to its total.
     *
     * @return A list of [File]s representing the written dex files.
     */
    internal fun writeMultiDexFile(
        outputDir: File,
        classDefs: MutableCollection<ClassDef>,
        opcodes: Opcodes,
        maxThreads: Int = -1,
        logger: Logger? = null,
        progress: TaskProgress? = null
    ): List<File> {
        require(!outputDir.exists() || outputDir.isDirectory) { "Output path must be a directory: $outputDir" }

        if (outputDir.exists()) {
            outputDir.deleteRecursively()
        }
        outputDir.mkdirs()

        val availableProcessors = Runtime.getRuntime().availableProcessors()
        val actualMaxThreads = if (maxThreads < 1) {
            min(availableProcessors, MAX_THREADS)
        } else {
            min(min(maxThreads, MAX_THREADS), availableProcessors)
        }

        val numClasses = classDefs.size
        progress?.expand(numClasses.toLong())

        val numSegments = max(1, min(actualMaxThreads, numClasses / MIN_CLASSES_PER_SEGMENT))

        // Split into independent mutable lists and clear the original collection to reduce memory usage.
        val segments = splitIntoMutableSegments(classDefs, numSegments)
        classDefs.clear()

        if (numSegments == 1) {
            logger?.info("Processing $numClasses classes (single threaded mode)")
        } else {
            logger?.info("Processing $numClasses classes in parallel (${actualMaxThreads} threads)")
        }
        val segmentResults = segments.withIndex().toList().mapInParallel { (segmentIndex, classQueue) ->
            processSegment(classQueue, opcodes, outputDir, segmentIndex, progress)
        }

        // Rename temp files to final dex files
        val dexFiles = mutableListOf<File>()
        for (tempFiles in segmentResults) {
            for (tempFile in tempFiles) {
                val fileName = if (dexFiles.isEmpty()) "classes.dex" else "classes${dexFiles.size + 1}.dex"
                val finalFile = outputDir.resolve(fileName)
                tempFile.safelyMoveTo(finalFile)
                dexFiles.add(finalFile)
            }
        }

        logger?.info("Wrote ${dexFiles.size} dex files to $outputDir")
        return dexFiles
    }

    /**
     * Splits a collection into [numSegments] independent mutable lists that take about equally long to write.
     * Unlike [List.subList], the returned lists do not share backing storage with each other
     * or the source collection, so they can be independently cleared to free memory.
     */
    private fun splitIntoMutableSegments(collection: Collection<ClassDef>, numSegments: Int): List<ArrayDeque<ClassDef>> {
        var requestedSegments = if (numSegments <= 1) {
            1
        } else {
            numSegments
        }
        val segments = mutableListOf<ArrayDeque<ClassDef>>()

        // Separate out any j$ classes into their own DEX files, because d8/r8 will reject the DEX files otherwise.
        val desugarClassDefs: List<ClassDef> = collection.filter { isDesugarLib(it) }
        if (desugarClassDefs.isNotEmpty()) {
            segments.add(ArrayDeque(desugarClassDefs))
            if (requestedSegments > 1) {
                requestedSegments--
            }
        }

        val list = collection.filter { !isDesugarLib(it) }
        // The cost of the classes up to and including each class. A segment ends where its share of the total does.
        var totalCost = 0L
        val costs = list.mapInParallel { it.writingCost() }.map { cost -> totalCost += cost; totalCost }
        var offset = 0

        for (i in 1..requestedSegments) {
            var end = offset
            while (end < list.size && costs[end] <= totalCost * i / requestedSegments) end++
            // Empty only if a single class costs as much as a segment.
            if (end > offset) segments.add(ArrayDeque(list.subList(offset, end)))
            offset = end
        }

        return segments
    }

    /**
     * How long writing a class takes compared to other classes, which depends on its code more than on anything
     * else. Changed classes are often much larger than the classes patches add.
     */
    private fun ClassDef.writingCost(): Long {
        var cost = 0L
        ((this as? MutableClass)?.forWriting() ?: this).methods.forEach { method ->
            cost += METHOD_WRITING_COST
            when (val implementation = method.implementation) {
                null -> {}
                is DexBackedMethodImplementation -> cost += implementation.instructionsSize
                // Most instructions have two code units.
                else -> cost += 2 * implementation.instructions.count()
            }
        }
        return cost
    }

    /**
     * Processes a segment of classes: fills one or more [DexPool]s and writes each to a temp file.
     * Returns the list of temp files in the order they were produced.
     */
    private fun processSegment(
        classQueue: ArrayDeque<ClassDef>,
        opcodes: Opcodes,
        outputDir: File,
        segmentIndex: Int,
        progress: TaskProgress?
    ): List<File> {
        val tempFiles = mutableListOf<File>()
        var currentDexPool = DexPool(opcodes)

        while (classQueue.isNotEmpty()) {
            val classDef = classQueue.first()

            currentDexPool.mark()
            currentDexPool.internClass((classDef as? MutableClass)?.forWriting() ?: classDef)
            if (currentDexPool.hasOverflowed()) {
                currentDexPool.reset()
                tempFiles.add(writeDexPoolToTemp(currentDexPool, outputDir, segmentIndex, tempFiles.size))
                currentDexPool = DexPool(opcodes)
            } else {
                classQueue.removeFirst()
                progress?.advance()
            }
        }

        tempFiles.add(writeDexPoolToTemp(currentDexPool, outputDir, segmentIndex, tempFiles.size))
        return tempFiles
    }

    /**
     * Writes a [DexPool] to a temporary file within the output directory.
     * The temp file is named using the segment and pool indices to avoid collisions.
     */
    private fun writeDexPoolToTemp(dexPool: DexPool, outputDir: File, segmentIndex: Int, poolIndex: Int): File {
        val tempFile = outputDir.resolve(".tmp_seg${segmentIndex}_${poolIndex}.dex")
        dexPool.writeTo(FileDataStore(tempFile))
        return tempFile
    }

    internal fun isDesugarLib(classDef: ClassDef): Boolean {
        return DESUGAR_NAMESPACES.any { classDef.type.startsWith(it) }
    }
}
