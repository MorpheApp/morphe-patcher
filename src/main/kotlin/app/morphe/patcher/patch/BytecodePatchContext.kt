/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

@file:Suppress("DEPRECATION_ERROR", "DEPRECATION", "OVERRIDE_DEPRECATION")

package app.morphe.patcher.patch

import app.morphe.patcher.InternalApi
import app.morphe.patcher.PackageMetadata
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.PatcherResult
import app.morphe.patcher.PatcherTask
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.TaskProgress
import app.morphe.patcher.dex.CachingDexBackedDexFile
import app.morphe.patcher.dex.DexBytesInputStream
import app.morphe.patcher.dex.DexReadWrite
import app.morphe.patcher.dex.DexStripper
import app.morphe.patcher.dex.MappedFile
import app.morphe.patcher.dex.MemoryDexFile
import app.morphe.patcher.dex.MultidexReadResult
import app.morphe.patcher.dex.NoOpDexVerifier
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.profile.ApkProfile
import app.morphe.patcher.profile.ProfileEntries
import app.morphe.patcher.profile.StrippedDexProfile
import app.morphe.patcher.profile.StrippedDexProfile.OutputDex
import app.morphe.patcher.runTask
import app.morphe.patcher.util.ClassMerger.merge
import app.morphe.patcher.util.FileUtils.safelyMoveTo
import app.morphe.patcher.util.PatchClasses
import app.morphe.patcher.util.closeAll
import app.morphe.patcher.util.mapInParallel
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.runBeside
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import java.util.logging.Level
import java.util.logging.Logger

/**
 * A context for patches containing the current state of the bytecode.
 *
 * Patches do not need a context anymore, since only one APK is ever patched at a time. Use the global
 * functions instead, such as [app.morphe.patcher.patch.classDefBy], which work on the state this class
 * still holds. Existing patch bundles are executed with this class, so it cannot be removed.
 *
 * @param config The [PatcherConfig] used to create this context.
 * @param resourceCatalog Completes when nothing reads the resource table in the background anymore.
 */
@Suppress("MemberVisibilityCanBePrivate", "unused")
@Deprecated("Patches do not need a context. Use the global functions, such as classDefBy().")
class BytecodePatchContext internal constructor(
    private val config: PatcherConfig,
    @Deprecated("Use the global property.", ReplaceWith("packageMetadata", "app.morphe.patcher.patch.packageMetadata"))
    val packageMetadata: PackageMetadata,
    private val resourceCatalog: () -> CompletableFuture<*> = { CompletableFuture.completedFuture(null) }
) : PatchContext,
    Closeable {
    private val logger = Logger.getLogger(this::class.java.name)

    override val fileWorkspace = config.fileWorkspace

    override val validate = config.validate

    /**
     * Total time spent resolving fingerprints, used if [validate] is set.
     * Each fingerprint excludes the time of other fingerprints it resolves.
     */
    internal var fingerprintMatchNanos = 0L

    /**
     * The interfaces each class was given with addPatchInterface, by class type.
     * Only filled if [validate] is set, to check the interface methods are all implemented
     * after all patches executed.
     */
    internal val patchInterfaces = LinkedHashMap<String, LinkedHashSet<String>>()

    /**
     * [Opcodes] of the supplied [PatcherConfig.apkFile].
     */
    internal lateinit var opcodes: Opcodes

    /**
     * Live memory mappings of the original DEX files, keyed by file.
     *
     * These back the original [com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile]
     * views and must stay open while those classes are read. Each mapping is released
     * (via [releaseAllDexMappings]) once its file's classes have been
     * read and before the file is rewritten, renamed, or deleted, so the deterministic
     * unmapping releases any Windows file lock in time for those operations.
     */
    private var originalDexMappings: MutableMap<File, MappedFile> = LinkedHashMap()

    /**
     * Number of classes that existed in the original APK (before any extensions or patches).
     */
    private var originalClassCount = 0

    /**
     * Extension DEX files that added classes to the app.
     */
    private val extensionDexFiles = mutableListOf<ExtensionDexFile>()

    /**
     * The types of the original classes that patches removed. These are stripped from the original
     * DEX files. A patch can add a class of the same type again, such as by merging an extension.
     */
    private val removedOriginalClassTypes = HashSet<String>()

    /**
     * An extension DEX file merged into the app.
     *
     * @param bytes The contents of the file.
     * @param classTypes The types of all classes of the file.
     * @param addedClasses The classes of the file that were added to the app as they are.
     */
    private class ExtensionDexFile(
        val bytes: ByteArray,
        val classTypes: List<String>,
        val addedClasses: List<ClassDef>
    )

    private lateinit var readResult: MultidexReadResult

    /**
     * Whether compiling wrote every DEX file of the input, which it otherwise does not.
     */
    internal var dexFilesComplete = false

    /**
     * The baseline profile entries the patched APK gets in place of those of the input, or null to keep
     * those of the input as they are.
     */
    internal var profileEntries: ProfileEntries? = null
        private set

    private var classes = PatchClasses(emptySet())

    /**
     * All classes for the target app and any extension classes.
     */
    internal var patchClasses: PatchClasses
        get() {
            if (decodeOnFirstUse) decodeDexFilesOnFirstUse()
            return classes
        }
        set(value) {
            classes = value
        }

    /**
     * Whether the DEX files are decoded when they are first needed, instead of before patches execute.
     */
    @Volatile
    internal var decodeOnFirstUse = false

    /**
     * Time spent decoding the DEX files when they were first needed.
     */
    private var decodeNanos = 0L

    /**
     * Total time spent on what is not the work of a patch or a fingerprint that happens to need it first,
     * which is decoding the DEX files and building the instruction indexes.
     */
    internal val preparationNanos
        get() = decodeNanos + classes.indexBuildNanos

    /**
     * The directory where DEX files are written during compilation.
     */
    private val dexOutputDir = config.patchedFiles.resolve("dex")
    private val dexWorkingDir = config.patchedFiles.resolve("originalDex")

    @Synchronized
    private fun decodeDexFilesOnFirstUse() {
        if (!decodeOnFirstUse) return

        val startNanos = System.nanoTime()
        decodeDexFiles()
        config.bytecodeEnabled = true
        decodeOnFirstUse = false
        decodeNanos += System.nanoTime() - startNanos
    }

    internal fun decodeDexFiles() = config.progress.runTask(PatcherTask.DECODING_DEX) {
        // Extract original DEX files from the APK to disk for later in-place editing.
        dexOutputDir.apply { deleteRecursively(); mkdirs() }
        dexWorkingDir.apply { deleteRecursively(); mkdirs()}

        // The original DEX files are edited where they are, and read only once more after that,
        // so they can be kept in memory.
        readResult = DexReadWrite.readMultidexFileFromZip(
            config.apkFile,
            dexWorkingDir,
            inMemory = true
        )
        opcodes = readResult.dexFile.opcodes
        val classes = readResult.dexFile.classes
        originalClassCount = classes.size
        readResult.releaseClasses()
        patchClasses = PatchClasses(classes, config.progress).also {
            // Patches mostly start with resources, such as those of the settings. With few cores, building the
            // indexes on all of them would only make the patches wait longer for the resource table.
            if (Runtime.getRuntime().availableProcessors() <= FEW_CORES) {
                it.startBuildingIndexes(otherWork = resourceCatalog())
            } else {
                it.startBuildingIndexes()
            }
        }

        // Insertion-ordered so iteration follows the original classes*.dex order; a plain
        // HashMap iterates in File-hash order, which varies with the temporary directory
        // path and makes the output file naming nondeterministic.
        originalDexMappings = LinkedHashMap<File, MappedFile>(readResult.mappedFiles.size).apply {
            readResult.mappedFiles.forEachIndexed { index, mappedFile ->
                put(mappedFile.originalFile, mappedFile)
            }
        }
    }

    /**
     * Releases every remaining original DEX memory mapping. Idempotent.
     */
    private fun releaseAllDexMappings() {
        if (originalDexMappings.isEmpty()) return

        classes.cancelBuildingIndexes()
        originalDexMappings.values.toList().closeAll(logger)
        originalDexMappings.clear()
    }

    /**
     * Merge the extension of [patch] into the [BytecodePatchContext].
     * If no extension is present, the function will return early.
     *
     * @param patch The [Patch] to merge the extension of.
     */
    internal fun mergeExtension(patch: Patch) {
        patch.extensionStreamProviders.forEach { provider ->
            provider.get().forEach { supplier ->
                mergeExtensionStream(supplier.get())
            }
        }
    }

    private fun mergeExtensionStream(extensionStream: InputStream) {
        extensionStream.use { stream ->
            val dexFile = DexReadWrite.readDexStream(stream)
            val classTypes = ArrayList<String>()
            val addedClasses = ArrayList<ClassDef>()

            dexFile.classes.forEach { classDef ->
                classTypes += classDef.type

                val existingClass = patchClasses.classByOrNull(classDef.type) ?: run {
                    logger.fine { "Adding class \"$classDef\"" }

                    patchClasses.addClass(classDef)
                    addedClasses += classDef

                    return@forEach
                }

                logger.fine { "Class \"$classDef\" exists already. Keeping the existing class." }

                existingClass.merge(classDef, this@BytecodePatchContext).let { mergedClass ->
                    // If the class was merged, replace the original class with the merged class.
                    if (mergedClass === existingClass) {
                        return@let
                    }

                    patchClasses.addClass(mergedClass)
                }
            }

            val bytes = (dexFile as? CachingDexBackedDexFile)?.bytes
            if (bytes != null && addedClasses.isNotEmpty()) {
                extensionDexFiles += ExtensionDexFile(bytes, classTypes, addedClasses)
            }
        }
    }

    /**
     * Removes the classes of the types.
     *
     * @return The number of classes removed.
     */
    internal fun removeClasses(classTypes: Collection<String>): Int =
        recordRemoved(patchClasses.removeClasses(classTypes))

    /**
     * Removes every class that matches [predicate].
     *
     * @return The number of classes removed.
     */
    internal fun removeClasses(predicate: (ClassDef) -> Boolean): Int =
        recordRemoved(patchClasses.removeClasses(predicate))

    private fun recordRemoved(removed: List<PatchClasses.ClassDefWrapper>): Int {
        removed.forEach { wrapper ->
            // Original classes, and classes that replaced one, have the ordinal of an original class.
            if (wrapper.ordinal < originalClassCount) removedOriginalClassTypes += wrapper.classDef.type
        }
        return removed.size
    }

    /**
     * Find a class with a predicate.
     *
     * @param classType The full classname.
     * @return An immutable instance of the class type.
     * @see mutableClassDefBy
     */
    @Deprecated("Use the global function.", ReplaceWith("classDefBy(classType)", "app.morphe.patcher.patch.classDefBy"))
    fun classDefBy(classType: String) = patchClasses.classBy(classType)

    /**
     * Find a class with a predicate.
     *
     * @param predicate A predicate to match the class.
     * @return An immutable instance of the class type.
     * @see mutableClassDefBy
     */
    @Deprecated("Use the global function.", ReplaceWith("classDefBy(predicate)", "app.morphe.patcher.patch.classDefBy"))
    fun classDefBy(predicate: (ClassDef) -> Boolean) = patchClasses.classBy(predicate)

    /**
     * Find a class with a predicate.
     *
     * @param classType The full classname.
     * @return An immutable instance of the class type.
     * @see mutableClassDefBy
     */
    @Deprecated("Use the global function.", ReplaceWith("classDefByOrNull(classType)", "app.morphe.patcher.patch.classDefByOrNull"))
    fun classDefByOrNull(classType: String) = patchClasses.classByOrNull(classType)

    /**
     * Find a class with a predicate.
     *
     * @param predicate A predicate to match the class.
     * @return An immutable instance of the class type.
     */
    @Deprecated("Use the global function.", ReplaceWith("classDefByOrNull(predicate)", "app.morphe.patcher.patch.classDefByOrNull"))
    fun classDefByOrNull(predicate: (ClassDef) -> Boolean) = patchClasses.classByOrNull(predicate)

    /**
     * Find a class with a predicate.
     *
     * **Important:** Use this method only if you are going to modify the class or any of its methods.
     * Calling this method without making any modifications can cause out of memory errors.
     *
     * If your code does not modify the class or any of its methods, then instead use [classDefBy].
     *
     * @param classType The full classname.
     * @return A mutable version of the class type.
     */
    @Deprecated("Use the global function.", ReplaceWith("mutableClassDefBy(classType)", "app.morphe.patcher.patch.mutableClassDefBy"))
    fun mutableClassDefBy(classType: String) = patchClasses.mutableClassBy(classType)

    /**
     * Find a class with a predicate.
     *
     * **Important:** Use this method only if you are going to modify the class or any of its methods.
     * Calling this method without making any modifications can cause out of memory errors.
     *
     * @param classDef An immutable class.
     * @return A mutable version of the class definition.
     */
    @Deprecated("Use the global function.", ReplaceWith("mutableClassDefBy(classDef)", "app.morphe.patcher.patch.mutableClassDefBy"))
    fun mutableClassDefBy(classDef: ClassDef) = patchClasses.mutableClassBy(classDef)

    /**
     * Find a class with a predicate.
     *
     * **Important:** Use this method only if you are going to modify the class or any of its methods.
     * Calling this method without making any modifications can cause out of memory errors.
     *
     * If your code does not modify the class or any of its methods, then instead use [classDefBy].
     *
     * @param predicate A predicate to match the class.
     * @return A mutable class that matches the predicate.
     */
    @Deprecated("Use the global function.", ReplaceWith("mutableClassDefBy(predicate)", "app.morphe.patcher.patch.mutableClassDefBy"))
    fun mutableClassDefBy(predicate: (ClassDef) -> Boolean) = patchClasses.mutableClassBy(predicate)

    /**
     * Mutable class from a full class name.
     * Returns `null` if class is not available, such as a built-in Android or Java library.
     *
     * **Important:** Use this method only if you are going to modify the class or any of its methods.
     * Calling this method without making any modifications can cause out of memory errors.
     *
     * If your code does not modify the class or any of its methods, then instead use [classDefByOrNull].
     *
     * @param classType The full classname.
     * @return A mutable version of the class type.
     */
    @Deprecated("Use the global function.", ReplaceWith("mutableClassDefByOrNull(classType)", "app.morphe.patcher.patch.mutableClassDefByOrNull"))
    fun mutableClassDefByOrNull(classType: String) = patchClasses.mutableClassByOrNull(classType)

    /**
     * Find a mutable class with a predicate.
     *
     * **Important:** Use this method only if you are going to modify the class or any of its methods.
     * Calling this method without making any modifications can cause out of memory errors.
     *
     * If your code does not modify the class or any of its methods, then instead use [classDefByOrNull].
     *
     * @param predicate A predicate to match the class.
     * @return A mutable class that matches the predicate.
     */
    @Deprecated("Use the global function.", ReplaceWith("mutableClassDefByOrNull(predicate)", "app.morphe.patcher.patch.mutableClassDefByOrNull"))
    fun mutableClassDefByOrNull(predicate: (ClassDef) -> Boolean) = patchClasses.mutableClassByOrNull(predicate)

    /**
     * Iterate over all classes in the target app and all extension code.
     */
    @Deprecated("Use the global function.", ReplaceWith("classDefForEach(action)", "app.morphe.patcher.patch.classDefForEach"))
    fun classDefForEach(action: (ClassDef) -> Unit) {
        patchClasses.forEach(action)
    }

    /**
     * @return All classes that contain the string parameter.
     */
    @Deprecated(
        "Use the global function.",
        ReplaceWith("classDefByStrings(literalString, comparison)", "app.morphe.patcher.patch.classDefByStrings")
    )
    fun classDefByStrings(
        literalString: String,
        comparison: StringComparisonType = StringComparisonType.EQUALS
    ): List<ClassDef> {
        // Exact matches can only ever come from the one key equal to literalString, so look it
        // up directly instead of comparing against every string in the index.
        if (comparison == StringComparisonType.EQUALS) {
            return patchClasses.getClassesFromOpcodeStringLiteral(literalString)
                ?.map { it.classDef } ?: emptyList()
        }

        val result = mutableSetOf<ClassDef>()
        patchClasses.getClassesByReferenceMap().forEach { (string, list) ->
            if (comparison.compare(string, literalString)) {
                list.forEach { wrapper ->
                    if (!wrapper.replaced) result += wrapper.classDef
                }
            }
        }
        return result.toList()
    }

    /**
     * @return All classes that contain at least 1 string.
     */
    @Deprecated(
        "Use the global function.",
        ReplaceWith("getAllClassesWithStrings()", "app.morphe.patcher.patch.getAllClassesWithStrings")
    )
    fun getAllClassesWithStrings(): List<ClassDef> {
        return patchClasses.getAllClassesWithStrings().map { it.classDef }
    }

    /**
     * @return All classes that contain the exact string.
     * @see classDefByStrings
     */
    @Deprecated(
        "Use classDefByStrings instead, which handles all string comparisons",
        ReplaceWith("classDefByStrings(stringLiteral)"),
        level = DeprecationLevel.HIDDEN
    )
    fun getAllClassesWithString(stringLiteral: String): List<ClassDef> {
        return classDefByStrings(stringLiteral)
    }

    /**
     * Navigate a method.
     *
     * @param method The method to navigate.
     *
     * @return A `MethodNavigator` for the method.
     */
    @Deprecated("Instead use Fingerprint instruction match `getMethodCalled()`," +
            " or lookup a method from an index using BytecodeUtils MethodReference.getMutableMethod()",
        level = DeprecationLevel.HIDDEN
    )
    @Suppress("DEPRECATION")
    fun navigate(method: MethodReference) = app.morphe.patcher.util.MethodNavigator(this, method)

    /**
     * Compile bytecode from the [BytecodePatchContext].
     *
     *
     * @return The compiled bytecode.
     */
    @InternalApi
    override fun get(): Set<PatcherResult.PatchedDexFile> {
        // Patching ended, so nothing needs the DEX files that were not decoded.
        decodeOnFirstUse = false

        logger.info("Compiling patched dex files")

        if (!config.bytecodeEnabled) return emptySet()

        // Counted in the classes written, whose number is learned as they are written.
        return config.progress.runTask(PatcherTask.COMPILING_DEX, total = 0) { task -> compileStripFast(task) }
    }

    /** Leaves out the baseline profile of the input, for the [reason] given. */
    private fun leaveOutProfile(reason: String) {
        logger.warning("Leaving out the baseline profile, $reason")
        profileEntries = ProfileEntries.LEFT_OUT
    }

    /**
     * Reads the baseline profile of the input for [StrippedDexProfile], while the original DEX files are
     * still as the input holds them.
     *
     * @param changedClasses The descriptors of original classes moved to new DEX files.
     * @param deletedClasses The descriptors of original classes removed without replacement.
     * @return The profile, or null if the input has none, or if it cannot be carried over.
     */
    private fun prepareStrippedDexProfile(
        changedClasses: Set<String>,
        deletedClasses: Set<String>
    ): StrippedDexProfile? = try {
        val apkProfile = ApkProfile.read(config.apkFile)
        if (apkProfile.profile == null) {
            // Other profile entries describe the DEX files of the input all the same.
            if (apkProfile.hasProfileEntries) leaveOutProfile("which has no baseline.prof to carry over")
            null
        } else {
            StrippedDexProfile.prepare(
                apkProfile.profile,
                originalDexMappings.entries.associate { (file, mappedFile) -> file.name to mappedFile.buffer },
                apkProfile.dexChecksums,
                changedClasses,
                deletedClasses
            )
        }
    } catch (exception: Exception) {
        leaveOutProfile("which cannot be carried over: $exception")
        null
    }

    /**
     * Translates [profile] for the original DEX file [name], which was repacked into [contents].
     *
     * @return The profile, or null if it cannot be carried over.
     */
    private fun repackStrippedDexProfile(
        profile: StrippedDexProfile,
        name: String,
        original: ByteBuffer,
        contents: ByteBuffer
    ): StrippedDexProfile? = try {
        profile.apply { repacked(name, original, contents) }
    } catch (exception: Exception) {
        leaveOutProfile("which cannot be carried over: $exception")
        null
    }

    /**
     * Writes [profile] for the DEX files of the patched APK, which [outputDex] are, once [profileEntries]
     * are read. This takes seconds on a slow device, while nothing but the patched APK needs the entries.
     */
    private fun finishStrippedDexProfile(profile: StrippedDexProfile?, outputDex: List<OutputDex>) {
        if (profile == null) return
        profileEntries = ProfileEntries {
            try {
                val finished = profile.finish(outputDex)
                if (finished == null) {
                    logger.warning("Leaving out the baseline profile, which has nothing left for the patched DEX files")
                    emptyMap()
                } else {
                    logger.info("Carried the baseline profile over to ${finished.dexFiles.size} DEX files")
                    finished.toApkEntries()
                }
            } catch (exception: Exception) {
                logger.warning("Leaving out the baseline profile, which cannot be carried over: $exception")
                emptyMap()
            }
        }
    }

    /**
     * Remove modified and explicitly deleted class_def entries from original DEX files
     * in-place (compacting the class_defs array), then write modified + new classes to
     * separate DEX files numbered after the originals.
     *
     * Leaves dead data in originals containing only modified classes, but rebuilds originals
     * with explicitly deleted classes to discard their unused data and indices.
     * No class is defined twice, so load order does not matter, and the result holds only the
     * stripped originals and the new files: the output keeps every other original DEX entry as is.
     */
    private fun compileStripFast(task: TaskProgress): Set<PatcherResult.PatchedDexFile> {
        val (modifiedOriginalDescriptors, classesForNewDex) = getModifiedOriginalDescriptorsAndClassesForNewDex()
        // An original class that was removed and added again is written to a new DEX file, as a changed class is.
        val (readdedOriginalDescriptors, deletedOriginalDescriptors) =
            removedOriginalClassTypes.partition { patchClasses.classMap.containsKey(it) }

        // 1. Copy the extension DEX files with the extension classes that patches did not change,
        // so these classes need not be written again.
        val extensionDexCopies = copyUnchangedExtensionClasses(classesForNewDex)

        logMutableClassCount()
        patchClasses.close()

        // 2. Write modified + new classes through DexPool, numbered after the originals. This reads
        // the original DEX files, as the baseline profile does, so both run before they are stripped.
        val deletedDescriptors = deletedOriginalDescriptors.toHashSet()
        val changedDescriptors = modifiedOriginalDescriptors + readdedOriginalDescriptors
        val (preparedProfile, newDexFiles) = runBeside({
            prepareStrippedDexProfile(changedDescriptors, deletedDescriptors)
        }) {
            if (classesForNewDex.isEmpty()) return@runBeside emptyList()
            logger.info("Writing ${classesForNewDex.size} new classes to new DEX files")
            DexReadWrite.writeMultiDexFile(config.patchedFiles.resolve("newDex"), classesForNewDex, opcodes, -1, logger, task)
        }
        var profile = preparedProfile
        var nextDexIndex = originalDexMappings.keys.maxOfOrNull(::dexIndex) ?: 0
        (newDexFiles + extensionDexCopies).forEach { dexFile ->
            dexFile.safelyMoveTo(dexOutputDir.resolve(getDexName(nextDexIndex++)))
        }

        // 3. Repack only originals with classes that were actually deleted, while the original
        // mappings are intact for baseline profile index translation. Process one DEX at a time
        // to bound the memory used by DexPool and the repacked contents. An original that cannot
        // be repacked is stripped in place in step 4, as every original was before repacking.
        val originalDexNames = originalDexMappings.keys.mapTo(HashSet()) { it.name }
        val descriptorsToStrip = modifiedOriginalDescriptors + removedOriginalClassTypes
        val repackedCounts = LinkedHashMap<String, Int>()
        if (deletedDescriptors.isNotEmpty()) {
            originalDexMappings.forEach { (originalDex, mappedFile) ->
                val repacked = try {
                    DexReadWrite.repackOriginalDex(
                        mappedFile, deletedDescriptors, descriptorsToStrip,
                        dexOutputDir.resolve(originalDex.name), task
                    )
                } catch (ex: Exception) {
                    logger.log(Level.WARNING, "Cannot repack ${originalDex.name}, stripping it in place instead", ex)
                    null
                } ?: return@forEach
                repackedCounts[originalDex.name] = repacked.strippedCount
                val contents = repacked.contents ?: return@forEach
                profile = profile?.let { repackStrippedDexProfile(it, originalDex.name, mappedFile.buffer, contents) }
            }
        }
        val repackedDexNames = repackedCounts.keys

        // 4. Strip the remaining originals in-place, in parallel as before.
        val strippedCounts = originalDexMappings.entries.filter { it.key.name !in repackedDexNames }
            .mapInParallel { (originalDex, mappedFile) ->
                originalDex.name to DexStripper.stripInPlace(mappedFile, descriptorsToStrip)
            } + repackedCounts.toList()
        val strippedDexNames = strippedCounts.filter { (_, stripped) -> stripped > 0 }.mapTo(HashSet()) { it.first }
        val emptiedDexNames = strippedCounts.filter { (name, stripped) ->
            stripped > 0 && stripped == readResult.entryClassCounts[name]
        }.mapTo(HashSet()) { it.first }
        logger.info(
            "Stripped ${modifiedOriginalDescriptors.size} modified and ${removedOriginalClassTypes.size} removed " +
                "classes from ${strippedDexNames.size} original DEX files"
        )
        val repackedCount = repackedDexNames.count { it !in emptiedDexNames }
        if (repackedCount > 0) logger.info("Repacked $repackedCount original DEX files")
        val memoryDexFiles = readResult.mappedFiles.filterIsInstance<MemoryDexFile>()
        releaseAllDexMappings()

        if (memoryDexFiles.isNotEmpty()) {
            // The new DEX files and the stripped originals, which are read from memory as they are.
            if (config.verifier === NoOpDexVerifier && emptiedDexNames.isEmpty()) {
                val writtenDexFiles = dexOutputDir.listFiles { it.isFile }!!.map { dexFile ->
                    PatcherResult.PatchedDexFile(dexFile.name, dexFile.inputStream())
                }
                val strippedDexFiles = memoryDexFiles.filter {
                    it.originalFile.name in strippedDexNames && it.originalFile.name !in repackedDexNames
                }.map { dexFile ->
                    PatcherResult.PatchedDexFile(dexFile.originalFile.name, DexBytesInputStream(dexFile.bytes))
                }
                val outputDex = dexOutputDir.listFiles { it.isFile }!!.map { file ->
                    if (file.name in repackedDexNames) OutputDex.Repacked(file.name, file.name)
                    else OutputDex.Added(file.name) { ByteBuffer.wrap(file.readBytes()) }
                } + memoryDexFiles.filter { it.originalFile.name !in repackedDexNames }.map { dexFile ->
                    val name = dexFile.originalFile.name
                    if (name in strippedDexNames) {
                        OutputDex.Stripped(name, name) { dexFile.buffer }
                    } else {
                        OutputDex.Unchanged(name, name)
                    }
                }
                finishStrippedDexProfile(profile, outputDex)
                return (writtenDexFiles + strippedDexFiles)
                    .sortedBy { dexFile -> dexOutputDir.resolve(dexFile.name) }
                    .toCollection(LinkedHashSet())
            }

            // The verifier and the renumbering below work on files.
            memoryDexFiles.filter { it.originalFile.name !in repackedDexNames && it.originalFile.name !in emptiedDexNames }
                .forEach(MemoryDexFile::writeToOriginalFile)
        }

        // The verifier checks classes across every DEX file, while the result holds only those that changed.
        dexWorkingDir.listFiles { it.isFile && it.name !in emptiedDexNames && it.name !in repackedDexNames }!!
            .forEach { it.safelyMoveTo(dexOutputDir.resolve(it.name)) }
        when (val verifier = config.verifier) {
            is SdkDexVerifier -> verifier.verifyDexDirectory(dexOutputDir, config.apkFile)
            else -> verifier.verifyDexDirectory(dexOutputDir)
        }

        // The name each DEX file had before the ones left without classes were removed.
        val namesBeforeRemoval = HashMap<String, String>()
        if (emptiedDexNames.isNotEmpty()) {
            dexFilesComplete = true
            logger.info("Removing ${emptiedDexNames.size} DEX files left without classes")
            dexOutputDir.listFiles { it.isFile }!!.sortedBy(::dexIndex).forEachIndexed { index, dexFile ->
                namesBeforeRemoval[getDexName(index)] = dexFile.name
                dexFile.safelyMoveTo(dexOutputDir.resolve(getDexName(index)))
            }
        }

        val outputDex = dexOutputDir.listFiles { it.isFile }!!.map { file ->
            val name = namesBeforeRemoval[file.name] ?: file.name
            val contents = { ByteBuffer.wrap(file.readBytes()) }
            when (name) {
                in repackedDexNames -> OutputDex.Repacked(file.name, name)
                in strippedDexNames -> OutputDex.Stripped(file.name, name, contents)
                in originalDexNames -> OutputDex.Unchanged(file.name, name)
                else -> OutputDex.Added(file.name, contents)
            }
        }
        finishStrippedDexProfile(profile, outputDex)

        return dexOutputDir.listFiles { it.isFile && (dexFilesComplete || it.name in strippedDexNames || it.name !in originalDexNames) }!!
            .sorted()
            .mapTo(LinkedHashSet()) { dexFile -> PatcherResult.PatchedDexFile(dexFile.name, dexFile.inputStream()) }
    }

    /**
     * Writes a copy of each extension DEX file that has classes that patches did not change, without
     * its other classes, and removes the copied classes from [classesForNewDex].
     * The copy keeps a class only if it is still the class that the extension DEX file added,
     * which is not the case for a class that patches made mutable or replaced.
     *
     * @return The written copies.
     */
    private fun copyUnchangedExtensionClasses(classesForNewDex: MutableList<ClassDef>): List<File> {
        if (extensionDexFiles.isEmpty()) return emptyList()

        val outputDir = config.patchedFiles.resolve("extensionDex").apply { deleteRecursively(); mkdirs() }

        val writtenCopies = extensionDexFiles.withIndex().toList().mapInParallel { (index, extensionDexFile) ->
            val unchangedClasses = extensionDexFile.addedClasses.filter { classDef ->
                // Desugared library classes are written to their own DEX files.
                patchClasses.classMap[classDef.type]?.classDef === classDef && !DexReadWrite.isDesugarLib(classDef)
            }
            if (unchangedClasses.isEmpty()) return@mapInParallel null

            val copy = outputDir.resolve("extension$index.dex")
            val copied = DexReadWrite.writeDexCopy(
                extensionDexFile.bytes,
                extensionDexFile.classTypes,
                unchangedClasses,
                opcodes,
                copy
            )
            if (!copied) {
                logger.fine { "Extension DEX file $index cannot be copied, writing its classes instead" }
                return@mapInParallel null
            }

            copy to unchangedClasses
        }.filterNotNull()
        extensionDexFiles.clear()

        val copies = writtenCopies.map { (copy, _) -> copy }
        val copiedClasses = Collections.newSetFromMap(IdentityHashMap<ClassDef, Boolean>())
        writtenCopies.forEach { (_, classes) -> copiedClasses += classes }
        if (copiedClasses.isNotEmpty()) {
            classesForNewDex.removeAll(copiedClasses)
            logger.info("Copied ${copiedClasses.size} unchanged extension classes to ${copies.size} DEX files")
        }

        return copies
    }

    private fun getModifiedOriginalDescriptorsAndClassesForNewDex(): Pair<HashSet<String>, MutableList<ClassDef>> {
        // Identify modified original class descriptors.
        val modifiedOriginalDescriptors = HashSet<String>(1024, 0.5f)
        // Collect classes for the new DEX: modified originals + brand-new extension classes.
        val classesForNewDex = ArrayList<ClassDef>(1024)

        for (entry in patchClasses.classMap.values) {
            val def = entry.classDef
            // Original classes receive ordinals 0 until originalClassCount, and replaced classes keep the ordinal of the class they replaced.
            val inOriginalClassDescriptors = entry.ordinal < originalClassCount

            if (def is MutableClass) {
                classesForNewDex.add(def)
                if (inOriginalClassDescriptors) {
                    modifiedOriginalDescriptors.add(def.type)
                }
            } else if (!inOriginalClassDescriptors) {
                classesForNewDex.add(def)
            }
        }

        return modifiedOriginalDescriptors to classesForNewDex
    }

    /**
     * Log how many classes were upgraded to [MutableClass] by patches. Call before [PatchClasses.close].
     */
    private fun logMutableClassCount() {
        val total = patchClasses.classMap.size
        val mutable = patchClasses.classMap.values.count { it.classDef is MutableClass }
        logger.info("Changed $mutable of $total classes to mutable")

        // A patch that calls mutableClassDefBy on every class from classDefForEach
        // uses far more memory than needed and can run out of memory on device.
        if (validate && mutable * 2 > total) {
            logger.warning(
                "More than half of all classes were changed to mutable ($mutable of $total). " +
                    "A patch may be calling mutableClassDefBy for every class instead of only the classes it changes"
            )
        }
    }

    private fun dexIndex(dexFile: File) = dexFile.name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1

    internal fun getDexName(index: Int): String = if (index == 0) "classes.dex" else "classes${index + 1}.dex"

    override fun close() {
        decodeOnFirstUse = false
        releaseAllDexMappings()
        extensionDexFiles.clear()
        classes.close()
    }

    private companion object {
        /** With no more cores than this, work in the background slows down what patches wait for. */
        const val FEW_CORES = 4
    }
}
