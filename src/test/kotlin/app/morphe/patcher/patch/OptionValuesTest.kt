/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

internal class OptionValuesTest {
    @Test
    fun `int option takes every numeric type a host stores`() {
        val type = typeOf<Int>()

        assertEquals(123, coerceOptionValue(type, 123L))
        assertEquals(123, coerceOptionValue(type, 123))
        assertEquals(123, coerceOptionValue(type, 123.0))
        assertEquals(123, coerceOptionValue(type, "123"))
        assertEquals(-5, coerceOptionValue(type, " -5 "))
    }

    @Test
    fun `int option rejects what it cannot hold`() {
        val type = typeOf<Int>()

        assertNull(coerceOptionValue(type, 12.5))
        assertNull(coerceOptionValue(type, Int.MAX_VALUE.toLong() + 1))
        assertNull(coerceOptionValue(type, Double.NaN))
        assertNull(coerceOptionValue(type, "twelve"))
        assertNull(coerceOptionValue(type, ""))
        assertNull(coerceOptionValue(type, true))
    }

    @Test
    fun `long option takes smaller integers and text`() {
        val type = typeOf<Long>()

        assertEquals(7L, coerceOptionValue(type, 7))
        assertEquals(7L, coerceOptionValue(type, 7L))
        assertEquals(7L, coerceOptionValue(type, "7"))
        assertEquals(Long.MAX_VALUE, coerceOptionValue(type, Long.MAX_VALUE))
        assertNull(coerceOptionValue(type, 7.5))
    }

    @Test
    fun `decimal options keep their own width`() {
        assertEquals(1.5f, coerceOptionValue(typeOf<Float>(), "1.5"))
        assertEquals(1.5f, coerceOptionValue(typeOf<Float>(), 1.5))
        assertEquals(2f, coerceOptionValue(typeOf<Float>(), 2))
        assertEquals(1.5, coerceOptionValue(typeOf<Double>(), "1.5"))
        assertEquals(2.0, coerceOptionValue(typeOf<Double>(), 2L))
        assertNull(coerceOptionValue(typeOf<Float>(), "1,5"))
    }

    @Test
    fun `boolean option only takes what unambiguously reads as one`() {
        val type = typeOf<Boolean>()

        assertEquals(true, coerceOptionValue(type, true))
        assertEquals(true, coerceOptionValue(type, "TRUE"))
        assertEquals(false, coerceOptionValue(type, " false "))
        assertNull(coerceOptionValue(type, "yes"))
        assertNull(coerceOptionValue(type, 1))
    }

    @Test
    fun `string option takes the scalars a stored value may carry`() {
        val type = typeOf<String>()

        assertEquals("abc", coerceOptionValue(type, "abc"))
        assertEquals("", coerceOptionValue(type, ""))
        assertEquals("123", coerceOptionValue(type, 123))
        assertEquals("true", coerceOptionValue(type, true))
        assertNull(coerceOptionValue(type, listOf("a")))
    }

    @Test
    fun `list options convert every element`() {
        assertEquals(listOf("a", "b"), coerceOptionValue(typeOf<List<String>>(), listOf("a", "b")))
        assertEquals(listOf("a", "b"), coerceOptionValue(typeOf<List<String>>(), "a, b"))
        assertEquals(listOf("1", "2"), coerceOptionValue(typeOf<List<String>>(), listOf(1, 2)))
        assertEquals(listOf(1, 2), coerceOptionValue(typeOf<List<Int>>(), listOf("1", 2L)))
        assertEquals(listOf("a"), coerceOptionValue(typeOf<List<String>>(), arrayOf("a")))
        assertEquals(emptyList<String>(), coerceOptionValue(typeOf<List<String>>(), emptyList<String>()))
    }

    @Test
    fun `a list drops entirely when one element does not fit`() {
        assertNull(coerceOptionValue(typeOf<List<Int>>(), listOf(1, "x")))
        assertNull(coerceOptionValue(typeOf<List<Int>>(), 1))
    }

    @Test
    fun `nullability and unknown types do not stand in the way`() {
        assertEquals(1, coerceOptionValue(typeOf<Int?>(), "1"))

        // A type that is not modeled keeps working
        val value = Regex("a")
        assertSame(value, coerceOptionValue(typeOf<Regex>(), value))

        assertNull(coerceOptionValue(typeOf<Int>(), null))
    }
}
