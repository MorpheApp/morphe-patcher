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

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import com.android.tools.smali.smali.smaliTreeWalker
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.tree.CommonTreeNodeStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class BytecodeUtilsTest {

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
}
