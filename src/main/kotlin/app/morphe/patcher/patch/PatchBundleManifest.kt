/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import app.morphe.patcher.PatcherVersion
import app.morphe.patcher.currentPatcherVersion
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.Logger

/**
 * What a patch bundle declares about itself in its manifest. An attribute the bundle leaves out or
 * leaves blank is null.
 *
 * @param patcherVersion The version of Morphe Patcher the bundle was built for.
 */
class PatchBundleManifest internal constructor(
    val name: String?,
    val version: String?,
    val description: String?,
    val source: String?,
    val author: String?,
    val contact: String?,
    val website: String?,
    val license: String?,
    val patcherVersion: String?
) {
    /**
     * Whether the bundle was built for a newer Morphe Patcher than [currentVersion], which is this
     * one unless given. Such a bundle may use API this patcher lacks. An unknown version is not newer.
     */
    @JvmOverloads
    fun requiresNewerPatcher(currentVersion: String? = currentPatcherVersion): Boolean {
        val required = PatcherVersion.parse(patcherVersion?.removePrefix("v")) ?: return false
        val current = PatcherVersion.parse(currentVersion?.removePrefix("v")) ?: return false
        return required > current
    }

    companion object {
        internal const val PATCHER_VERSION_ATTRIBUTE = "Patcher-Version"

        /** The manifest of the bundle [file], or null if the file is not a bundle with a manifest. */
        @JvmStatic
        fun of(file: File): PatchBundleManifest? =
            try {
                JarFile(file).use(::of)
            } catch (exception: Exception) {
                Logger.getLogger(PatchBundleManifest::class.java.name)
                    .log(Level.WARNING, "Could not read the manifest of the patch bundle $file", exception)
                null
            }

        internal fun of(jar: JarFile): PatchBundleManifest? = jar.manifest?.mainAttributes?.let { attributes ->
            fun Attributes.value(name: String) = getValue(name)?.trim()?.takeIf { it.isNotEmpty() }

            PatchBundleManifest(
                name = attributes.value("Name"),
                version = attributes.value("Version"),
                description = attributes.value("Description"),
                source = attributes.value("Source"),
                author = attributes.value("Author"),
                contact = attributes.value("Contact"),
                website = attributes.value("Website"),
                license = attributes.value("License"),
                patcherVersion = attributes.value(PATCHER_VERSION_ATTRIBUTE)
            )
        }
    }
}
