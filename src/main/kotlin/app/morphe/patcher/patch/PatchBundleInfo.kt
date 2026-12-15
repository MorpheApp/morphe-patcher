/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import app.morphe.patcher.PatcherBehavior
import app.morphe.patcher.PatcherVersion
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.Logger

/**
 * The patch bundle a patch was loaded from, as the manifest of the bundle describes it.
 *
 * @param file The patch bundle.
 * @param name The name of the patch bundle.
 * @param version The version of the patch bundle.
 * @param patcherVersion The version of Morphe Patcher the patch bundle was built for,
 * or null if the bundle does not declare it.
 * @param retryingFiltersCanChangeMatches If the fingerprints of the patch bundle can match differently
 * when the filters before an instruction filter that does not match are retried,
 * see [PatcherBehavior.RETRY_ALL_INSTRUCTION_FILTERS].
 */
internal data class PatchBundleInfo(
    val file: File,
    val name: String?,
    val version: String?,
    val patcherVersion: String?,
    val retryingFiltersCanChangeMatches: Boolean = true
) {
    override fun toString() = buildString {
        append(name ?: file.name)
        version?.let { append(' ').append(it) }
    }

    internal companion object {
        private val logger = Logger.getLogger(PatchBundleInfo::class.java.name)

        /**
         * Names that the bytecode of a patch bundle contains only if retrying the filters before an
         * instruction filter that does not match can change what its fingerprints match. Fingerprints
         * that only use the locations MatchAfterAnywhere, MatchFirst and MatchAfterAtLeast match the
         * same instructions either way.
         *
         * Class files and DEX files both store referenced class and method names as plain text.
         */
        private val RETRY_DEPENDENT_NAMES = listOf(
            // Locations that match a limited number of instructions, the farthest instruction,
            // or before the previous match.
            $$"app/morphe/patcher/InstructionLocation$MatchAfterImmediately",
            $$"app/morphe/patcher/InstructionLocation$MatchAfterWithin",
            $$"app/morphe/patcher/InstructionLocation$MatchAfterLast",
            $$"app/morphe/patcher/InstructionLocation$MatchAfterRange",
            $$"app/morphe/patcher/InstructionLocation$MatchBefore",
            // Creates MatchAfterImmediately filters inside Morphe Patcher.
            "opcodesToFilters",
            // Implemented by custom locations.
            "indexIsValidForMatching"
        )

        /**
         * Reads the manifest of a patch bundle. A bundle without a readable manifest declares nothing.
         */
        fun read(file: File): PatchBundleInfo {
            val manifest = PatchBundleManifest.of(file)
            val patcherVersion = manifest?.patcherVersion
            // Only bundles built for an older version keep matching as before, so only their bytecode is checked.
            val builtForRetryingAllFilters = PatcherBehavior.RETRY_ALL_INSTRUCTION_FILTERS.appliesTo(
                PatcherVersion.parse(patcherVersion)
            )

            return PatchBundleInfo(
                file,
                manifest?.name,
                manifest?.version,
                patcherVersion,
                builtForRetryingAllFilters || retryingFiltersCanChangeMatches(file)
            )
        }

        /**
         * If any class or DEX file of [file] references a name of [RETRY_DEPENDENT_NAMES].
         * If the bundle cannot be read, then its fingerprints are assumed to match differently.
         */
        private fun retryingFiltersCanChangeMatches(file: File) = try {
            JarFile(file).use { jar ->
                jar.entries().asSequence().filter { entry ->
                    entry.name.endsWith(".class") || entry.name.endsWith(".dex")
                }.any { entry ->
                    jar.getInputStream(entry).use { containsRetryDependentName(it) }
                }
            }
        } catch (exception: IOException) {
            logger.log(Level.WARNING, "Failed to read the bytecode of the patch bundle $file", exception)
            true
        }

        private const val STREAM_CHUNK_SIZE = 64 * 1024

        private val MAX_RETRY_DEPENDENT_NAME_LENGTH = RETRY_DEPENDENT_NAMES.maxOf { it.length }

        /**
         * If [input] contains a name of [RETRY_DEPENDENT_NAMES]. Read in chunks so a large entry
         * is never held in memory whole. Each byte is one character, so ASCII names are found as
         * they are, including across chunk boundaries.
         */
        private fun containsRetryDependentName(input: InputStream): Boolean {
            val buffer = ByteArray(STREAM_CHUNK_SIZE + MAX_RETRY_DEPENDENT_NAME_LENGTH - 1)
            var carried = 0
            while (true) {
                val read = input.read(buffer, carried, STREAM_CHUNK_SIZE)
                if (read < 0) return false
                val length = carried + read
                val text = String(buffer, 0, length, Charsets.ISO_8859_1)
                if (RETRY_DEPENDENT_NAMES.any { it in text }) return true
                carried = minOf(MAX_RETRY_DEPENDENT_NAME_LENGTH - 1, length)
                System.arraycopy(buffer, length - carried, buffer, 0, carried)
            }
        }
    }
}
