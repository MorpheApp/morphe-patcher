/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

@file:Suppress("DEPRECATION", "unused", "MemberVisibilityCanBePrivate")

package app.morphe.patcher

import app.morphe.patcher.Fingerprint.Companion.SLOW_MATCH_NANOS
import app.morphe.patcher.extensions.InstructionExtensions.instructionsOrNull
import app.morphe.patcher.logging.toLogString
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.currentBytecode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.PatchClasses
import app.morphe.patcher.util.mapInParallel
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import java.lang.ref.WeakReference
import java.util.BitSet
import java.util.concurrent.TimeUnit
import java.util.logging.Logger
import java.util.stream.Collectors
import kotlin.time.Duration.Companion.nanoseconds

/**
 * @param classFingerprint Fingerprint that finds the class this fingerprint resolves against.
 * @param declaredDefiningClass Defining class, evaluated when first needed.
 * @param declaredSuperclass Superclass, evaluated when first needed.
 * @param declaredInterfaces Interfaces, evaluated when first needed.
 * @param declaredReturnType Return type, evaluated when first needed.
 * @param declaredParameters Parameters, evaluated when first needed.
 * @param filters A list of filters to match, declared in the order they are matched.
 *                Each filter matches relative to the previous filter match, using the
 *                [InstructionFilter.location] of the filter. Some locations, such as
 *                [InstructionLocation.MatchBeforeImmediately], match an instruction that appears
 *                before the previous filter match. If a filter cannot match, then the filters
 *                declared before it are retried with their next matching instruction.
 * @param stringFilters A list of string filters that match anywhere in the method in any order.
 * @param custom A custom condition for this fingerprint.
 */
open class Fingerprint private constructor(
    val classFingerprint: Fingerprint?,
    private val declaredDefiningClass: (() -> CharSequence)?,
    private val declaredSuperclass: (() -> CharSequence)?,
    private val declaredInterfaces: (() -> List<CharSequence>)?,
    name: String?,
    accessFlags: List<AccessFlags>?,
    isStatic: Boolean?,
    private val declaredReturnType: (() -> CharSequence)?,
    private val declaredParameters: (() -> List<CharSequence>)?,
    val filters: List<InstructionFilter>?,
    val stringFilters: List<StringFilter>?,
    val custom: ((method: Method, classDef: ClassDef) -> Boolean)?
) {
    internal val name: String? = name
    internal val isStatic: Boolean? = isStatic

    /**
     * The string values of [stringFilters].
     */
    val strings: List<String>?
        get() = stringFilters?.map { it.stringValue }

    @Deprecated(
        "Instead use matched method fields",
        replaceWith = ReplaceWith("method.definingClass"),
        level = DeprecationLevel.HIDDEN
    )
    fun getDefiningClass(): String? = definingClass

    @Deprecated(
        "Instead use matched method fields",
        replaceWith = ReplaceWith("method.name"),
        level = DeprecationLevel.HIDDEN
    )
    fun getName(): String? = name

    @Deprecated(
        "Instead use matched method fields",
        replaceWith = ReplaceWith("method.returnType"),
        level = DeprecationLevel.HIDDEN
    )
    fun getReturnType(): String? = returnType

    @Deprecated(
        "Instead use matched method fields",
        replaceWith = ReplaceWith("method.parameterTypes"),
        level = DeprecationLevel.HIDDEN
    )
    fun getParameters(): List<String>? = parameters

    /**
     * A fingerprint for a method. A fingerprint is a partial description of a method,
     * used to uniquely match a method by its characteristics.
     *
     * See the patcher documentation for more detailed explanations and example fingerprinting.
     *
     * @param classFingerprint Fingerprint that finds the class this fingerprint resolves against.
     *                         Cannot be declared with [definingClass].
     * @param definingClass Defining class. Type declaration follow the semantics described in [StringComparisonType].
     *                      Cannot be declared with [classFingerprint].
     * @param superclass The direct superclass of the defining class.
     *                   Type declaration follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param name Exact method name.
     * @param accessFlags The exact access flags using values of [AccessFlags].
     *                    Access flags can change between app versions. If only static or
     *                    non-static matters, instead declare [isStatic].
     * @param isStatic If the method is static. All other access flags are ignored.
     *                 Cannot be declared with [accessFlags]. To match a constructor declare
     *                 `name = "<init>"`, or for a static initializer declare `name = "<clinit>"`.
     * @param returnType The return type. Type declaration follow the semantics described in [StringComparisonType].
     * @param parameters The parameters. Type declaration follow the semantics described in [StringComparisonType].
     * @param filters A list of filters to match, declared in the order they are matched.
     *                Each filter matches relative to the previous filter match, using the
     *                [InstructionFilter.location] of the filter. Some locations, such as
     *                [InstructionLocation.MatchBeforeImmediately], match an instruction that appears
     *                before the previous filter match. If a filter cannot match, then the filters
     *                declared before it are retried with their next matching instruction.
     * @param strings A list of strings that appear anywhere in the method in any order. Compared using [String.equals].
     * @param custom A custom condition for this fingerprint.
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint,
        constantOrNull(definingClass),
        constantOrNull(superclass),
        constantOrNull(interfaces),
        name,
        accessFlags,
        isStatic,
        constantOrNull(returnType),
        constantOrNull(parameters),
        filters,
        rawStringFilters(strings),
        custom
    )

    /**
     * A fingerprint for a method. A fingerprint is a partial description of a method,
     * used to uniquely match a method by its characteristics.
     *
     * See the patcher documentation for more detailed explanations and example fingerprinting.
     *
     * The strings parameter is a Collection and not a List because List<StringFilter>
     * has the same JVM signature as List<String>. The parameter is required and not nullable,
     * so calls that do not declare string filters always resolve to the List<String> constructor.
     *
     * @param classFingerprint Fingerprint that finds the class this fingerprint resolves against.
     *                         Cannot be declared with [definingClass].
     * @param definingClass Defining class. Type declaration follow the semantics described in [StringComparisonType].
     *                      Cannot be declared with [classFingerprint].
     * @param superclass The direct superclass of the defining class.
     *                   Type declaration follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param name Exact method name.
     * @param accessFlags The exact access flags using values of [AccessFlags].
     *                    Access flags can change between app versions. If only static or
     *                    non-static matters, instead declare [isStatic].
     * @param isStatic If the method is static. All other access flags are ignored.
     *                 Cannot be declared with [accessFlags]. To match a constructor declare
     *                 `name = "<init>"`, or for a static initializer declare `name = "<clinit>"`.
     * @param returnType The return type. Type declaration follow the semantics described in [StringComparisonType].
     * @param parameters The parameters. Type declaration follow the semantics described in [StringComparisonType].
     * @param filters A list of filters to match, declared in the order they are matched.
     *                Each filter matches relative to the previous filter match, using the
     *                [InstructionFilter.location] of the filter. Some locations, such as
     *                [InstructionLocation.MatchBeforeImmediately], match an instruction that appears
     *                before the previous filter match. If a filter cannot match, then the filters
     *                declared before it are retried with their next matching instruction.
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     * @param custom A custom condition for this fingerprint.
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint,
        constantOrNull(definingClass),
        constantOrNull(superclass),
        constantOrNull(interfaces),
        name,
        accessFlags,
        isStatic,
        constantOrNull(returnType),
        constantOrNull(parameters),
        filters,
        strings.toList(),
        custom
    )

    //
    // Constructors where values are given by lambdas, so they can come from the match of another
    // fingerprint. Each declares a lambda without a default value, so calls that declare no lambda
    // always resolve to the constructors above.
    //
    // A single lambda can be declared together with values that are not lambdas. More than one lambda
    // uses the constructor of the first lambda value, which does not declare the values before it and
    // declares the values after it as lambdas. Calls with a single lambda and no other of these values
    // resolve to it, as it has fewer parameters, and they declare the same fingerprint.
    //

    /**
     * A fingerprint for a method where [definingClass] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param definingClass Defining class.
     *                      Cannot be declared with [classFingerprint].
     *                      Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                      Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: () -> CharSequence,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = definingClass,
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [definingClass] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param definingClass Defining class.
     *                      Cannot be declared with [classFingerprint].
     *                      Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                      Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: () -> CharSequence,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = definingClass,
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [superclass] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: () -> CharSequence,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = superclass,
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [superclass] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: () -> CharSequence,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = superclass,
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [interfaces] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: () -> List<CharSequence>,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [interfaces] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: () -> List<CharSequence>,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [returnType] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: () -> CharSequence,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [returnType] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: () -> CharSequence,
        parameters: List<CharSequence>? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = constantOrNull(parameters),
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [parameters] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: () -> List<CharSequence>,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = parameters,
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [parameters] is given by a lambda. The lambda is evaluated when
     * the fingerprint is matched, so it can come from the match of another fingerprint.
     * A lambda for a type can return a class or a type.
     *
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        definingClass: String? = null,
        superclass: String? = null,
        interfaces: List<String>? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: String? = null,
        parameters: () -> List<CharSequence>,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = constantOrNull(definingClass),
        declaredSuperclass = constantOrNull(superclass),
        declaredInterfaces = constantOrNull(interfaces),
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = constantOrNull(returnType),
        declaredParameters = parameters,
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [definingClass] and any of [superclass], [interfaces], [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param definingClass Defining class.
     *                      Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                      Type declarations follow the semantics described in [StringComparisonType].
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        definingClass: () -> CharSequence,
        superclass: (() -> CharSequence)? = null,
        interfaces: (() -> List<CharSequence>)? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = null,
        declaredDefiningClass = definingClass,
        declaredSuperclass = superclass,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [definingClass] and any of [superclass], [interfaces], [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param definingClass Defining class.
     *                      Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                      Type declarations follow the semantics described in [StringComparisonType].
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        definingClass: () -> CharSequence,
        superclass: (() -> CharSequence)? = null,
        interfaces: (() -> List<CharSequence>)? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = null,
        declaredDefiningClass = definingClass,
        declaredSuperclass = superclass,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [superclass] and any of [interfaces], [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        superclass: () -> CharSequence,
        interfaces: (() -> List<CharSequence>)? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = superclass,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [superclass] and any of [interfaces], [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param superclass The direct superclass of the defining class.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        superclass: () -> CharSequence,
        interfaces: (() -> List<CharSequence>)? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = superclass,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [interfaces] and any of [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        interfaces: () -> List<CharSequence>,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = null,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [interfaces] and any of [returnType] or [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param interfaces Interfaces the defining class directly implements, declared in any order.
     *                   The class can implement other interfaces not declared here.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        interfaces: () -> List<CharSequence>,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: (() -> CharSequence)? = null,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = null,
        declaredInterfaces = interfaces,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    /**
     * A fingerprint for a method where [returnType] and optionally [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: () -> CharSequence,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = null,
        declaredInterfaces = null,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = rawStringFilters(strings),
        custom = custom
    )

    /**
     * A fingerprint for a method where [returnType] and optionally [parameters] are given by lambdas.
     * Each lambda is evaluated when the fingerprint is matched, so it can come from the match of
     * another fingerprint. A lambda for a type can return a class or a type.
     *
     * To give more than one value with a lambda, each of `definingClass`, `superclass`, `interfaces`,
     * `returnType` and `parameters` that is declared must be given by a lambda.
     * Other parameters are the same as a fingerprint declared without a lambda.
     *
     * @param returnType The return type.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param parameters The parameters.
     *                   Evaluated when the fingerprint is matched, and is evaluated again after [clearMatch].
     *                   Type declarations follow the semantics described in [StringComparisonType].
     * @param strings A list of [string] filters that match anywhere in the method in any order.
     *                Filters cannot declare an [InstructionLocation].
     */
    constructor(
        classFingerprint: Fingerprint? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        isStatic: Boolean? = null,
        returnType: () -> CharSequence,
        parameters: (() -> List<CharSequence>)? = null,
        filters: List<InstructionFilter>? = null,
        strings: Collection<StringFilter>,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        declaredDefiningClass = null,
        declaredSuperclass = null,
        declaredInterfaces = null,
        name = name,
        accessFlags = accessFlags,
        isStatic = isStatic,
        declaredReturnType = returnType,
        declaredParameters = parameters,
        filters = filters,
        stringFilters = strings.toList(),
        custom = custom
    )

    //
    // Constructors of Morphe Patcher 1.x, kept for binary compatibility with patches built
    // for older versions. Hidden so calls from source always resolve to the constructors above.
    //

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        classFingerprint: Fingerprint? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        returnType: String? = null,
        parameters: List<String>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        classFingerprint = classFingerprint,
        name = name,
        accessFlags = accessFlags,
        returnType = returnType,
        parameters = parameters,
        filters = filters,
        strings = strings,
        custom = custom
    )

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        definingClass: String? = null,
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        returnType: String? = null,
        parameters: List<String>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        definingClass = definingClass,
        name = name,
        accessFlags = accessFlags,
        returnType = returnType,
        parameters = parameters,
        filters = filters,
        strings = strings,
        custom = custom
    )

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String? = null,
        accessFlags: List<AccessFlags>? = null,
        returnType: String? = null,
        parameters: List<String>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        name = name,
        accessFlags = accessFlags,
        returnType = returnType,
        parameters = parameters,
        filters = filters,
        strings = strings,
        custom = custom
    )

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        accessFlags: List<AccessFlags>? = null,
        returnType: String? = null,
        parameters: List<String>? = null,
        filters: List<InstructionFilter>? = null,
        strings: List<String>? = null,
        custom: ((method: Method, classDef: ClassDef) -> Boolean)? = null
    ) : this(
        accessFlags = accessFlags,
        returnType = returnType,
        parameters = parameters,
        filters = filters,
        strings = strings,
        custom = custom
    )

    // Holds a reference to all constructed fingerprints so that they can be later cleared.
    internal companion object {
        /**
         * Guarded by itself, since patch bundles can be loaded on several threads at a time.
         */
        private val fingerprintList = mutableListOf<WeakReference<Fingerprint>>()

        private val logger = Logger.getLogger(Fingerprint::class.java.name)

        /**
         * The number of classes from which on [matchAll] uses all cores. Matching a few classes takes less time
         * than handing them to other threads.
         */
        private const val MINIMUM_PARALLEL_CLASSES = 16

        /**
         * How the classes or methods are split. Some take much longer than others, so there are more tasks
         * than cores.
         */
        private const val MINIMUM_PARALLEL_TASK_SIZE = 8
        private const val MAXIMUM_PARALLEL_TASKS = 64

        /**
         * Resolving a fingerprint that takes longer than this is logged if
         * [PatcherConfig.validate] is set.
         */
        private val SLOW_MATCH_NANOS = TimeUnit.MILLISECONDS.toNanos(10)

        /**
         * The indexes of the declared methods limit the candidate classes only
         * if the instruction indexes leave more classes than this.
         */
        private const val DECLARATION_CANDIDATES_MIN_CLASSES = 1000

        /**
         * How raw strings declared with [strings] are compared. Only patches built for a version of
         * Morphe Patcher older than 2.0.0 use [StringComparisonType.CONTAINS], see
         * [PatcherBehavior.EXACT_FINGERPRINT_STRINGS].
         */
        @Volatile
        internal var rawStringComparison = StringComparisonType.EQUALS

        /**
         * If the filters before an instruction filter that does not match are retried with their next
         * matching instruction. Only patches built for a version of Morphe Patcher older than 2.0.0
         * retry only the first filter, see [PatcherBehavior.RETRY_ALL_INSTRUCTION_FILTERS].
         */
        @Volatile
        internal var retryAllFilters = true

        /**
         * Raw strings are matched using [rawStringComparison].
         */
        private fun rawStringFilters(strings: List<String>?) =
            strings?.map { string -> StringFilter({ string }, null, InstructionLocation.MatchAfterAnywhere()) }

        private fun constantOrNull(value: String?): (() -> CharSequence)? =
            value?.let(::ConstantValue)

        private fun constantOrNull(value: List<CharSequence>?): (() -> List<CharSequence>)? =
            value?.let(::ConstantValue)

        fun clearFingerprints() {
            synchronized(fingerprintList) {
                // Fingerprints declared as objects are used again if the same patches are applied again,
                // so only references to fingerprints that no longer exist are removed.
                fingerprintList.removeAll { reference ->
                    val fingerprint = reference.get()
                    fingerprint?.clearMatch()
                    fingerprint == null
                }
            }
        }
    }

    internal val accessFlags: Int? = accessFlags?.fold(0) { acc, it -> acc or it.value }

    /**
     * Bits of the method access flags that must equal [accessFlagsValue].
     * Exact [accessFlags] compare all bits, [isStatic] compares only the static bit,
     * and zero compares nothing.
     */
    private val accessFlagsMask: Int = when {
        this.accessFlags != null -> -1
        isStatic != null -> AccessFlags.STATIC.value
        else -> 0
    }

    private val accessFlagsValue: Int = this.accessFlags
        ?: if (isStatic == true) AccessFlags.STATIC.value else 0

    /**
     * Values of this fingerprint that can be given by a lambda. Evaluated when first needed,
     * as these can come from the match of another fingerprint.
     */
    private class Values(
        val definingClass: String?,
        val superclass: String?,
        val interfaces: List<String>?,
        returnType: String?,
        val parameters: List<String>?,
        accessFlags: Int?
    ) {
        init {
            require(interfaces == null || interfaces.isNotEmpty()) {
                "Interfaces cannot be empty"
            }
        }

        // Constructor always has return type of void.
        val returnType: String? = if (accessFlags != null && AccessFlags.CONSTRUCTOR.isSet(accessFlags)
            && returnType == "V"
        ) null else returnType

        val definingClassComparison = StringComparisonType.typeDeclarationToComparison(definingClass)

        val returnTypeComparison = StringComparisonType.typeDeclarationToComparison(returnType)

        val parameterTypeComparison = StringComparisonType.typeDeclarationToComparison(parameters)

        val superclassComparison = StringComparisonType.typeDeclarationToComparison(superclass)

        val interfaceComparisons = StringComparisonType.typeDeclarationToComparison(interfaces)

        /**
         * What every matching method declares.
         */
        fun methodDeclaration(name: String?) = PatchClasses.MethodDeclaration(
            name,
            returnType.takeIf { returnTypeComparison == StringComparisonType.EQUALS },
            parameters?.size,
            parameters.orEmpty().filterIndexed { index, _ ->
                parameterTypeComparison[index] == StringComparisonType.EQUALS
            }
        )
    }

    private fun evaluateValues() = Values(
        declaredDefiningClass?.invoke()?.toString(),
        declaredSuperclass?.invoke()?.toString(),
        declaredInterfaces?.invoke()?.map { it.toString() },
        declaredReturnType?.invoke()?.toString(),
        declaredParameters?.invoke()?.map { it.toString() },
        accessFlags
    )

    /**
     * If no value is given by a lambda, so the values never change.
     */
    private val valuesAreConstant = listOf(
        declaredDefiningClass,
        declaredSuperclass,
        declaredInterfaces,
        declaredReturnType,
        declaredParameters
    ).all { it == null || it is ConstantValue<*> }

    // Values known up front are checked when the fingerprint is declared.
    private var evaluatedValues: Values? = if (valuesAreConstant) evaluateValues() else null

    private val values: Values
        get() = evaluatedValues ?: evaluateValues().also { evaluatedValues = it }

    internal val definingClass: String?
        get() = values.definingClass

    internal val superclass: String?
        get() = values.superclass

    internal val interfaces: List<String>?
        get() = values.interfaces

    internal val returnType: String?
        get() = values.returnType

    internal val parameters: List<String>?
        get() = values.parameters

    init {
        // Verify an empty fingerprint wasn't declared.
        if (declaredDefiningClass == null && name == null && accessFlags == null && isStatic == null
            && declaredReturnType == null && declaredParameters == null && filters == null
            && stringFilters == null && custom == null && declaredSuperclass == null
            && declaredInterfaces == null
        ) {
            throw IllegalArgumentException("At least one field must be set")
        }

        require(filters == null || filters.isNotEmpty()) {
            "Filters cannot be empty"
        }

        require(accessFlags == null || isStatic == null) {
            "Cannot specify both accessFlags and isStatic"
        }

        stringFilters?.forEach { filter ->
            require(filter.location is InstructionLocation.MatchAfterAnywhere) {
                "Strings match in any order and cannot declare an instruction location: ${filter.location}"
            }
        }

        if (declaredDefiningClass != null && classFingerprint != null) {
            throw IllegalArgumentException("Cannot specify both definingClass and classFingerprint")
        }

        synchronized(fingerprintList) { fingerprintList += WeakReference(this) }
    }

    @Suppress("ktlint:standard:backing-property-naming")
    // Backing field needed for lazy initialization.
    private var _matchOrNull: Match? = null

    /**
     * Clears the current match and the values it and its filters evaluated from lambdas,
     * forcing this fingerprint to resolve again.
     * This method should only be used if this fingerprint is re-used after it's modified,
     * and the prior match indexes are no longer correct.
     */
    fun clearMatch() {
        clearOwnMatch()
        classFingerprint?.clearMatch()
    }

    /**
     * Same as [clearMatch], but [classFingerprint] keeps its match.
     */
    private fun clearOwnMatch() {
        _matchOrNull = null
        if (!valuesAreConstant) evaluatedValues = null
        filters?.forEach { filter -> filter.clearEvaluatedValues() }
        stringFilters?.forEach { filter -> filter.clearEvaluatedValues() }
    }

    /**
     * The match for this [Fingerprint], or `null` if no matches exist.
     */
    fun matchOrNull(): Match? {
        if (_matchOrNull != null) return _matchOrNull

        if (validate) {
            return logIfSlow {
                val classFingerprintLocal = classFingerprint
                val matches = if (classFingerprintLocal != null) {
                    classFingerprintLocal.classFingerprintClasses().flatMap { classDef ->
                        matchAllOrNull(classDef) ?: emptyList()
                    }.ifEmpty { null }
                } else {
                    matchAllOrNullUntimed()
                }
                singleMatchOrNull(matches)
            }
        }

        // Must check first.
        if (classFingerprint != null) {
            return matchOrNull(classFingerprint.matchOrNull()?.originalClassDef ?: return null)
        }

        val patchClasses = currentBytecode.patchClasses
        val methodDeclaration = values.methodDeclaration(name)

        // Use string declarations to first check only the classes
        // that contain one or more fingerprint strings.
        val filterStrings = mutableListOf<String>()
        findFilterStrings(filterStrings)

        fun machAllClassMethods(
            value: PatchClasses.ClassDefWrapper,
            methods: Iterable<Method> = value.methods
        ): Match? {
            if (!patchClasses.canDeclare(value, methodDeclaration)) return null
            val classDef = value.classDef
            if (!classMatches(classDef)) return null

            methods.forEach { method ->
                val match = matchMethodOrNull(method, classDef)
                if (match != null) {
                    return match
                }
            }
            return null
        }

        if (definingClass != null) {
            val candidates = definingClassPrefixCandidates()
            if (candidates == null) {
                forEachDefiningClass { value ->
                    val match = machAllClassMethods(value)
                    if (match != null) {
                        return match
                    }
                }
                return null
            }

            candidates.classes.forEach { value ->
                val match = machAllClassMethods(value, candidates.methodsOf(value))
                if (match != null) return match
            }
            return null
        }

        filterStrings.forEach { string ->
            currentBytecode.patchClasses.getClassesFromOpcodeStringLiteral(string)?.forEach { stringClass ->
                val value = machAllClassMethods(stringClass)
                if (value != null) {
                    return value
                }
            }
        }

        indexedCandidates()?.let { candidates ->
            candidates.classes.forEach { value ->
                val match = machAllClassMethods(value, candidates.methodsOf(value))
                if (match != null) return match
            }

            // Every matching method has the indexed values, so no other class can match.
            return null
        }

        if (filterStrings.isNotEmpty()) {
            // The strings are declared only in anyInstruction filters, which can also match
            // instructions without strings. Check the classes with strings first.
            currentBytecode.patchClasses.getAllClassesWithStrings().forEach { stringClass ->
                val value = machAllClassMethods(stringClass)
                if (value != null) {
                    return value
                }
            }
        }

        // Check all classes.
        (patchClasses.classesDeclaring(methodDeclaration) ?: patchClasses.classMap.values).forEach { value ->
            val value = machAllClassMethods(value)
            if (value != null) {
                return value
            }
        }

        return null
    }

    /**
     * Checks that a class to match against is the class that [classFingerprint] resolves to.
     *
     * @return False if [classFingerprint] does not match, and then this fingerprint also does not match.
     * @throws IllegalArgumentException If [classFingerprint] resolves to a different class.
     */
    private fun classFingerprintMatches(classType: String): Boolean {
        val classFingerprintLocal = classFingerprint ?: return true

        val classTypes = if (validate) {
            classFingerprintLocal.classFingerprintClasses().map { it.type }
        } else {
            listOfNotNull(classFingerprintLocal.matchOrNull()?.classType)
        }
        if (classTypes.isEmpty()) return false

        require(classType in classTypes) {
            "Fingerprint class fingerprint: $classFingerprintLocal resolves to a different class: " +
                    "${classTypes.joinToString()} than the match classDef parameter: $classType"
        }
        return true
    }

    /**
     * Match using a [ClassDef].
     *
     * @param classDef The class to match against.
     * @return The [Match] if a match was found or if the
     *         fingerprint is already matched to a method, null otherwise.
     */
    fun matchOrNull(
        classDef: ClassDef
    ): Match? {
        if (!classFingerprintMatches(classDef.type)) return null

        if (_matchOrNull != null) return _matchOrNull

        if (validate) {
            return singleMatchOrNull(matchAllOrNull(classDef))
        }

        if (!classMatches(classDef)) return null

        for (method in methodsOf(classDef)) {
            val match = matchMethodOrNull(method, classDef)
            if (match != null) {
                return match
            }
        }

        return null
    }

    /**
     * Match using a [Method].
     * The class is retrieved from the method.
     *
     * @param method The method to match against.
     * @return The [Match] if a match was found or if the fingerprint is previously matched to a method,
     *         otherwise `null`.
     */
    fun matchOrNull(
        method: Method
    ): Match? {
        if (!classFingerprintMatches(method.definingClass)) return null

        if (_matchOrNull != null) return _matchOrNull

        return matchOrNull(method, classDefBy(method.definingClass))
    }

    /**
     * Match using a [Method].
     *
     * @param method The method to match against.
     * @param classDef The class the method is a member of.
     * @return The [Match] if a match was found or if the fingerprint is previously matched to a method,
     *         otherwise `null`.
     */
    fun matchOrNull(
        method: Method,
        classDef: ClassDef
    ): Match? {
        if (_matchOrNull != null) return _matchOrNull

        if (!classMatches(classDef)) return null

        return matchMethodOrNull(method, classDef)
    }

    /**
     * The first method of [classDef] that matches, or null if none match.
     * Like [matchAllOrNull], this does not keep the match.
     */
    private fun firstMatchInClassOrNull(classDef: ClassDef): Match? {
        if (!classMatches(classDef)) return null

        for (method in methodsOf(classDef)) {
            val match = matchMethodOrNull(method, classDef) ?: continue
            _matchOrNull = null
            return match
        }

        return null
    }

    /**
     * The classes this fingerprint matches when it is the [classFingerprint] of another fingerprint.
     * Used only if [PatcherConfig.validate] is set, so the other fingerprint can be checked
     * against every class instead of only the first match. Empty if this fingerprint does not match.
     */
    private fun classFingerprintClasses(): List<ClassDef> {
        val matches = matchAllOrNull() ?: return emptyList()
        _matchOrNull = null

        return matches.distinctBy { it.classType }.map { it.originalClassDef }
    }

    /**
     * Runs [block] and logs if resolving this fingerprint took longer than [SLOW_MATCH_NANOS].
     *
     * The time does not include building the instruction indexes, as that is done only once
     * by whichever fingerprint resolves first. The time of other fingerprints resolved by [block],
     * such as [classFingerprint], is also not included as those are timed on their own.
     */
    private inline fun <T> logIfSlow(block: () -> T): T {
        val patchClasses = currentBytecode.patchClasses
        val indexStartNanos = patchClasses.indexBuildNanos
        val nestedStartNanos = currentBytecode.fingerprintMatchNanos
        val startNanos = System.nanoTime()

        val result = block()

        val excludedNanos = (patchClasses.indexBuildNanos - indexStartNanos) +
                (currentBytecode.fingerprintMatchNanos - nestedStartNanos)
        val matchNanos = System.nanoTime() - startNanos - excludedNanos
        // Lets an outer fingerprint exclude the time of this fingerprint.
        currentBytecode.fingerprintMatchNanos += matchNanos

        if (matchNanos > SLOW_MATCH_NANOS) {
            logger.info(
                "Fingerprint took ${matchNanos.nanoseconds.toLogString()} to resolve: $this"
            )
        }

        return result
    }

    /**
     * Sets the match to the only entry of [matches], used if [PatcherConfig.validate] is set.
     *
     * @throws PatchException If more than one method matches.
     */
    private fun singleMatchOrNull(matches: List<Match>?): Match? {
        if (matches == null) return null

        if (matches.size > 1) {
            throw PatchException(
                "Fingerprint validation failed. Expected a single match but found ${matches.size} matches: $this " +
                    "Matched methods: ${matches.joinToString { it.methodReference.toString() }}"
            )
        }

        _matchOrNull = matches.first()
        return _matchOrNull
    }

    /**
     * If the class matches [superclass] and [interfaces].
     * Checked once for each class, so methods of classes that cannot match are not loaded.
     */
    private fun classMatches(classDef: ClassDef): Boolean {
        val values = values
        val superclassLocal = values.superclass
        if (superclassLocal != null) {
            val classSuperclass = classDef.superclass ?: return false
            if (!values.superclassComparison.compare(classSuperclass, superclassLocal)) return false
        }

        val interfacesLocal = values.interfaces
        if (interfacesLocal != null) {
            val classInterfaces = classDef.interfaces
            for (index in interfacesLocal.indices) {
                val declaredInterface = interfacesLocal[index]
                val comparison = values.interfaceComparisons[index]
                if (classInterfaces.none { comparison.compare(it, declaredInterface) }) return false
            }
        }

        return true
    }

    /**
     * Match using a [Method] without checking for a previous match.
     * The caller must check [classMatches].
     *
     * Values that need no decoding are checked first, because each read of a
     * name or a type of dex backed method decodes the string again.
     */
    private fun matchMethodOrNull(
        method: Method,
        classDef: ClassDef
    ): Match? = findMatch(method, classDef)?.also { _matchOrNull = it }

    /**
     * Same as [matchMethodOrNull], but does not keep the match.
     */
    private fun findMatch(
        method: Method,
        classDef: ClassDef
    ): Match? = if (declarationMatches(method, classDef)) findInstructionsMatch(method, classDef) else null

    /**
     * If everything matches but the instructions, which are left for [findInstructionsMatch].
     */
    private fun declarationMatches(
        method: Method,
        classDef: ClassDef
    ): Boolean {
        if ((method.accessFlags and accessFlagsMask) != accessFlagsValue) {
            return false
        }

        // Store local to avoid duplicate field access and Kotlin intrinsic null check calls.
        val values = values
        val parametersLocal = values.parameters
        val parameterTypes = if (parametersLocal == null) {
            null
        } else {
            method.parameterTypes.also { parameterTypes ->
                if (parameterTypes.size != parametersLocal.size) return false
            }
        }

        val nameLocal = name
        if (nameLocal != null && nameLocal != method.name) {
            return false
        }

        val returnTypeLocal = values.returnType
        if (returnTypeLocal != null) {
            if (!values.returnTypeComparison.compare(method.returnType, returnTypeLocal)) {
                return false
            }
        }

        if (parameterTypes != null && !parametersMatch(
                parameterTypes,
                parametersLocal!!,
                values.parameterTypeComparison
            )) {
            return false
        }

        val definingClassLocal = values.definingClass
        if (definingClassLocal != null && !values.definingClassComparison.compare(classDef.type, definingClassLocal)) {
            return false
        }

        val customLocal = custom
        return customLocal == null || customLocal.invoke(method, classDef)
    }

    /**
     * Matches the strings and the instruction filters. It changes nothing of this fingerprint, so several
     * threads can match different methods once the filters have no lambda left to evaluate.
     */
    private fun findInstructionsMatch(
        method: Method,
        classDef: ClassDef
    ): Match? {
        if (method is MutableMethod && !method.isImplementationCreated && !sourceInstructionsCanMatch(method)) {
            return null
        }

        // Unordered string declarations.
        val stringFiltersLocal = stringFilters
        val stringMatches = if (stringFiltersLocal == null) {
            null
        } else {
            matchUnorderedStrings(method, stringFiltersLocal) ?: return null
        }

        val filtersLocal = filters
        val instructionMatches = if (filtersLocal == null) {
            null
        } else {
            val instructions = method.instructionsOrNull?.let { it as? List<Instruction> ?: it.toList() } ?: return null

            if (retryAllFilters) {
                matchFilters(method, instructions, filtersLocal)
            } else {
                matchFiltersRetryingFirstFilter(method, instructions, filtersLocal)
            } ?: return null
        }

        return Match(
            classDef,
            method,
            instructionMatches,
            stringMatches
        )
    }

    /**
     * Matches each filter with a different string instruction, in any order.
     *
     * @return The matches in the order the filters are declared, or null if the filters do not match.
     */
    private fun matchUnorderedStrings(method: Method, filters: List<StringFilter>): List<Match.StringMatch>? {
        val instructions = method.instructionsOrNull ?: return null

        // Indexed by the declared string filter, so the results are in the declared order.
        val matches = arrayOfNulls<Match.StringMatch>(filters.size)
        var remaining = matches.size

        for ((instructionIndex, instruction) in instructions.withIndex()) {
            if (remaining == 0) break

            val string = instruction.constStringOrNull() ?: continue
            val index = filters.indices.firstOrNull { index ->
                val filter = filters[index]
                matches[index] == null && filter.comparison.compare(string, filter.stringValue)
            } ?: continue

            matches[index] = Match.StringMatch(string, instructionIndex)
            remaining--
        }

        if (remaining == 0) return matches.map { it!! }

        // A string that more than one filter matches was used for the filter declared first,
        // and that filter may also match a string that no other filter matches.
        // Patches built for an old version compare raw strings differently, and are matched the way they were.
        if (remaining == matches.size || rawStringComparison != StringComparisonType.EQUALS ||
            filters.all { it.comparison == StringComparisonType.EQUALS }
        ) {
            return null
        }
        return matchAmbiguousStrings(instructions, filters)
    }

    /**
     * Same as [matchUnorderedStrings], but if a filter only matches strings that are used for
     * other filters, then the other filters are changed to use different strings.
     */
    private fun matchAmbiguousStrings(
        instructions: Iterable<Instruction>,
        filters: List<StringFilter>
    ): List<Match.StringMatch>? {
        val strings = instructions.mapIndexedNotNull { index, instruction ->
            instruction.constStringOrNull()?.let { Match.StringMatch(it, index) }
        }
        // The index of the string each filter uses, or -1.
        val used = IntArray(filters.size) { -1 }

        fun useString(filterIndex: Int, tried: BitSet): Boolean {
            val filter = filters[filterIndex]
            strings.forEachIndexed { stringIndex, match ->
                if (tried[stringIndex] || !filter.comparison.compare(match.string, filter.stringValue)) {
                    return@forEachIndexed
                }
                tried.set(stringIndex)

                val usedBy = used.indexOf(stringIndex)
                if (usedBy < 0 || useString(usedBy, tried)) {
                    used[filterIndex] = stringIndex
                    return true
                }
            }
            return false
        }

        return if (filters.indices.all { useString(it, BitSet()) }) used.map { strings[it] } else null
    }

    private fun Instruction.constStringOrNull(): String? {
        if (opcode != Opcode.CONST_STRING && opcode != Opcode.CONST_STRING_JUMBO) return null

        return ((this as ReferenceInstruction).reference as StringReference).string
    }

    /**
     * Matches each filter relative to the match of the filter declared before it. If a filter
     * cannot match, then the filter before it is retried with its next matching instruction, and so on
     * back to the first filter. Each filter tries instructions in the order its location searches,
     * and the first combination of instructions that matches every filter is used.
     *
     * @return The matches in the order the filters are declared, or null if the filters do not match.
     */
    private fun matchFilters(
        method: Method,
        instructions: List<Instruction>,
        filters: List<InstructionFilter>
    ): List<Match.InstructionMatch>? {
        val lastMethodIndex = instructions.lastIndex
        val lastFilterIndex = filters.lastIndex
        // The instruction index each filter matched.
        val matchIndexes = IntArray(filters.size)
        // The instruction index each filter continues searching from.
        val searchIndexes = IntArray(filters.size)
        // Created once a filter after the first filter does not match.
        var failures: FilterFailures? = null

        var filterIndex = 0
        searchIndexes[0] = filters.first().location.searchStartIndex(-1, lastMethodIndex)

        while (true) {
            val filter = filters[filterIndex]
            val location = filter.location
            val previousIndex = if (filterIndex == 0) -1 else matchIndexes[filterIndex - 1]
            val searchStep = if (location.searchesBackwards) -1 else 1
            var subIndex = searchIndexes[filterIndex]
            var matchedIndex = -1

            while (subIndex in 0..lastMethodIndex &&
                location.indexIsValidForMatching(previousIndex, subIndex)
            ) {
                if (filter.matches(method, instructions[subIndex])) {
                    matchedIndex = subIndex
                    break
                }
                subIndex += searchStep
            }

            if (matchedIndex < 0) {
                if (filterIndex == 0) {
                    return null // First filter has no more matches to start from.
                }

                if (failures == null) failures = FilterFailures(filters.size, instructions.size)
                failures.add(filterIndex, location, previousIndex)

                // Retry the previous filter.
                filterIndex--
                continue
            }

            matchIndexes[filterIndex] = matchedIndex
            // If this filter is retried, then searching continues after this match.
            searchIndexes[filterIndex] = matchedIndex + searchStep

            if (filterIndex == lastFilterIndex) {
                return List(filters.size) { index ->
                    val instructionIndex = matchIndexes[index]
                    Match.InstructionMatch(filters[index], instructionIndex, instructions[instructionIndex])
                }
            }

            val nextLocation = filters[filterIndex + 1].location
            if (failures != null && failures.contains(filterIndex + 1, nextLocation, matchedIndex)) {
                continue // The next filter already failed after this index, so retry this filter.
            }

            filterIndex++
            searchIndexes[filterIndex] = nextLocation.searchStartIndex(matchedIndex, lastMethodIndex)
        }
    }

    /**
     * Matches as patches built for a version of Morphe Patcher older than 2.0.0 expect.
     * If a filter cannot match, then only the first filter is retried with its next matching
     * instruction, and the first filter is not retried if it searches backwards.
     *
     * @return The matches in the order the filters are declared, or null if the filters do not match.
     */
    private fun matchFiltersRetryingFirstFilter(
        method: Method,
        instructions: List<Instruction>,
        filters: List<InstructionFilter>
    ): List<Match.InstructionMatch>? {
        val lastMethodIndex = instructions.lastIndex
        var instructionMatches : MutableList<Match.InstructionMatch>? = null

        val firstLocation = filters.first().location
        var firstInstructionIndex = firstLocation.searchStartIndex(-1, lastMethodIndex)
        var lastMatchIndex = -1

        firstFilterLoop@ while (true) {
            // Matched index of the first filter.
            var firstFilterIndex = -1

            for (filterIndex in filters.indices) {
                val filter = filters[filterIndex]
                val location = filter.location
                val searchStep = if (location.searchesBackwards) -1 else 1
                var subIndex = if (filterIndex == 0) {
                    firstInstructionIndex
                } else {
                    location.searchStartIndex(lastMatchIndex, lastMethodIndex)
                }
                var instructionsMatched = false

                while (subIndex in 0..lastMethodIndex &&
                    location.indexIsValidForMatching(
                        lastMatchIndex, subIndex
                    )
                ) {
                    val instruction = instructions[subIndex]
                    if (filter.matches(method, instruction)) {
                        lastMatchIndex = subIndex

                        if (filterIndex == 0) {
                            firstFilterIndex = subIndex
                        }
                        if (instructionMatches == null) {
                            instructionMatches = ArrayList(filters.size)
                        }
                        instructionMatches += Match.InstructionMatch(filter, subIndex, instruction)
                        instructionsMatched = true
                        break
                    }
                    subIndex += searchStep
                }

                if (!instructionsMatched) {
                    if (filterIndex == 0) {
                        return null // First filter has no more matches to start from.
                    }

                    if (firstLocation.searchesBackwards) {
                        return null // First filter is not retried with a different index.
                    }

                    // Retrying moves the first filter match forward, which can only move the
                    // previous match of this filter forward. A filter that searches everything
                    // after the previous match cannot match after retrying.
                    if (location is InstructionLocation.MatchAfterAnywhere ||
                        location is InstructionLocation.MatchAfterLast
                    ) {
                        return null // Filter does not match anywhere, no need to continue.
                    }

                    // Try again with the first filter, starting from
                    // the next possible first filter index.
                    firstInstructionIndex = firstFilterIndex + 1
                    lastMatchIndex = -1
                    instructionMatches?.clear()
                    continue@firstFilterLoop
                }
            }

            // All instruction filters matches.
            return instructionMatches
        }
    }

    /**
     * Until the implementation of a mutable method is created, the instructions of the method
     * are the instructions of the source method. Checks if each string and filter matches any
     * instruction of the source method, so the implementation of a mutable method that
     * cannot match is not created.
     *
     * @return False if the method cannot match.
     */
    private fun sourceInstructionsCanMatch(method: MutableMethod): Boolean {
        val stringFiltersLocal = stringFilters
        val filtersLocal = filters
        if (stringFiltersLocal == null && filtersLocal == null) return true
        // Custom filters can depend on more than the values of the instructions.
        if (filtersLocal != null && !filtersLocal.all(::isBundledFilter)) return true

        val instructions = method.sourceMethod.instructionsOrNull ?: return true

        val stringsMatched = BooleanArray(stringFiltersLocal?.size ?: 0)
        val filtersMatched = BooleanArray(filtersLocal?.size ?: 0)
        var remaining = stringsMatched.size + filtersMatched.size

        for (instruction in instructions) {
            stringFiltersLocal?.forEachIndexed { index, filter ->
                if (!stringsMatched[index] && filter.matches(method, instruction)) {
                    stringsMatched[index] = true
                    remaining--
                }
            }

            filtersLocal?.forEachIndexed { index, filter ->
                if (!filtersMatched[index] && filter.matches(method, instruction)) {
                    filtersMatched[index] = true
                    remaining--
                }
            }

            if (remaining == 0) return true
        }

        return false
    }

    private fun isBundledFilter(filter: InstructionFilter): Boolean =
        if (filter is AnyInstruction) filter.filters.all(::isBundledFilter)
        else filter::class in BUNDLED_INSTRUCTION_FILTERS

    private fun findFilterStrings(stringEqualMatch: MutableList<String>) {
        fun addStringFilterLiterals(list: List<StringFilter>) {
            list.forEach { filter ->
                stringEqualMatch.add(filter.stringValue)
            }
        }

        // Unordered string declarations.
        stringFilters?.let(::addStringFilterLiterals)

        if (filters != null) {
            fun filterStringFilterInstances(list: List<InstructionFilter>) =
                list.filterIsInstance<StringFilter>()

            addStringFilterLiterals(filterStringFilterInstances(filters))

            // Use strings declared inside anyInstruction.
            filters.filterIsInstance<AnyInstruction>().forEach { anyFilter ->
                addStringFilterLiterals(filterStringFilterInstances(anyFilter.filters))
            }
        }
    }

    /**
     * Matches all methods in the class that match, or returns NULL if none match.
     */
    fun matchAllOrNull(classDef: ClassDef): List<Match>? {
        if (!classMatches(classDef)) return null

        val matches = methodsOf(classDef).mapNotNull { method ->
            matchMethodOrNull(method, classDef)
        }.ifEmpty { return null }

        clearOwnMatch()
        return matches
    }

    /**
     * Matches all methods in the target app that match, or returns NULL if none match.
     * Match method index will be the first match in the method.
     */
    fun matchAllOrNull(): List<Match>? = matchAllOrNull(firstPerClass = false)

    /**
     * @param firstPerClass If true, only the first matching method of each class is matched.
     */
    private fun matchAllOrNull(firstPerClass: Boolean): List<Match>? {
        if (validate) {
            return logIfSlow { matchAllOrNullUntimed(firstPerClass) }
        }

        return matchAllOrNullUntimed(firstPerClass)
    }

    private fun matchAllOrNullUntimed(firstPerClass: Boolean = false): List<Match>? {
        // matchAll is an independent search, not an extension of a cached match.
        // The class fingerprint may no longer match, if a patch changed the method it matched.
        clearOwnMatch()

        if (classFingerprint != null) {
            if (!currentBytecode.validate) {
                val classDef = classFingerprint.matchOrNull()?.originalClassDef ?: return null
                return if (firstPerClass) {
                    firstMatchInClassOrNull(classDef)?.let(::listOf)
                } else {
                    matchAllOrNull(classDef)
                }
            }

            // Only one of the classes the class fingerprint matches can contain matches.
            val matchesByClass = classFingerprint.classFingerprintClasses().mapNotNull { classDef ->
                if (firstPerClass) {
                    firstMatchInClassOrNull(classDef)?.let(::listOf)
                } else {
                    matchAllOrNull(classDef)
                }
            }
            if (matchesByClass.size > 1) {
                throw PatchException(
                    "Fingerprint validation failed. Expected matches in a single class but found " +
                        "${matchesByClass.size} classes: $this Matched classes: " +
                        matchesByClass.joinToString { it.first().classType }
                )
            }
            return matchesByClass.firstOrNull()
        }

        val patchClasses = currentBytecode.patchClasses
        val methodDeclaration = values.methodDeclaration(name)
        val matches = mutableListOf<Match>()

        fun machAllClassMethods(
            value: PatchClasses.ClassDefWrapper,
            methods: Iterable<Method>,
            found: MutableList<Match>
        ) {
            if (!patchClasses.canDeclare(value, methodDeclaration)) return
            val classDef = value.classDef
            if (!classMatches(classDef)) return

            for (method in methods) {
                val match = findMatch(method, classDef)
                if (match != null) {
                    found += match
                    if (firstPerClass) return
                }
            }
        }

        fun matchAllClasses(
            classes: Collection<PatchClasses.ClassDefWrapper>,
            methodsOf: (PatchClasses.ClassDefWrapper) -> Iterable<Method>
        ) {
            // If only the first match of a class is wanted, then a custom block is not called after that
            // match, so each method has to be matched before the next.
            if (classes.size < MINIMUM_PARALLEL_CLASSES || !canMatchInstructionsInParallel() ||
                custom != null && firstPerClass
            ) {
                classes.forEach { value -> machAllClassMethods(value, methodsOf(value), matches) }
                return
            }

            if (custom == null) {
                classes.inParallelTasks { task ->
                    ArrayList<Match>().also { found ->
                        task.forEach { value -> machAllClassMethods(value, methodsOf(value), found) }
                    }
                }.forEach(matches::addAll)
                return
            }

            // A custom block is code of a patch, which can do anything, so it is called on this thread,
            // for the same methods and in the same order as if they were matched one after another.
            val declared = ArrayList<Pair<Method, ClassDef>>()
            classes.forEach { value ->
                if (!patchClasses.canDeclare(value, methodDeclaration)) return@forEach
                val classDef = value.classDef
                if (!classMatches(classDef)) return@forEach

                methodsOf(value).forEach { method ->
                    if (declarationMatches(method, classDef)) declared += method to classDef
                }
            }
            declared.inParallelTasks { task ->
                task.mapNotNull { (method, classDef) -> findInstructionsMatch(method, classDef) }
            }.forEach(matches::addAll)
        }

        if (definingClass != null) {
            val candidates = definingClassPrefixCandidates()
            if (candidates == null) {
                forEachDefiningClass { value -> machAllClassMethods(value, value.methods, matches) }
            } else {
                matchAllClasses(candidates.classes, candidates::methodsOf)
            }
            return matches.ifEmpty { null }
        }

        if (canUseInstructionIndexes()) {
            indexedCandidates()?.let { candidates ->
                matchAllClasses(candidates.classes, candidates::methodsOf)
                return matches.ifEmpty { null }
            }
        }

        // Check all classes.
        matchAllClasses(
            patchClasses.classesDeclaring(methodDeclaration) ?: patchClasses.classMap.values
        ) { value -> value.methods }

        return matches.ifEmpty { null }
    }

    /**
     * If several threads can match the instructions of different methods. Custom filters are code of a patch
     * and can do anything, and so can the lambda of a value, unless it was already evaluated.
     */
    private fun canMatchInstructionsInParallel(): Boolean {
        fun canMatch(filters: List<InstructionFilter>?) =
            filters == null || filters.all { filter -> isBundledFilter(filter) && filter.hasEvaluatedValues }

        return canMatch(filters) && canMatch(stringFilters)
    }

    /**
     * Matches parts of the elements on all cores.
     *
     * @return What [match] returns for each part, in the order of the elements.
     */
    private fun <T> Collection<T>.inParallelTasks(match: (List<T>) -> List<Match>): List<List<Match>> =
        chunked(maxOf(MINIMUM_PARALLEL_TASK_SIZE, size / MAXIMUM_PARALLEL_TASKS)).mapInParallel(match)

    /**
     * Custom instruction filters could do logical filtering,
     * so only fingerprints with bundled filters use the instruction indexes.
     */
    private fun canUseInstructionIndexes() = filters?.all(::isBundledFilter) ?: (stringFilters != null)

    /**
     * The classes the instruction indexes allow for a [definingClass] that is not an exact type,
     * such as a package. Matching the methods checks the defining class of each candidate.
     *
     * @return Null if [definingClass] is an exact type, which is a single lookup, or if the
     * instruction indexes cannot limit the classes, which leaves iterating the classes that
     * match [definingClass].
     */
    private fun definingClassPrefixCandidates(): PatchClasses.Candidates? {
        if (values.definingClassComparison == StringComparisonType.EQUALS) return null
        if (!canUseInstructionIndexes()) return null
        return indexedCandidates()
    }

    /**
     * Iterates all classes that match [definingClass].
     */
    private inline fun forEachDefiningClass(action: (PatchClasses.ClassDefWrapper) -> Unit) {
        val values = values
        val definingClassLocal = values.definingClass!!
        val classMap = currentBytecode.patchClasses.classMap

        val definingClassComparisonLocal = values.definingClassComparison
        if (definingClassComparisonLocal == StringComparisonType.EQUALS) {
            classMap[definingClassLocal]?.let(action)
            return
        }

        classMap.forEach { (type, wrapper) ->
            // Mutable classes can be renamed. The type of immutable classes is
            // the map key, which avoids decoding the type of dex backed classes.
            val classDef = wrapper.classDef
            val classType = if (classDef is MutableClass) classDef.type else type
            if (definingClassComparisonLocal.compare(classType, definingClassLocal)) {
                action(wrapper)
            }
        }
    }

    /**
     * The methods of [classDef]. Uses the methods cached by the class map if possible.
     */
    private fun methodsOf(classDef: ClassDef): Iterable<Method> {
        if (classDef is MutableClass) return classDef.methods

        val wrapper = currentBytecode.patchClasses.classMap[classDef.type]
        return if (wrapper != null && wrapper.classDef === classDef) wrapper.methods else classDef.methods
    }

    /**
     * Classes that can have a matching method, or null if the instruction indexes cannot limit the classes.
     *
     * Each matching method has an instruction for each string and each filter that is not part of
     * another filter, so a class without the indexed values of one of them cannot match.
     * Custom instruction filters could do logical filtering, so filters are used only if all
     * filters are bundled filters.
     */
    private fun indexedCandidates(): PatchClasses.Candidates? {
        val patchClasses = currentBytecode.patchClasses
        val conditions = ArrayList<PatchClasses.IndexCondition>()
        conditions += requiredStringConditions()

        val filtersLocal = filters
        if (filtersLocal != null && filtersLocal.all(::isBundledFilter)) {
            filtersLocal.forEach { filter ->
                // A literal that does not exist in this app cannot match anywhere.
                if (filter is LiteralFilter && filter.literalValue == null) {
                    return PatchClasses.Candidates(emptyList(), emptyMap())
                }

                // Strings that all matching methods have are already added.
                if (filter !is StringFilter) {
                    filter.addIndexConditions(patchClasses, conditions)
                }
            }
        }
        if (conditions.isEmpty()) return null

        // If all the values are common, such as a small literal or a type of the Java library, the declared
        // method can leave much fewer classes, and then the classes of the common values are not intersected.
        // Finding the classes that declare it reads the methods of every class, so it is done only if needed.
        val declaration = if (conditions.minOf { it.indexedClasses.size } > DECLARATION_CANDIDATES_MIN_CLASSES) {
            values.methodDeclaration(name)
        } else {
            null
        }

        return patchClasses.candidateConditionClasses(conditions, declaration)
    }

    /**
     * Adds a condition for each value this filter requires an instruction to have.
     *
     * @return False if this filter can match instructions without indexed values.
     */
    private fun InstructionFilter.addIndexConditions(
        patchClasses: PatchClasses,
        conditions: MutableList<PatchClasses.IndexCondition>
    ): Boolean {
        val conditionsSize = conditions.size

        fun addType(type: String?) {
            if (type != null && isIndexedType(type)) {
                conditions += patchClasses.typeCondition(type)
            }
        }

        fun addMemberName(name: String?) {
            if (name != null) {
                conditions += patchClasses.memberNameCondition(name)
            }
        }

        when (this) {
            is LiteralFilter -> {
                val literal = literalValue
                conditions += if (literal == null) {
                    // A literal that does not exist in this app matches no instruction.
                    PatchClasses.IndexCondition(emptyList(), emptyList()) { false }
                } else {
                    patchClasses.literalCondition(literal)
                }
            }
            is StringFilter -> conditions += stringConditions(listOf(this)).single()
            is MethodCallFilter -> {
                addType(definingClass)
                addMemberName(name)
                addType(returnType)
                parameters?.forEach(::addType)
            }
            is FieldAccessFilter -> {
                addType(definingClass)
                addMemberName(name)
                addType(type)
            }
            is NewInstanceFilter -> addType(typeValue)
            is InstanceOfFilter -> addType(typeValue)
            is CheckCastFilter -> addType(typeValue)
            is AnyInstruction -> {
                // A class can match if it can match any of the filters.
                val alternatives = filters.map { filter ->
                    val alternative = ArrayList<PatchClasses.IndexCondition>()
                    if (!filter.addIndexConditions(patchClasses, alternative)) return false
                    alternative
                }
                val indexedClasses = patchClasses.indexedClassesOfAny(
                    alternatives.map { alternative -> alternative.map { it.indexedClasses } }
                )
                val changedClasses = alternatives.flatten().flatMapTo(LinkedHashSet()) { it.changedClasses!! }
                conditions += PatchClasses.IndexCondition(indexedClasses, changedClasses) { values ->
                    alternatives.any { alternative -> alternative.all { it.isSatisfiedBy(values) } }
                }
            }
        }

        return conditions.size > conditionsSize
    }

    /**
     * A condition for each string that all matching methods have,
     * from the unordered strings and the string filters that are not part of another filter.
     */
    private fun requiredStringConditions(): List<PatchClasses.IndexCondition> {
        val requiredStrings = ArrayList<StringFilter>()
        stringFilters?.let(requiredStrings::addAll)
        filters?.filterIsInstanceTo(requiredStrings)

        return stringConditions(requiredStrings)
    }

    /**
     * A condition for the string of each filter, in the order of the filters.
     */
    private fun stringConditions(stringFilters: List<StringFilter>): List<PatchClasses.IndexCondition> =
        stringIndexedClasses(stringFilters).mapIndexed { index, indexedClasses ->
            val string = stringFilters[index].stringValue
            val comparison = stringFilters[index].comparison
            val addedStrings = currentBytecode.patchClasses.getClassesByAddedStrings()
            val changedClasses = if (comparison == StringComparisonType.EQUALS) {
                addedStrings[string].orEmpty()
            } else {
                addedStrings.entries.filter { comparison.compare(it.key, string) }.flatMap { it.value }
            }
            PatchClasses.IndexCondition(indexedClasses, changedClasses) { values ->
                if (comparison == StringComparisonType.EQUALS) string in values.strings
                else values.strings.any { comparison.compare(it, string) }
            }
        }

    /**
     * Indexed classes with a string that each filter can match, in the order of the filters.
     */
    private fun stringIndexedClasses(
        stringFilters: List<StringFilter>
    ): List<List<PatchClasses.ClassDefWrapper>> {
        if (stringFilters.isEmpty()) return emptyList()

        val stringMap = currentBytecode.patchClasses.getClassesByReferenceMap()

        val indexedClasses = stringFilters.map { filter ->
            if (filter.comparison == StringComparisonType.EQUALS) stringMap[filter.stringValue].orEmpty() else ArrayList()
        }

        val partialMatches = stringFilters.indices.filter { index ->
            stringFilters[index].comparison != StringComparisonType.EQUALS
        }
        if (partialMatches.isNotEmpty()) {
            val partialClasses = partialMatches.map { HashSet<PatchClasses.ClassDefWrapper>() }
            val comparisons = partialMatches.map { stringFilters[it].comparison }
            val strings = partialMatches.map { stringFilters[it].stringValue }
            // A large app has about a million strings, of which few match, so they are compared in parallel.
            val matchingEntries = stringMap.entries.parallelStream().filter { (instructionString, _) ->
                partialMatches.indices.any { index -> comparisons[index].compare(instructionString, strings[index]) }
            }.collect(Collectors.toList())
            matchingEntries.forEach { (instructionString, classes) ->
                partialMatches.indices.forEach { index ->
                    if (comparisons[index].compare(instructionString, strings[index])) {
                        partialClasses[index].addAll(classes)
                    }
                }
            }
            partialMatches.forEachIndexed { index, filterIndex ->
                (indexedClasses[filterIndex] as MutableList).addAll(partialClasses[index])
            }
        }

        return indexedClasses
    }

    /**
     * If the indexes have the classes that reference this type declaration. Primitive types are not indexed.
     */
    private fun isIndexedType(type: String): Boolean = type.length > 1 && type != "this" &&
            StringComparisonType.typeDeclarationToComparison(type) == StringComparisonType.EQUALS

    fun patchException() = PatchException("Failed to match the fingerprint: $this")

    /**
     * The exception if this fingerprint does not match.
     * If that is because [classFingerprint] does not match, then it is the exception of [classFingerprint].
     */
    private fun noMatchException(): PatchException {
        val classFingerprintLocal = classFingerprint ?: return patchException()

        val classMatches = if (validate) {
            classFingerprintLocal.classFingerprintClasses().isNotEmpty()
        } else {
            classFingerprintLocal.matchOrNull() != null
        }
        return if (classMatches) patchException() else classFingerprintLocal.noMatchException()
    }

    /**
     * A named fingerprint class (such as an `object` declaration) is identified by its class name.
     * Other fingerprints, such as ones built inside a patch, are described by their declared fields.
     */
    override fun toString(): String {
        if (javaClass != Fingerprint::class.java && !javaClass.isAnonymousClass) {
            return super.toString()
        }

        // Lambdas are not evaluated here, as they can depend on a fingerprint that does not match.
        val values = evaluatedValues
        fun describe(declared: (() -> Any)?, evaluated: Any?): Any? = when {
            declared == null -> null
            values != null -> evaluated
            declared is ConstantValue<*> -> declared
            else -> "lambda"
        }

        val fields = buildList {
            classFingerprint?.let { add("classFingerprint=$it") }
            describe(declaredDefiningClass, values?.definingClass)?.let { add("definingClass=$it") }
            describe(declaredSuperclass, values?.superclass)?.let { add("superclass=$it") }
            describe(declaredInterfaces, values?.interfaces)?.let { add("interfaces=$it") }
            name?.let { add("name=$it") }
            accessFlags?.let { add("accessFlags=${AccessFlags.formatAccessFlagsForMethod(it)}") }
            isStatic?.let { add("isStatic=$it") }
            describe(declaredReturnType, values?.returnType)?.let { add("returnType=$it") }
            describe(declaredParameters, values?.parameters)?.let { add("parameters=$it") }
            filters?.let { filters -> add("filters=${filters.map { it.javaClass.simpleName }}") }
            strings?.let { add("strings=$it") }
            custom?.let { add("custom") }
        }
        return "Fingerprint(${fields.joinToString()})"
    }

    /**
     * The match for this [Fingerprint].
     *
     * @return The [Match] of this fingerprint.
     * @throws PatchException If the [Fingerprint] failed to match.
     */
    fun match() = matchOrNull() ?: throw noMatchException()

    /**
     * Match using a [ClassDef].
     *
     * @param classDef The class to match against.
     * @return The [Match] of this fingerprint.
     * @throws PatchException If the fingerprint failed to match.
     */
    fun match(
        classDef: ClassDef
    ) = matchOrNull(classDef) ?: throw noMatchException()

    /**
     * Match using a [Method].
     * The class is retrieved from the method.
     *
     * @param method The method to match against.
     * @return The [Match] of this fingerprint.
     * @throws PatchException If the fingerprint failed to match.
     */
    fun match(
        method: Method
    ) = matchOrNull(method) ?: throw noMatchException()

    /**
     * Match using a [Method].
     *
     * @param method The method to match against.
     * @param classDef The class the method is a member of.
     * @return The [Match] of this fingerprint.
     * @throws PatchException If the fingerprint failed to match.
     */
    fun match(
        method: Method,
        classDef: ClassDef
    ) = matchOrNull(method, classDef) ?: throw patchException()

    /**
     * Matches all methods in the target app.
     *
     * @param classDef The class the method is a member of.
     * @return All methods that match.
     * @throws PatchException If the fingerprint failed to match methods.
     */
    fun matchAll(
        classDef: ClassDef
    ) = matchAllOrNull(classDef) ?: throw patchException()

    /**
     * Matches all methods in the target app, requiring the number of matches
     * to be in the specified range. A range including zero is allowed and
     * returns an empty list if no matches exist.
     *
     * @param classDef The class the method is a member of.
     * @return All methods that match.
     * @throws PatchException If the fingerprint failed to match.
     */
    fun matchAll(classDef: ClassDef, range: IntRange): List<Match> {
        val matches = matchAllOrNull(classDef)

        return checkMatchesRange(matches, range, ::patchException)
    }

    /**
     * Match all methods in the target app.
     *
     * @return All methods that match.
     * @throws PatchException If the fingerprint failed to match any methods.
     */
    fun matchAll() = matchAllOrNull() ?: throw noMatchException()

    /**
     * Match all methods in the target app, requiring the number of matches to be
     * in the specified range. A range including zero is allowed and returns an
     * empty list if no matches exist.
     *
     * @return All methods that match.
     * @throws PatchException If the number of matches is outside the range of [range].
     */
    fun matchAll(range: IntRange): List<Match> {
        val matches = matchAllOrNull()

        return checkMatchesRange(matches, range)
    }

    private fun checkMatchesRange(
        matches: List<Match>?,
        range: IntRange,
        noMatchException: () -> PatchException = ::noMatchException
    ): List<Match> {
        if (matches == null) {
            if (range.first == 0) {
                return emptyList()
            }
            throw noMatchException()
        }

        if (matches.size !in range) {
            throw PatchException("Expected a number of matches in $range but instead found ${matches.size}: $this")
        }

        return matches
    }

    /**
     * The mutable classes of all methods in the target app that match, or null if no method matches.
     * Each class is included once, even if more than one of its methods match.
     *
     * Each class becomes a mutable copy that replaces the original class in the app.
     * Use [matchAllOrNull] and [Match.originalClassDef] if mutable access is not required.
     */
    fun matchAllClassesOrNull(): List<MutableClass>? =
        matchAllOrNull(firstPerClass = true)?.map { it.classDef }

    /**
     * The mutable classes of all methods in the target app that match.
     * Each class is included once, even if more than one of its methods match.
     *
     * Each class becomes a mutable copy that replaces the original class in the app.
     * Use [matchAll] and [Match.originalClassDef] if mutable access is not required.
     *
     * @return The classes of all methods that match.
     * @throws PatchException If the fingerprint failed to match any methods.
     */
    fun matchAllClasses() = matchAllClassesOrNull() ?: throw noMatchException()

    /**
     * The mutable classes of all methods in the target app that match, requiring the number of classes
     * to be in the specified range. A range including zero is allowed and returns an empty list if no
     * method matches. Each class is included once, even if more than one of its methods match.
     *
     * Each class becomes a mutable copy that replaces the original class in the app.
     * Use [matchAll] and [Match.originalClassDef] if mutable access is not required.
     *
     * @return The classes of all methods that match.
     * @throws PatchException If the number of classes is outside the range of [range].
     */
    fun matchAllClasses(range: IntRange): List<MutableClass> {
        val matches = matchAllOrNull(firstPerClass = true)

        return checkMatchesRange(matches, range).map { it.classDef }
    }


    /**
     * The class the matching method is a member of, or null if this fingerprint did not match.
     */
    val originalClassDefOrNull
        get() = matchOrNull()?.originalClassDef

    /**
     * The matching method, or null of this fingerprint did not match.
     */
    val originalMethodOrNull
        get() = matchOrNull()?.originalMethod

    /**
     * The mutable version of [originalClassDefOrNull].
     *
     * Accessing this property allocates a new mutable instance.
     * Use [originalClassDefOrNull] if mutable access is not required.
     */
    val classDefOrNull
        get() = matchOrNull()?.classDef

    /**
     * The mutable version of [originalMethodOrNull].
     *
     * Accessing this property allocates a new mutable instance.
     * Use [originalMethodOrNull] if mutable access is not required.
     */
    val methodOrNull
        get() = matchOrNull()?.method

    /**
     * The match for the instruction filters, or null if this fingerprint did not match.
     */
    val instructionMatchesOrNull
        get() = matchOrNull()?.instructionMatchesOrNull

    /**
     * The class the matching method is a member of.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val originalClassDef
        get() = match().originalClassDef

    /**
     * The matching method.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val originalMethod
        get() = match().originalMethod

    /**
     * The mutable version of [originalClassDef].
     *
     * Accessing this property allocates a new mutable instance.
     * Use [originalClassDef] if mutable access is not required.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val classDef
        get() = match().classDef

    /**
     * The mutable version of [originalMethod].
     *
     * Accessing this property allocates a new mutable instance.
     * Use [originalMethod] if mutable access is not required.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val method
        get() = match().method

    /**
     * Instruction filter matches.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val instructionMatches
        get() = match().instructionMatches

    /**
     * The matches for the strings declared using `strings()`.
     * This does not give matches for strings declared using [string] instruction filters.
     *
     * @throws PatchException If the fingerprint has not been matched.
     */
    val stringMatches
        get() = match().stringMatches

    //
    // Old legacy non-unified matching objects.
    //

    /**
     * The matches for strings declared in [Fingerprint.strings].
     *
     * **Note**: Strings declared as instruction filters are not included in these legacy match results.
     *
     * This property may be deprecated in the future.
     * Consider changing to [InstructionFilter] and [string] declarations.
     */
    val stringMatchesOrNull
        get() = matchOrNull()?.stringMatchesOrNull

    //
    // Patches compiled before these stopped taking a context parameter call these.
    //

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchOrNull(): Match? = matchOrNull()

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchOrNull(classDef: ClassDef): Match? = matchOrNull(classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchOrNull(method: Method): Match? = matchOrNull(method)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchOrNull(method: Method, classDef: ClassDef): Match? = matchOrNull(method, classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAllOrNull(classDef: ClassDef): List<Match>? = matchAllOrNull(classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAllOrNull(): List<Match>? = matchAllOrNull()

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun match(): Match = match()

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun match(classDef: ClassDef): Match = match(classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun match(method: Method): Match = match(method)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun match(method: Method, classDef: ClassDef): Match = match(method, classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAll(classDef: ClassDef): List<Match> = matchAll(classDef)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAll(classDef: ClassDef, range: IntRange): List<Match> = matchAll(classDef, range)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAll(): List<Match> = matchAll()

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    fun matchAll(range: IntRange): List<Match> = matchAll(range)

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val originalClassDefOrNull
        get() = matchOrNull()?.originalClassDef

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val originalMethodOrNull
        get() = matchOrNull()?.originalMethod

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val classDefOrNull
        get() = matchOrNull()?.classDef

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val methodOrNull
        get() = matchOrNull()?.method

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val instructionMatchesOrNull
        get() = matchOrNull()?.instructionMatchesOrNull

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val originalClassDef
        get() = match().originalClassDef

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val originalMethod
        get() = match().originalMethod

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val classDef
        get() = match().classDef

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val method
        get() = match().method

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val instructionMatches
        get() = match().instructionMatches

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val stringMatches
        get() = match().stringMatches

    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    context(_: BytecodePatchContext)
    val stringMatchesOrNull
        get() = matchOrNull()?.stringMatchesOrNull

}

/**
 * A value declared without a lambda, so a fingerprint can tell it never changes.
 */
private class ConstantValue<out T>(private val value: T) : () -> T {
    override fun invoke() = value

    override fun toString() = value.toString()
}

/**
 * Filters of a fingerprint that did not match after the filter declared before them matched an
 * instruction index. Whether the remaining filters match depends only on the index the previous
 * filter matched, so a failure applies no matter how the filters before it matched.
 */
private class FilterFailures(filterCount: Int, private val instructionCount: Int) {
    /**
     * For a filter that searches every instruction after or before the previous match, the failed
     * previous match index that searched the most instructions, or -1 if none failed. Searching from
     * an index farther in the search direction tries only instructions that were already tried.
     */
    private val unboundedFailures = IntArray(filterCount) { -1 }

    /**
     * Failures of filters that search a limited number of instructions, by filter and previous match index.
     */
    private var boundedFailures: BitSet? = null

    fun add(filterIndex: Int, location: InstructionLocation, previousIndex: Int) {
        val failedIndex = unboundedFailures[filterIndex]
        when {
            location.searchesAllAfter() -> if (failedIndex !in 0..previousIndex) {
                unboundedFailures[filterIndex] = previousIndex
            }
            location.searchesAllBefore() -> if (previousIndex > failedIndex) {
                unboundedFailures[filterIndex] = previousIndex
            }
            else -> (boundedFailures ?: BitSet().also { boundedFailures = it })
                .set(filterIndex * instructionCount + previousIndex)
        }
    }

    fun contains(filterIndex: Int, location: InstructionLocation, previousIndex: Int): Boolean {
        val failedIndex = unboundedFailures[filterIndex]
        return when {
            location.searchesAllAfter() -> failedIndex in 0..previousIndex
            location.searchesAllBefore() -> failedIndex >= 0 && previousIndex <= failedIndex
            else -> boundedFailures?.get(filterIndex * instructionCount + previousIndex) == true
        }
    }

    private fun InstructionLocation.searchesAllAfter() =
        this is InstructionLocation.MatchAfterAnywhere || this is InstructionLocation.MatchAfterLast

    private fun InstructionLocation.searchesAllBefore() =
        this is InstructionLocation.MatchBeforeAnywhere || this is InstructionLocation.MatchBeforeFirst
}

/**
 * A match of a [Fingerprint].
 */
class Match internal constructor(
    originalClassDef: ClassDef,
    originalMethod: Method,
    private val _instructionMatches: List<InstructionMatch>?,
    private val _stringMatches: List<StringMatch>?
) {
    // The matched class and method are intentionally not stored, and are instead looked up
    // from the classes being patched each time they are accessed. Patches can replace classes and
    // methods (making a class mutable, merging extension classes, replacing methods).
    // Holding onto the matched objects would leave this match with stale references
    // that no longer correspond to what the app is actually being compiled with.
    // Not storing them also allows the old replaced objects to be garbage collected.

    /**
     * The type of the matched class.
     */
    internal val classType: String = originalClassDef.type

    /**
     * Signature of the matched method.
     */
    internal val methodReference: MethodReference = ImmutableMethodReference.of(originalMethod)

    /**
     * The immutable class the matching method is a member of.
     */
    val originalClassDef: ClassDef
        get() = classDefBy(classType)

    /**
     * The matching immutable method.
     */
    val originalMethod: Method
        get() = originalClassDef.methods.findMethod()

    /**
     * The mutable version of [originalClassDef].
     *
     * Accessing this property allocates a new mutable instance if the class is not already mutable.
     * Use [originalClassDef] if mutable access is not required.
     *
     * **Calling this unnecessarily when no mutable changes are applied can cause out of memory errors**
     */
    val classDef: MutableClass
        get() = mutableClassDefBy(classType)

    /**
     * The mutable version of [originalMethod].
     *
     * Accessing this property allocates a new mutable instance if the class is not already mutable.
     * Use [originalMethod] if mutable access is not required.
     *
     * * **Calling this unnecessarily when no mutable changes are applied can cause out of memory errors**
     */
    val method: MutableMethod
        get() = classDef.methods.findMethod()

    private fun <T : Method> Iterable<T>.findMethod() = firstOrNull { classMethod ->
        MethodUtil.methodSignaturesMatch(classMethod, methodReference)
    } ?: throw PatchException("Could not find matched method: $methodReference")

    /**
     * Matches corresponding to the [InstructionFilter] declared in the [Fingerprint],
     * in the same order the filters are declared.
     *
     * If a filter uses an [InstructionLocation] that matches before the previous filter match,
     * such as [InstructionLocation.MatchBeforeImmediately], then the match indexes are not in
     * ascending order, and more than one filter can match the same instruction index.
     */
    val instructionMatches
        get() = _instructionMatches ?: throw PatchException("Fingerprint declared no instruction filters")
    val instructionMatchesOrNull = _instructionMatches

    /**
     * A match for an [InstructionFilter].
     * @param filter The filter that matched
     * @param index The instruction index it matched with.
     * @param instruction The instruction that matched.
     */
    class InstructionMatch internal constructor(
        val filter : InstructionFilter,
        val index: Int,
        val instruction: Instruction
    ) {
        /**
         * Helper method to simplify casting the instruction to it's known and expected type.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> getInstruction(): T = instruction as T

        /**
         * The method reference of a method call instruction.
         * This may only be used on filters that match method calls such as [methodCall]
         * or [opcode] with an `INVOKE_*` [Opcode].
         *
         * @throws IllegalArgumentException If the instruction is not a method call.
         */
        val methodReference: MethodReference
            get() {
                val reference = (instruction as? ReferenceInstruction)?.reference
                require(reference is MethodReference) {
                    "Matched instruction is not a method call: $instruction"
                }
                return reference
            }

        /**
         * The field reference of a field access instruction.
         * This may only be used on filters that match field accesses such as [fieldAccess]
         * or [opcode] with a `GET`/`PUT` [Opcode].
         *
         * @throws IllegalArgumentException If the instruction is not a field access.
         */
        val fieldReference: FieldReference
            get() {
                val reference = (instruction as? ReferenceInstruction)?.reference
                require(reference is FieldReference) {
                    "Matched instruction is not a field access: $instruction"
                }
                return reference
            }

        /**
         * Returns the mutable method of a method call instruction.
         * This may only be used on filters that match method calls such as [methodCall]
         * or [opcode] with an `INVOKE_*` [Opcode].
         */
        fun getMethodCalled(): MutableMethod {
            val methodReference = methodReference
            return mutableClassDefBy(methodReference.definingClass).methods.first { classMethod ->
                MethodUtil.methodSignaturesMatch(classMethod, methodReference)
            }
        }

        /**
         * Returns the mutable method of a field access instruction.
         * This may only be used on filters that match method calls such as [fieldAccess]
         * or [opcode] with a `GET`/`PUT` [Opcode].
         */
        fun getFieldAccessed(): MutableField {
            val fieldReference = fieldReference
            val mutableClass = mutableClassDefBy(fieldReference.definingClass)
            return mutableClass.fields.first { classField ->
                classField.type == fieldReference.type && classField.name == fieldReference.name
            }
        }

        @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
        context(_: BytecodePatchContext)
        fun getMethodCalled(): MutableMethod = getMethodCalled()

        @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
        context(_: BytecodePatchContext)
        fun getFieldAccessed(): MutableField = getFieldAccessed()

        override fun toString(): String {
            return "InstructionMatch{filter='${filter.javaClass.simpleName}, opcode='${instruction.opcode}, 'index=$index}"
        }
    }

    //
    // Old legacy non-unified matching objects.
    //

    /**
     * The matches for strings declared in [Fingerprint.strings].
     *
     * Match results will be in the same order declared in the fingerprint string list.
     *
     * **Note**: Strings declared as instruction filters are not included in these legacy match results.
     *
     * This property may be deprecated in the future.
     * Consider changing to [InstructionFilter] and [string] declarations.
     */
    val stringMatches
        get() = _stringMatches ?: throw PatchException("Fingerprint declared no strings")
    val stringMatchesOrNull = _stringMatches

    /**
     * A match for a string declared in [Fingerprint.stringMatches].
     *
     * **Note**: Strings declared as instruction filters are not included in this legacy match object.
     *
     * This legacy match type may be deprecated in the future.
     * Consider changing to [InstructionFilter] and [StringFilter] declarations.
     *
     * @param string The string that matched.
     * @param index The index of the instruction in the method.
     */
    class StringMatch internal constructor(val string: String, val index: Int)

    override fun toString(): String {
        return "Match(method=$methodReference, " +
                "instructionMatches=$_instructionMatches, " +
                "stringMatches=$_stringMatches)"
    }
}

/**
 * Matches two lists of parameters.
 *
 * @param targetMethodParameters Method parameters to search in.
 * @param fingerprintParameters Parameters to check. Uses [StringComparisonType] type semantics.
 */
@Deprecated(
    "Method was renamed and moved to StringComparisonType",
    replaceWith = ReplaceWith("parametersMatch(targetMethodParameters, fingerprintParameters)"),
    level = DeprecationLevel.ERROR
)
fun parametersStartsWith(
    targetMethodParameters: Iterable<CharSequence>,
    fingerprintParameters: Iterable<CharSequence>
) = parametersMatch(targetMethodParameters, fingerprintParameters)

/**
 * A builder for [Fingerprint].
 *
 * @property accessFlags The exact access flags using values of [AccessFlags].
 * @property returnType The return type compared using [String.startsWith].
 * @property parameters The parameters of the method. Partial matches allowed and follow the same rules as [returnType].
 * @property instructionFilters Filters to match the method instructions.
 * @property strings A list of the strings compared each using [String.equals].
 * @property customBlock A custom condition for this fingerprint.
 *
 * @constructor Create a new [FingerprintBuilder].
 */
@Deprecated(message = "DSL provides no functional benefits over class declarations " +
        "and can make stack traces impossible to know what fingerprint failed to resolve",
    replaceWith = ReplaceWith("app.morphe.patcher.Fingerprint()"),
    level = DeprecationLevel.WARNING
)
class FingerprintBuilder {
    private var accessFlags: List<AccessFlags>? = null
    private var returnType: String? = null
    private var parameters: List<String>? = null
    private var instructionFilters: List<InstructionFilter>? = null
    private var strings: List<String>? = null
    private var customBlock: ((method: Method, classDef: ClassDef) -> Boolean)? = null

    /**
     * Set the access flags.
     *
     * @param accessFlags The exact access flags using values of [AccessFlags].
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun accessFlags(vararg accessFlags: AccessFlags) {
        require(this.accessFlags == null) {
            "AccessFlags already set"
        }
        this.accessFlags = accessFlags.toList()
    }

    /**
     * Set the return type.
     *
     * If [accessFlags] includes [AccessFlags.CONSTRUCTOR], then there is no need to
     * set a return type set since constructors are always void return type.
     *
     * @param returnType The return type compared using [String.startsWith].
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun returns(returnType: String) {
        require(this.returnType == null) {
            "Returns already set"
        }
        this.returnType = returnType
    }

    /**
     * Set the parameters.
     *
     * @param parameters The parameters of the method.
     *                   Partial matches allowed and follow the same rules as [returnType].
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun parameters(vararg parameters: String) {
        require(this.parameters == null) {
            "Parameters already set"
        }
        this.parameters = parameters.toList()
    }

    private fun verifyNoFiltersSet() {
        require(this.instructionFilters == null) {
            "Instruction filters already set"
        }
    }

    /**
     * A pattern of opcodes, where each opcode must appear immediately after the previous.
     *
     * To use opcodes with other [InstructionFilter] objects,
     * instead use [instructions] with individual opcodes declared using [opcode].
     *
     * This method is identical to declaring individual opcode filters
     * with [InstructionFilter.location] set to [InstructionLocation.MatchAfterImmediately]
     * for all but the first opcode.
     *
     * Unless absolutely necessary, it is recommended to instead use [instructions]
     * with more fine-grained filters.
     *
     * ```
     * opcodes(
     *    Opcode.INVOKE_VIRTUAL, // First opcode matches anywhere in the method.
     *    Opcode.MOVE_RESULT_OBJECT, // Must match exactly after INVOKE_VIRTUAL.
     *    Opcode.IPUT_OBJECT // Must match exactly after MOVE_RESULT_OBJECT.
     * )
     * ```
     * is identical to:
     * ```
     * instructions(
     *    opcode(Opcode.INVOKE_VIRTUAL), // First opcode matches anywhere in the method.
     *    opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()), // Must match exactly after INVOKE_VIRTUAL.
     *    opcode(Opcode.IPUT_OBJECT, MatchAfterImmediately()) // Must match exactly after MOVE_RESULT_OBJECT.
     * )
     * ```
     *
     * @param opcodes An opcode pattern of instructions.
     *                Wildcard or unknown opcodes can be specified by `null`.
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun opcodes(vararg opcodes: Opcode?) {
        verifyNoFiltersSet()
        if (opcodes.isEmpty()) throw IllegalArgumentException("One or more opcodes is required")

        this.instructionFilters = OpcodesFilter.opcodesToFilters(*opcodes)
    }

    /**
     * A list of instruction filters to match.
     */
    @Deprecated(message = "DSL provides no functional benefits over class declarations " +
            "and can make stack traces impossible to know what fingerprint failed to resolve")
    fun instructions(vararg instructionFilters: InstructionFilter) {
        verifyNoFiltersSet()
        if (instructionFilters.isEmpty()) throw IllegalArgumentException("One or more instructions is required")

        this.instructionFilters = instructionFilters.toList()
    }

    /**
     * Set the strings.
     *
     * @param strings A list of strings compared each using [String.equals].
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun strings(vararg strings: String) {
        require(this.strings == null) {
            "String block is already set"
        }
        this.strings = strings.toList()
    }

    /**
     * Set a custom condition for this fingerprint.
     *
     * @param customBlock A custom condition for this fingerprint.
     */
    @Deprecated(
        message = "DSL provides no functional benefits over class declarations " +
                "and can make stack traces impossible to know what fingerprint failed to resolve",
        level = DeprecationLevel.WARNING
    )
    fun custom(customBlock: (method: Method, classDef: ClassDef) -> Boolean) {
        require(this.customBlock == null) {
            "Custom block is already set. Fingerprints only support one custom block."
        }
        this.customBlock = customBlock
    }

    internal fun build(): Fingerprint {
        return Fingerprint(
            definingClass = null,
            name = null,
            accessFlags = accessFlags,
            returnType = returnType,
            parameters = parameters,
            filters = instructionFilters,
            strings = strings,
            custom = customBlock
        )
    }
}

/**
 * Deprecated and will be removed at a future time. Migrate to non-DSL fingerprints.
 */
@Deprecated(message = "DSL provides no functional benefits over class declarations " +
        "and can make stack traces impossible to know what fingerprint failed to resolve",
    replaceWith = ReplaceWith("app.morphe.patcher.Fingerprint()"),
    level = DeprecationLevel.WARNING
)
@Suppress("DEPRECATION")
fun fingerprint(
    block: FingerprintBuilder.() -> Unit
) = FingerprintBuilder().apply(block).build()
