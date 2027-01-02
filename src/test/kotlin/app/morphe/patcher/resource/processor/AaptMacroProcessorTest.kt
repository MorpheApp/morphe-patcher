/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal object AaptMacroProcessorTest {

    @TempDir
    lateinit var tempDir: File

    // ==================== aapt:attr extraction tests ====================

    @Test
    fun `process extracts aapt attr drawable into a new file`() {
        val addedResources = mutableSetOf<File>()
        val xmlContent = """<?xml version="1.0" encoding="UTF-8"?>
            <!--
                Placeholder comment to ensure processor handles comments
            -->
            <vector xmlns:aapt="http://schemas.android.com/aapt"
                    xmlns:android="http://schemas.android.com/apk/res/android">
                <path>
                    <aapt:attr name="android:fillColor">
                        <gradient android:startColor="#FF0000" android:endColor="#0000FF"/>
                    </aapt:attr>
                </path>
            </vector>
        """.trimIndent()

        val (sourceFile, _) = setupAndProcess(xmlContent, addedResources)

        // Verify the aapt:attr was replaced with a reference
        val resultText = sourceFile.readText(Charsets.UTF_8)
        assertTrue(
            resultText.contains($$"@drawable/$test_icon__0"),
            "Expected drawable reference, got: $resultText"
        )

        // Verify the aapt:attr element was removed from the source
        assertFalse(
            resultText.contains("aapt:attr"),
            "Expected aapt:attr to be removed from source, got: $resultText"
        )

        // Verify comment is preserved
        assertContains(resultText, "Placeholder comment to ensure processor handles comments")

        // Verify aapt namespace was removed
        assertFalse(resultText.contains("xmlns:aapt"), "Expected aapt namespace to be removed from source, got: $resultText")

        // Verify the extracted file was created
        assertTrue(addedResources.isNotEmpty(), "Expected extracted drawable file")
        val extractedFile = addedResources.last()
        assertTrue(extractedFile.exists(), "Extracted file should exist on disk")

        // Verify the extracted file contains the gradient
        val extractedContent = extractedFile.readText(Charsets.UTF_8)
        assertContains(extractedContent, "gradient")
        assertContains(extractedContent, "#FF0000")
    }

    @Test
    fun `process handles multiple aapt attrs in same file`() {
        val addedResources = mutableSetOf<File>()
        val xmlContent = """<?xml version="1.0" encoding="UTF-8"?>
            <!--
                Placeholder comment to ensure processor handles comments
            -->
            <vector xmlns:aapt="http://schemas.android.com/aapt"
                    xmlns:android="http://schemas.android.com/apk/res/android">
                <path>
                    <aapt:attr name="android:fillColor">
                        <gradient android:startColor="#FF0000"/>
                    </aapt:attr>
                </path>
                <path>
                    <aapt:attr name="android:fillColor">
                        <gradient android:startColor="#00FF00"/>
                    </aapt:attr>
                </path>
            </vector>
        """.trimIndent()

        val (sourceFile, _) = setupAndProcess(xmlContent, addedResources)

        // Two extracted files should have been created
        assertTrue(
            addedResources.size >= 2,
            "Expected at least 2 extracted files, got ${addedResources.size}"
        )

        val resultText = sourceFile.readText(Charsets.UTF_8)
        assertContains(resultText, $$"$test_icon__0")
        assertContains(resultText, $$"$test_icon__1")

        // Verify all aapt:attr elements were removed from the source
        assertFalse(
            resultText.contains("aapt:attr"),
            "Expected all aapt:attr elements to be removed from source, got: $resultText"
        )
    }

    @Test
    fun `process skips elements without xmlns aapt`() {
        val addedResources = mutableSetOf<File>()
        val xmlContent = """<?xml version="1.0" encoding="UTF-8"?>
            <!--
                Placeholder comment to ensure processor handles comments
            -->
            <vector xmlns:android="http://schemas.android.com/apk/res/android">
                <path android:fillColor="#FF0000"/>
            </vector>
        """.trimIndent()

        setupAndProcess(xmlContent, addedResources)

        // No files should have been extracted
        assertEquals(1, addedResources.size, "Expected no extracted files when no aapt namespace")
    }

    @Test
    fun `process extracts macros whose namespace is written with a character reference`() {
        val addedResources = mutableSetOf<File>()

        setupAndProcess(
            """<layer-list xmlns:android="http://schemas.android.com/apk/res/android"
                xmlns:aapt="http://schemas.android.com&#47;aapt">
                <item><aapt:attr name="android:drawable"><shape/></aapt:attr></item>
            </layer-list>""",
            addedResources
        )

        assertEquals(2, addedResources.size, "$addedResources")
    }

    @Test
    fun `process leaves values files alone and still extracts from drawables`() {
        val resDir = tempDir.resolve("res_${System.nanoTime()}")
        val aaptXml = { root: String ->
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<$root xmlns:aapt=\"http://schemas.android.com/aapt\"\n" +
                "        xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                "    <path>\n" +
                "        <aapt:attr name=\"android:fillColor\">\n" +
                "            <gradient android:startColor=\"#FF0000\"/>\n" +
                "        </aapt:attr>\n" +
                "    </path>\n" +
                "</$root>"
        }
        val valuesFiles = listOf("values/colors.xml", "values-night-v31/colors.xml").map { path ->
            resDir.resolve(path).also {
                it.parentFile.mkdirs()
                it.writeText(aaptXml("resources"), Charsets.UTF_8)
            }
        }
        val valuesBytes = valuesFiles.map { it.readBytes() }
        val drawable = resDir.resolve("drawable/test_icon.xml").also {
            it.parentFile.mkdirs()
            it.writeText(aaptXml("vector"), Charsets.UTF_8)
        }

        val modified = (valuesFiles + drawable).toMutableSet()
        AaptMacroProcessor(
            get = { path -> resDir.resolve(path.removePrefix("res/")).also { it.parentFile.mkdirs() } },
            modifiedResResources = modified
        ).process()

        valuesFiles.zip(valuesBytes).forEach { (file, bytes) ->
            assertTrue(file.readBytes().contentEquals(bytes), "Expected $file to be left byte-identical")
        }
        val extracted = modified - valuesFiles.toSet() - drawable
        assertEquals(listOf(resDir.resolve($$"drawable/$test_icon__0.xml")), extracted.toList())
        assertEquals(listOf($$"$test_icon__0.xml", "test_icon.xml"), resDir.resolve("drawable").list()!!.sorted())
        assertFalse(drawable.readText(Charsets.UTF_8).contains("aapt:attr"))
        assertContains(drawable.readText(Charsets.UTF_8), $$"@drawable/$test_icon__0")
    }

    @Test
    fun `process leaves raw files alone`() {
        val macros = """<vector xmlns:aapt="http://schemas.android.com/aapt"><aapt:attr name="a"><b/></aapt:attr></vector>"""
        val rawFiles = mapOf("res/raw/macros.xml" to macros, "res/raw-de/text.xml" to "<not closed").map { (path, text) ->
            tempDir.resolve(path).apply {
                parentFile.mkdirs()
                writeText(text)
            }
        }
        val resources = rawFiles.toMutableSet()

        AaptMacroProcessor(tempDir::resolve, resources).process()

        assertEquals(rawFiles.toSet(), resources)
        assertEquals(macros, rawFiles.first().readText())
    }

    @Test
    fun `process keeps the macros of files of the same name apart`() {
        val resDir = tempDir.resolve("res_${System.nanoTime()}")
        val files = listOf(
            Triple("drawable", "#FFFFFF", $$"@drawable/$icon__0"),
            Triple("drawable-night", "#000000", $$"@drawable/$icon__0"),
            Triple("drawable-anydpi-v26", "#FF0000", $$"@drawable/$icon__0"),
            Triple("mipmap-anydpi-v26", "#00FF00", $$"@mipmap/$icon__0")
        )
        val sources = files.map { (directory, color) -> writeGradientVector(resDir.resolve("$directory/icon.xml"), color) }

        val modified = sources.toMutableSet()
        AaptMacroProcessor({ path -> resDir.resolve(path.removePrefix("res/")) }, modified).process()

        // aapt2 gives an extracted file the type and the configuration of the file it was in.
        val extracted = files.map { (directory) -> resDir.resolve($$"$$directory/$icon__0.xml") }
        files.forEachIndexed { index, (_, color, reference) ->
            assertContains(extracted[index].readText(), color)
            assertContains(sources[index].readText(), "android:fillColor=\"$reference\"")
        }
        assertEquals(sources + extracted, modified.toList())
    }

    @Test
    fun `process extracts nested macros of any attribute`() {
        val xmlContent = """
            <animated-vector xmlns:aapt="http://schemas.android.com/aapt"
                    xmlns:android="http://schemas.android.com/apk/res/android">
                <aapt:attr name="android:drawable">
                    <vector android:width="24dp"/>
                </aapt:attr>
                <target android:name="path">
                    <aapt:attr name="android:animation">
                        <objectAnimator android:duration="100">
                            <aapt:attr name="android:interpolator">
                                <pathInterpolator android:pathData="M 0,0 L 1,1"/>
                            </aapt:attr>
                        </objectAnimator>
                    </aapt:attr>
                </target>
            </animated-vector>
        """.trimIndent()

        val (sourceFile, resDir) = setupAndProcess(xmlContent, mutableSetOf())

        // The interpolator comes before the animator it is nested in.
        val source = sourceFile.readText()
        val (vector, interpolator, animator) = (0..2).map { resDir.resolve($$"drawable/$test_icon__$$it.xml").readText() }
        assertContains(source, $$"android:drawable=\"@drawable/$test_icon__0\"")
        assertContains(source, $$"android:animation=\"@drawable/$test_icon__2\"")
        assertContains(vector, "<vector")
        assertContains(interpolator, "<pathInterpolator")
        assertContains(animator, "<objectAnimator")
        assertContains(animator, $$"android:interpolator=\"@drawable/$test_icon__1\"")
        listOf(source, animator).forEach { assertFalse(it.contains("aapt:attr"), "Expected no macro to be left, got: $it") }
    }

    @Test
    fun `process extracts the macros of another package to the package of the app`() {
        val packagesDir = tempDir.resolve("packages_${System.nanoTime()}")
        val source = writeGradientVector(packagesDir.resolve("other/res/drawable-night/icon.xml"), "#000000")

        val modified = mutableSetOf(source)
        AaptMacroProcessor({ path -> packagesDir.resolve("app/$path") }, modified).process()

        val extracted = packagesDir.resolve($$"app/res/drawable-night/$icon__0.xml")
        assertContains(extracted.readText(), "#000000")
        assertContains(source.readText(), $$"@drawable/$icon__0")
        assertEquals(listOf(source, extracted), modified.toList())
    }

    // ==================== UTF-8 encoding tests ====================

    @Test
    fun `process writes extracted files in UTF-8`() {
        val addedResources = mutableSetOf<File>()
        // Use a non-ASCII character in an attribute value inside the aapt:attr
        val xmlContent = """<?xml version="1.0" encoding="UTF-8"?>
            <!--
                Placeholder comment to ensure processor handles comments
            -->
            <vector xmlns:aapt="http://schemas.android.com/aapt"
                    xmlns:android="http://schemas.android.com/apk/res/android">
                <path>
                    <aapt:attr name="android:drawable">
                        <shape android:label="café"/>
                    </aapt:attr>
                </path>
            </vector>
        """.trimIndent()

        setupAndProcess(xmlContent, addedResources)

        // Find the extracted file
        val extractedFile = addedResources.last()
        val bytes = extractedFile.readBytes()

        // é (U+00E9) in UTF-8 is 0xC3 0xA9
        val eAcuteUtf8 = byteArrayOf(0xC3.toByte(), 0xA9.toByte())
        assertTrue(
            containsSubArray(bytes, eAcuteUtf8),
            "Expected UTF-8 bytes C3 A9 for é in extracted file, bytes: ${bytes.hex()}"
        )
    }

    @Test
    fun `process writes extracted file containing U+2190 in UTF-8`() {
        val addedResources = mutableSetOf<File>()
        val xmlContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<vector xmlns:aapt=\"http://schemas.android.com/aapt\"\n" +
            "        xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
            "    <path>\n" +
            "        <aapt:attr name=\"android:drawable\">\n" +
            "            <shape android:label=\"\u2190 back\"/>\n" +
            "        </aapt:attr>\n" +
            "    </path>\n" +
            "</vector>"

        setupAndProcess(xmlContent, addedResources)

        val extractedFile = addedResources.last()
        val bytes = extractedFile.readBytes()

        // ← (U+2190) in UTF-8 is E2 86 90
        val arrowUtf8 = byteArrayOf(0xE2.toByte(), 0x86.toByte(), 0x90.toByte())
        val corruptedArrow = byteArrayOf(0xE2.toByte(), 0x86.toByte(), 0x3F.toByte())

        assertTrue(
            containsSubArray(bytes, arrowUtf8),
            "Expected UTF-8 bytes E2 86 90 for U+2190, bytes: ${bytes.hex()}"
        )
        assertFalse(
            containsSubArray(bytes, corruptedArrow),
            "Found corrupted bytes E2 86 3F — UTF-8 was not used"
        )
    }

    @Test
    fun `emulate Windows default charset corruption for extracted file and verify fix`() {
        // Demonstrate that writing via Windows-1252 corrupts, but the fixed
        // processor (which uses UTF-8) does not.
        val testContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<shape label=\"\u2190 back\"/>"

        // Step 1: Write UTF-8.
        val corruptedFile = tempDir.resolve("corrupted_aapt.xml")
        corruptedFile.writeText(testContent, Charsets.UTF_8)

        // Step 2: Emulate Windows-1252 round-trip.
        val windows1252 = charset("Windows-1252")
        val readVia1252 = corruptedFile.readText(windows1252)
        corruptedFile.writeText(readVia1252, windows1252)

        // Step 3: Verify corruption.
        val corruptedBytes = corruptedFile.readBytes()
        val corruptedArrow = byteArrayOf(0xE2.toByte(), 0x86.toByte(), 0x3F.toByte())
        assertTrue(
            containsSubArray(corruptedBytes, corruptedArrow),
            "Expected corruption (E2 86 3F) when emulating Windows-1252, bytes: ${corruptedBytes.hex()}"
        )

        // Step 4: Now run the actual fixed processor and verify no corruption.
        val addedResources = mutableSetOf<File>()
        val xmlContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<vector xmlns:aapt=\"http://schemas.android.com/aapt\"\n" +
            "        xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
            "    <path>\n" +
            "        <aapt:attr name=\"android:drawable\">\n" +
            "            <shape android:label=\"\u2190 back\"/>\n" +
            "        </aapt:attr>\n" +
            "    </path>\n" +
            "</vector>"

        setupAndProcess(xmlContent, addedResources)

        val extractedFile = addedResources.last()
        val fixedBytes = extractedFile.readBytes()
        val arrowUtf8 = byteArrayOf(0xE2.toByte(), 0x86.toByte(), 0x90.toByte())

        assertTrue(
            containsSubArray(fixedBytes, arrowUtf8),
            "Expected correct UTF-8 bytes E2 86 90, bytes: ${fixedBytes.hex()}"
        )
        assertFalse(
            containsSubArray(fixedBytes, corruptedArrow),
            "Found corrupted bytes E2 86 3F in extracted file — UTF-8 was not used"
        )
    }

    // ==================== Helpers ====================

    private fun writeGradientVector(file: File, color: String) = file.apply {
        parentFile.mkdirs()
        writeText(
            """
            <vector xmlns:aapt="http://schemas.android.com/aapt"
                    xmlns:android="http://schemas.android.com/apk/res/android">
                <path>
                    <aapt:attr name="android:fillColor">
                        <gradient android:startColor="$color"/>
                    </aapt:attr>
                </path>
            </vector>
            """.trimIndent()
        )
    }

    private fun setupAndProcess(
        xmlContent: String,
        addedResources: MutableSet<File>
    ): Pair<File, File> {
        val resDir = tempDir.resolve("res_${System.nanoTime()}")
        val drawableDir = resDir.resolve("drawable")
        drawableDir.mkdirs()

        val sourceFile = drawableDir.resolve("test_icon.xml")
        sourceFile.writeText(xmlContent, Charsets.UTF_8)

        addedResources.add(sourceFile)
        val processor = AaptMacroProcessor(
            get = { path ->
                resDir.resolve(path.removePrefix("res/")).also { it.parentFile.mkdirs() }
            },
            modifiedResResources = addedResources
        )

        processor.process()
        return Pair(sourceFile, resDir)
    }

    private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.size > haystack.size) return false
        for (i in 0..haystack.size - needle.size) {
            if (haystack.sliceArray(i until i + needle.size).contentEquals(needle)) return true
        }
        return false
    }

    private fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }
}
