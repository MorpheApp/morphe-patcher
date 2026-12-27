/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.extensions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.ArrayPayload
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Labels in smali code added to a method, which must point to the instructions of the method.
 */
internal class AddedLabelsTest {
    private fun method(registers: Int, body: String): MutableMethod = ImmutableMethod(
        "LTest;",
        "test",
        emptyList(),
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(registers)
    ).toMutable().apply { addInstructions(0, body) }

    private fun MutableMethod.single(opcode: Opcode): BuilderInstruction =
        instructions.single { it.opcode == opcode }

    /**
     * The instruction of this method that the branch, switch or fill-array-data instruction points to.
     */
    private fun MutableMethod.targetOf(instruction: BuilderInstruction): BuilderInstruction {
        val target = (instruction as BuilderOffsetInstruction).target.location
        assertEquals(target.codeAddress, instruction.location.codeAddress + instruction.codeOffset)
        return instructions[target.index]
    }

    private val BuilderInstruction.literal get() = (this as NarrowLiteralInstruction).narrowLiteral

    @Test
    fun `labels are kept if a payload is aligned differently than when it was compiled`() {
        // A payload must be at an even code address, so the nop before it depends on the
        // number of code units before the added code and in the added code.
        for (codeUnitsBefore in 0..3) {
            for (addedCodeUnits in 0..1) {
                val method = method(
                    4,
                    "const/4 v0, 0x0\n".repeat(codeUnitsBefore) + "const/4 v0, 0x7\nreturn-void"
                )
                method.addInstructions(
                    codeUnitsBefore,
                    "const/4 v1, 0x0\n".repeat(addedCodeUnits) + """
                        new-array v0, v1, [I
                        fill-array-data v0, :data
                        if-eqz v1, :added
                        if-nez v1, :continue
                        if-gtz v1, :external
                        goto :added
                        :data
                        .array-data 4
                            0x5
                            0x6
                        .end array-data
                        :added
                        const/4 v1, 0x4
                        :continue
                    """,
                    ExternalLabel("external", codeUnitsBefore + 1)
                )

                with(method) {
                    val message = "code units before: $codeUnitsBefore added: $addedCodeUnits"
                    val payload = targetOf(single(Opcode.FILL_ARRAY_DATA))
                    assertEquals(listOf(5, 6), (payload as ArrayPayload).arrayElements.map { it.toInt() }, message)
                    assertEquals(0, payload.location.codeAddress % 2, message)
                    assertEquals(4, targetOf(single(Opcode.IF_EQZ)).literal, message)
                    assertEquals(7, targetOf(single(Opcode.IF_NEZ)).literal, message)
                    assertEquals(Opcode.RETURN_VOID, targetOf(single(Opcode.IF_GTZ)).opcode, message)
                }
            }
        }
    }
}
