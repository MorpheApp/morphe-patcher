/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import java.util.logging.Level
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal object AppTargetMinSdkCheckTest {
    private const val PACKAGE = "com.example.app"

    private fun compatibility(vararg targets: AppTarget) = Compatibility(
        name = "Example",
        packageName = PACKAGE,
        targets = targets.toList()
    )

    private fun patchFor(name: String, compatibility: Compatibility) = bytecodePatch(name = name) {
        compatibleWith(compatibility)
    }

    private fun check(
        vararg patches: Patch,
        versionName: String = "2.0.0",
        versionCode: Long? = null,
        apkMinSdk: Int? = 29,
        retainsV2Signature: Boolean = false
    ) = AppTargetMinSdkCheck.check(
        patches.toList(),
        PACKAGE,
        versionName,
        versionCode,
        apkMinSdk,
        retainsV2Signature
    )

    @Test
    fun `matching minSdk is not reported`() {
        val compatibility = compatibility(AppTarget("2.0.0", minSdk = 29), AppTarget("1.0.0", minSdk = 21))

        assertEquals(emptyList(), check(patchFor("A", compatibility)))
    }

    @Test
    fun `lower minSdk is an error`() {
        val issues = check(patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 28))))

        val issue = issues.single()
        assertEquals(Level.SEVERE, issue.level)
        assertTrue("minSdk = 28" in issue.message, issue.message)
        assertTrue("needs minSdk = 29" in issue.message, issue.message)
        assertTrue("'2.0.0'" in issue.message, issue.message)
    }

    @Test
    fun `higher minSdk is a warning`() {
        val issue = check(patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 32)))).single()

        assertEquals(Level.WARNING, issue.level)
        assertTrue("minSdk = 29 is enough" in issue.message, issue.message)
        assertTrue("29 to 31" in issue.message, issue.message)
    }

    @Test
    fun `missing minSdk is an error only if the APK needs more than Morphe supports`() {
        val compatibility = compatibility(AppTarget("2.0.0"))

        val issue = check(patchFor("A", compatibility)).single()
        assertEquals(Level.SEVERE, issue.level)
        assertTrue("declares no minSdk" in issue.message, issue.message)

        assertEquals(emptyList(), check(patchFor("A", compatibility), apkMinSdk = 26))
        assertEquals(emptyList(), check(patchFor("A", compatibility), apkMinSdk = 21))
        assertEquals(emptyList(), check(patchFor("A", compatibility), apkMinSdk = null))
    }

    @Test
    fun `minSdk below the oldest supported release counts as that release`() {
        assertEquals(
            emptyList(),
            check(patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 24))), apkMinSdk = 21)
        )
        assertEquals(
            emptyList(),
            check(patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 26))), apkMinSdk = 21)
        )

        // Still higher than Morphe needs for an APK that runs on older releases.
        val issue = check(patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 28))), apkMinSdk = 21).single()
        assertEquals(Level.WARNING, issue.level)
        assertTrue("minSdk = 26 is enough" in issue.message, issue.message)
    }

    @Test
    fun `keeping the original v2 signature needs API level 28`() {
        val issue = check(
            patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 26))),
            apkMinSdk = 26,
            retainsV2Signature = true
        ).single()
        assertEquals(Level.SEVERE, issue.level)
        assertTrue("v2 signature" in issue.message, issue.message)
        assertTrue("needs minSdk = 28" in issue.message, issue.message)

        // The minSdk the documentation of retainOriginalV2Signature asks for is not reported.
        assertEquals(
            emptyList(),
            check(
                patchFor("A", compatibility(AppTarget("2.0.0", minSdk = 28))),
                apkMinSdk = 26,
                retainsV2Signature = true
            )
        )
    }

    @Test
    fun `only the target of the version being patched is checked`() {
        val compatibility = compatibility(
            AppTarget("3.0.0", minSdk = 20),
            AppTarget("2.0.0", minSdk = 29),
            AppTarget(version = null, minSdk = 20)
        )
        assertEquals(emptyList(), check(patchFor("A", compatibility)))

        // A target without a version applies to every version, so it is not checked.
        assertEquals(emptyList(), check(patchFor("A", compatibility), versionName = "4.0.0"))
    }

    @Test
    fun `targets of another version code are not checked`() {
        val compatibility = compatibility(AppTarget("2.0.0", versionCode = 200, minSdk = 20))

        assertEquals(1, check(patchFor("A", compatibility), versionCode = 200).size)
        assertEquals(emptyList(), check(patchFor("A", compatibility), versionCode = 201))
    }

    @Test
    fun `other packages and universal patches are not checked`() {
        val otherApp = Compatibility(
            name = "Other",
            packageName = "com.example.other",
            targets = listOf(AppTarget("2.0.0", minSdk = 20))
        )
        val universal = Compatibility(description = "Any app")

        assertEquals(emptyList(), check(patchFor("A", otherApp), patchFor("B", universal)))
    }

    @Test
    fun `a target shared by many patches is reported once`() {
        val compatibility = compatibility(AppTarget("2.0.0", minSdk = 28))
        val patches = (1..5).map { patchFor("Patch $it", compatibility) }.toTypedArray()

        val issue = check(*patches).single()
        assertTrue(
            issue.message.endsWith("Declared by 'Patch 1', 'Patch 2', 'Patch 3' and 2 more."),
            issue.message
        )
    }
}
