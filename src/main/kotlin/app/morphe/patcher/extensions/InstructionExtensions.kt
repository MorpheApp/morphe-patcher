/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

package app.morphe.patcher.extensions

import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.util.smali.InlineSmaliCompiler
import app.morphe.patcher.util.smali.TemporaryRegisters
import app.morphe.patcher.util.smali.UncompilableInstructionsException
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderTryBlock
import com.android.tools.smali.dexlib2.builder.Label
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.SwitchLabelElement
import com.android.tools.smali.dexlib2.builder.instruction.*
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.Instruction

object InstructionExtensions {
    /**
     * Add instructions to a method at the given index.
     *
     * @param index The index to add the instructions at.
     * @param instructions The instructions to add.
     */
    fun MutableMethodImplementation.addInstructions(
        index: Int,
        instructions: List<BuilderInstruction>
    ) = insertInstructions(index, instructions)

    /**
     * Add instructions to a method.
     * The instructions will be added at the end of the method.
     *
     * @param instructions The instructions to add.
     */
    fun MutableMethodImplementation.addInstructions(instructions: List<BuilderInstruction>) =
        instructions.forEach { addInstruction(it) }

    /**
     * Remove instructions from a method at the given index.
     *
     * @param index The index to remove the instructions at.
     * @param count The amount of instructions to remove.
     */
    fun MutableMethodImplementation.removeInstructions(
        index: Int,
        count: Int
    ) = repeat(count) {
        removeInstruction(index)
    }

    /**
     * Remove the first instructions from a method.
     *
     * @param count The amount of instructions to remove.
     */
    fun MutableMethodImplementation.removeInstructions(count: Int) = removeInstructions(0, count)

    /**
     * Replace instructions at the given index with the given instructions.
     * The amount of instructions to replace is the amount of instructions in the given list.
     *
     * Code that jumps to a replaced instruction jumps to the instruction that is now at its index.
     *
     * @param index The index to replace the instructions at.
     * @param instructions The instructions to replace the instructions with.
     */
    fun MutableMethodImplementation.replaceInstructions(
        index: Int,
        instructions: List<BuilderInstruction>
    ) {
        // The list can have some of the replaced instructions, or can be a view of the instructions.
        val replacements = instructions.toList()
        replaceWithPlaceholders(index, replacements.size)
        replacements.forEachIndexed { replacementIndex, instruction ->
            replaceInstruction(index + replacementIndex, instruction)
        }
    }

    /**
     * Replaces instructions that are about to be replaced with instructions that have no registers,
     * and that keep the labels of the replaced instructions.
     */
    private fun MutableMethodImplementation.replaceWithPlaceholders(index: Int, count: Int) = repeat(count) {
        // A nop could be removed, if it is before a payload and the payload is aligned without it.
        replaceInstruction(index + it, BuilderInstruction10x(Opcode.RETURN_VOID))
    }

    /**
     * Add an instruction to a method at the given index.
     *
     * @param index The index to add the instruction at.
     * @param instruction The instruction to add.
     */
    fun MutableMethod.addInstruction(
        index: Int,
        instruction: BuilderInstruction
    ) = implementation!!.addInstruction(index, instruction)

    /**
     * Add an instruction to a method.
     *
     * @param instruction The instructions to add.
     */
    fun MutableMethod.addInstruction(instruction: BuilderInstruction) = implementation!!.addInstruction(instruction)

    /**
     * Add an instruction to a method at the given index.
     *
     * If the registers of the instruction do not fit it, it is changed to a larger format if it has one,
     * such as `const/4` to `const/16`. Registers that must be copied fail, since that adds instructions.
     *
     * @param index The index to add the instruction at.
     * @param smaliInstructions The instruction to add.
     */
    fun MutableMethod.addInstruction(
        index: Int,
        smaliInstructions: String
    ) = implementation!!.addInstruction(index, compileInstruction(index, smaliInstructions))

    /**
     * Add an instruction to a method.
     *
     * @param smaliInstructions The instruction to add.
     */
    fun MutableMethod.addInstruction(smaliInstructions: String) =
        implementation!!.addInstruction(compileInstruction(implementation!!.instructions.size, smaliInstructions))

    /**
     * Compiles one smali instruction to add at [index]. If its registers do not fit it,
     * it is changed to a larger format, such as `const/4` to `const/16`, or to a range call.
     * Registers it can only use if they are copied to other registers fail, since that adds instructions.
     */
    private fun MutableMethod.compileInstruction(index: Int, smaliInstruction: String): BuilderInstruction =
        try {
            compile(smaliInstruction).instructions.first()
        } catch (e: UncompilableInstructionsException) {
            val prepared = TemporaryRegisters.prepare(
                this, index, smaliInstruction, fitRegisters = true, canAddInstructions = false
            ) ?: throw e
            prepared.compile(prepared.smali).instructions.first()
        }

    /**
     * Add instructions to a method at the given index.
     *
     * @param index The index to add the instructions at.
     * @param instructions The instructions to add.
     */
    fun MutableMethod.addInstructions(
        index: Int,
        instructions: List<BuilderInstruction>
    ) = implementation!!.addInstructions(index, instructions)

    /**
     * Add instructions to a method.
     *
     * @param instructions The instructions to add.
     */
    fun MutableMethod.addInstructions(instructions: List<BuilderInstruction>) = implementation!!.addInstructions(instructions)

    /**
     * Add instructions to a method at the given index.
     *
     * The instructions can declare their own labels and jump to them. To jump to an instruction
     * of the method, pass an [ExternalLabel] for it and use its name as a label in the instructions.
     *
     * The instructions can use temporary registers (t0, t1, t2, ...), which are replaced with
     * registers that are free at the index and at the instructions of the [externalLabels].
     * If not enough registers are free, registers are added to the method without adding any
     * instructions, so instruction indices stay the same. Adding registers moves the parameter
     * registers up, so register numbers of parameter registers read before this call must be
     * read again. See the patcher documentation for details.
     *
     * Registers that do not fit their instructions, such as `p1` above v15 in `invoke-static { v0, p1 }`,
     * are fit by changing the instructions: to a larger format such as `const/16` or a range call, or by
     * copying the registers to free registers below v16. This adds instructions, but never registers
     * unless the instructions use temporary registers.
     *
     * @param index The index to add the instructions at.
     * @param smaliInstructions The instructions to add.
     * @param externalLabels Labels for instructions of the method that [smaliInstructions] jumps to.
     */
    fun MutableMethod.addInstructions(
        index: Int,
        smaliInstructions: String,
        vararg externalLabels: ExternalLabel
    ) = addInstructions(index, smaliInstructions, externalLabels, atLabel = false)

    /**
     * @param atLabel If the labels of the instruction at [index] are moved to the first added instruction,
     *                so code that jumps to the instruction also runs the added instructions.
     *                The added instructions are then also in the try blocks the instruction is in.
     */
    internal fun MutableMethod.addInstructions(
        index: Int,
        smaliInstructions: String,
        externalLabels: Array<out ExternalLabel>,
        atLabel: Boolean
    ) {
        // Fails before anything is changed if there is no instruction with labels.
        if (atLabel) getInstruction(index)

        // Resolve the external label indices before any instructions are added.
        val externalLabelIndices = externalLabels.map { externalLabelIndex(it) }

        var prepared = TemporaryRegisters.prepare(
            this, index, smaliInstructions, externalLabelIndices, asOriginalInstruction = atLabel
        )

        // Add the end instruction and a dummy instruction for each external label.
        fun nopSmali(smali: String) =
            StringBuilder(smali).append(END_INSTRUCTION_SMALI).also { builder ->
                externalLabels.forEach { label ->
                    builder.append("\n:${label.name}\nnop")
                }
            }.toString()

        // Compile the instructions with the dummy labels
        val compiled = prepared?.let { it.compile(nopSmali(it.smali)) } ?: try {
            compile(nopSmali(smaliInstructions))
        } catch (e: UncompilableInstructionsException) {
            // Registers that do not fit their instructions are changed the same as in code with temporary registers.
            prepared = TemporaryRegisters.prepare(
                this, index, smaliInstructions, externalLabelIndices, fitRegisters = true,
                asOriginalInstruction = atLabel
            ) ?: throw e
            prepared.compile(nopSmali(prepared.smali))
        }

        // Nothing can fail after this, so a failure leaves the method unchanged.
        prepared?.addRegisters(this)
        addCompiled(index, compiled, externalLabelIndices, atLabel)
    }

    /**
     * Compiles smali instructions for this method.
     *
     * @throws UncompilableInstructionsException If the registers must be fit to the instructions before.
     */
    private fun MutableMethod.compile(smaliInstructions: String) =
        InlineSmaliCompiler.compileFittingMethod(smaliInstructions, this)

    /**
     * Compiled after the smali instructions, so a label after the last instruction is on an instruction.
     * A label on it points to the instruction after the added instructions. It is not added to the method.
     */
    private const val END_INSTRUCTION_SMALI = "\nnop"

    /**
     * Add compiled smali instructions and their try blocks to a method,
     * and point their labels to instructions of the method.
     *
     * @param index The index to add the instructions at.
     * @param compiled The compiled instructions, followed by the instruction of [END_INSTRUCTION_SMALI]
     *                 and a dummy instruction for each of the [externalLabelIndices].
     * @param externalLabelIndices The indices of the instructions of the method the dummy instructions are for.
     * @param atLabel If the labels of the instruction at [index] are moved to the first added instruction.
     */
    private fun MutableMethod.addCompiled(
        index: Int,
        compiled: MutableMethodImplementation,
        externalLabelIndices: List<Int>,
        atLabel: Boolean
    ) {
        val addedCount = compiled.instructions.size - externalLabelIndices.size - 1
        val addedInstructions = compiled.instructions.subList(0, addedCount).toList()

        implementation!!.apply {
            if (atLabel && addedInstructions.isNotEmpty()) {
                // Labels are kept by the location of an instruction. The first added instruction takes the
                // location of the instruction at the index, which is added again after the added instructions.
                val original = newLabelForIndex(index).location.instruction as BuilderInstruction
                replaceInstruction(index, addedInstructions.first())
                addInstructions(index + 1, addedInstructions.drop(1) + original)
            } else {
                addInstructions(index, addedInstructions)
            }
        }
        useMethodLabels(index, addedInstructions, compiled.tryBlocks, externalLabelIndices)
    }

    /**
     * Points the labels of compiled smali instructions, which were just added to the method,
     * to instructions of the method, and adds their try blocks.
     *
     * @param index The index the instructions were added at.
     * @param addedInstructions The instructions that were added.
     * @param tryBlocks The try blocks of the instructions.
     * @param externalLabelIndices See [addCompiled].
     */
    private fun MutableMethod.useMethodLabels(
        index: Int,
        addedInstructions: List<BuilderInstruction>,
        tryBlocks: List<BuilderTryBlock>,
        externalLabelIndices: List<Int>
    ) {
        val addedCount = addedInstructions.size

        implementation!!.apply {
            // Creates a label for the instruction of the method that a compiled label points to.
            fun methodLabel(compiledLabel: Label): Label {
                val labelIndex = compiledLabel.location.index

                // The label points to one of the added instructions, or to the end instruction after them,
                // which is at the index of the instruction after the added instructions.
                if (labelIndex <= addedCount) return newLabelForIndex(index + labelIndex)

                // The label points to the dummy instruction of an external label. The dummy
                // instructions are in the same order as the external labels.
                val targetIndex = externalLabelIndices[labelIndex - addedCount - 1]

                // Instructions at or after the insertion index were moved by the added instructions.
                return newLabelForIndex(if (targetIndex >= index) targetIndex + addedCount else targetIndex)
            }

            // The instructions of the method must not be read before all labels are replaced. Reading them adds
            // or removes the nop that aligns a payload, and then the instructions after it have other indices.
            addedInstructions.forEachIndexed { addedIndex, instruction ->
                val withMethodLabels = when (instruction) {
                    is BuilderOffsetInstruction -> instruction.withTarget(methodLabel(instruction.target))

                    is BuilderPackedSwitchPayload -> BuilderPackedSwitchPayload(
                        // The keys are consecutive numbers. A switch without cases has no first key.
                        instruction.switchElements.firstOrNull()?.key ?: 0,
                        instruction.switchElements.map { methodLabel(it.target) }
                    )

                    is BuilderSparseSwitchPayload -> BuilderSparseSwitchPayload(
                        instruction.switchElements.map { SwitchLabelElement(it.key, methodLabel(it.target)) }
                    )

                    else -> return@forEachIndexed
                }
                replaceInstruction(index + addedIndex, withMethodLabels)
            }

            addInnerTryBlocks(tryBlocks.map { tryBlock ->
                BuilderTryBlock(
                    methodLabel(tryBlock.start),
                    methodLabel(tryBlock.end),
                    tryBlock.exceptionHandler.exceptionTypeReference,
                    methodLabel(tryBlock.exceptionHandler.handler)
                )
            })
        }
    }

    /**
     * @return The same instruction, but with the label [target].
     */
    private fun BuilderOffsetInstruction.withTarget(target: Label): BuilderOffsetInstruction = when (this) {
        is BuilderInstruction10t -> BuilderInstruction10t(opcode, target)
        is BuilderInstruction20t -> BuilderInstruction20t(opcode, target)
        is BuilderInstruction21t -> BuilderInstruction21t(opcode, registerA, target)
        is BuilderInstruction22t -> BuilderInstruction22t(opcode, registerA, registerB, target)
        is BuilderInstruction30t -> BuilderInstruction30t(opcode, target)
        is BuilderInstruction31t -> BuilderInstruction31t(opcode, registerA, target)
        else -> throw IllegalStateException("Unknown offset instruction: $opcode")
    }

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun MutableMethod.addInstructions(
        index: Int,
        smaliInstructions: String
    ) = addInstructions(index, smaliInstructions, *emptyArray<ExternalLabel>())

    /**
     * Add instructions to a method.
     *
     * @param smaliInstructions The instructions to add.
     */
    @Deprecated("Use addInstructions(int, String)", level = DeprecationLevel.HIDDEN)
    fun MutableMethod.addInstructions(smaliInstructions: String) =
        addInstructions(implementation!!.instructions.size, smaliInstructions, *emptyArray<ExternalLabel>())

    /**
     * Add instructions to a method at the given index.
     *
     * @param index The index to add the instructions at.
     * @param smaliInstructions The instructions to add.
     * @param externalLabels Labels for instructions of the method that [smaliInstructions] jumps to.
     */
    @Deprecated(
        "addInstructions() now supports labels",
        ReplaceWith(
            "addInstructions(index, smaliInstructions, *externalLabels)",
            "app.morphe.patcher.extensions.InstructionExtensions.addInstructions"
        )
    )
    fun MutableMethod.addInstructionsWithLabels(
        index: Int,
        smaliInstructions: String,
        vararg externalLabels: ExternalLabel
    ) = addInstructions(index, smaliInstructions, *externalLabels)

    /**
     * Get the index of the instruction an [ExternalLabel] is for.
     * Must be called before any instructions are added for the label.
     */
    internal fun MutableMethod.externalLabelIndex(label: ExternalLabel): Int {
        val instructions = implementation!!.instructions

        val index = when (val instruction = label.instruction) {
            null -> label.targetIndex
            else -> instructions.indexOf(instruction).takeIf { it >= 0 }
                // Instructions from a match of a method that was not yet changed
                // are the instructions of the source method, which have the same indices.
                ?: if (instructionsChangeStamp == 0L) {
                    sourceMethod.implementation?.instructions?.indexOfFirst { it === instruction } ?: -1
                } else {
                    -1
                }
        }

        if (index !in instructions.indices) {
            throw PatchException(
                "External label instruction not found in method implementation: $label. " +
                    "Make sure it's an instruction from the mutable method implementation, " +
                    "or use an instruction index or instruction match instead."
            )
        }

        return index
    }

    /**
     * Remove an instruction at the given index.
     *
     * @param index The index to remove the instruction at.
     */
    fun MutableMethod.removeInstruction(index: Int) = implementation!!.removeInstruction(index)

    /**
     * Remove instructions at the given index.
     *
     * @param index The index to remove the instructions at.
     * @param count The amount of instructions to remove.
     */
    fun MutableMethod.removeInstructions(
        index: Int,
        count: Int
    ) = implementation!!.removeInstructions(index, count)

    /**
     * Remove instructions at the given index.
     *
     * @param count The amount of instructions to remove.
     */
    fun MutableMethod.removeInstructions(count: Int) = implementation!!.removeInstructions(count)

    /**
     * Replace an instruction at the given index.
     *
     * @param index The index to replace the instruction at.
     * @param instruction The instruction to replace the instruction with.
     */
    fun MutableMethod.replaceInstruction(
        index: Int,
        instruction: BuilderInstruction
    ) = implementation!!.replaceInstruction(index, instruction)

    /**
     * Replace an instruction at the given index.
     *
     * @param index The index to replace the instruction at.
     * @param smaliInstruction The smali instruction to replace the instruction with.
     */
    fun MutableMethod.replaceInstruction(
        index: Int,
        smaliInstruction: String
    ) = implementation!!.replaceInstruction(index, compileInstruction(index, smaliInstruction))

    /**
     * Replace instructions at the given index.
     *
     * Code that jumps to a replaced instruction jumps to the instruction that is now at its index.
     *
     * @param index The index to replace the instructions at.
     * @param instructions The instructions to replace the instructions with.
     */
    fun MutableMethod.replaceInstructions(
        index: Int,
        instructions: List<BuilderInstruction>
    ) = implementation!!.replaceInstructions(index, instructions)

    /**
     * Replace instructions at the given index.
     *
     * As many instructions are replaced as [smaliInstructions] has. The instructions can declare
     * their own labels and jump to them, and can use temporary registers (t0, t1, t2, ...)
     * the same as [addInstructions]. Registers that only the replaced instructions read are free.
     * Registers that do not fit their instructions are fit the same as with [addInstructions].
     * Instructions the patcher adds for registers, such as moves to call a method with
     * a range call, do not replace more instructions, so the instructions after them move by as many.
     *
     * Code that jumps to a replaced instruction jumps to the instruction that replaces it.
     * The new instructions stay in the try blocks of the replaced instructions.
     *
     * @param index The index to replace the instructions at.
     * @param smaliInstructions The smali instructions to replace the instructions with.
     */
    fun MutableMethod.replaceInstructions(
        index: Int,
        smaliInstructions: String
    ) {
        if (TemporaryRegisters.contains(smaliInstructions)) {
            replacePreparedInstructions(index, smaliInstructions, fitRegisters = false)
            return
        }

        val compiled = try {
            compile(smaliInstructions + END_INSTRUCTION_SMALI)
        } catch (e: UncompilableInstructionsException) {
            // Registers that do not fit their instructions are changed the same as in code with temporary registers.
            if (replacePreparedInstructions(index, smaliInstructions, fitRegisters = true)) return
            throw e
        }
        replaceWithCompiled(index, compiled, (0 until compiled.instructions.size - 1).toList())
    }

    /**
     * Replaces instructions with [smaliInstructions] after choosing its temporary registers,
     * or, with [fitRegisters], changing it so its registers fit their instructions.
     *
     * @return False if [TemporaryRegisters.prepare] had nothing to change, and the method was not changed.
     */
    private fun MutableMethod.replacePreparedInstructions(
        index: Int,
        smaliInstructions: String,
        fitRegisters: Boolean
    ): Boolean {
        val count = TemporaryRegisters.instructionCount(smaliInstructions)

        // Choose the registers on a copy without the replaced instructions, so the registers
        // only they read are free, and this method is not changed if anything fails.
        val withoutReplaced = toMutable()
        // The new instructions are in the same try blocks as the replaced instructions,
        // so the registers that the exception handlers of the try blocks read are not free.
        val handlers = withoutReplaced.implementation!!.tryBlocks
            .filter { it.start.location.index < index + count && it.end.location.index > index }
            .map { it.exceptionHandler.handler }
        withoutReplaced.removeInstructions(index, count)

        val prepared = TemporaryRegisters.prepare(
            withoutReplaced, index, smaliInstructions, handlers.map { it.location.index }, fitRegisters
        ) ?: return false
        val compiled = prepared.compile(prepared.smali + END_INSTRUCTION_SMALI)

        // The registers of the replaced instructions may not fit after registers are added.
        implementation!!.replaceWithPlaceholders(index, count)
        prepared.addRegisters(this)
        replaceWithCompiled(index, compiled, prepared.instructionStarts)
        return true
    }

    /**
     * Replaces instructions of a method with compiled smali instructions and their try blocks,
     * and points the labels of the smali instructions to instructions of the method.
     *
     * @param index The index of the first instruction to replace.
     * @param compiled The compiled instructions, followed by the instruction of [END_INSTRUCTION_SMALI].
     * @param starts For each replaced instruction, the index in [compiled] of the first of the
     *               instructions it is replaced with, which code that jumps to the replaced instruction jumps to.
     */
    private fun MutableMethod.replaceWithCompiled(
        index: Int,
        compiled: MutableMethodImplementation,
        starts: List<Int>
    ) {
        val instructions = compiled.instructions.dropLast(1)
        implementation!!.apply {
            starts.forEachIndexed { replacedIndex, start ->
                val end = starts.getOrElse(replacedIndex + 1) { instructions.size }
                replaceInstruction(index + start, instructions[start])
                addInstructions(index + start + 1, instructions.subList(start + 1, end))
            }
        }
        useMethodLabels(index, instructions, compiled.tryBlocks, emptyList())
    }

    /**
     * Get an instruction at the given index.
     *
     * @param index The index to get the instruction at.
     * @return The instruction.
     */
    fun MethodImplementation.getInstruction(index: Int): Instruction = instructions.elementAt(index)

    /**
     * Get an instruction at the given index.
     *
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> MethodImplementation.getInstruction(index: Int): T = getInstruction(index) as T

    /**
     * Get an instruction at the given index.
     *
     * @param index The index to get the instruction at.
     * @return The instruction.
     */
    fun MutableMethodImplementation.getInstruction(index: Int): BuilderInstruction = instructions[index]

    /**
     * Get an instruction at the given index.
     *
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> MutableMethodImplementation.getInstruction(index: Int): T = getInstruction(index) as T

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @return The instruction or null if the method has no implementation.
     */
    fun Method.getInstructionOrNull(index: Int): Instruction? = implementation?.getInstruction(index)

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @return The instruction.
     */
    fun Method.getInstruction(index: Int): Instruction = getInstructionOrNull(index)!!

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction or null if the method has no implementation.
     */
    fun <T> Method.getInstructionOrNull(index: Int): T? = implementation?.getInstruction<T>(index)

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction.
     */
    fun <T> Method.getInstruction(index: Int): T = getInstructionOrNull<T>(index)!!

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @return The instruction or null if the method has no implementation.
     */
    fun MutableMethod.getInstructionOrNull(index: Int): BuilderInstruction? = implementation?.getInstruction(index)

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @return The instruction.
     */
    fun MutableMethod.getInstruction(index: Int): BuilderInstruction = getInstructionOrNull(index)!!

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction or null if the method has no implementation.
     */
    fun <T> MutableMethod.getInstructionOrNull(index: Int): T? = implementation?.getInstruction<T>(index)

    /**
     * Get an instruction at the given index.
     * @param index The index to get the instruction at.
     * @param T The type of instruction to return.
     * @return The instruction.
     */
    fun <T> MutableMethod.getInstruction(index: Int): T = getInstructionOrNull<T>(index)!!

    /**
     * The instructions of a method.
     * @return The instructions or null if the method has no implementation.
     */
    val Method.instructionsOrNull: Iterable<Instruction>?
        get() = if (this is MutableMethod && !isImplementationCreated) {
            sourceMethod.implementation?.instructions
        } else {
            implementation?.instructions
        }

    /**
     * The instructions of a method.
     * @return The instructions.
     */
    val Method.instructions: Iterable<Instruction> get() = instructionsOrNull!!

    /**
     * The instructions of a method.
     * @return The instructions or null if the method has no implementation.
     */
    val MutableMethod.instructionsOrNull: MutableList<BuilderInstruction>? get() = implementation?.instructions

    /**
     * The instructions of a method.
     * @return The instructions.
     */
    val MutableMethod.instructions: MutableList<BuilderInstruction> get() = instructionsOrNull!!
}
