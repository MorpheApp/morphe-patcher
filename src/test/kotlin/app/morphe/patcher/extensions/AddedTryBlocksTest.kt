/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.extensions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstructions
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.util.smali.assembleClass
import app.morphe.patcher.util.smali.assembleMethod
import app.morphe.patcher.util.smali.writeAndRead
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ExceptionHandler
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.writer.util.TryListBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Try blocks in smali code added to a method.
 */
internal class AddedTryBlocksTest {
    /**
     * For each instruction the exception types that are caught, in the order they are checked when the
     * method runs, with the index of the handler. This is what is written to the DEX file.
     */
    private fun MutableMethod.handlers(): List<List<Pair<String?, Int>>> {
        val instructions = instructions.toList()
        val indices = instructions.associate { it.location.codeAddress to it.location.index }
        val tryBlocks = TryListBuilder.massageTryBlocks<ExceptionHandler>(implementation!!.tryBlocks)

        return instructions.map { instruction ->
            tryBlocks.filter { block ->
                instruction.location.codeAddress in
                        block.startCodeAddress until block.startCodeAddress + block.codeUnitCount
            }.flatMap { it.exceptionHandlers }
                .map { it.exceptionType to indices.getValue(it.handlerCodeAddress) }
                // The handler of all types is always checked last.
                .sortedBy { (type) -> type == null }
        }
    }

    private val none = emptyList<Pair<String?, Int>>()

    @Test
    fun `exceptions of added code are caught`() {
        val method = assembleMethod(2, "const/4 v0, 0x0\nreturn-void")

        method.addInstructions(
            1,
            """
                :try_start
                invoke-static { }, LFoo;->a()V
                :try_end
                goto :continue
                .catch Ljava/lang/IllegalStateException; {:try_start .. :try_end} :state
                .catchall {:try_start .. :try_end} :all
                :state
                move-exception v0
                goto :continue
                :all
                move-exception v1
                :continue
            """
        )

        assertEquals(
            listOf(
                none,
                listOf("Ljava/lang/IllegalStateException;" to 3, null to 5),
                none, none, none, none, none
            ),
            method.handlers()
        )
        assertEquals(Opcode.MOVE_EXCEPTION, method.instructions[3].opcode)
        assertEquals(Opcode.MOVE_EXCEPTION, method.instructions[5].opcode)

        // A copy of the method has the same try blocks.
        assertEquals(method.handlers(), method.toMutable().handlers())
    }

    private val outerType = "Ljava/lang/RuntimeException;"
    private val innerType = "Ljava/lang/IllegalStateException;"

    /**
     * The instructions at index 1 and 2 are in a try block.
     */
    private fun methodWithTryBlock(catch: String) = assembleMethod(
        2,
        """
            const/4 v0, 0x0
            :try_start
            invoke-static { }, LFoo;->a()V
            invoke-static { }, LFoo;->b()V
            :try_end
            $catch {:try_start .. :try_end} :handler
            return-void
            :handler
            move-exception v1
            return-void
        """
    )

    /**
     * Code with 2 instructions, the first of which can throw, that is caught by the second.
     */
    private fun codeWithTryBlock(catch: String) = """
        :try_start
        invoke-static { }, LFoo;->added()V
        :try_end
        :handler
        nop
        $catch {:try_start .. :try_end} :handler
    """

    @Test
    fun `added code in a try block handles its exceptions first`() {
        val method = methodWithTryBlock(".catch $outerType")

        method.addInstructions(2, codeWithTryBlock(".catch $innerType"))

        assertEquals(
            listOf(
                none,
                listOf(outerType to 6),
                listOf(innerType to 3, outerType to 6),
                listOf(outerType to 6),
                listOf(outerType to 6),
                none, none, none
            ),
            method.handlers()
        )

        // The type is the same, so the try block of the method never handles it in the added code.
        val sameType = methodWithTryBlock(".catch $outerType")
        sameType.addInstructions(2, codeWithTryBlock(".catch $outerType"))
        assertEquals(listOf(outerType to 3), sameType.handlers()[2])
    }

    @Test
    fun `added code that catches everything is in no other try block`() {
        listOf(".catchall" to null, ".catch $outerType" to outerType).forEach { (catch, type) ->
            val method = methodWithTryBlock(catch)

            method.addInstructions(2, codeWithTryBlock(".catchall"))

            assertEquals(
                listOf(
                    none,
                    listOf(type to 6),
                    listOf(null to 3),
                    listOf(type to 6),
                    listOf(type to 6),
                    none, none, none
                ),
                method.handlers(),
                catch
            )

            // Code added to the added code, after which the outer try blocks still have the same handlers.
            method.addInstructions(3, codeWithTryBlock(".catch $innerType"))
            method.addInstructionsAtControlFlowLabel(2, codeWithTryBlock(".catch $innerType"))
            assertEquals(
                listOf(
                    none,
                    listOf(type to 10),
                    listOf(innerType to 3, null to 7),
                    listOf(null to 7),
                    listOf(null to 7),
                    listOf(innerType to 6, null to 7),
                    listOf(null to 7),
                    listOf(type to 10),
                    listOf(type to 10),
                    none, none, none
                ),
                method.handlers(),
                catch
            )
        }
    }

    @Test
    fun `new instructions with try blocks replace instructions`() {
        listOf("nop", "const/4 t0, 0x0").forEach { last ->
            val method = methodWithTryBlock(".catch $outerType")

            method.replaceInstructions(
                1,
                """
                    :try_start
                    invoke-static { }, LFoo;->replaced()V
                    :try_end
                    :handler
                    $last
                    .catch $innerType {:try_start .. :try_end} :handler
                """
            )

            assertEquals(
                listOf(none, listOf(innerType to 2, outerType to 4), listOf(outerType to 4), none, none, none),
                method.handlers(),
                last
            )
        }
    }

    @Test
    fun `external labels can be the handler and the range of a try block`() {
        val method = assembleMethod(
            2,
            """
                const/4 v0, 0x0
                invoke-static { }, LFoo;->a()V
                return-void
                invoke-static { v0 }, LFoo;->handler(I)V
                return-void
            """
        )

        // Instructions 1 and 2 are not in the added code, which is after them.
        method.addInstructions(
            3,
            """
                const/4 t0, 0x0
                :end
                .catch $innerType {:start .. :end} :handler
            """,
            ExternalLabel("start", 1),
            ExternalLabel("handler", 3)
        )

        val handler = listOf(innerType to 4)
        assertEquals(listOf(none, handler, handler, handler, none, none), method.handlers())
        // The handler reads v0, so it is not a free register.
        assertNotEquals(0, (method.instructions[3] as OneRegisterInstruction).registerA)
    }

    @Test
    fun `a try block can be added without instructions`() {
        val smali = ".catch $innerType {:start .. :end} :handler"

        listOf<MutableMethod.(Array<ExternalLabel>) -> Unit>(
            { addInstructions(0, smali, *it) },
            { addInstructionsAtControlFlowLabel(0, smali, *it) }
        ).forEach { add ->
            val method = methodWithTryBlock(".catch $outerType")

            method.add(arrayOf(ExternalLabel("start", 2), ExternalLabel("end", 3), ExternalLabel("handler", 4)))

            assertEquals(
                listOf(none, listOf(outerType to 4), listOf(innerType to 4, outerType to 4), none, none, none),
                method.handlers()
            )
        }
    }

    @Test
    fun `the try blocks of added code are written`() {
        val classDef = assembleClass(".class public LTest;\n.super Ljava/lang/Object;").toMutable()
        classDef.addMethod(
            name = "added",
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
            returnType = "I",
            smali = """
                :try_start
                invoke-static { }, LFoo;->a()I
                move-result v0
                :try_end
                return v0
                .catch $innerType {:try_start .. :try_end} :handler
                .catchall {:try_start .. :try_end} :all
                :handler
                move-exception v1
                const/4 v0, 0x1
                return v0
                :all
                move-exception v1
                throw v1
            """
        )

        val written = writeAndRead(classDef).methods.single().implementation!!

        val tryBlock = written.tryBlocks.single()
        assertEquals(0, tryBlock.startCodeAddress)
        // invoke-static is 3 code units and move-result is 1.
        assertEquals(4, tryBlock.codeUnitCount)
        assertEquals(
            listOf(innerType to 5, null to 8),
            tryBlock.exceptionHandlers.map { it.exceptionType to it.handlerCodeAddress }
        )
    }
}
