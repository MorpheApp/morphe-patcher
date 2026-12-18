/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import app.morphe.patcher.PatcherResult
import app.morphe.patcher.apk.ApkUtils.applyTo
import com.android.apksig.util.DataSources
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Date
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.android.apksig.apk.ApkUtils as ApkSigUtils

internal class ApkUtilsTest {
    @TempDir
    lateinit var temporaryDirectory: File

    @Test
    fun `compiled resource APK is used directly as the output base`() {
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "assets/original-only.txt" to "original".toByteArray(),
                    "res/raw/old.txt" to "old".toByteArray(),
                    "classes.dex" to "original dex".toByteArray()
                )
            )
        }
        val resourcesApk = temporaryDirectory.resolve("resources.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "assets/resource-base-only.txt" to "resource base".toByteArray(),
                    "assets/delete-me.txt" to "delete me".toByteArray(),
                    "res/raw/new.txt" to "new".toByteArray(),
                    "classes.dex" to "stale dex".toByteArray(),
                    "classes99.dex" to "stale dex 99".toByteArray()
                )
            )
        }
        val otherResources = temporaryDirectory.resolve("other-resources").also { directory ->
            directory.resolve("assets/raw-added.txt").apply {
                parentFile.mkdirs()
                writeText("raw resource")
            }
        }
        val primaryDex = CloseTrackingInputStream("patched dex".toByteArray())
        val secondaryDex = CloseTrackingInputStream("patched dex 2".toByteArray())
        val result = PatcherResult(
            linkedSetOf(
                PatcherResult.PatchedDexFile("classes.dex", primaryDex),
                PatcherResult.PatchedDexFile("classes2.dex", secondaryDex)
            ),
            PatcherResult.PatchedResources(
                resourcesApk,
                otherResources,
                setOf("assets/raw-added.txt"),
                setOf("assets/delete-me.txt")
            )
        )

        result.applyTo(targetApk)

        val entries = readZip(targetApk)
        assertFalse("assets/original-only.txt" in entries)
        assertFalse("res/raw/old.txt" in entries)
        assertFalse("assets/delete-me.txt" in entries)
        assertFalse("classes99.dex" in entries)
        assertContentEquals("resource base".toByteArray(), entries["assets/resource-base-only.txt"])
        assertContentEquals("new".toByteArray(), entries["res/raw/new.txt"])
        assertContentEquals("raw resource".toByteArray(), entries["assets/raw-added.txt"])
        assertContentEquals("patched dex".toByteArray(), entries["classes.dex"])
        assertContentEquals("patched dex 2".toByteArray(), entries["classes2.dex"])
        assertTrue(primaryDex.closed)
        assertTrue(secondaryDex.closed)
    }

    @Test
    fun `an APK with overlapping zip entries is rewritten before patching`() {
        val targetApk = temporaryDirectory.resolve("target.apk").also(::writeOverlappingZip)
        val otherResources = temporaryDirectory.resolve("other-resources").also { directory ->
            directory.resolve("assets/added.txt").apply {
                parentFile.mkdirs()
                writeText("added")
            }
        }
        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, otherResources, emptySet(), emptySet())
        )

        assertTrue(ApkUtils.hasOverlappingEntries(targetApk))

        result.applyTo(targetApk)

        assertFalse(ApkUtils.hasOverlappingEntries(targetApk))
        assertFalse(temporaryDirectory.resolve("target.apk.rewrite.tmp").exists())
        val entries = readZip(targetApk)
        assertContentEquals("manifest-data".toByteArray(), entries["AndroidManifest.xml"])
        assertContentEquals("added".toByteArray(), entries["assets/added.txt"])
        assertTrue("assets/SignatureKiller/origin.apk" in entries)
    }

    @Test
    fun `an APK without overlapping zip entries is not found to overlap`() {
        val apk = temporaryDirectory.resolve("plain.apk").also { apk ->
            writeZip(apk, mapOf("AndroidManifest.xml" to "manifest".toByteArray(), "assets/a.txt" to ByteArray(1000)))
        }

        assertFalse(ApkUtils.hasOverlappingEntries(apk))
    }

    @Test
    fun `original APK remains the output base without a compiled resource APK`() {
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "assets/original-only.txt" to "original".toByteArray(),
                    "assets/delete-me.txt" to "delete me".toByteArray(),
                    "classes.dex" to "original dex".toByteArray(),
                    "classes2.dex" to "untouched dex".toByteArray(),
                    "META-INF/MANIFEST.MF" to "manifest".toByteArray(),
                    "META-INF/CERT.SF" to "signature file".toByteArray(),
                    "META-INF/CERT.RSA" to "signature block".toByteArray(),
                    "META-INF/services/kept" to "service".toByteArray()
                )
            )
        }
        val otherResources = temporaryDirectory.resolve("other-resources").also { directory ->
            directory.resolve("assets/raw-added.txt").apply {
                parentFile.mkdirs()
                writeText("raw resource")
            }
        }
        val primaryDex = CloseTrackingInputStream("patched dex".toByteArray())
        val result = PatcherResult(
            setOf(PatcherResult.PatchedDexFile("classes.dex", primaryDex)),
            PatcherResult.PatchedResources(
                null,
                otherResources,
                emptySet(),
                setOf("assets/delete-me.txt")
            ),
            dexFilesComplete = false
        )

        result.applyTo(targetApk)

        val entries = readZip(targetApk)
        assertContentEquals("original".toByteArray(), entries["assets/original-only.txt"])
        assertFalse("assets/delete-me.txt" in entries)
        assertContentEquals("raw resource".toByteArray(), entries["assets/raw-added.txt"])
        assertContentEquals("patched dex".toByteArray(), entries["classes.dex"])
        assertContentEquals("untouched dex".toByteArray(), entries["classes2.dex"])
        assertEquals(setOf("META-INF/services/kept"), entries.keys.filterTo(HashSet()) { it.startsWith("META-INF/") })
        assertTrue(primaryDex.closed)
    }

    @Test
    fun `a complete dex set replaces every input dex file`() {
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "classes.dex" to "original dex".toByteArray(),
                    "classes2.dex" to "stale dex".toByteArray()
                )
            )
        }
        val result = PatcherResult(
            setOf(PatcherResult.PatchedDexFile("classes.dex", "patched dex".byteInputStream())),
            PatcherResult.PatchedResources(null, null, emptySet(), emptySet())
        )

        result.applyTo(targetApk)

        val entries = readZip(targetApk)
        assertContentEquals("patched dex".toByteArray(), entries["classes.dex"])
        assertFalse("classes2.dex" in entries)
    }

    @Test
    fun `dex files stored uncompressed are stored and aligned`() {
        // The resource APK leaves out the DEX files it replaces, so only the result tells how to store them.
        val resourcesApk = temporaryDirectory.resolve("resources.apk").also { apk ->
            writeZip(apk, mapOf("resources.arsc" to "table".toByteArray(), "assets/odd.txt" to "x".toByteArray()))
        }
        val dex = ByteArray(4096) { (it % 3).toByte() }
        val result = PatcherResult(
            setOf(
                PatcherResult.PatchedDexFile("classes.dex", ByteArrayInputStream(dex)),
                PatcherResult.PatchedDexFile("classes2.dex", ByteArrayInputStream(dex))
            ),
            PatcherResult.PatchedResources(resourcesApk, null, emptySet(), emptySet()),
            storeDexUncompressed = true
        )
        val targetApk = temporaryDirectory.resolve("target.apk")

        result.applyTo(targetApk)

        ZipFile(targetApk).use { zip ->
            assertEquals(ZipEntry.STORED, zip.getEntry("classes.dex").method)
            assertEquals(ZipEntry.STORED, zip.getEntry("classes2.dex").method)
        }
        assertContentEquals(dex, readZip(targetApk)["classes.dex"])
        assertEquals(0L, dexDataOffsetOf(targetApk) % 4, "classes.dex is aligned to 4")
    }

    /** The offset of the data of the `classes.dex` entry of [apk], after its local header. */
    private fun dexDataOffsetOf(apk: File): Long {
        val bytes = apk.readBytes()
        val nameBytes = "classes.dex".toByteArray()
        val headerAt = (0..bytes.size - 30 - nameBytes.size).first { i ->
            bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 3.toByte() && bytes[i + 3] == 4.toByte() &&
                (bytes[i + 26].toInt() and 0xff) == nameBytes.size &&
                bytes.copyOfRange(i + 30, i + 30 + nameBytes.size).contentEquals(nameBytes)
        }
        fun u16(at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
        return (headerAt + 30 + u16(headerAt + 26) + u16(headerAt + 28)).toLong()
    }

    @Test
    fun `an entry deleted and then recreated keeps the recreated content`() {
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(apk, mapOf("assets/data.bin" to "original".toByteArray()))
        }
        val otherResources = temporaryDirectory.resolve("other-resources").also { directory ->
            directory.resolve("assets/data.bin").apply {
                parentFile.mkdirs()
                writeText("recreated")
            }
        }
        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, otherResources, emptySet(), setOf("assets/data.bin"))
        )

        result.applyTo(targetApk)

        assertContentEquals("recreated".toByteArray(), readZip(targetApk)["assets/data.bin"])
    }

    @Test
    fun `input dex files survive when no bytecode was patched`() {
        val resourcesApk = temporaryDirectory.resolve("resources.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "resources.arsc" to "table".toByteArray(),
                    "classes.dex" to "original dex".toByteArray(),
                    "classes2.dex" to "original dex 2".toByteArray()
                )
            )
        }
        val targetApk = temporaryDirectory.resolve("target.apk")
        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(resourcesApk, null, emptySet(), emptySet())
        )

        result.applyTo(targetApk)

        val entries = readZip(targetApk)
        assertContentEquals("original dex".toByteArray(), entries["classes.dex"])
        assertContentEquals("original dex 2".toByteArray(), entries["classes2.dex"])
        assertContentEquals("table".toByteArray(), entries["resources.arsc"])
    }

    @Test
    fun `an entry written with a data descriptor keeps its local and central headers consistent`() {
        // ZipOutputStream writes deflated entries with a data descriptor (general purpose bit 3),
        // as the build tools of about 2012 did. The first entry is not moved when the one after
        // it is deleted, so only its central directory header gets rewritten.
        val payload = ByteArray(300) { it.toByte() }
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(apk, mapOf("res/raw/first.dat" to payload, "assets/second.bin" to "second".toByteArray()))
        }
        assertTrue(generalPurposeFlags(targetApk).getValue("res/raw/first.dat").first and 8 != 0, "precondition")

        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, null, emptySet(), setOf("assets/second.bin"))
        )
        result.applyTo(targetApk)

        generalPurposeFlags(targetApk).forEach { (name, flags) ->
            assertEquals(flags.first and 8, flags.second and 8, "$name: data descriptor bit, local vs central header")
        }
        assertContentEquals(payload, readZip(targetApk)["res/raw/first.dat"])
    }

    @Test
    fun `large entries written with data descriptors keep their content`() {
        val payload = ByteArray(3 * 1024 * 1024) { (it % 251).toByte() }
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(
                apk,
                mapOf(
                    "res/raw/first.dat" to payload,
                    "res/raw/second.dat" to payload,
                    "assets/second.bin" to "second".toByteArray()
                )
            )
        }
        assertTrue(generalPurposeFlags(targetApk).getValue("res/raw/first.dat").first and 8 != 0, "precondition")

        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, null, emptySet(), setOf("assets/second.bin"))
        )
        result.applyTo(targetApk)

        generalPurposeFlags(targetApk).forEach { (name, flags) ->
            assertEquals(flags.first and 8, flags.second and 8, "$name: data descriptor bit, local vs central header")
        }
        val entries = readZip(targetApk)
        assertContentEquals(payload, entries["res/raw/first.dat"])
        assertContentEquals(payload, entries["res/raw/second.dat"])
    }

    @Test
    fun `applyTo with no changes leaves a data descriptor entry untouched`() {
        // The entry name puts its data at a 4-byte aligned offset, so realigning changes nothing either.
        val payload = ByteArray(300) { it.toByte() }
        val targetApk = temporaryDirectory.resolve("target.apk").also { apk ->
            writeZip(apk, mapOf("res/raw/ab.dat" to payload))
        }
        assertTrue(generalPurposeFlags(targetApk).getValue("res/raw/ab.dat").first and 8 != 0, "precondition")
        val before = targetApk.readBytes()

        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, null, emptySet(), emptySet())
        )
        result.applyTo(targetApk)

        assertContentEquals(before, targetApk.readBytes())
        assertContentEquals(payload, readZip(targetApk)["res/raw/ab.dat"])
    }

    @Test
    fun `a signed APK verifies to the certificate it was signed with`() {
        val signedApk = temporaryDirectory.resolve("signed.apk")
        ApkSigner.newApkSigner("Test", signingKey).signApk(manifestApk(), signedApk)

        assertEquals(
            listOf(signingKey.certificate),
            ApkUtils.verifiedSigningCertificates(signedApk, PLATFORM_VERSION)
        )
    }

    @Test
    fun `signing in place replaces an earlier signature`() {
        val apk = manifestApk()
        ApkSigner.newApkSigner("Old", otherSigningKey).signApk(apk, apk)
        ApkSigner.newApkSigner("Test", signingKey).signApk(apk, apk)

        assertEquals(listOf(signingKey.certificate), ApkUtils.verifiedSigningCertificates(apk, PLATFORM_VERSION))
    }

    @Test
    fun `an APK declaring an Android version before 8 is signed for Android 8`() {
        val apk = manifestApk(minSdkVersion = 21)
        ApkSigner.newApkSigner("Test", signingKey).signApk(apk, apk)

        assertEquals(listOf(signingKey.certificate), ApkUtils.verifiedSigningCertificates(apk, 26))
        assertFalse(readZip(apk).keys.any { it.startsWith("META-INF/") }, "no v1 signature files")
    }

    @Test
    fun `the signing block apksig writes is rebuilt byte for byte`() {
        val signedApk = temporaryDirectory.resolve("signed.apk")
        ApkSigner.newApkSigner("Test", signingKey).signApk(manifestApk(), signedApk)
        val block = signingBlockOf(signedApk)

        assertContentEquals(block, ApkSigningBlock.build(ApkSigningBlock.parse(ByteBuffer.wrap(block))))
    }

    @Test
    fun `a v2 signature handed to the signer takes the v2 slot beside a v3 signature`() {
        val apk = manifestApk(minSdkVersion = 28)
        val original = temporaryDirectory.resolve("original.apk")
        ApkSigner.newApkSigner("Original", otherSigningKey).signApk(apk, original)
        val originalV2Signature = ApkSigningBlock.valueOf(original, ApkSignatureScheme.V2.id)!!
        ApkSigningBlock.writeRetainedV2Signature(apk, originalV2Signature)

        val warnings = warningsLoggedBy(ApkSigner::class.java.name) {
            ApkSigner.newApkSigner("Test", signingKey).signApk(apk, apk)
        }

        val entries = RandomAccessFile(apk, "r").use { ApkSigningBlock.entriesOf(DataSources.asDataSource(it)) }
        assertEquals(
            listOf(ApkSignatureScheme.V2.id, ApkSignatureScheme.V3.id, ApkSigningBlock.PADDING_ID),
            entries.map { it.id },
            "the hand-off pair is gone"
        )
        assertContentEquals(originalV2Signature, entries.first().value)
        assertEquals(0, signingBlockOf(apk).size % 4096, "the block fills whole pages")
        for (platformVersion in listOf(28, 36)) {
            assertEquals(
                listOf(signingKey.certificate),
                ApkUtils.verifiedSigningCertificates(apk, platformVersion),
                "Android $platformVersion verifies the v3 signature"
            )
        }
        assertEquals(emptyList(), warnings, "an APK for Android 9 and later needs no warning")
    }

    @Test
    fun `re-signing an APK that has a v2 signature keeps none of it`() {
        val apk = manifestApk()
        ApkSigner.newApkSigner("Old", otherSigningKey).signApk(apk, apk)
        val oldV2Signature = ApkSigningBlock.valueOf(apk, ApkSignatureScheme.V2.id)!!

        ApkSigner.newApkSigner("Test", signingKey).signApk(apk, apk)

        val entries = RandomAccessFile(apk, "r").use { ApkSigningBlock.entriesOf(DataSources.asDataSource(it)) }
        assertEquals(listOf(ApkSignatureScheme.V2.id, ApkSigningBlock.PADDING_ID), entries.map { it.id }, "v2 alone")
        assertFalse(oldV2Signature.contentEquals(entries.first().value), "the old v2 signature is replaced")
        assertEquals(listOf(signingKey.certificate), ApkUtils.verifiedSigningCertificates(apk, 26))
    }

    @Test
    fun `an unsigned APK verifies to no certificates`() {
        assertEquals(emptyList(), ApkUtils.verifiedSigningCertificates(manifestApk(), PLATFORM_VERSION))
    }

    @Test
    fun `a file that is not an APK verifies to no certificates`() {
        val notApk = temporaryDirectory.resolve("not.apk").apply { writeText("not an archive") }

        assertEquals(emptyList(), ApkUtils.verifiedSigningCertificates(notApk, PLATFORM_VERSION))
    }

    @Test
    fun `a file that cannot be read gives no answer`() {
        assertNull(ApkUtils.verifiedSigningCertificates(temporaryDirectory.resolve("missing.apk"), PLATFORM_VERSION))
    }

    /** The APK Signing Block of [apk], read with apksig. */
    private fun signingBlockOf(apk: File): ByteArray = RandomAccessFile(apk, "r").use { file ->
        val data = DataSources.asDataSource(file)
        val contents = ApkSigUtils.findApkSigningBlock(data, ApkSigUtils.findZipSections(data)).contents
        ByteArray(contents.size().toInt()).also { contents.getByteBuffer(0, it.size).get(it) }
    }

    /** The warnings logged by the logger [name] while [action] runs. */
    private fun warningsLoggedBy(name: String, action: () -> Unit): List<String> {
        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level.intValue() >= Level.WARNING.intValue()) warnings += record.message
            }

            override fun flush() {}
            override fun close() {}
        }
        val logger = Logger.getLogger(name).apply { addHandler(handler) }
        try {
            action()
        } finally {
            logger.removeHandler(handler)
        }
        return warnings
    }

    /** An unsigned APK carrying only a manifest, which is all signing and verifying read. */
    private fun manifestApk(minSdkVersion: Int = PLATFORM_VERSION): File {
        val apk = temporaryDirectory.resolve("unsigned.apk")
        ApkModule().use { module ->
            val manifest = AndroidManifestBlock()
            manifest.packageName = "com.test.signed"
            manifest.versionCode = 1
            manifest.versionName = "1.0"
            manifest.setMinSdkVersion(minSdkVersion)
            module.setManifest(manifest)
            module.writeApk(apk)
        }
        return apk
    }

    /** Entry name to (local header flags, central directory flags), read straight from the bytes. */
    private fun generalPurposeFlags(file: File): Map<String, Pair<Int, Int>> {
        val bytes = file.readBytes()
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val eocd = (bytes.size - 22 downTo 0).first { buffer.getInt(it) == 0x06054b50 }
        var offset = buffer.getInt(eocd + 16)
        val flags = mutableMapOf<String, Pair<Int, Int>>()
        repeat(buffer.getShort(eocd + 10).toInt() and 0xFFFF) {
            val nameLength = buffer.getShort(offset + 28).toInt() and 0xFFFF
            val extraLength = buffer.getShort(offset + 30).toInt() and 0xFFFF
            val commentLength = buffer.getShort(offset + 32).toInt() and 0xFFFF
            val name = String(bytes, offset + 46, nameLength, Charsets.UTF_8)
            val localHeader = buffer.getInt(offset + 42)
            flags[name] = (buffer.getShort(localHeader + 6).toInt() and 0xFFFF) to
                (buffer.getShort(offset + 8).toInt() and 0xFFFF)
            offset += 46 + nameLength + extraLength + commentLength
        }
        return flags
    }

    @Test
    fun `stored native libraries start on a 16 KiB boundary`() {
        val library = ByteArray(5000) { it.toByte() }
        val targetApk = temporaryDirectory.resolve("target.apk")
        ZipOutputStream(targetApk.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("assets/pad.txt").apply { time = 0 })
            output.write("padding to move the next entry off any boundary".toByteArray())
            output.closeEntry()
            output.putNextEntry(
                ZipEntry("lib/arm64-v8a/libtest.so").apply {
                    method = ZipEntry.STORED
                    size = library.size.toLong()
                    compressedSize = library.size.toLong()
                    crc = CRC32().apply { update(library) }.value
                }
            )
            output.write(library)
            output.closeEntry()
        }
        val result = PatcherResult(
            emptySet(),
            PatcherResult.PatchedResources(null, temporaryDirectory.resolve("none"), emptySet(), emptySet())
        )

        result.applyTo(targetApk)

        val bytes = targetApk.readBytes()
        val name = "lib/arm64-v8a/libtest.so".toByteArray()
        val headerAt = (0..bytes.size - 4).first { i ->
            bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 3.toByte() && bytes[i + 3] == 4.toByte() &&
                bytes.copyOfRange(i + 30, i + 30 + name.size).contentEquals(name)
        }
        fun u16(at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
        val dataAt = headerAt + 30 + u16(headerAt + 26) + u16(headerAt + 28)
        assertEquals(0, dataAt % 16384)
    }

    private fun writeZip(file: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(file.outputStream()).use { output ->
            entries.forEach { (name, contents) ->
                output.putNextEntry(ZipEntry(name))
                output.write(contents)
                output.closeEntry()
            }
        }
    }

    /**
     * Writes an APK whose first, stored entry covers the local header and data of `AndroidManifest.xml`,
     * as signature killer tools produce.
     */
    private fun writeOverlappingZip(file: File) {
        val originName = "assets/SignatureKiller/origin.apk"
        val manifestName = "AndroidManifest.xml"
        val originData = ByteArray(200) { 'o'.code.toByte() }
        val manifestData = "manifest-data".toByteArray()
        ZipOutputStream(file.outputStream()).use { output ->
            listOf(originName to originData, manifestName to manifestData).forEach { (name, contents) ->
                output.putNextEntry(
                    ZipEntry(name).apply {
                        method = ZipEntry.STORED
                        size = contents.size.toLong()
                        compressedSize = contents.size.toLong()
                        crc = CRC32().apply { update(contents) }.value
                        time = 0
                    }
                )
                output.write(contents)
                output.closeEntry()
            }
        }

        val bytes = file.readBytes()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val eocd = (bytes.size - 22 downTo 0).first { buffer.getInt(it) == 0x06054b50 }
        val entryCount = buffer.getShort(eocd + 10).toInt() and 0xFFFF
        var centralOffset = buffer.getInt(eocd + 16)
        var originCentral = -1
        var originOffset = -1
        var manifestOffset = -1
        var manifestSize = 0
        repeat(entryCount) {
            val nameLength = buffer.getShort(centralOffset + 28).toInt() and 0xFFFF
            val extraLength = buffer.getShort(centralOffset + 30).toInt() and 0xFFFF
            val commentLength = buffer.getShort(centralOffset + 32).toInt() and 0xFFFF
            val name = String(bytes, centralOffset + 46, nameLength, Charsets.UTF_8)
            when (name) {
                originName -> {
                    originCentral = centralOffset
                    originOffset = buffer.getInt(centralOffset + 42)
                }
                manifestName -> {
                    manifestOffset = buffer.getInt(centralOffset + 42)
                    manifestSize = buffer.getInt(centralOffset + 24)
                }
            }
            centralOffset += 46 + nameLength + extraLength + commentLength
        }

        fun localHeaderSize(offset: Int): Int {
            val nameLength = buffer.getShort(offset + 26).toInt() and 0xFFFF
            val extraLength = buffer.getShort(offset + 28).toInt() and 0xFFFF
            return 30 + nameLength + extraLength
        }

        val originDataStart = originOffset + localHeaderSize(originOffset)
        val overlapEnd = manifestOffset + localHeaderSize(manifestOffset) + manifestSize
        val overlapSize = overlapEnd - originDataStart
        val crc = CRC32().apply { update(bytes, originDataStart, overlapSize) }.value
        buffer.putInt(originOffset + 14, crc.toInt())
        buffer.putInt(originOffset + 18, overlapSize)
        buffer.putInt(originOffset + 22, overlapSize)
        buffer.putInt(originCentral + 16, crc.toInt())
        buffer.putInt(originCentral + 20, overlapSize)
        buffer.putInt(originCentral + 24, overlapSize)
        file.writeBytes(bytes)
    }

    private fun readZip(file: File): Map<String, ByteArray> =
        ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { entry ->
                entry.name to zip.getInputStream(entry).use { it.readBytes() }
            }
        }

    private companion object {
        const val PLATFORM_VERSION = 30

        // Generating a key takes a while, so every test signs with the same one
        val signingKey by lazy {
            ApkSigner.newPrivateKeyCertificatePair("Test", Date(System.currentTimeMillis() + 86_400_000L))
        }
        val otherSigningKey by lazy {
            ApkSigner.newPrivateKeyCertificatePair("Old", Date(System.currentTimeMillis() + 86_400_000L))
        }
    }

    private class CloseTrackingInputStream(contents: ByteArray) : ByteArrayInputStream(contents) {
        var closed = false
            private set

        override fun close() {
            closed = true
            super.close()
        }
    }
}
