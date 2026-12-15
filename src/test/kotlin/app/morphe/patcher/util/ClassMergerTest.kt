/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE, are disclaimed.
 */

package app.morphe.patcher.util

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.ClassMerger.merge
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClassMergerTest {
    private fun mutableClass(type: String, access: Int, superclass: String?) =
        MutableClass(ImmutableClassDef(type, access, superclass, null, null, null, null, null))

    private fun publicVersionOf(type: String, superclass: String?) =
        ImmutableClassDef(type, AccessFlags.PUBLIC.value, superclass, null, null, null, null, null)

    private fun contextFor(
        classes: Map<String, MutableClass>,
        validate: Boolean = false
    ): BytecodePatchContext =
        mockk<BytecodePatchContext> {
            every { this@mockk.validate } returns validate
            every { mutableClassDefByOrNull(any<String>()) } answers { classes[arg<String>(0)] }
        }

    private fun MutableClass.isPublic() = AccessFlags.PUBLIC.isSet(accessFlags)

    private fun acyclicHierarchy() = (0 until 5).associate { i ->
        "Lc$i;" to mutableClass("Lc$i;", 0, if (i + 1 < 5) "Lc${i + 1};" else "Ljava/lang/Object;")
    }

    @Test
    fun `merge publicizes every class in an acyclic hierarchy`() {
        val classes = acyclicHierarchy()

        classes.getValue("Lc0;").merge(publicVersionOf("Lc0;", "Lc1;"), contextFor(classes))

        assertTrue(classes.values.all { it.isPublic() })
    }

    @Test
    fun `merge publicizes every class in an acyclic hierarchy when validating`() {
        val classes = acyclicHierarchy()

        classes.getValue("Lc0;").merge(publicVersionOf("Lc0;", "Lc1;"), contextFor(classes, validate = true))

        assertTrue(classes.values.all { it.isPublic() })
    }

    @Test
    fun `merge publicizes a class with no superclass`() {
        val a = mutableClass("La;", 0, null)

        a.merge(publicVersionOf("La;", null), contextFor(mapOf("La;" to a), validate = true))

        assertTrue(a.isPublic())
    }

    @Test
    fun `merge fails on a two class superclass cycle when validating`() {
        val a = mutableClass("La;", 0, "Lb;")
        val b = mutableClass("Lb;", AccessFlags.PUBLIC.value, "La;")

        assertFailsWith<IllegalStateException> {
            a.merge(publicVersionOf("La;", "Lb;"), contextFor(mapOf("La;" to a, "Lb;" to b), validate = true))
        }
    }

    @Test
    fun `merge fails on a class that is its own superclass when validating`() {
        val a = mutableClass("La;", 0, "La;")

        assertFailsWith<IllegalStateException> {
            a.merge(publicVersionOf("La;", "La;"), contextFor(mapOf("La;" to a), validate = true))
        }
    }

    @Test
    fun `merge fails on a cycle entered past the head class when validating`() {
        val a = mutableClass("La;", 0, "Lb;")
        val b = mutableClass("Lb;", 0, "Lc;")
        val c = mutableClass("Lc;", 0, "Lb;")

        val exception = assertFailsWith<IllegalStateException> {
            a.merge(
                publicVersionOf("La;", "Lb;"),
                contextFor(mapOf("La;" to a, "Lb;" to b, "Lc;" to c), validate = true)
            )
        }
        assertEquals("Superclass cycle: La; -> Lb; -> Lc; -> Lb;", exception.message)
    }

    @Test
    fun `merge does not add members of the other class`() {
        fun classWithField(name: String) = ImmutableClassDef(
            "La;", AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null,
            listOf(ImmutableField("La;", name, "I", AccessFlags.PUBLIC.value, null, null, null)), null
        )
        val app = classWithField("app")

        // The same instance, so the class is not written again.
        assertSame<ClassDef>(app, app.merge(classWithField("extension"), contextFor(emptyMap())))
    }
}
