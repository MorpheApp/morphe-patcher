/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource

internal val resourceToTagOverrideMapping = mapOf(
    "string-array" to "array"
)

/**
 * The types Android has a resource directory for, besides `values`. A new file of a type that is not listed is
 * given no id, and so cannot be encoded.
 */
internal val fileResourceTypes = listOf(
    "anim",
    "animator",
    "color",
    "drawable",
    "font",
    "interpolator",
    "layout",
    "menu",
    "mipmap",
    "navigation",
    "raw",
    "transition",
    "xml"
)