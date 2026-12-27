/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * merchantability and fitness for a particular purpose, are disclaimed.
 */

package app.morphe.patcher.util

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.PatcherContext
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.string
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.Reference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import com.android.tools.smali.smali.smaliTreeWalker
import io.mockk.every
import io.mockk.mockk
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.tree.CommonTreeNodeStream
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.StringReader
import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class BytecodeUtilsTest {
    @TempDir
    lateinit var temporaryDirectory: File

    /**
     * Assembles a class with a single method from smali.
     */
    private fun mutableClass(
        registers: Int,
        body: String,
        modifiers: String = "public",
        parameters: String = "",
        returnType: String = "V"
    ): MutableClass {
        val smali = """
            .class public LTest;
            .super Ljava/lang/Object;
            .method $modifiers test($parameters)$returnType
                .registers $registers
                $body
            .end method
        """.trimIndent()

        val lexer = smaliFlexLexer(StringReader(smali), 34)
        val tokens = CommonTokenStream(lexer)
        val parser = smaliParser(tokens)
        val tree = parser.smali_file().tree
        check(lexer.numberOfSyntaxErrors == 0 && parser.numberOfSyntaxErrors == 0) {
            "Invalid test smali:\n$smali"
        }

        val nodes = CommonTreeNodeStream(tree)
        nodes.tokenStream = tokens
        val walker = smaliTreeWalker(nodes)
        walker.setDexBuilder(DexBuilder(Opcodes.getDefault()))

        return MutableClass(walker.smali_file())
    }

    private fun MutableMethod.assertMove(index: Int, opcode: Opcode, destination: Int, source: Int) {
        val instruction = getInstruction<TwoRegisterInstruction>(index)
        assertEquals(opcode, instruction.opcode)
        assertEquals(destination, instruction.registerA)
        assertEquals(source, instruction.registerB)
    }

    @Test
    fun `copies parameter registers of instance method`() {
        val mutableClass = mutableClass(
            registers = 5,
            parameters = "JLjava/lang/String;",
            body = """
                const/4 v0, 0x0
                return-void
            """
        )
        val method = mutableClass.methods.first()

        val (clonedMethod, addedInstructions) = method.addFreeRegisters(3, mutableClass)

        // Original: v0 local, p0 = v1, p1-p2 = v2-v3 (wide), p3 = v4. Register count 5.
        // Cloned: register count 8 and p0 = v4.
        assertEquals(3, addedInstructions)
        assertEquals(8, clonedMethod.implementation!!.registerCount)
        assertEquals(method.instructions.size + 3, clonedMethod.instructions.size)
        clonedMethod.assertMove(0, Opcode.MOVE_OBJECT_FROM16, 1, 4)
        clonedMethod.assertMove(1, Opcode.MOVE_WIDE_FROM16, 2, 5)
        clonedMethod.assertMove(2, Opcode.MOVE_OBJECT_FROM16, 4, 7)
        assertEquals(Opcode.CONST_4, clonedMethod.getInstruction(3).opcode)

        assertEquals(1, mutableClass.methods.size)
        assertSame(clonedMethod, mutableClass.methods.first())
    }

    @Test
    fun `copies parameter registers when adding fewer registers than parameters`() {
        val mutableClass = mutableClass(
            registers = 4,
            modifiers = "public static",
            parameters = "IJI",
            body = """
                return-void
            """
        )
        val method = mutableClass.methods.first()

        val (clonedMethod, addedInstructions) = method.addFreeRegisters(1, mutableClass)

        assertEquals(3, addedInstructions)
        assertEquals(5, clonedMethod.implementation!!.registerCount)
        clonedMethod.assertMove(0, Opcode.MOVE_FROM16, 0, 1)
        clonedMethod.assertMove(1, Opcode.MOVE_WIDE_FROM16, 1, 2)
        clonedMethod.assertMove(2, Opcode.MOVE_FROM16, 3, 4)
    }

    @Test
    fun `copies parameter registers above v255`() {
        val mutableClass = mutableClass(
            registers = 257,
            parameters = "JLjava/lang/String;I",
            body = "return-void"
        )
        val method = mutableClass.methods.first()

        val (clonedMethod, addedInstructions) = method.addFreeRegisters(2, mutableClass)

        // Original: p0 = v252, p1-p2 = v253-v254 (wide), p3 = v255, p4 = v256.
        assertEquals(4, addedInstructions)
        clonedMethod.assertMove(0, Opcode.MOVE_OBJECT_FROM16, 252, 254)
        clonedMethod.assertMove(1, Opcode.MOVE_WIDE_FROM16, 253, 255)
        clonedMethod.assertMove(2, Opcode.MOVE_OBJECT_FROM16, 255, 257)
        clonedMethod.assertMove(3, Opcode.MOVE_16, 256, 258)
    }

    @Test
    fun `adds no instructions to static method without parameters`() {
        val mutableClass = mutableClass(
            registers = 1,
            modifiers = "public static",
            body = """
                const/4 v0, 0x0
                return-void
            """
        )
        val method = mutableClass.methods.first()

        val (clonedMethod, addedInstructions) = method.addFreeRegisters(2, mutableClass)

        assertEquals(0, addedInstructions)
        assertEquals(3, clonedMethod.implementation!!.registerCount)
        assertEquals(Opcode.CONST_4, clonedMethod.getInstruction(0).opcode)
    }

    @Test
    fun `rejects zero additional registers`() {
        val mutableClass = mutableClass(
            registers = 1,
            body = "return-void"
        )

        assertFailsWith<IllegalStateException> {
            mutableClass.methods.first().addFreeRegisters(0, mutableClass)
        }
    }

    @Test
    fun `addInstructionsAtControlFlowLabel with external label target index`() {
        val mutableClass = mutableClass(
            registers = 2,
            body = """
                const/4 v0, 0x0
                const/4 v1, 0x1
                const/4 v0, 0x2
                const/4 v1, 0x3
                return-void
            """
        )
        val method = mutableClass.methods.first()

        // Insert at index 1 targeting index 3 (which was "const/4 v1, 0x3")
        method.addInstructionsAtControlFlowLabel(
            1,
            """
                if-eqz v0, :skip
            """,
            ExternalLabel("skip", 3)
        )

        // The inserted if-eqz instruction (inserted at index 1 after the original was removed)
        val ifInstruction = method.getInstruction<BuilderOffsetInstruction>(1)
        val targetInstruction = ifInstruction.target.location.instruction!!
        assertEquals(Opcode.CONST_4, targetInstruction.opcode)
        assertEquals(1, (targetInstruction as OneRegisterInstruction).registerA)
    }

    @Test
    fun `addInstructionsAtControlFlowLabel with external label at insert index`() {
        val mutableClass = mutableClass(
            registers = 2,
            body = """
                const/4 v0, 0x0
                const/4 v1, 0x1
                return-void
            """
        )
        val method = mutableClass.methods.first()

        // Label for the instruction at the insert index, which is moved after the patch code.
        method.addInstructionsAtControlFlowLabel(
            1,
            """
                if-eqz v0, :original
                const/4 v0, 0x2
            """,
            ExternalLabel("original", method.getInstruction(1))
        )

        val ifInstruction = method.getInstruction<BuilderOffsetInstruction>(1)
        assertEquals(3, ifInstruction.target.location.index)
        val targetInstruction = ifInstruction.target.location.instruction as OneRegisterInstruction
        assertEquals(1, targetInstruction.registerA)
    }

    /**
     * A method that returns [returnType] from two places, the first of which is a branch target.
     */
    private fun methodWithReturns(returnType: String): MutableMethod {
        val (zero, returnOpcode) = when (returnType.first()) {
            'J', 'D' -> "const-wide/16 v0, 0x0" to "return-wide"
            'L', '[' -> "const/4 v0, 0x0" to "return-object"
            else -> "const/4 v0, 0x0" to "return"
        }

        return mutableClass(
            registers = 3,
            modifiers = "public static",
            parameters = "Z",
            returnType = returnType,
            body = """
                $zero
                if-eqz p0, :end
                $returnOpcode v0
                :end
                $returnOpcode v0
            """
        ).methods.first()
    }

    /**
     * Checks a constant is returned before any of the original code, and from each original return.
     */
    private fun assertReturnsConstant(
        returnType: String,
        literal: Long,
        returnEarly: MutableMethod.() -> Unit,
        returnLate: MutableMethod.() -> Unit
    ) {
        val returnOpcode = if (returnType == "J" || returnType == "D") Opcode.RETURN_WIDE else Opcode.RETURN

        fun MutableMethod.assertConstant(index: Int) {
            assertEquals(literal, getInstruction<WideLiteralInstruction>(index).wideLiteral, returnType)
            assertEquals(0, getInstruction<OneRegisterInstruction>(index).registerA)
            assertEquals(returnOpcode, getInstruction(index + 1).opcode)
        }

        methodWithReturns(returnType).apply {
            returnEarly()
            assertEquals(6, instructions.size)
            assertConstant(0)
        }

        methodWithReturns(returnType).apply {
            returnLate()
            assertEquals(8, instructions.size)
            assertConstant(2)
            assertConstant(5)
            // The branch to the last return also returns the constant.
            assertEquals(5, getInstruction<BuilderOffsetInstruction>(1).target.location.index)
        }
    }

    @Test
    fun `returnEarly and returnLate return the largest and smallest numbers of each type`() {
        listOf(true, false).forEach { value ->
            assertReturnsConstant("Z", if (value) 1 else 0, { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0, 7, 8, -8, -9, Byte.MAX_VALUE, Byte.MIN_VALUE).forEach { value ->
            assertReturnsConstant("B", value.toLong(), { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0, Short.MAX_VALUE, Short.MIN_VALUE).forEach { value ->
            assertReturnsConstant("S", value.toLong(), { returnEarly(value) }, { returnLate(value) })
        }
        // A char is unsigned, so a literal of a large char is not negative.
        listOf('a', Char.MIN_VALUE, Char(0x7FFF), Char(0x8000), Char.MAX_VALUE).forEach { value ->
            assertReturnsConstant("C", value.code.toLong(), { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0, Int.MAX_VALUE, Int.MIN_VALUE).forEach { value ->
            assertReturnsConstant("I", value.toLong(), { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0, Long.MAX_VALUE, Long.MIN_VALUE).forEach { value ->
            assertReturnsConstant("J", value, { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0f, -1.5f, Float.MAX_VALUE, Float.MIN_VALUE, Float.NEGATIVE_INFINITY, Float.NaN).forEach { value ->
            assertReturnsConstant("F", value.toRawBits().toLong(), { returnEarly(value) }, { returnLate(value) })
        }
        listOf(0.0, -1.5, Double.MAX_VALUE, Double.MIN_VALUE, Double.POSITIVE_INFINITY, Double.NaN).forEach { value ->
            assertReturnsConstant("D", value.toRawBits(), { returnEarly(value) }, { returnLate(value) })
        }
    }

    @Test
    fun `returnEarly and returnLate return any string`() {
        fun MutableMethod.stringAt(index: Int) =
            (getInstruction<ReferenceInstruction>(index).reference as StringReference).string

        listOf("Ljava/lang/String;", "Ljava/lang/CharSequence;").forEach { returnType ->
            listOf(
                "",
                "text",
                "a \"quoted\" word",
                "it's",
                "C:\\new\\table",
                "not a line break: \\n",
                "two\r\nlines\tand a tab",
                "50% of \$value",
                "é 日本語 😀"
            ).forEach { value ->
                methodWithReturns(returnType).apply {
                    returnEarly(value)
                    assertEquals(value, stringAt(0))
                    assertEquals(Opcode.RETURN_OBJECT, getInstruction(1).opcode)
                }
                methodWithReturns(returnType).apply {
                    returnLate(value)
                    assertEquals(value, stringAt(2))
                    assertEquals(value, stringAt(5))
                }
            }
        }
    }

    @Test
    fun `returnEarly returns nothing, null and boxed booleans`() {
        mutableClass(registers = 1, body = "nop\nreturn-void").methods.first().apply {
            returnEarly()
            assertEquals(listOf(Opcode.RETURN_VOID, Opcode.NOP, Opcode.RETURN_VOID), instructions.map { it.opcode })
        }

        listOf("Ljava/lang/String;", "LTest;", "[I").forEach { returnType ->
            methodWithReturns(returnType).apply {
                returnEarly(null)
                assertEquals(0, getInstruction<WideLiteralInstruction>(0).wideLiteral, returnType)
                assertEquals(Opcode.RETURN_OBJECT, getInstruction(1).opcode, returnType)
            }
            methodWithReturns(returnType).apply {
                returnLate(null)
                assertEquals(8, instructions.size, returnType)
                listOf(2, 5).forEach { index ->
                    assertEquals(0, getInstruction<WideLiteralInstruction>(index).wideLiteral, returnType)
                    assertEquals(Opcode.RETURN_OBJECT, getInstruction(index + 1).opcode, returnType)
                }
            }
        }

        listOf(true to "TRUE", false to "FALSE").forEach { (value, field) ->
            listOf("Ljava/lang/Boolean;", "Ljava/lang/Object;").forEach { returnType ->
                methodWithReturns(returnType).apply {
                    returnBoxedBooleanEarly(value)
                    assertEquals(
                        "Ljava/lang/Boolean;->$field:Ljava/lang/Boolean;",
                        getInstruction(0).getReference<FieldReference>().toString()
                    )
                    assertEquals(Opcode.RETURN_OBJECT, getInstruction(1).opcode)
                }
            }
        }
    }

    @Test
    fun `returnEarly returns a wide value from a method without registers for it`() {
        // Such a method returns no value itself, it only throws.
        fun method(returnType: String) = mutableClass(
            registers = 1,
            modifiers = "public static",
            returnType = returnType,
            body = "const/4 v0, 0x0\nthrow v0"
        ).methods.first()

        method("J").apply {
            returnEarly(5L)
            assertEquals(5L, getInstruction<WideLiteralInstruction>(0).wideLiteral)
            assertTrue(implementation!!.registerCount >= 2, "A long needs two registers")
        }
        method("D").apply {
            returnEarly(1.5)
            assertTrue(implementation!!.registerCount >= 2, "A double needs two registers")
        }
        // The first register is one of a parameter, which is a wide value or not.
        listOf("I", "J").forEach { parameter ->
            mutableClass(
                registers = if (parameter == "J") 2 else 1,
                modifiers = "public static",
                parameters = parameter,
                returnType = "J",
                body = "const/4 v0, 0x0\nthrow v0"
            ).methods.first().apply {
                returnEarly(5L)
                assertEquals(5L, getInstruction<WideLiteralInstruction>(0).wideLiteral)
                assertTrue(implementation!!.registerCount >= 2)
            }
        }
    }

    @Test
    fun `a value of another type than the method returns is refused`() {
        val overrides = mapOf<String, MutableMethod.() -> Unit>(
            "void" to { returnEarly() },
            "boolean" to { returnEarly(true) },
            "byte" to { returnEarly(1.toByte()) },
            "short" to { returnEarly(1.toShort()) },
            "char" to { returnEarly('a') },
            "int" to { returnEarly(1) },
            "long" to { returnEarly(1L) },
            "float" to { returnEarly(1f) },
            "double" to { returnEarly(1.0) },
            "string" to { returnEarly("text") },
            "null" to { returnEarly(null) },
            "boxed boolean" to { returnBoxedBooleanEarly(true) },
            "late boolean" to { returnLate(true) },
            "late byte" to { returnLate(1.toByte()) },
            "late short" to { returnLate(1.toShort()) },
            "late char" to { returnLate('a') },
            "late int" to { returnLate(1) },
            "late long" to { returnLate(1L) },
            "late float" to { returnLate(1f) },
            "late double" to { returnLate(1.0) },
            "late string" to { returnLate("text") },
            "late null" to { returnLate(null) }
        )
        val accepted = mapOf(
            "Z" to setOf("boolean"), "B" to setOf("byte"), "S" to setOf("short"), "C" to setOf("char"),
            "I" to setOf("int"), "J" to setOf("long"), "F" to setOf("float"), "D" to setOf("double"),
            "Ljava/lang/String;" to setOf("string", "null"),
            "Ljava/lang/Boolean;" to setOf("boxed boolean", "null"),
            "[I" to setOf("null")
        )

        accepted.forEach { (returnType, types) ->
            overrides.forEach { (type, override) ->
                val method = methodWithReturns(returnType)
                if (type.removePrefix("late ") in types) {
                    method.override()
                } else {
                    assertFailsWith<IllegalStateException>("$type from $returnType") { method.override() }
                    assertEquals(4, method.instructions.size, "$type from $returnType")
                }
            }
        }
    }

    @Test
    fun `returnLate fails if the method never returns`() {
        val method = mutableClass(
            registers = 2,
            returnType = "I",
            body = "const/4 v0, 0x0\nthrow v0"
        ).methods.first()

        assertFailsWith<PatchException> { method.returnLate(1) }
    }

    @Test
    fun `instructions are found from last to first`() {
        val method = mutableClass(
            registers = 2,
            body = """
                const/4 v0, 0x0
                nop
                const/4 v0, 0x1
                return-void
            """
        ).methods.first()

        assertEquals(listOf(2, 0), method.findInstructionIndicesReversed(opcode(Opcode.CONST_4)))
        assertEquals(listOf(2, 0), method.findInstructionIndicesReversedOrThrow(opcode(Opcode.CONST_4)))
        assertEquals(emptyList(), method.findInstructionIndicesReversed(opcode(Opcode.THROW)))
        assertFailsWith<PatchException> { method.findInstructionIndicesReversedOrThrow(opcode(Opcode.THROW)) }
    }

    @Test
    fun `getReference returns only a reference of the asked type`() {
        val method = mutableClass(
            registers = 2,
            body = """
                const-string v0, "text"
                invoke-static { }, LOther;->call()V
                return-void
            """
        ).methods.first()

        assertEquals("text", method.getInstruction(0).getReference<StringReference>()?.string)
        assertNull(method.getInstruction(0).getReference<MethodReference>())
        assertEquals("call", method.getInstruction(1).getReference<MethodReference>()?.name)
        assertNull(method.getInstruction(2).getReference<Reference>())
    }

    @Test
    fun `parameter registers of static and instance methods are counted`() {
        fun method(modifiers: String, parameters: String) =
            mutableClass(registers = 9, modifiers = modifiers, parameters = parameters, body = "return-void").methods.first()

        method("public", "JI[JD").apply {
            assertEquals(1 + 2 + 1 + 1 + 2, numberOfParameterRegisters)
            assertEquals(5, numberOfParameterRegistersLogical)
            assertEquals(2, p0Register)
        }
        method("public static", "JI[JD").apply {
            assertEquals(2 + 1 + 1 + 2, numberOfParameterRegisters)
            assertEquals(4, numberOfParameterRegistersLogical)
            assertEquals(3, p0Register)
        }
        method("public static", "").apply {
            assertEquals(0, numberOfParameterRegisters)
            assertEquals(0, numberOfParameterRegistersLogical)
            assertEquals(9, p0Register)
        }
    }

    @Test
    fun `cloneMutable changes only what is given and keeps the original`() {
        val method = mutableClass(registers = 3, parameters = "I", returnType = "I", body = "return p1").methods.first()

        val clone = method.cloneMutable(name = "other", accessFlags = AccessFlags.PRIVATE.value)
        clone.addInstruction(0, "nop")

        assertEquals("LTest;->other(I)I", clone.toString())
        assertEquals(AccessFlags.PRIVATE.value, clone.accessFlags)
        assertEquals(3, clone.implementation!!.registerCount)
        assertEquals("LTest;->test(I)I", method.toString())
        assertEquals(AccessFlags.PUBLIC.value, method.accessFlags)
        assertEquals(listOf(Opcode.RETURN), method.instructions.map { it.opcode })

        assertFailsWith<IllegalStateException> { method.cloneMutable(additionalRegisters = -1) }
    }

    @Test
    fun `cloneMutable moves parameters to where the code of an instance method expects them`() {
        // p0 is v1 and p1 is v2 in the code of the instance method.
        val method = mutableClass(registers = 3, parameters = "I", returnType = "I", body = "return p1").methods.first()

        val clone = method.cloneMutable(
            name = "asStatic",
            accessFlags = AccessFlags.STATIC.value,
            parameters = listOf(
                ImmutableMethodParameter("LTest;", null, null), ImmutableMethodParameter("I", null, null)
            ),
            additionalRegisters = 1
        )

        assertEquals(4, clone.implementation!!.registerCount)
        clone.assertMove(0, Opcode.MOVE_OBJECT_FROM16, 1, 2)
        clone.assertMove(1, Opcode.MOVE_FROM16, 2, 3)
        assertEquals(2, clone.getInstruction<OneRegisterInstruction>(2).registerA)
    }

    @Test
    fun `cloneMutable of a method without code`() {
        val method = ImmutableMethod(
            "LTest;", "test", null, "V", AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value, null, null, null
        )

        assertNull(method.cloneMutable(name = "other", additionalRegisters = 2).implementation)
        assertFailsWith<IllegalStateException> { method.p0Register }
    }

    @Test
    fun `removeFlags removes only the given flags`() {
        val field = ImmutableField(
            "LTest;", "a", "I",
            AccessFlags.PRIVATE.value or AccessFlags.STATIC.value or AccessFlags.FINAL.value, null, null, null
        ).toMutable()

        field.removeFlags()
        assertEquals(AccessFlags.PRIVATE.value or AccessFlags.STATIC.value or AccessFlags.FINAL.value, field.accessFlags)
        field.removeFlags(AccessFlags.PRIVATE, AccessFlags.FINAL, AccessFlags.VOLATILE)
        assertEquals(AccessFlags.STATIC.value, field.accessFlags)
    }

    /** Runs [block] as a patch does, with the given classes as the ones of the app. */
    private fun patching(vararg classes: ClassDef, block: () -> Unit) {
        val config = mockk<PatcherConfig>(relaxed = true) { every { patchedFiles } returns temporaryDirectory }
        BytecodePatchContext(config, mockk(relaxed = true)).use { context ->
            context.patchClasses = PatchClasses(classes.toSet())
            PatcherContext.current = mockk { every { bytecodeContext } returns context }
            try {
                block()
            } finally {
                PatcherContext.current = null
            }
        }
    }

    private fun classWithMethods(type: String, vararg methods: Pair<String, String>) = ImmutableClassDef(
        type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null,
        methods.map { (name, body) ->
            val code = mutableClass(registers = 2, parameters = "I", body = body).methods.first().implementation!!
            ImmutableMethod(
                type, name, listOf(ImmutableMethodParameter("I", null, null)), "V", AccessFlags.PUBLIC.value,
                null, null, ImmutableMethodImplementation.of(code)
            )
        }
    )

    @Test
    fun `every match of a filter is visited from last to first`() = patching(
        classWithMethods(
            "LA;",
            "two" to "const-string v0, \"a\"\nnop\nconst-string v0, \"a\"\nreturn-void",
            "none" to "const-string v0, \"b\"\nreturn-void"
        ),
        classWithMethods("LB;", "one" to "nop\nconst-string v0, \"a\"\nreturn-void")
    ) {
        val visited = mutableListOf<String>()
        string("a").matchAllMethodIndicesForEach { index ->
            visited += "$definingClass$name $index"
            // Adding code does not change the indexes still to come.
            addInstruction(index + 1, "nop")
        }
        assertEquals(setOf("LA;two 2", "LA;two 0", "LB;one 1"), visited.toSet())
        assertTrue(visited.indexOf("LA;two 2") < visited.indexOf("LA;two 0"))
        assertEquals(3, visited.size)

        assertFailsWith<PatchException> { string("missing").matchAllMethodIndicesForEach { } }
        string("missing").matchAllMethodIndicesForEach(requireMatches = false) { fail("There is no match") }
        assertFailsWith<IllegalArgumentException> {
            Fingerprint(filters = listOf(string("a"), string("b"))).matchAllMethodIndicesForEach { }
        }
    }

    @Test
    fun `matchSingle fails if there is more than one match`() = patching(
        classWithMethods("LA;", "a" to "const-string v0, \"one\"\nconst-string v0, \"both\"\nreturn-void"),
        classWithMethods("LB;", "b" to "const-string v0, \"both\"\nreturn-void")
    ) {
        assertEquals("a", Fingerprint(strings = listOf("one")).matchSingle().originalMethod.name)
        assertFailsWith<PatchException> { Fingerprint(strings = listOf("both")).matchSingle() }
        assertFailsWith<PatchException> { Fingerprint(strings = listOf("missing")).matchSingle() }
    }

    @Test
    fun `a method is found by its reference`() = patching(
        classWithMethods("LA;", "a" to "return-void", "b" to "return-void")
    ) {
        val reference = ImmutableMethodReference("LA;", "b", listOf("I"), "V")

        val method = reference.getMutableMethod()

        assertEquals("LA;->b(I)V", method.toString())
        assertSame(method, mutableClassDefBy("LA;").findMutableMethodOf(reference))
        assertFailsWith<NoSuchElementException> {
            ImmutableMethodReference("LA;", "b", emptyList(), "V").getMutableMethod()
        }
    }

    @Test
    fun `a cloned method replaces the original in its class`() = patching(
        classWithMethods("LA;", "a" to "return-void", "b" to "return-void", "c" to "return-void")
    ) {
        val methods = mutableClassDefBy("LA;").methods
        fun find(name: String) = methods.single { it.name == name }

        val withParameters = find("a").cloneParameters()
        assertSame(withParameters, find("a"))
        // p0 and p1 were v0 and v1.
        assertEquals(4, withParameters.implementation!!.registerCount)
        withParameters.assertMove(0, Opcode.MOVE_OBJECT_FROM16, 0, 2)
        withParameters.assertMove(1, Opcode.MOVE_FROM16, 1, 3)

        val (withFree, added) = find("b").addFreeRegisters(3)
        assertSame(withFree, find("b"))
        assertEquals(2, added)
        assertEquals(5, withFree.implementation!!.registerCount)

        assertEquals(1, find("c").instructions.size)
        assertEquals(3, methods.size)
    }

    @Test
    fun `cloneParameters needs a parameter`() {
        val mutableClass = mutableClass(registers = 1, modifiers = "public static", body = "return-void")

        assertFailsWith<IllegalStateException> { mutableClass.methods.first().cloneParameters(mutableClass) }
    }

    @Test
    fun `what an instruction match refers to is found`() = patching(
        classWithMethods(
            "LA;",
            "caller" to """
                const-string v0, "text"
                invoke-virtual { p0, p1 }, LA;->called(I)V
                sget v0, LFields;->value:I
                return-void
            """,
            "called" to "return-void"
        ),
        ImmutableClassDef(
            "LFields;", AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null,
            listOf("other" to "I", "value" to "J", "value" to "I").map { (name, type) ->
                ImmutableField("LFields;", name, type, AccessFlags.STATIC.value, null, null, null)
            },
            null
        )
    ) {
        val fingerprint = Fingerprint(
            name = "caller",
            filters = listOf(string("text"), methodCall(name = "called"), fieldAccess(name = "value"))
        )
        val (text, call, field) = fingerprint.instructionMatches

        assertEquals("LA;->called(I)V", call.methodReference.toString())
        assertEquals("LFields;->value:I", field.fieldReference.toString())
        assertSame(mutableClassDefBy("LA;").methods.single { it.name == "called" }, call.getMethodCalled())
        assertSame(mutableClassDefBy("LFields;").fields.single { it.toString() == "LFields;->value:I" }, field.getFieldAccessed())
        listOf(text, field).forEach { assertFailsWith<IllegalArgumentException> { it.methodReference } }
        listOf(text, call).forEach { assertFailsWith<IllegalArgumentException> { it.fieldReference } }
        assertTrue("LA;->caller(I)V" in fingerprint.match().toString(), fingerprint.match().toString())
        assertTrue("index=1" in call.toString(), call.toString())
    }

    @Suppress("DEPRECATION_ERROR")
    @Test
    fun `a compiled patch can navigate from method to method`() = patching(
        classWithMethods(
            "LA;",
            "start" to "nop\ninvoke-virtual { p0, p1 }, LA;->middle(I)V\nreturn-void",
            "middle" to "const-string v0, \"\"\ninvoke-virtual { p0, p1 }, LA;->end(I)V\nreturn-void",
            "end" to "return-void"
        )
    ) {
        val type = Class.forName("app.morphe.patcher.util.MethodNavigator")
        fun navigator() = BytecodePatchContext::class.java.getMethod("navigate", MethodReference::class.java)
            .invoke(PatcherContext.current!!.bytecodeContext, ImmutableMethodReference("LA;", "start", listOf("I"), "V"))
        fun Any.to(vararg index: Int) = type.getMethod("to", IntArray::class.java).invoke(this, index)
        fun Any.original() = type.getMethod("original").invoke(this).toString()

        assertEquals("LA;->start(I)V", navigator().original())
        assertEquals("LA;->middle(I)V", navigator().to(1).original())
        assertEquals("LA;->end(I)V", navigator().to(1, 1).original())
        val isInvoke = { instruction: Instruction -> instruction.opcode == Opcode.INVOKE_VIRTUAL }
        val byPredicate = type.getMethod("to", Int::class.java, Function1::class.java).invoke(navigator(), 0, isInvoke)
        assertEquals("LA;->middle(I)V", byPredicate.original())

        val method = type.getMethod("stop").invoke(navigator().to(1))
        assertSame<Any?>(mutableClassDefBy("LA;").methods.single { it.name == "middle" }, method)
        assertFailsWith<InvocationTargetException> { navigator().to(0) }
    }
}
