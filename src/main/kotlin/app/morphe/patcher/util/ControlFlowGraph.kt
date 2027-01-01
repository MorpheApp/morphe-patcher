/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.util.FreeRegisterProvider.Companion.conditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.returnOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.switchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.unconditionalBranchOpcodes
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload

/**
 * Which instructions can run after each instruction of a method. Paths follow branches, switches and
 * the exception handlers of the try blocks around instructions that can throw.
 *
 * Each loop over the instructions is in a function of its own, which the JIT compiler of a JVM compiles faster.
 * See [RegisterLiveness].
 *
 * @param implementation The instructions, which can also be code that is not added to [method] yet.
 */
internal class ControlFlowGraph(implementation: MethodImplementation, private val method: Method) {
    val instructions = implementation.instructions.toList()
    private val count = instructions.size

    /**
     * The code offset of each instruction. Must not be changed.
     */
    val codeOffsets = IntArray(count)

    private val codeUnitCount = readCodeOffsets()
    private val indexByCodeOffset = indexCodeOffsets()

    /**
     * A try block as instruction indices. [endIndex] is exclusive.
     */
    class TryRange(val startIndex: Int, val endIndex: Int, val handlerIndices: IntArray)

    val tryRanges = implementation.tryBlocks.map { tryBlock ->
        TryRange(
            indexAt(tryBlock.startCodeAddress),
            indexAt(tryBlock.startCodeAddress + tryBlock.codeUnitCount),
            tryBlock.exceptionHandlers.map { indexAt(it.handlerCodeAddress) }.distinct().toIntArray()
        )
    }

    /** If the next instruction can run after an instruction, and the instructions it jumps to and is handled by. */
    private val continues = BooleanArray(count)
    private val targets = arrayOfNulls<IntArray>(count)
    private val handlers = arrayOfNulls<IntArray>(count)

    init {
        readSuccessors()
        if (tryRanges.isNotEmpty()) readHandlers()
    }

    private val predecessors by lazy { reverse(::successors) }
    private val throwers by lazy { reverse { handlers(it) ?: NONE } }

    /**
     * @return If the instruction after the instruction at [index] can run next.
     */
    fun continues(index: Int) = continues[index]

    /**
     * @return The instructions that the instruction at [index] jumps to, or null if it does not jump.
     */
    fun targets(index: Int) = targets[index]

    /**
     * @return The exception handlers that can run after the instruction at [index] throws, or null if none.
     */
    fun handlers(index: Int) = handlers[index]

    /**
     * @return The instructions that can run after the instruction at [index], if it does not throw.
     */
    fun successors(index: Int): IntArray {
        val targets = targets[index] ?: NONE
        return if (continues[index]) targets + (index + 1) else targets
    }

    /**
     * @return The instructions that can run before the instruction at [index] without throwing.
     */
    fun predecessors(index: Int) = predecessors[index]

    /**
     * @return The instructions that can throw to the exception handler at [index].
     */
    fun throwers(index: Int) = throwers[index]

    /**
     * @return The code units of all instructions.
     */
    private fun readCodeOffsets(): Int {
        var codeUnitCount = 0
        for (i in 0 until count) {
            codeOffsets[i] = codeUnitCount
            codeUnitCount += instructions[i].codeUnits
        }
        return codeUnitCount
    }

    private fun indexCodeOffsets(): IntArray {
        // The end of the code is also an index, for try blocks that end with the method.
        val indexByCodeOffset = IntArray(codeUnitCount + 1) { -1 }
        for (i in 0 until count) indexByCodeOffset[codeOffsets[i]] = i
        indexByCodeOffset[codeUnitCount] = count
        return indexByCodeOffset
    }

    private fun indexAt(codeOffset: Int): Int {
        val index = indexByCodeOffset.getOrElse(codeOffset) { -1 }
        check(index >= 0) {
            "No instruction starts at code offset $codeOffset in method: $method"
        }
        return index
    }

    private fun readSuccessors() {
        for (i in 0 until count) {
            val flow = opcodeFlow[instructions[i].opcode.ordinal]
            continues[i] = flow and ENDS_PATH == 0 && i + 1 < count
            if (flow and (JUMPS or SWITCHES) != 0) targets[i] = targetIndices(i, flow)
        }
    }

    /**
     * @return The indices of the instructions the branch or switch instruction at [index] jumps to.
     */
    private fun targetIndices(index: Int, flow: Int): IntArray {
        if (flow and JUMPS != 0) return intArrayOf(targetIndex(index)).filterBelow(count)

        val payload = instructions[targetIndex(index)] as SwitchPayload
        val caseIndices = if (payload is BuilderSwitchPayload) {
            payload.switchElements.map { it.target.location.index }
        } else {
            // Case offsets are relative to the switch instruction, not the payload.
            payload.switchElements.map { indexAt(codeOffsets[index] + it.offset) }
        }
        return caseIndices.distinct().toIntArray().filterBelow(count)
    }

    /**
     * @return The index of the instruction that the target of the instruction at [index] is.
     */
    private fun targetIndex(index: Int): Int {
        val instruction = instructions[index]
        // The code offset of a builder instruction is from the location it was added at last,
        // so the label of the target is used, which is also right for an instruction added twice.
        if (instruction is BuilderOffsetInstruction) return instruction.target.location.index
        return indexAt(codeOffsets[index] + (instruction as OffsetInstruction).codeOffset)
    }

    private fun readHandlers() {
        // The handlers of the try blocks an instruction is in, which are the same up to the next start or end of one.
        var currentHandlers: IntArray? = null
        var currentHandlersEnd = 0
        for (i in 0 until count) {
            if (opcodeFlow[instructions[i].opcode.ordinal] and THROWS == 0) continue

            if (i >= currentHandlersEnd) {
                currentHandlers = handlersAt(i)
                currentHandlersEnd = tryRanges.minOf { range ->
                    if (range.startIndex > i) range.startIndex else if (range.endIndex > i) range.endIndex else count
                }
            }
            handlers[i] = currentHandlers
        }
    }

    private fun handlersAt(index: Int) = tryRanges
        .filter { index >= it.startIndex && index < it.endIndex }
        .flatMap { it.handlerIndices.asList() }
        .distinct()
        .toIntArray()

    /**
     * @param next The instructions that can run after an instruction.
     * @return The instructions that can run before each instruction, in ascending order.
     */
    private fun reverse(next: (Int) -> IntArray): Array<IntArray> {
        val previousCounts = IntArray(count)
        for (i in 0 until count) for (index in next(i)) previousCounts[index]++

        val previous = Array(count) { if (previousCounts[it] == 0) NONE else IntArray(previousCounts[it]) }
        for (i in count - 1 downTo 0) for (index in next(i)) previous[index][--previousCounts[index]] = i
        return previous
    }

    private fun IntArray.filterBelow(count: Int) =
        if (all { it < count }) this else filter { it < count }.toIntArray()

    private companion object {
        val NONE = IntArray(0)

        /** The instruction after it does not execute next. */
        const val ENDS_PATH = 1

        /** Jumps to its target, always or on a condition. */
        const val JUMPS = 1 shl 1
        const val SWITCHES = 1 shl 2
        const val THROWS = 1 shl 3

        /** The data of a switch or an array, which does not execute. */
        val payloadOpcodes: Set<Opcode> = setOf(
            Opcode.PACKED_SWITCH_PAYLOAD,
            Opcode.SPARSE_SWITCH_PAYLOAD,
            Opcode.ARRAY_PAYLOAD
        )

        /** What can run after each opcode, by the ordinal of the opcode. */
        val opcodeFlow = Opcode.entries.map { opcode ->
            var flow = 0
            if (opcode in returnOpcodes || opcode in unconditionalBranchOpcodes || opcode in payloadOpcodes) flow = flow or ENDS_PATH
            if (opcode in unconditionalBranchOpcodes || opcode in conditionalBranchOpcodes) flow = flow or JUMPS
            if (opcode in switchOpcodes) flow = flow or SWITCHES
            if (opcode.canThrow()) flow = flow or THROWS
            flow
        }.toIntArray()
    }
}
