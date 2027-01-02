/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource

import com.reandroid.json.JSONObject

/**
 * Represents the set of files that should not be compressed when building the APK.
 *
 * Read from the entries of the input APK, or parsed from `uncompressed-files.json` which ARSCLib writes
 * while it decodes every resource. Both contain:
 * - `extensions`: file extensions (e.g. `.png`, `.webp`) that should not be compressed.
 * - `paths`: specific file paths (e.g. `lib/x86_64/libfoo.so`) that should not be compressed.
 *
 * The paths use the **original APK entry names** (often
 * obfuscated, e.g. `res/-5N.png`), but callers typically query with the **on-disk alias**
 * paths that ARSCLib generates (e.g. `res/drawable-mdpi/drawable_0x7f080695.png`).
 * A [PathMap] is used to translate alias paths back to original names for lookup.
 *
 * Implements [Set]<[String]> so it can be used directly with the `in` operator
 * for membership checks. A path is considered a member if it (or its original APK
 * name resolved via the path map) matches an exact entry in [paths], **or** if its
 * file extension matches one in [extensions].
 */
internal class UncompressedFiles(
    private val paths: Set<String>,
    private val extensions: Set<String>,
    private val pathMap: PathMap,
    additionalPaths: Set<String>
) : AbstractSet<String>() {

    /**
     * @param uncompressedFilesJson The contents of `uncompressed-files.json`.
     * @param additionalPaths Paths that must be stored uncompressed regardless of what the input APK declared,
     * used when a patch changes `android:extractNativeLibs`.
     */
    constructor(
        uncompressedFilesJson: String,
        pathMap: PathMap = PathMap.EMPTY,
        additionalPaths: Set<String> = emptySet()
    ) : this(JSONObject(uncompressedFilesJson), pathMap, additionalPaths)

    private constructor(json: JSONObject, pathMap: PathMap, additionalPaths: Set<String>) : this(
        json.strings("paths").mapTo(mutableSetOf(), ::sanitizePath),
        // Normalize: always store with leading dot.
        json.strings("extensions").mapTo(mutableSetOf()) { if (it.startsWith(".")) it else ".$it" },
        pathMap,
        additionalPaths
    )

    /** Sanitized once, since size, contains and iterator all consult it. */
    private val sanitizedAdditionalPaths: Set<String> by lazy {
        additionalPaths.mapTo(mutableSetOf()) { sanitizePath(it) }
    }

    /**
     * The total number of explicit path entries. Note that extension-based
     * matches are not counted here, as they represent rules rather than
     * concrete entries.
     */
    override val size: Int get() = if (sanitizedAdditionalPaths.isEmpty()) paths.size
        else (paths + sanitizedAdditionalPaths).size

    /**
     * Returns `true` if [element] (or the original APK name it maps to via
     * the [PathMap]) is an exact path in the uncompressed set, **or** if its
     * file extension matches one of the uncompressed extensions.
     */
    override fun contains(element: String): Boolean {
        val normalized = sanitizePath(element)
        if (paths.contains(normalized)) return true
        if (normalized in sanitizedAdditionalPaths) return true

        // The element may be an on-disk alias; resolve to original APK name.
        val originalName = pathMap.getOriginalName(normalized)
        if (originalName != null && paths.contains(originalName)) return true

        return matchesExtension(normalized)
    }

    override fun iterator(): Iterator<String> =
        if (sanitizedAdditionalPaths.isEmpty()) paths.iterator()
        else (paths + sanitizedAdditionalPaths).iterator()

    private fun matchesExtension(path: String): Boolean {
        if (extensions.isEmpty()) return false

        // Extract extension from the filename portion (after the last `/`).
        val slashIndex = path.lastIndexOf('/')
        val filename = if (slashIndex >= 0) path.substring(slashIndex + 1) else path
        val dotIndex = filename.lastIndexOf('.')
        if (dotIndex <= 0) return false

        val ext = filename.substring(dotIndex)
        return extensions.contains(ext)
    }

    companion object {
        private fun JSONObject.strings(name: String): List<String> =
            optJSONArray(name)?.let { array -> List(array.length(), array::getString) }.orEmpty()

        /**
         * Normalize a path to use forward slashes and strip any leading slashes.
         */
        private fun sanitizePath(path: String): String {
            var sanitized = path.replace('\\', '/').trim()
            while (sanitized.startsWith("/")) {
                sanitized = sanitized.substring(1)
            }
            return sanitized
        }
    }
}