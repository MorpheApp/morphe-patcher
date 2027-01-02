/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import java.util.Locale

/**
 * The device an app is patched for, which decides the config splits of a [SplitArchive] it needs.
 * Splits for anything left empty or null are all kept.
 *
 * @param supportedAbis The ABIs the device runs, most preferred first. Only the ABI splits of the
 *   first one the archive has a split for are needed. Every ABI split is kept if it has none for any
 *   of them.
 * @param localeTags The system locales of the device as BCP 47 tags, such as `en-US`.
 * @param densityDpi The screen density of the device in dpi.
 */
class TargetDevice @JvmOverloads constructor(
    val supportedAbis: List<String>,
    val localeTags: List<String> = emptyList(),
    val densityDpi: Int? = null
) {
    private val localeTokens = localeTags.map(Locale::forLanguageTag).flatMapTo(mutableSetOf(), ::tokensOf)

    /** The config splits among [moduleNames] the device has no use for. */
    internal fun unneeded(moduleNames: List<String>): Set<String> {
        val abi = abiIn(moduleNames)
        val density = densityDpi?.let { densityIn(moduleNames, bucketOf(it)) }
        return moduleNames.filterTo(LinkedHashSet()) { name ->
            Abi.namedIn(name)?.let { return@filterTo abi != null && it != abi }

            configQualifiers(name).any { qualifier ->
                if (qualifier in DENSITIES) return@any density != null && qualifier != density
                val locale = parseLocale(qualifier) ?: return@any false
                localeTokens.isNotEmpty() && !locale.matches(localeTokens)
            }
        }
    }

    // The ABI the device prefers of those the modules have, as a device runs an app that lacks its first
    // ABI with the next one. Without any, leaving out the splits would leave the app without native code
    private fun abiIn(moduleNames: List<String>): String? {
        val available = moduleNames.mapNotNullTo(mutableSetOf(), Abi::namedIn)
        return supportedAbis.map { it.lowercase(Locale.ROOT) }.firstOrNull { it in available }
    }

    // The bucket of densityDpi the modules have, else the nearest lower one, else the nearest higher one
    private fun densityIn(moduleNames: List<String>, bucket: String): String {
        val available = moduleNames.flatMapTo(mutableSetOf(), ::configQualifiers).filter { it in DENSITIES }
        if (available.isEmpty() || bucket in available) return bucket
        val index = DENSITIES.indexOf(bucket)
        return (DENSITIES.drop(index + 1) + DENSITIES.take(index).asReversed()).firstOrNull { it in available } ?: bucket
    }

    private class LocaleQualifier(val language: String, val region: String?) {
        fun matches(tokens: Set<String>) =
            if (region == null) language in tokens
            else listOf("${language}_r$region", "${language}_$region", "$language-$region").any { it in tokens }
    }

    private companion object {
        // Highest first, the direction Android falls back in
        val DENSITIES = listOf("xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "tvdpi", "mdpi", "ldpi")

        // Upper bound in dpi of every bucket but the highest, as android.util.DisplayMetrics defines them
        val DENSITY_BUCKETS = listOf(
            120 to "ldpi",
            160 to "mdpi",
            213 to "tvdpi",
            240 to "hdpi",
            320 to "xhdpi",
            480 to "xxhdpi"
        )

        // Language codes that were replaced, to the current ones. Config splits are named after the old
        // codes, as resource directories are, while Locale has either, depending on the platform. Android
        // takes Tagalog and Filipino for the same language
        val OBSOLETE_LANGUAGES = mapOf("in" to "id", "iw" to "he", "ji" to "yi", "tl" to "fil")

        fun bucketOf(dpi: Int) = DENSITY_BUCKETS.firstOrNull { (maxDpi, _) -> dpi <= maxDpi }?.second ?: "xxxhdpi"

        fun configQualifiers(moduleName: String): List<String> {
            val name = moduleName.lowercase(Locale.ROOT).removeSuffix(".apk")
            val start = sequenceOf("split_config.", "config.")
                .map { prefix -> name.indexOf(prefix).takeIf { it != -1 }?.plus(prefix.length) }
                .firstNotNullOfOrNull { it }
                ?: return emptyList()
            return name.substring(start).split('.').filter { it.isNotBlank() }
        }

        fun parseLocale(qualifier: String): LocaleQualifier? {
            val parts = qualifier.replace('-', '_').split('_').filter { it.isNotBlank() }
            val language = parts.firstOrNull()?.takeIf { it.length in 2..3 && it.all(Char::isLetter) } ?: return null
            val region = parts.getOrNull(1)
                ?.removePrefix("r")
                ?.takeIf { it.length in 2..3 && it.all(Char::isLetterOrDigit) }
            return LocaleQualifier(currentLanguage(language), region)
        }

        fun currentLanguage(language: String) = OBSOLETE_LANGUAGES[language] ?: language

        // Language, language with region and language with script, in every spelling a split name uses
        fun tokensOf(locale: Locale): Set<String> {
            val language = currentLanguage(locale.language.lowercase(Locale.ROOT).ifBlank { return emptySet() })
            val region = locale.country.lowercase(Locale.ROOT)
            val script = locale.script.lowercase(Locale.ROOT)
            return buildSet {
                add(language)
                if (region.isNotBlank()) addAll(listOf("${language}_r$region", "${language}_$region", "$language-$region"))
                if (script.isNotBlank()) addAll(listOf("${language}_$script", "$language-$script"))
            }
        }
    }
}
