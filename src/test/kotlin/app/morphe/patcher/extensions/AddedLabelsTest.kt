/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.extensions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstructions
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.util.smali.assembleMethod
import app.morphe.patcher.util.smali.toInstructions
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.formats.ArrayPayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/**
 * Labels in smali code added to a method, which must point to the instructions of the method.
 */
internal class AddedLabelsTest {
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
                val method = assembleMethod(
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

    /**
     * The key of each case of the only switch instruction, with the instruction it jumps to.
     */
    private fun MutableMethod.switchCases(): List<Pair<Int, BuilderInstruction>> {
        val switch = instructions.single { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
        return (targetOf(switch) as SwitchPayload).switchElements.map { element ->
            // The offsets of the cases are from the switch instruction, not from the payload.
            val codeAddress = switch.location.codeAddress + element.offset
            element.key to instructions.single { it.location.codeAddress == codeAddress }
        }
    }

    @Test
    fun `cases of an added switch jump to the added code and to external labels`() {
        val packedSwitch = """
            .packed-switch 0x5
                :first
                :external
                :first
                :continue
            .end packed-switch
        """
        val sparseSwitch = """
            .sparse-switch
                -0x9 -> :first
                0x2 -> :external
                0x3 -> :first
                0x70 -> :continue
            .end sparse-switch
        """

        for (codeUnitsBefore in 0..3) {
            mapOf(
                "packed-switch v0, :data" to packedSwitch to listOf(5, 6, 7, 8),
                "sparse-switch v0, :data" to sparseSwitch to listOf(-9, 2, 3, 0x70)
            ).forEach { (code, keys) ->
                val (switch, payload) = code
                val method = assembleMethod(
                    4,
                    "const/4 v0, 0x0\n".repeat(codeUnitsBefore) + "const/4 v0, 0x7\nconst/4 v0, 0x6\nreturn-void"
                )
                method.addInstructions(
                    codeUnitsBefore,
                    """
                        $switch
                        const/4 v1, 0x1
                        goto :continue
                        :first
                        const/4 v1, 0x2
                        goto :continue
                        :data
                        $payload
                        :continue
                    """,
                    ExternalLabel("external", codeUnitsBefore + 1)
                )

                with(method) {
                    val cases = switchCases()
                    assertEquals(keys, cases.map { it.first })
                    assertEquals(
                        listOf(2, 6, 2, 7),
                        cases.map { it.second.literal },
                        "$switch code units before: $codeUnitsBefore"
                    )
                }
            }
        }
    }

    @Test
    fun `a switch without cases can be added`() {
        val method = assembleMethod(2, "const/4 v0, 0x0\nreturn-void")

        method.addInstructions(
            1,
            """
                packed-switch v0, :data
                goto :continue
                :data
                .packed-switch 0x0
                .end packed-switch
                :continue
            """
        )

        assertEquals(emptyList(), method.switchCases())
    }

    @Test
    fun `code can be added at the control flow label of a switch`() {
        // Code with temporary registers or external labels reads the instructions of the method.
        listOf(
            "const/4 v1, 0x2",
            "const/4 t0, 0x2",
            "const/4 v1, 0x2\nif-eqz v1, :external"
        ).forEach { code ->
            val method = assembleMethod(
                2,
                """
                    const/4 v0, 0x0
                    :loop
                    packed-switch v0, :data
                    return-void
                    :case
                    const/4 v0, 0x1
                    goto :loop
                    :data
                    .packed-switch 0x0
                        :case
                    .end packed-switch
                """
            )

            method.addInstructionsAtControlFlowLabel(1, code, ExternalLabel("external", 1))

            assertEquals(2, method.instructions[1].literal, code)
            assertEquals(1, method.instructions.count { it.opcode == Opcode.PACKED_SWITCH }, code)
            assertEquals(listOf(0 to 1), method.switchCases().map { (key, target) -> key to target.literal }, code)
            // The loop also runs the added code.
            assertEquals(method.instructions[1], method.targetOf(method.single(Opcode.GOTO)), code)
            // An external label for the instruction at the index points to it, and not to the added code.
            method.instructions.filter { it.opcode == Opcode.IF_EQZ }.forEach { branch ->
                assertEquals(method.single(Opcode.PACKED_SWITCH), method.targetOf(branch), code)
            }
        }
    }

    @Test
    fun `code can be added at the control flow label of a goto that jumps back as far as it can`() {
        listOf("const/4 v1, 0x2", "const/4 t0, 0x2").forEach { code ->
            val method = assembleMethod(2, ":loop\n" + "const/16 v0, 0x1\n".repeat(64) + "goto :loop")
            assertEquals(-128, (method.single(Opcode.GOTO) as BuilderOffsetInstruction).codeOffset)

            method.addInstructionsAtControlFlowLabel(64, code)
            method.addInstructionsAtControlFlowLabel(65, code)

            // The goto is changed to a goto with a larger offset.
            assertEquals(67, method.instructions.size)
            assertEquals(2, method.instructions[64].literal)
            assertEquals(2, method.instructions[65].literal)
            assertEquals(method.instructions[0], method.targetOf(method.single(Opcode.GOTO_16)))
        }
    }

    @Test
    fun `code added at the control flow label of a try block is in the try block`() {
        val method = assembleMethod(
            2,
            """
                const/4 v0, 0x1
                :try_start
                invoke-static { }, LFoo;->a()V
                :try_end
                .catch Ljava/lang/Exception; {:try_start .. :try_end} :handler
                return-void
                :handler
                move-exception v1
                invoke-static { v0 }, LFoo;->use(I)V
                return-void
            """
        )

        method.addInstructionsAtControlFlowLabel(1, "const/4 t0, 0x2")

        // The handler reads v0, so only v1 is free.
        assertEquals(1, (method.instructions[1] as OneRegisterInstruction).registerA)
        val tryBlock = method.implementation!!.tryBlocks.single()
        assertEquals(method.instructions[1].location.codeAddress, tryBlock.startCodeAddress)
        assertEquals(
            method.instructions.first { it.opcode == Opcode.RETURN_VOID }.location.codeAddress,
            tryBlock.startCodeAddress + tryBlock.codeUnitCount
        )
    }

    @Test
    fun `code that does not compile leaves the method unchanged at a control flow label`() {
        val method = assembleMethod(1, "const/4 v0, 0x0\nreturn-void")

        assertFailsWith<IllegalStateException> {
            method.addInstructionsAtControlFlowLabel(1, "not smali")
        }

        assertEquals(listOf(Opcode.CONST_4, Opcode.RETURN_VOID), method.instructions.map { it.opcode })
    }

    @Test
    fun `no code can be added at a control flow label without changing the method`() {
        val method = assembleMethod(1, "const/4 v0, 0x0\nreturn-void")
        val instructions = method.instructions.toList()

        method.addInstructionsAtControlFlowLabel(1, "")

        assertEquals(instructions, method.instructions.toList())
        assertFailsWith<IndexOutOfBoundsException> {
            method.addInstructionsAtControlFlowLabel(2, "nop")
        }
    }

    /**
     * The first instruction and the instruction after it are both jumped to.
     */
    private fun methodWithLabels(registers: Int = 4) = assembleMethod(
        registers,
        """
            if-eqz v0, :second
            :first
            const/4 v1, 0x1
            :second
            const/4 v2, 0x2
            if-eqz v1, :first
            return-void
        """
    )

    @Test
    fun `code that jumps to a replaced instruction jumps to the new instruction`() {
        val replacements = mapOf<String, MutableMethod.() -> Unit>(
            "smali" to { replaceInstructions(1, "const/4 v1, 0x3\nconst/4 v2, 0x4") },
            "instructions" to {
                replaceInstructions(1, "const/4 v1, 0x3\nconst/4 v2, 0x4".toInstructions(this))
            },
            "smali with temporary registers" to {
                replaceInstructions(1, "const/4 t0, 0x3\nconst/4 t0, 0x4")
            },
            "single instructions" to {
                replaceInstruction(1, "const/4 v1, 0x3")
                replaceInstruction(2, "const/4 v2, 0x4")
            }
        )
        replacements.forEach { (name, replace) ->
            val method = methodWithLabels()

            method.replace()

            assertEquals(5, method.instructions.size, name)
            assertEquals(4, method.targetOf(method.instructions[0]).literal, name)
            assertEquals(3, method.targetOf(method.instructions[3]).literal, name)
        }
    }

    @Test
    fun `code that jumps to a replaced instruction also runs the instructions added for its registers`() {
        val method = assembleMethod(
            20,
            """
                if-eqz v0, :second
                :first
                nop
                :second
                nop
                if-eqz v1, :first
                return-void
            """
        )

        method.replaceInstructions(
            1,
            """
                invoke-static { v0, v18 }, LFoo;->a(II)V
                invoke-static { v0, v19 }, LFoo;->b(II)V
            """
        )

        assertEquals(
            listOf(
                Opcode.IF_EQZ, Opcode.MOVE_FROM16, Opcode.INVOKE_STATIC,
                Opcode.MOVE_FROM16, Opcode.INVOKE_STATIC, Opcode.IF_EQZ, Opcode.RETURN_VOID
            ),
            method.instructions.map { it.opcode }
        )
        assertEquals(method.instructions[3], method.targetOf(method.instructions[0]))
        assertEquals(method.instructions[1], method.targetOf(method.instructions[5]))
    }

    @Test
    fun `replaced instructions can be used again in another order`() {
        val method = methodWithLabels()
        val (first, second) = method.instructions.subList(1, 3)

        method.replaceInstructions(1, listOf(second, first))

        assertEquals(listOf(0, 2, 1, 1), method.instructions.take(4).map { (it as OneRegisterInstruction).registerA })
        assertEquals(first, method.targetOf(method.instructions[0]))
        assertEquals(second, method.targetOf(method.instructions[3]))

        // The same instructions, read from the method while it is changed.
        method.replaceInstructions(0, method.instructions)
        assertEquals(listOf(0, 2, 1, 1), method.instructions.take(4).map { (it as OneRegisterInstruction).registerA })
        assertEquals(first, method.targetOf(method.instructions[0]))
    }

    @Test
    fun `instructions of a try block are replaced in the try block`() {
        // The try block ends at the end of the method, and its handler reads v0.
        fun method() = assembleMethod(
            3,
            """
                const/4 v0, 0x1
                goto :try_start
                :handler
                move-exception v1
                invoke-static { v0 }, LFoo;->use(I)V
                return-void
                :try_start
                const/4 v2, 0x0
                invoke-static { v2 }, LFoo;->a(I)Ljava/lang/Throwable;
                move-result-object v2
                throw v2
                :try_end
                .catch Ljava/lang/Exception; {:try_start .. :try_end} :handler
            """
        )

        listOf(
            5 to "invoke-static { }, LFoo;->b()V",
            5 to "const/4 t0, 0x0",
            6 to "const/4 t0, 0x0",
            7 to "const/4 t0, 0x0\nthrow t0",
            // The whole try block.
            5 to "const/4 t0, 0x0\ninvoke-static { t0 }, LFoo;->b(I)V\nconst/4 t0, 0x0\nthrow t0",
            8 to ":loop\ngoto/32 :loop"
        ).forEach { (index, smali) ->
            val method = method()

            method.replaceInstructions(index, smali)

            val tryBlock = method.implementation!!.tryBlocks.single()
            assertEquals(5, tryBlock.start.location.index, smali)
            assertEquals(9, tryBlock.end.location.index, smali)
            assertEquals(5, (method.single(Opcode.GOTO) as BuilderOffsetInstruction).target.location.index)
            // The handler reads v0, so it is not free.
            if ("t0" in smali) {
                assertNotEquals(0, (method.instructions[index] as OneRegisterInstruction).registerA, "$index $smali")
            }
        }
    }
}
