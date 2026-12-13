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
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertTrue

class ClassMergerTest {
    private fun mutableClass(type: String, access: Int, superclass: String?) =
        MutableClass(ImmutableClassDef(type, access, superclass, null, null, null, null, null))

    private fun publicVersionOf(type: String, superclass: String?) =
        ImmutableClassDef(type, AccessFlags.PUBLIC.value, superclass, null, null, null, null, null)

    private fun contextFor(classes: Map<String, MutableClass>): BytecodePatchContext =
        mockk<BytecodePatchContext> {
            every { mutableClassDefByOrNull(any<String>()) } answers { classes[arg<String>(0)] }
        }

    private fun MutableClass.isPublic() = AccessFlags.PUBLIC.isSet(accessFlags)

    @Test
    fun `merge publicizes every class in an acyclic hierarchy`() {
        val classes = (0 until 5).associate { i ->
            "Lc$i;" to mutableClass("Lc$i;", 0, if (i + 1 < 5) "Lc${i + 1};" else "Ljava/lang/Object;")
        }

        classes.getValue("Lc0;").merge(publicVersionOf("Lc0;", "Lc1;"), contextFor(classes))

        assertTrue(classes.values.all { it.isPublic() })
    }

    @Test
    fun `merge terminates on a two class superclass cycle`() {
        val a = mutableClass("La;", 0, "Lb;")
        val b = mutableClass("Lb;", AccessFlags.PUBLIC.value, "La;")

        a.merge(publicVersionOf("La;", "Lb;"), contextFor(mapOf("La;" to a, "Lb;" to b)))

        assertTrue(a.isPublic() && b.isPublic())
    }

    @Test
    fun `merge terminates on a class that is its own superclass`() {
        val a = mutableClass("La;", 0, "La;")

        a.merge(publicVersionOf("La;", "La;"), contextFor(mapOf("La;" to a)))

        assertTrue(a.isPublic())
    }

    @Test
    fun `merge terminates on a cycle entered past the head class`() {
        val a = mutableClass("La;", 0, "Lb;")
        val b = mutableClass("Lb;", 0, "Lc;")
        val c = mutableClass("Lc;", 0, "Lb;")

        a.merge(
            publicVersionOf("La;", "Lb;"),
            contextFor(mapOf("La;" to a, "Lb;" to b, "Lc;" to c))
        )

        assertTrue(a.isPublic() && b.isPublic() && c.isPublic())
    }

    @Test
    fun `merge terminates when a cycle returns to the canonical head class`() {
        val canonicalA = mutableClass("La;", 0, "Lb;")
        val b = mutableClass("Lb;", 0, "La;")
        val existingA = ImmutableClassDef("La;", 0, "Lb;", null, null, null, null, null)

        val merged = existingA.merge(
            publicVersionOf("La;", "Lb;"),
            contextFor(mapOf("La;" to canonicalA, "Lb;" to b))
        )

        // The detached copy made for the immutable head is publicized and returned, and
        // mergeExtensionStream installs it over the canonical instance the cycle skipped.
        assertTrue(AccessFlags.PUBLIC.isSet(merged.accessFlags))
        assertTrue(b.isPublic())
        assertTrue(!canonicalA.isPublic())
    }

    @Test
    fun `merge publicizes a class with no superclass`() {
        val a = mutableClass("La;", 0, null)

        a.merge(publicVersionOf("La;", null), contextFor(mapOf("La;" to a)))

        assertTrue(a.isPublic())
    }
}
