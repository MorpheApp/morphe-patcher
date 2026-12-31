/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.coder

import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.PolicyFlag
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.value.ResConfig
import com.reandroid.arsc.value.DataType
import com.reandroid.xml.XMLFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Decodes a small APK, edits its resources the way patches do, encodes it again and checks the
 * result. Runs against the incremental encoder, against the full rebuild, and with resources decoded
 * on request, which must all agree.
 */
internal class IncrementalResourceEncoderTest {
    private val warnings = mutableListOf<LogRecord>()
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            if (record.level.intValue() >= Level.WARNING.intValue()) warnings += record
        }

        override fun flush() {}
        override fun close() {}
    }
    private val coderLogger = Logger.getLogger(ArsclibResourceCoder::class.java.name).also { it.addHandler(handler) }

    /** Closed after each test, as an open coder keeps the input APK open, which Windows cannot delete. */
    private val coders = mutableListOf<ArsclibResourceCoder>()

    @AfterEach
    fun tearDown() {
        coderLogger.removeHandler(handler)
        coders.forEach(ArsclibResourceCoder::close)
    }

    /**
     * How resources are decoded and encoded.
     */
    enum class Mode {
        /** Every resource is decoded up front, and the changed ones are encoded into the input table. */
        INCREMENTAL,

        /** Every resource is decoded up front, and the table is rebuilt from all values files. */
        FULL_REBUILD,

        /** Resources are decoded as they are requested, and the changed ones are encoded into the input table. */
        ON_REQUEST
    }

    /** Decodes a fresh input APK with a coder on the requested path. */
    private fun decode(
        mode: Mode,
        tempDir: File,
        secondPackage: Boolean = false,
        apk: File = ResourceTestApk.build(tempDir, secondPackage = secondPackage)
    ): Pair<File, ArsclibResourceCoder> {
        val coder = ArsclibResourceCoder(
            tempDir.resolve("working").apply { mkdirs() },
            apk,
            fullResourceEncode = mode == Mode.FULL_REBUILD
        ).also(coders::add)
        coder.decodeResources(onRequest = mode == Mode.ON_REQUEST)
        return apk to coder
    }

    /** Encodes, and on the incremental path checks it did not fall back to the full rebuild. */
    private fun encode(
        coder: ArsclibResourceCoder,
        mode: Mode,
        tempDir: File,
        omitEntry: (String) -> Boolean = { false }
    ): File {
        val output = coder.encodeResources(tempDir.resolve("out").apply { mkdirs() }, omitEntry)
        if (mode != Mode.FULL_REBUILD) assertTrue(
            warnings.none { it.message.orEmpty().contains("rebuilding the table") },
            "The incremental encoder fell back: ${warnings.map { it.message }}"
        )
        return output
    }

    private fun File.edit(transform: (String) -> String) = writeText(transform(readText()))

    private fun crcOf(apk: File, entry: String): Long? = ZipFile(apk).use { zip ->
        zip.getEntry(entry)?.let { zip.getInputStream(it).use { input -> CRC32().also { crc -> crc.update(input.readBytes()) }.value } }
    }

    private fun PackageBlock.string(qualifiers: String, name: String) =
        getEntry(qualifiers, "string", name)?.takeUnless { it.isNull }?.resValue?.dataAsString

    // ==================== Tests ====================

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `edited resources are encoded over the input table`(mode: Mode, @TempDir tempDir: File) {
        val (apk, coder) = decode(mode, tempDir)

        // Strings: modify, delete, add, in one configuration only.
        coder.getFile("res/values/strings.xml", null, true).edit {
            it.replace(">Hello<", ">Hello!<")
                .replace(Regex("""\s*<string name="keep">[^<]*</string>"""), "")
                .replace("</resources>", """<string name="added">Added \'here\'</string></resources>""")
        }
        // A bag gains an item, an array is rebuilt.
        coder.getFile("res/values/attrs.xml", null, true).edit {
            it.replace("</resources>", """<attr name="newAttr" format="boolean"/></resources>""")
        }
        coder.getFile("res/values/styles.xml", null, true).edit {
            it.replace("</style>", """<item name="newAttr">true</item><item name="android:textColor">@color/accent</item></style>""")
        }
        coder.getFile("res/values/arrays.xml", null, true).edit {
            it.replace(Regex("<item>.*</item>", RegexOption.DOT_MATCHES_ALL), "<item>uno</item><item>dos</item><item>tres</item>")
        }
        // A color is added next to one defined by a file.
        coder.getFile("res/values/colors.xml", null, true).edit {
            it.replace("</resources>", """<color name="added_color">#ff00ff00</color></resources>""")
        }
        // A new file resource, a changed one with a new id, a deleted one.
        coder.getFile("res/drawable/new_icon.png", null, true).writeBytes("PNG new".toByteArray())
        coder.getFile("res/layout/main.xml", null, true).edit {
            it.replace("/>", """><View android:id="@+id/new_view"/></LinearLayout>""")
        }
        coder.getFile("res/drawable-xxhdpi/icon.png", null, true).delete()
        // A configuration of a patch.
        coder.getFile("res/values-mcc1001/colors.xml", null, true).apply {
            parentFile.mkdirs()
            writeText("""<resources><color name="accent">#ff0000ff</color></resources>""")
        }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            assertEquals("com.test.app", pkg.name)

            assertEquals("Hello!", pkg.string("", "hello"))
            assertEquals("Hallo", pkg.string("-de", "hello"))
            assertEquals("Behalten", pkg.string("-de", "keep"))
            assertNull(pkg.string("", "keep"), "a string the file no longer declares is gone")
            assertEquals("Added 'here'", pkg.string("", "added"))
            assertEquals("Test", pkg.string("", "app_name"))
            assertEquals("""It's "quoted"""", pkg.string("", "escaped"))
            val styled = pkg.getEntry("", "string", "styled")!!.resValue
            assertTrue(styled.dataAsPoolString.hasStyle(), "an untouched styled string keeps its spans")

            val style = pkg.getEntry("", "style", "S")!!
            assertTrue(style.isComplex)
            assertEquals(3, style.resTableMapEntry.value.size(), "a bag is replaced, not appended to")

            val array = pkg.getEntry("", "array", "arr")!!.resTableMapEntry.value
            assertEquals(listOf("uno", "dos", "tres"), array.listItems().map { it.dataAsString })

            assertNotNull(pkg.getEntry("", "attr", "newAttr"))
            assertEquals("#ff00ff00", pkg.getEntry("", "color", "added_color")!!.resValue.decodeValue())
            assertEquals("res/color/selector.xml", pkg.getEntry("", "color", "selector")!!.resValue.dataAsString)

            assertEquals("res/drawable/new_icon.png", pkg.getEntry("", "drawable", "new_icon")!!.resValue.dataAsString)
            assertEquals("res/drawable/icon.png", pkg.getEntry("", "drawable", "icon")!!.resValue.dataAsString)
            assertTrue(pkg.getEntry("-xxhdpi", "drawable", "icon")?.isNull ?: true, "a deleted file leaves no value")

            assertNotNull(pkg.getEntry("", "id", "new_view"), "an id a layout adds is allocated")
            assertEquals(DataType.BOOLEAN, pkg.getEntry("", "id", "existing_view")!!.resValue.dataType)

            val patched = pkg.getOrCreateSpecTypePair("color").getTypeBlock(ResConfig.parse("-mcc1001"))
            assertNotNull(patched)
            assertEquals("#ff0000ff", patched.getEntry("accent")!!.resValue.decodeValue())

            assertEquals("com.test.app", module.androidManifest.packageName)

            val layout = module.getResFile("res/layout/main.xml")
            assertNotNull(layout)
            val document = ResXmlDocument().apply { readBytes(ByteArrayInputStream(layout.inputSource.openStream().readBytes())) }
            assertEquals("View", document.documentElement.elements.asSequence().single().name)
        }

        ZipFile(output).use { zip ->
            assertNotNull(zip.getEntry("res/drawable/new_icon.png"))
            assertNull(zip.getEntry("res/drawable-xxhdpi/icon.png"), "a deleted file is not carried over")
            assertNotNull(zip.getEntry("res/color/selector.xml"))
        }
        assertEquals(crcOf(apk, "assets/data.bin"), crcOf(output, "assets/data.bin"), "an untouched entry is reused")
        assertEquals(crcOf(apk, "res/drawable/icon.png"), crcOf(output, "res/drawable/icon.png"))
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `an untouched app keeps its table`(mode: Mode, @TempDir tempDir: File) {
        val (apk, coder) = decode(mode, tempDir)

        val output = encode(coder, mode, tempDir)

        val expected = ApkModule.loadApkFile(apk).use { it.tableBlock.pickOne().dump() }
        val actual = ApkModule.loadApkFile(output).use { it.tableBlock.pickOne().dump() }
        assertContentEquals(expected, actual)
        assertEquals(crcOf(apk, "res/layout/main.xml"), crcOf(output, "res/layout/main.xml"))
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `entries the patched APK replaces are left out`(mode: Mode, @TempDir tempDir: File) {
        val (apk, coder) = decode(mode, tempDir)

        val output = encode(coder, mode, tempDir) { name -> name == "assets/data.bin" }

        assertNotNull(crcOf(apk, "assets/data.bin"))
        assertNull(crcOf(output, "assets/data.bin"))
        assertEquals(crcOf(apk, "res/layout/main.xml"), crcOf(output, "res/layout/main.xml"))
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a renamed package renames the table and the manifest`(mode: Mode, @TempDir tempDir: File) {
        val (apk, coder) = decode(mode, tempDir)

        coder.getFile("AndroidManifest.xml", null, true).edit { it.replace("com.test.app", "app.morphe.test") }
        coder.getFile("res/values/strings.xml", null, true).edit { it.replace(">Hello<", ">Hello!<") }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            assertEquals("app.morphe.test", module.androidManifest.packageName)
            val pkg = module.tableBlock.pickOne()
            assertEquals("app.morphe.test", pkg.name)
            assertEquals("Hello!", pkg.string("", "hello"))
            assertEquals("Hallo", pkg.string("-de", "hello"))
        }
        assertEquals(crcOf(apk, "res/drawable/icon.png"), crcOf(output, "res/drawable/icon.png"))
    }

    @Test
    fun `the rebuild after the incremental encoder failed renames the package`(@TempDir tempDir: File) {
        fun rename(name: String, fail: Boolean): Pair<String, Map<String, Boolean>> {
            val directory = tempDir.resolve(name).apply { mkdirs() }
            val (_, coder) = decode(Mode.ON_REQUEST, directory)
            coder.failIncrementalForTest = fail
            coder.getFile("AndroidManifest.xml", null, true).edit { it.replace("com.test.app", "app.morphe.test") }

            val output = coder.encodeResources(directory.resolve("out").apply { mkdirs() }) { false }
            return ApkModule.loadApkFile(output).use { module ->
                module.tableBlock.pickOne().name to module.inputSources.associate { it.alias to it.isUncompressed }
            }
        }

        val expected = rename("incremental", fail = false)
        assertTrue(warnings.isEmpty(), "The incremental encoder fell back: ${warnings.map { it.message }}")
        assertEquals("app.morphe.test", expected.first)

        val rebuilt = rename("rebuilt", fail = true)
        assertTrue(warnings.any { it.message.orEmpty().contains("rebuilding the table") }, "The incremental encoder did not fall back")
        assertEquals("app.morphe.test", rebuilt.first)
        expected.second.forEach { (name, uncompressed) ->
            assertEquals(uncompressed, rebuilt.second[name] ?: uncompressed, "$name is stored as in the input APK")
        }
        assertTrue(rebuilt.second.values.any { it }, "some entry is stored uncompressed")
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a string of another package still refers to a string of the renamed package`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir, secondPackage = true)
        val memoPackage = "com.test.app.memo"

        coder.getFile("AndroidManifest.xml", null, true).edit { it.replace("\"com.test.app\"", "\"app.morphe.test\"") }
        coder.getFile("res/values/strings.xml", memoPackage, true).edit {
            assertContains(it, "@com.test.app:string/hello")
            it.replace(">Memo<", ">Memo!<")
        }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val packages = module.tableBlock.listPackages().associateBy { it.name }
            val memo = packages.getValue(memoPackage)
            assertEquals("Memo!", memo.string("", "memo_text"))
            val hello = packages.getValue("app.morphe.test").getEntry("", "string", "hello")!!
            val reference = memo.getEntry("", "string", "memo_hello")!!.resValue
            assertEquals(DataType.REFERENCE, reference.dataType)
            assertEquals(hello.resourceId, reference.data)
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `deleting some files of a sparse configuration leaves no phantom entries`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        // A patch thinning drawables deletes some, not all, files of a density.
        assertTrue(coder.getFile("res/drawable-hdpi/sparse_a.png", null, true).delete())
        assertTrue(coder.getFile("res/drawable-hdpi/sparse_c.png", null, true).delete())

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            val hdpi = pkg.getOrCreateSpecTypePair("drawable").getTypeBlock(ResConfig.parse("-hdpi"))
            assertNotNull(hdpi, "the configuration still defines a resource")
            // The full rebuild encodes every app configuration dense; only the incremental path keeps it sparse.
            if (mode != Mode.FULL_REBUILD) assertTrue(hdpi.isSparse)
            assertEquals(
                listOf("sparse_b"),
                hdpi.listEntries(true).map { it.name },
                "only the surviving file has an entry; a phantom pair would resolve to it"
            )
            // A dense chunk, which the full rebuild produces, legitimately keeps null slots.
            if (mode != Mode.FULL_REBUILD) assertEquals(1, hdpi.entryArray.size(), "a sparse chunk holds no null entries")
            assertEquals("res/drawable-hdpi/sparse_b.png", pkg.getEntry("-hdpi", "drawable", "sparse_b")!!.resValue.dataAsString)
            assertTrue(pkg.getEntry("-hdpi", "drawable", "sparse_a")?.isNull ?: true)
            assertTrue(pkg.getEntry("-hdpi", "drawable", "sparse_c")?.isNull ?: true)
        }
        ZipFile(output).use { zip ->
            assertNull(zip.getEntry("res/drawable-hdpi/sparse_a.png"))
            assertNotNull(zip.getEntry("res/drawable-hdpi/sparse_b.png"))
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a deleted values file takes its resources out of the configuration`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        // Patches strip translations by deleting whole locale directories.
        assertTrue(coder.getFile("res/values-de/strings.xml", null, true).parentFile.deleteRecursively())
        coder.getFile("res/values/strings.xml", null, true).edit { it.replace(">Hello<", ">Hello!<") }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            assertNull(pkg.string("-de", "hello"), "the deleted locale defines nothing")
            assertNull(pkg.string("-de", "keep"))
            assertEquals("Hello!", pkg.string("", "hello"))
            assertEquals("Keep", pkg.string("", "keep"))
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `strings no entry uses any more leave the string pool`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        assertTrue(coder.getFile("res/values-de/strings.xml", null, true).parentFile.deleteRecursively())
        coder.getFile("res/values/strings.xml", null, true).edit { it.replace(">Hello<", ">Hello!<") }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pool = module.tableBlock.stringPool
            val strings = (0 until pool.size()).mapNotNull { pool[it]?.get() }.toSet()
            listOf("Hallo", "Behalten", "Hello").forEach {
                assertFalse(it in strings, "\"$it\" is no longer used but is still in the pool")
            }
            listOf("Hello!", "Keep", "res/drawable/icon.png").forEach {
                assertTrue(it in strings, "\"$it\" is still used but left the pool")
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `an id a patch declares in public xml itself is honoured`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        // Some patches append their own <public> declarations instead of relying on allocation.
        val publicXml = coder.getFile("res/values/public.xml", null, true)
        val stringIds = Regex("""<public id="(0x7f[0-9a-f]{6})" type="string"""").findAll(publicXml.readText())
            .map { it.groupValues[1].removePrefix("0x").toLong(16) }.toList()
        val manualId = stringIds.max() + 1
        publicXml.edit {
            it.replace("</resources>", """<public id="0x${manualId.toString(16)}" type="string" name="manual"/></resources>""")
        }
        coder.getFile("res/values/strings.xml", null, true).edit {
            it.replace("</resources>", """<string name="manual">Declared by hand</string></resources>""")
        }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            val entry = pkg.getEntry("", "string", "manual")
            assertNotNull(entry)
            assertEquals(manualId, entry.resourceId.toLong() and 0xffffffffL)
            assertEquals("Declared by hand", entry.resValue.dataAsString)
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a resource sharing a file keeps its archive name when its values file is edited`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        // The decoded values file names the shared file by its alias, which is not in the archive.
        coder.getFile("res/values/colors.xml", null, true).edit { it.replace(">#ffff0000<", ">#ff00ff00<") }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            listOf("shared_a", "shared_b").forEach { name ->
                val path = pkg.getEntry("", "color", name)!!.resValue.dataAsString
                assertTrue(module.zipEntryMap.contains(path), "$name names $path, which is not in the archive")
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `overlayables a patch declares are added`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)

        // The app declares none, so there is no file to decode, and the patch writes a new one.
        coder.getFile("res/values/overlayable.xml", null, true).writeText(
            """<resources><overlayable name="Theme"><policy type="public">""" +
                    """<item type="color" name="accent"/></policy></overlayable></resources>"""
        )

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            val overlayable = pkg.overlayableList.get("Theme")
            assertNotNull(overlayable)
            assertEquals(1, pkg.overlayableList.size())
        }
    }

    /** The test app with two overlayables, of which only the first has an actor. */
    private fun apkWithOverlayables(tempDir: File): File {
        val apk = tempDir.resolve("overlayables.apk")
        ApkModule.loadApkFile(ResourceTestApk.build(tempDir)).use { module ->
            module.tableBlock.pickOne().overlayableList.parse(
                XMLFactory.newPullParser(
                    StringReader(
                        """<resources><overlayable name="Theme" actor="overlay://theme"><policy type="public">""" +
                                """<item type="color" name="accent"/></policy></overlayable>""" +
                                """<overlayable name="Texts"><policy type="system|vendor">""" +
                                """<item type="string" name="app_name"/></policy></overlayable></resources>"""
                    )
                )
            )
            module.tableBlock.refreshFull()
            module.writeApk(apk)
        }
        return apk
    }

    /** The overlayables of the app: the name, the actor, and the resources by the policies they are for. */
    private fun overlayablesOf(apk: File) = ApkModule.loadApkFile(apk).use { module ->
        val pkg = module.tableBlock.pickOne()
        (0 until pkg.overlayableList.size()).map { pkg.overlayableList.get(it) }.map { overlayable ->
            Triple(
                overlayable.name,
                overlayable.actor.orEmpty(),
                overlayable.policies().asSequence().associate { policy ->
                    PolicyFlag.toString(policy.flags) to
                            (0 until policy.size()).map { pkg.tableBlock.getResource(policy.get(it).get()).name }
                }
            )
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `overlayables of the app can be changed`(mode: Mode, @TempDir tempDir: File) {
        val (apk, coder) = decode(mode, tempDir, apk = apkWithOverlayables(tempDir))
        val theme = Triple("Theme", "overlay://theme", mapOf("public" to listOf("accent")))
        val texts = Triple("Texts", "", mapOf("system|vendor" to listOf("app_name")))
        assertEquals(listOf(theme, texts), overlayablesOf(apk))

        assertTrue("res/values/overlayable.xml" in coder.listDecodableFiles("res/values/*.xml"))
        coder.getFile("res/values/overlayable.xml", null, true).edit { it.replace("overlay://theme", "overlay://other") }

        val output = encode(coder, mode, tempDir)

        assertEquals(listOf(theme.copy(second = "overlay://other"), texts), overlayablesOf(output))
    }

    @Test
    fun `overlayables a patch declares are merged into those of the app`(@TempDir tempDir: File) {
        val (_, coder) = decode(Mode.ON_REQUEST, tempDir, apk = apkWithOverlayables(tempDir))

        // Written without reading what the app declares.
        coder.getFile("res/values/overlayable.xml", null, false).apply { parentFile.mkdirs() }.writeText(
            """<resources><overlayable name="Theme"><policy type="odm">""" +
                    """<item type="string" name="app_name"/></policy></overlayable></resources>"""
        )

        val output = encode(coder, Mode.ON_REQUEST, tempDir)

        assertEquals(
            listOf(
                Triple(
                    "Theme", "overlay://theme", mapOf("public" to listOf("accent"), "odm" to listOf("app_name"))
                ),
                Triple("Texts", "", mapOf("system|vendor" to listOf("app_name")))
            ),
            overlayablesOf(output)
        )
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a new file of every type is encoded`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)
        // The types Android has a directory for, besides values.
        val types = listOf(
            "anim", "animator", "color", "drawable", "font", "interpolator", "layout", "menu", "mipmap",
            "navigation", "raw", "transition", "xml"
        )
        val files = types.associate { type -> "res/$type/added.xml" to (type to "added") } +
                ("res/drawable/nine_patch.9.png" to ("drawable" to "nine_patch"))
        files.keys.forEach { path ->
            coder.getFile(path, null, false).apply {
                parentFile.mkdirs()
                writeText("<root/>")
            }
        }

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            files.forEach { (path, resource) ->
                val (type, name) = resource
                val entry = assertNotNull(pkg.getEntry("", type, name), "@$type/$name")
                assertEquals(path, entry.resValue.dataAsString)
                assertNotNull(crcOf(output, path), path)
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `values of a type new to the app get ids of a new type`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)
        // The app has types 0x01 to 0x08 and neither of these.
        coder.getFile("res/values/bools.xml", null, true)
            .writeText("""<?xml version="1.0" encoding="utf-8"?><resources><bool name="enabled">true</bool></resources>""")
        coder.getFile("res/values/dimens.xml", null, true).writeText(
            """<?xml version="1.0" encoding="utf-8"?>""" +
                    """<resources><dimen name="gap">8dp</dimen><dimen name="margin">16dp</dimen></resources>"""
        )

        val output = encode(coder, mode, tempDir)

        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            // New types get the type ids after the highest one of the app, in the order they are created in.
            val expected = mapOf(
                Triple("bool", "enabled", DataType.BOOLEAN) to 0x7f0a0000,
                Triple("dimen", "gap", DataType.DIMENSION) to 0x7f0b0000,
                Triple("dimen", "margin", DataType.DIMENSION) to 0x7f0b0001
            )
            expected.forEach { (resource, id) ->
                val (type, name, dataType) = resource
                val entry = assertNotNull(pkg.getEntry("", type, name), "@$type/$name")
                assertEquals(id, entry.resourceId, "id of @$type/$name")
                assertEquals(type, pkg.typeNameOf((id shr 16) and 0xff))
                val resolved = assertNotNull(module.tableBlock.getResource(id), "0x${id.toString(16)} resolves")
                assertEquals(name, resolved.name)
                assertEquals(dataType, entry.resValue.dataType)
            }
            assertEquals("Hello", pkg.string("", "hello"), "the types the app has are kept")
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `resources are declared as aapt reads them`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)
        fun add(path: String, xml: String) =
            coder.getFile(path, null, true).edit { it.replace("</resources>", "$xml</resources>") }

        // The enums and flags of an attribute are ids.
        add(
            "res/values/attrs.xml",
            """<attr name="side"><enum name="left" value="1"/><enum name="right" value="2"/></attr>
               <!-- Tags that keep comments apart declare nothing. --> <skip/> <eat-comment/>
               <attr name="edges"><flag name="top" value="0x1"/><flag name="bottom" value="0x2"/></attr>"""
        )
        add("res/values/arrays.xml", """<integer-array name="numbers"><item>1</item><item>0x10</item></integer-array>""")
        // An id can be declared wherever it is used, and not only by android:id.
        add(
            "res/values/styles.xml",
            """<style name="Declared"><item name="side">right</item><item name="edges">top|bottom</item>
                   <item name="android:layout_below">@+id/in_style</item></style>"""
        )
        coder.getFile("res/layout/main.xml", null, true).edit {
            it.replace(
                "/>",
                """><View name="not_declared" android:layout_below="@+id/in_layout" android:background="?myAttr"
                       android:foreground="?android:colorAccent" android:text="?"/></LinearLayout>"""
            )
        }
        val rawXml = "<config>\n  <!-- Read as text --> <item name=\"a\"/>\n</config>\n"
        coder.getFile("res/raw/config.xml", null, true).apply {
            parentFile.mkdirs()
            writeText(rawXml)
        }

        val output = encode(coder, mode, tempDir)

        assertEquals(rawXml, bytesOf(output, "res/raw/config.xml").decodeToString())
        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            listOf("left", "right", "top", "bottom", "in_style", "in_layout").forEach { name ->
                assertNotNull(pkg.getEntry("", "id", name)?.takeUnless { it.isNull }, "id/$name has a value")
            }
            assertEquals(
                setOf("attr", "string", "color", "style", "array", "plurals", "layout", "drawable", "id", "raw"),
                pkg.listSpecTypePairs().map { it.typeName }.toSet(),
                "only elements of values files declare resources"
            )

            fun items(type: String, name: String) = pkg.getEntry("", type, name)!!.resTableMapEntry.value.listItems()
            assertEquals(listOf(1, 16), items("array", "numbers").map { it.data })
            fun id(type: String, name: String) = pkg.getResource(type, name).resourceId
            assertEquals(
                mapOf(id("attr", "side") to 2, id("attr", "edges") to 3, LAYOUT_BELOW to id("id", "in_style")),
                items("style", "Declared").associate { it.nameId to it.data }
            )

            val view = ResXmlDocument().run {
                readBytes(ByteArrayInputStream(bytesOf(output, "res/layout/main.xml")))
                documentElement.getElement("View")
            }
            fun attribute(name: String) = view.searchAttributeByName(name)
            assertEquals(id("id", "in_layout"), attribute("layout_below").data)
            assertEquals(DataType.ATTRIBUTE to id("attr", "myAttr"), attribute("background").run { dataType to data })
            assertEquals(DataType.ATTRIBUTE to COLOR_ACCENT, attribute("foreground").run { dataType to data })
            assertEquals("?", attribute("text").dataAsString)
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class, names = ["FULL_REBUILD"], mode = EnumSource.Mode.EXCLUDE)
    fun `an XML file the app has compiled in res raw stays compiled`(mode: Mode, @TempDir tempDir: File) {
        val apk = tempDir.resolve("compiled.apk")
        ApkModule.loadApkFile(ResourceTestApk.build(tempDir)).use { module ->
            val document = ResXmlDocument().apply {
                packageBlock = module.tableBlock.pickOne()
                parse(XMLFactory.newPullParser("<config/>"))
                refreshFull()
            }
            document.packageBlock.getOrCreate("", "raw", "config").setDataAsString("res/raw/config.xml")
            module.add(ByteInputSource(document.bytes, "res/raw/config.xml"))
            module.writeApk(apk)
        }
        val (_, coder) = decode(mode, tempDir, apk = apk)
        coder.getFile("res/raw/config.xml", null, true).writeText("<edited/>")

        val output = encode(coder, mode, tempDir)

        val document = ResXmlDocument().apply {
            readBytes(ByteArrayInputStream(bytesOf(output, "res/raw/config.xml")))
        }
        assertEquals("edited", document.documentElement.name)
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `a styled string is replaced by text that spells its tags`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)
        coder.getFile("res/values/strings.xml", null, true).edit {
            it.replace("A <b>bold</b> word", "A &lt;b&gt;bold&lt;/b&gt; word")
        }

        ApkModule.loadApkFile(encode(coder, mode, tempDir)).use { module ->
            val string = module.tableBlock.pickOne().getEntry("", "string", "styled")!!.resValue.dataAsPoolString
            assertFalse(string.hasStyle())
            assertEquals("A <b>bold</b> word", string.get())
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode::class)
    fun `files of the same name keep their own aapt macros`(mode: Mode, @TempDir tempDir: File) {
        val (_, coder) = decode(mode, tempDir)
        val colors = mapOf("drawable" to "#ffffffff", "drawable-night" to "#ff000000", "mipmap" to "#ff00ff00")
        colors.forEach { (directory, color) ->
            coder.getFile("res/$directory/shape.xml", null, false).apply {
                parentFile.mkdirs()
                writeText(
                    """<vector xmlns:android="http://schemas.android.com/apk/res/android"
                           xmlns:aapt="http://schemas.android.com/aapt">
                           <path><aapt:attr name="android:fillColor"><gradient android:startColor="$color"/></aapt:attr></path>
                       </vector>"""
                )
            }
        }

        val output = encode(coder, mode, tempDir)

        fun rootOf(path: String) =
            ResXmlDocument().apply { readBytes(ByteArrayInputStream(bytesOf(output, path))) }.documentElement
        ApkModule.loadApkFile(output).use { module ->
            val pkg = module.tableBlock.pickOne()
            val ids = colors.mapValues { (directory, color) ->
                val type = directory.substringBefore('-')
                val path = $$"res/$$directory/$shape__0.xml"
                val entry = assertNotNull(pkg.getEntry(directory.removePrefix(type), type, $$"$shape__0"), path)
                assertEquals(path, entry.resValue.dataAsString)
                assertEquals(color, rootOf(path).attributes.asSequence().single().decodeValue())

                val pathElement = rootOf("res/$directory/shape.xml").elements.asSequence().single()
                val fillColor = pathElement.attributes.asSequence().single()
                assertEquals(entry.resourceId, fillColor.data, "res/$directory/shape.xml refers to its own macro")
                entry.resourceId
            }
            assertEquals(ids["drawable"], ids["drawable-night"], "the variants are of one resource")
        }
    }

    /**
     * Decodes on request in [directory], makes the changes patches make that need new ids, and
     * encodes.
     */
    private fun encodeWithNewIds(
        directory: File,
        configure: ArsclibResourceCoder.() -> Unit
    ): File {
        val (_, coder) = decode(Mode.ON_REQUEST, directory.apply { mkdirs() })
        coder.configure()

        coder.getFile("res/values/strings.xml", null, true).edit {
            it.replace("</resources>", """<string name="added">Added</string><string name="added_too">Too</string></resources>""")
        }
        coder.getFile("res/values/colors.xml", null, true).edit {
            it.replace("</resources>", """<color name="added_color">#ff00ff00</color></resources>""")
        }
        coder.getFile("res/drawable/new_icon.png", null, true).writeBytes("PNG new".toByteArray())
        coder.getFile("res/layout/main.xml", null, true).edit {
            it.replace("/>", """><View android:id="@+id/new_view"/><View android:id="@+id/other_view"/></LinearLayout>""")
        }

        return coder.encodeResources(directory.resolve("out").apply { mkdirs() }) { false }
            .also { coder.close() }
    }

    private fun bytesOf(apk: File, entry: String): ByteArray = ZipFile(apk).use { zip ->
        zip.getInputStream(zip.getEntry(entry)).use { it.readBytes() }
    }

    private fun idsOf(apk: File, vararg resources: Pair<String, String>) = ApkModule.loadApkFile(apk).use { module ->
        val pkg = module.tableBlock.pickOne()
        resources.associateWith { (type, name) -> pkg.getEntry("", type, name)?.resourceId }
    }

    @Test
    fun `ids read from the table encode the same table as ids read from public xml`(@TempDir tempDir: File) {
        val fromTable = encodeWithNewIds(tempDir.resolve("table")) { publicIdsFromTable = true }
        val fromFile = encodeWithNewIds(tempDir.resolve("file")) { publicIdsFromTable = false }
        assertTrue(warnings.isEmpty(), "The incremental encoder fell back: ${warnings.map { it.message }}")
        fun publicXmls(name: String) = tempDir.resolve(name).walkTopDown().count { it.name == "public.xml" }
        assertEquals(0, publicXmls("table"), "the ids were read from the table, so public.xml was not decoded")
        assertEquals(1, publicXmls("file"))

        assertContentEquals(bytesOf(fromFile, "resources.arsc"), bytesOf(fromTable, "resources.arsc"))
        assertContentEquals(bytesOf(fromFile, "AndroidManifest.xml"), bytesOf(fromTable, "AndroidManifest.xml"))
        assertContentEquals(bytesOf(fromFile, "res/layout/main.xml"), bytesOf(fromTable, "res/layout/main.xml"))
    }

    @Test
    fun `the rebuild after the incremental encoder failed gives new resources the same ids`(@TempDir tempDir: File) {
        val resources = arrayOf(
            "string" to "added",
            "string" to "added_too",
            "color" to "added_color",
            "drawable" to "new_icon",
            "id" to "new_view",
            "id" to "other_view"
        )
        val expected = idsOf(encodeWithNewIds(tempDir.resolve("incremental")) {}, *resources)
        assertTrue(warnings.isEmpty(), "The incremental encoder fell back: ${warnings.map { it.message }}")
        assertTrue(expected.values.all { it != null }, "every new resource has an id: $expected")

        val rebuilt = encodeWithNewIds(tempDir.resolve("rebuilt")) { failIncrementalForTest = true }
        assertTrue(warnings.any { it.message.orEmpty().contains("rebuilding the table") }, "The incremental encoder did not fall back")

        assertEquals(expected, idsOf(rebuilt, *resources))
        ApkModule.loadApkFile(rebuilt).use { module ->
            val pkg = module.tableBlock.pickOne()
            assertEquals("Added", pkg.string("", "added"))
            assertEquals("Hello", pkg.string("", "hello"))
        }
    }

    /**
     * Rewrites this file with [transform] applied, keeping its size, and puts its timestamps back to what
     * they were, as an edit within one tick of the file system's timestamp clock leaves them.
     */
    private fun File.editKeepingMetadata(transform: (String) -> String) {
        val path = toPath()
        val before = Files.readAttributes(path, BasicFileAttributes::class.java)
        val text = readText()
        val edited = transform(text)
        assertTrue(edited != text && edited.length == text.length, "the edit changes the content and keeps the size")
        writeText(edited)
        Files.setLastModifiedTime(path, before.lastModifiedTime())
        // Not every file system lets the creation time be set, but rewriting a file in place keeps it anyway.
        runCatching { Files.setAttribute(path, "creationTime", before.creationTime()) }
        val after = Files.readAttributes(path, BasicFileAttributes::class.java)
        assertEquals(before.size(), after.size())
        assertEquals(before.lastModifiedTime(), after.lastModifiedTime())
    }

    @Test
    fun `an edit of a file decoded on request that keeps its size and timestamps is encoded`(@TempDir tempDir: File) {
        val (_, coder) = decode(Mode.ON_REQUEST, tempDir)

        coder.getFile("res/values/strings.xml", null, true).editKeepingMetadata { it.replace(">Hello<", ">Howdy<") }

        val output = encode(coder, Mode.ON_REQUEST, tempDir)
        ApkModule.loadApkFile(output).use { module ->
            assertEquals("Howdy", module.tableBlock.pickOne().string("", "hello"))
        }
    }

    @Test
    fun `a file decoded on request that is left alone is not reported as changed`(@TempDir tempDir: File) {
        val (_, coder) = decode(Mode.ON_REQUEST, tempDir)
        val strings = coder.getFile("res/values/strings.xml", null, true)
        assertTrue(strings.isFile)

        coder.detectFileChanges()

        assertTrue(coder.modifiedResResources.isEmpty(), "unchanged: ${coder.modifiedResResources}")
    }

    /**
     * Every file is decoded before any patch runs here, so an edit does not fall within the timestamp tick
     * of the decode in practice, and no checksum is recorded for the thousands of files decoded up front.
     * An edit that does keep every attribute therefore stays unnoticed, as it always has.
     */
    @Test
    fun `an edit of a file decoded up front that keeps its size and timestamps is not noticed`(@TempDir tempDir: File) {
        val (_, coder) = decode(Mode.INCREMENTAL, tempDir)
        val strings = coder.getFile("res/values/strings.xml", null, true)

        strings.editKeepingMetadata { it.replace(">Hello<", ">Howdy<") }
        coder.detectFileChanges()

        assertTrue(coder.modifiedResResources.isEmpty(), "only metadata is compared for files decoded up front")
    }

    private fun PackageBlock.dump(): List<String> = buildList {
        listSpecTypePairs().forEach { pair ->
            pair.forEach { typeBlock ->
                typeBlock.listEntries(true).forEach { entry ->
                    val value = if (entry.isComplex) {
                        entry.resTableMapEntry.value.listItems().joinToString { "${it.nameId}=${it.dataAsString}" }
                    } else {
                        "${entry.resValue.dataType}:${entry.resValue.dataAsString}"
                    }
                    add("${typeBlock.typeName}/${entry.name}[${typeBlock.resConfig.qualifiers}]=$value")
                }
            }
        }
        sort()
    }

    private companion object {
        /** The ids of `android:layout_below` and `android:colorAccent`. */
        const val LAYOUT_BELOW = 0x01010185
        const val COLOR_ACCENT = 0x01010435
    }
}
