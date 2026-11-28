/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class PatchBundleManifestTest {
    @TempDir
    lateinit var tempDir: File

    private fun bundle(vararg attributes: Pair<String, String>): File {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            attributes.forEach { (name, value) -> mainAttributes.putValue(name, value) }
        }
        return File.createTempFile("patches", ".mpp", tempDir).apply {
            JarOutputStream(outputStream(), manifest).close()
        }
    }

    @Test
    fun `reads the attributes a bundle declares, blank ones as missing`() {
        val manifest = PatchBundleManifest.of(bundle("Name" to " Patches ", "Version" to "1.2.3", "Author" to " "))!!

        assertEquals("Patches", manifest.name)
        assertEquals("1.2.3", manifest.version)
        assertNull(manifest.author)
        assertNull(manifest.patcherVersion)
    }

    @Test
    fun `a file that is no bundle has no manifest`() {
        assertNull(PatchBundleManifest.of(File(tempDir, "missing.mpp")))
        assertNull(PatchBundleManifest.of(File(tempDir, "text.mpp").apply { writeText("not a jar") }))
    }

    @Test
    fun `a bundle built for a newer patcher requires it`() {
        val manifest = PatchBundleManifest.of(bundle(PatchBundleManifest.PATCHER_VERSION_ATTRIBUTE to "v2.7.0"))!!

        assertTrue(manifest.requiresNewerPatcher("2.7.0-dev.6"), "a release is newer than its pre-releases")
        assertFalse(manifest.requiresNewerPatcher("2.7.0"))
        assertFalse(manifest.requiresNewerPatcher("3.0.0"))
        assertFalse(manifest.requiresNewerPatcher("unknown"), "an unknown version is not older")
    }
}
