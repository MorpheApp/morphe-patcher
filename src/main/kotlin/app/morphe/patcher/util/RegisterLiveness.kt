/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.util.FreeRegisterProvider.Companion.readModifyWriteOpcodes
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import java.util.BitSet

/**
 * The registers that are live before each instruction of a method. A register is live if some
 * path from the instruction reads it before writing it. Paths follow branches, switches and
 * the exception handlers of the try blocks around instructions that can throw.
 *
 * A register that is not live can be overwritten without changing what the method does.
 *
 * @param implementation The instructions, which can also be code that is not added to [method] yet.
 */
internal class RegisterLiveness(private val implementation: MethodImplementation, method: Method) {
    constructor(method: Method) : this(
        requireNotNull(method.implementation) { "Method has no implementation: $method" },
        method
    )

    val registerCount = implementation.registerCount

    /**
     * The code offset of each instruction. Must not be changed.
     */
    val codeOffsets: IntArray

    val instructionCount get() = codeOffsets.size

    /**
     * A try block as instruction indices. [endIndex] is exclusive.
     */
    private class TryRange(val startIndex: Int, val endIndex: Int, val handlerIndices: IntArray)

    private val tryRanges: List<TryRange>

    private val liveIn: Array<BitSet>

    init {
        val instructions = implementation.instructions.toList()
        val count = instructions.size
        codeOffsets = IntArray(count)
        var codeUnitCount = 0
        for (i in 0 until count) {
            codeOffsets[i] = codeUnitCount
            codeUnitCount += instructions[i].codeUnits
        }
        // The end of the code is also an index, for try blocks that end with the method.
        val indexByCodeOffset = IntArray(codeUnitCount + 1) { -1 }
        for (i in 0 until count) indexByCodeOffset[codeOffsets[i]] = i
        indexByCodeOffset[codeUnitCount] = count

        fun indexAt(codeOffset: Int): Int {
            val index = indexByCodeOffset.getOrElse(codeOffset) { -1 }
            check(index >= 0) {
                "No instruction starts at code offset $codeOffset in method: $method"
            }
            return index
        }

        /**
         * @return The index of the instruction the branch or switch instruction at [index] jumps to.
         */
        fun targetIndex(index: Int): Int {
            val instruction = instructions[index]
            // The code offset of a builder instruction is from the location it was added at last,
            // so the label of the target is used, which is also right for an instruction added twice.
            if (instruction is BuilderOffsetInstruction) return instruction.target.location.index
            return indexAt(codeOffsets[index] + (instruction as OffsetInstruction).codeOffset)
        }

        tryRanges = implementation.tryBlocks.map { tryBlock ->
            TryRange(
                indexAt(tryBlock.startCodeAddress),
                indexAt(tryBlock.startCodeAddress + tryBlock.codeUnitCount),
                tryBlock.exceptionHandlers.map { indexAt(it.handlerCodeAddress) }.distinct().toIntArray()
            )
        }

        val uses = arrayOfNulls<BitSet>(count)
        val defines = arrayOfNulls<BitSet>(count)
        val successors = arrayOfNulls<IntArray>(count)
        val handlers = arrayOfNulls<IntArray>(count)

        for (i in 0 until count) {
            val instruction = instructions[i]
            val opcode = instruction.opcode
            if (opcode in payloadOpcodes) continue

            val accessed = instruction.registersAccessed
            val read = BitSet()
            val written = BitSet()
            val writeRegister = instruction.writeRegister
            if (writeRegister != null && opcode !in readModifyWriteOpcodes) {
                written.set(writeRegister)
                if (opcode.setsWideRegister()) written.set(writeRegister + 1)
                // A register listed more than once is also read, such as in int-to-long v0, v0.
                accessed.forEach { register ->
                    if (!written.get(register) || accessed.count { it == register } > 1) read.set(register)
                }
            } else {
                accessed.forEach { read.set(it) }
            }
            uses[i] = read
            defines[i] = written

            successors[i] = when {
                instruction.isReturnInstruction -> IntArray(0)
                instruction.isUnconditionalBranchInstruction -> intArrayOf(targetIndex(i))
                instruction.isConditionalBranchInstruction -> intArrayOf(targetIndex(i), i + 1)
                instruction.isSwitchInstruction -> {
                    val payload = instructions[targetIndex(i)] as SwitchPayload
                    val caseIndices = if (payload is BuilderSwitchPayload) {
                        payload.switchElements.map { it.target.location.index }
                    } else {
                        // Case offsets are relative to the switch instruction, not the payload.
                        payload.switchElements.map { indexAt(codeOffsets[i] + it.offset) }
                    }
                    (caseIndices + (i + 1)).distinct().toIntArray()
                }
                else -> intArrayOf(i + 1)
            }.filter { it < count }.toIntArray()

            if (opcode.canThrow()) {
                handlers[i] = tryRanges
                    .filter { i >= it.startIndex && i < it.endIndex }
                    .flatMap { it.handlerIndices.asList() }
                    .distinct()
                    .toIntArray()
            }
        }

        liveIn = Array(count) { BitSet() }
        var changed = true
        while (changed) {
            changed = false
            for (i in count - 1 downTo 0) {
                val read = uses[i] ?: continue
                val live = BitSet()
                successors[i]!!.forEach { live.or(liveIn[it]) }
                live.andNot(defines[i]!!)
                live.or(read)
                // An instruction that throws does not write its register.
                handlers[i]?.forEach { live.or(liveIn[it]) }
                if (live != liveIn[i]) {
                    liveIn[i] = live
                    changed = true
                }
            }
        }
    }

    /**
     * @return The registers that are live before the instruction at [index].
     *         Nothing is live after the last instruction.
     */
    fun liveBefore(index: Int): BitSet {
        require(index in 0..instructionCount) {
            "Index out of bounds: $index instruction count: $instructionCount"
        }
        return if (index == instructionCount) BitSet() else liveIn[index].clone() as BitSet
    }

    /**
     * @param index The index code is inserted at.
     * @param asOriginalInstruction If the inserted code takes the place of the instruction at [index],
     *        as with [addInstructionsAtControlFlowLabel], instead of going before it.
     *        If null, both are assumed.
     * @return The registers that are live at the exception handlers of the try blocks
     *         the inserted code is in.
     */
    fun liveAtHandlersOfInsertion(index: Int, asOriginalInstruction: Boolean? = false): BitSet {
        val live = BitSet()
        tryRanges.forEach { range ->
            // An instruction added with MutableMethodImplementation.addInstruction() goes before the
            // instruction at the index, and the labels of that instruction stay with it.
            // So code added at the start index of a try block is before the block,
            // and code added at the end index (the instruction after the block) is in the block.
            val added = index > range.startIndex && index <= range.endIndex
            val replacing = index >= range.startIndex && index < range.endIndex
            val inBlock = when (asOriginalInstruction) {
                false -> added
                true -> replacing
                null -> added || replacing
            }
            if (inBlock) range.handlerIndices.forEach { live.or(liveIn[it]) }
        }
        return live
    }

    /**
     * @return The registers that code inserted at [index] must not overwrite.
     * @see liveAtHandlersOfInsertion
     */
    fun liveForInsertion(index: Int, asOriginalInstruction: Boolean? = false): BitSet =
        liveBefore(index).apply { or(liveAtHandlersOfInsertion(index, asOriginalInstruction)) }

    private companion object {
        val payloadOpcodes: Set<Opcode> = setOf(
            Opcode.PACKED_SWITCH_PAYLOAD,
            Opcode.SPARSE_SWITCH_PAYLOAD,
            Opcode.ARRAY_PAYLOAD
        )
    }
}
