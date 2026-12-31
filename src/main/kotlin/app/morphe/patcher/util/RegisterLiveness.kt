/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.util.FreeRegisterProvider.Companion.conditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.returnOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.switchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.unconditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.writeOpcodes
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

    /** The number of longs that hold a bit for each register. */
    private val wordCount: Int

    /** The registers that are live before each instruction, as [wordCount] longs for each of them. */
    private val liveIn: LongArray

    init {
        val flow = Flow(implementation, method)
        codeOffsets = flow.codeOffsets
        tryRanges = flow.tryRanges
        wordCount = flow.wordCount
        liveIn = flow.liveBeforeInstructions()
    }

    /**
     * What each instruction reads and writes, and which instructions can run after it.
     *
     * Each loop is in a function of its own. The JIT compiler of a JVM compiles a function once more for each of its
     * loops that runs long, and always compiles the loops after it as well. As a single function, this took longer to
     * compile than almost all other code that runs while patching an app.
     */
    private class Flow(implementation: MethodImplementation, private val method: Method) {
        private val instructions = implementation.instructions.toList()
        private val count = instructions.size

        val codeOffsets = IntArray(count)

        /** The registers each instruction accesses, one after another, and where those of an instruction start. */
        private var accessed = IntArray(count * 3 + MAX_INSTRUCTION_REGISTERS)
        private val accessedStart = IntArray(count + 1)

        private val codeUnitCount = readAccessedRegisters()

        val wordCount = maxOf(implementation.registerCount - 1, highestAccessedRegister()) / Long.SIZE_BITS + 1

        private val indexByCodeOffset = indexCodeOffsets()

        val tryRanges = implementation.tryBlocks.map { tryBlock ->
            TryRange(
                indexAt(tryBlock.startCodeAddress),
                indexAt(tryBlock.startCodeAddress + tryBlock.codeUnitCount),
                tryBlock.exceptionHandlers.map { indexAt(it.handlerCodeAddress) }.distinct().toIntArray()
            )
        }

        /** The registers each instruction reads, and those it only writes, as [wordCount] longs for each of them. */
        private val uses = LongArray(count * wordCount)
        private val defines = LongArray(count * wordCount)

        /** If the next instruction can run after an instruction, and the instructions it jumps to and is handled by. */
        private val continues = BooleanArray(count)
        private val targets = arrayOfNulls<IntArray>(count)
        private val handlers = arrayOfNulls<IntArray>(count)

        init {
            for (i in 0 until count) {
                val opcode = instructions[i].opcode
                val properties = opcodeProperties[opcode.ordinal]
                if (properties and PAYLOAD != 0) continue

                readUsesAndDefines(i, properties)
                continues[i] = properties and ENDS_PATH == 0 && i + 1 < count
                if (properties and (JUMPS or SWITCHES) != 0) targets[i] = targetIndices(i, properties)
            }
            if (tryRanges.isNotEmpty()) readHandlers()
        }

        /**
         * Reads the accessed registers and the code offsets.
         *
         * @return The code units of all instructions.
         */
        private fun readAccessedRegisters(): Int {
            var codeUnitCount = 0
            var accessedCount = 0
            for (i in 0 until count) {
                val instruction = instructions[i]
                codeOffsets[i] = codeUnitCount
                codeUnitCount += instruction.codeUnits
                if (accessedCount + MAX_INSTRUCTION_REGISTERS > accessed.size) {
                    accessed = accessed.copyOf(accessed.size * 2)
                }
                accessedStart[i] = accessedCount
                accessedCount = instruction.copyRegistersAccessed(accessed, accessedCount)
            }
            accessedStart[count] = accessedCount
            return codeUnitCount
        }

        private fun highestAccessedRegister(): Int {
            var highest = -1
            for (position in 0 until accessedStart[count]) highest = maxOf(highest, accessed[position])
            return highest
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

        private fun readUsesAndDefines(index: Int, properties: Int) {
            // The register that is only written, and the last one that is with it if the value is wide.
            var firstWritten = -1
            var lastWritten = -1
            if (properties and WRITES != 0) {
                firstWritten = instructions[index].writeRegister!!
                lastWritten = if (properties and SETS_WIDE != 0) firstWritten + 1 else firstWritten
                for (register in firstWritten..lastWritten) defines.setRegister(index, register)
            }
            var firstListed = false
            var lastListed = false
            for (position in accessedStart[index] until accessedStart[index + 1]) {
                val register = accessed[position]
                // A register listed more than once is also read, such as in int-to-long v0, v0.
                when (register) {
                    firstWritten -> if (firstListed) uses.setRegister(index, register) else firstListed = true
                    lastWritten -> if (lastListed) uses.setRegister(index, register) else lastListed = true
                    else -> uses.setRegister(index, register)
                }
            }
        }

        private fun LongArray.setRegister(index: Int, register: Int) {
            val word = index * wordCount + register / Long.SIZE_BITS
            this[word] = this[word] or (1L shl register)
        }

        /**
         * @return The indices of the instructions the branch or switch instruction at [index] jumps to.
         */
        private fun targetIndices(index: Int, properties: Int): IntArray {
            if (properties and JUMPS != 0) return intArrayOf(targetIndex(index)).filterBelow(count)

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
                val opcode = instructions[i].opcode
                if (opcodeProperties[opcode.ordinal] and THROWS == 0) continue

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
         * @return The registers that are live before each instruction, as [wordCount] longs for each of them.
         */
        fun liveBeforeInstructions(): LongArray {
            // What is live before the instructions that can run next is live before an instruction, unless it writes it.
            val live = LongArray(count * wordCount)
            do {
                var changed = false
                for (i in count - 1 downTo 0) if (updateLive(live, i)) changed = true
            } while (changed)
            return live
        }

        /**
         * @return If other registers are live before the instruction at [index] than before this.
         */
        private fun updateLive(live: LongArray, index: Int): Boolean {
            val targets = targets[index]
            val handlers = handlers[index]
            var changed = false
            for (word in 0 until wordCount) {
                val position = index * wordCount + word
                var registers = if (continues[index]) live[position + wordCount] else 0L
                if (targets != null) registers = registers or liveBeforeAny(live, targets, word)
                registers = registers and defines[position].inv() or uses[position]
                // An instruction that throws does not write its register.
                if (handlers != null) registers = registers or liveBeforeAny(live, handlers, word)
                if (registers != live[position]) {
                    live[position] = registers
                    changed = true
                }
            }
            return changed
        }

        private fun liveBeforeAny(live: LongArray, indices: IntArray, word: Int): Long {
            var registers = 0L
            for (index in indices) registers = registers or live[index * wordCount + word]
            return registers
        }

        private fun IntArray.filterBelow(count: Int) =
            if (all { it < count }) this else filter { it < count }.toIntArray()
    }

    private fun liveInOf(index: Int): BitSet =
        BitSet.valueOf(liveIn.copyOfRange(index * wordCount, (index + 1) * wordCount))

    /**
     * @return The registers that are live before the instruction at [index].
     *         Nothing is live after the last instruction.
     */
    fun liveBefore(index: Int): BitSet {
        require(index in 0..instructionCount) {
            "Index out of bounds: $index instruction count: $instructionCount"
        }
        return if (index == instructionCount) BitSet() else liveInOf(index)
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
            if (inBlock) range.handlerIndices.forEach { live.or(liveInOf(it)) }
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
        /** More than any instruction accesses: 255 registers of a call, and the second registers of wide values. */
        const val MAX_INSTRUCTION_REGISTERS = 264

        /** The data of a switch or an array, which does not execute. */
        const val PAYLOAD = 1

        /** Writes its first register without reading it. */
        const val WRITES = 1 shl 1

        /** Writes a wide value. */
        const val SETS_WIDE = 1 shl 2

        /** The instruction after it does not execute next. */
        const val ENDS_PATH = 1 shl 3

        /** Jumps to its target, always or on a condition. */
        const val JUMPS = 1 shl 4
        const val SWITCHES = 1 shl 5
        const val THROWS = 1 shl 6

        val payloadOpcodes: Set<Opcode> = setOf(
            Opcode.PACKED_SWITCH_PAYLOAD,
            Opcode.SPARSE_SWITCH_PAYLOAD,
            Opcode.ARRAY_PAYLOAD
        )

        /** What the flow of registers needs to know of each opcode, by the ordinal of the opcode. */
        val opcodeProperties = Opcode.entries.map { opcode ->
            var properties = 0
            if (opcode in payloadOpcodes) properties = properties or PAYLOAD
            if (opcode in writeOpcodes && opcode !in readModifyWriteOpcodes) properties = properties or WRITES
            if (opcode.setsWideRegister()) properties = properties or SETS_WIDE
            if (opcode in returnOpcodes || opcode in unconditionalBranchOpcodes) properties = properties or ENDS_PATH
            if (opcode in unconditionalBranchOpcodes || opcode in conditionalBranchOpcodes) properties = properties or JUMPS
            if (opcode in switchOpcodes) properties = properties or SWITCHES
            if (opcode.canThrow()) properties = properties or THROWS
            properties
        }.toIntArray()
    }
}
