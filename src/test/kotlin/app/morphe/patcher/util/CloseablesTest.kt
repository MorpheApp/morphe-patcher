/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import java.io.Closeable
import java.io.IOException
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals

internal class CloseablesTest {
    @Test
    fun `everything is closed and a failure is logged`() {
        val logged = mutableListOf<Throwable?>()
        val logger = Logger.getAnonymousLogger().apply {
            useParentHandlers = false
            addHandler(object : Handler() {
                override fun publish(record: LogRecord) {
                    logged += record.thrown
                }

                override fun flush() {}
                override fun close() {}
            })
        }
        val closed = mutableListOf<String>()
        val failure = IOException("cannot close")

        listOf(Closeable { closed += "first" }, Closeable { throw failure }, Closeable { closed += "last" }).closeAll(logger)

        assertEquals(listOf("first", "last"), closed)
        assertEquals(listOf<Throwable?>(failure), logged)
    }
}
