/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class ParallelTest {

    @Test
    fun `results are in the order of the elements`() {
        assertEquals((0 until 1000).map { it * 2 }, (0 until 1000).toList().mapInParallel { it * 2 })
        assertEquals(emptyList(), emptyList<Int>().mapInParallel { it })
    }

    @Test
    fun `the calling thread takes part while the pool is busy`() {
        val release = CountDownLatch(1)
        val pool = ForkJoinPool.commonPool()
        repeat(pool.parallelism) { pool.execute { release.await() } }
        try {
            val threads = Collections.synchronizedSet(HashSet<Thread>())
            (0 until 10).toList().forEachInParallel { threads += Thread.currentThread() }
            assertEquals(setOf(Thread.currentThread()), threads)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `every task is done when the first failure is thrown`() {
        val done = AtomicInteger()
        val exception = assertThrows<IllegalStateException> {
            (0 until 100).toList().forEachInParallel { index ->
                Thread.sleep(1)
                done.incrementAndGet()
                if (index == 20 || index == 90) error("Failed $index")
            }
        }
        assertEquals("Failed 20", exception.message)
        assertEquals(100, done.get())
    }

    @Test
    fun `an interrupt does not end the wait and is kept`() {
        Thread.currentThread().interrupt()
        val results = (0 until 50).toList().mapInParallel { it }
        assertTrue(Thread.interrupted())
        assertEquals((0 until 50).toList(), results)
    }

    @Test
    fun `both run at the same time beside each other`() {
        val started = CountDownLatch(2)
        fun awaitBoth(): Boolean {
            started.countDown()
            return started.await(10, TimeUnit.SECONDS)
        }
        assertEquals(true to true, runBeside(::awaitBoth, ::awaitBoth))
    }

    @Test
    fun `what either throws is thrown once both are done`() {
        val done = AtomicInteger()
        assertEquals("action", assertThrows<IllegalStateException> {
            runBeside({ Thread.sleep(20); done.incrementAndGet() }) { error("action") }
        }.message)
        assertEquals(1, done.get())

        val both = assertThrows<IllegalStateException> {
            runBeside({ error("background") }) { error("action") }
        }
        assertEquals("background", both.message)
        assertEquals(listOf("action"), both.suppressed.map { it.message })
    }
}
