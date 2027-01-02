/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

import java.math.BigInteger

private val LEADING_NUMBERS = Regex("""^[\d.]+""")
private val NUMBER_OR_TEXT = Regex("""\d+|\D+""")

/**
 * Compares two versions, such as those of an app or the tags of a release, ignoring a leading `v`.
 * Numbers compare by value and a missing one counts as zero, so `1.2` equals `1.2.0`. A version with
 * a suffix, such as `1.2.0-dev.3`, comes before its release. Suffixes compare as text and the numbers
 * in them by value, so `1.2.0-beta.9` comes before `1.2.0-beta.10`, and both come before `1.2.0-rc.1`.
 * A version that starts with no number compares as text, which puts it after those that do.
 * Null comes before every version.
 */
fun compareVersions(v1: String?, v2: String?): Int {
    if (v1 == null || v2 == null) return compareValues(v1 != null, v2 != null)

    val version1 = v1.trim().removePrefix("v").removePrefix("V")
    val version2 = v2.trim().removePrefix("v").removePrefix("V")
    if (version1 == version2) return 0

    val parts1 = version1.parts()
    val parts2 = version2.parts()
    if (parts1 == null || parts2 == null) return version1.compareTo(version2)
    val (base1, suffix1) = parts1
    val (base2, suffix2) = parts2

    for (i in 0 until maxOf(base1.size, base2.size)) {
        val compared = base1.getOrElse(i) { BigInteger.ZERO }.compareTo(base2.getOrElse(i) { BigInteger.ZERO })
        if (compared != 0) return compared
    }

    return when {
        suffix1 == null || suffix2 == null -> compareValues(suffix1 == null, suffix2 == null)
        else -> compareSuffixes(suffix1, suffix2)
    }
}

// The numbers a version starts with and what follows them, or null when it starts with no number
private fun String.parts(): Pair<List<BigInteger>, String?>? {
    val base = LEADING_NUMBERS.find(this)?.value ?: return null
    if (base.none(Char::isDigit)) return null
    return base.split('.').map { it.toBigIntegerOrNull() ?: BigInteger.ZERO } to
        substring(base.length).ifEmpty { null }
}

private fun compareSuffixes(suffix1: String, suffix2: String): Int {
    val parts1 = NUMBER_OR_TEXT.findAll(suffix1).map { it.value }.toList()
    val parts2 = NUMBER_OR_TEXT.findAll(suffix2).map { it.value }.toList()

    parts1.zip(parts2).forEach { (part1, part2) ->
        val number1 = part1.toBigIntegerOrNull()
        val number2 = part2.toBigIntegerOrNull()
        val compared = if (number1 != null && number2 != null) {
            number1.compareTo(number2)
        } else {
            part1.compareTo(part2, ignoreCase = true)
        }
        if (compared != 0) return compared
    }
    return parts1.size.compareTo(parts2.size)
}
