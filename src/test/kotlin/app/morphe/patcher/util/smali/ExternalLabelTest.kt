/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util.smali

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

internal class ExternalLabelTest {
    private val instruction = BuilderInstruction10x(Opcode.NOP)
    private val other = BuilderInstruction10x(Opcode.RETURN_VOID)

    @Test
    fun `labels of the same name and target are equal`() {
        assertEquals(ExternalLabel("a", instruction), ExternalLabel("a", instruction))
        assertEquals(ExternalLabel("a", instruction).hashCode(), ExternalLabel("a", instruction).hashCode())
        assertEquals(ExternalLabel("a", 1), ExternalLabel("a", 1))
        assertEquals(ExternalLabel("a", 1).hashCode(), ExternalLabel("a", 1).hashCode())

        listOf(ExternalLabel("b", 1), ExternalLabel("a", 2), ExternalLabel("a", instruction), "a").forEach {
            assertNotEquals<Any>(ExternalLabel("a", 1), it)
        }
        assertNotEquals(ExternalLabel("a", instruction), ExternalLabel("a", other))
    }

    @Test
    fun `a label can be copied`() {
        val label = ExternalLabel("a", instruction)

        assertEquals(label, label.copy())
        assertSame(other, label.copy(instruction = other).instruction)
        assertEquals(ExternalLabel("b", instruction), label.copy(name = "b"))
        // Has no instruction to copy.
        assertFailsWith<IllegalStateException> { ExternalLabel("a", 1).copy(name = "b") }
    }

    @Test
    fun `a label cannot be for an index before the first instruction`() {
        assertFailsWith<IllegalArgumentException> { ExternalLabel("a", -1) }
    }
}
