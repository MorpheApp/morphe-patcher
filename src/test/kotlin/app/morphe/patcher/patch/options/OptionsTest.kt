package app.morphe.patcher.patch.options

import app.morphe.patcher.patch.*
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import kotlin.reflect.typeOf
import kotlin.test.*

internal object OptionsTest {
    private val externalOption = stringOption("external", "default")

    private val optionsTestPatch = bytecodePatch(default = true) {
        externalOption()

        booleanOption("bool", true)

        stringOption("required", "default", required = true)

        stringsOption("list", listOf("1", "2"))

        stringOption("choices", "value", values = mapOf("Valid option value" to "valid"))

        stringOption("validated", "default") { it == "valid" }

        stringOption("resettable", null, required = true)
    }

    @Test
    fun `should not fail because default value is unvalidated`() = options {
        assertDoesNotThrow { get("required") }
    }

    @Test
    fun `should not allow setting custom value with validation`() = options {
        // Getter validation on incorrect value.
        assertThrows<OptionException.ValueValidationException> {
            get("validated").value
        }

        // Setter validation on incorrect value.
        assertThrows<OptionException.ValueValidationException> {
            set("validated", "invalid")
        }

        // Setter validation on correct value.
        assertDoesNotThrow {
            set("validated", "valid")
        }
    }

    @Test
    fun `should throw due to incorrect type`() = options {
        assertThrows<OptionException.InvalidValueTypeException> {
            set("bool", "not a boolean")
        }
    }

    @Test
    fun `should name the expected type of an option without a value`() = options {
        val exception = assertThrows<OptionException.InvalidValueTypeException> {
            set("resettable", 1)
        }

        assertEquals("Type kotlin.String was expected but received type java.lang.Integer", exception.message)
    }

    @Test
    fun `should be nullable`() = options {
        assertDoesNotThrow {
            set("bool", null)
        }
    }

    @Test
    fun `option should not be found`() = options {
        assertThrows<OptionException.OptionNotFoundException> {
            set("this option does not exist", 1)
        }
    }

    @Test
    fun `should be able to add options manually`() = options {
        assertDoesNotThrow {
            bytecodePatch(default = true) {
                get("list")()
            }.options["list"]
        }
    }

    @Test
    fun `should allow setting value from values`() = options {
        @Suppress("UNCHECKED_CAST")
        val option = get("choices") as Option<String>

        option.value = option.values!!.values.last()

        assertTrue(option.value == "valid")
    }

    @Test
    fun `should allow setting custom value`() = options {
        assertDoesNotThrow {
            set("choices", "unknown")
        }
    }

    @Test
    fun `should allow resetting value`() = options {
        assertDoesNotThrow {
            set("choices", null)
        }

        assert(get("choices").value == null)
    }

    @Test
    fun `reset should not fail`() = options {
        assertDoesNotThrow {
            set("resettable", "test")
            get("resettable").reset()
        }

        assertThrows<OptionException.ValueRequiredException> {
            get("resettable").value
        }
    }

    @Test
    fun `option types should be known`() = options {
        assertEquals(typeOf<List<String>>(), get("list").type)
    }

    @Test
    fun `getting default value should work`() = options {
        assertDoesNotThrow {
            assertNull(get("resettable").default)
        }
    }

    @Test
    fun `external option should be accessible`() {
        assertDoesNotThrow {
            externalOption.value = "test"
        }
    }

    @Test
    fun `should allow getting the external option from the patch`() {
        assertEquals(optionsTestPatch.options["external"].value, externalOption.value)
    }

    @Test
    fun `every option function passes on all that is declared`() {
        check<String>("a", "b") { default, values, validator ->
            listOf(
                stringOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.stringOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<Int>(1, 2) { default, values, validator ->
            listOf(
                intOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.intOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<Boolean>(true, false) { default, values, validator ->
            listOf(
                booleanOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.booleanOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<Float>(1f, 2f) { default, values, validator ->
            listOf(
                floatOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.floatOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<Long>(1L, 2L) { default, values, validator ->
            listOf(
                longOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.longOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<List<String>>(listOf("a"), listOf("a", "b")) { default, values, validator ->
            listOf(
                stringsOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.stringsOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<List<Int>>(listOf(1), listOf(1, 2)) { default, values, validator ->
            listOf(
                intsOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.intsOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<List<Boolean>>(listOf(true), listOf(true, false)) { default, values, validator ->
            listOf(
                booleansOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.booleansOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<List<Float>>(listOf(1f), listOf(1f, 2f)) { default, values, validator ->
            listOf(
                floatsOption("key", default, values, "title", "description", true, validator)
            )
        }
        check<List<Long>>(listOf(1L), listOf(1L, 2L)) { default, values, validator ->
            listOf(
                longsOption("key", default, values, "title", "description", true, validator),
                app.morphe.patcher.patch.longsOption("key", default, values, "title", "description", true, validator)
            )
        }
    }

    private inline fun <reified T : Any> check(
        default: T,
        other: T,
        crossinline declare: PatchBuilder<*>.(T, Map<String, T?>, Option<T>.(T?) -> Boolean) -> List<Option<T>>
    ) {
        val values = mapOf("Other" to other, "None" to null)
        lateinit var declared: List<Option<T>>
        val patch = patch("Patch") { declared = declare(default, values) { it == default || it == other } }

        // The function of a patch adds the option to the patch, the other one does not.
        assertSame<Option<*>>(declared.first(), patch.options.values.single())
        declared.forEach { option ->
            assertEquals("key", option.key)
            assertEquals("key", option.name)
            assertEquals(default, option.default)
            assertEquals(default, option.value)
            assertEquals(values, option.values)
            assertEquals("title", option.title)
            assertEquals("description", option.description)
            assertTrue(option.required)
            assertEquals(typeOf<T>(), option.type)

            option.value = other
            assertEquals(other.toString(), option.toString())
            assertFailsWith<OptionException.ValueRequiredException> { option.value = null }
            option.reset()
            assertEquals(default, option.value)
        }
    }

    @Test
    fun `the validator of an option function is used`() {
        val option = intOption("key", 1) { it != 3 }

        option.value = 2
        assertFailsWith<OptionException.ValueValidationException> { option.value = 3 }
        assertEquals(2, option.value)
    }

    @Test
    fun `an option without a title uses its name`() {
        val option = Option<String>(name = "name", default = "a", type = typeOf<String>())

        assertEquals("name", option.key)
        assertEquals("name", option.title)
        assertNull(option.description)
        assertFalse(option.required)
    }

    @Test
    fun `an option can be a delegated property`() {
        val option = stringOption("key", "a")
        var value by option

        value = "b"

        assertEquals("b", option.value)
        assertEquals("b", value)
    }

    private fun options(block: Options.() -> Unit) = optionsTestPatch.options.let(block)
}
