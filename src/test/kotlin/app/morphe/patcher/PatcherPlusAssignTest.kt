/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

@file:Suppress("DEPRECATION")

package app.morphe.patcher

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.rawResourcePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.resource.ResourceMode
import app.morphe.patcher.resource.coder.ResourceTestApk
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class PatcherPlusAssignTest {
    @TempDir
    private lateinit var tempDir: File

    private val config by lazy { PatcherConfig(ResourceTestApk.build(tempDir), tempDir.resolve("patcher")) }

    private fun add(vararg patches: Patch, check: (PatcherContext) -> Unit = {}) = Patcher(config).use { patcher ->
        patcher += patches.toSet()
        check(patcher.context)
    }

    // Each layer depends on both patches of the layer below, so the paths to a patch double with each layer.
    // Following every path takes minutes, and a thread that does so can only be timed out from another one.
    @Test
    @Timeout(30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `shared dependencies are followed once`() {
        val layers = mutableListOf(listOf(patch("0a"), patch("0b")))
        for (layer in 1..30) {
            val below = layers.last().toTypedArray()
            layers += listOf(
                patch("${layer}a") { dependsOn(*below) },
                patch("${layer}b") { dependsOn(*below) }
            )
        }
        val top = layers.last()

        add(*top.toTypedArray()) { context ->
            assertEquals(top.toSet(), context.executablePatches)
            assertEquals(layers.flatten().toSet(), context.allPatches)
        }
    }

    @Test
    fun `what is decoded up front includes what dependencies declare`() {
        // Declared by a dependency of a dependency.
        fun dependingOn(dependency: Patch) = patch { dependsOn(patch { dependsOn(dependency) }) }

        add(dependingOn(patch()))
        assertEquals(ResourceMode.NONE, config.resourceMode)
        assertFalse(config.bytecodeEnabled)

        add(dependingOn(bytecodePatch()))
        assertEquals(ResourceMode.NONE, config.resourceMode)
        assertTrue(config.bytecodeEnabled)

        add(dependingOn(resourcePatch()))
        assertEquals(ResourceMode.FULL, config.resourceMode)
        assertFalse(config.bytecodeEnabled)

        // The patches that depend on it can need decoded resources.
        add(dependingOn(rawResourcePatch()))
        assertEquals(ResourceMode.FULL, config.resourceMode)

        add(rawResourcePatch { dependsOn(rawResourcePatch()) })
        assertEquals(ResourceMode.RAW_ONLY, config.resourceMode)
    }
}
