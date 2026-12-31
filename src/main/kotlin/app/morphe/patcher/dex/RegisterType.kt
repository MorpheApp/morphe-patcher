/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

/**
 * What a register holds, as the verifier of ART tells it apart. [toString] describes it for a report.
 */
internal sealed class RegisterType {
    /** If the value fits a boolean, byte, short, char or int. */
    open val isInt get() = false

    /** If the value can be used as a float. */
    open val isFloat get() = false

    /** If the value is an object, or null. */
    open val isObject get() = false

    /** No value was set on some path to the instruction. */
    object Unset : RegisterType() {
        override fun toString() = "nothing"
    }

    /** The paths to the instruction set values that cannot be used in the same way. */
    object Conflict : RegisterType() {
        override fun toString() = "values of different types"
    }

    /**
     * Not known, because a class is missing or a problem of the register was already found.
     * Can be used as anything.
     */
    object Unknown : RegisterType() {
        override val isInt get() = true
        override val isFloat get() = true
        override val isObject get() = true

        override fun toString() = "an unknown value"
    }

    /**
     * A constant from [min] to [max], which can be used as an int and as a float.
     * It is also null if it can only be 0.
     */
    data class Constant(val min: Int, val max: Int) : RegisterType() {
        val isNull get() = min == 0 && max == 0

        override val isInt get() = true
        override val isFloat get() = true
        override val isObject get() = isNull

        override fun toString() = if (isNull) "0 or null" else "a number constant"
    }

    /** A value of a primitive type that takes one register. */
    enum class SingleType(val descriptor: Char) {
        BOOLEAN('Z'), BYTE('B'), SHORT('S'), CHAR('C'), INT('I'), FLOAT('F')
    }

    data class Single(val type: SingleType) : RegisterType() {
        override val isInt get() = type != SingleType.FLOAT
        override val isFloat get() = type == SingleType.FLOAT

        override fun toString() = type.name.lowercase()
    }

    /** The type of a value that takes two registers. A constant can be used as a long and as a double. */
    enum class WideType(val description: String) {
        LONG("long"), DOUBLE("double"), CONSTANT("wide number constant")
    }

    /** The first or the second register of a value that takes two. */
    data class Wide(val type: WideType, val isSecondHalf: Boolean = false) : RegisterType() {
        val secondHalf get() = Wide(type, isSecondHalf = true)

        override fun toString() = "the ${if (isSecondHalf) "second" else "first"} half of a ${type.description}"
    }

    /** An object of the class, interface or array [type], or null. */
    data class Reference(val type: String) : RegisterType() {
        override val isObject get() = true

        override fun toString() = type
    }

    /**
     * An object whose constructor was not called yet.
     *
     * @param createdAt The index of the instruction that created it, or [THIS] for `this` in a constructor.
     */
    data class Uninitialized(val type: String, val createdAt: Int) : RegisterType() {
        val isThis get() = createdAt == THIS

        override val isObject get() = true

        override fun toString() = "$type before its constructor is called"
    }

    companion object {
        /** See [Uninitialized.createdAt]. */
        const val THIS = -1

        val NULL = Constant(0, 0)
        val INT = Single(SingleType.INT)
        val FLOAT = Single(SingleType.FLOAT)
        val LONG = Wide(WideType.LONG)
        val DOUBLE = Wide(WideType.DOUBLE)

        private val singles = SingleType.values().associate { it.descriptor to Single(it) }

        /**
         * @param descriptor The type of a field, parameter or array element, or the return type of a method.
         * @return What a register with a value of the type holds, or null for void.
         */
        fun of(descriptor: CharSequence): RegisterType? = when (val first = descriptor[0]) {
            'L', '[' -> Reference(descriptor.toString())
            'J' -> LONG
            'D' -> DOUBLE
            'V' -> null
            else -> singles.getValue(first)
        }
    }
}
