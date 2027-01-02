@file:Suppress("DEPRECATION_ERROR")

package app.morphe.patcher.util.smali

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.newLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import java.util.*
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

internal object InlineSmaliCompilerTest {
    @Test
    fun `outputs valid instruction`() {
        val want = BuilderInstruction21c(Opcode.CONST_STRING, 0, ImmutableStringReference("Test")) as BuilderInstruction
        val have = "const-string v0, \"Test\"".toInstruction()

        assertInstructionsEqual(want, have)
    }

    @Test
    fun `compiles instructions added in newer Android versions`() {
        val proto = "(I)V"
        mapOf(
            Opcode.INVOKE_POLYMORPHIC to
                    "invoke-polymorphic { v0, v1 }, " +
                    "Ljava/lang/invoke/MethodHandle;->invoke([Ljava/lang/Object;)Ljava/lang/Object;, $proto",
            Opcode.INVOKE_POLYMORPHIC_RANGE to
                    "invoke-polymorphic/range { v0 .. v1 }, " +
                    "Ljava/lang/invoke/MethodHandle;->invoke([Ljava/lang/Object;)Ljava/lang/Object;, $proto",
            Opcode.INVOKE_CUSTOM to
                    "invoke-custom { v0 }, call_site_0(\"name\", $proto)@LFoo;->bootstrap(" +
                    "Ljava/lang/invoke/MethodHandles\$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;" +
                    ")Ljava/lang/invoke/CallSite;",
            Opcode.CONST_METHOD_HANDLE to "const-method-handle v0, invoke-static@LFoo;->a(I)V",
            Opcode.CONST_METHOD_TYPE to "const-method-type v0, $proto"
        ).forEach { (opcode, smali) ->
            assertEquals(opcode, smali.toInstruction().opcode)
        }
    }

    @Test
    fun `syntax errors name what is wrong`() {
        fun messageOf(smali: String) = assertFailsWith<IllegalStateException> { smali.toInstruction() }.message!!

        // An error of the parser, and one of the lexer.
        val missingRegister = messageOf("const/4 v0")
        assertContains(missingRegister, "Encountered 1 parser syntax errors and 0 lexer syntax errors!")
        assertContains(missingRegister, "expecting COMMA")
        assertContains(missingRegister, "const/4 v0")

        val invalidString = messageOf("const-string v0, \"text")
        assertContains(invalidString, "1 lexer syntax errors!")
        assertContains(invalidString, "Unterminated string literal")
        assertContains(invalidString, "const-string v0, \"text")
    }

    @Test
    fun `supports branching with own branches`() {
        val method = createMethod()
        val instructionCount = 8
        val instructionIndex = instructionCount - 2
        val targetIndex = instructionIndex - 1

        method.addInstructions(
            0,
            arrayOfNulls<String>(instructionCount).also {
                Arrays.fill(it, "const/4 v0, 0x0")
            }.joinToString("\n")
        )
        method.addInstructions(
            targetIndex,
            """
                :test
                const/4 v0, 0x1
                if-eqz v0, :test
            """,
        )

        val instruction = method.getInstruction<BuilderInstruction21t>(instructionIndex)

        assertEquals(targetIndex, instruction.target.location.index)
    }

    @Test
    fun `supports branching to outside branches`() {
        val method = createMethod()
        val instructionIndex = 3
        val labelIndex = 1

        method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                const/4 v0, 0x0
            """,
        )

        assertEquals(labelIndex, method.newLabel(labelIndex).location.index)

        method.addInstructions(
            method.implementation!!.instructions.size,
            """
                const/4 v0, 0x1
                if-eqz v0, :test
                return-void
            """,
            ExternalLabel("test", method.getInstruction(1))
        )

        val instruction = method.getInstruction<BuilderInstruction21t>(instructionIndex)
        assertTrue(instruction.target.isPlaced, "Label was not placed")
        assertEquals(labelIndex, instruction.target.location.index)
    }

    private fun createMethod(
        name: String = "dummy",
        returnType: String = "V",
        accessFlags: Int = AccessFlags.STATIC.value,
        registerCount: Int = 1
    ) = ImmutableMethod(
        "Ldummy;",
        name,
        emptyList(), // parameters
        returnType,
        accessFlags,
        emptySet(),
        emptySet(),
        MutableMethodImplementation(registerCount)
    ).toMutable()

    private fun assertInstructionsEqual(want: BuilderInstruction, have: BuilderInstruction) {
        assertEquals(want.opcode, have.opcode)
        assertEquals(want.format, have.format)
        assertEquals(want.codeUnits, have.codeUnits)
    }
}
