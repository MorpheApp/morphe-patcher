/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import java.io.Closeable
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Closes each of these. One that fails to close is logged to [logger] instead of ending the loop, so that
 * the others are closed as well and a failure of the work done with them is not hidden.
 */
internal fun Iterable<Closeable>.closeAll(logger: Logger) = forEach { closeable ->
    try {
        closeable.close()
    } catch (exception: Exception) {
        logger.log(Level.WARNING, "Could not close $closeable", exception)
    }
}
