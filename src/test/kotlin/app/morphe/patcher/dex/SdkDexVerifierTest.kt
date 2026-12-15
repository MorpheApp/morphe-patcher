/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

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
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals

internal class SdkDexVerifierTest {
    @TempDir
    lateinit var temporaryDirectory: File

    /**
     * For a DEX file of version 035, d8 defaults to API level 1. There the whole file must fit in a
     * single output file, and desugaring the default methods of an interface adds methods, so a file
     * at the 64K method limit failed with "Cannot fit requested classes in a single dex file".
     *
     * Runs only if MORPHE_TEST_ANDROID_SDK is the path of an Android SDK with build-tools.
     */
    @Test
    fun `d8 verifies a DEX file at the method limit`() {
        val sdk = System.getenv("MORPHE_TEST_ANDROID_SDK")?.let(::File)
        assumeTrue(sdk?.resolve("build-tools")?.isDirectory == true, "MORPHE_TEST_ANDROID_SDK is not set to an Android SDK")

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

        SdkDexVerifier(sdk!!).verifyDexFile(dexFile)
    }

    @Test
    fun `bounded output is unchanged at most 4096 characters`() {
        assertEquals("", readBoundedOutput(StringReader("")))
        assertEquals("hello", readBoundedOutput(StringReader("hello")))
        val output = "x".repeat(4096)
        assertEquals(output, readBoundedOutput(StringReader(output)))
    }

    @Test
    fun `bounded output keeps first and last 2048 characters`() {
        val output = "a".repeat(2048) + "b".repeat(2049) + "c".repeat(2048)
        val expected = "a".repeat(2048) + "\n\n... [truncated 2049 chars] ...\n\n" + "c".repeat(2048)

        assertEquals(expected, readBoundedOutput(StringReader(output)))
    }

    @Test
    fun `bounded output is exact at the truncation boundaries`() {
        // Just over the limit, one character is omitted.
        val justOver = "a".repeat(2048) + "b" + "c".repeat(2048)
        assertEquals(
            "a".repeat(2048) + "\n\n... [truncated 1 chars] ...\n\n" + "c".repeat(2048),
            readBoundedOutput(StringReader(justOver))
        )

        // Exactly two segments fill the limit with nothing omitted between them.
        val exact = "a".repeat(2048) + "b".repeat(2048) + "c".repeat(2048)
        assertEquals(
            "a".repeat(2048) + "\n\n... [truncated 2048 chars] ...\n\n" + "c".repeat(2048),
            readBoundedOutput(StringReader(exact))
        )

        // In the overlap region the whole output is returned, positions intact.
        val overlap = buildString { for (i in 0 until 3000) append('a' + i % 26) }
        assertEquals(overlap, readBoundedOutput(StringReader(overlap)))
    }

    @Test
    fun `bounded output survives short reads`() {
        val output = "a".repeat(2048) + "b".repeat(2049) + "c".repeat(2048)
        val expected = "a".repeat(2048) + "\n\n... [truncated 2049 chars] ...\n\n" + "c".repeat(2048)

        assertEquals(expected, readBoundedOutput(ShortReadReader(output, 3)))
    }

    private class ShortReadReader(private val text: String, private val maxPerRead: Int) : java.io.Reader() {
        private var offset = 0

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (offset >= text.length) return -1
            val count = minOf(len, maxPerRead, text.length - offset)
            repeat(count) { cbuf[off + it] = text[offset + it] }
            offset += count
            return count
        }

        override fun close() {}
    }

    private companion object {
        const val METHOD_LIMIT = 65536
        const val DEFAULT_METHOD_COUNT = 5
        const val METHODS_PER_CLASS = 5000
    }
}
