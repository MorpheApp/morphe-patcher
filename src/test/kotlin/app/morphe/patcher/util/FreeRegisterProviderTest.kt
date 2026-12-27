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

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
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
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FreeRegisterProviderTest {

    /**
     * Assembles a static method from smali so tests can describe bytecode directly.
     */
    private fun method(
        registers: Int,
        body: String,
        parameters: String = "",
        returnType: String = "V"
    ): MutableMethod {
        val smali = """
            .class public LTest;
            .super Ljava/lang/Object;
            .field public static wide:J
            .field public static array:[I
            .method public static test($parameters)$returnType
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

    /**
     * @return Every free register at [index], in the order they are provided.
     */
    private fun MutableMethod.freeRegistersInOrder(index: Int): List<Int> {
        val provider = getFreeRegisterProvider(index, 1)
        return buildList { while (provider.hasFreeRegisters()) add(provider.getFreeRegister()) }
    }

    @Test
    fun `does not return a register an exception handler reads`() {
        val method = method(
            3,
            """
                const-string v0, "message"
                const/4 v1, 0x0
                :try_start
                invoke-static { }, LTest;->run()V
                :try_end
                .catch Ljava/lang/Exception; {:try_start .. :try_end} :handler
                return-void
                :handler
                invoke-static { v0 }, LTest;->log(Ljava/lang/String;)V
                return-void
            """
        )

        val provider = method.getFreeRegisterProvider(1, 3)
        val registers = buildList { while (provider.hasFreeRegisters()) add(provider.getFreeRegister()) }
        assertEquals(listOf(1, 2), registers)
    }

    @Test
    fun `finds the register written by a plain move`() {
        val method = method(
            registers = 2,
            returnType = "I",
            body = """
                const/4 v0, 0x1
                move v1, v0
                return v1
            """
        )

        assertEquals(1, method.findFreeRegister(1))
    }

    @Test
    fun `follows a branch at the index`() {
        val method = method(
            registers = 2,
            parameters = "I",
            body = """
                nop
                if-eqz p0, :skip
                const/4 v0, 0x1
                :skip
                return-void
            """
        )

        assertEquals(0, method.findFreeRegister(1))
    }

    @Test
    fun `does not use the destination of a 2addr instruction`() {
        val method = method(
            registers = 3,
            returnType = "I",
            body = """
                const/4 v0, 0x1
                const/4 v1, 0x2
                add-int/2addr v0, v1
                return v0
            """
        )

        assertEquals(2, method.findFreeRegister(2))
    }

    @Test
    fun `every 2addr opcode is a read-modify-write opcode`() {
        Opcode.entries.filter { it.name.endsWith("/2addr") }.forEach { opcode ->
            assertTrue(opcode in FreeRegisterProvider.readModifyWriteOpcodes, "Missing: $opcode")
        }
    }

    @Test
    fun `finds the register written by a compare`() {
        val method = method(
            registers = 5,
            returnType = "I",
            body = """
                const-wide v0, 0x1
                const-wide v2, 0x2
                cmp-long v4, v0, v2
                return v4
            """
        )

        assertEquals(4, method.findFreeRegister(2))
    }

    @Test
    fun `write opcodes match the opcodes dexlib2 declares as setting a register`() {
        // check-cast writes back the same object it reads, so it never frees a register.
        val notWriteOnly = setOf(Opcode.CHECK_CAST)

        Opcode.entries.filter { !it.odexOnly() && it !in notWriteOnly }.forEach { opcode ->
            assertEquals(
                opcode.setsRegister(),
                opcode in FreeRegisterProvider.writeOpcodes,
                "Mismatch: $opcode"
            )
        }
    }

    @Test
    fun `does not use the upper register of a wide value that is read later`() {
        val method = method(
            registers = 3,
            returnType = "I",
            body = """
                const-wide v0, 0x1
                sput-wide v0, LTest;->wide:J
                const/4 v1, 0x0
                return v1
            """
        )

        assertEquals(2, method.findFreeRegister(1))
    }

    @Test
    fun `only the wide operands of an instruction use a register pair`() {
        // The shift amount v2 is an int, so v3 is not read.
        val method = method(
            registers = 4,
            returnType = "J",
            body = """
                const/4 v2, 0x1
                const-wide v0, 0x5
                shl-long v0, v0, v2
                return-wide v0
            """
        )

        assertEquals(3, method.findFreeRegister(2))
    }

    @Test
    fun `a wide write frees both registers of the pair`() {
        val method = method(
            registers = 2,
            body = """
                nop
                const-wide v0, 0x1
                sput-wide v0, LTest;->wide:J
                return-void
            """
        )

        val provider = method.getFreeRegisterProvider(1, 2)
        assertEquals(listOf(0, 1), listOf(provider.getFreeRegister(), provider.getFreeRegister()))
    }

    @Test
    fun `every opcode with a wide operand is classified`() {
        Opcode.entries.filter {
            !it.odexOnly() && listOf("wide", "long", "double").any { type -> type in it.name }
        }.forEach { opcode ->
            assertTrue(
                opcode.setsWideRegister() ||
                        opcode in FreeRegisterProvider.wideFirstRegisterReadOpcodes ||
                        opcode in FreeRegisterProvider.wideSecondRegisterOpcodes,
                "Not classified: $opcode"
            )
        }
    }

    @Test
    fun `follows a branch past a payload in the middle of the method`() {
        val method = method(
            registers = 2,
            returnType = "I",
            body = """
                const/4 v0, 0x2
                new-array v0, v0, [I
                fill-array-data v0, :data
                goto :after
                :data
                .array-data 4
                    0x1
                    0x2
                .end array-data
                :after
                sput-object v0, LTest;->array:[I
                const/4 v1, 0x0
                return v1
            """
        )
        val gotoIndex = method.implementation!!.instructions.indexOfFirst { it.opcode == Opcode.GOTO }

        assertEquals(1, method.findFreeRegister(gotoIndex))
    }

    @Test
    fun `reuses the complete result when two paths join at a branch`() {
        // Both paths from index 1 reach the second if-eqz. The first visit must
        // remember the registers found after that branch, not only the ones before it.
        val method = method(
            registers = 2,
            body = """
                const/4 v0, 0x0
                if-eqz v0, :a
                goto :join
                :a
                goto :join
                :join
                if-eqz v0, :b
                const/4 v1, 0x1
                return-void
                :b
                const/4 v1, 0x2
                return-void
            """
        )

        assertEquals(1, method.findFreeRegister(1))
    }

    @Test
    fun `follows every path of a packed switch including no match`() {
        // v0 is read when no case matches, so only v1 is free at the switch.
        val method = method(
            registers = 3,
            parameters = "I",
            returnType = "I",
            body = """
                const/4 v0, 0x5
                packed-switch p0, :table
                return v0
                :case0
                const/4 v0, 0x1
                return v0
                :case1
                const/4 v0, 0x2
                return v0
                :table
                .packed-switch 0x0
                    :case0
                    :case1
                .end packed-switch
            """
        )

        assertEquals(1, method.findFreeRegister(1))
        assertEquals(1, method.getFreeRegisterProvider(1, 1).availableCount())
    }

    @Test
    fun `follows every case of a sparse switch`() {
        // v0 is read by the second case, so only v1 is free at the switch.
        val method = method(
            registers = 3,
            parameters = "I",
            returnType = "I",
            body = """
                const/4 v0, 0x5
                sparse-switch p0, :table
                const/4 v1, 0x0
                const/4 v0, 0x0
                add-int v0, v0, v1
                return v0
                :case_a
                const/4 v1, 0x1
                return v1
                :case_b
                const/4 v1, 0x2
                add-int/2addr v0, v1
                return v0
                :table
                .sparse-switch
                    0x10 -> :case_a
                    0x20 -> :case_b
                .end sparse-switch
            """
        )

        assertEquals(1, method.findFreeRegister(1))
        assertEquals(1, method.getFreeRegisterProvider(1, 1).availableCount())
    }

    @Test
    fun `findFreeRegister reflects instructions added after an earlier search`() {
        val method = method(
            registers = 3,
            returnType = "I",
            body = """
                const/4 v0, 0x1
                const/4 v1, 0x2
                return v0
            """
        )

        assertEquals(1, method.findFreeRegister(1))

        // Reading v1 before it is written makes it live at index 1, so it is no longer free there.
        method.addInstructions(1, "move v0, v1")

        assertEquals(0, method.findFreeRegister(1))
    }

    @Test
    fun `temporary registers reflect instructions added after an earlier search`() {
        val method = method(
            registers = 3,
            returnType = "I",
            body = """
                const/4 v0, 0x1
                return v0
            """
        )

        assertEquals(1, method.findFreeRegister(1))

        // Reading v1 makes it live at index 1, so t0 can only use v2.
        method.addInstructions(1, "add-int/2addr v0, v1")
        method.addInstructions(1, "const/4 t0, 0x2\nadd-int/2addr v0, t0")

        assertEquals(listOf(2), method.instructions[1].registersUsed)
    }

    @Test
    fun `register liveness is reused until the instructions or catch blocks change`() {
        val method = method(
            registers = 2,
            body = """
                invoke-static { }, LTest;->run()V
                return-void
                return-void
            """
        )

        val liveness = method.registerLiveness
        method.findFreeRegister(1)
        assertSame(liveness, method.registerLiveness)

        method.addInstructions(0, "nop")
        val afterInstructions = method.registerLiveness
        assertNotSame(liveness, afterInstructions)

        val implementation = method.implementation!!
        implementation.addCatch(
            implementation.newLabelForIndex(1),
            implementation.newLabelForIndex(2),
            implementation.newLabelForIndex(3)
        )
        assertNotSame(afterInstructions, method.registerLiveness)
    }

    @Test
    fun `findFreeRegister reflects catch handlers added after an earlier search`() {
        val method = method(
            registers = 3,
            returnType = "I",
            body = """
                const/4 v0, 0x1
                invoke-static { }, LTest;->run()V
                return v0
                move v0, v1
                return v0
            """
        )

        assertEquals(1, method.findFreeRegister(2))

        val implementation = method.implementation!!
        implementation.addCatch(
            implementation.newLabelForIndex(1),
            implementation.newLabelForIndex(2),
            implementation.newLabelForIndex(3)
        )

        // The handler reads v1, so code inserted inside the try block can no longer overwrite it.
        assertEquals(2, method.findFreeRegister(2))
    }

    @Test
    fun `finds a free register past thousands of conditional branches`() {
        // Real methods have over a thousand branches in a row. This many would overflow
        // the thread stack if each branch was searched with a recursive call.
        val method = method(
            registers = 3,
            returnType = "I",
            body = "const/4 v0, 0x1\n" + "if-eqz v0, :end\n".repeat(10_000) + ":end\nreturn v0\n"
        )

        assertEquals(1, method.findFreeRegister(1))
    }

    @Test
    fun `finds a free register past thousands of gotos`() {
        val body = "const/4 v0, 0x1\n" + (1..10_000).joinToString("") { "goto :l$it\n:l$it\n" } + "return v0\n"
        val method = method(
            registers = 3,
            returnType = "I",
            body = body
        )

        assertEquals(1, method.findFreeRegister(1))
    }

    @Test
    fun `search continues at the branch target after a goto`() {
        val method = method(
            registers = 4,
            returnType = "J",
            body = """
                nop
                goto :a
                :a
                const-wide v1, 0x1
                return-wide v1
            """
        )

        // The wide write at the target is found first, ahead of numeric order.
        assertEquals(1, method.findFreeRegister(1))
        assertEquals(listOf(1, 0, 2, 3), method.freeRegistersInOrder(1))
    }

    @Test
    fun `switch cases are searched in target order`() {
        val method = method(
            registers = 6,
            parameters = "I",
            returnType = "I",
            body = """
                const/4 v0, 0x5
                packed-switch p0, :t
                return v0
                :c0
                const/4 v2, 0x1
                const/4 v1, 0x2
                return v2
                :c1
                const/4 v1, 0x3
                const/4 v3, 0x4
                const/4 v2, 0x5
                return v1
                :c2
                const/4 v2, 0x6
                return v2
                :t
                .packed-switch 0x0
                    :c0
                    :c1
                    :c2
                .end packed-switch
            """
        )

        // Every case writes v2, and the first case writes it before v1, so v2 comes first.
        assertEquals(2, method.findFreeRegister(1))
        assertEquals(listOf(2, 1, 3, 4), method.freeRegistersInOrder(1))
    }

    @Test
    fun `a provider keeps track of the registers it provides`() {
        val provider = method(18, "nop\nreturn-void").getFreeRegisterProvider(0, 1, (1..15).toList())

        assertEquals(3, provider.availableCount())
        assertEquals((1..15).toSet(), provider.getUsedAndUnAvailableRegisters().toSet())

        assertEquals(0, provider.getFreeRegister4Bit())
        // The registers that are left do not fit in 4 bits, and stay available.
        assertFailsWith<IllegalStateException> { provider.getFreeRegister4Bit() }
        assertEquals(2, provider.availableCount())
        assertEquals(listOf(0), provider.getAllocatedFreeRegisters())

        assertEquals(16, provider.getFreeRegister())
        assertEquals(17, provider.getFreeRegister())
        assertEquals(listOf(0, 16, 17), provider.getAllocatedFreeRegisters())
        assertEquals((0..17).toSet(), provider.getUsedAndUnAvailableRegisters().toSet())
        assertFailsWith<IllegalStateException> { provider.getFreeRegister() }
        assertFailsWith<IllegalStateException> { provider.getFreeRegister4Bit() }
    }

    @Test
    fun `at index 0 every local register is free, lowest first`() {
        val method = method(
            registers = 4,
            parameters = "I",
            body = """
                const/4 v2, 0x1
                invoke-static { v2, p0 }, LTest;->use(II)V
                const/4 v0, 0x0
                return-void
            """
        )

        // No search is needed at index 0, so the local registers come lowest first, although v2 is written first.
        assertEquals(0, method.findFreeRegister(0))
        assertEquals(listOf(0, 1, 2), method.freeRegistersInOrder(0))
        assertEquals(listOf(1, 2), method.getFreeRegisterProvider(0, 1, 0).let { provider ->
            buildList { while (provider.hasFreeRegisters()) add(provider.getFreeRegister()) }
        })
    }

    @Test
    fun `at index 0 a local register an exception handler reads is free`() {
        val method = method(
            registers = 3,
            parameters = "I",
            body = """
                :try_start
                const/4 v0, 0x1
                invoke-static { }, LTest;->run()V
                :try_end
                .catch Ljava/lang/Exception; {:try_start .. :try_end} :handler
                return-void
                :handler
                invoke-static { v0 }, LTest;->use(I)V
                return-void
            """
        )

        // Code added at index 0 that throws reaches the handler before v0 is written,
        // so not using v0 would not make it valid.
        assertEquals(listOf(0, 1), method.freeRegistersInOrder(0))
    }

    @Test
    fun `at index 0 free parameter registers are also used if there are too few local registers`() {
        val method = method(
            registers = 3,
            parameters = "II",
            returnType = "I",
            body = """
                return p0
            """
        )

        // v0 is the only local register. p1 (v2) is not read, so it is free.
        val provider = method.getFreeRegisterProvider(0, 2)
        assertEquals(listOf(0, 2), listOf(provider.getFreeRegister(), provider.getFreeRegister()))
    }
}
