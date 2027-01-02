/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util.smali

import app.morphe.patcher.extensions.InstructionExtensions
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.debug.StartLocal
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull

class TemporaryRegistersTest {

    /**
     * Assembles a method from smali.
     */
    private fun method(
        registers: Int,
        body: String,
        parameters: String = "",
        returnType: String = "V",
        static: Boolean = true
    ): MutableMethod {
        val smali = """
            .class public LTest;
            .super Ljava/lang/Object;
            .method public ${if (static) "static" else ""} test($parameters)$returnType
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

        return walker.smali_file().methods.first().toMutable()
    }

    private fun MutableMethod.opcodes() = instructions.map { it.opcode }

    private fun MutableMethod.registersAt(index: Int) = instructions[index].registersUsed

    /**
     * v0 to v15 are read after index 1, and v16 to v19 are written before they are read.
     * Every local register is free at index 0, so code is added at index 1.
     */
    private fun methodWithFreeRegistersAboveV15() = method(
        20,
        """
            nop
            invoke-static/range { v0 .. v15 }, LFoo;->read(IIIIIIIIIIIIIIII)V
            const/4 v16, 0x0
            const/4 v17, 0x0
            const/4 v18, 0x0
            const/4 v19, 0x0
            return-void
        """.replace("const/4 v1", "const/16 v1")
    )

    @Test
    fun `replaces temporary registers with free registers`() {
        val method = method(
            4,
            """
                const/4 v0, 0x1
                const/4 v1, 0x2
                add-int v2, v0, v1
                return v2
            """,
            returnType = "I"
        )

        method.addInstructions(
            2,
            """
                const/4 t0, 0x5
                invoke-static { t0, v0 }, LFoo;->bar(II)V
            """
        )

        // v2 is written by add-int before it is read.
        assertEquals(listOf(2), method.registersAt(2))
        assertEquals(listOf(2, 0), method.registersAt(3))
        assertEquals(4, method.implementation!!.registerCount)
    }

    @Test
    fun `does not use registers the code uses`() {
        val method = method(
            4,
            """
                const/4 v0, 0x1
                const/4 v1, 0x2
                add-int v2, v0, v1
                return v2
            """,
            returnType = "I"
        )

        method.addInstructions(
            2,
            """
                const/4 v2, 0x0
                const/4 t0, 0x5
                invoke-static { t0, v2 }, LFoo;->bar(II)V
            """
        )

        assertEquals(listOf(3), method.registersAt(3))
    }

    @Test
    fun `uses local registers before parameter registers`() {
        val method = method(
            2,
            """
                const/4 p0, 0x0
                const/4 v0, 0x1
                invoke-static { p0, v0 }, LFoo;->read(II)V
                return-void
            """,
            parameters = "I"
        )

        // p0 is written first, but it holds the parameter for code added later.
        method.addInstructions(0, "const/4 t0, 0x5\ninvoke-static { t0 }, LFoo;->a(I)V")

        assertEquals(listOf(0), method.registersAt(0))
    }

    @Test
    fun `does not use registers an exception handler reads`() {
        val method = method(
            3,
            """
                const-string v0, "message"
                :try_start
                invoke-static { }, LFoo;->a()V
                :try_end
                .catch Ljava/lang/Exception; {:try_start .. :try_end} :handler
                return-void
                :handler
                invoke-static { v0 }, LFoo;->log(Ljava/lang/String;)V
                return-void
            """
        )

        // Code added before the return is in the try block, so v0 is still needed.
        assertNotEquals(0, method.findFreeRegister(2))

        method.addInstructions(2, "invoke-static { }, LFoo;->b()Ljava/lang/Object;\nmove-result-object t0")
        assertNotEquals(listOf(0), method.registersAt(3))
    }

    @Test
    fun `code that does not continue can use every register`() {
        val method = method(1, "const/4 v0, 0x1\nreturn v0", returnType = "I")

        method.addInstructions(1, "const/4 t0, 0x0\nreturn t0")

        assertEquals(1, method.implementation!!.registerCount)
        assertEquals(listOf(0), method.registersAt(1))
    }

    @Test
    fun `adds registers if none are free without adding instructions`() {
        val method = method(1, "invoke-static { p0 }, LFoo;->use(I)V\nreturn-void", parameters = "I")

        method.addInstructions(
            0,
            """
                const/4 t0, 0x1
                invoke-static { t0, p0 }, LFoo;->bar(II)V
            """
        )

        assertEquals(2, method.implementation!!.registerCount)
        // The added register is v0 and p0 moved to v1.
        assertEquals(listOf(0), method.registersAt(0))
        assertEquals(listOf(0, 1), method.registersAt(1))
        assertEquals(listOf(1), method.registersAt(2))
        assertEquals(4, method.instructions.size)
    }

    @Test
    fun `v registers of parameters are moved with the parameters`() {
        val method = method(1, "invoke-static { p0 }, LFoo;->use(I)V\nreturn-void", parameters = "I")

        // v0 is p0 before registers are added.
        method.addInstructions(0, "const/4 t0, 0x1\ninvoke-static { t0, v0 }, LFoo;->bar(II)V")

        assertEquals(listOf(0, 1), method.registersAt(1))
    }

    @Test
    fun `fails if a parameter register cannot move`() {
        val method = method(
            16,
            """
                nop
                invoke-static/range { v0 .. v14 }, LFoo;->read(IIIIIIIIIIIIIII)V
                if-eq p0, p0, :end
                :end
                return-void
            """,
            parameters = "I"
        )

        val exception = assertFailsWith<PatchException> {
            method.addInstructions(1, "const/4 t0, 0x1\ninvoke-static { t0 }, LFoo;->a(I)V")
        }
        assertTrue("if-eq" in exception.message!!, exception.message)
        // Nothing changed.
        assertEquals(16, method.implementation!!.registerCount)
        assertEquals(4, method.instructions.size)
    }

    @Test
    fun `adding registers changes existing instructions to larger formats`() {
        val method = method(
            15,
            """
                nop
                invoke-static { p0 }, LFoo;->use(I)V
                invoke-static/range { v0 .. v13 }, LFoo;->read(IIIIIIIIIIIIII)V
                const/4 p0, 0x1
                move p0, p0
                return-void
            """,
            parameters = "I"
        )

        method.addInstructions(1, "const/4 t0, 0x0\nconst/4 t1, 0x1\ninvoke-static { t0, t1 }, LFoo;->a(II)V")

        assertEquals(17, method.implementation!!.registerCount)
        assertEquals(listOf(14, 15), method.registersAt(3))
        assertEquals(
            listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.INVOKE_STATIC_RANGE, Opcode.CONST_16, Opcode.MOVE_16),
            method.opcodes().subList(4, 8)
        )
        assertEquals(listOf(16), method.registersAt(4))
        assertEquals((0..13).toList(), method.registersAt(5))
        assertEquals(listOf(16), method.registersAt(6))
        assertEquals(listOf(16, 16), method.registersAt(7))
    }

    @Test
    fun `changes instructions to larger formats for registers above v15`() {
        val method = methodWithFreeRegistersAboveV15()

        method.addInstructions(
            1,
            """
                const/4 t0, 0x1
                move t1, t0
                add-int/2addr t1, t0
                invoke-static { t0, t1 }, LFoo;->b(II)V
            """
        )

        assertEquals(
            listOf(Opcode.CONST_16, Opcode.MOVE_16, Opcode.ADD_INT, Opcode.INVOKE_STATIC_RANGE),
            method.opcodes().subList(1, 5)
        )
        assertEquals(listOf(16), method.registersAt(1))
        assertEquals(listOf(17, 16), method.registersAt(2))
        assertEquals(listOf(17, 17, 16), method.registersAt(3))
        assertEquals(listOf(16, 17), method.registersAt(4))
    }

    @Test
    fun `copies arguments to consecutive registers`() {
        val method = methodWithFreeRegistersAboveV15()

        method.addInstructions(
            1,
            """
                const/4 t0, 0x1
                invoke-static { v3, t0 }, LFoo;->b(Ljava/lang/Object;I)V
            """
        )

        assertEquals(
            listOf(Opcode.CONST_16, Opcode.MOVE_OBJECT_16, Opcode.MOVE_16, Opcode.INVOKE_STATIC_RANGE),
            method.opcodes().subList(1, 5)
        )
        assertEquals(listOf(17, 3), method.registersAt(2))
        assertEquals(listOf(18, 16), method.registersAt(3))
        assertEquals(listOf(17, 18), method.registersAt(4))
    }

    @Test
    fun `fails if a 4-bit register is needed but none is free`() {
        val method = methodWithFreeRegistersAboveV15()

        assertFailsWith<PatchException> {
            method.addInstructions(
                1,
                """
                    invoke-static { }, LFoo;->a()LFoo;
                    move-result-object t0
                    iget t1, t0, LFoo;->x:I
                    invoke-static { t1 }, LFoo;->b(I)V
                """
            )
        }
    }

    @Test
    fun `wide temporary registers use two consecutive registers`() {
        val method = method(
            6,
            """
                const/4 v0, 0x0
                const/4 v2, 0x0
                invoke-static { v0, v2 }, LFoo;->read(II)V
                const/4 v1, 0x0
                const/4 v3, 0x0
                const/4 v4, 0x0
                const/4 v5, 0x0
                return-void
            """
        )

        method.addInstructions(
            2,
            """
                const-wide/16 t0, 0x1
                invoke-static { t0, t1 }, LFoo;->c(J)V
            """
        )

        val first = method.registersAt(2).single()
        assertEquals(listOf(first, first + 1), method.registersAt(3))
        assertTrue(first != 0 && first != 2 && first + 1 != 2, "Uses a register that is read: $first")
    }

    @Test
    fun `at index 0 free parameter registers are used if the local registers are not consecutive`() {
        // v0 to v2 are the local registers, and p0 (v3) and p1 (v4) are not read.
        val method = method(5, "return-void", parameters = "II")

        // The code uses v1, so v0 and v2 are free local registers but not a pair.
        method.addInstructions(
            0,
            """
                const/4 v1, 0x0
                const-wide/16 t0, 0x1
                invoke-static { t0, t1, v1 }, LFoo;->c(JI)V
            """
        )

        assertEquals(5, method.implementation!!.registerCount)
        val first = method.registersAt(1).single()
        assertEquals(listOf(first, first + 1, 1), method.registersAt(2))
        assertTrue(first >= 2, "Uses v1: $first")
    }

    @Test
    fun `register ranges of temporary registers are consecutive`() {
        val method = method(8, "nop\ninvoke-static { v1 }, LFoo;->read(I)V\nreturn-void")

        method.addInstructions(
            1,
            """
                const/4 t0, 0x0
                const/4 t1, 0x1
                const/4 t2, 0x2
                invoke-static/range { t0 .. t2 }, LFoo;->c(III)V
            """
        )

        val first = method.registersAt(1).single()
        assertEquals(listOf(first + 1), method.registersAt(2))
        assertEquals(listOf(first + 2), method.registersAt(3))
        assertEquals(listOf(first, first + 1, first + 2), method.registersAt(4))
        assertTrue(1 !in first..first + 2)
    }

    @Test
    fun `fails if a temporary register is read before it is written`() {
        val method = method(4, "return-void")

        val exception = assertFailsWith<PatchException> {
            method.addInstructions(
                0,
                """
                    invoke-static { }, LFoo;->a()I
                    move-result t0
                    if-eqz t1, :skip
                    invoke-static { t0 }, LFoo;->b(I)V
                    :skip
                    nop
                """
            )
        }
        assertTrue("t1" in exception.message!!, exception.message)
    }

    @Test
    fun `temporary registers are also free at external labels`() {
        val method = method(
            3,
            """
                const/4 v0, 0x1
                const/4 v1, 0x2
                invoke-static { v0, v1 }, LFoo;->read(II)V
                return-void
            """
        )

        // v1 is written at index 1, but is read at the label.
        method.addInstructions(
            1,
            """
                invoke-static { }, LFoo;->a()I
                move-result t0
                if-eqz t0, :read
            """,
            ExternalLabel("read", method.instructions[2])
        )

        assertEquals(listOf(2), method.registersAt(2))
    }

    @Test
    fun `works at a control flow label`() {
        val method = method(
            2,
            """
                const/4 v0, 0x1
                if-eqz v0, :return
                const/4 v0, 0x2
                :return
                return v0
            """,
            returnType = "I"
        )

        method.addInstructionsAtControlFlowLabel(
            3,
            """
                invoke-static { v0 }, LFoo;->a(I)I
                move-result t0
                invoke-static { t0 }, LFoo;->b(I)V
            """
        )

        assertEquals(listOf(1), method.registersAt(4))
        assertEquals(Opcode.RETURN, method.instructions.last().opcode)
    }

    @Test
    fun `works at a control flow label of a branch`() {
        val method = method(
            3,
            """
                const/4 v0, 0x1
                const/4 v1, 0x0
                :loop
                if-eqz v0, :end
                add-int/lit8 v1, v1, 0x1
                const/4 v0, 0x0
                goto :loop
                :end
                return v1
            """,
            returnType = "I"
        )

        method.addInstructionsAtControlFlowLabel(
            2,
            """
                invoke-static { }, LFoo;->a()I
                move-result t0
                invoke-static { t0 }, LFoo;->b(I)V
            """
        )

        // v0 and v1 are read after the label, so only v2 is free.
        assertEquals(listOf(2), method.registersAt(3))
        assertEquals(Opcode.IF_EQZ, method.instructions[5].opcode)
    }

    @Test
    fun `labels and members named like temporary registers are not temporary registers`() {
        val method = method(2, "return-void")

        method.addInstructions(
            0,
            """
                invoke-static { }, LFoo;->t0()V
                goto :t1
                :t1
                sget v1, LFoo;->t2:I
            """
        )

        assertEquals(listOf(1), method.registersAt(2))
    }

    @Test
    fun `adding registers moves parameters in debug information`() {
        val method = method(
            1,
            """
                .local p0, "value":I
                invoke-static { p0 }, LFoo;->use(I)V
                return-void
            """,
            parameters = "I"
        )

        method.addInstructions(0, "const/4 t0, 0x1\ninvoke-static { t0 }, LFoo;->a(I)V")

        val local = method.implementation!!.debugItems.filterIsInstance<StartLocal>().single()
        assertEquals(1, local.register)
    }

    @Test
    fun `an instance method keeps p0`() {
        val method = method(
            1,
            "invoke-virtual { p0 }, LTest;->use()V\nreturn-void",
            static = false
        )

        method.addInstructions(0, "const/4 t0, 0x7\ninvoke-static { p0, t0 }, LFoo;->a(LTest;I)V")

        assertEquals(listOf(0), method.registersAt(0))
        assertEquals(listOf(1, 0), method.registersAt(1))
        assertEquals(listOf(1), method.registersAt(2))
        assertEquals(7, (method.instructions[0] as NarrowLiteralInstruction).narrowLiteral)
    }

    @Test
    fun `replacing instructions frees the registers only they read`() {
        val method = method(
            2,
            """
                const/4 v0, 0x1
                const/4 v1, 0x2
                invoke-static { v0 }, LFoo;->read(I)V
                nop
                nop
                nop
                nop
                invoke-static { v1 }, LFoo;->read(I)V
                return-void
            """
        )

        // v0 is free after the replaced instructions are removed, and v1 is read after them.
        method.replaceInstructions(
            2,
            """
                invoke-static { }, LFoo;->a()I
                move-result t0
                if-eqz t0, :skip
                invoke-static { t0 }, LFoo;->b(I)V
                :skip
                nop
            """
        )

        assertEquals(2, method.implementation!!.registerCount)
        assertEquals(9, method.instructions.size)
        assertEquals(listOf(0), method.registersAt(3))
        assertEquals(listOf(0), method.registersAt(5))
        assertEquals(6, (method.instructions[4] as BuilderOffsetInstruction).target.location.index)
        assertEquals(listOf(1), method.registersAt(7))
    }

    @Test
    fun `replacing instructions does not replace the instructions added for temporary registers`() {
        val method = method(
            20,
            """
                nop
                nop
                nop
                invoke-static/range { v0 .. v15 }, LFoo;->read(IIIIIIIIIIIIIIII)V
                const/16 v16, 0x0
                const/16 v17, 0x0
                const/16 v18, 0x0
                const/16 v19, 0x0
                return-void
            """
        )

        // The arguments are copied to consecutive registers, which adds two instructions.
        method.replaceInstructions(
            1,
            """
                const/4 t0, 0x1
                invoke-static { v3, t0 }, LFoo;->b(Ljava/lang/Object;I)V
            """
        )

        assertEquals(
            listOf(
                Opcode.CONST_16,
                Opcode.MOVE_OBJECT_16,
                Opcode.MOVE_16,
                Opcode.INVOKE_STATIC_RANGE,
                Opcode.INVOKE_STATIC_RANGE,
                Opcode.CONST_16,
            ),
            method.opcodes().subList(1, 7)
        )
        assertEquals((0..15).toList(), method.registersAt(5))
        assertEquals(11, method.instructions.size)
    }

    @Test
    fun `a failed replacement leaves the method unchanged`() {
        val method = method(1, "invoke-static { p0 }, LFoo;->use(I)V\nnop\nreturn-void", parameters = "I")

        fun assertUnchanged() {
            assertEquals(1, method.implementation!!.registerCount)
            assertEquals(listOf(Opcode.INVOKE_STATIC, Opcode.NOP, Opcode.RETURN_VOID), method.opcodes())
            assertEquals(listOf(0), method.registersAt(0))
        }

        // A register is added for t0 and t1, and then t1 is found to be read before it is written.
        val smali = "const/4 t0, 0x1\ninvoke-static { t0, t1 }, LFoo;->a(II)V"
        assertFailsWith<PatchException> { method.replaceInstructions(1, smali) }
        assertUnchanged()
        assertFailsWith<PatchException> { method.addInstructions(1, smali) }
        assertUnchanged()
    }

    /**
     * v0 to v13 and p0 (v14) are read after index 1, so registers must be added there.
     */
    private fun methodWithoutFreeRegisters() = method(
        15,
        """
            nop
            invoke-static/range { v0 .. v13 }, LFoo;->read(IIIIIIIIIIIIII)V
            invoke-static { p0 }, LFoo;->use(I)V
            return-void
        """,
        parameters = "I"
    )

    @Test
    fun `fails if explicit registers of the code are on both sides of added registers`() {
        listOf(
            "invoke-static/range { v13 .. v14 }, LFoo;->a(II)I\nmove-result t0",
            "invoke-static/range { v13 .. p0 }, LFoo;->a(II)I\nmove-result t0",
            "move-wide/16 t0, v13",
            "const/4 t0, 0x0\ninvoke-static { t0, v13, v14 }, LFoo;->a(IJ)V",
        ).forEach { smali ->
            val method = methodWithoutFreeRegisters()

            val exception = assertFailsWith<PatchException>(smali) { method.addInstructions(1, smali) }
            assertTrue("both sides" in exception.message!!, exception.message)
            assertEquals(15, method.implementation!!.registerCount)
            assertEquals(4, method.instructions.size)
        }
    }

    @Test
    fun `adding registers keeps payloads when instructions change size`() {
        // The add-int/2addr becomes add-int, which is one code unit longer,
        // so the payload needs an alignment nop after registers are added.
        // The code is added after two nops, which keep the payload aligned before that.
        val method = method(
            16,
            """
                nop
                nop
                invoke-static/range { v0 .. v14 }, LFoo;->read(IIIIIIIIIIIIIII)V
                add-int/2addr p0, p0
                packed-switch p0, :data
                return-void
                :data
                .packed-switch 0x0
                    :case
                .end packed-switch
                :case
                return-void
            """,
            parameters = "I"
        )

        method.addInstructions(2, "const/4 t0, 0x0\ninvoke-static { t0 }, LFoo;->a(I)V")

        assertEquals(17, method.implementation!!.registerCount)
        assertEquals(
            listOf(
                Opcode.NOP,
                Opcode.NOP,
                Opcode.CONST_4,
                Opcode.INVOKE_STATIC,
                Opcode.INVOKE_STATIC_RANGE,
                Opcode.ADD_INT,
                Opcode.PACKED_SWITCH,
                Opcode.RETURN_VOID,
                Opcode.NOP,
                Opcode.PACKED_SWITCH_PAYLOAD,
                Opcode.RETURN_VOID,
            ),
            method.opcodes()
        )
        assertEquals(listOf(15), method.registersAt(2))
        assertEquals(listOf(16, 16, 16), method.registersAt(5))
        assertEquals(listOf(16), method.registersAt(6))
        assertEquals(9, (method.instructions[6] as BuilderOffsetInstruction).target.location.index)
    }

    @Test
    fun `single instruction functions do not accept temporary registers`() {
        val method = method(2, "return-void")

        assertFailsWith<IllegalStateException> { method.addInstruction(0, "const/4 t0, 0x1") }
        assertFailsWith<IllegalStateException> { method.replaceInstruction(0, "const/4 t0, 0x1") }
    }

    /**
     * A static method with two object parameters: p0 is v23 and p1 is v24. Every register is free.
     */
    private fun methodWithHighParameters(body: String = "return-void") =
        method(25, body, "Ljava/lang/Object;Ljava/lang/Object;")

    /**
     * Every register is read after index 1, so no register is free there.
     */
    private fun methodWithoutAnyFreeRegister() = method(
        20,
        """
            nop
            invoke-static/range { v0 .. v19 }, LFoo;->read(IIIIIIIIIIIIIIIIIIII)V
            return-void
        """
    )

    @Test
    fun `instructions with registers that do not fit fail to compile instead of being left out`() {
        val method = methodWithHighParameters()

        assertFailsWith<IllegalStateException> {
            "invoke-static { v20 }, LFoo;->a(Ljava/lang/Object;)V".toInstructions(method)
        }
    }

    @Test
    fun `code without temporary registers changes to larger formats`() {
        val method = methodWithHighParameters()

        method.addInstructions(
            0,
            """
                const/4 v20, 0x1
                move-object v3, v20
                add-int/2addr v20, v3
                invoke-static { v20 }, LFoo;->a(I)V
                invoke-static { p0, p1 }, LFoo;->b(Ljava/lang/Object;Ljava/lang/Object;)V
            """
        )

        assertEquals(
            listOf(
                Opcode.CONST_16,
                Opcode.MOVE_OBJECT_16,
                Opcode.ADD_INT,
                Opcode.INVOKE_STATIC_RANGE,
                Opcode.INVOKE_STATIC_RANGE,
                Opcode.RETURN_VOID
            ),
            method.opcodes()
        )
        assertEquals(listOf(20, 20, 3), method.registersAt(2))
        assertEquals(listOf(20), method.registersAt(3))
        assertEquals(listOf(23, 24), method.registersAt(4))
        assertEquals(25, method.implementation!!.registerCount)
    }

    @Test
    fun `code that fits is compiled without changes`() {
        val method = methodWithHighParameters()

        assertNull(TemporaryRegisters.prepare(method, 0, "const/16 v20, 0x1", fitRegisters = true))
    }

    @Test
    fun `method call arguments above v15 are copied to registers below v16`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "invoke-static { v3, p1 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V")

        assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC), method.opcodes().take(2))
        val copy = method.registersAt(0).first()
        assertTrue(copy < 16 && copy != 3, "copy: v$copy")
        assertEquals(listOf(copy, 24), method.registersAt(0))
        assertEquals(listOf(3, copy), method.registersAt(1))
        assertEquals(25, method.implementation!!.registerCount)
    }

    @Test
    fun `method call arguments are copied to consecutive registers if no register below v16 is free`() {
        // v16 and v17 are free, and p0 is v18.
        val method = method(
            19,
            """
                nop
                invoke-static/range { v0 .. v15 }, LFoo;->read(IIIIIIIIIIIIIIII)V
                return-void
            """,
            "Ljava/lang/Object;"
        )

        method.addInstructions(1, "invoke-static { v3, p0 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V")

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_16, Opcode.MOVE_OBJECT_16, Opcode.INVOKE_STATIC_RANGE),
            method.opcodes().subList(1, 4)
        )
        assertEquals(listOf(16, 3), method.registersAt(1))
        assertEquals(listOf(17, 18), method.registersAt(2))
        assertEquals(listOf(16, 17), method.registersAt(3))
        assertEquals(19, method.implementation!!.registerCount)
    }

    @Test
    fun `temporary register code copies method call arguments to consecutive registers if no register below v16 is free`() {
        // v16, v17 and v18 are free, and p0 is v19.
        val method = method(
            20,
            """
                nop
                invoke-static/range { v0 .. v15 }, LFoo;->read(IIIIIIIIIIIIIIII)V
                return-void
            """,
            "Ljava/lang/Object;"
        )

        method.addInstructions(
            1,
            """
                const/4 t0, 0x0
                invoke-static { v3, p0 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V
            """
        )

        assertEquals(20, method.implementation!!.registerCount)
        assertEquals(
            listOf(Opcode.CONST_16, Opcode.MOVE_OBJECT_16, Opcode.MOVE_OBJECT_16, Opcode.INVOKE_STATIC_RANGE),
            method.opcodes().subList(1, 5)
        )
        assertEquals(3, method.registersAt(2).last())
        assertEquals(19, method.registersAt(3).last())
    }

    @Test
    fun `copies above v15 are kept if they make the arguments consecutive`() {
        // v16, v17 and v18 are free, and p0 is v19.
        val method = method(
            20,
            """
                nop
                invoke-static/range { v0 .. v15 }, LFoo;->read(IIIIIIIIIIIIIIII)V
                return-void
            """,
            "Ljava/lang/Object;"
        )

        method.addInstructions(
            1,
            """
                const/4 t0, 0x0
                invoke-static { t0, p0 }, LFoo;->a(ILjava/lang/Object;)V
            """
        )

        assertEquals(
            listOf(Opcode.CONST_16, Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC_RANGE),
            method.opcodes().subList(1, 4)
        )
        assertEquals(listOf(16, 17), method.registersAt(3))
        assertEquals(20, method.implementation!!.registerCount)
    }

    @Test
    fun `wide method call arguments are copied with wide moves`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "invoke-static { v20, v21, v3 }, LFoo;->a(JLjava/lang/Object;)V")

        assertEquals(listOf(Opcode.MOVE_WIDE_FROM16, Opcode.INVOKE_STATIC), method.opcodes().take(2))
        val copy = method.registersAt(0).first()
        assertEquals(listOf(copy, 20), method.registersAt(0))
        assertEquals(listOf(copy, copy + 1, 3), method.registersAt(1))
    }

    @Test
    fun `consecutive arguments above v15 need no copies or free registers`() {
        val method = methodWithoutAnyFreeRegister()

        method.addInstructions(
            1,
            """
                invoke-static { v15, v16, v17 }, LFoo;->a(JI)V
                invoke-virtual { v18, v19 }, LFoo;->b(I)V
                filled-new-array { v16, v17 }, [I
            """
        )

        assertEquals(
            listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.FILLED_NEW_ARRAY_RANGE),
            method.opcodes().subList(1, 4)
        )
        assertEquals(listOf(15, 16, 17), method.registersAt(1))
        assertEquals(listOf(18, 19), method.registersAt(2))
        assertEquals(listOf(16, 17), method.registersAt(3))
        assertEquals(20, method.implementation!!.registerCount)
    }

    @Test
    fun `calls to method handles and call sites can use temporary and consecutive registers`() {
        val calls = mapOf(
            "invoke-polymorphic" to
                    "Ljava/lang/invoke/MethodHandle;->invoke([Ljava/lang/Object;)Ljava/lang/Object;, (I)V",
            "invoke-custom" to
                    "call_site_0(\"name\", (Ljava/lang/invoke/MethodHandle;I)V)@LFoo;->bootstrap(" +
                    "Ljava/lang/invoke/MethodHandles\$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;" +
                    ")Ljava/lang/invoke/CallSite;"
        )
        calls.forEach { (mnemonic, reference) ->
            val method = methodWithoutAnyFreeRegister()
            method.addInstructions(1, "$mnemonic { v16, v17 }, $reference")
            assertEquals("$mnemonic/range", method.opcodes()[1].name)
            assertEquals(listOf(16, 17), method.registersAt(1))

            val withFreeRegisters = methodWithHighParameters()
            withFreeRegisters.addInstructions(0, "const/4 t0, 0x1\n$mnemonic { v3, t0 }, $reference")
            assertEquals(mnemonic, withFreeRegisters.opcodes()[1].name)
            assertEquals(listOf(3) + withFreeRegisters.registersAt(0), withFreeRegisters.registersAt(1))

            // The types of the arguments are not known, so the arguments cannot be copied.
            assertFailsWith<PatchException> {
                methodWithHighParameters().addInstructions(0, "$mnemonic { v3, p1 }, $reference")
            }
        }
    }

    @Test
    fun `the receiver of an instance method call is copied as an object`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "invoke-virtual { p1, v3, v20 }, LFoo;->a(II)V")

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_FROM16, Opcode.INVOKE_VIRTUAL),
            method.opcodes().take(3)
        )
        val receiverCopy = method.registersAt(0).first()
        val argumentCopy = method.registersAt(1).first()
        assertEquals(listOf(receiverCopy, 24), method.registersAt(0))
        assertEquals(listOf(argumentCopy, 20), method.registersAt(1))
        assertEquals(listOf(receiverCopy, 3, argumentCopy), method.registersAt(2))
    }

    @Test
    fun `filled-new-array elements are copied with the move opcode of the element type`() {
        val method = methodWithHighParameters()

        method.addInstructions(
            0,
            """
                filled-new-array { v20, v3 }, [I
                filled-new-array { p0, v3 }, [Ljava/lang/Object;
            """
        )

        assertEquals(
            listOf(Opcode.MOVE_FROM16, Opcode.FILLED_NEW_ARRAY, Opcode.MOVE_OBJECT_FROM16, Opcode.FILLED_NEW_ARRAY),
            method.opcodes().take(4)
        )
        val intCopy = method.registersAt(0).first()
        val objectCopy = method.registersAt(2).first()
        assertEquals(listOf(intCopy, 20), method.registersAt(0))
        assertEquals(listOf(intCopy, 3), method.registersAt(1))
        assertEquals(listOf(objectCopy, 23), method.registersAt(2))
        assertEquals(listOf(objectCopy, 3), method.registersAt(3))
    }

    @Test
    fun `temporary register code copies only the method call arguments above v15`() {
        val method = methodWithHighParameters()

        method.addInstructions(
            0,
            """
                const/4 t0, 0x1
                invoke-static { t0, p1 }, LFoo;->a(ILjava/lang/Object;)V
            """
        )

        assertEquals(
            listOf(Opcode.CONST_4, Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC),
            method.opcodes().take(3)
        )
        val temporary = method.registersAt(0).first()
        val copy = method.registersAt(1).first()
        assertEquals(listOf(temporary, copy), method.registersAt(2))
    }

    @Test
    fun `copies of method call arguments get the free registers below v16 first`() {
        // Only v15 is free below v16.
        val method = methodWithHighParameters(
            """
                nop
                invoke-static/range { v0 .. v14 }, LFoo;->read(IIIIIIIIIIIIIII)V
                return-void
            """
        )

        method.addInstructions(
            1,
            """
                invoke-static { p0, v1 }, LFoo;->a(Ljava/lang/Object;I)Z
                move-result t0
                if-eqz t0, :skip
                return-void
                :skip
                nop
            """
        )

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT),
            method.opcodes().subList(1, 4)
        )
        assertEquals(listOf(15, 23), method.registersAt(1))
        assertEquals(listOf(15, 1), method.registersAt(2))
    }

    @Test
    fun `registers of instructions without a larger format are copied`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "iget-object v20, p0, LFoo;->x:Ljava/lang/Object;")

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_16),
            method.opcodes().take(3)
        )
        val objectCopy = method.registersAt(0).first()
        val valueCopy = method.registersAt(1).first()
        assertTrue(objectCopy < 16 && valueCopy < 16 && objectCopy != valueCopy)
        assertEquals(listOf(objectCopy, 23), method.registersAt(0))
        assertEquals(listOf(valueCopy, objectCopy), method.registersAt(1))
        assertEquals(listOf(20, valueCopy), method.registersAt(2))
    }

    @Test
    fun `copies of different instructions share registers`() {
        // Only v15 is free below v16.
        val method = methodWithHighParameters(
            """
                nop
                invoke-static/range { v0 .. v14 }, LFoo;->read(IIIIIIIIIIIIIII)V
                return-void
            """
        )

        method.addInstructions(
            1,
            """
                iget-object v3, p0, LFoo;->x:Ljava/lang/Object;
                iget-object v4, p0, LFoo;->y:Ljava/lang/Object;
                iput-object v3, p1, LFoo;->z:Ljava/lang/Object;
            """
        )

        assertEquals(
            listOf(
                Opcode.MOVE_OBJECT_FROM16,
                Opcode.IGET_OBJECT,
                Opcode.MOVE_OBJECT_FROM16,
                Opcode.IGET_OBJECT,
                Opcode.MOVE_OBJECT_FROM16,
                Opcode.IPUT_OBJECT
            ),
            method.opcodes().subList(1, 7)
        )
        assertEquals(listOf(15, 23), method.registersAt(1))
        assertEquals(listOf(3, 15), method.registersAt(2))
        assertEquals(listOf(15, 23), method.registersAt(3))
        assertEquals(listOf(4, 15), method.registersAt(4))
        assertEquals(listOf(15, 24), method.registersAt(5))
        assertEquals(listOf(3, 15), method.registersAt(6))
        assertEquals(25, method.implementation!!.registerCount)
    }

    @Test
    fun `a register an instruction reads and writes is copied to one register`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "iget-object v20, v20, LFoo;->x:Ljava/lang/Object;")

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_16),
            method.opcodes().take(3)
        )
        val copy = method.registersAt(0).first()
        assertEquals(listOf(copy, 20), method.registersAt(0))
        assertEquals(listOf(copy, copy), method.registersAt(1))
        assertEquals(listOf(20, copy), method.registersAt(2))
    }

    @Test
    fun `wide registers of instructions without a larger format are copied with wide moves`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "long-to-int v20, v21")

        assertEquals(
            listOf(Opcode.MOVE_WIDE_FROM16, Opcode.LONG_TO_INT, Opcode.MOVE_16),
            method.opcodes().take(3)
        )
        assertEquals(21, method.registersAt(0).last())
        assertEquals(listOf(20), method.registersAt(2).take(1))
    }

    @Test
    fun `a jump to a changed instruction runs its copies`() {
        val method = methodWithHighParameters()

        method.addInstructions(
            0,
            """
                :loop
                iget-object v3, p0, LFoo;->x:Ljava/lang/Object;
                if-eqz v3, :loop
            """
        )

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ),
            method.opcodes().take(3)
        )
        assertEquals(0, (method.instructions[2] as BuilderOffsetInstruction).target.location.index)
    }

    @Test
    fun `comparisons of numbers are copied`() {
        val method = methodWithHighParameters()

        method.addInstructions(0, "if-lt v3, v20, :skip\nconst/4 v3, 0x0\n:skip")

        assertEquals(listOf(Opcode.MOVE_FROM16, Opcode.IF_LT), method.opcodes().take(2))
        val copy = method.registersAt(0).first()
        assertEquals(listOf(3, copy), method.registersAt(1))
    }

    @Test
    fun `fails if the move opcode of a register is not known`() {
        val method = methodWithHighParameters()

        val exception = assertFailsWith<PatchException> {
            method.addInstructions(0, "if-eq v3, p1, :skip\nconst/4 v3, 0x0\n:skip")
        }
        assertTrue("if-eq" in exception.message!!, exception.message)
        assertEquals(listOf(Opcode.RETURN_VOID), method.opcodes())
    }

    @Test
    fun `code without temporary registers does not add registers`() {
        val method = methodWithoutAnyFreeRegister()

        val exception = assertFailsWith<PatchException> {
            method.addInstructions(1, "invoke-static { v3, v17 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V")
        }
        assertTrue("v17" in exception.message!!, exception.message)
        assertEquals(20, method.implementation!!.registerCount)
        assertEquals(3, method.instructions.size)

        // The same code with a temporary register can add registers.
        method.addInstructions(
            1,
            """
                move-object/from16 t0, v17
                invoke-static { v3, t0 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V
            """
        )
        assertTrue(method.implementation!!.registerCount > 20)
    }

    @Test
    fun `replacing instructions fits registers`() {
        val method = methodWithHighParameters("nop\nreturn-void")

        method.replaceInstructions(0, "invoke-static { v3, p1 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V")

        assertEquals(
            listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.RETURN_VOID),
            method.opcodes()
        )
    }

    @Test
    fun `fitting works at a control flow label`() {
        val method = method(
            25,
            """
                if-eqz v3, :skip
                const/4 v3, 0x0
                :skip
                return-void
            """,
            "Ljava/lang/Object;Ljava/lang/Object;"
        )

        method.addInstructionsAtControlFlowLabel(
            2,
            "invoke-static { v3, p1 }, LFoo;->a(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        assertEquals(
            listOf(Opcode.IF_EQZ, Opcode.CONST_4, Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.RETURN_VOID),
            method.opcodes()
        )
        assertEquals(2, (method.instructions[0] as BuilderOffsetInstruction).target.location.index)
    }

    @Test
    fun `single instruction functions change instructions to a larger format`() {
        val method = methodWithHighParameters("nop\nreturn-void")

        method.addInstruction(0, "const/4 v20, 0x1")
        method.replaceInstruction(1, "invoke-static { v20 }, LFoo;->a(I)V")

        assertEquals(
            listOf(Opcode.CONST_16, Opcode.INVOKE_STATIC_RANGE, Opcode.RETURN_VOID),
            method.opcodes()
        )
    }

    @Test
    fun `single instruction functions fail if a register must be copied`() {
        val method = methodWithHighParameters()

        val exception = assertFailsWith<PatchException> {
            method.addInstruction(0, "iget-object v3, p0, LFoo;->x:Ljava/lang/Object;")
        }
        assertTrue("addInstructions" in exception.message!!, exception.message)
        assertEquals(listOf(Opcode.RETURN_VOID), method.opcodes())
    }

    @Test
    fun `the hidden append only addInstructions fits registers`() {
        val method = methodWithHighParameters()

        // Hidden from Kotlin source, but still called by patches compiled against older patcher versions.
        InstructionExtensions::class.java
            .getMethod("addInstructions", MutableMethod::class.java, String::class.java)
            .invoke(InstructionExtensions, method, "iget-object v3, p0, LFoo;->x:Ljava/lang/Object;")

        assertEquals(
            listOf(Opcode.RETURN_VOID, Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT),
            method.opcodes()
        )
    }
}
