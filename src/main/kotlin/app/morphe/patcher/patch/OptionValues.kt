/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import kotlin.reflect.KType

/**
 * Returns [value] as [type], or null when it cannot stand for one. Values read from JSON or typed
 * text lose the exact type an option declares, such as an [Int] read as a [Long] or a list as text.
 * A type that is not modeled here is passed through untouched.
 */
fun coerceOptionValue(type: KType, value: Any?): Any? {
    if (value == null) return null

    if (type.classifier == List::class) {
        val elementType = type.arguments.firstOrNull()?.type ?: return value
        val elements = when (value) {
            is List<*>  -> value
            is Array<*> -> value.asList()
            // How list editors and option files write a list as text
            is String   -> value.split(',').map(String::trim).filter(String::isNotEmpty)
            else        -> return null
        }

        return elements.map { element -> coerceOptionValue(elementType, element) ?: return null }
    }

    return when (type.classifier) {
        String::class  -> when (value) {
            is String             -> value
            is Number, is Boolean -> value.toString()
            else                  -> null
        }

        Boolean::class -> when (value) {
            is Boolean -> value
            is String  -> value.trim().lowercase().toBooleanStrictOrNull()
            else       -> null
        }

        Int::class     -> value.integralOrNull()?.takeIf { it in INT_RANGE }?.toInt()
        Long::class    -> value.integralOrNull()
        Float::class   -> value.decimalOrNull()?.toFloat()
        Double::class  -> value.decimalOrNull()
        else           -> value
    }
}

private val INT_RANGE = Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()

private fun Any.integralOrNull(): Long? = when (this) {
    is Long                   -> this
    is Int, is Short, is Byte -> (this as Number).toLong()
    is Float, is Double       -> (this as Number).toDouble().toWholeOrNull()
    is String                 -> trim().let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toWholeOrNull() }
    else                      -> null
}

private fun Any.decimalOrNull(): Double? = when (this) {
    is Number -> toDouble()
    is String -> trim().toDoubleOrNull()
    else      -> null
}

// Rejects fractions, NaN and infinities, which no integer option can hold
private fun Double.toWholeOrNull(): Long? = takeIf { it == it.toLong().toDouble() }?.toLong()
