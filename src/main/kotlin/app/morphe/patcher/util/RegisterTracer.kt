/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

@file:Suppress("unused")

package app.morphe.patcher.util

import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.InstructionLocation.MatchAfterAnywhere
import app.morphe.patcher.Match.InstructionMatch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.FreeRegisterProvider.Companion.readModifyWriteOpcodes
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.EnumSet

/**
 * Finds what sets the value a register has when the instruction at [index] runs.
 *
 * All paths to the instruction are followed backwards, through branches, loops, switches and exception
 * handlers, so the order of the instructions in the method does not matter. Each path ends at the first
 * instruction that [filter] matches, or at the instruction that made the value. Moves and casts
 * of the value are followed, and can also match.
 *
 * The value of a parameter has no source, as no instruction sets it. The source of a new object is its
 * `new-instance`, and the call of its constructor is a use of it.
 *
 * @param index The index of the instruction that uses the value.
 * @param register The register with the value. Can be left out if the instruction reads only one register.
 * @param filter What to find. The result of a method call is found with a filter of the call.
 *        The filter cannot have a location.
 * @return The matching instructions, closest first. Sort by descending index before adding instructions at them.
 * @throws PatchException If nothing matches.
 */
fun Method.findAllRegisterSources(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch> {
    val sources = traceSources(index, register, filter)
    return sources.matches.ifEmpty { throw sources.noMatchException(this) }
}

/**
 * Finds what sets the value of a register.
 *
 * @return The matching instructions, closest first, or null if nothing matches.
 * @see findAllRegisterSources
 */
fun Method.findAllRegisterSourcesOrNull(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch>? = traceSources(index, register, filter).matches.ifEmpty { null }

/**
 * Finds the single source of a value. Other sources that [filter] does not match are ignored,
 * such as null in one branch of an if/else.
 *
 * @return The closest match, or null if nothing matches.
 * @throws PatchException If several instructions match and set different values, such as an if/else that reads
 *         a different field in each branch. Several reads of the same field, calls of the same method or uses
 *         of the same constant are one value.
 * @see findAllRegisterSources
 */
fun Method.findRegisterSourceOrNull(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): InstructionMatch? = traceSources(index, register, filter).single(this)

/**
 * Finds the single source of a value, or throws if nothing matches.
 *
 * @throws PatchException If nothing matches, or if several instructions match and set different values.
 * @see findRegisterSourceOrNull
 * @see findAllRegisterSources
 */
fun Method.findRegisterSource(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): InstructionMatch {
    val sources = traceSources(index, register, filter)
    return sources.single(this) ?: throw sources.noMatchException(this)
}

/**
 * Finds what uses the value that the instruction at [index] sets.
 *
 * All paths from the instruction are followed, through branches, loops, switches and exception handlers,
 * until the register is overwritten, so the order of the instructions in the method does not matter.
 * Copies of the value in other registers are followed as well.
 *
 * @param index The index of the instruction that sets the value. For a method call, the value is its result.
 * @param register The register with the value. Can be left out if it is the register the instruction writes.
 *        It can also be a register the instruction only reads, to find later uses of the same value.
 * @param filter What to find. The filter cannot have a location.
 * @return The matching instructions, closest first. Sort by descending index before adding instructions at them.
 * @throws PatchException If nothing matches.
 */
fun Method.findAllRegisterUses(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch> = findAllRegisterUsesOrNull(index, register, filter)
    ?: throw PatchException("No use of the value at index $index matches in: $this")

/**
 * Finds what uses the value of a register.
 *
 * @return The matching instructions, closest first, or null if nothing matches.
 * @see findAllRegisterUses
 */
fun Method.findAllRegisterUsesOrNull(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch>? {
    val tracer = RegisterTracer(controlFlowGraph)
    val instruction = tracer.instructions[index]
    if (register != null) {
        return tracer.uses(index, register, register in instruction.wideRegisterOperands, filter, this)
    }

    // The result of a call is written by the instruction right after the call, unless it is not used.
    val writeIndex = if (instruction.opcode.setsResult()) index + 1 else index
    val write = tracer.instructions.getOrNull(writeIndex)
    if (writeIndex != index && write?.opcode !in moveResultOpcodes) return null
    val written = requireNotNull(write!!.writeRegister ?: write.castRegister) {
        "Instruction at index $index does not write a register: ${instruction.opcode} in: $this"
    }
    return tracer.uses(writeIndex, written, write.opcode.setsWideRegister(), filter, this)
}

/**
 * Finds the single use of a value.
 *
 * @return The match, or null if nothing matches.
 * @throws PatchException If several instructions match.
 * @see findAllRegisterUses
 */
fun Method.findRegisterUseOrNull(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): InstructionMatch? {
    val uses = findAllRegisterUsesOrNull(index, register, filter) ?: return null
    if (uses.size > 1) throw PatchException(
        "Several uses of the value at index $index match: ${uses.describe()} in: $this"
    )
    return uses.first()
}

/**
 * Finds the single use of a value, or throws if nothing matches.
 *
 * @throws PatchException If nothing matches, or if several instructions match.
 * @see findAllRegisterUses
 */
fun Method.findRegisterUse(
    index: Int,
    register: Int? = null,
    filter: InstructionFilter = allInstructions
): InstructionMatch = findRegisterUseOrNull(index, register, filter)
    ?: throw PatchException("No use of the value at index $index matches in: $this")

/**
 * Finds what uses the value of a parameter. It is the same as [findAllRegisterUses], from the start of the method.
 *
 * @param parameterIndex The index of the parameter in the parameter types of this method.
 * @param filter What to find. The filter cannot have a location.
 * @return The matching instructions, closest first. Sort by descending index before adding instructions at them.
 * @throws PatchException If nothing matches.
 */
fun Method.findAllParameterUses(
    parameterIndex: Int,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch> = findAllParameterUsesOrNull(parameterIndex, filter)
    ?: throw PatchException("No use of the parameter with index $parameterIndex matches in: $this")

/**
 * Finds what uses the value of a parameter.
 *
 * @return The matching instructions, closest first, or null if nothing matches.
 * @see findAllParameterUses
 */
fun Method.findAllParameterUsesOrNull(
    parameterIndex: Int,
    filter: InstructionFilter = allInstructions
): List<InstructionMatch>? {
    val types = parameterTypes.map { it.toString() }
    require(parameterIndex in types.indices) { "No parameter with index $parameterIndex in: $this" }

    fun isWide(type: String) = type == "J" || type == "D"
    val register = readableMethod.p0Register + (if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1) +
            types.take(parameterIndex).sumOf { if (isWide(it)) 2 else 1 }

    return RegisterTracer(controlFlowGraph).uses(-1, register, isWide(types[parameterIndex]), filter, this)
}

private val allInstructions = InstructionFilter { _, _ -> true }

/** Reading the instructions of this method does not make a mutable copy of them. */
private val Method.readableMethod get() = if (this is MutableMethod) readableMethod else this

private val Method.controlFlowGraph
    get() = if (this is MutableMethod) controlFlowGraph else ControlFlowGraph(
        requireNotNull(implementation) { "Method has no implementation: $this" }, this
    )

/**
 * @param parameterRegisters The registers of parameters that the value can also be of.
 */
private class Sources(
    val index: Int,
    val register: Int,
    val matches: List<InstructionMatch>,
    val parameterRegisters: Set<Int>
) {
    fun single(method: Method): InstructionMatch? {
        val different = matches.distinctBy { it.instruction.sourceValue }
        if (different.size > 1) throw PatchException(
            "Different sources of v$register at index $index match: ${different.describe()} in: $method"
        )
        return matches.firstOrNull()
    }

    fun noMatchException(method: Method) = PatchException(buildString {
        append("No source of v$register at index $index matches in: $method")
        if (parameterRegisters.isNotEmpty()) {
            val firstParameterRegister = method.readableMethod.p0Register
            append(". The value can be a parameter: ${parameterRegisters.map { "p${it - firstParameterRegister}" }}")
        }
    })
}

private fun Method.traceSources(index: Int, register: Int?, filter: InstructionFilter): Sources {
    filter.requireNoLocation()
    val tracer = RegisterTracer(controlFlowGraph)
    val instructions = tracer.instructions
    val tracedRegister = register ?: requireNotNull(instructions[index].registersRead.distinct().singleOrNull()) {
        "Instruction at index $index does not read exactly one register: " +
                "${instructions[index].opcode} ${instructions[index].registersUsed} in: $this"
    }

    val matches = LinkedHashSet<Int>()
    val parameterRegisters = tracer.traceSources(index, tracedRegister) { source ->
        filter.matches(this, instructions[source]).also { if (it) matches += source }
    }
    return Sources(
        index, tracedRegister, matches.map { InstructionMatch(filter, it, instructions[it]) }, parameterRegisters
    )
}

private fun RegisterTracer.uses(
    index: Int,
    register: Int,
    isWide: Boolean,
    filter: InstructionFilter,
    method: Method
): List<InstructionMatch>? {
    filter.requireNoLocation()
    val matches = LinkedHashSet<Int>()
    traceUses(index, register, isWide) { use ->
        if (filter.matches(method, instructions[use])) matches += use
    }
    return matches.map { InstructionMatch(filter, it, instructions[it]) }.ifEmpty { null }
}

/** A location is relative to the filter before it in a fingerprint. */
private fun InstructionFilter.requireNoLocation() = require(location is MatchAfterAnywhere) {
    "A filter that follows a register cannot have a location: $location"
}

/** Equal for instructions that set the same value, such as two reads of the same field. */
private val Instruction.sourceValue: Any
    get() = when {
        this is ReferenceInstruction -> reference.let { if (it is TypeReference) opcode to it else it }
        // Arithmetic with a literal also reads a register.
        this is WideLiteralInstruction && registersRead.isEmpty() -> wideLiteral
        else -> this
    }

private fun List<InstructionMatch>.describe() = map {
    val value = it.instruction.sourceValue
    "${it.index}: ${it.instruction.opcode}" + if (value is Instruction) "" else " $value"
}

/**
 * Follows the value of a register through the paths of a method.
 */
internal class RegisterTracer(private val graph: ControlFlowGraph) {
    val instructions get() = graph.instructions

    /**
     * Finds what set the value [register] has before the instruction at [index] runs.
     *
     * @param onSource Called with each instruction that wrote, moved or cast the value, closest first.
     *        For the result of a method call it is called with the move-result and then the call.
     *        Returns if the path ends there.
     * @return The registers that hold the value when the method starts, which are of parameters.
     */
    fun traceSources(index: Int, register: Int, onSource: (Int) -> Boolean): Set<Int> {
        val parameterRegisters = LinkedHashSet<Int>()
        val visited = HashSet<Long>()
        val queue = ArrayDeque<Long>()

        // The value of a register before an instruction.
        fun visit(index: Int, register: Int) {
            val state = (index.toLong() shl Int.SIZE_BITS) or register.toLong()
            if (visited.add(state)) queue.addLast(state)
        }

        fun visitBefore(index: Int, register: Int) {
            val instruction = instructions[index]
            if (!instruction.writes(register, false)) {
                if (instruction.castRegister != register || !onSource(index)) visit(index, register)
                return
            }
            if (onSource(index)) return

            if (instruction.opcode in moveResultOpcodes) {
                onSource(index - 1)
            } else if (instruction.opcode in moveOpcodes) {
                // The second register of a wide value is moved from the second source register.
                val offset = register - instruction.writeRegister!!
                visit(index, (instruction as TwoRegisterInstruction).registerB + offset)
            }
        }

        visit(index, register)
        while (queue.isNotEmpty()) {
            val state = queue.removeFirst()
            val stateIndex = (state ushr Int.SIZE_BITS).toInt()
            val stateRegister = state.toInt()

            if (stateIndex == 0) parameterRegisters += stateRegister
            for (previous in graph.predecessors(stateIndex)) visitBefore(previous, stateRegister)
            // An instruction that throws did not write its register.
            for (thrower in graph.throwers(stateIndex)) visit(thrower, stateRegister)
        }
        return parameterRegisters
    }

    /**
     * Finds the instructions that read the value [register] has after the instruction at [index] ran.
     *
     * @param index The index, or -1 for the start of the method.
     * @param onUse Called with each instruction that reads the value, closest first.
     */
    fun traceUses(index: Int, register: Int, isWide: Boolean, onUse: (Int) -> Unit) {
        val visited = HashSet<Long>()
        val queue = ArrayDeque<Long>()

        // The value of a register before an instruction. A move copies a value of the same width,
        // so isWide is the same for all.
        fun visit(index: Int, register: Int) {
            val state = (index.toLong() shl Int.SIZE_BITS) or register.toLong()
            if (visited.add(state)) queue.addLast(state)
        }

        fun visitAfter(index: Int, register: Int) {
            for (next in graph.successors(index)) visit(next, register)
        }

        if (index < 0) visit(0, register) else visitAfter(index, register)

        while (queue.isNotEmpty()) {
            val state = queue.removeFirst()
            val stateIndex = (state ushr Int.SIZE_BITS).toInt()
            val stateRegister = state.toInt()
            val instruction = instructions[stateIndex]

            if (stateRegister in instruction.registersRead) {
                onUse(stateIndex)
                if (instruction.opcode in moveOpcodes) visitAfter(stateIndex, instruction.writeRegister!!)
            }

            // An instruction that throws did not write its register.
            graph.handlers(stateIndex)?.forEach { visit(it, stateRegister) }
            if (!instruction.writes(stateRegister, isWide)) visitAfter(stateIndex, stateRegister)
        }
    }
}

private val moveResultOpcodes: EnumSet<Opcode> = EnumSet.of(
    Opcode.MOVE_RESULT, Opcode.MOVE_RESULT_WIDE, Opcode.MOVE_RESULT_OBJECT
)

private val moveOpcodes: EnumSet<Opcode> = EnumSet.of(
    Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16,
    Opcode.MOVE_WIDE, Opcode.MOVE_WIDE_FROM16, Opcode.MOVE_WIDE_16,
    Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16
)

/** The register of a cast, which keeps its value, or null if this is not a cast. */
private val Instruction.castRegister: Int?
    get() = if (opcode == Opcode.CHECK_CAST) (this as OneRegisterInstruction).registerA else null

/**
 * @return If this instruction changes the value of [register], or the register after it if [isWide].
 */
private fun Instruction.writes(register: Int, isWide: Boolean): Boolean {
    val first = writeRegister ?: return false
    val last = if (opcode.setsWideRegister()) first + 1 else first
    return first <= (if (isWide) register + 1 else register) && register <= last
}

/**
 * The registers this instruction reads, in the order of [registersUsed].
 */
private val Instruction.registersRead: List<Int>
    get() = if (writeRegister != null && opcode !in readModifyWriteOpcodes) registersUsed.drop(1) else registersUsed
