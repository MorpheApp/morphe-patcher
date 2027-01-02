/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class VersionsTest {
    private fun assertOlder(older: String?, newer: String?) {
        assertTrue(compareVersions(older, newer) < 0, "expected $older < $newer")
        assertTrue(compareVersions(newer, older) > 0, "expected $newer > $older")
    }

    @Test
    fun `missing versions sort below present ones`() {
        assertEquals(0, compareVersions(null, null))
        assertOlder(null, "1.25.0")
    }

    @Test
    fun `numbers compare by value and a missing one counts as zero`() {
        assertOlder("20.40.45", "21.01.23")
        assertOlder("1.9.0", "1.10.0")
        assertOlder("1.2", "1.2.1")
        assertEquals(0, compareVersions("1.2", "1.2.0"))
        assertEquals(0, compareVersions("1.002", "1.2"))
    }

    @Test
    fun `a leading v and surrounding whitespace are ignored`() {
        assertEquals(0, compareVersions("v1.38.0", "1.38.0"))
        assertEquals(0, compareVersions("V1.38.0", " v1.38.0 "))
        assertOlder("v1", "v2")
    }

    @Test
    fun `a release comes after its pre-releases`() {
        assertOlder("1.39.0-dev.4", "1.39.0")
        assertOlder("2.0.0-beta.1", "2.0.0")
        assertOlder("2.0.0-rc.1", "2.0.0")
        assertOlder("1.2.3b", "1.2.3")
    }

    @Test
    fun `numbers that do not fit in an int compare by value`() {
        assertOlder("1.0.20251231235959", "1.0.20260101000000")
        assertOlder("1.0.5", "1.0.20260101000000")
        assertOlder("99999999999999999998", "99999999999999999999")
    }

    @Test
    fun `the numbers of pre-releases compare by value`() {
        assertOlder("1.39.0-dev.4", "1.39.0-dev.10")
        assertOlder("2.0.0-alpha.1", "2.0.0-alpha.2")
        assertOlder("2.0.0-beta9", "2.0.0-beta10")
        assertOlder("2.0.0b9", "2.0.0b10")
        assertOlder("2.0.0-dev.9.1", "2.0.0-dev.10.1")
        assertOlder("2.0.0-beta", "2.0.0-beta.1")
        assertOlder("2.0.0-beta", "2.0.0-beta2")
    }

    @Test
    fun `the kind of a pre-release wins over its number`() {
        assertOlder("2.0.0-alpha.3", "2.0.0-beta.1")
        assertOlder("2.0.0-beta.2", "2.0.0-rc.1")
        assertOlder("2.0.0-Beta.2", "2.0.0-rc.1")
        assertOlder("2.0.0-beta.1", "2.0.0-Beta.2")
    }

    @Test
    fun `versions have one order no matter how they are listed`() {
        val versions = listOf(
            "1.0-ab", "1.0-a.2", "1.0-a.10", "1.0-b.2", "1.0-b", "1.0-3", "1.0-20", "1.0-x3", "1.0", "1.0.1-a", "beta"
        )
        // Sorting needs the comparison to be consistent for every three versions.
        for (a in versions) for (b in versions) for (c in versions) {
            if (compareVersions(a, b) <= 0 && compareVersions(b, c) <= 0) {
                assertTrue(compareVersions(a, c) <= 0, "$a <= $b <= $c")
            }
        }
    }

    @Test
    fun `a newer base wins over pre-release status`() {
        assertOlder("1.38.9", "1.39.0-dev.1")
    }

    @Test
    fun `versions that start with no number compare as text and come last`() {
        assertOlder("beta", "gamma")
        assertOlder("build-10", "build-2")
        assertOlder("2.0", "beta")
    }
}
