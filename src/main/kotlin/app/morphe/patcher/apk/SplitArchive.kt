/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import java.io.File
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * A split archive, such as `.apkm`, `.apks` or `.xapk`, which holds the APK modules of an app: its
 * base module and the splits that complete it.
 */
object SplitArchive {
    private val logger = Logger.getLogger(SplitArchive::class.java.name)

    /** The extensions of the split archive formats. */
    @JvmField
    val EXTENSIONS = setOf("apks", "apkm", "xapk")

    private const val MANIFEST = "AndroidManifest.xml"

    /** The conventional names of a base module, lowercase. A module named "database" is none. */
    private val BASE_NAME = Regex("""(?<![a-z0-9])base(?:\.apk$|-master|-main)""")

    /** Whether [file] is a split archive: one of [EXTENSIONS], or another archive holding modules. */
    @JvmStatic
    fun isSplitArchive(file: File): Boolean =
        // Only an archive without a known extension is opened to look for modules
        file.isFile && (file.extension.lowercase(Locale.ROOT) in EXTENSIONS || hasModules(file))

    /**
     * The APK modules of [zip]. Modules sit at the root of the archive, so an APK nested deeper,
     * such as one kept under `res/raw/`, is a file of a module rather than one of its own. A name
     * with a backslash is a path on Windows, so it is no module either.
     */
    @JvmStatic
    fun modules(zip: ZipFile): Sequence<ZipEntry> =
        zip.entries().asSequence().filter { entry ->
            !entry.isDirectory &&
                    !entry.name.contains('/') &&
                    !entry.name.contains('\\') &&
                    entry.name.endsWith(".apk", ignoreCase = true)
        }

    /**
     * Whether the manifest of the module in [entry] declares no split. The module is streamed rather
     * than extracted, which stops early as build tools write the manifest first.
     */
    @JvmStatic
    fun isBaseModule(zip: ZipFile, entry: ZipEntry): Boolean =
        try {
            ZipInputStream(zip.getInputStream(entry)).use { module ->
                generateSequence { module.nextEntry }
                    .firstOrNull { it.name == MANIFEST }
                    ?.let { !AndroidManifestBlock.load(module).isSplit } == true
            }
        } catch (exception: Exception) {
            logger.log(Level.WARNING, "Could not read the manifest of the module ${entry.name}", exception)
            false
        }

    /**
     * The module of [zip] that describes the app, or null if it holds no modules.
     *
     * That is the base module, found by its conventional name or else by its manifest. An archive
     * whose manifests name no base is answered by the module most likely to be one.
     */
    @JvmStatic
    fun baseModule(zip: ZipFile): ZipEntry? {
        val entries = modules(zip).toList()
        if (entries.isEmpty()) return null

        val lowered = entries.associateWith { it.name.lowercase(Locale.ROOT) }
        val baseEntry = lowered.entries.firstOrNull { (_, name) -> BASE_NAME.containsMatchIn(name) }?.key
        if (baseEntry != null) return baseEntry

        // Past the conventional names the base is told apart by its manifest. An .xapk names it
        // after the package, and an asset pack beside it can outweigh it, so neither a name nor a
        // size can be trusted there
        val manifestBase = entries.firstOrNull { isBaseModule(zip, it) }
        if (manifestBase != null) return manifestBase

        val primaryEntry = lowered.entries.firstOrNull { (_, name) ->
            "main" in name || "master" in name
        }?.key
        if (primaryEntry != null) return primaryEntry

        val largestNonConfig = lowered.entries
            .filter { (_, name) -> !name.startsWith("config") && !name.contains("split_config") && !name.contains("config.") }
            .map { it.key }
            .filter { it.size >= 0 }
            .maxByOrNull { it.size }
        if (largestNonConfig != null) return largestNonConfig

        return entries.minWithOrNull(
            compareBy<ZipEntry> { entry ->
                val lower = entry.name.lowercase(Locale.ROOT)
                when {
                    "base" in lower -> 0
                    "main" in lower || "master" in lower -> 1
                    lower.startsWith("config") -> 99
                    else -> 2
                }
            }.thenBy { it.name.length }
        )
    }

    /**
     * The names of the modules of [zip] that [device] has no use for, such as the splits of other
     * ABIs, languages and screen densities. A name is only a hint, so a base module is never one.
     */
    @JvmStatic
    fun unneededModules(zip: ZipFile, device: TargetDevice): Set<String> {
        val entries = modules(zip).associateBy { it.name }
        return device.unneeded(entries.keys.toList()).filterTo(LinkedHashSet()) { !isBaseModule(zip, entries.getValue(it)) }
    }

    private fun hasModules(file: File): Boolean =
        try {
            ZipFile(file).use { zip -> modules(zip).any() }
        } catch (exception: Exception) {
            // Any file can be asked about, so one that is no archive is nothing to warn about.
            logger.log(Level.FINE, exception) { "$file is not an archive of modules" }
            false
        }
}
