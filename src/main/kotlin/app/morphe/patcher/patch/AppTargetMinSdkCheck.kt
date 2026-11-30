/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import java.util.logging.Level

/**
 * Compares [AppTarget.minSdk] with the minSdkVersion of the APK being patched, for
 * [app.morphe.patcher.PatcherConfig.validate].
 *
 * Morphe offers an app target only on devices at or above its minSdk, so a target that declares less
 * than the APK needs is offered to devices that cannot install the patched app, and one that declares
 * more hides a version from devices that can. The minSdk is easy to get wrong when a target is copied
 * from another version, and nothing else notices.
 *
 * Only the target that names the version being patched is checked. A target without a version applies
 * to every version, so its minSdk cannot match any single one.
 */
internal object AppTargetMinSdkCheck {
    /**
     * Android 8.0, the oldest release Morphe supports. An APK that runs on older releases still needs
     * no more than this.
     */
    const val MIN_SUPPORTED_SDK = 26

    /**
     * Android 9, the first release that verifies APK Signature Scheme v3. An APK that keeps its original
     * v2 signature is only installable from here, see [retainOriginalV2Signature].
     */
    const val RETAINED_V2_SIGNATURE_MIN_SDK = 28

    /**
     * How many patches are named in a message, so one shared compatibility does not name every patch.
     */
    private const val NAMED_PATCHES = 3

    class Issue(val level: Level, val message: String)

    /**
     * Find app targets of [patches] whose minSdk does not match the APK being patched.
     *
     * The minSdk a target needs is the [apkMinSdk], raised to [MIN_SUPPORTED_SDK], and to
     * [RETAINED_V2_SIGNATURE_MIN_SDK] if [retainsV2Signature]. Declaring less is an error, as is
     * declaring none when more than [MIN_SUPPORTED_SDK] is needed. Declaring more is a warning, since
     * patches may need a newer release than the app does. Declaring less than [MIN_SUPPORTED_SDK]
     * counts as declaring [MIN_SUPPORTED_SDK].
     *
     * @param patches The patches whose compatibility is checked, dependencies included.
     * @param packageName The package name of the APK being patched.
     * @param versionName The version name of the APK being patched.
     * @param versionCode The version code of the APK being patched, or null if unknown.
     * @param apkMinSdk The minSdkVersion of the APK being patched, or null if it declares none.
     * @param retainsV2Signature Whether a patch kept the original v2 signature of the APK.
     * @return One issue for each mismatching app target, however many patches declare it.
     */
    fun check(
        patches: Collection<Patch>,
        packageName: String,
        versionName: String?,
        versionCode: Long?,
        apkMinSdk: Int?,
        retainsV2Signature: Boolean
    ): List<Issue> {
        val required = maxOf(
            apkMinSdk ?: 0,
            MIN_SUPPORTED_SDK,
            if (retainsV2Signature) RETAINED_V2_SIGNATURE_MIN_SDK else 0
        )
        val reason = when {
            retainsV2Signature && RETAINED_V2_SIGNATURE_MIN_SDK > maxOf(apkMinSdk ?: 0, MIN_SUPPORTED_SDK) ->
                "a patch keeps the original v2 signature, which only API level $RETAINED_V2_SIGNATURE_MIN_SDK " +
                    "and later accept"
            apkMinSdk != null && apkMinSdk >= MIN_SUPPORTED_SDK ->
                "the APK declares minSdkVersion $apkMinSdk"
            else ->
                "Morphe supports API level $MIN_SUPPORTED_SDK and later " +
                    "(the APK declares ${apkMinSdk?.let { "minSdkVersion $it" } ?: "no minSdkVersion"})"
        }

        // Patches of one app usually share their compatibility, so each target is reported once.
        val patchesByTarget = LinkedHashMap<Pair<String, AppTarget>, MutableList<Patch>>()
        patches.sortedBy { it.toString() }.forEach { patch ->
            patch.compatibility?.forEach { compatibility ->
                if (compatibility.packageName != packageName) return@forEach
                val target = compatibility.targets.firstOrNull { target ->
                    target.version != null && target.supports(versionName, versionCode)
                } ?: return@forEach

                val appName = compatibility.name ?: packageName
                val declaredBy = patchesByTarget.getOrPut(appName to target) { mutableListOf() }
                if (patch !in declaredBy) declaredBy += patch
            }
        }

        return patchesByTarget.mapNotNull { (key, declaredBy) ->
            val (appName, target) = key
            val subject = "AppTarget '${target.version}' of $appName"
            val declared = target.minSdk
            // Morphe does not run below its oldest supported release, so declaring less, or nothing,
            // offers the target to no device it would not be offered to anyway.
            val effective = maxOf(declared ?: MIN_SUPPORTED_SDK, MIN_SUPPORTED_SDK)
            val issue = when {
                effective < required -> Issue(
                    Level.SEVERE,
                    "$subject declares ${declared?.let { "minSdk = $it" } ?: "no minSdk"}, but $reason, " +
                        "so it needs minSdk = $required. " +
                        "Devices below API level $required are offered a version they cannot install."
                )

                declared != null && declared > required -> Issue(
                    Level.WARNING,
                    "$subject declares minSdk = $declared, but $reason, so minSdk = $required is enough. " +
                        "Devices at API level " +
                        (if (declared - 1 == required) "$required" else "$required to ${declared - 1}") +
                        " are not offered this version, " +
                        "which is only correct if the patches need the higher level."
                )

                else -> null
            }
            issue?.let { Issue(it.level, it.message + " " + declaredBy.describe()) }
        }
    }

    private fun List<Patch>.describe(): String {
        val names = take(NAMED_PATCHES).joinToString { "'$it'" }
        val more = size - NAMED_PATCHES
        return if (more > 0) {
            "Declared by $names and $more more."
        } else {
            "Declared by $names."
        }
    }
}
