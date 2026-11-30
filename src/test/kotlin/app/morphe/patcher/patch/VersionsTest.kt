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
    fun `pre-releases compare by their last number`() {
        assertOlder("1.39.0-dev.4", "1.39.0-dev.10")
        assertOlder("2.0.0-alpha.1", "2.0.0-alpha.2")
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
