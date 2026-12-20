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

internal class PatchClassIndexTest {
    @TempDir
    lateinit var tempDir: File

    private val header = "version=1\nmax-class-file-version=61\n"

    /**
     * Reads the index of a bundle with one entry.
     */
    private fun readIndex(content: String, entryName: String = PatchClassIndex.ENTRY_NAME): PatchClassIndex? {
        val file = File.createTempFile("patches", ".mpp", tempDir)
        JarOutputStream(file.outputStream()).use { jar ->
            jar.putNextEntry(JarEntry(entryName))
            jar.write(content.toByteArray())
            jar.closeEntry()
        }
        return PatchClassIndex.read(file)
    }

    @Test
    fun `an index is read with any line endings`() {
        listOf("\n", "\r\n", "\r").forEach { lineEnding ->
            val index = readIndex("${header}app.First\n\napp.Second\n".replace("\n", lineEnding))

            assertNotNull(index)
            assertEquals(61, index.maxClassFileVersion)
            assertEquals(listOf("app.First", "app.Second"), index.classNames)
        }
    }

    @Test
    fun `an index larger than the limit is ignored`() {
        val largest = header + "a".repeat(PatchClassIndex.MAX_SIZE - header.length)

        assertNotNull(readIndex(largest))
        assertNull(readIndex(largest + "a"))
        assertNull(readIndex(largest + "a".repeat(PatchClassIndex.MAX_SIZE)))
    }

    @Test
    fun `a bundle without an index has none`() {
        assertNull(readIndex(header, entryName = "classes.dex"))
        assertNull(PatchClassIndex.read(tempDir.resolve("missing.mpp")))
    }
}
