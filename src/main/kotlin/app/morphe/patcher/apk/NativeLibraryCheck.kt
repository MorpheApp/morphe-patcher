/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import com.reandroid.archive.ArchiveFile
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import java.io.File
import java.util.logging.Logger

private val logger = Logger.getLogger("app.morphe.patcher.apk.NativeLibraryCheck")

/** The smallest page size of a device. The platform maps a library only from a boundary of its page size. */
private const val SMALLEST_PAGE_SIZE = 4096

/** The largest page size of a device, which [ApkUtils] aligns every library to. */
private const val LARGEST_PAGE_SIZE = 16384

/**
 * Checks the native libraries of [apk] as the package installer does, so that patching fails with what is
 * wrong instead of writing an APK the device refuses with `INSTALL_FAILED_INVALID_APK: Failed to extract
 * native libraries, res=-2`.
 *
 * An app whose manifest sets `android:extractNativeLibs="false"` has the platform map its libraries from
 * the APK instead of extracting them on install, which it can only do for a library that is stored
 * uncompressed and starts on a page boundary. A library from a 16 KiB page boundary is mapped on every
 * device, and one only from a 4 KiB boundary only on a device with 4 KiB pages, which is logged.
 *
 * @throws IllegalStateException If a library is compressed or not aligned to a 4 KiB page.
 */
internal fun checkNativeLibraries(apk: File) {
    val problems = mutableListOf<String>()
    ArchiveFile(apk).use { archive ->
        val entries = archive.iterator().asSequence().filter { it.isFile }.toList()
        val manifest = entries.firstOrNull { it.name == "AndroidManifest.xml" } ?: return
        val extractsNativeLibs = archive.openInputStream(manifest).use(AndroidManifestBlock::load).isExtractNativeLibs
        // Absent means the platform default, true since API 23.
        if (extractsNativeLibs != false) return

        entries.filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }.forEach { entry ->
            when {
                entry.isCompressed -> problems += "${entry.name} is compressed"
                entry.fileOffset % SMALLEST_PAGE_SIZE != 0L ->
                    problems += "${entry.name} does not start on a page boundary (offset ${entry.fileOffset})"
                entry.fileOffset % LARGEST_PAGE_SIZE != 0L ->
                    logger.warning("${entry.name} is not aligned to 16 KiB, so it will not install on a device with 16 KiB pages")
            }
        }
    }

    check(problems.isEmpty()) {
        "The patched APK would not install. The app maps its native libraries from the APK " +
            "(android:extractNativeLibs=\"false\"), which needs every library stored uncompressed and " +
            "page aligned, but ${problems.joinToString("; ")}"
    }
}
