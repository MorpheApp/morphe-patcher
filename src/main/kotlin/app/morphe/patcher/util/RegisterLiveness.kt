/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.util.FreeRegisterProvider.Companion.writeOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.readModifyWriteOpcodes
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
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

    private val tryRanges: List<ControlFlowGraph.TryRange>

    /** The number of longs that hold a bit for each register. */
    private val wordCount: Int

    /** The registers that are live before each instruction, as [wordCount] longs for each of them. */
    private val liveIn: LongArray

    init {
        val graph = ControlFlowGraph(implementation, method)
        codeOffsets = graph.codeOffsets
        tryRanges = graph.tryRanges

        val flow = Flow(graph, registerCount)
        wordCount = flow.wordCount
        liveIn = flow.liveBeforeInstructions()
    }

    /**
     * What each instruction reads and writes, and what is live as the instructions of the graph run.
     *
     * Each loop is in a function of its own. The JIT compiler of a JVM compiles a function once more for each of its
     * loops that runs long, and always compiles the loops after it as well. As a single function, this took longer to
     * compile than almost all other code that runs while patching an app.
     */
    private class Flow(private val graph: ControlFlowGraph, registerCount: Int) {
        private val instructions = graph.instructions
        private val count = instructions.size

        /** The registers each instruction accesses, one after another, and where those of an instruction start. */
        private var accessed = IntArray(count * 3 + MAX_INSTRUCTION_REGISTERS)
        private val accessedStart = IntArray(count + 1)

        init {
            readAccessedRegisters()
        }

        val wordCount = maxOf(registerCount - 1, highestAccessedRegister()) / Long.SIZE_BITS + 1

        /** The registers each instruction reads, and those it only writes, as [wordCount] longs for each of them. */
        private val uses = LongArray(count * wordCount)
        private val defines = LongArray(count * wordCount)

        init {
            for (i in 0 until count) readUsesAndDefines(i, opcodeProperties[instructions[i].opcode.ordinal])
        }

        private fun readAccessedRegisters() {
            var accessedCount = 0
            for (i in 0 until count) {
                if (accessedCount + MAX_INSTRUCTION_REGISTERS > accessed.size) {
                    accessed = accessed.copyOf(accessed.size * 2)
                }
                accessedStart[i] = accessedCount
                accessedCount = instructions[i].copyRegistersAccessed(accessed, accessedCount)
            }
            accessedStart[count] = accessedCount
        }

        private fun highestAccessedRegister(): Int {
            var highest = -1
            for (position in 0 until accessedStart[count]) highest = maxOf(highest, accessed[position])
            return highest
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
            val targets = graph.targets(index)
            val handlers = graph.handlers(index)
            var changed = false
            for (word in 0 until wordCount) {
                val position = index * wordCount + word
                var registers = if (graph.continues(index)) live[position + wordCount] else 0L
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

        /** Writes its first register without reading it. */
        const val WRITES = 1

        /** Writes a wide value. */
        const val SETS_WIDE = 1 shl 1

        /** What the flow of registers needs to know of each opcode, by the ordinal of the opcode. */
        val opcodeProperties = Opcode.entries.map { opcode ->
            var properties = 0
            if (opcode in writeOpcodes && opcode !in readModifyWriteOpcodes) properties = properties or WRITES
            if (opcode.setsWideRegister()) properties = properties or SETS_WIDE
            properties
        }.toIntArray()
    }
}
