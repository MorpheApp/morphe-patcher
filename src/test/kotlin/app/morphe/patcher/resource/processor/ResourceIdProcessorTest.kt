/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.resource.PublicXmlManager
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal object ResourceIdProcessorTest {

    @TempDir
    lateinit var tempDir: File

    // ==================== ID generation tests ====================

    @Test
    fun `process creates public ID entries for resources in values XML`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "strings.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <string name="app_name">My App</string>
                        <string name="greeting">Hello</string>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(publicXmlManager.idExists("string", "app_name"), "Expected public ID for string/app_name")
            assertTrue(publicXmlManager.idExists("string", "greeting"), "Expected public ID for string/greeting")
        }
    }

    @Test
    fun `process handles arrays`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "arrays.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <array name="auto_dark_option_values">
                            <item>@string/option_value_off</item>
                            <item>@string/option_value_os_setting</item>
                            <item>@string/option_value_sunrise_sunset</item>
                        </array>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(publicXmlManager.idExists("array", "auto_dark_option_values"), "Expected public ID for array/auto_dark_option_values")
        }
    }

    @Test
    fun `process declares the ids of @+id references of any attribute`() {
        val layout = """<?xml version="1.0" encoding="UTF-8"?>
            <RelativeLayout xmlns:android="http://schemas.android.com/apk/res/android" android:id="@+id/existing">
                <Button android:id="@+id/button" android:layout_above="@+id/footer"/>
                <View android:id="@+id/footer" android:layout_below="@id/button" android:text="@+id/not an id"/>
                <TextView android:id="@+android:id/text1" android:hint="&#64;+id/reference"/>
            </RelativeLayout>
        """.trimIndent()
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            publicXmlEntries = listOf(Triple("id", "existing", "0x7f010000")),
            layoutXml = mapOf("activity_main.xml" to layout)
        )

        val ids = process(publicXmlManager, resDir, createdResourceFiles)

        assertEquals(
            mapOf(
                ("id" to "existing") to 0x7f010000,
                ("id" to "button") to 0x7f010001,
                ("id" to "footer") to 0x7f010002,
                ("id" to "reference") to 0x7f010003,
                ("layout" to "activity_main") to 0x7f020000
            ),
            ids
        )
        assertEquals(listOf("button", "footer", "reference"), declaredNames(resDir.resolve("res/values/ids.xml")))
        assertEquals(layout, resDir.resolve("res/layout/activity_main.xml").readText(), "the encoder reads @+id/ itself")
    }

    @Test
    fun `process finds an id that the bytes of a file do not show`() {
        val layouts = mapOf(
            "at.xml" to """<View id="&#64;+id/at"/>""",
            "plus.xml" to """<View id="@&#x2B;id/plus"/>""",
            "slash.xml" to """<View id="@+id&#47;slash"/>""",
            "none.xml" to """<View id="@id/none"/>"""
        )
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            layoutXml = layouts + ("utf16.xml" to "")
        )
        val utf16 = resDir.resolve("res/layout/utf16.xml")
        utf16.writeText("""<?xml version="1.0" encoding="UTF-16"?><View id="@+id/utf16"/>""", Charsets.UTF_16)

        val ids = process(publicXmlManager, resDir, createdResourceFiles).keys

        assertEquals(listOf("at", "plus", "slash", "utf16"), ids.filter { it.first == "id" }.map { it.second }.sorted())
        layouts.forEach { (name, layout) -> assertEquals(layout, resDir.resolve("res/layout/$name").readText()) }
        assertContains(utf16.readText(), "@+id/utf16", message = "the file is UTF-8 now")
    }

    @Test
    fun `process declares only the resources of a values file`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "attrs.xml" to """<resources>
                    <attr name="side"><enum name="left" value="1"/><enum name="right" value="2"/></attr>
                    <attr name="edges"><flag name="top" value="0x1"/></attr>
                </resources>""",
                "arrays.xml" to """<resources>
                    <string-array name="texts"><item>@+id/in_array</item></string-array>
                    <integer-array name="numbers"><item>1</item></integer-array>
                </resources>""",
                "styles.xml" to """<resources>
                    <!-- A comment --> <skip/>
                    <style name="Style"><item name="android:layout_below">
                        @+id/in_style
                    </item></style>
                </resources>""",
                "overlayable.xml" to """<resources>
                    <overlayable name="Overlay"><policy type="public"><item type="string" name="name"/></policy></overlayable>
                </resources>"""
            ),
            layoutXml = mapOf("main.xml" to """<fragment name="fragment" class="a.B"><argument name="argument" type="string"/></fragment>""")
        )

        assertEquals(
            setOf(
                "array" to "texts", "array" to "numbers", "attr" to "side", "attr" to "edges", "style" to "Style",
                "id" to "in_array", "id" to "left", "id" to "right", "id" to "top", "id" to "in_style",
                "layout" to "main"
            ),
            process(publicXmlManager, resDir, createdResourceFiles).keys
        )
    }

    @Test
    fun `process reads a values file of another encoding`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf("strings.xml" to "", "ids.xml" to "<resources/>")
        )
        val strings = resDir.resolve("res/values/strings.xml")
        strings.writeText(
            """<?xml version="1.0" encoding="UTF-16"?><resources><string name="größe">größe</string></resources>""",
            Charsets.UTF_16
        )

        val ids = process(publicXmlManager, resDir, createdResourceFiles)

        assertEquals(setOf("string" to "größe"), ids.keys)
        assertContains(strings.readText(), "größe", message = "the file is UTF-8 now")
    }

    @Test
    fun `process does not read XML files of res raw`() {
        val (publicXmlManager, resDir) = setupEnvironment()
        val rawFile = resDir.resolve("res/raw/data.xml").apply {
            parentFile.mkdirs()
            writeText("<data id='@+id/text'>not closed")
        }

        assertEquals(setOf("raw" to "data"), process(publicXmlManager, resDir, setOf(rawFile)).keys)
    }

    @Test
    fun `process creates public IDs for file-based resources`() {
        val (publicXmlManager, resDir, _) = setupEnvironment()

        // Create a drawable file resource
        val drawableDir = resDir.resolve("res/drawable")
        drawableDir.mkdirs()
        val drawableFile = drawableDir.resolve("ic_launcher.xml")
        drawableFile.writeText(
            """<?xml version="1.0" encoding="UTF-8"?><vector/>""",
            Charsets.UTF_8
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = setOf(drawableFile)
            )

            processor.process()

            assertTrue(
                publicXmlManager.idExists("drawable", "ic_launcher"),
                "Expected public ID for drawable/ic_launcher"
            )
        }
    }

    @Test
    fun `process creates public IDs of the type and name a file is encoded as`() {
        val (publicXmlManager, resDir, _) = setupEnvironment(
            publicXmlEntries = listOf(
                Triple("anim", "existing", "0x7f010000"),
                Triple("animator", "existing", "0x7f020000"),
                Triple("drawable", "existing", "0x7f030000")
            )
        )
        val paths = listOf(
            "anim/slide.xml", "anim-v21/slide.xml",
            "animator/existing.xml", "animator/fade.xml", "animator-v21/pulse.xml",
            "drawable/existing.9.png", "drawable/button.9.png",
            "navigation/graph.xml"
        )
        val files = paths.map { path ->
            resDir.resolve("res/$path").apply {
                parentFile.mkdirs()
                writeText("<root/>")
            }
        }

        publicXmlManager.use { manager ->
            ResourceIdProcessor(
                get = { path -> resDir.resolve(path) },
                publicIdManager = manager,
                modifiedResResources = files.toSet()
            ).process()

            // An animator is not an anim resource, and a nine-patch is named without .9 as well.
            val expected = mapOf(
                ("anim" to "existing") to 0x7f010000,
                ("anim" to "slide") to 0x7f010001,
                ("animator" to "existing") to 0x7f020000,
                ("animator" to "fade") to 0x7f020001,
                ("animator" to "pulse") to 0x7f020002,
                ("drawable" to "existing") to 0x7f030000,
                ("drawable" to "button") to 0x7f030001,
                ("navigation" to "graph") to 0x7f040000
            )
            assertEquals(expected, manager.getDefinedIds())
        }
    }

    @Test
    fun `process does not duplicate existing public IDs`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            publicXmlEntries = listOf(
                Triple("string", "existing_name", "0x1")
            ),
            valuesXml = mapOf(
                "strings.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <string name="existing_name">Already here</string>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            // Should still exist, but not be duplicated
            assertTrue(publicXmlManager.idExists("string", "existing_name"))
        }

        // Verify the public.xml file doesn't have duplicate entries
        val publicContent = resDir.resolve("res/values/public.xml").readText(Charsets.UTF_8)
        val count = Regex("existing_name").findAll(publicContent).count()
        assertEquals(1, count, "Expected exactly 1 entry for existing_name, found $count")
    }

    @Test
    fun `process resolves item tag with type attribute to correct resource type`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "dimens.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <item type="dimen" name="morphed_zero_padding">0.0dip</item>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(
                publicXmlManager.idExists("dimen", "morphed_zero_padding"),
                "Expected public ID for dimen/morphed_zero_padding but it was not created"
            )
            assertFalse(
                publicXmlManager.idExists("item", "morphed_zero_padding"),
                "Resource should NOT be registered under type 'item'"
            )
        }
    }

    @Test
    fun `process resolves item tag with bool type attribute`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "bools.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <item type="bool" name="is_feature_enabled">true</item>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(
                publicXmlManager.idExists("bool", "is_feature_enabled"),
                "Expected public ID for bool/is_feature_enabled"
            )
            assertFalse(
                publicXmlManager.idExists("item", "is_feature_enabled"),
                "Resource should NOT be registered under type 'item'"
            )
        }
    }

    @Test
    fun `process handles mix of regular tags and item tags with type attribute`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "dimens.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <resources>
                        <dimen name="regular_dimen">16dp</dimen>
                        <item type="dimen" name="item_dimen">0.0dip</item>
                        <item type="dimen" name="another_item_dimen">8dp</item>
                    </resources>
                """.trimIndent(),
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(
                publicXmlManager.idExists("dimen", "regular_dimen"),
                "Expected public ID for dimen/regular_dimen"
            )
            assertTrue(
                publicXmlManager.idExists("dimen", "item_dimen"),
                "Expected public ID for dimen/item_dimen"
            )
            assertTrue(
                publicXmlManager.idExists("dimen", "another_item_dimen"),
                "Expected public ID for dimen/another_item_dimen"
            )
            assertFalse(
                publicXmlManager.idExists("item", "item_dimen"),
                "Resource should NOT be registered under type 'item'"
            )
        }
    }

    @Test
    fun `process handles values XML with non-ASCII resource names`() {
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf(
                "strings.xml" to "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<resources><string name=\"grüße\">Hello</string></resources>"
            )
        )

        publicXmlManager.use { publicXmlManager ->
            val processor = ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            )

            processor.process()

            assertTrue(
                publicXmlManager.idExists("string", "grüße"),
                "Expected public ID for non-ASCII resource name"
            )
        }
    }

    @Test
    fun `process leaves a values file with only character references unchanged`() {
        val stringsXml = """<?xml version="1.0" encoding="UTF-8"?>
            <resources>
                <string name="alert">&#128680; Alert</string>
            </resources>
        """.trimIndent()
        val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
            valuesXml = mapOf("strings.xml" to stringsXml)
        )

        publicXmlManager.use { publicXmlManager ->
            ResourceIdProcessor(
                get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                publicIdManager = publicXmlManager,
                modifiedResResources = createdResourceFiles
            ).process()

            assertTrue(publicXmlManager.idExists("string", "alert"))
        }

        assertEquals(stringsXml, resDir.resolve("res/values/strings.xml").readText(Charsets.UTF_8))
    }

    @Test
    fun `process assigns the same ids whatever order directories are listed in`() {
        fun assignIds(reverseListings: Boolean): Map<Pair<String, String>, Int> {
            val (publicXmlManager, resDir, createdResourceFiles) = setupEnvironment(
                publicXmlEntries = listOf(
                    Triple("drawable", "existing", "0x7f080000"),
                    Triple("string", "existing", "0x7f130000")
                ),
                valuesXml = mapOf(
                    "strings.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                        <resources><string name="b_string">B</string></resources>
                    """.trimIndent(),
                ),
                layoutXml = mapOf(
                    "b_layout.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                        <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android">
                            <View android:id="@+id/b_view"/>
                        </LinearLayout>
                    """.trimIndent(),
                    "a_layout.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                        <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android">
                            <View android:id="@+id/a_view"/>
                        </LinearLayout>
                    """.trimIndent(),
                )
            )
            val modified = createdResourceFiles.toMutableList()
            resDir.resolve("res/values-v21/strings.xml").apply {
                parentFile.mkdirs()
                writeText(
                    """<?xml version="1.0" encoding="UTF-8"?>
                        <resources><string name="a_string">A</string></resources>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
                modified += this
            }
            for (directory in listOf("drawable", "drawable-v24", "drawable-night")) {
                for (name in listOf("morphe_c", "\$morphe_a__0", "morphe_b")) {
                    resDir.resolve("res/$directory/$name.xml").apply {
                        parentFile.mkdirs()
                        writeText("""<?xml version="1.0" encoding="UTF-8"?><vector/>""", Charsets.UTF_8)
                    }
                }
            }

            return publicXmlManager.use { manager ->
                ResourceIdProcessor(
                    get = { path -> resDir.resolve(path).also { it.parentFile?.mkdirs() } },
                    publicIdManager = manager,
                    modifiedResResources = (if (reverseListings) modified.sortedDescending() else modified.sorted())
                        .toCollection(LinkedHashSet()),
                    listFiles = { directory ->
                        directory.listFiles()?.sortedArray()?.apply { if (reverseListings) reverse() }
                    }
                ).process()
                manager.getDefinedIds()
            }
        }

        val inOrder = assignIds(reverseListings = false)
        val reversed = assignIds(reverseListings = true)

        assertEquals(inOrder, reversed)
        assertEquals(0x7f080001, inOrder["drawable" to "\$morphe_a__0"])
        assertEquals(0x7f080002, inOrder["drawable" to "morphe_b"])
        // "values-v21/" sorts before "values/".
        assertEquals(0x7f130001, inOrder["string" to "a_string"])
        assertEquals(0x7f130002, inOrder["string" to "b_string"])
    }

    // ==================== Helpers ====================

    /** Processes the files and returns the ids of every resource. */
    private fun process(manager: PublicXmlManager, resDir: File, files: Set<File>) = manager.use {
        ResourceIdProcessor(
            get = { path -> resDir.resolve(path) },
            publicIdManager = manager,
            modifiedResResources = files
        ).process()
        manager.getDefinedIds()
    }

    /** The names of the elements of a values file. */
    private fun declaredNames(file: File) = Regex("name=\"([^\"]*)\"").findAll(file.readText()).map { it.groupValues[1] }.toList()

    private data class TestEnvironment(
        val publicXmlManager: PublicXmlManager,
        val resDir: File,
        val createdResourceFiles: Set<File>
    )

    private fun setupEnvironment(
        publicXmlEntries: List<Triple<String, String, String>> = emptyList(),
        valuesXml: Map<String, String> = emptyMap(),
        layoutXml: Map<String, String> = emptyMap()
    ): TestEnvironment {
        val baseDir = tempDir.resolve("env_${System.nanoTime()}")
        val resDir = baseDir.resolve("res")
        val valuesDir = resDir.resolve("values")
        valuesDir.mkdirs()

        val createdResourceFiles = mutableSetOf<File>()

        // Create public.xml
        val publicEntries = publicXmlEntries.joinToString("\n") { (type, name, id) ->
            "    <public id=\"$id\" type=\"$type\" name=\"$name\"/>"
        }
        val publicXml = valuesDir.resolve("public.xml")
        publicXml.writeText(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<resources package=\"com.example.app\" id=\"0x7f\">\n$publicEntries\n</resources>",
            Charsets.UTF_8
        )

        // Create values XML files
        valuesXml.forEach { (name, content) ->
            val file = valuesDir.resolve(name)
            file.writeText(content, Charsets.UTF_8)
            // ids.xml is always opened directly by ResourceIdProcessor via get("res/values/ids.xml"),
            // so it must not also appear in addedResources (which would cause a concurrent Document access).
            if (name != "ids.xml") {
                createdResourceFiles.add(file)
            }
        }

        // Always create ids.xml if not explicitly provided, since process() always opens it
        if (!valuesDir.resolve("ids.xml").exists()) {
            valuesDir.resolve("ids.xml").writeText(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<resources></resources>",
                Charsets.UTF_8
            )
        }

        // Create layout XML files
        if (layoutXml.isNotEmpty()) {
            val layoutDir = resDir.resolve("layout")
            layoutDir.mkdirs()
            layoutXml.forEach { (name, content) ->
                val file = layoutDir.resolve(name)
                file.writeText(content, Charsets.UTF_8)
                createdResourceFiles.add(file)
            }
        }

        return TestEnvironment(
            publicXmlManager = PublicXmlManager(publicXml),
            // The get lambda receives paths like "res" or "res/values/ids.xml",
            // so resolve them relative to baseDir.
            resDir = baseDir,
            createdResourceFiles = createdResourceFiles
        )
    }
}






