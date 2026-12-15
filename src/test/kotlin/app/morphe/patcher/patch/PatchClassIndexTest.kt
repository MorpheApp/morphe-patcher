/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class PatchClassIndexTest {
    @TempDir
    lateinit var tempDir: File

    private fun bundleWithIndex(indexContent: String): File {
        val file = File.createTempFile("patches", ".mpp", tempDir)
        JarOutputStream(file.outputStream()).use { jar ->
            jar.putNextEntry(JarEntry(PatchClassIndex.ENTRY_NAME))
            jar.write(indexContent.toByteArray())
            jar.closeEntry()
        }
        return file
    }

    @Test
    fun `a small index is read`() {
        val index = PatchClassIndex.read(
            bundleWithIndex("version=1\nmax-class-file-version=65\ncom.example.Foo\ncom.example.Bar\n")
        )

        assertNotNull(index)
        assertEquals(65, index.maxClassFileVersion)
        assertEquals(listOf("com.example.Foo", "com.example.Bar"), index.classNames)
    }

    @Test
    fun `an index larger than the cap is ignored`() {
        val content = buildString {
            append("version=1\nmax-class-file-version=65\n")
            repeat(300_000) { append("a".repeat(70)).append('\n') }
        }

        assertNull(PatchClassIndex.read(bundleWithIndex(content)))
        assertNull(
            PatchClassIndex.read(
                bundleWithIndex("version=1\nmax-class-file-version=65\n" + "a".repeat(17 * 1024 * 1024 + 1))
            ),
            "a single line over the cap is ignored the same way"
        )
    }

    @Test
    fun `a bundle without an index entry has no index`() {
        val file = File.createTempFile("patches", ".mpp", tempDir)
        JarOutputStream(file.outputStream()).use { jar ->
            jar.putNextEntry(JarEntry("classes.dex"))
            jar.write(byteArrayOf(1, 2, 3))
            jar.closeEntry()
        }

        assertNull(PatchClassIndex.read(file))
        assertTrue(PatchClassIndex.read(tempDir.resolve("missing.mpp")) == null)
    }
}
