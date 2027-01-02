/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import app.morphe.patcher.PatcherResult.PatchedDexFile
import app.morphe.patcher.dex.DexBytesInputStream
import app.morphe.patcher.logging.PhaseTimings
import app.morphe.patcher.util.SharedTasks
import app.morphe.patcher.util.closeAll
import app.morphe.patcher.util.joinUninterruptibly
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.value.DataType
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.logging.Logger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.concurrent.thread

/**
 * Whether [Patcher.writeApk][app.morphe.patcher.Patcher.writeApk] compresses the patched DEX files while
 * the resources are encoded, as [CompressedDexFiles] does when `overlap` is true, or only once they are,
 * when [CompressedDexFiles.await] is called. A switch to measure what the overlap costs the encoding.
 */
internal var overlapDexCompression = true

/** The resource id of `android:useEmbeddedDex`, which ARSCLib has no constant for. */
internal const val ID_USE_EMBEDDED_DEX = 0x0101059e

/**
 * Whether the patched DEX files are stored uncompressed, which they are only for an app whose manifest
 * sets `android:useEmbeddedDex`: the system installs it only with its DEX files stored, to run them from
 * the APK. Any other app gets every DEX file compressed, however the input stores them, as the base of a
 * bundle stores them for apps on Android 9 and up. The platform copies the code of an APK out of it as
 * soon as one of its DEX files is compressed, so storing only some would make the APK larger and save nothing.
 */
internal fun AndroidManifestBlock.usesEmbeddedDex(): Boolean {
    val attribute = applicationElement?.searchAttributeByResourceId(ID_USE_EMBEDDED_DEX)
    return attribute?.dataType == DataType.BOOLEAN && attribute.dataAsBoolean
}

/**
 * The DEX files [inputApk] stores uncompressed other than [exceptNames], extracted into [dir] to be
 * written again compressed.
 */
internal fun storedDexFilesIn(inputApk: File, exceptNames: Set<String>, dir: File): List<PatchedDexFile> =
    ZipFile(inputApk).use { zip ->
        zip.entries().asSequence()
            .filter { it.method == ZipEntry.STORED && it.name.matches(ApkUtils.dexEntryName) && it.name !in exceptNames }
            .map { entry ->
                val file = dir.resolve(entry.name).apply { parentFile.mkdirs() }
                zip.getInputStream(entry).use { input -> file.outputStream().use(input::copyTo) }
                PatchedDexFile(entry.name, file.inputStream())
            }
            .toList()
    }

/**
 * Compresses the patched DEX files into the temporary archive [archive] on a background thread, and the
 * patched APK copies the compressed entries as they are. If [overlap] is true, the thread is started at
 * once, so that the resources are encoded meanwhile. Otherwise, it is started by [await], so that nothing
 * runs while the resources are encoded.
 *
 * The DEX files are compressed as [ApkUtils.applyTo] compresses them, at [ApkUtils.COMPRESSION_LEVEL], so
 * an entry that does not shrink is stored, or all stored if [storeUncompressed], as [ApkUtils.applyTo]
 * stores them. Each is compressed in a task of its own and written to the archive once it is done. This
 * takes a fraction of the time of adding them to an archive of apkzlib, which copies each entry into
 * storage of its own before it compresses it. A DEX file held in memory is compressed where it is.
 *
 * The streams of [dexFiles] are closed once they are read, or by [close] if they never are.
 *
 * @param storeUncompressed Whether to store the DEX files rather than compress them, see [usesEmbeddedDex].
 * @param timings Where compressing and waiting for it are measured.
 * @param overlap Whether to start compressing at once rather than in [await].
 * @param storedEntries Entries the archive also stores, as the baseline profile, which belongs to the
 *   DEX files written. They are made while the DEX files are compressed.
 */
internal class CompressedDexFiles(
    dexFiles: Collection<PatchedDexFile>,
    private val archive: File,
    private val storeUncompressed: Boolean,
    private val timings: PhaseTimings,
    overlap: Boolean = true,
    private val storedEntries: () -> Map<String, ByteArray> = { emptyMap() }
) : Closeable {
    private val dexFiles = dexFiles.toList()

    @Volatile
    private var failure: Throwable? = null

    private val writer by lazy {
        archive.absoluteFile.parentFile?.mkdirs()
        DexArchiveWriter(archive)
    }

    /** Each adds entries to the archive in the order they are done in, which the patched APK sorts. */
    private val tasks = SharedTasks(this.dexFiles.map { dexFile ->
        { writer.add(dexFile.stream.use { stream -> compressEntry(dexFile.name, stream) }) }
    } + {
        storedEntries().forEach { (name, contents) ->
            val crc = CRC32().apply { update(contents) }.value
            writer.add(DexArchiveWriter.Entry(name, DexArchiveWriter.STORED, crc, contents.size, contents, contents.size))
        }
    })

    private val thread: Thread? = if (this.dexFiles.isEmpty() && storedEntries().isEmpty()) {
        null
    } else {
        Thread(::compress, "Morphe DEX compression").apply {
            isDaemon = true
            if (overlap) start()
        }
    }

    private fun compress() {
        try {
            timings.measure("dexCompress") {
                writer.use {
                    // Two threads are done before the resources are encoded, which more would only slow down.
                    thread(isDaemon = true, name = "Morphe DEX compression 2", block = tasks::run)
                    tasks.run()
                    tasks.results()
                }
            }
        } catch (throwable: Throwable) {
            failure = throwable
        } finally {
            closeStreams()
        }
    }

    /** Compresses a DEX file, or stores it if [storeUncompressed] or it does not shrink. */
    private fun compressEntry(name: String, stream: InputStream): DexArchiveWriter.Entry = when (stream) {
        is DexBytesInputStream -> compressedEntry(name, stream.bytes, storeUncompressed)
        is FileInputStream if !storeUncompressed -> compressedEntry(name, stream)
        else -> compressedEntry(name, stream.readBytes(), storeUncompressed)
    }

    private fun closeStreams() =
        dexFiles.map { it.stream }.closeAll(Logger.getLogger(CompressedDexFiles::class.java.name))

    /**
     * Waits for the DEX files to be compressed, first starting to compress them if that has not started.
     *
     * @return The archive holding them, or null if there are none.
     * @throws Throwable What compressing them failed with.
     */
    fun await(): File? {
        if (thread == null) return null
        timings.measure("dexWait") {
            if (thread.state == Thread.State.NEW) thread.start()
            // Nothing else is left to do, so what is not compressed yet is compressed on all cores.
            tasks.runOnAllCores()
            thread.joinUninterruptibly()
        }
        failure?.let { throw it }
        return archive
    }

    /**
     * Waits for the compression to end, if it started, closes the streams that were not read and deletes
     * the archive.
     */
    override fun close() {
        thread?.joinUninterruptibly()
        closeStreams()
        archive.delete()
    }
}

