/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.resource.coder.ResourceTestApk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class PatcherPlusAssignTest {
    @TempDir
    lateinit var tempDir: File

    private fun patch(name: String, vararg dependencies: Patch): Patch =
        Patch(name, null, true, dependencies.toSet(), null, emptySet(), {}, null)

    private fun patcher() = Patcher(
        PatcherConfig(ResourceTestApk.build(tempDir), tempDir.resolve("temporary-files"))
    )

    // Without memoization this depth takes minutes (paths double per layer); with it, instant.
    @Test
    @Timeout(30)
    fun `adding a deep diamond of dependencies visits each patch once`() {
        // Each layer shares both patches of the layer below, so the distinct patches are
        // linear in depth while the paths through the graph are exponential.
        val depth = 30
        var layer = listOf(patch("l0a"), patch("l0b"))
        val all = layer.toMutableList()
        repeat(depth) { index ->
            layer = listOf(
                patch("l${index + 1}a", layer[0], layer[1]),
                patch("l${index + 1}b", layer[0], layer[1])
            )
            all += layer
        }

        patcher().use { patcher ->
            patcher += layer.toSet()

            assertEquals(all.size, patcher.context.allPatches.size)
            assertEquals(layer.toSet(), patcher.context.executablePatches)
        }
    }

    @Test
    fun `cyclic dependencies fail with a patch exception instead of overflowing`() = runBlocking {
        val dependenciesA = mutableSetOf<Patch>()
        val dependenciesB = mutableSetOf<Patch>()
        val a = Patch("A", null, true, dependenciesA, null, emptySet(), {}, null)
        val b = Patch("B", null, true, dependenciesB, null, emptySet(), {}, null)
        dependenciesA += b
        dependenciesB += a

        patcher().use { patcher ->
            patcher += setOf(a)

            val results = patcher().toList()
            val messages = results.flatMap { result ->
                generateSequence(result.exception as Throwable?) { it.cause }.mapNotNull { it.message }
            }
            assertTrue(
                messages.any { it.contains("Circular dependency") },
                "expected a circular dependency failure, got: $results"
            )
        }
    }
}
