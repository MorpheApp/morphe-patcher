/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.xml

import app.morphe.patcher.patch.readXml
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.coder.ArsclibResourceCoder
import app.morphe.patcher.resource.coder.ResourceTestApk
import app.morphe.patcher.util.Document
import app.morphe.patcher.xml.ResourceXml
import app.morphe.patcher.xml.XmlElement
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.value.DataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.w3c.dom.Element
import java.io.File
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class ResourceXmlTest {
    @TempDir
    private lateinit var tempDir: File
    private lateinit var apk: File

    /** Closed after each test, as an open coder keeps the input APK open, which Windows cannot delete. */
    private val coders = mutableListOf<ArsclibResourceCoder>()

    @BeforeEach
    fun setUp() {
        apk = ResourceTestApk.build(tempDir)
    }

    @AfterEach
    fun tearDown() = coders.forEach(ArsclibResourceCoder::close)

    /** @param onRequest Whether resources are decoded on request, or all of them up front. */
    private fun coder(name: String = "working", input: File = apk, onRequest: Boolean = true) =
        ArsclibResourceCoder(tempDir.resolve(name).apply { mkdirs() }, input).also(coders::add).apply {
            decodeResources(onRequest)
        }

    private val ArsclibResourceCoder.packageDirectory get() = packageDirectories.getValue("com.test.app")

    private fun ArsclibResourceCoder.xml(path: String, copy: Boolean = true): ResourceXml =
        assertNotNull(openXml(path, null, copy), "$path can be opened")

    /** Encodes the resources of [coder], and opens the result with a coder of its own. */
    private fun encodeAndReopen(coder: ArsclibResourceCoder, name: String = "out"): ArsclibResourceCoder {
        val output = coder.encodeResources(tempDir.resolve(name).apply { mkdirs() })
        return coder("$name-decoded", output)
    }

    private fun XmlElement.describe(): String = buildString {
        append(tag)
        attributeNames.filter { !it.startsWith("xmlns") }.sorted().forEach { append(" $it=${attribute(it)}") }
        if (children.isEmpty()) append(" text=$text")
        children.forEach { append(" [").append(it.describe()).append("]") }
    }

    @Test
    fun `a compiled file reads as its decoded text`() {
        val coder = coder()
        val element = coder.xml("res/layout/main.xml").use { it.root.describe() }

        val decoded = Document(coder.getFile("res/layout/main.xml")).use { document ->
            val root = document.documentElement
            (0 until root.attributes.length).associate { root.attributes.item(it).nodeName to root.attributes.item(it).nodeValue }
        }
        assertEquals("LinearLayout android:id=@id/existing_view android:text=@string/hello text=", element)
        assertEquals("@id/existing_view", decoded["android:id"])
        assertEquals("@string/hello", decoded["android:text"])
    }

    @Test
    fun `a compiled file is edited without decoding it`() {
        val coder = coder()
        coder.xml("res/values/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", "added")
                text = "Added"
            }
        }
        coder.xml("res/layout/main.xml").use { layout ->
            layout.root.setAttribute("android:text", "@string/keep")
            layout.root.setAttribute("android:orientation", "vertical")
            layout.root.appendChild("TextView") {
                setAttribute("android:id", "@+id/added_view")
                setAttribute("android:text", "@string/added")
                setAttribute("android:layout_width", "match_parent")
            }
            layout.root.insertChild(0, "View") {
                setAttribute("android:id", "@id/existing_view")
            }
        }
        assertFalse(coder.packageDirectory.resolve("res/layout/main.xml").exists(), "the layout is not decoded")
        assertFalse(coder.workingDir.resolve("AndroidManifest.xml").exists(), "the manifest is not decoded")

        val output = encodeAndReopen(coder)
        output.xml("res/layout/main.xml").use { layout ->
            assertEquals(
                "LinearLayout android:id=@id/existing_view android:orientation=vertical android:text=@string/keep " +
                        "[View android:id=@id/existing_view text=] " +
                        // The decoder writes -1 as fill_parent, the first name it has.
                        "[TextView android:id=@id/added_view android:layout_width=fill_parent android:text=@string/added text=]",
                layout.root.describe()
            )
        }
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Added", strings.resourceOrNull("added")?.text)
            assertEquals("Hello", strings.resourceOrNull("hello")?.text)
        }
    }

    /** Attributes that take any type of value, only strings, and none that Android knows. */
    @ParameterizedTest
    @ValueSource(strings = ["android:value", "android:name", "plain"])
    fun `text that looks like another value stays text`(attribute: String) {
        val texts = listOf("1234567890", "true", "1.5", "#fff", "@word", "?word", "@string/hello", "\\", "\\n", "a\\b")
        val coder = coder()
        coder.xml("AndroidManifest.xml").use { manifest ->
            texts.forEachIndexed { index, text ->
                manifest.root.appendChild("meta-data") {
                    setAttribute("id", "original$index")
                    setAttribute(attribute, if (text[0].isLetter() && text != "true") text else "\\$text")
                }
            }
            // Setting what was read changes nothing, however often that is done.
            texts.indices.forEach { index ->
                val original = manifest.elementByAttribute("id", "original$index")
                manifest.root.appendCopy(original).setAttribute("id", "copy$index")
            }
        }
        // Writes the manifest out as text, which is encoded again.
        coder.getFile("AndroidManifest.xml")

        val output = coder.encodeResources(tempDir.resolve("out").apply { mkdirs() })
        val encoded = ApkModule.loadApkFile(output).use { module ->
            module.androidManifest.manifestElement.getElements("meta-data").asSequence().associate { element ->
                val value = element.attributes.asSequence().single { it.getName(false) != "id" }
                element.searchAttributeByName("id").dataAsString to (value.dataType to value.dataAsString)
            }
        }
        texts.forEachIndexed { index, text ->
            assertEquals(DataType.STRING to text, encoded["original$index"])
            assertEquals(DataType.STRING to text, encoded["copy$index"])
        }
    }

    @Test
    fun `an attribute Android does not know fails when it is set`() {
        coder().xml("res/layout/main.xml").use { layout ->
            assertFailsWith<PatchException> { layout.root.setAttribute("android:notAnAttribute", "1") }
            assertNull(layout.root.attribute("android:notAnAttribute"))
        }
    }

    @Test
    fun `a reference to a resource nothing adds fails when the APK is written`() {
        val coder = coder()
        coder.xml("res/layout/main.xml").use { layout ->
            layout.root.setAttribute("android:text", "@string/missing")
            assertEquals("@string/missing", layout.root.attribute("android:text"))
        }
        val exception = assertFailsWith<PatchException> {
            coder.encodeResources(tempDir.resolve("out").apply { mkdirs() })
        }
        assertTrue("@string/missing" in exception.message.orEmpty())
    }

    @Test
    fun `values read as their decoded file`() {
        val coder = coder()
        listOf(
            "res/values/strings.xml",
            "res/values-de/strings.xml",
            "res/values/colors.xml",
            "res/values/styles.xml",
            "res/values/arrays.xml",
            "res/values/plurals.xml",
            "res/values/attrs.xml"
        ).forEach { path ->
            // Two resources share a file, which either of them can be decoded for, depending on the order
            // the table lists them in, so they are left out.
            fun ResourceXml.describe() = root.children.filter { it.attribute("name")?.startsWith("shared_") != true }.map { it.describe() }
            val fromTable = coder.xml(path).use { it.describe() }

            // Decoded in a working directory of its own, as decoding it here would make it a text file.
            val textCoder = coder("text-${path.replace('/', '-')}")
            assertTrue(textCoder.getFile(path).isFile)
            val fromText = textCoder.xml(path).use { it.describe() }
            assertEquals(fromText, fromTable, path)
        }
    }

    @ParameterizedTest(name = "on request: {0}")
    @ValueSource(booleans = [true, false])
    fun `strings of arrays and plurals are escaped as strings of strings files are`(onRequest: Boolean) {
        val coder = coder(onRequest = onRequest)
        coder.xml("res/values/arrays.xml").use { arrays ->
            val quotes = arrays.resourceOrNull("quotes")!!
            assertEquals(listOf("It\\'s \\\"q\\\"", "plain"), quotes.children.map { it.text })
            quotes.appendChild("item") { text = "Don\\'t" }
        }
        coder.xml("res/values/plurals.xml").use { plurals ->
            val one = plurals.resourceOrNull("count")!!.children.first()
            assertEquals("It\\'s one", one.text)
            one.text = "It\\'s just one"
        }

        // Read escaped again, so the table holds them unescaped: an escape left in would be escaped twice.
        val output = encodeAndReopen(coder)
        output.xml("res/values/arrays.xml").use { arrays ->
            assertEquals(
                listOf("It\\'s \\\"q\\\"", "plain", "Don\\'t"),
                arrays.resourceOrNull("quotes")!!.children.map { it.text }
            )
        }
        output.xml("res/values/plurals.xml").use { plurals ->
            assertEquals(
                listOf("It\\'s just one", "It\\'s many"),
                plurals.resourceOrNull("count")!!.children.map { it.text }
            )
        }
    }

    @ParameterizedTest(name = "on request: {0}")
    @ValueSource(booleans = [true, false])
    fun `strings a patch writes to a decoded arrays file are unescaped`(onRequest: Boolean) {
        val coder = coder(onRequest = onRequest)
        val file = coder.getFile("res/values/arrays.xml")
        val decoded = file.readText()
        assertTrue("It\\'s \\\"q\\\"" in decoded, decoded)
        file.writeText(decoded.replace("<item>plain</item>", "<item>Don\\'t</item>"))

        val output = encodeAndReopen(coder)
        output.xml("res/values/arrays.xml").use { arrays ->
            assertEquals(
                listOf("It\\'s \\\"q\\\"", "Don\\'t"),
                arrays.resourceOrNull("quotes")!!.children.map { it.text }
            )
        }
    }

    @Test
    fun `values are changed, removed and added`() {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            assertEquals("It\\'s \\\"quoted\\\"", strings.resourceOrNull("escaped")?.text)
            strings.resourceOrNull("hello")!!.text = "Hi"
            strings.resourceOrNull("escaped")!!.text = "It\\'s"
        }
        coder.xml("res/values-de/strings.xml").use { strings -> strings.resourceOrNull("keep")!!.remove() }
        coder.xml("res/values/colors.xml").use { colors ->
            colors.root.appendChild("color") {
                setAttribute("name", "added_color")
                text = "#ff00ff00"
            }
        }
        coder.xml("res/values/styles.xml").use { styles ->
            styles.resourceOrNull("S")!!.appendChild("item") {
                setAttribute("name", "android:windowBackground")
                text = "@color/added_color"
            }
        }
        coder.xml("res/values/arrays.xml").use { arrays ->
            val array = arrays.resourceOrNull("arr")!!
            array.removeChildren()
            array.appendChild("item") { text = "three" }
        }
        assertTrue(coder.packageDirectory.resolve("res").walkTopDown().none { it.isFile }, "nothing is decoded")

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Hi", strings.resourceOrNull("hello")?.text)
            assertEquals("It\\'s", strings.resourceOrNull("escaped")?.text)
            assertEquals("Keep", strings.resourceOrNull("keep")?.text)
        }
        output.xml("res/values-de/strings.xml").use { strings ->
            assertNull(strings.resourceOrNull("keep"))
            assertEquals("Hallo", strings.resourceOrNull("hello")?.text)
        }
        output.xml("res/values/colors.xml").use { colors -> assertEquals("#ff00ff00", colors.resourceOrNull("added_color")?.text) }
        output.xml("res/values/styles.xml").use { styles ->
            // Items are encoded in the order of their attribute ids, which puts those of Android first.
            assertEquals(
                "style name=S [item name=android:windowBackground text=@color/added_color] [item name=myAttr text=@color/accent]",
                styles.resourceOrNull("S")?.describe()
            )
        }
        output.xml("res/values/arrays.xml").use { arrays ->
            assertEquals("string-array name=arr [item text=three]", arrays.resourceOrNull("arr")?.describe())
        }
    }

    @Test
    fun `removing every child of the root removes the resources`() {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            strings.root.removeChildren()
            strings.root.appendChild("string") {
                setAttribute("name", "hello")
                text = "Hi"
            }
        }

        coder.xml("res/values/strings.xml").use { strings ->
            assertEquals(listOf("hello" to "Hi"), strings.root.children.map { it.attribute("name") to it.text })
        }
        val written = Document(coder.getFile("res/values/strings.xml")).use { document ->
            document.getElementsByTagName("string").let { nodes ->
                (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("name") }
            }
        }
        assertEquals(listOf("hello"), written)
    }

    /** @param loadAll Whether every resource of the file is loaded before they are looked up. */
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `renamed, added and removed resources are found by their current name`(loadAll: Boolean) {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            // Listing the children loads every resource of the file.
            if (loadAll) assertTrue(strings.root.children.size > 1, "every resource is loaded")
            assertEquals("Hello", strings.resourceOrNull("hello")?.text)

            strings.resourceOrNull("hello")!!.setAttribute("name", "greeted")
            assertNull(strings.resourceOrNull("hello"), "a renamed resource no longer answers to its old name")
            assertEquals("Hello", strings.resourceOrNull("greeted")?.text)

            strings.root.appendChild("string") {
                setAttribute("name", "hello")
                text = "NewHello"
            }
            assertEquals("NewHello", strings.resourceOrNull("hello")?.text)

            strings.resourceOrNull("keep")!!.remove()
            assertNull(strings.resourceOrNull("keep"), "a removed resource is not found")

            strings.resourceOrNull("styled")!!.remove()
            strings.root.appendChild("string") {
                setAttribute("name", "styled")
                text = "Restyled"
            }
            assertEquals("Restyled", strings.resourceOrNull("styled")?.text, "a resource added in place of a removed one is found")
        }

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Hello", strings.resourceOrNull("greeted")?.text)
            assertEquals("NewHello", strings.resourceOrNull("hello")?.text)
            assertNull(strings.resourceOrNull("keep"))
            assertEquals("Restyled", strings.resourceOrNull("styled")?.text)
        }
    }

    @Test
    fun `a resource renamed to the name of one not loaded yet replaces it`() {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            strings.resourceOrNull("hello")!!.setAttribute("name", "app_name")
            assertEquals("Hello", strings.resourceOrNull("app_name")?.text)

            val names = strings.root.children.map { it.attribute("name") }
            assertEquals(listOf("app_name", "keep", "styled", "escaped"), names, "the resource it replaces is not loaded")
            assertEquals("Hello", strings.resourceOrNull("app_name")?.text)
        }

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Hello", strings.resourceOrNull("app_name")?.text)
            assertNull(strings.resourceOrNull("hello"))
        }
    }

    /** @param loadAll Whether every resource of the file is loaded before they are looked up. */
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a resource added before the one of its name is renamed is kept`(loadAll: Boolean) {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            if (loadAll) assertTrue(strings.root.children.size > 1, "every resource is loaded")
            val original = strings.resourceOrNull("hello")!!
            strings.root.appendChild("string") {
                setAttribute("name", "hello")
                text = "NewHello"
            }
            original.setAttribute("name", "greeted")
            assertEquals("NewHello", strings.resourceOrNull("hello")?.text)
        }

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Hello", strings.resourceOrNull("greeted")?.text)
            assertEquals("NewHello", strings.resourceOrNull("hello")?.text)
        }
    }

    @Test
    fun `a values file of a new configuration is added`() {
        val coder = coder()
        coder.xml("res/values-night/colors.xml", copy = false).use { colors ->
            colors.root.appendChild("color") {
                setAttribute("name", "accent")
                text = "#ff0000ff"
            }
        }
        coder.xml("res/values-mcc1001/colors.xml", copy = false).use { colors ->
            colors.root.appendChild("color") {
                setAttribute("name", "accent")
                text = "#ff00ffff"
            }
        }
        assertNull(coder.openXml("res/values-fr/strings.xml", null, true), "a configuration the APK lacks cannot be read")

        val output = encodeAndReopen(coder)
        output.xml("res/values-night/colors.xml").use { assertEquals("#ff0000ff", it.resourceOrNull("accent")?.text) }
        output.xml("res/values-mcc1001/colors.xml").use { assertEquals("#ff00ffff", it.resourceOrNull("accent")?.text) }
        output.xml("res/values/colors.xml").use { assertEquals("#ffff0000", it.resourceOrNull("accent")?.text) }
    }

    @Test
    fun `what a document changed is written out when the file is read`() {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            strings.resourceOrNull("hello")!!.text = "Hi"
            strings.resourceOrNull("keep")!!.remove()
        }
        coder.xml("res/layout/main.xml").use { layout -> layout.root.setAttribute("android:text", "@string/keep") }
        coder.xml("AndroidManifest.xml").use { manifest -> manifest.root.setAttribute("android:versionName", "2.0") }

        val strings = coder.getFile("res/values/strings.xml").readText()
        assertTrue("<string name=\"hello\">Hi</string>" in strings, strings)
        assertFalse("name=\"keep\"" in strings, strings)
        assertTrue("<string name=\"app_name\">Test</string>" in strings, strings)
        assertTrue("android:text=\"@string/keep\"" in coder.getFile("res/layout/main.xml").readText())
        assertTrue("android:versionName=\"2.0\"" in coder.getFile("AndroidManifest.xml").readText())

        // From now on the files are read as text.
        coder.xml("res/values/strings.xml").use { assertEquals("Hi", it.resourceOrNull("hello")?.text) }

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { strings ->
            assertEquals("Hi", strings.resourceOrNull("hello")?.text)
            assertNull(strings.resourceOrNull("keep"))
        }
        output.xml("res/layout/main.xml").use { assertEquals("@string/keep", it.root.attribute("android:text")) }
        output.xml("AndroidManifest.xml").use { assertEquals("2.0", it.root.attribute("android:versionName")) }
    }

    @Test
    fun `decode writes out the documents it matches`() {
        val coder = coder()
        coder.xml("res/layout/main.xml").use { layout -> layout.root.setAttribute("android:text", "@string/keep") }
        assertEquals(listOf("res/layout/main.xml"), coder.decode(listOf("res/layout/*")))
        assertTrue("@string/keep" in coder.getFile("res/layout/main.xml").readText())
    }

    @Test
    fun `the manifest is edited in its binary form`() {
        val coder = coder()
        coder.xml("AndroidManifest.xml").use { manifest ->
            assertEquals("com.test.app", manifest.root.attribute("package"))
            manifest.elements("application").single().apply {
                setAttribute("android:label", "@string/added")
                appendChild("activity") { setAttribute("android:name", "app.morphe.Activity") }
            }
            manifest.root.insertChild(0, "uses-permission") { setAttribute("android:name", "android.permission.INTERNET") }
        }
        coder.xml("res/values/strings.xml", copy = false).use { strings ->
            strings.root.appendChild("string") {
                setAttribute("name", "added")
                text = "Label"
            }
        }

        val output = encodeAndReopen(coder)
        assertFalse(coder.workingDir.resolve("AndroidManifest.xml").exists(), "the manifest is not decoded")
        output.xml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").single()
            assertEquals("@string/added", application.attribute("android:label"))
            assertEquals("app.morphe.Activity", application.children.single().attribute("android:name"))
            assertEquals("android.permission.INTERNET", manifest.root.children.first().attribute("android:name"))
        }
    }

    @Test
    fun `a manifest no patch changed stays as it is`() {
        val coder = coder()
        coder.xml("AndroidManifest.xml").use { assertEquals("com.test.app", it.root.attribute("package")) }
        val output = coder.encodeResources(tempDir.resolve("out").apply { mkdirs() })

        fun manifestBytes(file: File) = ApkModule.loadApkFile(file).use { module ->
            module.zipEntryMap.getInputSource("AndroidManifest.xml").openStream().readBytes()
        }
        assertContentEquals(manifestBytes(apk), manifestBytes(output))
    }

    @Test
    fun `elements are copied from XML read from a stream`() {
        val coder = coder()
        val source = """
            <FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
                xmlns:yt="http://schemas.android.com/apk/res-auto"
                xmlns:tools="http://schemas.android.com/tools">
                <TextView android:id="@+id/copied" android:text="@string/hello" yt:myAttr="@color/accent"
                    tools:text="Preview">Text &amp; more</TextView>
            </FrameLayout>
        """.trimIndent()

        TextXmlDocument.read(source.byteInputStream()).use { snippet ->
            coder.xml("res/layout/main.xml").use { layout ->
                layout.root.appendCopy(snippet.root.children.single())
            }
        }

        val output = encodeAndReopen(coder)
        output.xml("res/layout/main.xml").use { layout ->
            val copied = layout.root.children.single()
            assertEquals("@id/copied", copied.attribute("android:id"))
            assertEquals("@string/hello", copied.attribute("android:text"))
            assertEquals("@color/accent", copied.attribute("app:myAttr"))
            assertNull(copied.attribute("tools:text"))
            assertEquals("Text & more", copied.text)
        }
    }

    @Test
    fun `text files are read and written as text`() {
        val coder = coder()
        val file = coder.packageDirectory.resolve("res/xml/added.xml")
        file.parentFile.mkdirs()
        file.writeText(
            """<?xml version="1.0" encoding="utf-8"?>
            <!-- A header -->
            <PreferenceScreen xmlns:android="http://schemas.android.com/apk/res/android">
                <!-- A comment -->
                <Preference android:key="a" android:title="A &amp; B"/>
            </PreferenceScreen>
            """.trimIndent()
        )

        coder.xml("res/xml/added.xml").use { xml ->
            xml.root.insertChild(0, "Preference") { setAttribute("android:key", "first") }
            assertEquals("A & B", xml.elementByAttribute("android:key", "a").attribute("android:title"))
        }

        val text = file.readText()
        assertTrue(text.indexOf("<!-- A header -->") in 0 until text.indexOf("<PreferenceScreen"), text)
        assertTrue("<!-- A comment -->" in text, text)
        assertTrue("android:title=\"A &amp; B\"" in text, text)
        assertTrue(text.indexOf("first") < text.indexOf("\"a\""), text)
    }

    @Test
    fun `a document cannot be opened twice or used after it is closed`() {
        val coder = coder()
        val document = coder.xml("res/layout/main.xml")
        assertFailsWith<IllegalStateException> { coder.openXml("res/layout/main.xml", null, true) }
        val root = document.root
        document.close()
        assertFailsWith<IllegalStateException> { root.tag }
    }

    @Test
    fun `a file that cannot be read can be opened once it is fixed`() {
        val coder = coder()
        val file = coder.packageDirectory.resolve("res/xml/added.xml")
        file.parentFile.mkdirs()
        file.writeText("<broken>")
        assertFails { coder.openXml("res/xml/added.xml", null, true) }

        file.writeText("<fixed/>")
        coder.xml("res/xml/added.xml").use { assertEquals("fixed", it.root.tag) }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `a values file is only created to add resources`(onRequest: Boolean) {
        val coder = coder(onRequest = onRequest)
        val path = "res/values-ja/strings.xml"
        assertNull(coder.openXml(path, null, true))
        assertFalse(coder.packageDirectory.resolve(path).exists())
        assertNotNull(coder.openXml(path, null, false)).use { assertTrue(it.root.children.isEmpty()) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["res/layout/main.xml", "res/xml/added.xml"])
    fun `an element is copied into itself`(path: String) {
        val coder = coder()
        coder.packageDirectory.resolve("res/xml/added.xml").apply { parentFile.mkdirs() }.writeText("<a/>")
        coder.xml(path).use { xml ->
            val child = xml.root.appendChild("child") { setAttribute("name", "1") }
            child.appendChild("grandchild").insertCopy(0, child)
            child.appendCopy(child)

            val copy = "child name=1 [grandchild text=]"
            val first = "grandchild [$copy]"
            assertEquals("child name=1 [$first] [child name=1 [$first]]", child.describe())
        }
    }

    @Test
    fun `values files are filled from several threads`() {
        val coder = coder()
        val locales = listOf("fr", "es", "it", "ja", "ko", "pt", "ru", "zh", "ar", "nl", "sv", "pl", "tr", "cs")
            .map { "res/values-$it/strings.xml" }
        val executor = Executors.newFixedThreadPool(4)
        try {
            locales.map { path ->
                executor.submit {
                    coder.xml(path, copy = false).use { strings ->
                        repeat(50) { index ->
                            strings.root.appendChild("string") {
                                setAttribute("name", "app_name")
                                text = "$path $index"
                            }
                        }
                    }
                }
            }.forEach { it.get() }
        } finally {
            executor.shutdown()
        }

        val output = encodeAndReopen(coder)
        locales.forEach { path ->
            output.xml(path).use { assertEquals("$path 49", it.resourceOrNull("app_name")?.text) }
        }
    }

    @Test
    fun `new resources get the same ids every time`() {
        fun patch(name: String): ByteArray {
            val coder = coder(name)
            coder.xml("res/values/strings.xml", copy = false).use { strings ->
                listOf("b_added", "a_added").forEach { added ->
                    strings.root.appendChild("string") {
                        setAttribute("name", added)
                        text = added
                    }
                }
            }
            coder.xml("res/layout/main.xml").use { layout ->
                layout.root.appendChild("View") { setAttribute("android:id", "@+id/added_view") }
            }
            val output = coder.encodeResources(tempDir.resolve("$name-out").apply { mkdirs() })
            return ApkModule.loadApkFile(output).use { it.zipEntryMap.getInputSource("resources.arsc").openStream().readBytes() }
        }
        assertContentEquals(patch("first"), patch("second"))
    }

    @Test
    fun `ids are declared by enums, flags and references of any attribute`() {
        val coder = coder()
        coder.xml("res/values/attrs.xml").use { attrs ->
            attrs.root.appendChild("attr") {
                setAttribute("name", "side")
                appendChild("enum") {
                    setAttribute("name", "left")
                    setAttribute("value", "1")
                }
            }
        }
        coder.xml("res/values/styles.xml").use { styles ->
            styles.resourceOrNull("S")!!.apply {
                appendChild("item") {
                    setAttribute("name", "side")
                    text = "left"
                }
                appendChild("item") {
                    setAttribute("name", "android:layout_below")
                    text = "@+id/in_style"
                }
            }
        }
        coder.xml("res/layout/main.xml").use { layout ->
            layout.root.appendChild("View") { setAttribute("android:layout_below", "@+id/in_layout") }
        }
        assertTrue(coder.packageDirectory.resolve("res").walkTopDown().none { it.isFile }, "nothing is decoded")

        val output = encodeAndReopen(coder)
        output.xml("res/values/ids.xml").use { ids ->
            assertTrue(listOf("left", "in_style", "in_layout").all { ids.resourceOrNull(it) != null })
        }
        output.xml("res/values/styles.xml").use { styles ->
            assertEquals(
                setOf("@color/accent", "left", "@id/in_style"),
                styles.resourceOrNull("S")!!.children.map { it.text }.toSet()
            )
        }
        output.xml("res/layout/main.xml").use {
            assertEquals("@id/in_layout", it.root.children.single().attribute("android:layout_below"))
        }
    }

    @Test
    fun `documents are kept when the resource table is built again`() {
        val coder = coder()
        coder.failIncrementalForTest = true
        coder.xml("res/values/strings.xml").use { it.resourceOrNull("hello")!!.text = "Hi" }
        coder.xml("res/layout/main.xml").use { layout ->
            layout.root.appendChild("View") { setAttribute("android:id", "@+id/added_view") }
        }
        coder.xml("AndroidManifest.xml").use { it.root.setAttribute("android:versionName", "2.0") }

        val output = encodeAndReopen(coder)
        output.xml("res/values/strings.xml").use { assertEquals("Hi", it.resourceOrNull("hello")?.text) }
        output.xml("res/layout/main.xml").use { assertEquals("@id/added_view", it.root.children.single().attribute("android:id")) }
        output.xml("AndroidManifest.xml").use { assertEquals("2.0", it.root.attribute("android:versionName")) }
    }

    @Test
    fun `a deleted file cannot be opened`() {
        val coder = coder()
        coder.xml("res/layout/main.xml").use { layout -> layout.root.setAttribute("android:text", "@string/keep") }
        coder.deleteFile("res/layout/main.xml")
        assertNull(coder.openXml("res/layout/main.xml", null, true))
    }

    @Test
    fun `a document of a DOM file reads the DOM changes`() {
        val coder = coder()
        Document(coder.getFile("res/layout/main.xml")).use { document ->
            (document.documentElement as Element).setAttribute("android:text", "@string/keep")
        }
        coder.xml("res/layout/main.xml").use { layout -> assertEquals("@string/keep", layout.root.attribute("android:text")) }
    }

    @Test
    fun `elements keep their index through structural changes`() {
        val coder = coder()
        val root = coder.xml("res/values/strings.xml").use { strings ->
            assertEquals(-1, strings.root.index)
            val children = strings.root.children // Loads every resource.
            children.forEachIndexed { expected, element -> assertEquals(expected, element.index) }

            val appended = strings.root.appendChild("string") {
                setAttribute("name", "added")
                text = "Added"
            }
            assertEquals(children.size, appended.index)

            val first = strings.root.children.first()
            val inserted = strings.root.insertChild(0, "string") {
                setAttribute("name", "inserted")
                text = "Inserted"
            }
            assertEquals(0, inserted.index)
            assertEquals(1, first.index)

            val middle = strings.root.children[2]
            val after = strings.root.children[3]
            val afterIndex = after.index
            middle.remove()
            assertEquals(-1, middle.index)
            assertEquals(afterIndex - 1, after.index)

            val all = strings.root.children
            strings.root.removeChildren()
            assertTrue(all.all { it.index == -1 } && strings.root.children.isEmpty())
            strings.root
        }
        assertFailsWith<IllegalStateException> { root.index }
    }

    @Test
    fun `a resource looked up by name has its index in the file`() {
        val coder = coder()
        coder.xml("res/values/strings.xml").use { strings ->
            // Looked up in another order than the file declares them, and read before the file is loaded.
            val keep = strings.resource("keep")
            val hello = strings.resource("hello")
            val added = strings.root.appendChild("string") { setAttribute("name", "added") }
            val indexes = listOf(keep.index, hello.index, added.index)

            val names = strings.root.children.map { it.attribute("name") }
            assertEquals(listOf(names.indexOf("keep"), names.indexOf("hello"), names.lastIndex), indexes)

            strings.root.insertChild(indexes[0] + 1, "string") { setAttribute("name", "after_keep") }
            assertEquals(keep.index + 1, strings.resource("after_keep").index)
        }
    }

    @Test
    fun `parsed elements are indexed among elements only`() {
        val document = object : TreeDocument() {
            override val root: TreeElement = createElement("root")
            override fun onClose() {}
        }
        val root = document.parseTree("<r><a/>text<b><!--c--><c/></b></r>".byteInputStream())

        assertEquals(-1, root.index)
        val (a, b) = root.children
        assertEquals(0, a.index)
        assertEquals(1, b.index)
        assertEquals(0, b.children.single().index)
    }

    /** Everything in the element: the attributes, and the text and elements in document order. */
    private fun XmlElement.describeContent(): String = buildString {
        append("<$tag")
        attributeNames.filter { !it.startsWith("xmlns") }.sorted().forEach { append(" $it=\"${attribute(it)}\"") }
        append(">")
        (this@describeContent as ElementBase).contentNodes().forEach { node ->
            append(if (node is XmlElement) node.describeContent() else node)
        }
        append("</$tag>")
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8])
    fun `a compiled file changes as a text file does`(seed: Int) {
        val coder = coder()
        val random = Random(seed)
        val attributes = mapOf(
            "android:text" to listOf("text", "@string/hello", "@string/keep"),
            "android:visibility" to listOf("gone", "invisible"),
            "android:layout_width" to listOf("fill_parent", "wrap_content"),
            "android:id" to listOf("@id/existing_view", "@id/added_view"),
            "style" to listOf("@style/S"),
            "class" to listOf("com.test.View", "com.test.Other")
        )
        val tags = listOf("View", "TextView", "com.test.View")
        val text = readXml(
            """<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                android:id="@id/existing_view" android:text="@string/hello"/>""".byteInputStream()
        )
        // Declares the id that nothing has yet.
        coder.xml("res/values/ids.xml").use { it.root.appendChild("item") { setAttribute("type", "id"); setAttribute("name", "added_view") } }

        coder.xml("res/layout/main.xml").use { compiled ->
            val documents = listOf(compiled, text)
            repeat(300) { step ->
                val elements = documents.map { it.elements().toList() }
                assertEquals(elements[1].size, elements[0].size)
                val position = random.nextInt(elements[1].size)
                val other = random.nextInt(elements[1].size)
                val childCount = elements[1][position].children.size
                val index = random.nextInt(childCount + 1)
                val tag = tags.random(random)
                val (name, values) = attributes.entries.random(random)
                val value = values.random(random)
                val action = random.nextInt(if (elements[1].size > 60) 5 else 11)

                elements.forEach { list ->
                    val element = list[position]
                    when (action) {
                        0 -> if (element.parent != null) element.remove()
                        1 -> if (step % 5 == 0) element.removeChildren()
                        2 -> element.removeAttribute(name)
                        3 -> if (element.children.isEmpty()) element.text = value
                        4 -> element.tag = tag
                        5, 6 -> element.setAttribute(name, value)
                        7 -> element.appendChild(tag) { setAttribute(name, value) }
                        8 -> element.insertChild(index, tag) { this.text = value }
                        9 -> element.insertCopy(index, list[other])
                        10 -> element.copyAttributesFrom(list[other])
                    }
                }
                assertEquals(text.root.describeContent(), compiled.root.describeContent(), "step $step action $action")
                assertEquals(
                    text.elements().map { it.index }.toList(), compiled.elements().map { it.index }.toList(), "step $step"
                )
            }
        }

        encodeAndReopen(coder).xml("res/layout/main.xml").use { written ->
            assertEquals(text.root.describeContent(), written.root.describeContent())
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8])
    fun `any order of changes to a values file gives the expected resources`(seed: Int) {
        val coder = coder()
        val random = Random(seed)
        val path = "res/values/strings.xml"
        fun ResourceXml.texts() = root.children.associate { it.attribute("name")!! to it.text }

        // What the file must hold: the text of each resource by its name.
        val expected = coder.xml(path).use { it.texts() }.toMutableMap()
        val names = expected.keys + (1..6).map { "added_$it" }

        var step = 0
        repeat(12) {
            coder.xml(path).use { xml ->
                repeat(random.nextInt(8)) {
                    step++
                    val name = names.random(random)
                    val text = "text $step"
                    val existing = xml.resourceOrNull(name)
                    val message = "step $step $name"
                    assertEquals(expected[name], existing?.text, message)
                    if (existing == null) {
                        // Added before or after its name is set, and maybe removed again.
                        // Only inserting loads the other resources.
                        val added = if (random.nextInt(4) == 0) xml.root.insertChild(0, "string") else xml.root.appendChild("string")
                        added.text = text
                        added.setAttribute("name", name)
                        if (random.nextInt(4) == 0) added.remove() else expected[name] = text
                        return@repeat
                    }

                    when (random.nextInt(5)) {
                        0 -> {
                            existing.text = text
                            expected[name] = text
                        }
                        1 -> {
                            existing.remove()
                            expected -= name
                        }
                        2 -> names.firstOrNull { it !in expected }?.let { newName ->
                            existing.setAttribute("name", newName)
                            expected[newName] = expected.remove(name)!!
                        }
                        3 -> {
                            existing.remove()
                            xml.root.appendChild("string") {
                                setAttribute("name", name)
                                this.text = text
                            }
                            expected[name] = text
                        }
                        4 -> if (random.nextInt(3) == 0) assertEquals(expected, xml.texts(), message)
                    }
                }
                if (random.nextInt(3) == 0) assertEquals(expected, xml.texts(), "step $step")
            }
        }

        coder.xml(path).use { assertEquals(expected, it.texts()) }
        encodeAndReopen(coder).xml(path).use { assertEquals(expected, it.texts()) }
    }

    @Test
    fun `binary elements are indexed among their siblings`() {
        val resDocument = ResXmlDocument()
        val resRoot = resDocument.newElement("root")
        resRoot.newElement("item")
        resRoot.newText().text = "text"
        resRoot.newElement("item")
        val document = BinaryXmlDocument(
            BinaryXmlState("res/layout/probe.xml", "res/layout/probe.xml", "com.example", resDocument)
        ) {}

        document.use {
            assertEquals(-1, document.root.index)
            val (first, second) = document.root.children
            assertEquals(0, first.index)
            assertEquals(1, second.index)

            val appended = document.root.appendChild("item") {}
            assertEquals(2, appended.index)

            val inserted = document.root.insertChild(0, "item") {}
            assertEquals(0, inserted.index)
            assertEquals(1, first.index)

            first.remove()
            assertEquals(-1, first.index)
            assertEquals(0, inserted.index)
            assertEquals(1, second.index)
            assertEquals(2, appended.index)

            // Indexes of the root were read above, so every shift below must rebuild them.
            val middle = document.root.insertChild(1, "item") {}
            assertEquals(0, inserted.index)
            assertEquals(1, middle.index)
            assertEquals(2, second.index)
            assertEquals(3, appended.index)

            // Each parent keeps its own indexes.
            val nested = second.appendChild("item") {}
            assertEquals(0, nested.index)
            middle.remove()
            assertEquals(0, nested.index)
            assertEquals(1, second.index)

            second.text = "x"
            assertEquals(-1, nested.index)

            val nestedOfAppended = appended.appendChild("item") {}
            appended.removeChildren()
            assertEquals(-1, nestedOfAppended.index)
            assertTrue(appended.children.isEmpty())

            it.root.removeChildren()
            assertEquals(-1, inserted.index)
            assertEquals(-1, second.index)
            assertEquals(-1, appended.index)

            document.close()
            assertFailsWith<IllegalStateException> { first.index }
        }
    }
}
