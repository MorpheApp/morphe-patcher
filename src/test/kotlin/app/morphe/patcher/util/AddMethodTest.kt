/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AddMethodTest {

    private fun targetClass() = MutableClass(
        ImmutableClassDef(
            "Lapp/Target;",
            AccessFlags.PUBLIC.value,
            "Ljava/lang/Object;",
            null,
            null,
            null,
            null,
            null
        )
    )

    @Test
    fun `defaults add a public void method without parameters`() {
        val target = targetClass()

        val method = target.addMethod("patch_stop", smali = "return-void")

        assertEquals("patch_stop", method.name)
        assertEquals("Lapp/Target;", method.definingClass)
        assertTrue(method.parameterTypes.isEmpty())
        assertEquals("V", method.returnType)
        assertEquals(AccessFlags.PUBLIC.value, method.accessFlags)
        // Only p0.
        assertEquals(1, method.implementation!!.registerCount)
        assertSame(method, target.methods.single())
    }

    @Test
    fun `registers of a method include the receiver and wide parameters`() {
        val target = targetClass()

        val method = target.addMethod(
            name = "patch_seek",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
            returnType = "Z",
            parameters = listOf("J", "Ljava/lang/Object;"),
            smali = """
                if-eqz p3, :no_source
                const/4 v0, 0x1
                return v0
                :no_source
                const/4 v0, 0x0
                return v0
            """
        )

        assertEquals(listOf("J", "Ljava/lang/Object;"), method.parameterTypes.map { it.toString() })
        assertEquals("Z", method.returnType)
        assertEquals(AccessFlags.PRIVATE.value or AccessFlags.FINAL.value, method.accessFlags)
        // v0, a spare register for a wide value, then p0, wide p1 and p3.
        assertEquals(6, method.implementation!!.registerCount)
        val branch = method.instructions.first() as OneRegisterInstruction
        assertEquals(Opcode.IF_EQZ, branch.opcode)
        assertEquals(5, branch.registerA)
    }

    @Test
    fun `static method has no receiver register`() {
        val target = targetClass()

        val method = target.addMethod(
            name = "patch_filter",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            returnType = "Ljava/util/List;",
            parameters = listOf("Ljava/util/List;"),
            smali = """
                move-object v0, p0
                return-object v0
            """
        )

        assertEquals(AccessFlags.PRIVATE.value or AccessFlags.STATIC.value, method.accessFlags)
        // v0, a spare register, then p0.
        assertEquals(3, method.implementation!!.registerCount)
        val move = method.instructions.first() as TwoRegisterInstruction
        assertEquals(0, move.registerA)
        assertEquals(2, move.registerB)
    }

    @Test
    fun `adding the same method twice fails`() {
        val target = targetClass()

        target.addMethod("patch_set", parameters = listOf("I"), smali = "return-void")
        assertFailsWith<PatchException> {
            target.addMethod("patch_set", returnType = "Z", parameters = listOf("I"), smali = "return-void")
        }

        // An overload with other parameters can be added.
        target.addMethod("patch_set", parameters = listOf("J"), smali = "return-void")
        assertEquals(2, target.methods.size)
    }

    @Test
    fun `invalid smali fails and adds nothing`() {
        val target = targetClass()

        assertFailsWith<PatchException> {
            target.addMethod("patch_stop", smali = "not-an-instruction v0")
        }
        assertTrue(target.methods.isEmpty())
    }
}
