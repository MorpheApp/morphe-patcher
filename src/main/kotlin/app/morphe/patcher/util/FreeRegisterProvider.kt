/*
 * Copyright 2025 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * merchantability and fitness for a particular purpose, are disclaimed.
 */

package app.morphe.patcher.util

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.util.FreeRegisterProvider.Companion.conditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.logFreeRegisterSearch
import app.morphe.patcher.util.FreeRegisterProvider.Companion.readModifyWriteOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.returnOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.switchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.unconditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.wideFirstRegisterReadOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.wideSecondRegisterOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.wideThirdRegisterOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.writeOpcodes
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcode.*
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.EnumSet

/**
 * Finds free registers at a specific index in a method.
 * Allows allocating multiple free registers for a given index.
 *
 * If you only need a single free register, instead use [findFreeRegister].
 * Smali code added with `addInstructions()` can instead use temporary registers (t0, t1, ...),
 * which are picked automatically.
 *
 * @param index Index you need to use a free register at.
 * @param numberOfFreeRegistersNeeded The minimum free registers to find.
 * @param registersToExclude Registers to exclude, and consider as used. For most use cases,
 *                           all registers used in injected code should be specified.
 *
 * @throws IllegalArgumentException If no free registers can be found at the given index,
 *                                  such as when every register is read before it is written.
 */
fun Method.getFreeRegisterProvider(index: Int, numberOfFreeRegistersNeeded: Int, registersToExclude: List<Int>) =
    FreeRegisterProvider(this, index, numberOfFreeRegistersNeeded, registersToExclude)

/**
 * Finds free registers at a specific index in a method.
 * Allows allocating multiple free registers for a given index.
 *
 * If you only need a single free register, instead use [findFreeRegister].
 * Smali code added with `addInstructions()` can instead use temporary registers (t0, t1, ...),
 * which are picked automatically.
 *
 * @param index Index you need to use a free register at.
 * @param numberOfFreeRegistersNeeded The minimum free registers to find.
 * @param registersToExclude Registers to exclude, and consider as used. For most use cases,
 *                           all registers used in injected code should be specified.
 *
 * @throws IllegalArgumentException If no free registers can be found at the given index,
 *                                  such as when every register is read before it is written.
 */
fun Method.getFreeRegisterProvider(index: Int, numberOfFreeRegistersNeeded: Int, vararg registersToExclude: Int) =
    FreeRegisterProvider(this, index, numberOfFreeRegistersNeeded, *registersToExclude)

@Suppress("unused")
class FreeRegisterProvider internal constructor(
    val method: Method,
    index: Int,
    numberOfFreeRegistersNeeded: Int,
    registersToExclude: List<Int>
) {
    internal constructor(
        method: Method,
        index: Int,
        numberOfFreeRegistersNeeded: Int,
        vararg registersToExclude: Int
    ) : this(method, index, numberOfFreeRegistersNeeded, registersToExclude.toList())

    // Cannot use MutableList because removeFirst() crashes on older Android devices.
    // https://youtrack.jetbrains.com/issue/KT-71375/
    private var freeRegisters: ArrayDeque<Int> = ArrayDeque(
        method.findFreeRegisters(index, numberOfFreeRegistersNeeded, registersToExclude)
    )

    private val originallyExcludedRegisters = registersToExclude
    private val allocatedFreeRegisters = mutableListOf<Int>()

    /**
     * Returns a free register and removes it from the available list.
     *
     * @return A free register number
     * @throws IllegalStateException if no free registers are available
     */
    fun getFreeRegister(): Int {
        if (freeRegisters.isEmpty()) {
            throw IllegalStateException("No free registers available")
        }
        val register = freeRegisters.removeFirst()
        allocatedFreeRegisters.add(register)
        return register
    }

    /**
     * Returns a free 4-bit register (v0-v15) and removes it from the available list.
     *
     * @return A free register number
     * @throws IllegalStateException if no free 4-bit registers are available.
     */
    fun getFreeRegister4Bit(): Int {
        // The 4-bit registers are first.
        val register = freeRegisters.firstOrNull()
        if (register != null && register >= 16) {
            throw IllegalStateException("Lowest free register is: $register")
        }
        return getFreeRegister()
    }

    /**
     * Returns all registers that have been allocated via [getFreeRegister].
     * This does not include the originally excluded registers.
     *
     * @return List of registers that have been allocated, in allocation order
     */
    fun getAllocatedFreeRegisters(): List<Int> = allocatedFreeRegisters.toList()

    /**
     * Returns all registers that are considered "in use" or unsafe to use. This includes the
     * excluded registers originally passed in, all registers that are unsuitable to use
     * (registers are read from by the original code), and all free registers previously provided
     * by this class using [getFreeRegister].
     *
     * @return List of all registers that are unsafe to use at this time.
     */
    fun getUsedAndUnAvailableRegisters(): List<Int> {
        val allRegisters = 0 until method.implementation!!.registerCount
        return (allocatedFreeRegisters + originallyExcludedRegisters + (allRegisters - freeRegisters.toSet()))
            .distinct()
    }

    /**
     * @return The number of free registers still available.
     */
    fun availableCount(): Int = freeRegisters.size

    /**
     * Checks if there are any free registers available.
     */
    fun hasFreeRegisters(): Boolean = freeRegisters.isNotEmpty()

    internal companion object {
        val conditionalBranchOpcodes: EnumSet<Opcode> = EnumSet.of(
            IF_EQ, IF_NE, IF_LT, IF_GE, IF_GT, IF_LE,
            IF_EQZ, IF_NEZ, IF_LTZ, IF_GEZ, IF_GTZ, IF_LEZ
        )

        val unconditionalBranchOpcodes: EnumSet<Opcode> = EnumSet.of(
            GOTO, GOTO_16, GOTO_32
        )

        val switchOpcodes: EnumSet<Opcode> = EnumSet.of(
            PACKED_SWITCH, SPARSE_SWITCH
        )

        val returnOpcodes: EnumSet<Opcode> = EnumSet.of(
            RETURN_VOID, RETURN, RETURN_WIDE, RETURN_OBJECT, RETURN_VOID_NO_BARRIER,
            THROW
        )

        val writeOpcodes: EnumSet<Opcode> = EnumSet.of(
            ARRAY_LENGTH,
            INSTANCE_OF,
            NEW_INSTANCE, NEW_ARRAY,
            MOVE, MOVE_FROM16, MOVE_16, MOVE_WIDE, MOVE_WIDE_FROM16, MOVE_WIDE_16, MOVE_OBJECT,
            MOVE_OBJECT_FROM16, MOVE_OBJECT_16, MOVE_RESULT, MOVE_RESULT_WIDE, MOVE_RESULT_OBJECT, MOVE_EXCEPTION,
            CONST, CONST_4, CONST_16, CONST_HIGH16, CONST_WIDE_16, CONST_WIDE_32,
            CONST_WIDE, CONST_WIDE_HIGH16, CONST_STRING, CONST_STRING_JUMBO,
            CONST_CLASS, CONST_METHOD_HANDLE, CONST_METHOD_TYPE,
            CMP_LONG, CMPL_FLOAT, CMPG_FLOAT, CMPL_DOUBLE, CMPG_DOUBLE,
            IGET, IGET_WIDE, IGET_OBJECT, IGET_BOOLEAN, IGET_BYTE, IGET_CHAR, IGET_SHORT,
            IGET_VOLATILE, IGET_WIDE_VOLATILE, IGET_OBJECT_VOLATILE,
            SGET, SGET_WIDE, SGET_OBJECT, SGET_BOOLEAN, SGET_BYTE, SGET_CHAR, SGET_SHORT,
            SGET_VOLATILE, SGET_WIDE_VOLATILE, SGET_OBJECT_VOLATILE,
            AGET, AGET_WIDE, AGET_OBJECT, AGET_BOOLEAN, AGET_BYTE, AGET_CHAR, AGET_SHORT,
            // Arithmetic and logical operations.
            ADD_DOUBLE_2ADDR, ADD_DOUBLE, ADD_FLOAT_2ADDR, ADD_FLOAT, ADD_INT_2ADDR,
            ADD_INT_LIT8, ADD_INT, ADD_LONG_2ADDR, ADD_LONG, ADD_INT_LIT16,
            AND_INT_2ADDR, AND_INT_LIT8, AND_INT_LIT16, AND_INT, AND_LONG_2ADDR, AND_LONG,
            DIV_DOUBLE_2ADDR, DIV_DOUBLE, DIV_FLOAT_2ADDR, DIV_FLOAT, DIV_INT_2ADDR,
            DIV_INT_LIT16, DIV_INT_LIT8, DIV_INT, DIV_LONG_2ADDR, DIV_LONG,
            DOUBLE_TO_FLOAT, DOUBLE_TO_INT, DOUBLE_TO_LONG,
            FLOAT_TO_DOUBLE, FLOAT_TO_INT, FLOAT_TO_LONG,
            INT_TO_BYTE, INT_TO_CHAR, INT_TO_DOUBLE, INT_TO_FLOAT, INT_TO_LONG, INT_TO_SHORT,
            LONG_TO_DOUBLE, LONG_TO_FLOAT, LONG_TO_INT,
            MUL_DOUBLE_2ADDR, MUL_DOUBLE, MUL_FLOAT_2ADDR, MUL_FLOAT, MUL_INT_2ADDR,
            MUL_INT_LIT16, MUL_INT_LIT8, MUL_INT, MUL_LONG_2ADDR, MUL_LONG,
            NEG_DOUBLE, NEG_FLOAT, NEG_INT, NEG_LONG,
            NOT_INT, NOT_LONG,
            OR_INT_2ADDR, OR_INT_LIT16, OR_INT_LIT8, OR_INT, OR_LONG_2ADDR, OR_LONG,
            REM_DOUBLE_2ADDR, REM_DOUBLE, REM_FLOAT_2ADDR, REM_FLOAT, REM_INT_2ADDR,
            REM_INT_LIT16, REM_INT_LIT8, REM_INT, REM_LONG_2ADDR, REM_LONG,
            RSUB_INT_LIT8, RSUB_INT,
            SHL_INT_2ADDR, SHL_INT_LIT8, SHL_INT, SHL_LONG_2ADDR, SHL_LONG,
            SHR_INT_2ADDR, SHR_INT_LIT8, SHR_INT, SHR_LONG_2ADDR, SHR_LONG,
            SUB_DOUBLE_2ADDR, SUB_DOUBLE, SUB_FLOAT_2ADDR, SUB_FLOAT, SUB_INT_2ADDR,
            SUB_INT, SUB_LONG_2ADDR, SUB_LONG,
            USHR_INT_2ADDR, USHR_INT_LIT8, USHR_INT, USHR_LONG_2ADDR, USHR_LONG,
            XOR_INT_2ADDR, XOR_INT_LIT16, XOR_INT_LIT8, XOR_INT, XOR_LONG_2ADDR, XOR_LONG
        )

        /**
         * Write opcodes that also read the register they write to,
         * but list that register only once.
         */
        val readModifyWriteOpcodes: EnumSet<Opcode> = EnumSet.of(
            ADD_DOUBLE_2ADDR, ADD_FLOAT_2ADDR, ADD_INT_2ADDR, ADD_LONG_2ADDR,
            AND_INT_2ADDR, AND_LONG_2ADDR,
            DIV_DOUBLE_2ADDR, DIV_FLOAT_2ADDR, DIV_INT_2ADDR, DIV_LONG_2ADDR,
            MUL_DOUBLE_2ADDR, MUL_FLOAT_2ADDR, MUL_INT_2ADDR, MUL_LONG_2ADDR,
            OR_INT_2ADDR, OR_LONG_2ADDR,
            REM_DOUBLE_2ADDR, REM_FLOAT_2ADDR, REM_INT_2ADDR, REM_LONG_2ADDR,
            SHL_INT_2ADDR, SHL_LONG_2ADDR,
            SHR_INT_2ADDR, SHR_LONG_2ADDR,
            SUB_DOUBLE_2ADDR, SUB_FLOAT_2ADDR, SUB_INT_2ADDR, SUB_LONG_2ADDR,
            USHR_INT_2ADDR, USHR_LONG_2ADDR,
            XOR_INT_2ADDR, XOR_LONG_2ADDR
        )

        /**
         * Opcodes that read a wide (long or double) value from their first register.
         * Wide writes to the first register are identified by [Opcode.setsWideRegister].
         */
        val wideFirstRegisterReadOpcodes: EnumSet<Opcode> = EnumSet.of(
            RETURN_WIDE,
            APUT_WIDE,
            IPUT_WIDE, IPUT_WIDE_VOLATILE,
            SPUT_WIDE, SPUT_WIDE_VOLATILE
        )

        /**
         * Opcodes whose second register is a wide (long or double) value.
         */
        val wideSecondRegisterOpcodes: EnumSet<Opcode> = EnumSet.of(
            MOVE_WIDE, MOVE_WIDE_FROM16, MOVE_WIDE_16,
            NEG_LONG, NOT_LONG, NEG_DOUBLE,
            LONG_TO_INT, LONG_TO_FLOAT, LONG_TO_DOUBLE,
            DOUBLE_TO_INT, DOUBLE_TO_LONG, DOUBLE_TO_FLOAT,
            CMP_LONG, CMPL_DOUBLE, CMPG_DOUBLE,
            ADD_LONG, SUB_LONG, MUL_LONG, DIV_LONG, REM_LONG,
            AND_LONG, OR_LONG, XOR_LONG, SHL_LONG, SHR_LONG, USHR_LONG,
            ADD_DOUBLE, SUB_DOUBLE, MUL_DOUBLE, DIV_DOUBLE, REM_DOUBLE,
            // Shift 2addr opcodes are not included, since the second register is the int shift amount.
            ADD_LONG_2ADDR, SUB_LONG_2ADDR, MUL_LONG_2ADDR, DIV_LONG_2ADDR, REM_LONG_2ADDR,
            AND_LONG_2ADDR, OR_LONG_2ADDR, XOR_LONG_2ADDR,
            ADD_DOUBLE_2ADDR, SUB_DOUBLE_2ADDR, MUL_DOUBLE_2ADDR, DIV_DOUBLE_2ADDR, REM_DOUBLE_2ADDR
        )

        /**
         * Opcodes whose third register is a wide (long or double) value.
         */
        val wideThirdRegisterOpcodes: EnumSet<Opcode> = EnumSet.of(
            CMP_LONG, CMPL_DOUBLE, CMPG_DOUBLE,
            // Shift opcodes are not included, since the third register is the int shift amount.
            ADD_LONG, SUB_LONG, MUL_LONG, DIV_LONG, REM_LONG,
            AND_LONG, OR_LONG, XOR_LONG,
            ADD_DOUBLE, SUB_DOUBLE, MUL_DOUBLE, DIV_DOUBLE, REM_DOUBLE
        )

        /**
         * For debugging and development.
         */
        internal const val logFreeRegisterSearch = false
    }
}

/**
 * Finds a register that code inserted at index [index] can overwrite. A register is free if no path
 * from the index reads it before writing it. Paths follow branches, switches and the exception
 * handlers of try blocks. Registers written soon after the index are returned first.
 * At index 0, the lowest local register (below the parameter registers) is returned, if there is one.
 *
 * Smali code added with `addInstructions()` can instead use temporary registers (t0, t1, ...),
 * which are picked automatically.
 *
 * If you need multiple free registers, then instead use [Method.getFreeRegisterProvider].
 *
 * @param index Index you need to use a free register at.
 * @param registersToExclude Registers to exclude, and consider as used. For most use cases,
 *                           all registers used in injected code should be specified.
 * @return A free register at the given index. 4-bit registers are preferred over larger registers.
 * @throws IllegalArgumentException If no free registers can be found at the given index,
 *                                  such as when every register is read before it is written.
 */
fun Method.findFreeRegister(
    index: Int,
    vararg registersToExclude: Int
) = findFreeRegisters(
    startIndex = index,
    numberOfFreeRegistersNeeded = 1,
    registersToExclude = registersToExclude.toList()
).first()

/**
 * Finds a register that code inserted at index [index] can overwrite. A register is free if no path
 * from the index reads it before writing it. Paths follow branches, switches and the exception
 * handlers of try blocks. Registers written soon after the index are returned first.
 * At index 0, the lowest local register (below the parameter registers) is returned, if there is one.
 *
 * Smali code added with `addInstructions()` can instead use temporary registers (t0, t1, ...),
 * which are picked automatically.
 *
 * If you need multiple free registers, then instead use [Method.getFreeRegisterProvider].
 *
 * @param index Index you need to use a free register at.
 * @param registersToExclude Registers to exclude, and consider as used. For most use cases,
 *                           all registers used in injected code should be specified.
 * @return A free register at the given index. 4-bit registers are preferred over larger registers.
 * @throws IllegalArgumentException If no free registers can be found at the given index,
 *                                  such as when every register is read before it is written.
 */
fun Method.findFreeRegister(
    index: Int,
    registersToExclude: List<Int>
) = findFreeRegisters(
    startIndex = index,
    numberOfFreeRegistersNeeded = 1,
    registersToExclude = registersToExclude
).first()

private fun Method.findFreeRegisters(
    startIndex: Int,
    numberOfFreeRegistersNeeded: Int,
    registersToExclude: List<Int>
): List<Int> {
    if (logFreeRegisterSearch) println(" Searching startIndex: $startIndex method: $this")

    val freeRegisters = orderedFreeRegisters(
        index = startIndex,
        numberOfFreeRegistersNeeded = numberOfFreeRegistersNeeded,
        registersToExclude = registersToExclude,
        // The caller may insert code before the instruction at the index,
        // or in its place with addInstructionsAtControlFlowLabel.
        asOriginalInstruction = null
    )

    if (freeRegisters.isEmpty()) {
        throw IllegalArgumentException("Could not find a free register from startIndex: " +
                "$startIndex excluding: $registersToExclude")
    }

    if (logFreeRegisterSearch) println(" final free registers found: $freeRegisters")

    return freeRegisters
}

/**
 * Finds the registers that code inserted at [index] can overwrite.
 *
 * The registers come in the order the forward search of [findFreeRegistersInternal] finds them,
 * so a register written soon after the index comes first. The search can return a register that
 * an exception handler still reads, so registers that are live according to [RegisterLiveness]
 * are left out, and the other registers that are not live are added after the ones found.
 * 4-bit registers come before larger registers.
 *
 * At index 0, only the local registers are returned if there are enough of them.
 * See [freeLocalRegistersAtStart].
 *
 * @param asOriginalInstruction See [RegisterLiveness.liveForInsertion].
 * @param includeLiveBefore If false, the registers live before the instruction at [index] are free,
 *        for code that never continues to it.
 * @param localsAtStart If false, the registers at index 0 are found like at any other index,
 *        so free parameter registers are also returned.
 */
internal fun Method.orderedFreeRegisters(
    index: Int,
    numberOfFreeRegistersNeeded: Int,
    registersToExclude: Collection<Int>,
    asOriginalInstruction: Boolean? = false,
    includeLiveBefore: Boolean = true,
    alsoLiveAt: Collection<Int> = emptyList(),
    localsAtStart: Boolean = true,
): List<Int> {
    val implementation = checkNotNull(implementation) { "Method has no implementation: $this" }

    // Code that jumps to other instructions must keep the registers live there,
    // and code that does not continue to index 0 can also use the parameter registers.
    if (localsAtStart && index == 0 && includeLiveBefore && alsoLiveAt.isEmpty()) {
        freeLocalRegistersAtStart(implementation.registerCount, numberOfFreeRegistersNeeded, registersToExclude)
            ?.let { return it }
    }

    // A mutable method keeps its liveness until it changes, so searches in between reuse it.
    val liveness = if (this is MutableMethod) registerLiveness else RegisterLiveness(this)
    val live = if (includeLiveBefore) {
        liveness.liveForInsertion(index, asOriginalInstruction)
    } else {
        liveness.liveAtHandlersOfInsertion(index, asOriginalInstruction)
    }
    alsoLiveAt.forEach { live.or(liveness.liveBefore(it)) }

    val excluded = registersToExclude.toSet()
    val searched = if (includeLiveBefore && index < liveness.instructionCount) {
        findFreeRegistersInternal(
            startIndex = index,
            numberOfFreeRegistersNeeded = numberOfFreeRegistersNeeded.coerceAtLeast(1),
            registersToExclude = registersToExclude,
            offsetArray = liveness.codeOffsets
        ).filter { !live.get(it) }
    } else {
        emptyList()
    }
    val searchedSet = searched.toSet()
    val others = (0 until implementation.registerCount).filter {
        !live.get(it) && it !in excluded && it !in searchedSet
    }

    // Use 4-bit registers first, but keep sorting stable among 4-bit vs not 4-bit.
    return (searched.distinct() + others).sortedWith { first, second ->
        val firstIsFourBit = first < 16
        val secondIsFourBit = second < 16
        if (firstIsFourBit == secondIsFourBit) {
            return@sortedWith 0
        }

        if (firstIsFourBit) -1 else 1
    }
}

/**
 * Code inserted at index 0 can overwrite any local register (a register below the parameter registers),
 * so no search is needed. The local registers hold no value when the method starts, and the verifier
 * rejects a method that reads a register that is not written on every path to the read. So no path
 * from index 0 reads a local register before writing it, even if a branch goes back to index 0.
 *
 * A try block can start at index 0, and its handler can read local registers. Code inserted in the
 * try block that throws reaches the handler before the original code writes those registers, so
 * leaving them out would not make the method verify. Code that does not throw does not reach the handler.
 *
 * @return The local registers not in [registersToExclude], lowest first,
 *         or null if there are fewer than [numberOfFreeRegistersNeeded].
 */
private fun Method.freeLocalRegistersAtStart(
    registerCount: Int,
    numberOfFreeRegistersNeeded: Int,
    registersToExclude: Collection<Int>
): List<Int>? {
    val excluded = registersToExclude.toSet()
    val locals = (0 until registerCount - numberOfParameterRegisters).filter { it !in excluded }
    return locals.takeIf { it.size >= numberOfFreeRegistersNeeded.coerceAtLeast(1) }
}

/**
 * Returns all free registers found starting from [startIndex]. Follows all branch and switch paths.
 *
 * This search does not follow exception handlers, so it can return a register that a handler
 * still reads. [orderedFreeRegisters] uses it only for the order of the registers.
 *
 * Paths are kept on a stack instead of searched recursively, because real methods can have
 * over a thousand branches in a row, and recursing once for each can overflow the thread stack.
 *
 * @param startIndex Inclusive starting index.
 * @param numberOfFreeRegistersNeeded The minimum free registers to ensure will be returned.
 * @param registersToExclude Registers to exclude from consideration.
 * @param offsetArray Map from instruction index to code offset.
 * @return List of all free registers found.
 */
private fun Method.findFreeRegistersInternal(
    startIndex: Int,
    numberOfFreeRegistersNeeded: Int,
    registersToExclude: Collection<Int>,
    offsetArray: IntArray
): List<Int> {
    val registerCount = checkNotNull(implementation) { "Method has no implementation: $this" }.registerCount
    check(numberOfFreeRegistersNeeded > 0) {
        "numberOfFreeRegistersNeeded must be greater than zero: $numberOfFreeRegistersNeeded"
    }

    fun Collection<Int>.numberOf4BitRegisters() = this.count { it < 16 }

    /**
     * The search of the path from [pathStartIndex] up to its first return or branch,
     * and then of each path after the branch.
     *
     * @param depth Branching depth. Zero means no branch has been followed yet.
     * @param excluded Registers used before this path.
     */
    class PathSearch(val pathStartIndex: Int, val depth: Int, excluded: Collection<Int>) {
        val freeRegisters = mutableSetOf<Int>()
        val usedRegisters = excluded.toMutableSet()
        var pathSearched = false

        // Where the paths after the branch at the end of this path start.
        var branchTargets = emptyList<Int>()
        var branchDepth = 0
        // The free registers of the paths after the branch searched so far, in the order of the targets.
        val branchFreeRegisters = mutableListOf<List<Int>>()

        fun branchTo(targets: List<Int>, depth: Int) {
            branchTargets = targets
            branchDepth = depth
        }
    }

    // The free registers found from each index a path started at, so each path is searched once.
    val foundFreeRegistersAtIndex = mutableMapOf<Int, Set<Int>>()
    // Cannot use MutableList because removeLast() crashes on older Android devices.
    val pathSearches = ArrayDeque<PathSearch>()
    // The free registers of the path whose search ended last, for the search that branched to it.
    var endedPathFreeRegisters: List<Int>? = null

    fun startPathSearch(index: Int, depth: Int, excluded: Collection<Int>) {
        check(index >= 0 && index < offsetArray.size) {
            "startIndex out of bounds: $index methodInstructionCount: ${offsetArray.size}"
        }

        val found = foundFreeRegistersAtIndex[index]
        if (found != null) {
            // A path from this index was already searched, or a loop led back to it.
            endedPathFreeRegisters = (found - excluded).toList()
            return
        }

        val search = PathSearch(index, depth, excluded)
        // The map holds this set, so registers added to it after exploring branches are also
        // available to later visits of this index. A loop back to this index while it is still
        // being explored sees only the registers found so far, which every path from here writes to.
        foundFreeRegistersAtIndex[index] = search.freeRegisters
        pathSearches.addLast(search)
    }

    fun endPathSearch() {
        endedPathFreeRegisters = pathSearches.removeLast().freeRegisters.toList()
    }

    // Searches the path up to its first return or branch.
    fun searchPath(search: PathSearch) {
        search.pathSearched = true
        val freeRegisters = search.freeRegisters
        val usedRegisters = search.usedRegisters

        for (i in search.pathStartIndex until offsetArray.size) {
            val instruction = getInstruction(i)
            val instructionRegisters = instruction.registersAccessed

            // Check for write-only registers.
            // 2addr opcodes always read the register they write to.
            val writeRegister = instruction.writeRegister
            if (writeRegister != null && instruction.opcode !in readModifyWriteOpcodes) {
                // A wide write replaces both registers of the pair.
                val writtenRegisters = if (instruction.opcode.setsWideRegister()) {
                    listOf(writeRegister, writeRegister + 1)
                } else {
                    listOf(writeRegister)
                }

                for (register in writtenRegisters) {
                    if (register in usedRegisters) continue

                    // Check if this register is ONLY written to (not also read)
                    // If it appears only once, it's write-only (to write).
                    // If it appears more than once, it's also read.
                    val occurrences = instructionRegisters.count { it == register }
                    if (occurrences > 1) continue

                    if (logFreeRegisterSearch) println(" found free register at $i: $register " +
                            "opcode: " + instruction.opcode + " reference: " + (instruction as? ReferenceInstruction)?.reference)
                    freeRegisters.add(register)
                    // If the requested number of free registers is found and this is not a branch,
                    // then no additional searching is needed.
                    // But if this is a branch, then this all free registers should be found
                    // because the intersection of free registers from different branches may be
                    // less than the requested number of registers.
                    if (search.depth == 0 && freeRegisters.numberOf4BitRegisters() >= numberOfFreeRegistersNeeded) {
                        return endPathSearch()
                    }
                }
            }

            // Mark all registers used by this instruction as "used".
            usedRegisters.addAll(instructionRegisters)

            // If we hit a return, all unused registers on this path are free.
            if (instruction.isReturnInstruction) {
                freeRegisters.addAll((0 until registerCount) - usedRegisters)
                if (logFreeRegisterSearch) println(" encountered return index: $i and found: $freeRegisters")
                return endPathSearch()
            }

            if (instruction.isSwitchInstruction) {
                if (logFreeRegisterSearch) println(" encountered switch index: $i opcode: " + instruction.opcode)
                val payloadIndex = getBranchTargetInstructionIndex(instruction, i, offsetArray)
                val payload = getInstruction(payloadIndex) as SwitchPayload

                // Case offsets are relative to the switch instruction, not the payload.
                val targetIndices = if (payload is BuilderSwitchPayload) {
                    payload.switchElements.map { it.target.location.index }
                } else {
                    payload.switchElements.map {
                        findInstructionIndexByOffset(offsetArray[i] + it.offset, offsetArray)
                    }
                } + (i + 1) // No case matched.

                return search.branchTo(targetIndices.distinct(), search.depth + 1)
            }

            if (instruction.isUnconditionalBranchInstruction) {
                if (logFreeRegisterSearch) println(" encountered unconditional branch index: $i opcode: " + instruction.opcode)

                // Continue searching from the go-to index.
                // Same depth since it's a continuation of single path.
                val targetIndex = getBranchTargetInstructionIndex(instruction, i, offsetArray)
                return search.branchTo(listOf(targetIndex), search.depth)
            }

            if (instruction.isConditionalBranchInstruction) {
                if (logFreeRegisterSearch) println(" encountered conditional branch index: $i opcode: " + instruction.opcode)

                // The branch target, then the fall through.
                val targetIndex = getBranchTargetInstructionIndex(instruction, i, offsetArray)
                return search.branchTo(listOf(targetIndex, i + 1), search.depth + 1)
            }
        }

        // A return or branch instruction will be encountered before all instructions can be iterated.
        // Some methods have switch payload instructions after the last actual instruction,
        // but these cannot be reached through normal control flow.
        throw IllegalArgumentException("Start index is outside normal control flow: ${search.pathStartIndex}")
    }

    startPathSearch(startIndex, 0, registersToExclude)

    while (pathSearches.isNotEmpty()) {
        val search = pathSearches.last()
        endedPathFreeRegisters?.let {
            // A path after the branch at the end of this path was searched.
            if (logFreeRegisterSearch) println(" branch path registers: $it")
            search.branchFreeRegisters.add(it)
            endedPathFreeRegisters = null
        }

        val searchedBranchCount = search.branchFreeRegisters.size
        if (!search.pathSearched) {
            searchPath(search)
        } else if (searchedBranchCount < search.branchTargets.size) {
            // The search copies the used registers, which no longer change after the path.
            startPathSearch(search.branchTargets[searchedBranchCount], search.branchDepth, search.usedRegisters)
        } else {
            // A register is free only if it is free on every path.
            val commonFreeRegisters = search.branchFreeRegisters
                .map { it.toSet() }
                .reduce { common, registers -> common intersect registers }
            if (logFreeRegisterSearch) println(" registers free on every branch path: $commonFreeRegisters")

            search.freeRegisters.addAll(commonFreeRegisters)
            endPathSearch()
        }
    }

    return endedPathFreeRegisters!!
}

/**
 * Returns an instruction index for a given branch instruction.
 *
 * @param instruction The branch instruction
 * @param index Current instruction index
 * @param offsetArray Array mapping instruction index to code offset.
 */
private fun Method.getBranchTargetInstructionIndex(
    instruction: Instruction,
    index: Int,
    offsetArray: IntArray
): Int {
    check (index >= 0 && index < offsetArray.size) {
        "Invalid index: $index"
    }
    val currentOffset = offsetArray[index]

    return when (instruction.opcode) {
        GOTO, GOTO_16, GOTO_32,
        IF_EQ, IF_NE, IF_LT, IF_GE, IF_GT, IF_LE,
        IF_EQZ, IF_NEZ, IF_LTZ, IF_GEZ, IF_GTZ, IF_LEZ,
        // Switch opcodes target the payload that holds the case targets.
        PACKED_SWITCH, SPARSE_SWITCH -> {
            // The code offset of a builder instruction is from the location it was added at last,
            // so the label of the target is used, which is also right for an instruction added twice.
            if (instruction is BuilderOffsetInstruction) return instruction.target.location.index

            val offset = (instruction as OffsetInstruction).codeOffset
            val targetOffset = currentOffset + offset
            // Find the instruction index at this offset.
            findInstructionIndexByOffset(targetOffset, offsetArray)
        }
        else -> throw IllegalStateException("Unsupported opcode: ${instruction.opcode}")
    }
}

/**
 * Finds the instruction index for a given code offset.
 *
 * @param targetOffset Target code offset in 16-bit units
 * @param offsetArray Array mapping instruction index to code offset.
 * @return Instruction index at the target offset.
 * @throws IllegalArgumentException If no instruction starts at the target offset.
 */
private fun Method.findInstructionIndexByOffset(
    targetOffset: Int,
    offsetArray: IntArray
): Int {
    // Code offsets increase with the instruction index, so binary search finds the target.
    val index = offsetArray.binarySearch(targetOffset)
    if (index >= 0) {
        return index
    }

    // Should never happen.
    // Code has been tested on hundreds of random methods on all instruction indices,
    // but maybe some weird code exists that this has overlooked.
    throw IllegalArgumentException("Could not find exact instruction offset for method: " +
            "$this at offset: $targetOffset. Please file a bug report in the Morphe patcher repo"
    )
}

/**
 * @return The registers used by this instruction.
 */
val Instruction.registersUsed: List<Int>
    get() = when (this) {
        is FiveRegisterInstruction -> {
            when (registerCount) {
                0 -> listOf()
                1 -> listOf(registerC)
                2 -> listOf(registerC, registerD)
                3 -> listOf(registerC, registerD, registerE)
                4 -> listOf(registerC, registerD, registerE, registerF)
                else -> listOf(registerC, registerD, registerE, registerF, registerG)
            }
        }

        is ThreeRegisterInstruction -> listOf(registerA, registerB, registerC)
        is TwoRegisterInstruction -> listOf(registerA, registerB)
        is OneRegisterInstruction -> listOf(registerA)
        is RegisterRangeInstruction -> (startRegister until (startRegister + registerCount)).toList()
        else -> emptyList()
    }

/**
 * A wide (long or double) value occupies the named register and the register after it.
 *
 * @return The registers used by this instruction, including the second register of each wide value.
 */
internal val Instruction.registersAccessed: List<Int>
    get() = registersUsed + wideRegisterOperands.map { it + 1 }

/**
 * Copies [registersAccessed] to [destination] from [start], without a list for each instruction.
 *
 * @return The end of the copied registers.
 */
internal fun Instruction.copyRegistersAccessed(destination: IntArray, start: Int): Int {
    var end = start
    when (this) {
        is FiveRegisterInstruction -> {
            val count = registerCount
            if (count > 0) destination[end++] = registerC
            if (count > 1) destination[end++] = registerD
            if (count > 2) destination[end++] = registerE
            if (count > 3) destination[end++] = registerF
            if (count > 4) destination[end++] = registerG
        }

        is ThreeRegisterInstruction -> {
            destination[end++] = registerA
            destination[end++] = registerB
            destination[end++] = registerC
        }

        is TwoRegisterInstruction -> {
            destination[end++] = registerA
            destination[end++] = registerB
        }

        is OneRegisterInstruction -> destination[end++] = registerA
        is RegisterRangeInstruction -> {
            val first = startRegister
            for (register in first until first + registerCount) destination[end++] = register
        }
    }

    val used = end - start
    val opcode = opcode
    for (position in 0 until minOf(used, 3)) {
        if (opcode.isWideOperand(position)) destination[end++] = destination[start + position] + 1
    }
    return end
}

/**
 * Register lists of method calls are not included, as they list both registers of a wide value.
 *
 * @return The registers of this instruction that hold a wide (long or double) value.
 *         The value also uses the register after each of them.
 */
internal val Instruction.wideRegisterOperands: List<Int>
    get() = registersUsed.filterIndexed { position, _ -> opcode.isWideOperand(position) }

/**
 * @return If the register at [position] of the registers of this opcode, in the order of
 *         [registersUsed], holds a wide (long or double) value.
 */
internal fun Opcode.isWideOperand(position: Int) = when (position) {
    0 -> setsWideRegister() || this in wideFirstRegisterReadOpcodes
    1 -> this in wideSecondRegisterOpcodes
    2 -> this in wideThirdRegisterOpcodes
    else -> false
}

/**
 * @return The register that is written to by this instruction,
 *         or NULL if this is not a write opcode.
 */
val Instruction.writeRegister: Int?
    get() {
        if (this.opcode !in writeOpcodes) {
            return null
        }
        if (this !is OneRegisterInstruction) {
            throw IllegalStateException("Not a write instruction: $this")
        }
        return registerA
    }

/**
 * Unlike [isUnconditionalBranchInstruction], this does not include unconditional goto.
 *
 * @return If this instruction is a conditional branch (multiple branch paths).
 */
internal val Instruction.isConditionalBranchInstruction: Boolean
    get() = this.opcode in conditionalBranchOpcodes

/**
 * @return If this instruction is a GOTO opcode.
 */
internal val Instruction.isUnconditionalBranchInstruction: Boolean
    get() = this.opcode in unconditionalBranchOpcodes

/**
* @return If this instruction is a switch opcode.
*/
internal val Instruction.isSwitchInstruction: Boolean
    get() = this.opcode in switchOpcodes

/**
 * @return If this instruction returns or throws.
 */
internal val Instruction.isReturnInstruction: Boolean
    get() = this.opcode in returnOpcodes
