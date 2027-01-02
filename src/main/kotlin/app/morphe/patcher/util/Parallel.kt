/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util

import java.util.concurrent.ExecutionException
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Transforms every element on the common pool and on the calling thread, each in a task of its own, and
 * returns the results in the order of the elements.
 *
 * A parallel stream splits a list into runs of neighbouring elements, so that the largest elements,
 * when they lie next to each other, end up in a single task. A task each spreads them out, and they
 * are started in the order given, so put the largest first.
 *
 * @throws Throwable What the first failing transform threw, once every task is done.
 */
internal fun <T, R> List<T>.mapInParallel(transform: (T) -> R): List<R> =
    SharedTasks(map { element -> { transform(element) } }).run {
        runOnAllCores()
        results()
    }

/**
 * Runs [action] for every element on all cores, as [mapInParallel] does.
 */
internal fun <T> List<T>.forEachInParallel(action: (T) -> Unit) {
    mapInParallel(action)
}

/**
 * Tasks that any number of threads take one after another, in the order given.
 */
internal class SharedTasks<R>(tasks: List<() -> R>) {
    private val tasks = tasks.map { task -> FutureTask(task) }
    private val next = AtomicInteger()

    /** Runs tasks that no other thread took, until none is left. What a task throws is kept for [results]. */
    fun run() {
        while (true) {
            val task = tasks.getOrNull(next.getAndIncrement()) ?: return
            task.run()
        }
    }

    /**
     * Runs the tasks that no other thread took on the common pool and on the calling thread.
     *
     * The common pool has a thread less than there are cores, so a calling thread that only waited would
     * leave one of the four cores of a small device without work.
     */
    fun runOnAllCores() {
        val pool = ForkJoinPool.commonPool()
        repeat(minOf(tasks.size - next.get() - 1, pool.parallelism)) { pool.execute(::run) }
        run()
    }

    /**
     * Waits for every task, each of which a thread must have taken or still take.
     *
     * @return The results in the order of the tasks.
     * @throws Throwable What the first failing task threw.
     */
    fun results(): List<R> {
        val results = tasks.map { task -> runCatching { task.getUninterruptibly() } }
        return results.map { result -> result.getOrThrow() }
    }

    private fun <T> FutureTask<T>.getUninterruptibly(): T {
        var interrupted = false
        try {
            while (true) {
                try {
                    return get()
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (exception: ExecutionException) {
                    throw exception.cause ?: exception
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}

/**
 * Runs [background] on a thread of its own while [action] runs on this thread.
 *
 * @return What both return, once both are done.
 * @throws Throwable What [background] threw, or else what [action] threw, once both are done.
 */
internal fun <A, B> runBeside(background: () -> A, action: () -> B): Pair<A, B> {
    val task = SharedTasks(listOf(background))
    thread(isDaemon = true, name = "Morphe background", block = task::run)
    val result = runCatching(action)
    val backgroundResult = runCatching { task.results().single() }

    result.exceptionOrNull()?.let { failure -> backgroundResult.exceptionOrNull()?.addSuppressed(failure) }
    return backgroundResult.getOrThrow() to result.getOrThrow()
}

/**
 * Waits for the thread to end. An interrupt of the calling thread does not end the wait, and is kept.
 */
internal fun Thread.joinUninterruptibly() {
    var interrupted = false
    while (isAlive) {
        try {
            join()
        } catch (_: InterruptedException) {
            interrupted = true
        }
    }
    if (interrupted) Thread.currentThread().interrupt()
}
