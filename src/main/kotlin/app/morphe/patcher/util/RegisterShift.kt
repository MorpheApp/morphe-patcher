/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.util.smali.SMALI_API_LEVEL
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.builder.instruction.*
import com.android.tools.smali.dexlib2.iface.instruction.DualReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.CallSiteReference
import com.android.tools.smali.dexlib2.iface.reference.MethodProtoReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Moves every register from [firstShiftedRegister] up by [count]. Adding registers to a method moves
 * its parameter registers up, since they are always the last registers, so this makes the existing
 * code use the moved parameter registers. The registers from [firstShiftedRegister] to
 * `firstShiftedRegister + count - 1` are then not used by any shifted instruction.
 *
 * An instruction whose shifted registers do not fit its format is changed to a format
 * with larger register fields where one exists, such as `move` to `move/16`.
 */
internal class RegisterShift(private val firstShiftedRegister: Int, private val count: Int) {
    init {
        require(count > 0) { "Count must be greater than zero: $count" }
    }

    fun shift(register: Int) = if (register >= firstShiftedRegister) register + count else register

    /**
     * @return The instruction with shifted registers, which is the same instruction if it has no
     *         register to shift.
     * @throws RegisterShiftException If the shifted registers cannot be encoded in any format.
     */
    fun shift(instruction: BuilderInstruction): BuilderInstruction {
        checkWideValues(instruction)

        val registers = instruction.registersUsed
        if (registers.none { it >= firstShiftedRegister }) return instruction

        val opcode = instruction.opcode
        return when (instruction) {
            is BuilderInstruction11n -> {
                val a = shift(instruction.registerA)
                if (a < 16) {
                    BuilderInstruction11n(opcode, a, instruction.narrowLiteral)
                } else {
                    BuilderInstruction21s(Opcode.CONST_16, byte(a, instruction), instruction.narrowLiteral)
                }
            }

            is BuilderInstruction11x -> BuilderInstruction11x(opcode, byte(shift(instruction.registerA), instruction))

            is BuilderInstruction12x -> {
                val a = shift(instruction.registerA)
                val b = shift(instruction.registerB)
                if (a < 16 && b < 16) {
                    BuilderInstruction12x(opcode, a, b)
                } else when (opcode) {
                    Opcode.MOVE -> BuilderInstruction32x(Opcode.MOVE_16, a, b)
                    Opcode.MOVE_WIDE -> BuilderInstruction32x(Opcode.MOVE_WIDE_16, a, b)
                    Opcode.MOVE_OBJECT -> BuilderInstruction32x(Opcode.MOVE_OBJECT_16, a, b)
                    else -> {
                        // add-int/2addr vA, vB is the same as add-int vA, vA, vB.
                        val threeRegisterOpcode = opcode.withoutSuffix(TWO_ADDRESS_SUFFIX)
                            ?: throw RegisterShiftException(instruction)
                        BuilderInstruction23x(threeRegisterOpcode, byte(a, instruction), a, byte(b, instruction))
                    }
                }
            }

            is BuilderInstruction21c ->
                BuilderInstruction21c(opcode, byte(shift(instruction.registerA), instruction), instruction.reference)

            is BuilderInstruction21ih ->
                BuilderInstruction21ih(opcode, byte(shift(instruction.registerA), instruction), instruction.narrowLiteral)

            is BuilderInstruction21lh ->
                BuilderInstruction21lh(opcode, byte(shift(instruction.registerA), instruction), instruction.wideLiteral)

            is BuilderInstruction21s ->
                BuilderInstruction21s(opcode, byte(shift(instruction.registerA), instruction), instruction.narrowLiteral)

            is BuilderInstruction21t ->
                BuilderInstruction21t(opcode, byte(shift(instruction.registerA), instruction), instruction.target)

            is BuilderInstruction22b -> BuilderInstruction22b(
                opcode,
                byte(shift(instruction.registerA), instruction),
                byte(shift(instruction.registerB), instruction),
                instruction.narrowLiteral
            )

            is BuilderInstruction22c -> BuilderInstruction22c(
                opcode,
                nibble(shift(instruction.registerA), instruction),
                nibble(shift(instruction.registerB), instruction),
                instruction.reference
            )

            is BuilderInstruction22s -> {
                val a = shift(instruction.registerA)
                val b = shift(instruction.registerB)
                val literal = instruction.narrowLiteral
                if (a < 16 && b < 16) {
                    BuilderInstruction22s(opcode, a, b, literal)
                } else {
                    // The /lit8 opcodes have 8-bit registers, but an 8-bit literal.
                    val lit8Opcode = lit8Opcodes[opcode]
                    if (lit8Opcode == null || literal !in Byte.MIN_VALUE..Byte.MAX_VALUE) {
                        throw RegisterShiftException(instruction)
                    }
                    BuilderInstruction22b(lit8Opcode, byte(a, instruction), byte(b, instruction), literal)
                }
            }

            is BuilderInstruction22t -> BuilderInstruction22t(
                opcode,
                nibble(shift(instruction.registerA), instruction),
                nibble(shift(instruction.registerB), instruction),
                instruction.target
            )

            is BuilderInstruction22x -> {
                val a = shift(instruction.registerA)
                val b = shift(instruction.registerB)
                if (a < 256) {
                    BuilderInstruction22x(opcode, a, b)
                } else {
                    // move/from16 vAA, vBBBB to move/16 vAAAA, vBBBB.
                    val sixteenBitOpcode = opcode.withoutSuffix("/from16")?.let { it.withSuffix("/16") }
                        ?: throw RegisterShiftException(instruction)
                    BuilderInstruction32x(sixteenBitOpcode, a, b)
                }
            }

            is BuilderInstruction23x -> BuilderInstruction23x(
                opcode,
                byte(shift(instruction.registerA), instruction),
                byte(shift(instruction.registerB), instruction),
                byte(shift(instruction.registerC), instruction)
            )

            is BuilderInstruction31c ->
                BuilderInstruction31c(opcode, byte(shift(instruction.registerA), instruction), instruction.reference)

            is BuilderInstruction31i ->
                BuilderInstruction31i(opcode, byte(shift(instruction.registerA), instruction), instruction.narrowLiteral)

            is BuilderInstruction31t ->
                BuilderInstruction31t(opcode, byte(shift(instruction.registerA), instruction), instruction.target)

            is BuilderInstruction32x ->
                BuilderInstruction32x(opcode, shift(instruction.registerA), shift(instruction.registerB))

            is BuilderInstruction35c -> {
                val shifted = registers.map(::shift)
                if (shifted.all { it < 16 }) {
                    val r = shifted + List(5 - shifted.size) { 0 }
                    BuilderInstruction35c(opcode, shifted.size, r[0], r[1], r[2], r[3], r[4], instruction.reference)
                } else {
                    BuilderInstruction3rc(rangeOpcode(instruction), rangeStart(shifted, instruction), shifted.size, instruction.reference)
                }
            }

            is BuilderInstruction45cc -> {
                val shifted = registers.map(::shift)
                if (shifted.all { it < 16 }) {
                    val r = shifted + List(5 - shifted.size) { 0 }
                    BuilderInstruction45cc(
                        opcode, shifted.size, r[0], r[1], r[2], r[3], r[4],
                        instruction.reference, instruction.reference2
                    )
                } else {
                    BuilderInstruction4rcc(
                        rangeOpcode(instruction), rangeStart(shifted, instruction), shifted.size,
                        instruction.reference, instruction.reference2
                    )
                }
            }

            is BuilderInstruction3rc -> BuilderInstruction3rc(
                opcode, shiftRange(instruction), instruction.registerCount, instruction.reference
            )

            is BuilderInstruction4rcc -> BuilderInstruction4rcc(
                opcode, shiftRange(instruction), instruction.registerCount,
                instruction.reference, instruction.reference2
            )

            is BuilderInstruction51l ->
                BuilderInstruction51l(opcode, byte(shift(instruction.registerA), instruction), instruction.wideLiteral)

            // Odex only instructions, and anything not known.
            else -> throw RegisterShiftException(instruction)
        }
    }

    /**
     * A wide value uses two registers, and both must move together. The registers of a wide value that
     * start right below [firstShiftedRegister] would be split apart, and the instruction cannot
     * tell that its second register moved.
     */
    private fun checkWideValues(instruction: BuilderInstruction) {
        if (instruction is BuilderSwitchPayload) return

        if (instruction.wideRegisterOperands.any { it == firstShiftedRegister - 1 }) {
            throw RegisterShiftException(instruction, "a wide value uses the registers on both sides of the shift")
        }

        val registers = instruction.registersUsed
        wideArgumentPositions(instruction).forEach { position ->
            val low = registers.getOrNull(position) ?: return@forEach
            val high = registers.getOrNull(position + 1) ?: return@forEach
            if (shift(high) != shift(low) + 1) {
                throw RegisterShiftException(instruction, "a wide argument uses the registers on both sides of the shift")
            }
        }
    }

    private fun shiftRange(instruction: BuilderInstruction): Int {
        instruction as RegisterRangeInstruction
        val start = instruction.startRegister
        val end = start + instruction.registerCount - 1
        if (start < firstShiftedRegister && end >= firstShiftedRegister) {
            throw RegisterShiftException(instruction, "the register range includes registers on both sides of the shift")
        }
        return shift(start)
    }

    private fun rangeStart(registers: List<Int>, instruction: BuilderInstruction): Int {
        if (registers.zipWithNext().any { (first, second) -> second != first + 1 }) {
            throw RegisterShiftException(instruction)
        }
        return registers.first()
    }

    private fun rangeOpcode(instruction: BuilderInstruction) =
        instruction.opcode.withSuffix("/range") ?: throw RegisterShiftException(instruction)

    private fun nibble(register: Int, instruction: BuilderInstruction): Int {
        if (register >= 16) throw RegisterShiftException(instruction)
        return register
    }

    private fun byte(register: Int, instruction: BuilderInstruction): Int {
        if (register >= 256) throw RegisterShiftException(instruction)
        return register
    }

    internal companion object {
        const val TWO_ADDRESS_SUFFIX = "/2addr"

        // The default opcodes do not have the range calls of invoke-polymorphic and invoke-custom.
        private val opcodes = Opcodes.forApi(SMALI_API_LEVEL)

        fun Opcode.withSuffix(suffix: String): Opcode? = opcodes.getOpcodeByName(name + suffix)

        fun Opcode.withoutSuffix(suffix: String): Opcode? =
            if (name.endsWith(suffix)) opcodes.getOpcodeByName(name.removeSuffix(suffix)) else null

        /**
         * The /lit8 opcode for each /lit16 opcode.
         */
        val lit8Opcodes: Map<Opcode, Opcode> = mapOf(
            Opcode.ADD_INT_LIT16 to Opcode.ADD_INT_LIT8,
            Opcode.RSUB_INT to Opcode.RSUB_INT_LIT8,
            Opcode.MUL_INT_LIT16 to Opcode.MUL_INT_LIT8,
            Opcode.DIV_INT_LIT16 to Opcode.DIV_INT_LIT8,
            Opcode.REM_INT_LIT16 to Opcode.REM_INT_LIT8,
            Opcode.AND_INT_LIT16 to Opcode.AND_INT_LIT8,
            Opcode.OR_INT_LIT16 to Opcode.OR_INT_LIT8,
            Opcode.XOR_INT_LIT16 to Opcode.XOR_INT_LIT8
        )

        private val staticInvokeOpcodes = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

        /**
         * @return The positions in the register list of a method call that hold
         *         the first register of a wide (long or double) argument.
         */
        fun wideArgumentPositions(instruction: BuilderInstruction): List<Int> {
            val reference = (instruction as? ReferenceInstruction)?.reference ?: return emptyList()
            val (hasReceiver, parameterTypes) = when {
                instruction is DualReferenceInstruction && instruction.reference2 is MethodProtoReference ->
                    true to (instruction.reference2 as MethodProtoReference).parameterTypes
                reference is MethodReference ->
                    (instruction.opcode !in staticInvokeOpcodes) to reference.parameterTypes
                reference is CallSiteReference -> false to reference.methodProto.parameterTypes
                else -> return emptyList()
            }

            val positions = mutableListOf<Int>()
            var position = if (hasReceiver) 1 else 0
            parameterTypes.forEach { type ->
                val typeString = type.toString()
                if (typeString == "J" || typeString == "D") {
                    positions += position
                    position += 2
                } else {
                    position += 1
                }
            }
            return positions
        }
    }
}

/**
 * The registers of an instruction cannot be shifted.
 */
internal class RegisterShiftException(
    instruction: BuilderInstruction,
    reason: String = "the shifted registers do not fit the instruction"
) : Exception("Cannot shift the registers of ${instruction.opcode.name} ${instruction.registersUsed}: $reason")
