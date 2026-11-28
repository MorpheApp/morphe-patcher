/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class PatchCompatibilityTest {
    private fun patchFor(vararg compatibility: Compatibility) = patch("Patch") {
        compatibleWith(*compatibility)
    }

    private val phone = Compatibility(
        packageName = APP,
        name = "App",
        targets = listOf(AppTarget("1.0.0"), AppTarget(version = "2.0.0", versionCode = 200)),
    )
    private val tv = Compatibility(
        packageName = APP,
        name = "App",
        targets = listOf(AppTarget("3.0.0")),
        formFactor = FormFactor.TV,
    )

    @Test
    fun `a universal patch applies to every package and version`() {
        val universal = patch("Universal", default = false)
        assertTrue(universal.appliesTo(APP))
        assertTrue(universal.supports(APP, "9.9.9"))
        assertTrue(patchFor(Compatibility("Any app")).supports(OTHER_APP, null))
    }

    @Test
    fun `a patch applies only to the packages it names`() {
        val patch = patchFor(phone)
        assertTrue(patch.appliesTo(APP))
        assertFalse(patch.appliesTo(OTHER_APP))
        assertFalse(patch.supports(OTHER_APP, "1.0.0"))
        assertFalse(patch("Nothing") { compatibleWith() }.appliesTo(APP), "an empty list names no package")
    }

    @Test
    fun `a version applies only when a target names it`() {
        val patch = patchFor(phone)
        assertTrue(patch.supports(APP, "1.0.0"))
        assertFalse(patch.supports(APP, "1.5.0"))
        assertFalse(patch.supports(APP, null))
    }

    @Test
    fun `a target naming version codes applies only to those builds`() {
        val patch = patchFor(phone)
        assertTrue(patch.supports(APP, "2.0.0", 200))
        assertFalse(patch.supports(APP, "2.0.0", 201))
        assertTrue(patch.supports(APP, "2.0.0"), "an unknown build")
        // The major version of a long version code is not part of what targets name
        assertTrue(patch.supports(APP, "2.0.0", (1L shl 32) or 200))
    }

    @Test
    fun `narrowing to a form factor leaves the declarations of other builds out`() {
        val patch = patchFor(phone, tv)
        assertTrue(patch.supports(APP, "3.0.0", formFactor = FormFactor.TV))
        assertFalse(patch.supports(APP, "1.0.0", formFactor = FormFactor.TV))
        assertFalse(patchFor(tv).appliesTo(APP, FormFactor.MOBILE))
        assertEquals(setOf(FormFactor.MOBILE, FormFactor.TV), listOf(patchFor(phone), patchFor(tv)).formFactorsOf(APP))
    }

    @Test
    fun `an APK is narrowed only when the patches tell builds apart and it can be read`() {
        val missing = File("missing.apk")
        assertNull(listOf(patchFor(phone)).narrowingFormFactor(APP, missing), "a single build")
        assertNull(listOf(patchFor(phone), patchFor(tv)).narrowingFormFactor(APP, missing), "an unreadable APK")
    }

    @Test
    fun `option values are given the type their option declares`() {
        val patch = patch("Options") {
            intOption("count", 1)
            stringOption("text")
            booleanOption("flag", false)
        }

        setOf(patch).setOptions(mapOf("Options" to mapOf("count" to 42L, "text" to 7, "flag" to "TRUE")))
        assertEquals(42, patch.options["count"].value)
        assertEquals("7", patch.options["text"].value)
        assertEquals(true, patch.options["flag"].value)

        setOf(patch).setOptions(mapOf("Options" to mapOf("count" to "not a number", "missing" to 1)))
        assertEquals(42, patch.options["count"].value, "a value the option does not take is skipped")
    }

    private companion object {
        const val APP = "com.example.app"
        const val OTHER_APP = "com.example.other"
    }
}
