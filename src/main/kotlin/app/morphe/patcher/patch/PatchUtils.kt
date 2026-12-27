/*
 * Code hard forked from:
 * https://github.com/revanced/revanced-library/tree/06733072045c8016a75f232dec76505c0ba2e1cd
 */

@file:Suppress("DEPRECATION_ERROR")

package app.morphe.patcher.patch

import app.morphe.patcher.apk.ApkFormFactor
import java.io.File
import java.util.logging.Logger

typealias Count = Int
@Deprecated("Instead use Compatibility objects", level = DeprecationLevel.HIDDEN)
typealias VersionMap = LinkedHashMap<String, Count>
@Deprecated("Instead use Compatibility objects", level = DeprecationLevel.HIDDEN)
typealias PackageNameMap = Map<String, VersionMap>
typealias PatchName = String
typealias OptionKey = String
typealias OptionValue = Any?
typealias PatchesOptions = Map<PatchName, Map<OptionKey, OptionValue>>

private val logger = Logger.getLogger("PatchUtils")

/**
 * Get the count of versions for each compatible package from the set of [Patch] ordered by the most common version.
 *
 * @param packageNames The names of the compatible packages to include. If null, all packages will be included.
 * @param countUnusedPatches Whether to count patches that are not used.
 * @return A map of package names to a map of versions to their count.
 */
fun Set<Patch>.mostCommonCompatibleVersions(
    packageNames: Set<String>? = null,
    countUnusedPatches: Boolean = false
): Map<String, LinkedHashMap<String, Count>> = buildMap {
    fun filterWantedPackages(compatiblePackages: List<Pair<String, Set<String>?>>): List<Pair<String, Set<String>?>> {
        val wantedPackages = packageNames?.toHashSet() ?: return compatiblePackages
        return compatiblePackages.filter { (name, _) -> name in wantedPackages }
    }

    this@mostCommonCompatibleVersions.filter { it.default || countUnusedPatches }
        .flatMap { it.compatibility?.mapNotNull { compat -> compat.legacy } ?: emptyList() }
        .let(::filterWantedPackages)
        .forEach { (name, versions) ->
            if (versions?.isEmpty() == true) {
                return@forEach
            }

            val versionMap = getOrPut(name) { linkedMapOf() }

            versions?.forEach { version ->
                versionMap[version] = versionMap.getOrDefault(version, 0) + 1
            }
        }

    // Sort the version maps by the most common version.
    forEach { (packageName, versionMap) ->
        this[packageName] =
            versionMap
                .asIterable()
                .sortedWith(compareByDescending { it.value })
                .associate { it.key to it.value } as LinkedHashMap<String, Count>
    }
}

/**
 * Set the options for a set of patches that have a name.
 *
 * @param options The options to set. The key is the patch name and the value is a map of option keys to option values.
 *   Each value is converted to the type its option declares, see [coerceOptionValue].
 */
fun Set<Patch>.setOptions(options: PatchesOptions) = filter { it.name != null }.forEach { patch ->
    options[patch.name]?.let { patch.setOptions(it) }
}

// Each value is converted to the type its option declares, and one the option does not take is skipped
private fun Patch.setOptions(values: Map<OptionKey, OptionValue>) = values.forEach setOption@{ (optionKey, optionValue) ->
    if (optionKey !in options) {
        return@setOption logger.warning(
            "Could not set option for the \"$name\" patch because option with key \"$optionKey\" does not exist"
        )
    }

    val option = options[optionKey]
    val value = optionValue?.let {
        coerceOptionValue(option.type, it) ?: return@setOption logger.warning(
            "Could not set option \"$optionKey\" of the \"$name\" patch, as it does not take \"$it\" as ${option.typeName}"
        )
    }

    try {
        options[optionKey] = value
    } catch (e: OptionException) {
        logger.warning("Could not set option value for the \"$name\" patch: ${e.message}")
    }
}

/**
 * The patches with a name that this patch depends on, directly or through other patches. They are
 * executed together with this patch, even if they are not selected themselves.
 */
fun Patch.namedDependencies(): Set<Patch> = buildSet {
    dependencies.forEachRecursively { if (it.name != null) add(it) }
}

/**
 * Whether the patch applies to [packageName] at any version, in the build narrowed to [formFactor].
 * A universal patch applies to every package.
 */
@JvmOverloads
fun Patch.appliesTo(packageName: String, formFactor: FormFactor? = null): Boolean =
    compatibility?.any { it.packageName == null || it.covers(packageName, formFactor) } ?: true

/**
 * Whether the patch applies to [versionName] of [packageName], built as [versionCode], in the build
 * narrowed to [formFactor], see [Compatibility.supports].
 */
@JvmOverloads
fun Patch.supports(
    packageName: String,
    versionName: String?,
    versionCode: Long? = null,
    formFactor: FormFactor? = null
): Boolean {
    val entries = compatibility ?: return true
    val own = entries.filter { it.covers(packageName, formFactor) }
    if (own.isEmpty()) return entries.any { it.packageName == null }
    return own.any { it.supports(versionName, versionCode) }
}

private fun Compatibility.covers(packageName: String, formFactor: FormFactor?) =
    this.packageName == packageName && (formFactor == null || supports(formFactor))

/**
 * The form factors these patches tell builds of [packageName] apart by, see [ApkFormFactor.narrowing].
 */
fun Iterable<Patch>.formFactorsOf(packageName: String): Set<FormFactor> =
    flatMap { it.compatibility.orEmpty() }
        .filter { it.packageName == packageName }
        .mapNotNullTo(mutableSetOf()) { it.formFactor }

/**
 * The build of [packageName] in [apk] these patches are narrowed to, see [ApkFormFactor.narrowing].
 */
fun Iterable<Patch>.narrowingFormFactor(packageName: String, apk: File): FormFactor? =
    ApkFormFactor.narrowing(formFactorsOf(packageName), apk)
