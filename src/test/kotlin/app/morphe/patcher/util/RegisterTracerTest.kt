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

import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.checkCast
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import com.android.tools.smali.smali.smaliTreeWalker
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.tree.CommonTreeNodeStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class RegisterTracerTest {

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
            .field public name:Ljava/lang/String;
            .field public other:Ljava/lang/String;
            .field public next:LTest;
            .field public time:J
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

    private val use = "invoke-static { v0 }, LUse;->use(Ljava/lang/Object;)V"
    private val any = InstructionFilter { _, _ -> true }

    private fun MutableMethod.useIndex() = implementation!!.instructions.toList().indexOfFirst {
        it.getReference<MethodReference>()?.definingClass == "LUse;"
    }

    private fun MutableMethod.sources(filter: InstructionFilter = any) =
        findAllRegisterSourcesOrNull(useIndex(), 0, filter)?.map { it.index }

    @Test
    fun `if and else that both write the register`() {
        val method = method(3, """
            if-eqz p0, :else
            iget-object v0, p1, LTest;->name:Ljava/lang/String;
            goto :end
            :else
            iget-object v0, p1, LTest;->other:Ljava/lang/String;
            :end
            $use
            return-void
        """, "ZLTest;")
        assertEquals(listOf(1, 3), method.sources()?.sorted())
        assertEquals(listOf("other"), method.findAllRegisterSources(4, 0, fieldAccess(name = "other")).map { it.fieldReference.name })
    }

    @Test
    fun `does not return a write that is replaced before the use`() {
        val method = method(2, """
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            invoke-static { v0 }, LOther;->log(Ljava/lang/Object;)V
            invoke-static { }, LOther;->get()Ljava/lang/String;
            move-result-object v0
            $use
            return-void
        """, "LTest;")
        assertNull(method.sources(fieldAccess(opcode = Opcode.IGET_OBJECT)))
        assertEquals(listOf(2), method.sources(methodCall()))
        assertFailsWith<PatchException> { method.findRegisterSource(method.useIndex(), 0, fieldAccess()) }
    }

    @Test
    fun `source later in the method than its use in a loop`() {
        val method = method(3, """
            const-string v0, "first"
            :loop
            $use
            if-eqz p0, :end
            iget-object v0, p1, LTest;->name:Ljava/lang/String;
            goto :loop
            :end
            return-void
        """, "ZLTest;")
        assertEquals(listOf(0, 3), method.sources()?.sorted())
    }

    @Test
    fun `switch cases`() {
        val method = method(3, """
            packed-switch p0, :cases
            const-string v0, "default"
            goto :end
            :one
            const-string v0, "one"
            goto :end
            :two
            iget-object v0, p1, LTest;->name:Ljava/lang/String;
            :end
            $use
            return-void
            :cases
            .packed-switch 0x1
                :one
                :two
            .end packed-switch
        """, "ILTest;")
        assertEquals(listOf(1, 3, 5), method.sources()?.sorted())
    }

    @Test
    fun `handler sees the value before the call that throws`() {
        val method = method(2, """
            const-string v0, "before"
            :start
            invoke-static { }, LOther;->get()Ljava/lang/String;
            :end
            .catch Ljava/lang/Exception; { :start .. :end } :handler
            move-result-object v0
            return-void
            :handler
            $use
            return-void
        """, "LTest;")
        assertEquals(listOf(0), method.sources())
    }

    @Test
    fun `follows moves and casts`() {
        val method = method(4, """
            iget-object v1, p0, LTest;->next:LTest;
            move-object v2, v1
            const/4 v1, 0x0
            check-cast v2, LTest;
            move-object v0, v2
            $use
            return-void
        """, "LTest;")
        assertEquals(listOf(0), method.sources(fieldAccess(opcode = Opcode.IGET_OBJECT)))
        assertEquals(listOf(3), method.sources(checkCast("LTest;")))
        assertEquals(listOf(1, 3, 4, 5), method.findAllRegisterUses(0).map { it.index }.sorted())
    }

    @Test
    fun `wide value and range call`() {
        val method = method(8, """
            const-wide v2, 0x2b9f1a5L
            const/4 v4, 0x0
            invoke-static/range { v1 .. v4 }, LFlags;->isEnabled(Ljava/lang/Object;JZ)Z
            move-result v0
            const-wide/16 v2, 0x1
            invoke-static { v2, v3 }, LFlags;->other(J)V
            return-void
        """)
        assertEquals(listOf(2), method.findAllRegisterUses(0, filter = methodCall()).map { it.index })
        // Either register of a long finds the same literal.
        assertEquals(listOf(0), method.findAllRegisterSources(2, 2).map { it.index })
        assertEquals(listOf(0), method.findAllRegisterSources(2, 3).map { it.index })
    }

    @Test
    fun `uses of a wide parameter`() {
        val method = method(5, """
            iput-object p3, p0, LTest;->name:Ljava/lang/String;
            iput-wide p1, p0, LTest;->time:J
            return-void
        """, "LTest;JLjava/lang/String;")
        assertEquals(listOf("time"), method.findAllParameterUses(1, fieldAccess(opcode = Opcode.IPUT_WIDE)).map { it.fieldReference.name })
        assertEquals(listOf("name"), method.findAllParameterUses(2, fieldAccess(opcode = Opcode.IPUT_OBJECT)).map { it.fieldReference.name })
    }

    /** As in YouTube, where the literal of a flag is loaded again at the end of a loop. */
    private fun literalLoadedAgainAtTheEndOfALoop() = method(6, """
        const-wide/32 v2, 0x2bbd1a1
        invoke-static { v2, v3 }, LFlags;->first(J)Z
        move-result v0
        :loop
        if-eqz p0, :end
        invoke-static { v2, v3 }, LFlags;->inLoop(J)Z
        move-result v0
        const-string v2, "register is used again"
        invoke-static { v2 }, LOther;->log(Ljava/lang/Object;)V
        const-wide/32 v2, 0x2bbd1a1
        goto :loop
        :end
        return-void
    """, "Z")

    @Test
    fun `literal loaded again at the end of a loop`() {
        val method = literalLoadedAgainAtTheEndOfALoop()
        // The second literal is only used by a call that is before it.
        assertEquals(listOf(4), method.findAllRegisterUses(8, filter = methodCall()).map { it.index })
        assertEquals(listOf(1, 4), method.findAllRegisterUses(0, filter = methodCall()).map { it.index })
        assertEquals(listOf(0, 8), method.findAllRegisterSources(4, 2, literal(0x2bbd1a1)).map { it.index }.sorted())
    }

    @Test
    fun `literal only defined after the call that uses it`() {
        val method = method(4, """
            goto :init
            :call
            invoke-static { v0, v1 }, LFlags;->isEnabled(J)Z
            move-result v2
            return-void
            :init
            const-wide/32 v0, 0x2bbd1a1
            goto :call
        """)
        assertEquals(listOf(1), method.findAllRegisterUses(4, filter = methodCall()).map { it.index })
        assertEquals(listOf(4), method.findAllRegisterSources(1, 0, literal(0x2bbd1a1)).map { it.index })
    }

    @Test
    fun `single source throws if the branches read different fields`() {
        val method = method(3, """
            if-eqz p0, :else
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            goto :use
            :else
            iget-object v0, p0, LTest;->other:Ljava/lang/String;
            :use
            $use
            return-void
        """, "LTest;")
        val field = fieldAccess(opcode = Opcode.IGET_OBJECT)
        assertFailsWith<PatchException> { method.findRegisterSource(method.useIndex(), filter = field) }
        assertFailsWith<PatchException> { method.findRegisterSourceOrNull(method.useIndex(), filter = field) }
        assertEquals(setOf(1, 3), method.findAllRegisterSources(method.useIndex(), filter = field).map { it.index }.toSet())
        // A narrower filter leaves one.
        assertEquals(3, method.findRegisterSource(method.useIndex(), filter = fieldAccess(name = "other")).index)
    }

    @Test
    fun `single source of branches that read the same field`() {
        val method = method(3, """
            if-eqz p0, :else
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            goto :use
            :else
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            :use
            $use
            return-void
        """, "LTest;")
        val field = fieldAccess(opcode = Opcode.IGET_OBJECT)
        assertEquals("name", method.findRegisterSource(method.useIndex(), filter = field).fieldReference.name)
    }

    @Test
    fun `single source ignores a branch that is null`() {
        val method = method(3, """
            if-eqz p0, :else
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            goto :use
            :else
            const/4 v0, 0x0
            :use
            $use
            return-void
        """, "LTest;")
        val field = fieldAccess(opcode = Opcode.IGET_OBJECT)
        assertEquals(1, method.findRegisterSource(method.useIndex(), filter = field).index)
    }

    @Test
    fun `instructions added after a lookup are seen by the next lookup`() {
        val method = method(1, """
            const-string v0, "a"
            $use
            return-void
        """)
        assertEquals(0, method.findRegisterSource(method.useIndex()).index)
        method.addInstructions(0, "nop\nnop")
        assertEquals(2, method.findRegisterSource(method.useIndex()).index)
    }

    @Test
    fun `single use throws if several calls match`() {
        val method = method(1, """
            const-string v0, "a"
            $use
            invoke-static { v0 }, LOther;->other(Ljava/lang/Object;)V
            return-void
        """)
        assertFailsWith<PatchException> { method.findRegisterUse(0, filter = methodCall()) }
        assertEquals(2, method.findRegisterUse(0, filter = methodCall(name = "other")).index)
        assertEquals(listOf(1, 2), method.findAllRegisterUses(0, filter = methodCall()).map { it.index })
    }

    @Test
    fun `filter with a location is rejected`() {
        val method = method(1, """
            const-string v0, "a"
            $use
            return-void
        """)
        assertFailsWith<IllegalArgumentException> {
            method.findAllRegisterUses(0, filter = methodCall(location = MatchAfterImmediately()))
        }
    }

    @Test
    fun `constructor is a use of the new instance and not a source`() {
        val method = method(1, """
            new-instance v0, LTest;
            invoke-direct { v0 }, LTest;-><init>()V
            $use
            return-void
        """)
        assertEquals(null, method.findRegisterSourceOrNull(method.useIndex(), filter = methodCall(name = "<init>")))
        val instance = method.findRegisterSource(method.useIndex(), filter = opcode(Opcode.NEW_INSTANCE))
        assertEquals(1, method.findRegisterUse(instance.index, filter = methodCall(name = "<init>")).index)
    }

    @Test
    fun `value of a parameter has no source`() {
        val method = method(3, """
            move-object v0, p1
            $use
            return-void
        """, "ZLTest;")
        assertNull(method.sources(fieldAccess()))
        assertNull(method.findRegisterSourceOrNull(method.useIndex(), filter = fieldAccess()))
        val exception = assertFailsWith<PatchException> {
            method.findRegisterSource(method.useIndex(), filter = fieldAccess())
        }
        assertContains(exception.message!!, "parameter: [p1]")
        assertFailsWith<PatchException> { method.findAllRegisterSources(method.useIndex(), filter = fieldAccess()) }
    }

    @Test
    fun `only the source that is not a parameter is found`() {
        val method = method(1, """
            if-nez p0, :use
            const/4 p0, 0x0
            :use
            $use
            return-void
        """, "LTest;")
        assertEquals(listOf(1), method.sources())
    }

    @Test
    fun `same constant and same call in two branches are one value`() {
        val method = method(3, """
            if-eqz p0, :else
            const/4 v0, 0x1
            invoke-static { }, LOther;->get()Ljava/lang/String;
            move-result-object v1
            goto :use
            :else
            const/16 v0, 0x1
            invoke-static/range { }, LOther;->get()Ljava/lang/String;
            move-result-object v1
            :use
            $use
            invoke-static { v1 }, LOther;->log(Ljava/lang/Object;)V
            return-void
        """, "Z")
        assertEquals(1L, method.findRegisterSource(method.useIndex()).getInstruction<WideLiteralInstruction>().wideLiteral)
        assertEquals("get", method.findRegisterSource(method.useIndex() + 1, filter = methodCall()).methodReference.name)
    }

    @Test
    fun `constant and arithmetic with the same literal are different`() {
        val method = method(2, """
            if-eqz p0, :else
            const/4 v0, 0x1
            goto :use
            :else
            add-int/lit8 v0, p0, 0x1
            :use
            $use
            return-void
        """, "I")
        assertFailsWith<PatchException> { method.findRegisterSource(method.useIndex()) }
    }

    @Test
    fun `register that cannot be left out`() {
        val method = method(3, """
            invoke-static { v0, v1 }, LOther;->log(Ljava/lang/Object;Ljava/lang/Object;)V
            return-void
        """)
        assertFailsWith<IllegalArgumentException> { method.findAllRegisterSources(0) }
        assertFailsWith<IllegalArgumentException> { method.findAllRegisterUses(1) }
        // The call has no result that is used.
        assertNull(method.findAllRegisterUsesOrNull(0))
        assertFailsWith<PatchException> { method.findAllRegisterUses(0) }
    }

    @Test
    fun `later uses of a register that is only read`() {
        val method = method(2, """
            iget-object v0, p0, LTest;->name:Ljava/lang/String;
            $use
            iget-object v0, p0, LTest;->other:Ljava/lang/String;
            invoke-static { p0 }, LOther;->log(Ljava/lang/Object;)V
            return-void
        """, "LTest;")
        assertEquals(listOf(2, 3), method.findAllRegisterUses(0, method.p0Register).map { it.index })
    }

    @Test
    fun `value written in place ends its uses`() {
        val method = method(2, """
            const/4 v0, 0x1
            const/4 v1, 0x2
            add-int/2addr v0, v1
            return v0
        """, returnType = "I")
        assertEquals(listOf(2), method.findAllRegisterUses(0).map { it.index })
        assertEquals(listOf(3), method.findAllRegisterUses(2).map { it.index })
        assertEquals(listOf(2), method.findAllRegisterSources(3).map { it.index })
    }

    @Test
    fun `reading a method does not make its mutable implementation`() {
        val source = ImmutableMethod.of(method(2, """
            const-string v0, "a"
            $use
            return-void
        """, "LTest;"))
        val method = source.toMutable()
        assertEquals(0, method.findRegisterSource(1).index)
        assertEquals(1, method.findRegisterUse(0).index)
        assertNull(method.findAllParameterUsesOrNull(0))
        assertFailsWith<PatchException> { method.findAllParameterUses(0) }
        assertFalse(method.isImplementationCreated)
    }
}
