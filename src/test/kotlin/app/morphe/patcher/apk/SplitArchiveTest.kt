package app.morphe.patcher.apk

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class SplitArchiveTest {
    @TempDir
    lateinit var temporaryDirectory: File

    @Test
    fun `a module whose manifest declares no split is the base, whatever its name`() {
        assertTrue(isBase("com.example.config.tl.apk", module(MANIFEST to manifest(split = null))))
    }

    @Test
    fun `a module whose manifest declares a split is not the base`() {
        assertFalse(isBase("split_config.tl.apk", module(MANIFEST to manifest(split = "config.tl"))))
    }

    @Test
    fun `the manifest is found past the entries written before it`() {
        val base = module("classes.dex" to byteArrayOf(0), MANIFEST to manifest(split = null))

        assertTrue(isBase("com.example.app.apk", base))
    }

    @Test
    fun `a module without a readable manifest is not taken for the base`() {
        assertFalse(isBase("broken.apk", module("classes.dex" to byteArrayOf(0))))
        assertFalse(isBase("garbage.apk", byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `the base goes by its conventional name`() {
        val base = withArchive(
            "split_config.en.apk" to module(MANIFEST to manifest(split = "config.en")),
            "base.apk" to module(MANIFEST to manifest(split = null))
        ) { SplitArchive.baseModule(it)?.name }

        assertEquals("base.apk", base)
    }

    @ParameterizedTest
    @CsvSource("split_database.apk, base.apk", "split_database.apk, com.example.app.apk", "database-master.apk, base-master.apk")
    fun `a module whose name ends with base is not the base`(feature: String, base: String) {
        val found = withArchive(
            feature to module(MANIFEST to manifest(split = "database")),
            base to module(MANIFEST to manifest(split = null))
        ) { SplitArchive.baseModule(it)?.name }

        assertEquals(base, found)
    }

    @Test
    fun `past the conventional names the base goes by its manifest`() {
        val base = withArchive(
            "config.xxhdpi.apk" to module(MANIFEST to manifest(split = "config.xxhdpi")),
            "com.example.app.apk" to module(MANIFEST to manifest(split = null))
        ) { SplitArchive.baseModule(it)?.name }

        assertEquals("com.example.app.apk", base)
    }

    @Test
    fun `an archive without modules has no base`() {
        assertNull(withArchive("Android/obb/main.obb" to byteArrayOf(0)) { SplitArchive.baseModule(it) })
    }

    @Test
    fun `nested APKs and Windows paths are not modules`() {
        val modules = withArchive(
            "base.apk" to module(MANIFEST to manifest(split = null)),
            "res/raw/helper.apk" to byteArrayOf(0),
            "..\\evil.apk" to byteArrayOf(0)
        ) { zip -> SplitArchive.modules(zip).map { it.name }.toList() }

        assertEquals(listOf("base.apk"), modules)
    }

    @Test
    fun `an archive is told by its extension or else by the modules it holds`() {
        val modules = arrayOf("base.apk" to module(MANIFEST to manifest(split = null)))

        assertTrue(SplitArchive.isSplitArchive(archive("bundle.apkm", *modules)))
        assertTrue(SplitArchive.isSplitArchive(archive("bundle.zip", *modules)))
        assertFalse(SplitArchive.isSplitArchive(archive("app.apk", MANIFEST to manifest(split = null))))
    }

    @Test
    fun `only the native libraries of the preferred ABI are needed`() {
        assertEquals(
            setOf("split_config.armeabi_v7a.apk", "split_config.x86_64.apk"),
            unneeded(
                device("arm64-v8a"),
                "base.apk", "split_config.arm64_v8a.apk", "split_config.armeabi_v7a.apk", "split_config.x86_64.apk"
            )
        )
    }

    @Test
    fun `an ABI is not taken for one whose name contains it`() {
        assertEquals(
            setOf("split_config.x86_64.apk"),
            unneeded(device("x86"), "split_config.x86.apk", "split_config.x86_64.apk")
        )
        assertEquals(
            setOf("split_config.x86.apk"),
            unneeded(device("x86_64", "x86"), "split_config.x86.apk", "split_config.x86_64.apk")
        )
    }

    @Test
    fun `the native libraries of the next ABI are needed if the archive lacks the preferred one`() {
        val device = device("arm64-v8a", "armeabi-v7a", "armeabi")

        assertEquals(
            setOf("split_config.x86.apk"),
            unneeded(device, "base.apk", "split_config.armeabi_v7a.apk", "split_config.x86.apk")
        )
        assertEquals(
            setOf("split_config.armeabi.apk"),
            unneeded(device, "split_config.armeabi.apk", "split_config.armeabi_v7a.apk")
        )
    }

    @Test
    fun `native libraries are all kept if the device runs none of them`() {
        assertEquals(emptySet(), unneeded(device("arm64-v8a"), "split_config.x86.apk", "split_config.x86_64.apk"))
    }

    @Test
    fun `the density bucket of the device is needed`() {
        // 420 dpi falls into xxhdpi
        assertEquals(
            setOf("split_config.xhdpi.apk", "split_config.xxxhdpi.apk"),
            unneeded(device(densityDpi = 420), "split_config.xhdpi.apk", "split_config.xxhdpi.apk", "split_config.xxxhdpi.apk")
        )
        assertEquals(
            setOf("split_config.xxhdpi.apk"),
            unneeded(device(densityDpi = 160), "split_config.mdpi.apk", "split_config.xxhdpi.apk")
        )
    }

    @Test
    fun `a missing density falls back to the nearest lower one before a higher one`() {
        assertEquals(
            setOf("split_config.xxxhdpi.apk"),
            unneeded(device(densityDpi = 420), "split_config.xhdpi.apk", "split_config.xxxhdpi.apk")
        )
        assertEquals(emptySet(), unneeded(device(densityDpi = 120), "split_config.xxxhdpi.apk"))
    }

    @Test
    fun `languages of the system locales are needed, the rest are not`() {
        assertEquals(
            setOf("split_config.de.apk"),
            unneeded(device(locales = listOf("uk-UA", "en-US")), "split_config.uk.apk", "split_config.en.apk", "split_config.de.apk")
        )
    }

    @ParameterizedTest
    @CsvSource("id-ID, in", "id-ID, id", "in-ID, in", "he-IL, iw", "he-IL, he", "iw-IL, he", "yi, ji", "fil-PH, tl", "tl-PH, fil")
    fun `a language is needed under its obsolete code too`(locale: String, split: String) {
        assertEquals(
            setOf("split_config.de.apk"),
            unneeded(device(locales = listOf(locale)), "split_config.$split.apk", "split_config.de.apk")
        )
    }

    @Test
    fun `a locale with a region or script needs the matching regional module`() {
        assertEquals(
            setOf("split_config.zh_rCN.apk"),
            unneeded(device(locales = listOf("zh-Hant-TW")), "split_config.zh.apk", "split_config.zh_rTW.apk", "split_config.zh_rCN.apk")
        )
    }

    @Test
    fun `a base module is needed whatever its name says`() {
        assertEquals(
            setOf("split_config.fr.apk"),
            unneeded(device(locales = listOf("en-US")), "split_config.fr.apk", base = "split_config.de.apk")
        )
    }

    @Test
    fun `modules that are no config split are needed`() {
        assertEquals(emptySet(), unneeded(device(), "base.apk", "feature_camera.apk"))
    }

    @Test
    fun `what the device leaves unknown needs every split of its kind`() {
        assertEquals(
            emptySet(),
            unneeded(
                TargetDevice(supportedAbis = emptyList()),
                "split_config.arm64_v8a.apk", "split_config.x86_64.apk", "split_config.de.apk", "split_config.xhdpi.apk"
            )
        )
    }

    private fun device(
        vararg abis: String = arrayOf("arm64-v8a"),
        locales: List<String> = listOf("en-US"),
        densityDpi: Int = 420
    ) = TargetDevice(abis.toList(), locales, densityDpi)

    /** The modules [device] has no use for in an archive of [names], none a base unless given. */
    private fun unneeded(device: TargetDevice, vararg names: String, base: String? = null): Set<String> {
        val entries = names.map { it to it.toByteArray() } + listOfNotNull(base?.let { it to module(MANIFEST to manifest(split = null)) })
        return withArchive(*entries.toTypedArray()) { zip -> SplitArchive.unneededModules(zip, device) }
    }

    private fun isBase(name: String, content: ByteArray) =
        withArchive(name to content) { zip -> SplitArchive.isBaseModule(zip, zip.getEntry(name)) }

    private fun manifest(split: String?): ByteArray = AndroidManifestBlock().apply {
        packageName = "com.example.app"
        if (split != null) setSplit(split, true)
        refresh()
    }.bytes

    private fun module(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun archive(name: String, vararg entries: Pair<String, ByteArray>): File =
        temporaryDirectory.resolve(name).apply { writeBytes(module(*entries)) }

    private fun <T> withArchive(vararg entries: Pair<String, ByteArray>, block: (ZipFile) -> T): T =
        ZipFile(archive("bundle-${System.nanoTime()}.xapk", *entries)).use(block)

    private companion object {
        const val MANIFEST = "AndroidManifest.xml"
    }
}
