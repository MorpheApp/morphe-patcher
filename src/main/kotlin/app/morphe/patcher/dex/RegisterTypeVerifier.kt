/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import app.morphe.patcher.dex.ClassHierarchy.Companion.OBJECT_TYPE
import app.morphe.patcher.dex.ClassHierarchy.Companion.memberOf
import app.morphe.patcher.dex.RegisterType.Conflict
import app.morphe.patcher.dex.RegisterType.Constant
import app.morphe.patcher.dex.RegisterType.Reference
import app.morphe.patcher.dex.RegisterType.Single
import app.morphe.patcher.dex.RegisterType.SingleType
import app.morphe.patcher.dex.RegisterType.Uninitialized
import app.morphe.patcher.dex.RegisterType.Unknown
import app.morphe.patcher.dex.RegisterType.Unset
import app.morphe.patcher.dex.RegisterType.Wide
import app.morphe.patcher.dex.RegisterType.WideType
import app.morphe.patcher.util.FreeRegisterProvider.Companion.conditionalBranchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.switchOpcodes
import app.morphe.patcher.util.FreeRegisterProvider.Companion.unconditionalBranchOpcodes
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcode.*
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.DualReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.ArrayPayload
import com.android.tools.smali.dexlib2.iface.reference.CallSiteReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodProtoReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.BitSet
import java.util.EnumMap
import java.util.TreeMap

/**
 * An instruction that uses a register which does not hold what the instruction needs.
 *
 * @param description The problem in words, for the report.
 * @param cause The problem without the position of the instruction and the numbers of the registers, which are
 * different after a patch added code to the method.
 */
internal class RegisterTypeProblem(val description: String, val cause: String)

/**
 * Checks what each register of a method holds where an instruction uses it, with the rules of the verifier of
 * ART (`art/runtime/verifier/method_verifier.cc`). A device rejects the class of a method with a problem, and
 * the app fails with a `VerifyError` once it uses that class.
 *
 * As in ART, the instructions are followed from the start of the method through every branch, `switch` and
 * exception handler, and where paths meet, a register holds what the values of all paths have in common.
 * Code that no path leads to is not checked.
 *
 * Only what every version of Android since 8.0 rejects is a problem. What ART merely checks again when the code
 * runs is not, such as a class that does not exist, or unbalanced locks.
 */
internal class RegisterTypeVerifier(private val classes: ClassHierarchy) {
    /**
     * @return The problems of [method] in the order of its instructions, with at most one for each instruction.
     */
    fun findProblems(method: Method): List<RegisterTypeProblem> {
        val implementation = method.implementation ?: return emptyList()
        // Android never runs the code of a class that it has itself.
        if (classes.isPlatformClass(method.definingClass)) return emptyList()
        return MethodFlow(method, implementation).findProblems()
    }

    private class Registers(val types: Array<RegisterType>, var isThisInitialized: Boolean) {
        fun copy() = Registers(types.copyOf(), isThisInitialized)
    }

    private inner class MethodFlow(private val method: Method, implementation: MethodImplementation) {
        private val instructions: List<Instruction> = implementation.instructions.toList()
        private val codeOffsets = IntArray(instructions.size)
        private val tryBlocks = implementation.tryBlocks
        private val isConstructor = method.name == "<init>"

        /** The instructions that can run after another one than the one before them. */
        private val isTarget = BitSet(instructions.size)

        /** What the registers hold before each instruction of [isTarget] that was reached. */
        private val registersAtTarget = arrayOfNulls<Registers>(instructions.size)

        /** The instructions that must be checked, again if the registers changed since the last time. */
        private val pending = BitSet(instructions.size)

        private val problems = TreeMap<Int, RegisterTypeProblem>()

        /** The instruction that is checked, and what the registers hold there. */
        private var index = 0
        private var registers = Registers(Array(implementation.registerCount) { Unset }, isThisInitialized = !isConstructor)

        /** What the registers hold if the branch of the instruction is taken or not taken, if that makes a difference. */
        private var registersAtBranch: Registers? = null
        private var registersWithoutBranch: Registers? = null

        init {
            var codeOffset = 0
            instructions.forEachIndexed { i, instruction ->
                codeOffsets[i] = codeOffset
                codeOffset += instruction.codeUnits
            }
        }

        fun findProblems(): List<RegisterTypeProblem> {
            if (instructions.isEmpty() || !setParameters()) return problems.values.toList()
            findTargets()

            registersAtTarget[0] = registers.copy()
            pending.set(0)
            var start = 0
            while (true) {
                // The next instruction comes first, as only the registers of targets are kept. Going through the
                // rest in order means that a loop is only checked again after all of its branches.
                index = pending.nextSetBit(start)
                if (index < 0) {
                    if (start == 0) break
                    start = 0
                    continue
                }
                pending.clear(index)
                registersAtTarget[index]?.let { registers = it.copy() }
                start = checkInstruction()
            }
            return problems.values.toList()
        }

        private fun setParameters(): Boolean {
            val types = ArrayList<RegisterType>()
            if (!AccessFlags.STATIC.isSet(method.accessFlags)) {
                types += if (isConstructor) {
                    Uninitialized(method.definingClass, RegisterType.THIS)
                } else {
                    Reference(method.definingClass)
                }
            }
            method.parameterTypes.forEach { parameterType ->
                val type = RegisterType.of(parameterType) ?: return@forEach
                types += type
                if (type is Wide) types += type.secondHalf
            }

            val registerCount = registers.types.size
            if (types.size > registerCount) {
                addProblem("The method has $registerCount registers, but its parameters need ${types.size}")
                return false
            }
            types.forEachIndexed { i, type -> registers.types[registerCount - types.size + i] = type }
            return true
        }

        private fun findTargets() {
            instructions.forEachIndexed { i, instruction ->
                if (instruction is OffsetInstruction && instruction.opcode != FILL_ARRAY_DATA) {
                    targetsOf(i).forEach { if (it >= 0) isTarget.set(it) }
                }
            }
            tryBlocks.forEach { tryBlock ->
                tryBlock.exceptionHandlers.forEach { handler ->
                    val target = indexAt(handler.handlerCodeAddress)
                    if (target >= 0) isTarget.set(target)
                }
            }
        }

        /** @return The index of the instruction, or a negative number if none starts at the offset. */
        private fun indexAt(codeOffset: Int) = codeOffsets.binarySearch(codeOffset)

        private fun payloadOf(instructionIndex: Int): Instruction? {
            val instruction = instructions[instructionIndex] as OffsetInstruction
            return instructions.getOrNull(indexAt(codeOffsets[instructionIndex] + instruction.codeOffset))
        }

        /** @return The indexes of the instructions that the branch or switch at [instructionIndex] jumps to. */
        private fun targetsOf(instructionIndex: Int): List<Int> {
            val instruction = instructions[instructionIndex]
            val codeOffset = codeOffsets[instructionIndex]
            if (instruction.opcode !in switchOpcodes) {
                return listOf(indexAt(codeOffset + (instruction as OffsetInstruction).codeOffset))
            }
            val payload = payloadOf(instructionIndex) as? SwitchPayload ?: return listOf(-1)
            return payload.switchElements.map { indexAt(codeOffset + it.offset) }
        }

        /**
         * Checks the instruction, and passes what the registers hold on to every instruction that can run after it.
         *
         * @return The index to look for the next pending instruction from.
         */
        private fun checkInstruction(): Int {
            val instruction = instructions[index]
            val opcode = instruction.opcode
            if (opcode.format.isPayloadFormat) {
                addProblem("The code at instruction $index runs into the data of a switch or array")
                return index
            }

            // What the instruction changes is not seen by a handler. ART treats monitor-exit as if it cannot fail.
            if (tryBlocks.isNotEmpty() && opcode != MONITOR_EXIT && (opcode.canThrow() || opcode == FILL_ARRAY_DATA)) {
                handlersAt(codeOffsets[index]).forEach { continueAt(it, registers) }
            }

            registersAtBranch = null
            registersWithoutBranch = null
            check(instruction)

            if (opcode in unconditionalBranchOpcodes || opcode in conditionalBranchOpcodes || opcode in switchOpcodes) {
                targetsOf(index).forEach { branchTo(it, registersAtBranch ?: registers) }
            }
            if (!opcode.canContinue()) return index

            val next = index + 1
            when {
                next == instructions.size -> addProblem("The code runs past instruction $index, which is the last one")
                instructions[next].opcode == MOVE_EXCEPTION -> addProblem(
                    "Instruction $index leads to move-exception, which can only be used at the start of an exception handler"
                )
                isTarget[next] -> continueAt(next, registersWithoutBranch ?: registers)
                else -> {
                    registersWithoutBranch?.let { registers = it }
                    pending.set(next)
                }
            }
            return next
        }

        private fun handlersAt(codeOffset: Int): List<Int> = tryBlocks
            .firstOrNull { codeOffset >= it.startCodeAddress && codeOffset < it.startCodeAddress + it.codeUnitCount }
            ?.exceptionHandlers?.map { indexAt(it.handlerCodeAddress) }?.filter { it >= 0 }
            .orEmpty()

        private fun branchTo(target: Int, registers: Registers) {
            val opcode = instructions.getOrNull(target)?.opcode
            when {
                opcode == null -> addProblem("${describeInstruction()} jumps to an offset where no instruction starts")
                opcode == MOVE_EXCEPTION || opcode in moveResultOpcodes ->
                    addProblem("${describeInstruction()} jumps to ${opcode.name}, which is only valid after what it moves")
                else -> continueAt(target, registers)
            }
        }

        /** Merges [registers] into what the registers hold at the target, which is checked again if that changes. */
        private fun continueAt(target: Int, registers: Registers) {
            val atTarget = registersAtTarget[target]
            if (atTarget == null) {
                registersAtTarget[target] = registers.copy()
                pending.set(target)
                return
            }

            for (register in atTarget.types.indices) {
                val type = atTarget.types[register]
                val merged = merge(type, registers.types[register])
                if (merged != type) {
                    atTarget.types[register] = merged
                    pending.set(target)
                }
            }
            if (atTarget.isThisInitialized && !registers.isThisInitialized) {
                atTarget.isThisInitialized = false
                pending.set(target)
            }
        }

        private fun check(instruction: Instruction) {
            when (val opcode = instruction.opcode) {
                MOVE, MOVE_FROM16, MOVE_16 ->
                    checkMove(instruction as TwoRegisterInstruction, "an int or float") { it.isInt || it.isFloat }
                MOVE_OBJECT, MOVE_OBJECT_FROM16, MOVE_OBJECT_16 ->
                    checkMove(instruction as TwoRegisterInstruction, "an object") { it.isObject }
                MOVE_WIDE, MOVE_WIDE_FROM16, MOVE_WIDE_16 -> checkMoveWide(instruction as TwoRegisterInstruction)
                MOVE_RESULT, MOVE_RESULT_WIDE, MOVE_RESULT_OBJECT -> checkMoveResult(instruction as OneRegisterInstruction)
                MOVE_EXCEPTION -> set((instruction as OneRegisterInstruction).registerA, caughtType())

                RETURN_VOID, RETURN, RETURN_WIDE, RETURN_OBJECT -> checkReturn(instruction)
                THROW -> expect((instruction as OneRegisterInstruction).registerA, throwable)

                CONST_4, CONST_16, CONST, CONST_HIGH16 -> {
                    val value = (instruction as NarrowLiteralInstruction).narrowLiteral
                    set((instruction as OneRegisterInstruction).registerA, Constant(value, value))
                }
                CONST_WIDE_16, CONST_WIDE_32, CONST_WIDE, CONST_WIDE_HIGH16 ->
                    set((instruction as OneRegisterInstruction).registerA, Wide(WideType.CONSTANT))
                CONST_STRING, CONST_STRING_JUMBO, CONST_CLASS, CONST_METHOD_HANDLE, CONST_METHOD_TYPE ->
                    set((instruction as OneRegisterInstruction).registerA, constantObjects.getValue(opcode))

                MONITOR_ENTER, MONITOR_EXIT -> {
                    val register = (instruction as OneRegisterInstruction).registerA
                    if (!held(register).isObject) addRegisterProblem("an object", register)
                }
                CHECK_CAST -> {
                    val register = (instruction as OneRegisterInstruction).registerA
                    expect(register, anyObject)
                    set(register, Reference(typeOf(instruction)))
                }
                INSTANCE_OF -> {
                    expect((instruction as TwoRegisterInstruction).registerB, anyObject)
                    set(instruction.registerA, Single(SingleType.BOOLEAN))
                }

                NEW_INSTANCE -> {
                    val created = Uninitialized(typeOf(instruction), index)
                    // An object of a previous run of the instruction can no longer be told apart from the new one.
                    replaceAll(created, Conflict)
                    set((instruction as OneRegisterInstruction).registerA, created)
                }
                NEW_ARRAY -> {
                    expect((instruction as TwoRegisterInstruction).registerB, RegisterType.INT)
                    set(instruction.registerA, Reference(typeOf(instruction)))
                }
                FILLED_NEW_ARRAY, FILLED_NEW_ARRAY_RANGE -> {
                    val elementType = RegisterType.of(typeOf(instruction).substring(1))
                    if (elementType != null) instruction.registersUsed.forEach { expect(it, elementType) }
                }
                FILL_ARRAY_DATA -> checkFillArray(instruction as OneRegisterInstruction)
                ARRAY_LENGTH -> {
                    heldArray((instruction as TwoRegisterInstruction).registerB)
                    set(instruction.registerA, RegisterType.INT)
                }

                PACKED_SWITCH, SPARSE_SWITCH -> expect((instruction as OneRegisterInstruction).registerA, RegisterType.INT)
                IF_EQ, IF_NE -> checkIfEqual(instruction as TwoRegisterInstruction)
                IF_LT, IF_GE, IF_GT, IF_LE -> {
                    expect((instruction as TwoRegisterInstruction).registerA, RegisterType.INT)
                    expect(instruction.registerB, RegisterType.INT)
                }
                IF_EQZ, IF_NEZ -> {
                    val register = (instruction as OneRegisterInstruction).registerA
                    if (held(register).let { !it.isInt && !it.isObject }) addRegisterProblem("an int or object", register)
                    applyInstanceOf(instruction)
                }
                IF_LTZ, IF_GEZ, IF_GTZ, IF_LEZ -> expect((instruction as OneRegisterInstruction).registerA, RegisterType.INT)

                AGET, AGET_WIDE, AGET_OBJECT, AGET_BOOLEAN, AGET_BYTE, AGET_CHAR, AGET_SHORT ->
                    checkArrayAccess(instruction as ThreeRegisterInstruction, isPut = false)
                APUT, APUT_WIDE, APUT_OBJECT, APUT_BOOLEAN, APUT_BYTE, APUT_CHAR, APUT_SHORT ->
                    checkArrayAccess(instruction as ThreeRegisterInstruction, isPut = true)
                IGET, IGET_WIDE, IGET_OBJECT, IGET_BOOLEAN, IGET_BYTE, IGET_CHAR, IGET_SHORT,
                SGET, SGET_WIDE, SGET_OBJECT, SGET_BOOLEAN, SGET_BYTE, SGET_CHAR, SGET_SHORT ->
                    checkFieldAccess(instruction as OneRegisterInstruction, isPut = false)
                IPUT, IPUT_WIDE, IPUT_OBJECT, IPUT_BOOLEAN, IPUT_BYTE, IPUT_CHAR, IPUT_SHORT,
                SPUT, SPUT_WIDE, SPUT_OBJECT, SPUT_BOOLEAN, SPUT_BYTE, SPUT_CHAR, SPUT_SHORT ->
                    checkFieldAccess(instruction as OneRegisterInstruction, isPut = true)

                INVOKE_VIRTUAL, INVOKE_SUPER, INVOKE_DIRECT, INVOKE_STATIC, INVOKE_INTERFACE,
                INVOKE_VIRTUAL_RANGE, INVOKE_SUPER_RANGE, INVOKE_DIRECT_RANGE, INVOKE_STATIC_RANGE, INVOKE_INTERFACE_RANGE,
                INVOKE_POLYMORPHIC, INVOKE_POLYMORPHIC_RANGE, INVOKE_CUSTOM, INVOKE_CUSTOM_RANGE ->
                    checkInvoke(instruction as ReferenceInstruction)

                else -> arithmetic[opcode]?.let { checkArithmetic(instruction as TwoRegisterInstruction, it) }
            }
        }

        private inline fun checkMove(
            instruction: TwoRegisterInstruction,
            expected: String,
            isExpected: (RegisterType) -> Boolean
        ) {
            val held = held(instruction.registerB)
            // Values that cannot be used can still be moved.
            if (held != Conflict && !isExpected(held)) addRegisterProblem(expected, instruction.registerB)
            set(instruction.registerA, held(instruction.registerB))
        }

        private fun checkMoveWide(instruction: TwoRegisterInstruction) {
            val held = held(instruction.registerB)
            if (!isWide(instruction.registerB)) addWideProblem("a long or double", instruction.registerB)
            set(instruction.registerA, if (held is Wide) held else Unknown)
            if (held !is Wide) set(instruction.registerA + 1, Unknown)
        }

        private fun checkMoveResult(instruction: OneRegisterInstruction) {
            val opcode = instruction.opcode
            // The previous instruction always runs before this one, which cannot be the target of a jump.
            val previous = instructions.getOrNull(index - 1)
            val resultType = previous?.let(::resultTypeOf)
            val result = resultType?.let { RegisterType.of(it) }
            val isExpected = when (opcode) {
                MOVE_RESULT_OBJECT -> result is Reference
                MOVE_RESULT_WIDE -> result is Wide
                else -> result is Single
            }
            if (!isExpected) {
                val actual = when {
                    previous == null -> "is the first instruction"
                    resultType == null -> "follows ${describe(previous)}, which has no result"
                    else -> "follows ${describe(previous)}, whose result is $resultType"
                }
                addProblem("${opcode.name} at instruction $index $actual", "${opcode.name} $actual")
            }
            set(instruction.registerA, if (isExpected) result!! else Unknown)
            if (!isExpected && opcode == MOVE_RESULT_WIDE) set(instruction.registerA + 1, Unknown)
        }

        /** @return The type of what a move-result after the instruction moves, or null if there is nothing to move. */
        private fun resultTypeOf(instruction: Instruction): String? = when {
            !instruction.opcode.setsResult() -> null
            instruction is DualReferenceInstruction -> (instruction.reference2 as MethodProtoReference).returnType
            else -> when (val reference = (instruction as ReferenceInstruction).reference) {
                is MethodReference -> reference.returnType
                is CallSiteReference -> reference.methodProto.returnType
                is TypeReference -> reference.type
                else -> null
            }
        }

        /** @return What an exception handler that starts at the instruction catches. */
        private fun caughtType(): RegisterType {
            var caught: RegisterType? = null
            for (tryBlock in tryBlocks) {
                for (handler in tryBlock.exceptionHandlers) {
                    if (handler.handlerCodeAddress != codeOffsets[index]) continue
                    val type = Reference(handler.exceptionType ?: THROWABLE_TYPE)
                    if (!classes.isAssignable(type.type, THROWABLE_TYPE)) {
                        addProblem("The exception handler at instruction $index catches $type, which is not a Throwable")
                    }
                    caught = caught?.let { merge(it, type) } ?: type
                }
            }
            if (caught == null) addProblem("move-exception at instruction $index is not the start of an exception handler")
            return caught ?: Unknown
        }

        private fun checkReturn(instruction: Instruction) {
            if (isConstructor && !registers.isThisInitialized) {
                addProblem("The constructor returns at instruction $index without calling another constructor")
            }

            val expected = RegisterType.of(method.returnType)
            val isExpected = when (instruction.opcode) {
                RETURN_VOID -> expected == null
                RETURN_OBJECT -> expected is Reference
                RETURN_WIDE -> expected is Wide
                else -> expected is Single
            }
            if (!isExpected) {
                addProblem(
                    "${describeInstruction()} is used in a method that returns ${method.returnType}",
                    "${instruction.opcode.name} for ${method.returnType}"
                )
                return
            }
            if (expected == null) return

            val register = (instruction as OneRegisterInstruction).registerA
            val held = held(register)
            // Only a return checks the range of the value. An int is accepted, but not another type that does not fit.
            if (expected is Single && expected.isInt && held.isInt && held != RegisterType.INT) {
                if (!fits(held, expected.type) && !(expected.type == SingleType.BOOLEAN && held == byteType)) {
                    addRegisterProblem("$expected", register)
                }
            } else {
                expect(register, expected)
            }
        }

        private fun checkFillArray(instruction: OneRegisterInstruction) {
            val array = heldArray(instruction.registerA) ?: return
            val elementWidth = elementWidths[array.substring(1)]
            val payload = payloadOf(index) as? ArrayPayload
            if (elementWidth == null || elementWidth != payload?.elementWidth) {
                addRegisterProblem("an array with elements of ${payload?.elementWidth} bytes", instruction.registerA)
            }
        }

        private fun checkIfEqual(instruction: TwoRegisterInstruction) {
            val first = held(instruction.registerA)
            val second = held(instruction.registerB)
            if (first == Unknown || second == Unknown) return
            if (first.isInt && second.isInt || first.isObject && second.isObject) return
            addProblem(
                "${describeInstruction()} needs two ints or two objects in v${instruction.registerA} and " +
                    "v${instruction.registerB}, which hold $first and $second",
                "${instruction.opcode.name}: $first and $second"
            )
        }

        /**
         * After an instance-of, ART knows the type of the object where the condition is met. It only looks at
         * an instance-of right before the condition, and at a move of the object right before that.
         */
        private fun applyInstanceOf(condition: OneRegisterInstruction) {
            val instanceOf = instructions.getOrNull(index - 1) as? TwoRegisterInstruction ?: return
            if (instanceOf.opcode != INSTANCE_OF || isTarget[index]) return
            val register = instanceOf.registerB
            if (instanceOf.registerA != condition.registerA || instanceOf.registerA == register) return

            val type = typeOf(instanceOf)
            val held = held(register)
            if (held !is Reference && (held !is Constant || !held.isNull)) return
            if (!classes.canNarrow((held as? Reference)?.type, type)) return

            val narrowed = registers.copy()
            narrowed.types[register] = Reference(type)
            val move = instructions.getOrNull(index - 2)
            if (!isTarget[index - 1] && move is TwoRegisterInstruction && move.opcode in moveObjectOpcodes &&
                move.registerA == register && move.registerB != instanceOf.registerA
            ) {
                narrowed.types[move.registerB] = Reference(type)
            }
            if (condition.opcode == IF_NEZ) registersAtBranch = narrowed else registersWithoutBranch = narrowed
        }

        private fun checkArrayAccess(instruction: ThreeRegisterInstruction, isPut: Boolean) {
            expect(instruction.registerC, RegisterType.INT)

            val value = instruction.registerA
            val array = heldArray(instruction.registerB)
            val elementType = array?.substring(1)
            val accessedTypes = accessedTypes.getValue(instruction.opcode)
            if (elementType != null && elementType[0] !in accessedTypes) {
                addRegisterProblem("an array that ${instruction.opcode.name} can access", instruction.registerB)
            }
            if (isPut) {
                when {
                    elementType == null || elementType[0] !in accessedTypes -> {}
                    // The type of an object is checked when it is stored.
                    instruction.opcode == APUT_OBJECT -> expect(value, anyObject)
                    else -> RegisterType.of(elementType)?.let { expect(value, it) }
                }
            } else {
                val element = elementType?.let { RegisterType.of(it) } ?: Unknown
                set(value, element)
                if (element == Unknown && instruction.opcode == AGET_WIDE) set(value + 1, Unknown)
            }
        }

        private fun checkFieldAccess(instruction: OneRegisterInstruction, isPut: Boolean) {
            val field = (instruction as ReferenceInstruction).reference as FieldReference
            if (instruction is TwoRegisterInstruction) checkFieldOwner(instruction.registerB, field)

            if (field.type[0] !in accessedTypes.getValue(instruction.opcode)) {
                addProblem("${describeInstruction()} accesses a field of a type it is not for", describe(instruction))
            }
            val type = RegisterType.of(field.type) ?: return
            if (isPut) expect(instruction.registerA, type) else set(instruction.registerA, type)
        }

        private fun checkFieldOwner(register: Int, field: FieldReference) {
            val held = held(register)
            if (held is Uninitialized) {
                // A constructor can use the fields of its own class before it calls another constructor.
                val isOwnField = held.isThis && field.definingClass == method.definingClass &&
                    classes.declaringClassOf(field.definingClass, memberOf(field)) == method.definingClass
                if (!isOwnField) addRegisterProblem("an initialized ${field.definingClass}", register)
            } else {
                expectOwner(register, field.definingClass) { memberOf(field) }
            }
        }

        private fun checkInvoke(instruction: ReferenceInstruction) {
            val reference = instruction.reference
            val parameterTypes = when {
                instruction is DualReferenceInstruction -> (instruction.reference2 as MethodProtoReference).parameterTypes
                reference is CallSiteReference -> reference.methodProto.parameterTypes
                else -> (reference as MethodReference).parameterTypes
            }.map { RegisterType.of(it) ?: Unknown }

            val method = (reference as? MethodReference)?.takeIf { instruction.opcode !in invokeStaticOpcodes }
            val arguments = instruction.registersUsed
            var position = if (method == null) 0 else 1
            val registerCount = position + parameterTypes.sumOf { type -> if (type is Wide) 2L else 1L }.toInt()
            if (arguments.size != registerCount) {
                addProblem(
                    "${describeInstruction()} needs $registerCount registers, but passes ${arguments.size}",
                    "${describe(instruction)} with ${arguments.size} registers"
                )
            } else {
                if (method != null) checkReceiver(instruction.opcode, arguments[0], method)
                for (type in parameterTypes) {
                    val register = arguments[position]
                    if (type is Wide && arguments[position + 1] != register + 1) {
                        addProblem(
                            "${describeInstruction()} needs a pair of registers for a ${type.type.description}, " +
                                "but passes v$register and v${arguments[position + 1]}",
                            "${describe(instruction)} without a pair"
                        )
                    } else {
                        expect(register, type)
                    }
                    position += if (type is Wide) 2 else 1
                }
            }
            if (method?.name == "<init>" && arguments.isNotEmpty()) initialize(held(arguments[0]))
        }

        private fun checkReceiver(opcode: Opcode, register: Int, method: MethodReference) {
            val held = held(register)
            when {
                method.name == "<init>" -> when {
                    held == Unknown -> {}
                    held !is Uninitialized ->
                        addRegisterProblem("a ${method.definingClass} whose constructor was not called yet", register)
                    !classes.isAssignable(held.type, method.definingClass) ->
                        addRegisterProblem(method.definingClass, register)
                }
                // Which interfaces an object has is only checked when the code runs.
                opcode == INVOKE_INTERFACE || opcode == INVOKE_INTERFACE_RANGE -> expect(register, anyObject)
                else -> expectOwner(register, method.definingClass) { memberOf(method) }
            }
        }

        /**
         * Replaces an object that was not initialized in every register that holds it.
         */
        private fun initialize(held: RegisterType) {
            if (held is Uninitialized) replaceAll(held, Reference(held.type))
            if (held == Unknown || held is Uninitialized && held.isThis) registers.isThisInitialized = true
        }

        private fun replaceAll(type: RegisterType, replacement: RegisterType) {
            val types = registers.types
            for (register in types.indices) if (types[register] == type) types[register] = replacement
        }

        private fun checkArithmetic(instruction: TwoRegisterInstruction, arithmetic: Arithmetic) {
            val operands = arithmetic.operands
            when {
                instruction is ThreeRegisterInstruction -> {
                    expect(instruction.registerB, operands[0])
                    expect(instruction.registerC, operands[1])
                }
                operands.size == 2 -> {
                    expect(instruction.registerA, operands[0])
                    expect(instruction.registerB, operands[1])
                }
                else -> expect(instruction.registerB, operands[0])
            }
            set(instruction.registerA, arithmetic.result)
        }

        /** @return What the register holds, which is [Unknown] with a problem if there is no such register. */
        private fun held(register: Int): RegisterType {
            val types = registers.types
            if (register < types.size) return types[register]
            addNoRegisterProblem(register)
            return Unknown
        }

        private fun set(register: Int, type: RegisterType) {
            val last = if (type is Wide) register + 1 else register
            if (last >= registers.types.size) {
                addNoRegisterProblem(last)
                return
            }
            registers.types[register] = type
            if (type is Wide) registers.types[last] = type.secondHalf
        }

        /** @return The type of the array in the register, or null if it is null or not known. */
        private fun heldArray(register: Int): String? {
            val held = held(register)
            if (held is Reference && held.type[0] == '[') return held.type
            if (held is Reference || held is Uninitialized || !held.isObject) addRegisterProblem("an array", register)
            return null
        }

        private fun isWide(register: Int, type: WideType? = null): Boolean {
            val first = held(register)
            val second = held(register + 1)
            if (first == Unknown || second == Unknown) return true
            return first is Wide && second == first.secondHalf && !first.isSecondHalf &&
                (type == null || first.type == type || first.type == WideType.CONSTANT)
        }

        /** Adds a problem if the register does not hold a value that can be used as [type]. */
        private fun expect(register: Int, type: RegisterType) {
            val held = held(register)
            when (type) {
                is Wide -> if (!isWide(register, type.type)) addWideProblem("a ${type.type.description}", register)
                is Single -> if (if (type.isInt) !held.isInt else !held.isFloat) addRegisterProblem("$type", register)
                is Reference -> if (!isObject(held, type.type)) addRegisterProblem(type.type, register)
                else -> {}
            }
        }

        /** Adds a problem if the register does not hold an object that has the member of the class [type]. */
        private inline fun expectOwner(register: Int, type: String, member: () -> String) {
            val held = held(register)
            // Code can refer to an inherited member as one of a subclass, while the object must only be of
            // the class that declares it.
            if (!isObject(held, type) && !isObject(held, classes.declaringClassOf(type, member()))) {
                addRegisterProblem(type, register)
            }
        }

        private fun isObject(held: RegisterType, type: String) = when (held) {
            is Reference -> classes.isAssignable(held.type, type)
            is Uninitialized -> false
            else -> held.isObject
        }

        private fun addRegisterProblem(expected: String, register: Int) {
            val held = held(register)
            addProblem(
                "${describeInstruction()} needs $expected in v$register, which holds $held",
                "${describe(instructions[index])} needs $expected, not $held"
            )
            // So that the same value is not reported again where it is used next.
            if (register < registers.types.size) registers.types[register] = Unknown
        }

        private fun addWideProblem(expected: String, register: Int) {
            val held = "${held(register)} and ${held(register + 1)}"
            addProblem(
                "${describeInstruction()} needs $expected in v$register and v${register + 1}, which hold $held",
                "${describe(instructions[index])} needs $expected, not $held"
            )
            for (half in register..register + 1) if (half < registers.types.size) registers.types[half] = Unknown
        }

        private fun addNoRegisterProblem(register: Int) = addProblem(
            "${describeInstruction()} uses v$register, but the method has ${registers.types.size} registers",
            "${describe(instructions[index])} uses a register that does not exist"
        )

        /** Adds the problem unless the instruction already has one. */
        private fun addProblem(
            description: String,
            cause: String = description.replace("instruction $index", "an instruction")
        ) {
            problems.putIfAbsent(index, RegisterTypeProblem("$description.", cause))
        }

        private fun describeInstruction() = "${describe(instructions[index])} at instruction $index"
    }

    private fun merge(first: RegisterType, second: RegisterType): RegisterType = when {
        first == second -> first
        first == Unknown || second == Unknown -> Unknown
        first == Unset || second == Unset -> Unset
        first is Constant && second is Constant ->
            Constant(minOf(first.min, second.min), maxOf(first.max, second.max))
        first.isInt && second.isInt -> smallestIntTypes.firstOrNull { fits(first, it.type) && fits(second, it.type) }
            ?: RegisterType.INT
        first.isFloat && second.isFloat -> RegisterType.FLOAT
        first is Wide && second is Wide && first.isSecondHalf == second.isSecondHalf -> when (WideType.CONSTANT) {
            first.type -> second
            second.type -> first
            else -> Conflict
        }
        first is Uninitialized || second is Uninitialized -> Conflict
        first is Reference && second is Reference ->
            classes.commonSupertype(first.type, second.type)?.let(::Reference) ?: Unknown
        first is Reference && second.isObject -> first
        second is Reference && first.isObject -> second
        else -> Conflict
    }

    /** The types of the values that an instruction calculates with, and of the result. */
    private class Arithmetic(val operands: List<RegisterType>, val result: RegisterType)

    private companion object {
        const val THROWABLE_TYPE = "Ljava/lang/Throwable;"

        val anyObject = Reference(OBJECT_TYPE)
        val throwable = Reference(THROWABLE_TYPE)
        val byteType = Single(SingleType.BYTE)

        val smallestIntTypes = listOf(SingleType.BOOLEAN, SingleType.BYTE, SingleType.SHORT, SingleType.CHAR).map(::Single)

        val constantObjects = mapOf(
            CONST_STRING to Reference("Ljava/lang/String;"),
            CONST_STRING_JUMBO to Reference("Ljava/lang/String;"),
            CONST_CLASS to Reference("Ljava/lang/Class;"),
            CONST_METHOD_HANDLE to Reference("Ljava/lang/invoke/MethodHandle;"),
            CONST_METHOD_TYPE to Reference("Ljava/lang/invoke/MethodType;")
        )

        val moveResultOpcodes = setOf(MOVE_RESULT, MOVE_RESULT_WIDE, MOVE_RESULT_OBJECT)
        val moveObjectOpcodes = setOf(MOVE_OBJECT, MOVE_OBJECT_FROM16, MOVE_OBJECT_16)
        val invokeStaticOpcodes = setOf(INVOKE_STATIC, INVOKE_STATIC_RANGE, INVOKE_CUSTOM, INVOKE_CUSTOM_RANGE)

        val elementWidths = mapOf("Z" to 1, "B" to 1, "S" to 2, "C" to 2, "I" to 4, "F" to 4, "J" to 8, "D" to 8)

        /** The first characters of the types that each instruction which accesses a field or array element is for. */
        val accessedTypes: Map<Opcode, String> = EnumMap<Opcode, String>(Opcode::class.java).apply {
            val name = Regex("""[ais](?:get|put)(?:-(\w+))?""")
            Opcode.values().forEach { opcode ->
                val match = name.matchEntire(opcode.name) ?: return@forEach
                this[opcode] = when (match.groupValues[1]) {
                    "" -> "IF"
                    "wide" -> "JD"
                    "object" -> "L["
                    "boolean" -> "Z"
                    "byte" -> "B"
                    "char" -> "C"
                    else -> "S"
                }
            }
        }

        /** Derived from the names of the instructions, such as int-to-long, neg-int, cmp-long and add-int/lit8. */
        val arithmetic: Map<Opcode, Arithmetic> = EnumMap<Opcode, Arithmetic>(Opcode::class.java).apply {
            val conversion = Regex("""(\w+)-to-(\w+)""")
            val calculation = Regex(
                """(neg|not|cmp[lg]?|r?sub|add|mul|div|rem|and|or|xor|u?sh[lr])-(int|long|float|double)(/\w+)?"""
            )
            fun typeOf(name: String) = when (name) {
                "long" -> RegisterType.LONG
                "double" -> RegisterType.DOUBLE
                else -> Single(SingleType.valueOf(name.uppercase()))
            }
            Opcode.values().forEach { opcode ->
                conversion.matchEntire(opcode.name)?.destructured?.let { (from, to) ->
                    this[opcode] = Arithmetic(listOf(typeOf(from)), typeOf(to))
                }
                calculation.matchEntire(opcode.name)?.destructured?.let { (operation, typeName, suffix) ->
                    val type = typeOf(typeName)
                    val second = if ("sh" in operation) RegisterType.INT else type
                    val hasOneOperand = operation == "neg" || operation == "not" ||
                        suffix.startsWith("/lit") || opcode == RSUB_INT
                    this[opcode] = Arithmetic(
                        if (hasOneOperand) listOf(type) else listOf(type, second),
                        if (operation.startsWith("cmp")) RegisterType.INT else type
                    )
                }
            }
        }

        /** If the value is in the range of [type]. */
        fun fits(value: RegisterType, type: SingleType): Boolean = when (value) {
            is Constant -> when (type) {
                SingleType.BOOLEAN -> value.min >= 0 && value.max <= 1
                SingleType.BYTE -> value.min >= Byte.MIN_VALUE && value.max <= Byte.MAX_VALUE
                SingleType.SHORT -> value.min >= Short.MIN_VALUE && value.max <= Short.MAX_VALUE
                SingleType.CHAR -> value.min >= 0 && value.max <= Char.MAX_VALUE.code
                else -> true
            }
            is Single -> value.type == type || type == SingleType.INT || when (value.type) {
                SingleType.BOOLEAN -> true
                SingleType.BYTE -> type == SingleType.SHORT
                else -> false
            }
            else -> value == Unknown
        }

        fun typeOf(instruction: Instruction) = ((instruction as ReferenceInstruction).reference as TypeReference).type

        fun describe(instruction: Instruction): String {
            val name = instruction.opcode.name
            return when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                is MethodReference -> "$name ${DexFormatter.INSTANCE.getMethodDescriptor(reference)}"
                is FieldReference -> "$name ${DexFormatter.INSTANCE.getFieldDescriptor(reference)}"
                is TypeReference -> "$name ${reference.type}"
                else -> name
            }
        }
    }
}
