/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

package app.morphe.patcher.util.proxy.mutableTypes

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.ControlFlowGraph
import app.morphe.patcher.util.PatchClasses
import app.morphe.patcher.util.RegisterLiveness
import app.morphe.patcher.util.RegisterShift
import app.morphe.patcher.util.RegisterShiftException
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.proxy.mutableTypes.MutableAnnotation.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethodParameter.Companion.toMutable
import com.android.tools.smali.dexlib2.HiddenApiRestriction
import com.android.tools.smali.dexlib2.base.reference.BaseMethodReference
import com.android.tools.smali.dexlib2.builder.BuilderDebugItem
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.BuilderTryBlock
import com.android.tools.smali.dexlib2.builder.Label
import com.android.tools.smali.dexlib2.builder.MethodLocation
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.debug.BuilderEndLocal
import com.android.tools.smali.dexlib2.builder.debug.BuilderRestartLocal
import com.android.tools.smali.dexlib2.builder.debug.BuilderStartLocal
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

class MutableMethod(method: Method) :
    BaseMethodReference(),
    Method {
    private var definingClass = method.definingClass
    private var name = method.name
    private var accessFlags = method.accessFlags
    private var returnType = method.returnType

    // Create own mutable MethodImplementation (due to not being able to change members like register count)
    private val implementationDelegate = lazy { method.implementation?.let { Implementation(it) } }
    private val _implementation by implementationDelegate
    private val _annotations by lazy { method.annotations.map { annotation -> annotation.toMutable() }.toMutableSet() }
    private val _parameters by lazy { method.parameters.map { parameter -> parameter.toMutable() }.toMutableList() }
    private val _parameterTypes by lazy { method.parameterTypes.toMutableList() }
    private val _hiddenApiRestrictions by lazy { method.hiddenApiRestrictions }

    /**
     * The method this method was created from.
     */
    internal val sourceMethod: Method = method

    /**
     * If the mutable implementation was created. Until then, the instructions
     * are the same as the instructions of [sourceMethod].
     */
    internal val isImplementationCreated: Boolean
        get() = implementationDelegate.isInitialized()

    /**
     * The [ChangeStamps] stamp of the last change of the instructions, or 0 if the instructions
     * are the same as the instructions of [sourceMethod].
     */
    internal var instructionsChangeStamp = 0L
        private set

    /**
     * The value of [registerLiveness], or null if it was not made since the last change
     * of the instructions or catch blocks.
     */
    private var liveness: RegisterLiveness? = null

    /**
     * The registers that are live before each instruction. It is kept until the instructions
     * or catch blocks change, so free register searches in between reuse it.
     */
    internal val registerLiveness: RegisterLiveness
        get() = liveness ?: RegisterLiveness(this).also { liveness = it }

    /**
     * This method, or [sourceMethod] if the instructions are still the same. Reading the instructions
     * of it does not create the mutable implementation.
     */
    internal val readableMethod: Method
        get() = if (isImplementationCreated) this else sourceMethod

    /**
     * The value of [controlFlowGraph], or null if it was not made since the last change
     * of the instructions or catch blocks.
     */
    private var graph: ControlFlowGraph? = null

    /**
     * Which instructions can run after each other. It is kept until the instructions or catch blocks change.
     */
    internal val controlFlowGraph: ControlFlowGraph
        get() = graph ?: ControlFlowGraph(
            requireNotNull(readableMethod.implementation) { "Method has no implementation: $this" },
            this
        ).also { graph = it }

    /**
     * The values of the instructions that [PatchClasses] looks classes up by, or null if they were not
     * collected since the last change of the instructions.
     */
    internal var indexValues: PatchClasses.ClassIndexValues? = null

    /**
     * The instructions added since the last [takeAddedInstructions], or null if none.
     */
    private var addedInstructions: ArrayList<Instruction>? = null

    /**
     * The instructions that were added since the last call. Some can be removed from the method already.
     */
    internal fun takeAddedInstructions(): List<Instruction> =
        addedInstructions.orEmpty().also { addedInstructions = null }

    /**
     * The class of [PatchClasses] that has the values of the instructions of this method in its indexes,
     * except for those of [takeAddedInstructions], or null if this method did not change since it was indexed.
     */
    internal var indexedFor: PatchClasses.ClassDefWrapper? = null

    /**
     * The mutable classes this method was added to, which are told when the instructions change.
     * A class this method was removed from is kept, which only makes it check its methods again.
     */
    private val owners = ArrayList<MutableClass>(1)

    internal fun addOwner(owner: MutableClass) {
        if (owners.none { it === owner }) owners += owner
    }

    private fun instructionAdded(instruction: Instruction) = instructionsAdded(listOf(instruction))

    private fun instructionsAdded(instructions: List<Instruction>) {
        (addedInstructions ?: ArrayList<Instruction>().also { addedInstructions = it }) += instructions
        instructionsChanged()
    }

    private fun instructionsChanged() {
        val stamp = ChangeStamps.next()
        instructionsChangeStamp = stamp
        liveness = null
        graph = null
        indexValues = null
        owners.forEach { owner -> owner.methodsChanged(stamp) }
    }

    /**
     * Catch blocks change which registers are live and the paths through the method, but not the instructions,
     * so the instructions keep their change stamp.
     */
    private fun catchBlocksChanged() {
        liveness = null
        graph = null
    }

    /**
     * A mutable implementation that tells this method when its instructions or catch blocks change.
     * All such changes are done with the methods overridden here. Changing the elements of a payload
     * instruction is not seen, so a payload is changed by replacing the instruction.
     */
    private inner class Implementation(implementation: MethodImplementation) :
        MutableMethodImplementation(implementation) {
        /**
         * Registers added with [addRegistersBeforeParameters].
         */
        var addedRegisterCount = 0

        override fun getRegisterCount() = super.getRegisterCount() + addedRegisterCount

        override fun addInstruction(index: Int, instruction: BuilderInstruction) {
            super.addInstruction(index, instruction)
            instructionAdded(instruction)
        }

        override fun addInstruction(instruction: BuilderInstruction) {
            super.addInstruction(instruction)
            instructionAdded(instruction)
        }

        override fun insertInstructions(index: Int, instructions: List<BuilderInstruction>) {
            if (instructions.isEmpty()) return
            super.insertInstructions(index, instructions)
            instructionsAdded(instructions)
        }

        override fun replaceInstruction(index: Int, replacementInstruction: BuilderInstruction) {
            super.replaceInstruction(index, replacementInstruction)
            instructionAdded(replacementInstruction)
        }

        override fun removeInstruction(index: Int) {
            super.removeInstruction(index)
            instructionsChanged()
        }

        override fun swapInstructions(index1: Int, index2: Int) {
            super.swapInstructions(index1, index2)
            instructionsChanged()
        }

        override fun addCatch(
            exceptionType: TypeReference?,
            startLabel: Label,
            endLabel: Label,
            handlerLabel: Label
        ) {
            super.addCatch(exceptionType, startLabel, endLabel, handlerLabel)
            catchBlocksChanged()
        }

        override fun addCatch(
            exceptionType: String?,
            startLabel: Label,
            endLabel: Label,
            handlerLabel: Label
        ) {
            super.addCatch(exceptionType, startLabel, endLabel, handlerLabel)
            catchBlocksChanged()
        }

        override fun addCatch(startLabel: Label, endLabel: Label, handlerLabel: Label) {
            super.addCatch(startLabel, endLabel, handlerLabel)
            catchBlocksChanged()
        }

        /**
         * The try blocks of code added to the method, with the code added last first.
         */
        private val innerTryBlocks = mutableListOf<List<BuilderTryBlock>>()

        /**
         * See [MutableMethod.addInnerTryBlocks].
         */
        fun addInnerTryBlocks(tryBlocks: List<BuilderTryBlock>) {
            innerTryBlocks.add(0, tryBlocks)
            catchBlocksChanged()
        }

        /**
         * The first try block that catches the type of an exception handles it, so inner try blocks are first.
         */
        override fun getTryBlocks(): List<BuilderTryBlock> {
            val tryBlocks = super.getTryBlocks()
            if (innerTryBlocks.isEmpty()) return tryBlocks

            return (innerTryBlocks + listOf(tryBlocks)).fold(emptyList()) { inner, outer ->
                // No exception gets past an inner try block that catches every type. A DEX file
                // can also have only one handler for every type for an instruction.
                val catchAll = inner.filter { it.exceptionHandler.exceptionType == null }
                inner + outer.flatMap { it.outside(catchAll) }
            }
        }
    }

    /**
     * @return The parts of this try block that are in none of the [others].
     */
    private fun BuilderTryBlock.outside(others: List<BuilderTryBlock>) =
        others.fold(listOf(this)) { parts, other ->
            parts.flatMap { part ->
                if (other.end.codeAddress <= part.start.codeAddress || other.start.codeAddress >= part.end.codeAddress) {
                    return@flatMap listOf(part)
                }
                listOf(part.start to other.start, other.end to part.end)
                    .filter { (start, end) -> start.codeAddress < end.codeAddress }
                    .map { (start, end) ->
                        BuilderTryBlock(start, end, exceptionHandler.exceptionTypeReference, exceptionHandler.handler)
                    }
            }
        }

    /**
     * Adds the try blocks of code that was added to this method. The code can be in other try blocks
     * of this method, which only handle the exceptions that the added try blocks do not catch.
     */
    internal fun addInnerTryBlocks(tryBlocks: List<BuilderTryBlock>) {
        if (tryBlocks.isEmpty()) return
        checkNotNull(_implementation) { "Method has no implementation: $this" }.addInnerTryBlocks(tryBlocks)
    }

    /**
     * @return Why [count] registers cannot be added with [addRegistersBeforeParameters],
     *         or null if they can be added.
     */
    internal fun registersBeforeParametersBlocker(count: Int): String? {
        val implementation = _implementation ?: return "Method has no implementation"
        val shift = RegisterShift(implementation.registerCount - numberOfParameterRegisters, count)
        implementation.instructions.forEachIndexed { index, instruction ->
            try {
                shift.shift(instruction)
            } catch (e: RegisterShiftException) {
                return "${e.message} at index $index"
            }
        }
        return null
    }

    /**
     * Adds [count] registers between the local registers and the parameter registers, without
     * adding any instructions. The parameter registers are always the last registers of a method,
     * so they move up by [count], and the existing instructions and debug information are changed
     * to use the moved registers. The added registers are numbered from the first parameter register
     * before the change, and no existing code uses them.
     *
     * Register numbers of parameter registers read before this from instructions of this method,
     * or from any other source, are no longer valid.
     *
     * @throws PatchException If an instruction cannot use a moved parameter register, such as
     *                        when a 4-bit register field has no larger format.
     */
    internal fun addRegistersBeforeParameters(count: Int) {
        val implementation = checkNotNull(_implementation) { "Method has no implementation: $this" }
        val shift = RegisterShift(implementation.registerCount - numberOfParameterRegisters, count)

        val instructions = implementation.instructions
        // Every instruction is shifted before any is replaced, so a failure changes nothing.
        val replacements = instructions.mapIndexedNotNull { index, instruction ->
            val shifted = try {
                shift.shift(instruction)
            } catch (e: RegisterShiftException) {
                throw PatchException("Cannot add registers to method: $this. ${e.message} at index $index", e)
            }
            if (shifted === instruction) null else instruction.location to shifted
        }

        // Debug items are kept by the location of the instruction they are before. The last
        // location, after the last instruction, has no instruction, so a label is used to get it.
        val locations = instructions.map { it.location }.toMutableList<MethodLocation>()
        if (implementation.debugItems.any { it.codeAddress == locations.lastOrNull()?.let { last ->
                last.codeAddress + last.instruction!!.codeUnits } }) {
            locations += implementation.newLabelForIndex(instructions.size).location
        }

        // An instruction that changes size can make the implementation add or remove the alignment nop
        // of a payload, which moves the instructions after it. The index of a location stays correct.
        replacements.forEach { (location, instruction) -> implementation.replaceInstruction(location.index, instruction) }
        locations.forEach { location -> shiftDebugItems(location, shift) }

        implementation.addedRegisterCount += count
        instructionsChanged()
    }

    private fun shiftDebugItems(location: MethodLocation, shift: RegisterShift) {
        val items = location.debugItems
        if (items.none { it is BuilderStartLocal || it is BuilderEndLocal || it is BuilderRestartLocal }) return

        // The order of debug items at the same location matters, so all are added again in order.
        val shiftedItems = items.map { item ->
            when (item) {
                is BuilderStartLocal -> BuilderStartLocal(
                    shift.shift(item.register),
                    item.nameReference,
                    item.typeReference,
                    item.signatureReference
                )
                is BuilderEndLocal -> BuilderEndLocal(shift.shift(item.register))
                is BuilderRestartLocal -> BuilderRestartLocal(shift.shift(item.register))
                else -> item
            }
        }
        items.clear()
        shiftedItems.forEach { item: BuilderDebugItem -> items.add(item) }
    }

    fun setDefiningClass(definingClass: String) {
        this.definingClass = definingClass
    }

    fun setName(name: String) {
        this.name = name
    }

    fun setAccessFlags(accessFlags: Int) {
        this.accessFlags = accessFlags
    }

    fun setReturnType(returnType: String) {
        this.returnType = returnType
    }

    override fun getDefiningClass(): String = definingClass

    override fun getName(): String = name

    override fun getParameterTypes(): MutableList<CharSequence> = _parameterTypes

    override fun getReturnType(): String = returnType

    override fun getAnnotations(): MutableSet<MutableAnnotation> = _annotations

    override fun getAccessFlags(): Int = accessFlags

    override fun getHiddenApiRestrictions(): MutableSet<HiddenApiRestriction> = _hiddenApiRestrictions

    override fun getParameters(): MutableList<MutableMethodParameter> = _parameters

    override fun getImplementation(): MutableMethodImplementation? = _implementation

    /**
     * This method as the DEX writer reads it. Until the mutable implementation is created, the
     * writer reads the implementation of [sourceMethod], so writing a class does not copy the
     * instructions of every method a patch left alone into builder objects.
     */
    internal fun forWriting(): Method = if (isImplementationCreated) this else UnchangedInstructionsMethod(this)

    /**
     * A [MutableMethod] whose instructions are read from its [sourceMethod], with everything else
     * read from the mutable method, which patches may have changed.
     */
    private class UnchangedInstructionsMethod(private val method: MutableMethod) : BaseMethodReference(), Method {
        override fun getDefiningClass(): String = method.definingClass

        override fun getName(): String = method.name

        override fun getParameterTypes(): List<CharSequence> = method.parameterTypes

        override fun getReturnType(): String = method.returnType

        override fun getParameters(): List<MutableMethodParameter> = method.parameters

        override fun getAccessFlags(): Int = method.accessFlags

        override fun getAnnotations(): Set<MutableAnnotation> = method.annotations

        override fun getHiddenApiRestrictions(): Set<HiddenApiRestriction> = method.hiddenApiRestrictions

        override fun getImplementation(): MethodImplementation? = method.sourceMethod.implementation
    }

    companion object {
        /**
         * Creates a new mutable copy of this method.
         *
         * **Important**
         * The created mutable method is not automatically added to any classes, and if the
         * method is not added to a class it will not be saved to the final target apk.
         *
         * For many use cases, it's more desirable to use
         * [app.morphe.patcher.patch.BytecodePatchContext.mutableClassDefBy]
         * and find/modify the mutable methods from it.
         */
        fun Method.toMutable(): MutableMethod = MutableMethod(this)
    }
}
