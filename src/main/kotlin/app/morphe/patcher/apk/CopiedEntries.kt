/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import app.morphe.patcher.apk.ApkUtils.newApkHead
import app.morphe.patcher.logging.PhaseTimings
import app.morphe.patcher.util.joinUninterruptibly
import com.reandroid.archive.ArchiveFile
import com.reandroid.archive.io.ArchiveFileEntrySource
import com.reandroid.archive.writer.ApkFileHead
import java.io.Closeable
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Copies entries of [inputApk] that patches did not change into the patched APK on a background thread,
 * while the DEX files compile. The native libraries are most of a large app, and copying them takes a phone
 * several seconds, which it mostly spends waiting for its storage.
 *
 * The rest of the APK is written after these entries. An entry that is not copied as it is after all is
 * found then, and the APK is written again from there, see [ApkFileHead].
 *
 * @param names The entries to copy.
 * @param outputApk The patched APK, replaced if it exists and there is anything to copy.
 * @param timings Where copying and waiting for it are measured.
 */
internal class CopiedEntries(
    private val inputApk: File,
    private val names: Set<String>,
    private val outputApk: File,
    private val timings: PhaseTimings
) : Closeable {
    private var head: ApkFileHead? = null

    @Volatile
    private var stopped = false

    private val thread: Thread? = if (names.isEmpty()) {
        null
    } else {
        Thread(::copy, "Morphe entry copying").apply {
            isDaemon = true
            start()
        }
    }

    private fun copy() {
        try {
            timings.measure("copyEntries") {
                ArchiveFile(inputApk).use { archive ->
                    val entries = archive.createZipEntryMap()
                    val head = newApkHead(outputApk).also { head = it }
                    head.setArchiveInfo(entries.archiveInfo)
                    // In the order the input holds them, so that it is read from start to end
                    names.mapNotNull { name -> entries.getInputSource(name) as? ArchiveFileEntrySource }
                        .sortedBy { source -> source.archiveEntry.fileOffset }
                        .forEach { source -> if (!stopped) head.copy(source) }
                }
            }
        } catch (exception: Exception) {
            // Nothing is lost, as every entry is written with the rest of the APK then
            logger.log(Level.WARNING, "Could not copy unchanged entries ahead", exception)
            closeHead()
        }
    }

    /**
     * Waits for the entries to be copied, and hands over the APK that begins with them.
     *
     * @return The APK, or null if nothing was copied or the APK was already handed over.
     */
    fun take(): ApkFileHead? {
        if (thread == null) return null
        timings.measure("copyWait") { thread.joinUninterruptibly() }
        return head.also { head = null }
    }

    private fun closeHead() {
        head?.close()
        head = null
    }

    /** Stops copying, and deletes what was copied if it was not taken. */
    override fun close() {
        stopped = true
        thread?.joinUninterruptibly()
        if (head != null) {
            closeHead()
            outputApk.delete()
        }
    }

    private companion object {
        val logger: Logger = Logger.getLogger(CopiedEntries::class.java.name)
    }
}
