/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [PatcherConfig.validate] logs an app target whose minSdk does not match the APK being patched.
 */
internal class AppTargetMinSdkValidationTest {
    @TempDir
    lateinit var tempDir: File

    private val apk by lazy {
        tempDir.resolve("input.apk").also { apk ->
            ApkModule().use { module ->
                val manifest = AndroidManifestBlock()
                manifest.packageName = "com.example.app"
                manifest.versionCode = 200
                manifest.versionName = "2.0.0"
                manifest.setMinSdkVersion(29)
                module.setManifest(manifest)
                module.writeApk(apk)
            }
        }
    }

    private fun patchTargeting(minSdk: Int?) = patch(name = "Example patch") {
        compatibleWith(
            Compatibility(
                name = "Example",
                packageName = "com.example.app",
                targets = listOf(AppTarget("2.0.0", minSdk = minSdk))
            )
        )
        execute { }
    }

    /** The records the patcher logs at [Level.WARNING] or above while it patches with [minSdk]. */
    private fun patchAndLog(minSdk: Int?, validate: Boolean): List<LogRecord> {
        val records = mutableListOf<LogRecord>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level.intValue() >= Level.WARNING.intValue()) records += record
            }

            override fun flush() {}
            override fun close() {}
        }
        val logger = Logger.getLogger(Patcher::class.java.name)
        logger.addHandler(handler)
        try {
            val config = PatcherConfig(apk, tempDir.resolve("run$minSdk$validate"), validate = validate)
            Patcher(config).use { patcher ->
                patcher += setOf(patchTargeting(minSdk))
                runBlocking { patcher().toList() }.forEach { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
        } finally {
            logger.removeHandler(handler)
        }
        return records
    }

    @Test
    fun `a lower minSdk is logged as an error`() {
        val record = patchAndLog(minSdk = 28, validate = true).single()

        assertEquals(Level.SEVERE, record.level)
        assertTrue("AppTarget '2.0.0' of Example declares minSdk = 28" in record.message, record.message)
        assertTrue("minSdkVersion 29" in record.message, record.message)
        assertTrue("'Example patch'" in record.message, record.message)
    }

    @Test
    fun `a higher minSdk is logged as a warning`() {
        assertEquals(Level.WARNING, patchAndLog(minSdk = 30, validate = true).single().level)
    }

    @Test
    fun `a matching minSdk is not logged`() {
        assertEquals(emptyList(), patchAndLog(minSdk = 29, validate = true))
    }

    @Test
    fun `nothing is checked without validate`() {
        assertEquals(emptyList(), patchAndLog(minSdk = 28, validate = false))
    }
}
