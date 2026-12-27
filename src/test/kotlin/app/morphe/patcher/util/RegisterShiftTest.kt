/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.smali.assembleMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.instruction.DualReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

internal class RegisterShiftTest {
    /**
     * @return The first instruction of [smali], which can jump to `:label` or use the array data at `:data`.
     */
    private fun instruction(smali: String): BuilderInstruction = assembleMethod(
        300,
        """
            $smali
            :label
            return-void
            ${if (":data" in smali) ":data\n.array-data 4\n0x1\n.end array-data" else ""}
        """
    ).getInstruction(0)

    /**
     * Shifts the registers of [smali] from [first] by [count], and checks everything
     * except its registers and its opcode stays the same.
     */
    private fun assertShifts(smali: String, first: Int, count: Int, opcode: Opcode, registers: List<Int>) {
        val instruction = instruction(smali)
        val shifted = RegisterShift(first, count).shift(instruction)

        assertEquals(opcode, shifted.opcode, smali)
        assertEquals(registers, shifted.registersUsed, smali)
        if (instruction is ReferenceInstruction) {
            assertEquals(instruction.reference, (shifted as ReferenceInstruction).reference, smali)
        }
        if (instruction is DualReferenceInstruction) {
            assertEquals(instruction.reference2, (shifted as DualReferenceInstruction).reference2, smali)
        }
        if (instruction is NarrowLiteralInstruction) {
            assertEquals(instruction.narrowLiteral, (shifted as NarrowLiteralInstruction).narrowLiteral, smali)
        }
        if (instruction is WideLiteralInstruction) {
            assertEquals(instruction.wideLiteral, (shifted as WideLiteralInstruction).wideLiteral, smali)
        }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // The registers fit the same format.
            "const/4 v2, -0x8                      | 2  | 3  | CONST_4              | 5",
            "return v2                             | 2  | 3  | RETURN               | 5",
            "move v2, v3                           | 2  | 3  | MOVE                 | 5 6",
            "move v1, v3                           | 2  | 3  | MOVE                 | 1 6",
            "const-string v2, \"text\"             | 2  | 3  | CONST_STRING         | 5",
            "const/high16 v2, 0x7f010000           | 2  | 3  | CONST_HIGH16         | 5",
            "const-wide/high16 v2, 0x4000000000000000L | 2  | 3  | CONST_WIDE_HIGH16 | 5",
            "const/16 v2, -0x8000                  | 2  | 3  | CONST_16             | 5",
            "if-eqz v2, :label                     | 2  | 3  | IF_EQZ               | 5",
            "add-int/lit8 v2, v3, -0x80            | 2  | 3  | ADD_INT_LIT8         | 5 6",
            "iget v2, v3, LFoo;->a:I               | 2  | 3  | IGET                 | 5 6",
            "add-int/lit16 v2, v3, 0x7fff          | 2  | 3  | ADD_INT_LIT16        | 5 6",
            "if-eq v2, v3, :label                  | 2  | 3  | IF_EQ                | 5 6",
            "move/from16 v2, v300                  | 2  | 3  | MOVE_FROM16          | 5 303",
            "aget v2, v3, v4                       | 2  | 3  | AGET                 | 5 6 7",
            "const-string/jumbo v2, \"text\"       | 2  | 3  | CONST_STRING_JUMBO   | 5",
            "const v2, 0x7fffffff                  | 2  | 3  | CONST                | 5",
            "fill-array-data v2, :data             | 2  | 3  | FILL_ARRAY_DATA      | 5",
            "move/16 v2, v3                        | 2  | 3  | MOVE_16              | 5 6",
            "invoke-static { v1, v2 }, LFoo;->a(II)V        | 2  | 3  | INVOKE_STATIC       | 1 5",
            "invoke-static/range { v2 .. v4 }, LFoo;->a(III)V | 2  | 3  | INVOKE_STATIC_RANGE | 5 6 7",
            "const-wide v2, 0x7fffffffffffffffL    | 2  | 3  | CONST_WIDE           | 5",
            // Changed to a format with larger registers.
            "const/4 v2, -0x8                      | 2  | 14 | CONST_16             | 16",
            "move v2, v3                           | 2  | 14 | MOVE_16              | 16 17",
            "move-wide v2, v4                      | 2  | 14 | MOVE_WIDE_16         | 16 18",
            "move-object v1, v3                    | 2  | 14 | MOVE_OBJECT_16       | 1 17",
            "add-int/2addr v2, v3                  | 2  | 14 | ADD_INT              | 16 16 17",
            "add-int/lit16 v2, v3, -0x80           | 2  | 14 | ADD_INT_LIT8         | 16 17",
            "rsub-int v2, v3, 0x7f                 | 2  | 14 | RSUB_INT_LIT8        | 16 17",
            "move-object/from16 v2, v300           | 2  | 254 | MOVE_OBJECT_16      | 256 554",
            "invoke-virtual { v2, v3 }, LFoo;->a(I)V | 2  | 14 | INVOKE_VIRTUAL_RANGE | 16 17",
            "filled-new-array { v2, v3 }, [I       | 2  | 14 | FILLED_NEW_ARRAY_RANGE | 16 17",
        ]
    )
    fun `shifts registers`(smali: String, first: Int, count: Int, opcode: Opcode, registers: String) =
        assertShifts(smali, first, count, opcode, registers.split(" ").map { it.toInt() })

    @Test
    fun `shifts registers of calls to method handles and call sites`() {
        val polymorphic = "Ljava/lang/invoke/MethodHandle;->invoke([Ljava/lang/Object;)Ljava/lang/Object;, (I)V"
        assertShifts("invoke-polymorphic { v2, v3 }, $polymorphic", 2, 3, Opcode.INVOKE_POLYMORPHIC, listOf(5, 6))
        assertShifts("invoke-polymorphic { v2, v3 }, $polymorphic", 2, 14, Opcode.INVOKE_POLYMORPHIC_RANGE, listOf(16, 17))
        assertShifts(
            "invoke-polymorphic/range { v2 .. v3 }, $polymorphic", 2, 14,
            Opcode.INVOKE_POLYMORPHIC_RANGE, listOf(16, 17)
        )

        val callSite = "call_site_0(\"name\", (II)V)@LFoo;->bootstrap(Ljava/lang/invoke/MethodHandles\$Lookup;" +
                "Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;"
        assertShifts("invoke-custom { v2, v3 }, $callSite", 2, 3, Opcode.INVOKE_CUSTOM, listOf(5, 6))
        assertShifts("invoke-custom { v2, v3 }, $callSite", 2, 14, Opcode.INVOKE_CUSTOM_RANGE, listOf(16, 17))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // No format has larger registers.
            "iget v2, v3, LFoo;->a:I               | 2 | 14",
            "if-eq v2, v3, :label                  | 2 | 14",
            "neg-int v2, v3                        | 2 | 14",
            "const/16 v2, 0x1                      | 2 | 254",
            "aget v2, v3, v4                       | 2 | 254",
            // The literal does not fit /lit8.
            "add-int/lit16 v2, v3, 0x80            | 2 | 14",
            // The registers are not consecutive.
            "invoke-static { v1, v2 }, LFoo;->a(II)V | 2 | 14",
            // The registers are on both sides of the added registers.
            "invoke-static/range { v1 .. v2 }, LFoo;->a(II)V | 2 | 1",
            "invoke-static { v1, v2 }, LFoo;->a(J)V | 2 | 1",
            "const-wide v1, 0x1                    | 2 | 1",
        ]
    )
    fun `fails if the shifted registers cannot be encoded`(smali: String, first: Int, count: Int) {
        assertFailsWith<RegisterShiftException> { RegisterShift(first, count).shift(instruction(smali)) }
    }

    @Test
    fun `an instruction without shifted registers stays the same`() {
        listOf("const/4 v1, 0x1", "return-void", "goto :label", "invoke-static { }, LFoo;->a()V").forEach { smali ->
            val instruction = instruction(smali)
            assertSame(instruction, RegisterShift(2, 1).shift(instruction), smali)
        }
    }

    @Test
    fun `a branch keeps its target`() {
        val method = assembleMethod(4, "if-eqz v2, :label\nnop\nnop\n:label\nreturn-void")

        val branch = RegisterShift(2, 1).shift(method.getInstruction(0)) as OffsetInstruction
        method.implementation!!.replaceInstruction(0, branch as BuilderInstruction)

        assertEquals(4, method.getInstruction<OffsetInstruction>(0).codeOffset)
    }
}
