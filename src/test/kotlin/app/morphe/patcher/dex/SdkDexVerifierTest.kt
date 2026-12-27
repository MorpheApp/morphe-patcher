/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import app.morphe.patcher.apk.ApkUtils
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11n
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.dexbacked.raw.HeaderItem
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FilterReader
import java.io.RandomAccessFile
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class SdkDexVerifierTest {
    @TempDir
    lateinit var temporaryDirectory: File

    /** The Android SDK of the tests that run its tools, which are skipped without one. */
    private fun androidSdk(): File {
        val sdk = System.getenv("MORPHE_TEST_ANDROID_SDK")?.let(::File)
        assumeTrue(sdk?.resolve("build-tools")?.isDirectory == true, "MORPHE_TEST_ANDROID_SDK is not set to an Android SDK")
        return sdk!!
    }

    /**
     * For a DEX file of version 035, d8 defaults to API level 1. There the whole file must fit in a
     * single output file, and desugaring the default methods of an interface adds methods, so a file
     * at the 64K method limit failed with "Cannot fit requested classes in a single dex file".
     *
     * Runs only if MORPHE_TEST_ANDROID_SDK is the path of an Android SDK with build-tools.
     */
    @Test
    fun `d8 verifies a DEX file at the method limit`() {
        val sdk = androidSdk()
        val dexPool = DexPool(Opcodes.forDexVersion(35))

        val interfaceType = "Lapp/morphe/test/Defaults;"
        val defaultMethods = List(DEFAULT_METHOD_COUNT) { index ->
            val implementation = MutableMethodImplementation(2).apply {
                addInstruction(BuilderInstruction11n(Opcode.CONST_4, 0, index))
                addInstruction(BuilderInstruction11x(Opcode.RETURN, 0))
            }
            ImmutableMethod(interfaceType, "default$index", null, "I", AccessFlags.PUBLIC.value, null, null, implementation)
        }
        val interfaceFlags = AccessFlags.PUBLIC.value or AccessFlags.INTERFACE.value or AccessFlags.ABSTRACT.value
        dexPool.internClass(
            ImmutableClassDef(interfaceType, interfaceFlags, "Ljava/lang/Object;", null, null, null, null, defaultMethods)
        )

        // Static methods take up the rest of the method ids.
        (0 until METHOD_LIMIT - DEFAULT_METHOD_COUNT).chunked(METHODS_PER_CLASS).forEachIndexed { classIndex, methodIndices ->
            val type = "Lapp/morphe/test/Filler$classIndex;"
            val methods = methodIndices.map { methodIndex ->
                val implementation = MutableMethodImplementation(0).apply {
                    addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
                }
                val flags = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
                ImmutableMethod(type, "method$methodIndex", null, "V", flags, null, null, implementation)
            }
            dexPool.internClass(ImmutableClassDef(type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, methods))
        }

        val dexFile = temporaryDirectory.resolve("classes.dex")
        dexPool.writeTo(FileDataStore(dexFile))
        val header = ByteBuffer.wrap(dexFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(35, HeaderItem.getVersion(header.array(), 0))
        assertEquals(METHOD_LIMIT, header.getInt(HeaderItem.METHOD_COUNT_OFFSET))

        SdkDexVerifier(sdk).verifyDexFile(dexFile)
    }

    /**
     * apksigner checks every Android version the APK declares, and those older than Android 7 need the
     * v1 scheme, which Morphe does not sign with.
     */
    @Test
    fun `an APK that declares an older Android version than Morphe supports is verified`() {
        val sdk = androidSdk()
        val apkFile = temporaryDirectory.resolve("app.apk")
        ApkModule().use { module ->
            val manifest = AndroidManifestBlock()
            manifest.packageName = "com.test.app"
            manifest.versionCode = 1
            manifest.setMinSdkVersion(23)
            module.setManifest(manifest)
            module.writeApk(apkFile)
        }
        val keyStore = temporaryDirectory.resolve("test.keystore")
        ApkUtils.signApk(apkFile, apkFile, "Morphe", ApkUtils.KeyStoreDetails(keyStore, null, "alias", "password"))

        SdkDexVerifier(sdk).verifyApkFile(apkFile)

        // A file changed after signing is still found.
        RandomAccessFile(apkFile, "rw").use { file ->
            file.seek(40)
            val byte = file.read()
            file.seek(40)
            file.write(byte xor 1)
        }
        assertFailsWith<DexVerificationException> { SdkDexVerifier(sdk).verifyApkFile(apkFile) }
    }

    @Test
    fun `output of at most 4096 characters is unchanged`() {
        for (length in listOf(0, 1, 2048, 2049, 3000, 4096)) {
            val output = numberedText(length)
            assertEquals(output, readBoundedOutput(StringReader(output)), "length $length")
        }
    }

    @Test
    fun `longer output keeps its first and last 2048 characters`() {
        // Includes lengths around the size of the read buffer, and output that takes several reads.
        for (length in listOf(4097, 6144, 8191, 8192, 8193, 10240, 100_000)) {
            val output = numberedText(length)
            assertEquals(truncated(output), readBoundedOutput(StringReader(output)), "length $length")
        }
    }

    @Test
    fun `output is the same when the reader returns a few characters at a time`() {
        for (length in listOf(4096, 4097, 10_000)) {
            val output = numberedText(length)
            val expected = if (length <= 4096) output else truncated(output)
            assertEquals(expected, readBoundedOutput(ShortReadReader(output, 3)), "length $length")
        }
    }

    /**
     * Text of consecutive numbers, so that characters from the wrong position are noticed.
     */
    private fun numberedText(length: Int) =
        generateSequence(0) { it + 1 }.map { "$it " }.take(length).joinToString("").take(length)

    private fun truncated(output: String) =
        output.take(2048) + "\n\n... [truncated ${output.length - 4096} chars] ...\n\n" + output.takeLast(2048)

    /**
     * Returns at most [maxPerRead] characters per read, as the output of a running process can.
     */
    private class ShortReadReader(text: String, private val maxPerRead: Int) : FilterReader(StringReader(text)) {
        override fun read(buffer: CharArray, offset: Int, length: Int) =
            super.read(buffer, offset, minOf(length, maxPerRead))
    }

    private companion object {
        const val METHOD_LIMIT = 65536
        const val DEFAULT_METHOD_COUNT = 5
        const val METHODS_PER_CLASS = 5000
    }
}
