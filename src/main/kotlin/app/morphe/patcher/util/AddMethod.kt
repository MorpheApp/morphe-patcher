/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

@file:Suppress("unused")

package app.morphe.patcher.util

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/**
 * Adds a method to this class using smali code.
 *
 * The number of registers comes from the parameters and from the smali code. The smali code can
 * use any `v` registers, and they are not shared with the `p` registers. For a method that is not
 * static `p0` is this class and the method parameters start at `p1`. For a static method the
 * method parameters start at `p0`.
 *
 * Example:
 * ```
 * classDef.addMethod(
 *     name = "patch_isEnabled",
 *     accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
 *     returnType = "Z",
 *     parameters = listOf("Ljava/lang/String;"),
 *     smali = """
 *         invoke-static { p0 }, $EXTENSION_CLASS->isEnabled(Ljava/lang/String;)Z
 *         move-result v0
 *         return v0
 *     """
 * )
 * ```
 *
 * @param name The name of the method.
 * @param accessFlags The access flags of the method.
 * @param returnType The return type.
 * @param parameters The parameter types, such as `I` or `Ljava/lang/String;`.
 * @param smali The instructions of the method. Can use labels.
 * @return The method added to this class.
 * @throws PatchException If this class already has a method with the same name and parameters,
 *                        or if the smali code cannot be compiled.
 */
fun MutableClass.addMethod(
    name: String,
    accessFlags: List<AccessFlags> = listOf(AccessFlags.PUBLIC),
    returnType: String = "V",
    parameters: List<String> = emptyList(),
    smali: String,
): MutableMethod = addMethod(
    name,
    accessFlags.fold(0) { flags, flag -> flags or flag.value },
    returnType,
    parameters.map { ImmutableMethodParameter(it, null, null) },
    smali
)

/**
 * @param localRegisters The number of `v` registers the instructions use.
 */
internal fun MutableClass.addMethod(
    name: String,
    accessFlags: Int,
    returnType: String,
    parameters: List<ImmutableMethodParameter>,
    smali: String,
    localRegisters: Int = localRegisterCount(smali),
): MutableMethod {
    val parameterTypes = parameters.map { it.type }
    val description = "$name(${parameterTypes.joinToString("")})$returnType"

    val existingMethod = methods.find { method ->
        method.name == name && method.parameterTypes.sameTypes(parameterTypes)
    }
    if (existingMethod != null) {
        throw PatchException("Class $type already has method: ${existingMethod.name}" +
                "(${parameterTypes.joinToString("")})${existingMethod.returnType}")
    }

    // The receiver if the method is not static, and the parameters.
    val receiverRegisters = if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    val parameterRegisters = receiverRegisters + parameterTypes.sumOf { it.registerWidth }

    val method = ImmutableMethod(
        type,
        name,
        parameters,
        returnType,
        accessFlags,
        null,
        null,
        MutableMethodImplementation(localRegisters + parameterRegisters)
    ).toMutable()

    try {
        method.addInstructions(0, smali)
    } catch (ex: Exception) {
        throw PatchException(
            "Could not compile the instructions of $description added to $type:\n${smali.trimIndent()}",
            ex
        )
    }

    methods.add(method)

    return method
}

/**
 * The number of `v` registers that smali instructions use.
 */
internal fun localRegisterCount(smali: String): Int {
    var highestRegister = -1
    // The last character before a word that is not a space or of a comment.
    var previous = ' '
    var position = 0
    while (position < smali.length) {
        val char = smali[position]
        var end = position + 1
        when {
            char == '#' -> while (end < smali.length && smali[end] != '\n') end++
            char == '"' -> {
                while (end < smali.length && smali[end] != '"') end += if (smali[end] == '\\') 2 else 1
                end++
            }
            isWordPart(char) -> {
                while (end < smali.length && isWordPart(smali[end])) end++
                // The name of a member or of a label can look like a register, such as: La;->v20()V
                // A member is part of the word its class is in, unless there is a space after the arrow.
                if (char == 'v' && previous != ':' && previous != '>') {
                    val number = smali.substring(position + 1, end)
                    if (number.isNotEmpty() && number.all { it in '0'..'9' }) {
                        highestRegister = maxOf(highestRegister, number.toInt())
                    }
                }
            }
        }
        if (!char.isWhitespace() && char != '#') previous = smali[minOf(end, smali.length) - 1]
        position = end
    }

    // One more than the highest register, in case the highest register
    // holds a long or a double that also uses the register after it.
    return if (highestRegister < 0) 0 else highestRegister + 2
}

/**
 * If [char] is part of a word of smali code, which is a register, an opcode, or a reference up to its signature.
 */
private fun isWordPart(char: Char) = !char.isWhitespace() && char !in "\"#,:.(){}="

internal fun List<CharSequence>.sameTypes(other: List<CharSequence>) =
    size == other.size && indices.all { this[it].toString() == other[it].toString() }

/**
 * The number of registers a value of this type uses. Long and double use two.
 */
internal val String.registerWidth
    get() = if (this == "J" || this == "D") 2 else 1
