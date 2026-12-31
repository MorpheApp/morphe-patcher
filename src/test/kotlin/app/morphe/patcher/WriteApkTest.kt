/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

// The patch types patch bundles were built with decode what they use before patches execute, which
// is what most of these tests write the APK after, so they keep using them
@file:Suppress("DEPRECATION")

package app.morphe.patcher

import app.morphe.patcher.apk.ApkSignatureScheme
import app.morphe.patcher.apk.ApkSigner
import app.morphe.patcher.apk.ApkSigningBlock
import app.morphe.patcher.apk.ApkUtils
import app.morphe.patcher.apk.ApkUtils.applyTo
import app.morphe.patcher.apk.ApkUtils.writeAlignedApk
import app.morphe.patcher.apk.CompressedDexFiles
import app.morphe.patcher.apk.CopiedEntries
import app.morphe.patcher.apk.overlapDexCompression
import app.morphe.patcher.logging.PhaseTimings
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.PatchBundleInfo
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.retainOriginalV1Signature
import app.morphe.patcher.patch.retainOriginalV2Signature
import app.morphe.patcher.resource.CpuArchitecture
import app.morphe.patcher.resource.coder.ArsclibResourceCoder
import app.morphe.patcher.resource.coder.FULL_RESOURCE_ENCODE_PROPERTY
import app.morphe.patcher.resource.coder.ResourceTestApk
import com.android.apksig.KeyConfig
import com.android.apksig.util.DataSources
import com.android.tools.build.apkzlib.zip.ZFile
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.TableBlock
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.Date
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.android.apksig.ApkSigner as ApkSigSigner

/**
 * Writes the patched APK with [Patcher.writeApk] and compares it with what [Patcher.get] followed by
 * [ApkUtils.applyTo] writes for the same input and patches, as hosts apply it.
 */
internal class WriteApkTest {
    @TempDir
    lateinit var tempDir: File

    private data class Entry(val crc: Long, val size: Long, val method: Int)

    private class Config(
        val keepArchitectures: Set<CpuArchitecture> = emptySet(),
        val progress: PatcherProgress? = null
    )

    // region Scenarios

    @ParameterizedTest
    @ValueSource(strings = ["on request", "up front", "full rebuild"])
    fun `a resource patch writes what applyTo writes`(decoding: String) {
        val input = inputApk {
            add("assets/recreate.txt", "original ".repeat(50))
            add("assets/tiny.txt", "x")
            add("assets/delete.txt", "delete ".repeat(50))
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
            addStored("lib/x86/libfoo.so", ByteArray(3000) { it.toByte() })
            add("lib/x86/libcompressed.so", "compressed library ".repeat(100))
            add("META-INF/CERT.SF", "signature file")
            add("META-INF/MANIFEST.MF", "manifest")
        }
        val patches = {
            val patch = resourcePatch("Change resources") {
                execute {
                    document("res/values/strings.xml").use { document ->
                        val strings = document.getElementsByTagName("string")
                        for (index in 0 until strings.length) {
                            val string = strings.item(index)
                            if (string.attributes.getNamedItem("name").nodeValue == "hello") string.textContent = "Patched"
                        }
                    }
                    get("res/drawable/added.png", false).apply {
                        parentFile.mkdirs()
                        writeBytes(ByteArray(2000) { (it % 7).toByte() })
                    }
                    delete("res/drawable-xxhdpi/icon.png")
                    get("assets/added.txt").writeText("added ".repeat(100))
                    get("assets/added-tiny.txt").writeText("y")
                    delete("assets/delete.txt")
                    delete("assets/recreate.txt")
                    get("assets/recreate.txt").writeText("recreated ".repeat(40))
                }
            }
            setOf(if (decoding == "up front") patch.builtFor("1.15.1") else patch.builtFor(ON_REQUEST))
        }
        val config = Config(keepArchitectures = setOf(CpuArchitecture.ARM64_V8A))

        val (applied, written) = withFullRebuild(decoding == "full rebuild") { patchBothWays(input, config, patches) }

        val entries = assertSameApk(applied, written)
        assertTrue("res/drawable-xxhdpi/icon.png" !in entries)
        assertTrue("assets/delete.txt" !in entries)
        assertTrue("lib/x86/libfoo.so" !in entries)
        assertTrue("lib/arm64-v8a/libfoo.so" in entries)
        assertTrue("META-INF/CERT.SF" !in entries && "META-INF/MANIFEST.MF" !in entries)
        assertContentEquals("recreated ".repeat(40).toByteArray(), read(written, "assets/recreate.txt"))
        assertContentEquals("added ".repeat(100).toByteArray(), read(written, "assets/added.txt"))
        assertSigns(written)
    }

    @ParameterizedTest
    @ValueSource(strings = ["on request", "up front", "full rebuild"])
    fun `patching again in the same process compiles the same resources`(decoding: String) {
        val input = inputApk {}
        // The same size as the file it replaces when decoded on request, where an edit within one tick of
        // the file time is told apart by the content. Longer when decoded up front, where only metadata is compared.
        val patched = if (decoding == "up front") "Patched by a patch" else "Patched"
        val patches = {
            val patch = resourcePatch("Change a string") {
                execute {
                    document("res/values/strings.xml").use { document ->
                        val strings = document.getElementsByTagName("string")
                        for (index in 0 until strings.length) {
                            val string = strings.item(index)
                            if (string.attributes.getNamedItem("name").nodeValue == "hello") string.textContent = patched
                        }
                    }
                }
            }
            setOf(if (decoding == "up front") patch.builtFor("1.15.1") else patch.builtFor(ON_REQUEST))
        }

        val tables = withFullRebuild(decoding == "full rebuild") {
            listOf("first", "second").map { name ->
                val result = patcher(input, name, Config(), patches()).use { it.get() }
                read(assertNotNull(result.resources.resourcesApk), "resources.arsc")
            }
        }

        assertContentEquals(tables[0], tables[1], "the second run compiles what the first one does")
        val packageBlock = TableBlock.load(ByteArrayInputStream(tables[1])).listPackages().single()
        assertEquals(patched, packageBlock.getEntry("", "string", "hello").resValue.dataAsString)
        // Decoded as the first run of a process decodes it, not with the string decoder of the encoder.
        assertEquals("It's \"quoted\"", packageBlock.getEntry("", "string", "escaped").resValue.dataAsString)
    }

    @Test
    fun `a raw resource patch writes what applyTo writes and copies the table and manifest`() {
        val input = inputApk {
            add("assets/recreate.txt", "original ".repeat(50))
            add("assets/delete.txt", "delete ".repeat(50))
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
        }
        val patches = {
            setOf(
                rawResourcePatch("Change raw files") {
                    execute {
                        get("assets/added.txt").writeText("added ".repeat(100))
                        get("assets/added-tiny.txt").writeText("y")
                        delete("assets/delete.txt")
                        delete("assets/recreate.txt")
                        get("assets/recreate.txt").writeText("recreated ".repeat(40))
                    }
                }
            )
        }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertCopiedAsTheyAre(input, written, "resources.arsc", "AndroidManifest.xml")
        assertTrue("assets/delete.txt" !in entries)
        assertContentEquals("recreated ".repeat(40).toByteArray(), read(written, "assets/recreate.txt"))
        assertSigns(written)
    }

    @Test
    fun `a bytecode patch writes what applyTo writes`() {
        val input = inputApk {
            add("classes.dex", dexOf("La;", "Lc;"))
            add("classes2.dex", dexOf("Lb;"))
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
            addStored("lib/x86/libfoo.so", ByteArray(3000) { it.toByte() })
        }
        val patches = { setOf(bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } }) }
        val config = Config(setOf(CpuArchitecture.ARM64_V8A))

        val (applied, written) = patchBothWays(input, config, patches)

        val entries = assertSameApk(applied, written)
        assertCopiedAsTheyAre(input, written, "resources.arsc", "AndroidManifest.xml")
        assertTrue("lib/x86/libfoo.so" !in entries)
        // A partial set: the stripped original, the new file and the untouched original.
        assertEquals(setOf("classes.dex", "classes2.dex", "classes3.dex"), entries.keys.filter { it.endsWith(".dex") }.toSet())
        assertEquals(setOf("La;"), typesIn(read(written, "classes3.dex")))
        assertEquals(entryOf(input, "classes2.dex"), entries["classes2.dex"])
        assertSigns(written)
    }

    @ParameterizedTest
    @ValueSource(strings = ["resource", "bytecode"])
    fun `a patch that retains the v1 signature keeps the signature files of the input`(patchType: String) {
        val original = ApkSigner.newPrivateKeyCertificatePair("Original", Date(System.currentTimeMillis() + 86_400_000))
        val unsigned = inputApk {
            add("assets/kept.txt", "kept ".repeat(50))
            add("classes.dex", dexOf("La;"))
        }
        val input = v1Signed(unsigned, original)
        assertEquals(listOf(original.certificate), ApkUtils.verifiedSigningCertificates(input, 23), "the input is v1 signed")
        val signatureFiles = entriesOf(input).keys.filter { it.startsWith("META-INF/") }
        assertEquals(3, signatureFiles.size, "MANIFEST.MF, ORIGINAL.SF and ORIGINAL.RSA: $signatureFiles")
        val patches = {
            setOf(
                if (patchType == "resource") {
                    resourcePatch("Retain the v1 signature") {
                        execute {
                            retainOriginalV1Signature()
                            get("assets/added.txt").writeText("added ".repeat(100))
                        }
                    }.builtFor(ON_REQUEST)
                } else {
                    bytecodePatch("Retain the v1 signature") {
                        execute {
                            retainOriginalV1Signature()
                            mutableClassDefBy("La;")
                        }
                    }
                }
            )
        }
        val (applied, written) = patchBothWays(input, Config(), patches)

        assertSameApk(applied, written)
        val signingMessages = messagesLoggedBy(ApkSigner::class.java.name) { assertSigns(written) }
        assertTrue("Signing APK (preserving v1 signature)" in signingMessages, "$signingMessages")
        // Signing in place leaves the entries as they are, and only the v2 signature counts.
        signatureFiles.forEach { name -> assertContentEquals(read(input, name), read(written, name), name) }
        assertFalse(original.certificate in ApkUtils.verifiedSigningCertificates(written, PLATFORM_VERSION)!!)
    }

    @ParameterizedTest
    @ValueSource(strings = ["resource", "bytecode"])
    fun `a patch that retains the v2 signature keeps the v2 signature of the input beside a v3 signature`(
        patchType: String
    ) {
        val original = ApkSigner.newPrivateKeyCertificatePair("Original", Date(System.currentTimeMillis() + 86_400_000))
        val unsigned = inputApk {
            add("assets/kept.txt", "kept ".repeat(50))
            add("classes.dex", dexOf("La;"))
        }
        val input = v2Signed(unsigned, original)
        assertEquals(listOf(original.certificate), ApkUtils.verifiedSigningCertificates(input, 26), "the input is v2 signed")
        val originalV2Signature = assertNotNull(ApkSigningBlock.valueOf(input, ApkSignatureScheme.V2.id))
        val patches = {
            setOf(
                if (patchType == "resource") {
                    resourcePatch("Retain the v2 signature") {
                        execute {
                            retainOriginalV2Signature()
                            get("assets/added.txt").writeText("added ".repeat(100))
                        }
                    }.builtFor(ON_REQUEST)
                } else {
                    bytecodePatch("Retain the v2 signature") {
                        execute {
                            retainOriginalV2Signature()
                            mutableClassDefBy("La;")
                        }
                    }
                }
            )
        }
        val (applied, written) = patchBothWays(input, Config(), patches)

        assertSameApk(applied, written)
        for (apk in listOf(applied, written)) {
            assertContentEquals(
                originalV2Signature,
                ApkSigningBlock.valueOf(apk, ApkSigningBlock.RETAINED_V2_SIGNATURE_ID),
                "${apk.name} hands the v2 signature of the input to the signer"
            )
            val signingMessages = messagesLoggedBy(ApkSigner::class.java.name) { assertSigns(apk) }
            assertTrue("Signing APK (preserving v2 signature)" in signingMessages, "$signingMessages")
            assertTrue(
                signingMessages.any { "installs only on Android 9" in it },
                "warns about Android 8: $signingMessages"
            )

            val entries = signingBlockEntriesOf(apk)
            assertEquals(
                listOf(ApkSignatureScheme.V2.id, ApkSignatureScheme.V3.id, ApkSigningBlock.PADDING_ID),
                entries.map { it.id },
                apk.name
            )
            assertContentEquals(originalV2Signature, entries.first().value, apk.name)
            // Android 9 and later verify the v3 signature of the new key, while Android 8 verifies the original
            // v2 signature, which the patched files no longer match.
            assertFalse(original.certificate in ApkUtils.verifiedSigningCertificates(apk, PLATFORM_VERSION)!!)
            assertEquals(emptyList(), ApkUtils.verifiedSigningCertificates(apk, 26), apk.name)
        }
    }

    @Test
    fun `retaining the v2 signature of an APK without one signs it with v2 as before`() {
        val input = inputApk { add("classes.dex", dexOf("La;")) }
        val patches = {
            setOf(
                bytecodePatch("Retain the v2 signature") {
                    execute {
                        retainOriginalV2Signature()
                        mutableClassDefBy("La;")
                    }
                }
            )
        }

        lateinit var outputs: Pair<File, File>
        val patchingMessages = messagesLoggedBy(Patcher::class.java.name) {
            outputs = patchBothWays(input, Config(), patches)
        }

        assertEquals(2, patchingMessages.count { it == "The APK being patched has no v2 signature to retain" })
        for (apk in outputs.toList()) {
            assertNull(ApkSigningBlock.valueOf(apk, ApkSigningBlock.RETAINED_V2_SIGNATURE_ID), apk.name)
            assertSigns(apk)
            assertEquals(
                listOf(ApkSignatureScheme.V2.id, ApkSigningBlock.PADDING_ID),
                signingBlockEntriesOf(apk).map { it.id },
                apk.name
            )
            assertTrue(ApkUtils.verifiedSigningCertificates(apk, 26)!!.isNotEmpty(), "Android 8 installs ${apk.name}")
        }
    }

    @Test
    fun `a parameter a patch renames keeps its name in a method whose instructions it left alone`() {
        val input = inputApk { add("classes.dex", dexWithParameterNamed("count")) }
        assertEquals("count", parameterNameIn(read(input, "classes.dex")), "precondition: the input names it")
        val patches = {
            setOf(
                bytecodePatch("Rename a parameter") {
                    execute {
                        // Only the parameter changes, so the code item of the method is copied as it is,
                        // while the name is in its debug information.
                        mutableClassDefBy("La;").methods.single().parameters.single().setName("renamed")
                    }
                }
            )
        }

        val (applied, written) = patchBothWays(input, Config(), patches)

        assertEquals("renamed", parameterNameIn(read(applied, "classes.dex")))
        assertEquals("renamed", parameterNameIn(read(written, "classes.dex")))
    }

    @Test
    fun `a dex file the input stores is compressed as applyTo compresses it`() {
        val input = inputApk {
            addStored("classes.dex", dexOf("La;", "Lb;"))
        }
        val patches = { setOf(bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } }) }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(ZipEntry.DEFLATED, entries.getValue("classes.dex").method)
    }

    @Test
    fun `a dex file the input stores is compressed even where a partial set leaves it unchanged`() {
        val input = inputApk {
            addStored("classes.dex", dexOf("La;", "Lb;"))
            addStored("classes2.dex", dexOf("Lc;", "Ld;"))
        }
        val patches = { setOf(bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } }) }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(dexOf("Lc;", "Ld;").toList(), read(written, "classes2.dex").toList())
        entries.filterKeys { it.endsWith(".dex") }.forEach { (name, entry) ->
            assertEquals(ZipEntry.DEFLATED, entry.method, name)
        }
    }

    @Test
    fun `the dex files of an app that runs them from the APK are stored as applyTo stores them`() {
        val input = inputApk(useEmbeddedDex = true) {
            addStored("classes.dex", dexOf("La;", "Lb;"))
        }
        val patches = { setOf(bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } }) }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(ZipEntry.STORED, entries.getValue("classes.dex").method)
        assertSigns(applied)
        assertSigns(written)
    }

    @Test
    fun `stripping native libraries without patches writes what applyTo writes`() {
        val input = inputApk {
            add("classes.dex", dexOf("La;"))
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
            addStored("lib/x86/libfoo.so", ByteArray(3000) { it.toByte() })
            add("lib/x86_64/libfoo.so", "compressed library ".repeat(100))
        }

        val (applied, written) = patchBothWays(input, Config(setOf(CpuArchitecture.ARM64_V8A))) { emptySet() }

        val entries = assertSameApk(applied, written)
        assertEquals(setOf("lib/arm64-v8a/libfoo.so"), entries.keys.filter { it.startsWith("lib/") }.toSet())
        assertCopiedAsTheyAre(input, written, "resources.arsc", "AndroidManifest.xml", "classes.dex")
        assertSigns(written)
    }

    @Test
    fun `stripping native libraries with a raw resource patch writes what applyTo writes`() {
        val input = inputApk {
            add("assets/data.txt", "data ".repeat(50))
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
            addStored("lib/x86/libfoo.so", ByteArray(3000) { it.toByte() })
            addStored("lib/x86_64/libfoo.so", ByteArray(3000) { it.toByte() })
        }
        val patches = {
            setOf(
                rawResourcePatch("Change raw files") {
                    execute {
                        get("assets/data.txt").writeText("changed ".repeat(50))
                        get("lib/arm64-v8a/libfoo.so").writeBytes(ByteArray(4000) { 1 })
                        // Changed, but the architecture is not kept.
                        get("lib/x86/libfoo.so").writeBytes(ByteArray(4000) { 2 })
                    }
                }
            )
        }

        val (applied, written) = patchBothWays(input, Config(setOf(CpuArchitecture.ARM64_V8A)), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(setOf("lib/arm64-v8a/libfoo.so"), entries.keys.filter { it.startsWith("lib/") }.toSet())
        assertContentEquals(ByteArray(4000) { 1 }, read(written, "lib/arm64-v8a/libfoo.so"))
        assertSigns(written)
    }

    @ParameterizedTest
    @ValueSource(strings = ["on request", "up front", "full rebuild", "raw"])
    fun `a native library a patch adds is stored when the app maps its libraries from the APK`(decoding: String) {
        val input = inputApk(extractNativeLibs = false) {
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
        }

        val (applied, written) = withFullRebuild(decoding == "full rebuild") {
            patchBothWays(input, Config(), addingNativeLibrary(decoding))
        }

        val entries = assertSameApk(applied, written)
        // Compressible, so only the rule for native libraries stores it.
        assertEquals(ZipEntry.STORED, entries.getValue(ADDED_LIBRARY).method)
        assertEquals(ZipEntry.STORED, entries.getValue("lib/arm64-v8a/libfoo.so").method)
        assertContentEquals(ADDED_LIBRARY_CONTENTS, read(written, ADDED_LIBRARY))
        assertSigns(written)
    }

    @ParameterizedTest
    @ValueSource(strings = ["on request", "raw"])
    fun `a native library a patch adds is compressed when the app extracts its libraries`(decoding: String) {
        val input = inputApk(extractNativeLibs = true) {
            addStored("lib/arm64-v8a/libfoo.so", ByteArray(5000) { it.toByte() })
        }

        val (applied, written) = patchBothWays(input, Config(), addingNativeLibrary(decoding))

        val entries = assertSameApk(applied, written)
        assertEquals(ZipEntry.DEFLATED, entries.getValue(ADDED_LIBRARY).method)
    }

    @Test
    fun `a native library a patch adds is stored when a patch stops the app from extracting its libraries`() {
        val input = inputApk(extractNativeLibs = true) {
            add("lib/arm64-v8a/libfoo.so", "existing library ".repeat(300))
        }
        val patches = {
            setOf(
                resourcePatch("Map libraries from the APK") {
                    execute {
                        document("AndroidManifest.xml").use { document ->
                            val application = document.getElementsByTagName("application").item(0) as Element
                            application.setAttribute("android:extractNativeLibs", "false")
                        }
                        addNativeLibrary()
                    }
                }.builtFor(ON_REQUEST)
            )
        }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(ZipEntry.STORED, entries.getValue(ADDED_LIBRARY).method)
        assertEquals(ZipEntry.STORED, entries.getValue("lib/arm64-v8a/libfoo.so").method)
    }

    @ParameterizedTest
    @ValueSource(strings = ["on request", "up front"])
    fun `a raw resource patch that changes the manifest fails instead of losing the change`(decoding: String) {
        val input = inputApk { add("assets/data.txt", "data") }
        val patches = {
            val patch = rawResourcePatch("Change the manifest") {
                execute { get("AndroidManifest.xml").writeText("<manifest package=\"com.test.app\"/>") }
            }
            setOf(if (decoding == "up front") patch.builtFor("1.15.1") else patch.builtFor(ON_REQUEST))
        }

        val failure = assertFailsWith<PatchException> { patcher(input, "a", Config(), patches()).use { it.get() } }
        assertTrue("A raw resource patch changed AndroidManifest.xml" in failure.message!!, failure.message)

        val written = tempDir.resolve("written.apk")
        assertFailsWith<PatchException> { patcher(input, "b", Config(), patches()).use { it.writeApk(written) } }
        assertFalse(written.exists())
    }

    @Test
    fun `a file a patch writes beside the res directory reaches the root of the APK with a warning`() {
        val input = inputApk { add("assets/data.txt", "data") }
        val patches = {
            setOf(
                resourcePatch("Write beside res") {
                    execute { get("res", false).resolveSibling("beside-res.txt").writeText("beside ".repeat(20)) }
                }.builtFor(ON_REQUEST)
            )
        }

        lateinit var apks: Pair<File, File>
        val messages = messagesLoggedBy(ArsclibResourceCoder::class.java.name) {
            apks = patchBothWays(input, Config(), patches)
        }

        val entries = assertSameApk(apks.first, apks.second)
        assertTrue("beside-res.txt" in entries)
        assertContentEquals("beside ".repeat(20).toByteArray(), read(apks.second, "beside-res.txt"))
        assertTrue(messages.any { "resourceFile(\"beside-res.txt\")" in it }, messages.toString())
    }

    @ParameterizedTest
    @ValueSource(strings = ["on request", "up front"])
    fun `no file is said to be written beside the res directory when no patch writes one`(decoding: String) {
        val input = inputApk { add("assets/data.txt", "data") }
        val patches = {
            // Writes a resource and a root file, the files a patch usually writes, but nothing beside res.
            val patch = resourcePatch("Write resources") {
                execute {
                    get("res/values/strings.xml").apply { writeText(readText()) }
                    get("assets/data.txt").writeText("changed")
                }
            }
            setOf(if (decoding == "up front") patch.builtFor("1.15.1") else patch.builtFor(ON_REQUEST))
        }

        val messages = messagesLoggedBy(ArsclibResourceCoder::class.java.name) {
            patchBothWays(input, Config(), patches)
        }

        assertTrue(messages.none { "was written beside the resources" in it }, messages.toString())
    }

    @ParameterizedTest
    @ValueSource(strings = ["NONE", "RAW_ONLY", "FULL"])
    fun `an input written with data descriptors writes what applyTo writes`(resourceMode: String) {
        val input = withDataDescriptors(
            inputApk {
                add("assets/delete.txt", "delete ".repeat(50))
                add("assets/kept.txt", "kept ".repeat(50))
                add("classes.dex", dexOf("La;"))
            }
        )
        assertTrue(generalPurposeFlags(input).getValue("assets/kept.txt").first and 8 != 0, "precondition")
        val patches: () -> Set<Patch> = {
            when (resourceMode) {
                "NONE" -> setOf(bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } })
                "RAW_ONLY" -> setOf(rawResourcePatch("Delete") { execute { delete("assets/delete.txt") } })
                else -> setOf(resourcePatch("Delete") { execute { delete("assets/delete.txt") } }.builtFor(ON_REQUEST))
            }
        }

        val (applied, written) = patchBothWays(input, Config(), patches)

        assertSameApk(applied, written)
        generalPurposeFlags(written).forEach { (name, flags) ->
            assertEquals(flags.first and 8, flags.second and 8, "$name: data descriptor bit, local vs central header")
        }
        assertContentEquals("kept ".repeat(50).toByteArray(), read(written, "assets/kept.txt"))
        assertSigns(written)
    }

    @ParameterizedTest
    @ValueSource(strings = ["raw", "up front", "on request"])
    fun `native libraries and assets that patches read, change, replace and delete are written as applyTo writes them`(
        decoding: String
    ) {
        val names = listOf("kept", "read", "changed", "replaced", "deleted", "last").flatMap { name ->
            listOf("lib/arm64-v8a/lib$name.so", "assets/$name.bin")
        }
        val input = inputApk {
            names.forEachIndexed { index, name ->
                val contents = ByteArray(20_000 + index) { (it % (index + 5)).toByte() }
                if (index % 3 == 0) addStored(name, contents) else add(name, String(contents, Charsets.US_ASCII))
            }
        }
        fun ResourcePatchContext.changeFiles() = names.forEach { name ->
            when {
                "read" in name -> get(name).readBytes()
                "changed" in name -> get(name).appendText("changed")
                "replaced" in name -> get(name, false).apply { parentFile.mkdirs() }.writeText("replaced ".repeat(50))
                "deleted" in name -> delete(name)
            }
        }
        val patches = {
            setOf(
                when (decoding) {
                    "raw" -> rawResourcePatch("Change files") { execute { changeFiles() } }
                    "up front" -> resourcePatch("Change files") { execute { changeFiles() } }.builtFor("1.15.1")
                    else -> resourcePatch("Change files") { execute { changeFiles() } }.builtFor(ON_REQUEST)
                }
            )
        }

        val (applied, written) = patchBothWays(input, Config(), patches)

        val entries = assertSameApk(applied, written)
        assertEquals(names.filter { "deleted" !in it }.toSet(), entries.keys.intersect(names.toSet()))
        assertCopiedAsTheyAre(input, written, *names.filter { "kept" in it || "read" in it || "last" in it }.toTypedArray())
        assertContentEquals("replaced ".repeat(50).toByteArray(), read(written, "lib/arm64-v8a/libreplaced.so"))
        assertSigns(written)
    }

    @Test
    fun `entries copied ahead that change are written again and nothing is left if writing never ends`() {
        val input = inputApk {
            add("lib/arm64-v8a/libfoo.so", "library ".repeat(1000))
            add("assets/data.bin", "data ".repeat(1000))
        }
        val output = tempDir.resolve("copied.apk")
        val timings = PhaseTimings(Logger.getLogger(WriteApkTest::class.java.name), "test")
        val names = setOf("lib/arm64-v8a/libfoo.so", "assets/data.bin", "assets/missing.bin")

        CopiedEntries(input, names, output, timings).use { copied ->
            val head = assertNotNull(copied.take())
            assertNull(copied.take(), "the APK is handed over once")
            ApkModule.loadApkFile(input).use { module ->
                module.zipEntryMap.remove("assets/data.bin")
                module.writeAlignedApk(output, null, head)
            }
        }
        assertEquals(entriesOf(input) - "assets/data.bin", entriesOf(output))
        assertAligned(output)

        output.writeText("an older file")
        CopiedEntries(input, emptySet(), output, timings).use { copied -> assertNull(copied.take()) }
        assertEquals("an older file", output.readText())
        CopiedEntries(input, names, output, timings).close()
        assertFalse(output.exists(), "what was copied is deleted")
    }

    @Test
    fun `the input APK cannot be written over`() {
        val input = inputApk { }

        Patcher(PatcherConfig(input, tempDir.resolve("patcher"))).use { patcher ->
            patcher += emptySet()
            runBlocking { patcher().toList() }
            assertFailsWith<IllegalArgumentException> {
                patcher.writeApk(File(input.parentFile, "../${input.parentFile.name}/./${input.name}"))
            }
        }
        assertTrue(input.isFile)
    }

    @Test
    fun `compressing the dex files after the resources are encoded writes what overlapping it writes`() {
        val input = inputApk {
            add("classes.dex", dexOf("La;", "Lc;"))
            addStored("classes2.dex", dexOf("Lb;"))
        }
        val patches = {
            setOf(
                bytecodePatch("Change a class") { execute { mutableClassDefBy("La;") } },
                resourcePatch("Add a file") { execute { get("assets/added.txt").writeText("added ".repeat(100)) } }
                    .builtFor(ON_REQUEST)
            )
        }
        val config = Config()

        val overlapping = tempDir.resolve("overlapping.apk")
        patcher(input, "overlapping", config, patches()).use { it.writeApk(overlapping) }
        val deferred = tempDir.resolve("deferred.apk")
        withoutOverlap { patcher(input, "deferred", config, patches()).use { it.writeApk(deferred) } }

        assertTrue(overlapDexCompression, "the switch is restored")
        assertFalse(tempDir.resolve("deferred/patched/dex.zip").exists(), "the temporary DEX archive is deleted")
        assertEquals(entriesOf(overlapping), entriesOf(deferred))
        assertContentEquals(overlapping.readBytes(), deferred.readBytes())
        assertAligned(deferred)
        assertSigns(deferred)
    }

    @Test
    fun `deferred compression does not start before await and close cleans up without it`() {
        var closed = false
        val stream = object : InputStream() {
            override fun read(): Int = throw AssertionError("read before await")
            override fun close() {
                closed = true
            }
        }
        val archive = tempDir.resolve("patched/dex.zip").apply { parentFile.mkdirs(); writeText("stale") }
        val timings = PhaseTimings(Logger.getLogger(WriteApkTest::class.java.name), "test")

        CompressedDexFiles(
            listOf(PatcherResult.PatchedDexFile("classes.dex", stream)),
            archive,
            false,
            timings,
            overlap = false
        ).close()

        assertTrue(closed, "the stream is closed")
        assertFalse(archive.exists(), "the temporary archive is deleted")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `a dex file that cannot be read fails writing and leaves no temporary archive`(overlap: Boolean) {
        var closed = false
        val stream = object : InputStream() {
            override fun read(): Int = throw IOException("unreadable")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("unreadable")
            override fun close() {
                closed = true
            }
        }
        val archive = tempDir.resolve("patched/dex.zip")
        val timings = PhaseTimings(Logger.getLogger(WriteApkTest::class.java.name), "test")

        val failure = CompressedDexFiles(
            listOf(PatcherResult.PatchedDexFile("classes.dex", stream)),
            archive,
            false,
            timings,
            overlap
        ).use { dexFiles -> assertFails { dexFiles.await() } }

        assertTrue(generateSequence(failure) { it.cause }.any { it.message == "unreadable" }, failure.toString())
        assertTrue(closed, "the stream is closed")
        assertFalse(archive.exists(), "the temporary archive is deleted")
    }

    @Test
    fun `reports how far reading the resource table and writing the apk got`() {
        val reports = Collections.synchronizedList(mutableListOf<Triple<PatcherTask, Long, Long>>())
        val input = inputApk { add("assets/asset.txt", "asset ".repeat(50)) }
        val patch = patch("Read a string") {
            execute { document("res/values/strings.xml").use { } }
        }
        val config = Config(progress = { task, done, total -> reports += Triple(task, done, total) })

        patcher(input, "a", config, setOf(patch.builtFor(ON_REQUEST))).use { it.writeApk(tempDir.resolve("written.apk")) }

        // Counted by hooks in ARSCLib, which an update of the library could leave without a caller
        listOf(PatcherTask.DECODING_RESOURCES, PatcherTask.WRITING_APK).forEach { task ->
            val ofTask = reports.filter { it.first == task }
            assertTrue(ofTask.any { (_, done, total) -> done in 1 until total }, "$task reports progress on its way: $ofTask")
        }
        reports.groupBy { it.first }.forEach { (task, ofTask) ->
            assertEquals(ofTask.last().third, ofTask.last().second, "$task ends done: $ofTask")
        }
    }

    // endregion

    // region Running the patcher

    private fun <T : Patch> T.builtFor(patcherVersion: String) = apply {
        bundle = PatchBundleInfo(File("Patches.mpp"), "Patches", "1.0.0", patcherVersion)
    }

    private fun <T> withFullRebuild(fullRebuild: Boolean, block: () -> T): T {
        if (!fullRebuild) return block()
        System.setProperty(FULL_RESOURCE_ENCODE_PROPERTY, "true")
        try {
            return block()
        } finally {
            System.clearProperty(FULL_RESOURCE_ENCODE_PROPERTY)
        }
    }

    private fun <T> withoutOverlap(block: () -> T): T {
        val previous = overlapDexCompression
        overlapDexCompression = false
        try {
            return block()
        } finally {
            overlapDexCompression = previous
        }
    }

    private fun patcher(input: File, name: String, config: Config, patches: Set<Patch>): Patcher {
        return Patcher(
            PatcherConfig(
                input,
                tempDir.resolve(name),
                keepArchitectures = config.keepArchitectures,
                progress = config.progress
            )
        ).also { patcher ->
            patcher += patches
            runBlocking { patcher().toList() }.forEach { assertNull(it.exception, it.exception?.stackTraceToString()) }
        }
    }

    /**
     * Patches [input] with [get][Patcher.get] and [applyTo] as hosts do, and with [Patcher.writeApk].
     *
     * @return The APK of each.
     */
    private fun patchBothWays(input: File, config: Config, patches: () -> Set<Patch>): Pair<File, File> {
        val applied = tempDir.resolve("applied.apk")
        val result = patcher(input, "a", config, patches()).use { it.get() }
        // The compiled resource APK is the base when there is one, which applyTo copies.
        if (result.resources.resourcesApk == null) input.copyTo(applied, overwrite = true)
        result.applyTo(applied)

        val written = tempDir.resolve("written.apk")
        patcher(input, "b", config, patches()).use { it.writeApk(written) }

        assertFalse(tempDir.resolve("b/patched/dex.zip").exists(), "the temporary DEX archive is deleted")
        assertFalse(tempDir.resolve("b/patched/other-files.zip").exists(), "the temporary archive is deleted")
        return applied to written
    }

    /** Patches that add [ADDED_LIBRARY], with a raw resource patch if [decoding] is "raw". */
    private fun addingNativeLibrary(decoding: String): () -> Set<Patch> = {
        setOf(
            when (decoding) {
                "raw" -> rawResourcePatch("Add a native library") { execute { addNativeLibrary() } }
                "up front" -> resourcePatch("Add a native library") { execute { addNativeLibrary() } }.builtFor("1.15.1")
                else -> resourcePatch("Add a native library") { execute { addNativeLibrary() } }.builtFor(ON_REQUEST)
            }
        )
    }

    /** Adds [ADDED_LIBRARY] as a patch adds a library: replacing what is there without reading it. */
    private fun ResourcePatchContext.addNativeLibrary() = get(ADDED_LIBRARY, false).apply {
        parentFile.mkdirs()
        writeBytes(ADDED_LIBRARY_CONTENTS)
    }

    // endregion

    // region Assertions

    /**
     * Asserts that both APKs hold the same entries, with the same data compressed the same way, and are
     * aligned. applyTo adds an empty entry for every directory of the other files, which writeApk leaves out,
     * as the platform ignores them.
     */
    private fun assertSameApk(applied: File, written: File): Map<String, Entry> {
        val inputDirectories = entriesOf(tempDir.resolve("input/input.apk")).keys.filter { it.endsWith("/") }
        val appliedEntries = entriesOf(applied).filterKeys { name -> !name.endsWith("/") || name in inputDirectories }
        val writtenEntries = entriesOf(written)
        assertEquals(appliedEntries.keys.sorted(), writtenEntries.keys.sorted())
        appliedEntries.forEach { (name, entry) -> assertEquals(entry, writtenEntries[name], name) }
        assertAligned(applied)
        assertAligned(written)
        return writtenEntries
    }

    private fun assertCopiedAsTheyAre(input: File, written: File, vararg names: String) = names.forEach { name ->
        assertEquals(entryOf(input, name), entryOf(written, name), name)
    }

    private fun assertAligned(apk: File) = centralDirectory(apk).forEach { header ->
        if (header.method != ZipEntry.STORED) return@forEach
        val alignment = if (header.name.endsWith(".so")) 16384 else 4
        assertEquals(0L, header.dataOffset % alignment, "${header.name} in ${apk.name} is aligned to $alignment")
    }

    private fun assertSigns(apk: File) {
        val keyStore = ApkUtils.KeyStoreDetails(tempDir.resolve("test.keystore"), null, "alias", "password")
        ApkUtils.signApk(apk, apk, "Test", keyStore)
        assertTrue(ApkUtils.verifiedSigningCertificates(apk, PLATFORM_VERSION)!!.isNotEmpty(), "the signature verifies")
    }

    private fun signingBlockEntriesOf(apk: File) =
        RandomAccessFile(apk, "r").use { ApkSigningBlock.entriesOf(DataSources.asDataSource(it)) }

    /** The messages logged by the logger [name] while [action] runs. */
    private fun messagesLoggedBy(name: String, action: () -> Unit): List<String> {
        val messages = Collections.synchronizedList(mutableListOf<String>())
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                messages += record.message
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
        return messages.toList()
    }

    // endregion

    // region Archives

    private fun entriesOf(apk: File): Map<String, Entry> = ZipFile(apk).use { zip ->
        zip.entries().asSequence().associate { entry ->
            val crc = CRC32()
            zip.getInputStream(entry).use { stream -> crc.update(stream.readBytes()) }
            entry.name to Entry(crc.value, entry.size, entry.method)
        }
    }

    private fun entryOf(apk: File, name: String) = entriesOf(apk).getValue(name)

    private fun read(apk: File, name: String) = ZipFile(apk).use { zip ->
        zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }
    }

    private class InputBuilder(val zFile: ZFile) {
        fun add(name: String, contents: String) = add(name, contents.toByteArray())
        fun add(name: String, contents: ByteArray) = zFile.add(name, ByteArrayInputStream(contents))
        fun addStored(name: String, contents: ByteArray) = zFile.add(name, ByteArrayInputStream(contents), false)
    }

    /** [ResourceTestApk] with the entries [build] adds. */
    private fun inputApk(
        useEmbeddedDex: Boolean = false,
        extractNativeLibs: Boolean? = null,
        build: InputBuilder.() -> Unit
    ): File {
        val apk = ResourceTestApk.build(tempDir.resolve("input").apply { mkdirs() }, useEmbeddedDex, extractNativeLibs)
        ZFile.openReadWrite(apk).use { zFile -> InputBuilder(zFile).build() }
        return apk
    }

    /** A copy of [apk] signed with v1 alone by [signer], as an older app is signed. */
    private fun v1Signed(apk: File, signer: ApkSigner.PrivateKeyCertificatePair): File {
        val output = tempDir.resolve("input/v1-signed.apk")
        ApkSigSigner.Builder(
            listOf(
                ApkSigSigner.SignerConfig.Builder("ORIGINAL", KeyConfig.Jca(signer.privateKey), listOf(signer.certificate))
                    .build()
            )
        ).setInputApk(apk).setOutputApk(output).setMinSdkVersion(21)
            .setV1SigningEnabled(true).setV2SigningEnabled(false).setV3SigningEnabled(false)
            .build().sign()
        return output
    }

    private fun v2Signed(apk: File, signer: ApkSigner.PrivateKeyCertificatePair): File {
        val output = tempDir.resolve("input/v2-signed.apk")
        ApkSigSigner.Builder(
            listOf(
                ApkSigSigner.SignerConfig.Builder("ORIGINAL", KeyConfig.Jca(signer.privateKey), listOf(signer.certificate))
                    .build()
            )
        ).setInputApk(apk).setOutputApk(output).setMinSdkVersion(26)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false)
            .build().sign()
        return output
    }

    /**
     * Writes the entries of [apk] again with [ZipOutputStream], which writes deflated entries with a data
     * descriptor, as old build tools did. Entries that do not shrink are stored, as applyTo would store them.
     */
    private fun withDataDescriptors(apk: File): File {
        val output = tempDir.resolve("input/descriptors.apk")
        ZipFile(apk).use { zip ->
            ZipOutputStream(output.outputStream()).use { stream ->
                zip.entries().asSequence().forEach { entry ->
                    val contents = zip.getInputStream(entry).use { it.readBytes() }
                    val shrinks = ByteArrayOutputStream().also { bytes ->
                        DeflaterOutputStream(bytes, Deflater(1, true)).use { it.write(contents) }
                    }.size() < contents.size
                    stream.putNextEntry(
                        ZipEntry(entry.name).apply {
                            if (!shrinks || entry.method == ZipEntry.STORED) {
                                method = ZipEntry.STORED
                                size = contents.size.toLong()
                                compressedSize = contents.size.toLong()
                                crc = CRC32().apply { update(contents) }.value
                            }
                        }
                    )
                    stream.write(contents)
                    stream.closeEntry()
                }
            }
        }
        return output
    }

    private class CentralDirectoryHeader(val name: String, val method: Int, val dataOffset: Long)

    private fun centralDirectory(apk: File): List<CentralDirectoryHeader> {
        val bytes = apk.readBytes()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(at: Int) = buffer.getShort(at).toInt() and 0xFFFF
        val eocd = (bytes.size - 22 downTo 0).first { buffer.getInt(it) == 0x06054b50 }
        var offset = buffer.getInt(eocd + 16)
        return List(u16(eocd + 10)) {
            val nameLength = u16(offset + 28)
            val name = String(bytes, offset + 46, nameLength, Charsets.UTF_8)
            val localHeader = buffer.getInt(offset + 42)
            val header = CentralDirectoryHeader(
                name,
                u16(offset + 10),
                localHeader + 30L + u16(localHeader + 26) + u16(localHeader + 28)
            )
            offset += 46 + nameLength + u16(offset + 30) + u16(offset + 32)
            header
        }
    }

    /** Entry name to (local header flags, central directory flags), read straight from the bytes. */
    private fun generalPurposeFlags(file: File): Map<String, Pair<Int, Int>> {
        val bytes = file.readBytes()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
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

    // endregion

    // region DEX files

    private fun dexOf(vararg types: String): ByteArray {
        val file = tempDir.resolve("dex/${types.joinToString("") { it.trim('L', ';') }}.dex").apply { parentFile.mkdirs() }
        DexPool(Opcodes.getDefault()).apply {
            types.forEach { type ->
                internClass(ImmutableClassDef(type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, null))
            }
            writeTo(FileDataStore(file))
        }
        return file.readBytes()
    }

    /** A DEX file of class La; with a method whose one parameter is named [name] in its debug information. */
    private fun dexWithParameterNamed(name: String): ByteArray {
        val file = tempDir.resolve("dex/parameter.dex").apply { parentFile.mkdirs() }
        val method = ImmutableMethod(
            "La;", "run", listOf(ImmutableMethodParameter("I", null, name)), "V", AccessFlags.PUBLIC.value,
            null, null, ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null)
        )
        DexPool(Opcodes.getDefault()).apply {
            internClass(
                ImmutableClassDef("La;", AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(method))
            )
            writeTo(FileDataStore(file))
        }
        return file.readBytes()
    }

    private fun parameterNameIn(dex: ByteArray) = DexBackedDexFile.fromInputStream(null, dex.inputStream().buffered())
        .classes.single { it.type == "La;" }.methods.single().parameters.single().name

    private fun typesIn(dex: ByteArray) =
        DexBackedDexFile.fromInputStream(null, dex.inputStream().buffered()).classes.mapTo(HashSet()) { it.type }

    // endregion

    private companion object {
        const val PLATFORM_VERSION = 30
        const val ADDED_LIBRARY = "lib/arm64-v8a/libadded.so"
        val ADDED_LIBRARY_CONTENTS = "added library ".repeat(500).toByteArray()
        val ON_REQUEST = PatcherBehavior.ON_REQUEST_RESOURCE_DECODING.since.toString()
    }
}
