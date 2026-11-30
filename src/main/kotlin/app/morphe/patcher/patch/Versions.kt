/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.patch

private val PRE_RELEASE = Regex("""^([\d.]+)[-._]?(dev|beta|rc|alpha|preview)""", RegexOption.IGNORE_CASE)
private val LEADING_NUMBERS = Regex("""^([\d.]+)(.*)$""")

/**
 * Compares two versions, such as those of an app or the tags of a release, ignoring a leading `v`.
 * Numbers compare by value and a missing one counts as zero, so `1.2` equals `1.2.0`. A version with
 * a suffix, such as `1.2.0-dev.3`, comes before its release, and such versions compare by their last
 * number. A version that starts with no number compares as text, which puts it after those that do.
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
        val compared = base1.getOrElse(i) { 0 }.compareTo(base2.getOrElse(i) { 0 })
        if (compared != 0) return compared
    }

    return when {
        suffix1 == null || suffix2 == null -> compareValues(suffix1 == null, suffix2 == null)
        else -> {
            val number1 = version1.substringAfterLast('.').toLongOrNull()
            val number2 = version2.substringAfterLast('.').toLongOrNull()
            if (number1 != null && number2 != null) number1.compareTo(number2) else version1.compareTo(version2)
        }
    }
}

// The numbers a version starts with and what follows them, or null when it starts with no number
private fun String.parts(): Pair<List<Int>, String?>? {
    val match = PRE_RELEASE.find(this) ?: LEADING_NUMBERS.find(this) ?: return null
    val base = match.groupValues[1]
    if (base.none(Char::isDigit)) return null
    return base.split('.').map { it.toIntOrNull() ?: 0 } to match.groupValues[2].ifEmpty { null }
}
