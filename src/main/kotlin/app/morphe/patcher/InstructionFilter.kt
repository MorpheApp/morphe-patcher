/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

@file:OptIn(ExperimentalTypeInference::class)
@file:Suppress("unused", "DEPRECATION_ERROR")

package app.morphe.patcher

import app.morphe.patcher.FieldAccessFilter.Companion.parseJvmFieldAccess
import app.morphe.patcher.MethodCallFilter.Companion.parseJvmMethodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.hasResourceId
import app.morphe.patcher.resource.resourceId
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.EnumSet
import kotlin.experimental.ExperimentalTypeInference
import kotlin.reflect.KClass
import kotlin.reflect.KProperty

/**
 * Simple interface to control where an [InstructionFilter] can match,
 * relative to the index matched by the previous [InstructionFilter].
 *
 * Most locations match after the previous match, but some locations such as
 * [MatchBeforeAnywhere] and [MatchBeforeImmediately] match before the previous match. Each filter is
 * always located relative to the filter declared immediately before it, so the matching direction
 * can change between each filter.
 *
 * Because the matching direction can change, a filter can match the same instruction as an earlier
 * filter. For example, a [MatchAfterImmediately] filter declared after a [MatchBeforeImmediately]
 * filter matches the same instruction index as the filter declared before both of them.
 *
 * Each filter tries the instructions its location allows in the order the location searches.
 * If a filter cannot match, then the filter declared before it is retried with its next matching
 * instruction, and so on back to the first filter. The fingerprint does not match only if no
 * combination of matching instructions matches every filter.
 */
fun interface InstructionLocation {
    /**
     * Searching starts at [searchStartIndex] and stops at the first index that is not valid.
     *
     * @param previouslyMatchedIndex The previously matched index, or -1 if this is the first filter.
     * @param currentIndex The current method index that is about to be checked.
     */
    fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean

    /**
     * If searching is backwards towards the start of the method, instead of forward.
     * A filter that is retried continues searching in the same direction.
     */
    val searchesBackwards: Boolean
        get() = false

    /**
     * The first method index to check.
     *
     * @param previouslyMatchedIndex The previously matched index, or -1 if this is the first filter.
     * @param lastMethodIndex The index of the last instruction of the method.
     */
    fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
        return if (searchesBackwards) previouslyMatchedIndex - 1 else previouslyMatchedIndex + 1
    }

    /**
     * Matching can occur anywhere after the previous instruction filter match index.
     * Searching is forward from the previous match, so the closest matching instruction is matched.
     * If a later filter does not match, then the next closest matching instruction is tried.
     * Is the default behavior for all filters.
     *
     * [MatchAfterLast] instead tries the farthest instruction after the previous match first.
     */
    class MatchAfterAnywhere : InstructionLocation {
        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) = true
    }

    /**
     * Matches the first instruction of a method.
     *
     * This can only be used for the first filter, and using with any other filter will throw an exception.
     */
    class MatchFirst() : InstructionLocation {
        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex < 0) {
                "MatchFirst can only be used for the first instruction filter"
            }
            return currentIndex == 0
        }
    }

    /**
     * Instruction index immediately after the previous filter.
     *
     * Useful for opcodes that must always appear immediately after the last filter such as:
     * - [Opcode.MOVE_RESULT]
     * - [Opcode.MOVE_RESULT_WIDE]
     * - [Opcode.MOVE_RESULT_OBJECT]
     *
     * This cannot be used for the first filter and will throw an exception.
     */
    class MatchAfterImmediately() : InstructionLocation {
        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex >= 0) {
                "MatchAfterImmediately cannot be used for the first instruction filter"
            }
            return currentIndex - 1 == previouslyMatchedIndex
        }
    }

    /**
     * Instruction index can occur within a range of the previous instruction filter match index.
     * Used to constrain instruction matching to a region after the previous instruction filter.
     * Searching is forward from the previous match, so the closest matching instruction is matched.
     * If a later filter does not match, then the next closest matching instruction within the range is tried.
     *
     * If used for the first filter, then the instruction must be within the first
     * [matchDistance] + 1 instructions of the method.
     *
     * @param matchDistance The number of unmatched instructions that can exist between the
     *                      current instruction filter and the previously matched instruction filter.
     *                      A value of 0 means the current filter can only match immediately after
     *                      the previously matched instruction (making this functionally identical to
     *                      [MatchAfterImmediately]). A value of 10 means between 0 and 10 unmatched
     *                      instructions can exist between the previously matched instruction and
     *                      the current instruction filter.
     */
    class MatchAfterWithin(val matchDistance: Int) : InstructionLocation {
        init {
            require(matchDistance >= 0) {
                "matchDistance must be non-negative"
            }
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            return currentIndex - previouslyMatchedIndex - 1 <= matchDistance
        }
    }

    /**
     * Matches the last instruction of the method that matches the filter, and is
     * after the previous instruction filter match. Searching is backwards from the end
     * of the method up to (and excluding) the previously matched index.
     *
     * If used for the first filter, then the last matching instruction of the entire method is matched.
     *
     * If a later filter does not match, then the next earlier matching instruction is tried.
     *
     * Unlike [MatchAfterAnywhere], which tries the closest instruction after the previous match first,
     * this tries the farthest first.
     */
    class MatchAfterLast : InstructionLocation {
        override val searchesBackwards: Boolean
            get() = true

        override fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
            return lastMethodIndex
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            return currentIndex > previouslyMatchedIndex
        }
    }

    /**
     * Matching can occur anywhere before the previous instruction filter match index.
     * Searching is backwards from the previous match, so the closest matching instruction is matched.
     * If a later filter does not match, then the next closest matching instruction is tried.
     *
     * [MatchBeforeFirst] instead tries the farthest instruction before the previous match first.
     *
     * This cannot be used for the first filter and will throw an exception.
     */
    class MatchBeforeAnywhere : InstructionLocation {
        override val searchesBackwards: Boolean
            get() = true

        override fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeAnywhere cannot be used for the first instruction filter"
            }
            return previouslyMatchedIndex - 1
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeAnywhere cannot be used for the first instruction filter"
            }
            return currentIndex < previouslyMatchedIndex
        }
    }

    /**
     * Matches the first instruction of the method that matches the filter, and is
     * before the previous instruction filter match. Searching is forward from the start
     * of the method up to (and excluding) the previously matched index.
     *
     * If a later filter does not match, then the next later matching instruction is tried.
     *
     * Unlike [MatchBeforeAnywhere], which tries the closest instruction before the previous match first,
     * this tries the farthest first.
     *
     * This cannot be used for the first filter and will throw an exception.
     */
    class MatchBeforeFirst : InstructionLocation {
        override fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeFirst cannot be used for the first instruction filter"
            }
            return 0
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeFirst cannot be used for the first instruction filter"
            }
            return currentIndex < previouslyMatchedIndex
        }
    }

    /**
     * Instruction index immediately before the previous filter.
     *
     * This cannot be used for the first filter and will throw an exception.
     */
    class MatchBeforeImmediately : InstructionLocation {
        override val searchesBackwards: Boolean
            get() = true

        override fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeImmediately cannot be used for the first instruction filter"
            }
            return previouslyMatchedIndex - 1
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeImmediately cannot be used for the first instruction filter"
            }
            return currentIndex + 1 == previouslyMatchedIndex
        }
    }

    /**
     * Instruction index can occur within a range before the previous instruction filter match index.
     * Used to constrain instruction matching to a region before the previous instruction filter.
     * Searching is backwards from the previous match, so the closest matching instruction is matched.
     * If a later filter does not match, then the next closest matching instruction within the range is tried.
     *
     * This cannot be used for the first filter and will throw an exception.
     *
     * @param matchDistance The number of unmatched instructions that can exist between the
     *                      current instruction filter and the previously matched instruction filter.
     *                      A value of 0 means the current filter can only match immediately before
     *                      the previously matched instruction (making this functionally identical to
     *                      [MatchBeforeImmediately]). A value of 10 means between 0 and 10 unmatched
     *                      instructions can exist between the current instruction filter and the
     *                      previously matched instruction.
     */
    class MatchBeforeWithin(val matchDistance: Int) : InstructionLocation {
        init {
            require(matchDistance >= 0) {
                "matchDistance must be non-negative"
            }
        }

        override val searchesBackwards: Boolean
            get() = true

        override fun searchStartIndex(previouslyMatchedIndex: Int, lastMethodIndex: Int) : Int {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeWithin cannot be used for the first instruction filter"
            }
            return previouslyMatchedIndex - 1
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            require(previouslyMatchedIndex >= 0) {
                "MatchBeforeWithin cannot be used for the first instruction filter"
            }
            return currentIndex < previouslyMatchedIndex &&
                    previouslyMatchedIndex - currentIndex - 1 <= matchDistance
        }
    }

    /**
     * Instruction index can occur only after a minimum number of unmatched instructions from the
     * previous instruction match. Or if this is used with the first filter of a fingerprint then
     * this can only match starting from a given instruction index.
     *
     * @param minimumDistanceFromLastInstruction The minimum number of unmatched instructions that
     * must exist between this instruction and the last matched instruction. A value of 0 is
     * functionally identical to [MatchAfterImmediately].
     */
    @Deprecated(
        "Instead use series of filters that are unique enough where no " +
                "'mandatory distance from the last' is required",
        level = DeprecationLevel.HIDDEN
    )
    class MatchAfterAtLeast(var minimumDistanceFromLastInstruction: Int) : InstructionLocation {
        init {
            require(minimumDistanceFromLastInstruction >= 0) {
                "minimumDistanceFromLastInstruction must >= 0"
            }
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int) : Boolean {
            return currentIndex - previouslyMatchedIndex - 1 >= minimumDistanceFromLastInstruction
        }
    }

    /**
     * Functionally combines both [MatchAfterAtLeast] and [MatchAfterWithin] to give a bounded range
     * where the next instruction must match relative to the previous matched instruction.
     *
     * Unlike [MatchAfterImmediately] or [MatchAfterWithin], this can be used for the first filter
     * to constrain matching to a specific range starting from index 0.
     *
     * @param minimumDistanceFromLastInstruction The minimum number of unmatched instructions that
     *                                           must exist between this instruction and the last
     *                                           matched instruction.
     * @param maximumDistanceFromLastInstruction The maximum number of unmatched instructions
     *                                           that can exist between this instruction and the
     *                                           last matched instruction.
     */
    @Deprecated(
        "Instead use series of filters that are unique enough where no " +
                "'mandatory distance from the last' is required",
        level = DeprecationLevel.HIDDEN
    )
    class MatchAfterRange(
        val minimumDistanceFromLastInstruction: Int,
        val maximumDistanceFromLastInstruction: Int
    ) : InstructionLocation {

        private val minMatcher = MatchAfterAtLeast(minimumDistanceFromLastInstruction)
        private val maxMatcher = MatchAfterWithin(maximumDistanceFromLastInstruction)

        init {
            require(minimumDistanceFromLastInstruction <= maximumDistanceFromLastInstruction) {
                "minimumDistanceFromLastInstruction must be <= maximumDistanceFromLastInstruction"
            }
        }

        override fun indexIsValidForMatching(previouslyMatchedIndex: Int, currentIndex: Int): Boolean {
            // For the first filter, previouslyMatchedIndex will be -1, and both delegates
            // will correctly enforce their own semantics starting from index 0.
            return minMatcher.indexIsValidForMatching(previouslyMatchedIndex, currentIndex) &&
                    maxMatcher.indexIsValidForMatching(previouslyMatchedIndex, currentIndex)
        }
    }
}


/**
 * All filters here except for [AnyInstruction], which is a bundled filter if all of its filters are.
 * Fingerprints use the instruction indexes to check only the classes that can match
 * if all of their filters are bundled filters.
 * Custom instruction filters could do logical filtering and will interfere with
 * the faster indexed matching.
 */
internal var BUNDLED_INSTRUCTION_FILTERS = setOf<KClass<*>>(
    OpcodeFilter::class,
    OpcodesFilter::class,
    LiteralFilter::class,
    MethodCallFilter::class,
    FieldAccessFilter::class,
    StringFilter::class,
    NewInstanceFilter::class,
    InstanceOfFilter::class,
    CheckCastFilter::class
)

/**
 * Matches method [Instruction] objects, similar to how [Fingerprint] matches entire methods.
 *
 * The most basic filters match only opcodes and nothing more,
 * and more precise filters can match:
 * - Field references (get/put opcodes) by name/type.
 * - Method calls (invoke_* opcodes) by name/parameter/return type.
 * - Object instantiation for specific class types.
 * - Literal const values.
 *
 * If creating a custom filter for unusual or app specific purposes, consider extending
 * [OpcodeFilter] or [OpcodesFilter] to reduce boilerplate opcode checking logic.
 */
fun interface InstructionFilter {

    /**
     * The [InstructionLocation] associated with this filter.
     */
    val location: InstructionLocation
        get() = InstructionLocation.MatchAfterAnywhere()

    /**
     * If this filter matches the method instruction.
     *
     * @param enclosingMethod The method of that contains [instruction].
     * @param instruction The instruction to check for a match.
     */
    fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean
}

/**
 * Clears the values this filter evaluated from lambdas, so they are evaluated again when next needed.
 * These values can come from the match of another fingerprint or from the app being patched.
 */
internal fun InstructionFilter.clearEvaluatedValues() {
    when (this) {
        is AnyInstruction -> filters.forEach { filter -> filter.clearEvaluatedValues() }
        is CheckCastFilter -> clearValues()
        is FieldAccessFilter -> clearValues()
        is InstanceOfFilter -> clearValues()
        is LiteralFilter -> clearValues()
        is MethodCallFilter -> clearValues()
        is NewInstanceFilter -> clearValues()
        is StringFilter -> clearValues()
    }
}

/**
 * Whether this filter evaluated every value it was given as a lambda. A lambda can do anything, such as
 * match another fingerprint, so several threads only use a filter once it has none left to call.
 */
internal val InstructionFilter.hasEvaluatedValues: Boolean
    get() = when (this) {
        is AnyInstruction -> filters.all { filter -> filter.hasEvaluatedValues }
        is CheckCastFilter -> hasValues()
        is FieldAccessFilter -> hasValues()
        is InstanceOfFilter -> hasValues()
        is LiteralFilter -> hasValues()
        is MethodCallFilter -> hasValues()
        is NewInstanceFilter -> hasValues()
        is StringFilter -> hasValues()
        else -> true
    }

/**
 * Evaluates a value when first needed and stores it until [clear] is called.
 */
internal class ClearableLazy<T>(private val evaluate: () -> T) {
    @Volatile
    private var lazyValue = lazy(evaluate)

    val isEvaluated get() = lazyValue.isInitialized()

    operator fun getValue(thisRef: Any?, property: KProperty<*>): T = lazyValue.value

    fun clear() {
        lazyValue = lazy(evaluate)
    }
}



class AnyInstruction internal constructor(
    internal val filters: List<InstructionFilter>,
    override val location: InstructionLocation
) : InstructionFilter {

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ) : Boolean {
        return filters.any { filter ->
            filter.matches(enclosingMethod, instruction)
        }
    }
}

/**
 * Logical OR operator where the first filter that matches satisfies this filter.
 *
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun anyInstruction(
    vararg filters: InstructionFilter,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = AnyInstruction(filters.asList(), location)



/**
 * Single opcode match.
 *
 * Patches can extend this as desired to do unusual or app specific instruction filtering.
 * Or Alternatively can implement [InstructionFilter] directly.
 *
 * @param opcode Opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
open class OpcodeFilter(
    val opcode: Opcode,
    override val location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) : InstructionFilter {

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        return instruction.opcode == opcode
    }
}

/**
 * Single opcode match.
 *
 * @param opcode Opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun opcode(
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = OpcodeFilter(opcode, location)



/**
 * Matches a single instruction from many kinds of opcodes.
 *
 * Patches can extend this as desired to do unusual or app specific instruction filtering.
 * Or Alternatively can implement [InstructionFilter] directly.
 *
 * @param opcodes Set of opcodes to match to. Value of `null` will match any opcode.
 *                If matching only a single opcode then instead use [OpcodeFilter].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
open class OpcodesFilter protected constructor(
    val opcodes: EnumSet<Opcode>?,
    override val location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) : InstructionFilter {

    protected constructor(
        opcodes: List<Opcode>?,
        location: InstructionLocation
    ) : this(if (opcodes == null) null else EnumSet.copyOf(opcodes), location)

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        val opcodesLocal = opcodes ?: return true // Match anything.
        return opcodesLocal.contains(instruction.opcode)
    }

    companion object {
        /**
         * First opcode can match anywhere in a method, but all
         * subsequent opcodes must match after the previous opcode.
         *
         * A value of `null` indicates to match any opcode.
         */
        fun opcodesToFilters(vararg opcodes: Opcode?): List<InstructionFilter> {
            val list = ArrayList<InstructionFilter>(opcodes.size)
            var location: InstructionLocation? = null

            opcodes.forEach { opcode ->
                // First opcode can match anywhere.
                val opcodeLocation = location ?: InstructionLocation.MatchAfterAnywhere()

                list += if (opcode == null) {
                    // Null opcode matches anything.
                    OpcodesFilter(
                        null as List<Opcode>?,
                        opcodeLocation
                    )
                } else {
                    OpcodeFilter(opcode, opcodeLocation)
                }

                if (location == null) {
                    location = InstructionLocation.MatchAfterImmediately()
                }
            }

            return list
        }
    }
}



class LiteralFilter internal constructor(
    literalOrNull: () -> Long?,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation
) : OpcodesFilter(opcodes, location) {

    private val literalValueLazy = ClearableLazy(literalOrNull)

    /**
     * Store the lambda value instead of calling it more than once.
     * `null` means the literal does not exist in this app, and the filter never matches.
     */
    internal val literalValue: Long? by literalValueLazy

    /**
     * The literal this filter matches.
     *
     * @throws IllegalStateException If the literal does not exist in this app.
     */
    val literal: () -> Long = { literalValue ?: error("Literal does not exist in this app") }

    internal fun clearValues() = literalValueLazy.clear()

    internal fun hasValues() = literalValueLazy.isEvaluated

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        if (instruction !is WideLiteralInstruction) return false

        return instruction.wideLiteral == literalValue
    }
}

/**
 * Long literal. Automatically converts literal to opcode hex.
 *
 * @param literal Literal number.
 * @param opcodes Opcodes to match. By default this matches any literal number opcode such as:
 *                [Opcode.CONST_4], [Opcode.CONST_16], [Opcode.CONST], [Opcode.CONST_WIDE].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun literal(
    literal: Long,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter({ literal }, opcodes, location)

/**
 * Integer literal. Automatically converts literal to opcode hex.
 *
 * @param literal Literal number.
 * @param opcodes Opcodes to match. By default this matches any literal number opcode such as:
 *                [Opcode.CONST_4], [Opcode.CONST_16], [Opcode.CONST], [Opcode.CONST_WIDE].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun literal(
    literal: Int,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter({ literal.toLong() }, opcodes, location)

/**
 * Double point literal. Automatically converts literal to opcode hex.
 *
 * @param literal Literal number.
 * @param opcodes Opcodes to match. By default this matches any literal number opcode such as:
 *                [Opcode.CONST_4], [Opcode.CONST_16], [Opcode.CONST], [Opcode.CONST_WIDE].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun literal(
    literal: Double,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter({ literal.toRawBits() }, opcodes, location)

/**
 * Floating point literal. Automatically converts literal to opcode hex.
 *
 * @param literal Floating point literal.
 * @param opcodes Opcodes to match. By default this matches any literal number opcode such as:
 *                [Opcode.CONST_4], [Opcode.CONST_16], [Opcode.CONST], [Opcode.CONST_WIDE].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun literal(
    literal: Float,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter({ literal.toRawBits().toLong() }, opcodes, location)

/**
 * Literal number value. Automatically converts the provided number to opcode hex.
 *
 * @param literal Literal number.
 * @param opcodes Opcodes to match. By default this matches any literal number opcode such as:
 *                [Opcode.CONST_4], [Opcode.CONST_16], [Opcode.CONST], [Opcode.CONST_WIDE].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun literal(
    literal: () -> Long?,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter(literal, opcodes, location)

/**
 * Literal equal to the id of a resource of the APK being patched, such as a layout or view id.
 *
 * @param type The resource type.
 * @param name The resource name.
 * @param exceptionIfResourceNotFound If `false` and the APK has no such resource, the filter
 *                                    never matches instead of failing. Intended only for use with
 *                                    [anyInstruction] when a resource exists only in some app versions.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun resourceLiteral(
    type: ResourceType,
    name: String,
    exceptionIfResourceNotFound: Boolean = true,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = LiteralFilter(
    {
        if (exceptionIfResourceNotFound || hasResourceId(type, name)) resourceId(type, name) else null
    },
    null,
    location
)



class MethodCallFilter internal constructor(
    private val evaluateValues: () -> Values,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation
) : OpcodesFilter(opcodes, location) {

    internal constructor(
        definingClass: String? = null,
        name: String? = null,
        parameters: List<String>? = null,
        returnType: String? = null,
        opcodes: List<Opcode>? = null,
        location: InstructionLocation
    ) : this({ Values(definingClass, name, parameters, returnType) }, opcodes, location) {
        // Values known up front are checked when the filter is declared.
        evaluatedValues = evaluateValues()
    }

    /**
     * What a matching method call has. Evaluated when first needed, as these can come from the match
     * of another fingerprint.
     */
    internal class Values(
        val definingClass: String?,
        val name: String?,
        val parameters: List<String>?,
        val returnType: String?
    ) {
        val definingClassComparison = StringComparisonType.typeDeclarationToComparison(definingClass)
        val returnTypeComparison = StringComparisonType.typeDeclarationToComparison(returnType)
        val parameterTypeComparison = StringComparisonType.typeDeclarationToComparison(parameters)
    }

    private var evaluatedValues: Values? = null

    private val values: Values
        get() = evaluatedValues ?: evaluateValues().also { evaluatedValues = it }

    internal fun clearValues() {
        evaluatedValues = null
    }

    internal fun hasValues() = evaluatedValues != null

    val definingClass: String?
        get() = values.definingClass

    val name: String?
        get() = values.name

    val parameters: List<String>?
        get() = values.parameters

    val returnType: String?
        get() = values.returnType

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            ?: return false

        // Store local to avoid duplicate field access and Kotlin intrinsic null check calls.
        val values = values
        val nameLocal = values.name
        if (nameLocal != null && reference.name != nameLocal) {
            return false
        }

        val definingClassLocal = values.definingClass
        if (definingClassLocal != null) {
            val referenceClass = reference.definingClass

            // Check if 'this' defining class is used.
            // Would be nice if this also checked all super classes,
            // but doing so requires iteratively checking all superclasses
            // up to the root class since class defs are mere Strings.
            if (definingClassLocal == "this") {
                if (referenceClass != enclosingMethod.definingClass) {
                    return false
                }
            } else if (!values.definingClassComparison.compare(referenceClass, definingClassLocal)) {
                return false
            }
        }

        val returnTypeLocal = values.returnType
        if (returnTypeLocal != null && !values.returnTypeComparison.compare(reference.returnType, returnTypeLocal)) {
            return false
        }

        val parametersLocal = values.parameters
        if (parametersLocal != null && !parametersMatch(
                reference.parameterTypes,
                parametersLocal,
                values.parameterTypeComparison
            )
        ) {
            return false
        }

        return true
    }

    internal companion object {
        // The defining class can be an array, such as [Lcom/example/SomeEnum;->clone()Ljava/lang/Object;
        private val regex = Regex(
            """^(\[*L[^;]+;|\[+[BCSIJFDZ])->([^(\s]+)\(([^)]*)\)(\[*L[^;]+;|\[*[BCSIJFDZV])${'$'}"""
        )

        internal fun parseJvmMethodCall(
            methodSignature: String,
            opcodes: List<Opcode>? = null,
            location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
        ): MethodCallFilter {
            val matchResult = regex.matchEntire(methodSignature)
                ?: throw IllegalArgumentException("Invalid method signature: $methodSignature")

            val classDescriptor = matchResult.groupValues[1]
            val methodName = matchResult.groupValues[2]
            val paramDescriptorString = matchResult.groupValues[3]
            val returnDescriptor = matchResult.groupValues[4]

            val paramDescriptors = parseParameterDescriptors(paramDescriptorString)

            return MethodCallFilter(
                classDescriptor,
                methodName,
                paramDescriptors,
                returnDescriptor,
                opcodes,
                location
            )
        }

        /**
         * Parses a single JVM type descriptor or an array descriptor at the current position.
         * For example: Lcom/example/SomeClass; or I or [I or [Lcom/example/SomeClass;
         */
        private fun parseSingleType(params: String, startIndex: Int): Pair<String, Int> {
            var i = startIndex

            // Skip past array declaration, including multi-dimensional arrays.
            val paramsLength = params.length
            while (i < paramsLength && params[i] == '[') {
                i++
            }

            return if (i < paramsLength && params[i] == 'L') {
                // It's an object type starting with 'L', read until ';'
                val semicolonPos = params.indexOf(';', i)
                if (semicolonPos < 0) {
                    throw IllegalArgumentException("Malformed object descriptor (missing semicolon): $params")
                }
                // Substring from startIndex up to and including the semicolon.
                val typeDescriptor = params.substring(startIndex, semicolonPos + 1)
                typeDescriptor to (semicolonPos + 1)
            } else {
                // It's either a primitive or we've already consumed the array part
                // So just take one character (e.g. 'I', 'Z', 'B', etc.)
                val typeDescriptor = params.substring(startIndex, i + 1)
                typeDescriptor to (i + 1)
            }
        }

        /**
         * Parses the parameters into a list of JVM type descriptors.
         */
        private fun parseParameterDescriptors(paramString: String): List<String> {
            val result = mutableListOf<String>()
            var currentIndex = 0
            val stringLength = paramString.length

            while (currentIndex < stringLength) {
                val (type, nextIndex) = parseSingleType(paramString, currentIndex)
                result.add(type)
                currentIndex = nextIndex
            }

            return result
        }
    }
}

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * @param definingClass Defining class of the field call.
 *   For calls to a method in the same class, use 'this' as the defining class.
 *   Note: 'this' does not work for methods found in superclasses.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax
 *   described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes Opcode types to match. By default this matches any method call opcode: `Opcode.INVOKE_*`.
 *   If this filter must match specific types of method call, then specify the desired opcodes
 *   such as [Opcode.INVOKE_STATIC], [Opcode.INVOKE_STATIC_RANGE] to match only static calls.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: String? = null,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    definingClass,
    name,
    parameters,
    returnType,
    opcodes,
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * @param definingClass Defining class of the field call.
 *   For calls to a method in the same class, use 'this' as the defining class.
 *   Note: 'this' does not work for methods found in superclasses.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax
 *   described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match. By default this matches any method call opcode: `Opcode.INVOKE_*`.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: String? = null,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    definingClass,
    name,
    parameters,
    returnType,
    listOf(opcode),
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * @param reference Exact method reference to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    reference: MethodReference,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    definingClass = reference.definingClass,
    name = reference.name,
    parameters = reference.parameterTypes.map { it.toString() },
    returnType = reference.returnType,
    opcodes = null,
    location = location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * @param reference Exact method reference to match, which is evaluated when the fingerprint is matched,
 *   so it can come from the match of another fingerprint.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun methodCall(
    reference: () -> MethodReference,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    {
        val method = reference()
        MethodCallFilter.Values(
            method.definingClass,
            method.name,
            method.parameterTypes.map { it.toString() },
            method.returnType
        )
    },
    null,
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes Opcode types to match. By default this matches any method call opcode: `Opcode.INVOKE_*`.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun methodCall(
    definingClass: () -> CharSequence,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: String? = null,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass().toString(), name, parameters, returnType) },
    opcodes,
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes Opcode types to match. By default this matches any method call opcode: `Opcode.INVOKE_*`.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: () -> List<CharSequence>,
    returnType: String? = null,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass, name, parameters().map { it.toString() }, returnType) },
    opcodes,
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes Opcode types to match. By default this matches any method call opcode: `Opcode.INVOKE_*`.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: () -> CharSequence,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass, name, parameters, returnType().toString()) },
    opcodes,
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: () -> CharSequence,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: String? = null,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass().toString(), name, parameters, returnType) },
    listOf(opcode),
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: () -> List<CharSequence>,
    returnType: String? = null,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass, name, parameters().map { it.toString() }, returnType) },
    listOf(opcode),
    location
)

/**
 * Matches a method call, such as:
 * `invoke-virtual {v3, v4}, La;->b(I)V`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the method call. Type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the method. Compares using [StringComparisonType.EQUALS].
 * @param parameters Parameters of the method call. Parameter type semantics follows the syntax described in [StringComparisonType].
 * @param returnType Return type. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    definingClass: String? = null,
    name: String? = null,
    parameters: List<String>? = null,
    returnType: () -> CharSequence,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = MethodCallFilter(
    { MethodCallFilter.Values(definingClass, name, parameters, returnType().toString()) },
    listOf(opcode),
    location
)

/**
 * Method call for a copy pasted SMALI style method signature. e.g.:
 * `Landroid/view/View;->inflate(Landroid/content/Context;ILandroid/view/ViewGroup;)Landroid/view/View;`
 *
 * Should never be used with obfuscated method names or parameter/return types.
 *
 * @param smali Smali method call reference, such as
 *              `Landroid/view/View;->inflate(Landroid/content/Context;ILandroid/view/ViewGroup;)Landroid/view/View;`.
 * @param opcodes List of all possible opcodes to match. Defaults to matching all method calls types: `Opcode.INVOKE_*`.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    smali: String,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = parseJvmMethodCall(smali, opcodes, location)

/**
 * Method call for a copy pasted SMALI style method signature. e.g.:
 * `Landroid/view/View;->inflate(Landroid/content/Context;ILandroid/view/ViewGroup;)Landroid/view/View;`
 *
 * Should never be used with obfuscated method names or parameter/return types.
 *
 * @param smali Smali method call reference, such as
 *              `Landroid/view/View;->inflate(Landroid/content/Context;ILandroid/view/ViewGroup;)Landroid/view/View;`.
 * @param opcode Single opcode type to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun methodCall(
    smali: String,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = parseJvmMethodCall(smali, listOf(opcode), location)



class FieldAccessFilter internal constructor(
    private val evaluateValues: () -> Values,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation
) : OpcodesFilter(opcodes, location) {

    internal constructor(
        definingClass: String? = null,
        name: String? = null,
        type: String? = null,
        opcodes: List<Opcode>? = null,
        location: InstructionLocation
    ) : this({ Values(definingClass, name, type) }, opcodes, location) {
        // Values known up front are checked when the filter is declared.
        evaluatedValues = evaluateValues()
    }

    /**
     * What a matching field access has. Evaluated when first needed, as these can come from the match
     * of another fingerprint.
     */
    internal class Values(
        val definingClass: String?,
        val name: String?,
        val type: String?
    ) {
        val definingClassComparison = StringComparisonType.typeDeclarationToComparison(definingClass)
        val typeComparison = StringComparisonType.typeDeclarationToComparison(type)
    }

    private var evaluatedValues: Values? = null

    private val values: Values
        get() = evaluatedValues ?: evaluateValues().also { evaluatedValues = it }

    internal fun clearValues() {
        evaluatedValues = null
    }

    internal fun hasValues() = evaluatedValues != null

    val definingClass: String?
        get() = values.definingClass

    val name: String?
        get() = values.name

    val type: String?
        get() = values.type

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val reference = (instruction as? ReferenceInstruction)?.reference as? FieldReference
                ?: return false

        val values = values
        val nameLocal = values.name
        if (nameLocal != null && reference.name != nameLocal) {
            return false
        }

        val definingClassLocal = values.definingClass
        if (definingClassLocal != null) {
            val referenceClass = reference.definingClass

            if (definingClassLocal == "this") {
                if (referenceClass != enclosingMethod.definingClass) {
                    return false
                }
            } else if (!values.definingClassComparison.compare(referenceClass, definingClassLocal)) {
                return false
            }
        }

        val typeLocal = values.type
        if (typeLocal != null && !values.typeComparison.compare(reference.type, typeLocal)) {
            return false
        }

        return true
    }

    internal companion object {
        private val regex = Regex("""^(L[^;]+;)->([^:]+):(\[*L[^;]+;|\[*[BCSIJFDZV])${'$'}""")

        internal fun parseJvmFieldAccess(
            fieldSignature: String,
            opcodes: List<Opcode>? = null,
            location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
        ): FieldAccessFilter {
            val matchResult = regex.matchEntire(fieldSignature)
                ?: throw IllegalArgumentException("Invalid field access smali: $fieldSignature")

            return fieldAccess(
                definingClass = matchResult.groupValues[1],
                name = matchResult.groupValues[2],
                type = matchResult.groupValues[3],
                opcodes = opcodes,
                location = location
            )
        }
    }
}


/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param definingClass Defining class of the field call.
 *   For calls to a method in the same class, use 'this' as the defining class.
 *   Note: 'this' does not work for methods found in superclasses.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode type to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: String? = null,
    name: String? = null,
    type: String? = null,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = fieldAccess(
    definingClass,
    name,
    type,
    listOf(opcode),
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param definingClass Defining class of the field call.
 *   For calls to a method in the same class, use 'this' as the defining class.
 *   Note: 'this' does not work for methods found in superclasses.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 *                (`Opcode.IGET`, `Opcode.SGET`, `Opcode.IPUT`, `Opcode.SPUT`, etc).
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: String? = null,
    name: String? = null,
    type: String? = null,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    definingClass,
    name,
    type,
    opcodes,
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param reference Exact reference to match.
 * @param opcode List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 *               (`Opcode.IGET`, `Opcode.SGET`, `Opcode.IPUT`, `Opcode.SPUT`, etc).
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    reference: FieldReference,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    definingClass = reference.definingClass,
    name = reference.name,
    type = reference.type,
    opcodes = listOf(opcode),
    location = location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param reference Exact reference to match.
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 *                (`Opcode.IGET`, `Opcode.SGET`, `Opcode.IPUT`, `Opcode.SPUT`, etc).
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    reference: FieldReference,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    definingClass = reference.definingClass,
    name = reference.name,
    type = reference.type,
    opcodes = opcodes,
    location = location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param reference Exact reference to match, which is evaluated when the fingerprint is matched,
 *   so it can come from the match of another fingerprint.
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun fieldAccess(
    reference: () -> FieldReference,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    {
        val field = reference()
        FieldAccessFilter.Values(field.definingClass, field.name, field.type)
    },
    opcodes,
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun fieldAccess(
    definingClass: () -> CharSequence,
    name: String? = null,
    type: String? = null,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass().toString(), name, type) },
    opcodes,
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise, the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: String? = null,
    name: String? = null,
    type: () -> CharSequence,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass, name, type().toString()) },
    opcodes,
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: () -> CharSequence,
    name: String? = null,
    type: () -> CharSequence,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass().toString(), name, type().toString()) },
    opcodes,
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * @param reference Exact reference to match, which is evaluated when the fingerprint is matched,
 *   so it can come from the match of another fingerprint.
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun fieldAccess(
    reference: () -> FieldReference,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    {
        val field = reference()
        FieldAccessFilter.Values(field.definingClass, field.name, field.type)
    },
    listOf(opcode),
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise, the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun fieldAccess(
    definingClass: () -> CharSequence,
    name: String? = null,
    type: String? = null,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass().toString(), name, type) },
    listOf(opcode),
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise, the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: String? = null,
    name: String? = null,
    type: () -> CharSequence,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass, name, type().toString()) },
    listOf(opcode),
    location
)

/**
 * Matches a field call, such as:
 * `iget-object v0, p0, Lahhh;->g:Landroid/view/View;`
 *
 * Values given by a lambda are evaluated when the fingerprint is matched, so they can come from the match of
 * another fingerprint. A lambda for a type can return a class or a type.
 *
 * @param definingClass Defining class of the field call. For fields of the same class, use 'this' as the defining class.
 *   Otherwise, the type declaration follow the semantics described in [StringComparisonType].
 * @param name Full name of the field. Compares using [StringComparisonType.EQUALS].
 * @param type Class type of field. Type declaration follow the semantics described in [StringComparisonType].
 * @param opcode Single opcode to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    definingClass: () -> CharSequence,
    name: String? = null,
    type: () -> CharSequence,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = FieldAccessFilter(
    { FieldAccessFilter.Values(definingClass().toString(), name, type().toString()) },
    listOf(opcode),
    location
)

/**
 * Field access for a copy pasted SMALI style field access call. e.g.:
 * `Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;`
 *
 * Should never be used with obfuscated field names or obfuscated field types.
 * @param smali Smali field access statement, such as `Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;`.
 * @param opcodes List of all possible opcodes to match. Defaults to matching all get/put opcodes.
 *                (`Opcode.IGET`, `Opcode.SGET`, `Opcode.IPUT`, `Opcode.SPUT`, etc).
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    smali: String,
    opcodes: List<Opcode>? = null,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = parseJvmFieldAccess(smali, opcodes, location)

/**
 * Field access for a copy pasted SMALI style field access call. e.g.:
 * `Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;`
 *
 * Should never be used with obfuscated field names or obfuscated field types.
 *
 * @param smali Smali field access statement, such as `Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;`.
 * @param opcode Single opcode type to match.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun fieldAccess(
    smali: String,
    opcode: Opcode,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = parseJvmFieldAccess(smali, listOf(opcode), location)



/**
 * @param declaredComparison How to compare the string, or null for a raw string declared with
 * [Fingerprint.strings], which is compared using [Fingerprint.rawStringComparison].
 */
class StringFilter internal constructor(
    val string: () -> String,
    private val declaredComparison: StringComparisonType?,
    location: InstructionLocation
) : OpcodesFilter(listOf(Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO), location) {

    val comparison: StringComparisonType
        get() = declaredComparison ?: Fingerprint.rawStringComparison

    private val stringValueLazy = ClearableLazy(string)

    /**
     * Store the lambda value instead of calling it more than once.
     */
    internal val stringValue: String by stringValueLazy

    internal fun clearValues() = stringValueLazy.clear()

    internal fun hasValues() = stringValueLazy.isEvaluated

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val stringReference = (instruction as ReferenceInstruction).reference as StringReference
        return comparison.compare(stringReference.string, stringValue)
    }
}

/**
 * Literal String instruction.
 *
 * @param string string literal, using exact matching of [StringComparisonType.EQUALS].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun string(
    string: String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = StringFilter({ string }, StringComparisonType.EQUALS, location)

/**
 * Literal String instruction.
 *
 * @param string string literal, using exact matching of [StringComparisonType.EQUALS].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun string(
    string: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = StringFilter(string, StringComparisonType.EQUALS, location)

/**
 * Literal String instruction.
 *
 * @param string string literal.
 * @param comparison How to compare the string literal. For more precise matching of strings,
 *                   consider using [anyInstruction] with multiple exact string declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun string(
    string: String,
    /**
     * How to match a given string opcode literal. Default is exact string equality. For more
     * precise matching of multiple strings, consider using [anyInstruction] with multiple
     * exact string declarations.
     */
    comparison: StringComparisonType = StringComparisonType.EQUALS,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = StringFilter({ string }, comparison, location)

/**
 * Literal String instruction.
 *
 * @param string string literal.
 * @param comparison How to compare the string literal. For more precise matching of strings,
 *                   consider using [anyInstruction] with multiple exact string declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun string(
    string: () -> String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = StringFilter(string, comparison, location)



class NewInstanceFilter internal constructor (
    val type: () -> String,
    location: InstructionLocation
) : OpcodesFilter(listOf(Opcode.NEW_INSTANCE, Opcode.NEW_ARRAY), location) {

    private val typeValueLazy = ClearableLazy(type)

    /**
     * Store the lambda value instead of calling it more than once.
     */
    internal val typeValue: String by typeValueLazy

    private val comparisonLazy = ClearableLazy {
        StringComparisonType.typeDeclarationToComparison(typeValue)
    }

    val comparison by comparisonLazy

    internal fun clearValues() {
        typeValueLazy.clear()
        comparisonLazy.clear()
    }

    internal fun hasValues() = typeValueLazy.isEvaluated

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val reference = (instruction as ReferenceInstruction).reference as TypeReference
        return comparison.compare(reference.type, typeValue)
    }
}

/**
 * Opcode type [Opcode.NEW_INSTANCE] or [Opcode.NEW_ARRAY] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun newInstance(
    type: String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = NewInstanceFilter({ type }, location)

/**
 * Opcode type [Opcode.NEW_INSTANCE] or [Opcode.NEW_ARRAY] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun newInstance(
    type: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = NewInstanceFilter(type, location)

/**
 * Opcode type [Opcode.NEW_INSTANCE] or [Opcode.NEW_ARRAY] of a class, such as the class of another fingerprint.
 *
 * @param type The class, which is evaluated when the fingerprint is matched.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
@JvmName("newInstanceOfClass")
fun newInstance(
    type: () -> ClassDef,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = NewInstanceFilter({ type().type }, location)

/**
 * Opcode type [Opcode.NEW_INSTANCE] or [Opcode.NEW_ARRAY] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param comparison How to compare the opcode class type. For more precise matching of types,
 *                   consider using [anyInstruction] with multiple exact type declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun newInstance(
    type: String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = NewInstanceFilter({ type }, location)

/**
 * Opcode type [Opcode.NEW_INSTANCE] or [Opcode.NEW_ARRAY] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param comparison How to compare the opcode class type. For more precise matching of types,
 *                   consider using [anyInstruction] with multiple exact type declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun newInstance(
    type: () -> String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = NewInstanceFilter(type, location)



class InstanceOfFilter internal constructor(
    val type: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) : OpcodeFilter(Opcode.INSTANCE_OF, location) {

    private val typeValueLazy = ClearableLazy(type)

    /**
     * Store the lambda value instead of calling it more than once.
     */
    internal val typeValue: String by typeValueLazy

    private val comparisonLazy = ClearableLazy {
        StringComparisonType.typeDeclarationToComparison(typeValue)
    }

    val comparison by comparisonLazy

    internal fun clearValues() {
        typeValueLazy.clear()
        comparisonLazy.clear()
    }

    internal fun hasValues() = typeValueLazy.isEvaluated

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val reference = (instruction as ReferenceInstruction).reference as TypeReference
        return comparison.compare(reference.type, typeValue)
    }
}

/**
 * Opcode type [Opcode.INSTANCE_OF] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun instanceOf(
    type: String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = InstanceOfFilter({ type }, location)

/**
 * Opcode type [Opcode.INSTANCE_OF] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun instanceOf(
    type: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = InstanceOfFilter(type, location)

/**
 * Opcode type [Opcode.INSTANCE_OF] of a class, such as the class of another fingerprint.
 *
 * @param type The class, which is evaluated when the fingerprint is matched.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
@JvmName("instanceOfClass")
fun instanceOf(
    type: () -> ClassDef,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = InstanceOfFilter({ type().type }, location)

/**
 * Opcode type [Opcode.INSTANCE_OF] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun instanceOf(
    type: String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter({ type }, location, Opcode.INSTANCE_OF)

/**
 * Opcode type [Opcode.INSTANCE_OF] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun instanceOf(
    type: () -> String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter(type, location, Opcode.INSTANCE_OF)



/**
 * @param opcode [Opcode.INSTANCE_OF] only for the hidden [instanceOf] functions with a comparison.
 *               Patches are compiled to get this class from them, so they cannot give an [InstanceOfFilter].
 */
class CheckCastFilter internal constructor(
    val type: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere(),
    opcode: Opcode = Opcode.CHECK_CAST
) : OpcodeFilter(opcode, location) {

    private val typeValueLazy = ClearableLazy(type)

    /**
     * Store the lambda value instead of calling it more than once.
     */
    internal val typeValue: String by typeValueLazy

    private val comparisonLazy = ClearableLazy {
        StringComparisonType.typeDeclarationToComparison(typeValue)
    }

    val comparison by comparisonLazy

    internal fun clearValues() {
        typeValueLazy.clear()
        comparisonLazy.clear()
    }

    internal fun hasValues() = typeValueLazy.isEvaluated

    override fun matches(
        enclosingMethod: Method,
        instruction: Instruction
    ): Boolean {
        if (!super.matches(enclosingMethod, instruction)) {
            return false
        }

        val reference = (instruction as ReferenceInstruction).reference as TypeReference
        return comparison.compare(reference.type, typeValue)
    }
}

/**
 * Opcode type [Opcode.CHECK_CAST] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
fun checkCast(
    type: String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter({ type }, location)

/**
 * Opcode type [Opcode.CHECK_CAST] with a non obfuscated class type.
 *
 * @param type Class type semantics as described in [StringComparisonType].
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
fun checkCast(
    type: () -> String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter(type, location)

/**
 * Opcode type [Opcode.CHECK_CAST] of a class, such as the class of another fingerprint.
 *
 * @param type The class, which is evaluated when the fingerprint is matched.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@OverloadResolutionByLambdaReturnType
@JvmName("checkCastToClass")
fun checkCast(
    type: () -> ClassDef,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter({ type().type }, location)

/**
 * Opcode type [Opcode.CHECK_CAST] with a non obfuscated class type using the provided string comparison type.
 *
 * @param type Class type.
 * @param comparison How to compare the opcode class type. For more precise matching of types,
 *                   consider using [anyInstruction] with multiple exact type declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun checkCast(
    type: String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter({ type }, location)

/**
 * Opcode type [Opcode.CHECK_CAST] with a non obfuscated class type using the provided string comparison type.
 *
 * @param type Class type.
 * @param comparison How to compare the opcode class type. For more precise matching of types,
 *                   consider using [anyInstruction] with multiple exact type declarations.
 * @param location Where this filter is allowed to match. Default is anywhere after the previous instruction.
 */
@Deprecated(
    "Instead use non comparison constructor where comparison is based on the type declaration",
    level = DeprecationLevel.HIDDEN
)
fun checkCast(
    type: () -> String,
    comparison: StringComparisonType,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = CheckCastFilter(type, location)
