/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import app.morphe.patcher.logging.LogLevel
import app.morphe.patcher.logging.Logger
import com.reandroid.apk.ApkModule
import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlElement
import com.reandroid.arsc.value.DataType
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class ApkMergerTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val bundler = ApkMerger()

    @Test
    fun `extracts the OBB files of a bundle under the path they have inside it`() {
        val obb = ByteArray(4096) { it.toByte() }
        val bundle = writeBundle(
            "Android/obb/com.example/game/main.1.com.example.obb" to obb
        )

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(listOf("Android/obb/com.example/game/main.1.com.example.obb"), files.keys.toList())
        assertContentEquals(obb, files.values.single().readBytes())
    }

    @Test
    fun `extracts every OBB file of a bundle`() {
        val bundle = writeBundle(
            "Android/obb/com.example/main.1.com.example.obb" to "one".toByteArray(),
            "Android/obb/com.example/patch.2.com.example.obb" to "two".toByteArray()
        )

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(
            mapOf(
                "Android/obb/com.example/main.1.com.example.obb" to "one",
                "Android/obb/com.example/patch.2.com.example.obb" to "two"
            ),
            files.mapValues { it.value.readText() }
        )
    }

    @Test
    fun `ignores the APK modules and the other files of a bundle`() {
        val bundle = writeBundle(
            "base.apk" to "apk".toByteArray(),
            "config.arm64_v8a.apk" to "split".toByteArray(),
            "manifest.json" to "{}".toByteArray(),
            "icon.png" to "png".toByteArray(),
            "Android/data/com.example/files/save.dat" to "save".toByteArray(),
            "Android/obb/com.example/main.1.com.example.obb" to "obb".toByteArray()
        )

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(listOf("Android/obb/com.example/main.1.com.example.obb"), files.keys.toList())
        assertFalse(temporaryDirectory.resolve("out/base.apk").exists())
        assertFalse(temporaryDirectory.resolve("out/Android/data").exists())
    }

    @Test
    fun `returns no files for a plain APK`() {
        val apk = writeBundle("assets/data.bin" to "data".toByteArray())
        val outputDir = temporaryDirectory.resolve("out")

        val files = bundler.extractObbFiles(apk, outputDir)

        assertTrue(files.isEmpty())
        assertFalse(outputDir.exists())
    }

    @Test
    fun `throws for a missing bundle`() {
        assertFailsWith<FileNotFoundException> {
            bundler.extractObbFiles(
                temporaryDirectory.resolve("missing.xapk"),
                temporaryDirectory.resolve("out")
            )
        }
    }

    @Test
    fun `extracts an OBB the bundle keeps outside Android obb`() {
        val bundle = writeBundle(
            "base.apk" to "apk".toByteArray(),
            "game.obb" to "obb".toByteArray(),
            "extra/data.obb" to "nested".toByteArray()
        )

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(setOf("game.obb", "extra/data.obb"), files.keys)
        assertEquals("nested", files.getValue("extra/data.obb").readText())
    }

    @Test
    fun `extracts an OBB regardless of the case of its extension`() {
        val bundle = writeBundle("Android/obb/com.example/MAIN.OBB" to "obb".toByteArray())

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(listOf("Android/obb/com.example/MAIN.OBB"), files.keys.toList())
    }

    @Test
    fun `extracts a file under Android obb that has no OBB extension`() {
        val bundle = writeBundle("Android/obb/com.example/main.1.com.example.bin" to "obb".toByteArray())

        val files = bundler.extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(listOf("Android/obb/com.example/main.1.com.example.bin"), files.keys.toList())
    }

    @Test
    fun `does not extract OBBs that escape the output directory`() {
        val caseDir = temporaryDirectory.resolve("case").also { it.mkdirs() }
        val outputDir = caseDir.resolve("out")
        val bundle = writeBundle(
            "../escaped.obb" to "a".toByteArray(),
            "nested/../../escaped-two.obb" to "b".toByteArray(),
            caseDir.resolve("absolute.obb").absolutePath to "c".toByteArray(),
            "Android/obb/com.example/ok.obb" to "d".toByteArray()
        )

        val files = bundler.extractObbFiles(bundle, outputDir)

        assertEquals(listOf("Android/obb/com.example/ok.obb"), files.keys.toList())
        val outputRoot = outputDir.canonicalFile.toPath()
        files.values.forEach { file ->
            assertTrue(
                file.canonicalFile.toPath().startsWith(outputRoot),
                "escaped to ${file.canonicalPath}"
            )
        }
        assertFalse(caseDir.resolve("escaped.obb").exists(), "wrote outside the output directory")
        assertFalse(caseDir.resolve("escaped-two.obb").exists(), "wrote outside the output directory")
        assertFalse(caseDir.resolve("absolute.obb").exists(), "wrote outside the output directory")
    }

    @Test
    fun `logs the OBBs it skips for their path`() {
        val bundle = writeBundle(
            "../escaped.obb" to "a".toByteArray(),
            "Android/obb/com.example/ok.obb" to "b".toByteArray()
        )
        val logger = RecordingLogger()

        ApkMerger(logger).extractObbFiles(bundle, temporaryDirectory.resolve("out"))

        assertEquals(
            listOf(LogLevel.WARN to "Skipping OBB file with a path outside the output directory: ../escaped.obb"),
            logger.messages.filter { it.first == LogLevel.WARN }
        )
    }

    @Test
    fun `merges the code, resources and files of all modules`() {
        val merged = mergeModules(
            "base.apk" to module(
                strings = mapOf("" to mapOf("hello" to "Hello", "other" to "Other")),
                files = mapOf("classes.dex" to "base dex", "assets/a.txt" to "a", "lib/arm64-v8a/libbase.so" to "base")
            ),
            "split_config.de.apk" to module(
                split = "config.de",
                strings = mapOf("-de" to mapOf("hello" to "Hallo"))
            ),
            "split_config.arm64_v8a.apk" to module(
                split = "config.arm64_v8a",
                files = mapOf("lib/arm64-v8a/libsplit.so" to "split")
            ),
            "split_feature.apk" to module(
                split = "feature",
                files = mapOf("classes.dex" to "feature dex", "assets/a.txt" to "not used", "assets/b.txt" to "b")
            )
        )

        assertEquals(
            mapOf(
                "classes.dex" to "base dex",
                "classes2.dex" to "feature dex",
                "assets/a.txt" to "a",
                "assets/b.txt" to "b",
                "lib/arm64-v8a/libbase.so" to "base",
                "lib/arm64-v8a/libsplit.so" to "split"
            ),
            ZipFile(merged).use { zip ->
                zip.entries().asSequence().filter { it.name !in setOf("AndroidManifest.xml", "resources.arsc") }
                    .associate { it.name to zip.getInputStream(it).readBytes().decodeToString() }
            }
        )
        readMerged(merged) { _, resources ->
            assertEquals("Hello", resources.string("", "hello"))
            assertEquals("Other", resources.string("", "other"))
            assertEquals("Hallo", resources.string("-de", "hello"))
        }
    }

    @Test
    fun `the manifest of the merged APK does not refer to splits`() {
        val merged = mergeModules(
            "base.apk" to module(
                resources = { getOrCreate("", "xml", "splits0").setDataAsString("res/xml/splits0.xml") },
                files = mapOf("res/xml/splits0.xml" to "splits")
            ) {
                manifestElement.apply {
                    getOrCreateAndroidAttribute("isSplitRequired", AndroidManifest.ID_isSplitRequired).setValueAsBoolean(true)
                    getOrCreateAndroidAttribute("requiredSplitTypes", AndroidManifest.ID_requiredSplitTypes)
                        .setDataAsString("base__abi")
                    getOrCreateAndroidAttribute("splitTypes", AndroidManifest.ID_splitTypes).setDataAsString("")
                    newElement("uses-split").androidName("feature")
                }
                metaData("com.android.vending.splits.required").setValueAsBoolean(true)
                metaData("com.android.vending.splits", AndroidManifest.ID_resource)
                    .setTypeAndData(DataType.REFERENCE, 0x7f010000)
                metaData("com.android.stamp.source").setDataAsString("https://play.google.com/store")
                metaData("com.example.kept").setDataAsString("kept")
            },
            "split_config.de.apk" to module(split = "config.de")
        )

        readMerged(merged) { manifest, resources ->
            assertFalse(manifest.isSplit)
            assertEquals("com.example", manifest.packageName)
            assertEquals(7, manifest.versionCode)
            val attributes = manifest.manifestElement.attributes.asSequence().map { it.name }.toList()
            assertEquals(emptyList(), attributes.filter { it.contains("split", ignoreCase = true) })
            assertNull(manifest.manifestElement.getElement("uses-split"))
            assertEquals(
                listOf("com.example.kept"),
                manifest.applicationElement.getElements("meta-data").asSequence()
                    .map { AndroidManifestBlock.getAndroidNameValue(it) }.toList()
            )
            assertNull(resources.getEntry("", "xml", "splits0")?.resValue?.dataAsString)
        }
        ZipFile(merged).use { assertNull(it.getEntry("res/xml/splits0.xml")) }
    }

    @Test
    fun `components of a merged split are not hidden`() {
        val splitName = 0x01010549
        val merged = mergeModules(
            "base.apk" to module {
                applicationElement.newElement("activity").apply {
                    androidName("com.example.FeatureActivity")
                    getOrCreateAndroidAttribute("splitName", splitName).setDataAsString("feature")
                }
            },
            "split_feature.apk" to module(split = "feature") {
                getOrCreateApplicationElement().newElement("service").apply {
                    androidName("com.example.FeatureService")
                    getOrCreateAndroidAttribute("splitName", splitName).setDataAsString("feature")
                }
            }
        )

        readMerged(merged) { manifest, _ ->
            val components = manifest.applicationElement.elements.asSequence()
                .associateBy { AndroidManifestBlock.getAndroidNameValue(it) }
            assertEquals(
                setOf("com.example.Main", "com.example.FeatureActivity", "com.example.FeatureService"),
                components.keys
            )
            // Android does not find an activity of a split that is not installed.
            components.forEach { (name, component) ->
                assertNull(component.searchAttributeByResourceId(splitName), name)
            }
        }
    }

    @Test
    fun `modules of another version or app are refused`() {
        val base = "base.apk" to module(strings = mapOf("" to mapOf("hello" to "Hello")))
        val otherVersion = "split_config.de.apk" to module(split = "config.de", versionCode = 8)
        val otherApp = "split_config.de.apk" to module(split = "config.de", packageName = "com.example.other")

        listOf(otherVersion, otherApp).forEach { other ->
            assertFailsWith<IOException> { mergeModules(base, other) }
            // Nothing is left behind.
            assertEquals(emptyList(), temporaryDirectory.resolve("merged").list().orEmpty().toList())

            assertTrue(mergeModules(base, other, validateModules = false).isFile)
        }
    }

    @Test
    fun `the base is found if the app has no launcher activity`() {
        // The splits have more resources than the base, and there are splits before and after it.
        val split = module("config.de", strings = mapOf("-de" to (0..99).associate { "s$it" to "text $it" }))
        val merged = mergeModules(
            "a.apk" to split,
            "base.apk" to module(launcher = false, strings = mapOf("" to mapOf("hello" to "Hello"))) {
                applicationElement.androidName("com.example.App")
                setMinSdkVersion(26)
                versionName = "7.0"
            },
            "z.apk" to split
        )

        // Only the manifest of the base declares these.
        readMerged(merged) { manifest, _ ->
            assertEquals("com.example.App", AndroidManifestBlock.getAndroidNameValue(manifest.applicationElement))
            assertEquals(26, manifest.minSdkVersion)
            assertEquals("7.0", manifest.versionName)
        }
    }

    @Test
    fun `reports the steps of a merge`() {
        val steps = mutableListOf<String>()

        mergeModules(
            "base.apk" to module(),
            "split_config.de.apk" to module(split = "config.de")
        ) { step ->
            steps += when (step) {
                ApkMerger.Step.Extracting -> "extracting"
                is ApkMerger.Step.Merging -> step.moduleName
                ApkMerger.Step.Writing -> "writing"
            }
        }

        assertEquals(listOf("extracting", "base.apk", "split_config.de.apk", "writing"), steps)
    }

    @Test
    fun `leaves out the modules a device has no use for`() {
        val bundle = writeBundle(
            "base.apk" to module(),
            "split_config.arm64_v8a.apk" to module("config.arm64_v8a", files = mapOf("lib/arm64-v8a/liba.so" to "64")),
            "split_config.x86.apk" to module("config.x86", files = mapOf("lib/x86/liba.so" to "x86"))
        )
        val merged = temporaryDirectory.resolve("merged.apk")

        bundler.merge(bundle, merged, device = TargetDevice(listOf("arm64-v8a")))

        ZipFile(merged).use { zip ->
            assertNotNull(zip.getEntry("lib/arm64-v8a/liba.so"))
            assertNull(zip.getEntry("lib/x86/liba.so"))
        }
    }

    @Test
    fun `native libraries are extracted on install if the manifest or the caller says so`() {
        fun merge(manifest: Boolean?, requested: Boolean?): Boolean? {
            val bundle = writeBundle(
                "base.apk" to module(files = mapOf("lib/arm64-v8a/liba.so" to "a")) { manifest?.let(::setExtractNativeLibs) }
            )
            val merged = temporaryDirectory.resolve("merged.apk")
            bundler.merge(bundle, merged, extractNativeLibs = requested)
            val extracts = readMerged(merged) { it, _ -> it.isExtractNativeLibs }
            // Android loads a library from the APK only if it is not compressed.
            if (extracts == false) {
                ZipFile(merged).use { assertEquals(ZipEntry.STORED, it.getEntry("lib/arm64-v8a/liba.so").method) }
            }
            return extracts
        }

        assertEquals(true, merge(manifest = true, requested = null))
        assertEquals(false, merge(manifest = false, requested = null))
        assertEquals(true, merge(manifest = false, requested = true))
        assertEquals(false, merge(manifest = true, requested = false))
    }

    @Test
    fun `merges a directory of modules and keeps it`() {
        val modules = temporaryDirectory.resolve("modules").apply { mkdirs() }
        modules.resolve("base.apk").writeBytes(module())
        modules.resolve("split_config.de.apk").writeBytes(module(split = "config.de"))
        val merged = temporaryDirectory.resolve("out/merged.apk")

        bundler.merge(modules, merged)

        readMerged(merged) { manifest, _ -> assertEquals("com.example", manifest.packageName) }
        assertEquals(setOf("base.apk", "split_config.de.apk"), modules.list()!!.toSet())
    }

    @Test
    fun `an archive without modules cannot be merged`() {
        val bundle = writeBundle("manifest.json" to "{}".toByteArray(), "nested/base.apk" to module())

        assertFailsWith<IOException> { bundler.merge(bundle, temporaryDirectory.resolve("merged.apk")) }

        assertEquals(listOf(bundle.name), temporaryDirectory.list()!!.toList())
    }

    @Test
    fun `mergeBundle merges the modules and extracts the OBB files beside the APK`() {
        val bundle = writeBundle(
            "base.apk" to module(),
            "split_config.de.apk" to module(split = "config.de"),
            "Android/obb/com.example/main.1.com.example.obb" to "obb".toByteArray()
        )
        val workDir = temporaryDirectory.resolve("work")

        val result = bundler.mergeBundle(bundle, workDir)

        assertEquals("${bundle.nameWithoutExtension}-merged.apk", result.apk.name)
        readMerged(result.apk) { manifest, _ -> assertEquals("com.example", manifest.packageName) }
        assertEquals("obb", result.obbFiles.getValue("Android/obb/com.example/main.1.com.example.obb").readText())
        assertEquals(setOf(result.apk.name, "obb"), workDir.list()!!.toSet())
    }

    private class RecordingLogger : Logger() {
        val messages = mutableListOf<Pair<LogLevel, String>>()

        override fun log(level: LogLevel, message: String) {
            messages += level to message
        }
    }

    /**
     * An APK module of version 7 of an app, the base module unless [split] names a split.
     */
    private fun module(
        split: String? = null,
        packageName: String = "com.example",
        versionCode: Int = 7,
        launcher: Boolean = split == null,
        strings: Map<String, Map<String, String>> = emptyMap(),
        files: Map<String, String> = emptyMap(),
        resources: PackageBlock.() -> Unit = {},
        manifest: AndroidManifestBlock.() -> Unit = {}
    ): ByteArray {
        val manifestBlock = AndroidManifestBlock().apply {
            setPackageName(packageName)
            setVersionCode(versionCode)
            if (split == null) getOrCreateApplicationElement() else setSplit(split, true)
            if (launcher) getOrCreateMainActivity("com.example.Main")
            manifest()
            refreshFull()
        }
        val table = TableBlock().apply {
            newPackage(0x7f, packageName).apply {
                resources()
                strings.forEach { (qualifiers, values) ->
                    values.forEach { (name, value) -> getOrCreate(qualifiers, "string", name).setDataAsString(value) }
                }
            }
            refreshFull()
        }

        return ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                val entries = mapOf("AndroidManifest.xml" to manifestBlock.bytes, "resources.arsc" to table.bytes) +
                        files.mapValues { it.value.toByteArray() }
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }

    private fun ResXmlElement.androidName(name: String) =
        getOrCreateAndroidAttribute("name", AndroidManifest.ID_name).setDataAsString(name)

    /** Adds meta-data to the application and returns the attribute that holds its value. */
    private fun AndroidManifestBlock.metaData(name: String, attribute: Int = AndroidManifest.ID_value) =
        applicationElement.newElement("meta-data").run {
            androidName(name)
            getOrCreateAndroidAttribute(if (attribute == AndroidManifest.ID_value) "value" else "resource", attribute)
        }

    private fun mergeModules(
        vararg modules: Pair<String, ByteArray>,
        validateModules: Boolean = true,
        onStep: (ApkMerger.Step) -> Unit = {}
    ): File {
        val merged = temporaryDirectory.resolve("merged").apply { deleteRecursively() }.resolve("merged.apk")
        bundler.merge(writeBundle(*modules), merged, validateModules, onStep = onStep)
        assertEquals(listOf(merged.name), merged.parentFile.list()!!.toList())
        return merged
    }

    private fun <T> readMerged(apk: File, block: (AndroidManifestBlock, PackageBlock) -> T): T =
        ApkModule.loadApkFile(apk).use { module ->
            block(module.androidManifest, module.tableBlock.pickOne())
        }

    private fun PackageBlock.string(qualifiers: String, name: String) =
        getEntry(qualifiers, "string", name)?.resValue?.dataAsString

    private fun writeBundle(vararg entries: Pair<String, ByteArray>): File {
        val bundle = temporaryDirectory.resolve("bundle-${System.nanoTime()}.xapk")
        ZipOutputStream(bundle.outputStream().buffered()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return bundle
    }
}
