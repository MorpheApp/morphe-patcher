/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import java.io.File
import java.io.IOException
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.Logger

/**
 * The index of a patch bundle that names the classes holding its patches. [PatchLoader] then loads only
 * these classes, instead of loading every class of the bundle to find them. The Morphe patches Gradle
 * plugin writes it when it builds a bundle. A bundle without one is loaded by searching all its classes.
 *
 * The index is the text entry [ENTRY_NAME], with one item per line. Lines of the form `key=value` come
 * first, unknown keys are ignored:
 * - `version`, the format version, which is [FORMAT_VERSION].
 * - `max-class-file-version`, the newest major version of the class files of the bundle, leaving out those
 *   under META-INF/versions/ which are never loaded.
 *
 * Then follow the binary names of the classes that have a public static field holding a patch, or a public
 * static method without parameters returning one.
 *
 * @param maxClassFileVersion The newest major version of the class files of the bundle.
 * @param classNames The binary names of the classes that hold patches.
 */
internal class PatchClassIndex(val maxClassFileVersion: Int, val classNames: List<String>) {
    internal companion object {
        const val ENTRY_NAME = "META-INF/morphe/patch-classes"
        const val FORMAT_VERSION = 1

        /**
         * Longer indexes are ignored instead of held in memory whole. Loading then falls back
         * to searching every class of the bundle, so ignoring one is safe.
         */
        private const val MAX_INDEX_SIZE = 16 * 1024 * 1024

        private const val VERSION_KEY = "version"
        private const val MAX_CLASS_FILE_VERSION_KEY = "max-class-file-version"

        private val logger = Logger.getLogger(PatchClassIndex::class.java.name)

        /**
         * Reads the index of [file], or returns null if it has none, or one that cannot be read.
         */
        fun read(file: File): PatchClassIndex? {
            if (!file.isFile) return null

            val lines = try {
                JarFile(file).use { jar ->
                    val entry = jar.getJarEntry(ENTRY_NAME) ?: return null
                    jar.getInputStream(entry).bufferedReader().use { reader ->
                        // Counted in chunks so a single huge line is also stopped at the cap,
                        // instead of being allocated whole by readLine first.
                        val lines = ArrayList<String>()
                        val current = StringBuilder()
                        val chunk = CharArray(8192)
                        var totalChars = 0
                        var skipNextNewline = false
                        while (true) {
                            val read = reader.read(chunk)
                            if (read < 0) break
                            totalChars += read
                            if (totalChars > MAX_INDEX_SIZE) {
                                throw IOException("Patch class index of $file exceeds $MAX_INDEX_SIZE characters")
                            }
                            for (i in 0 until read) {
                                val char = chunk[i]
                                if (skipNextNewline) {
                                    skipNextNewline = false
                                    if (char == '\n') continue
                                }
                                if (char == '\r' || char == '\n') {
                                    lines += current.toString()
                                    current.setLength(0)
                                    skipNextNewline = char == '\r'
                                } else {
                                    current.append(char)
                                }
                            }
                        }
                        if (current.isNotEmpty()) lines += current.toString()
                        lines
                    }
                }
            } catch (exception: IOException) {
                logger.log(Level.WARNING, "Failed to read the patch class index of $file", exception)
                return null
            }

            return parse(lines) { problem ->
                logger.warning("Ignoring the patch class index of $file, $problem")
            }
        }

        /**
         * Parses the lines of an index, or returns null after reporting the problem if they are not a known index.
         */
        internal fun parse(lines: List<String>, reportProblem: (String) -> Unit): PatchClassIndex? {
            val items = lines.map(String::trim).filter(String::isNotEmpty)
            val keyCount = items.indexOfFirst { '=' !in it }.let { if (it < 0) items.size else it }
            val values = items.subList(0, keyCount).associate { it.substringBefore('=') to it.substringAfter('=') }

            val version = values[VERSION_KEY]
            if (version != FORMAT_VERSION.toString()) {
                reportProblem("as its format version $version is not $FORMAT_VERSION")
                return null
            }

            val maxClassFileVersion = values[MAX_CLASS_FILE_VERSION_KEY]?.toIntOrNull()
            if (maxClassFileVersion == null) {
                reportProblem("as it declares no valid $MAX_CLASS_FILE_VERSION_KEY")
                return null
            }

            return PatchClassIndex(maxClassFileVersion, items.subList(keyCount, items.size))
        }
    }
}
