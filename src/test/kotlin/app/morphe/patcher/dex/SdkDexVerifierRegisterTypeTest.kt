/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.android.tools.smali.smali.SmaliTestUtils
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Uses shell scripts that do nothing in place of the SDK tools. The SDK has no Android platform. */
@DisabledOnOs(OS.WINDOWS)
internal class SdkDexVerifierRegisterTypeTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val verifier by lazy {
        val buildTools = temporaryDirectory.resolve("sdk/build-tools/1.0.0").apply { mkdirs() }
        listOf("dexdump", "d8", "aapt2", "apksigner", "zipalign").forEach { name ->
            buildTools.resolve(name).apply {
                writeText("#!/bin/sh\nexit 0\n")
                setExecutable(true)
            }
        }
        SdkDexVerifier(temporaryDirectory.resolve("sdk"))
    }

    private val owner = compile(
        """
            .class public Lowner;
            .super Ljava/lang/Object;
            .field public value:I
            .field public count:I
        """
    )

    @Test
    fun `the report tells where the problem is`() {
        val caller = callerOf("iget v0, p1, Lowner;->value:I")

        val message = assertFailsWith<DexVerificationException> {
            verifier.verifyDexDirectory(writeDexFiles("patched", listOf(owner), listOf(caller)))
        }.message!!

        assertEquals(
            """
                Register type verification found 1 issue(s):

                  1. [REGISTER_TYPE] In Lcaller;->run(ILcaller;)V (classes2.dex): iget Lowner;->value:I at instruction 0 needs Lowner; in v2, which holds Lcaller;.
            """.trimIndent(),
            message.trim()
        )
    }

    @Test
    fun `a single DEX file is checked without the classes of other files`() {
        val directory = writeDexFiles(
            "patched", listOf(callerOf("iget v0, p1, Lowner;->value:I")), listOf(callerOf("iget v0, p0, Lowner;->value:I"))
        )

        // The class of the field can be a superclass of the caller.
        verifier.verifyDexFile(directory.resolve("classes.dex"))

        assertFailsWith<DexVerificationException> { verifier.verifyDexFile(directory.resolve("classes2.dex")) }
    }

    @Test
    fun `a problem of the original is ignored after its code moved`() {
        // Has a constructor that calls no other constructor as well.
        val original = callerOf("iget v0, p1, Lowner;->value:I", constructor = "return-void")
        val apk = temporaryDirectory.resolve("original.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(writeDexFiles("original", listOf(owner, original)).resolve("classes.dex").readBytes())
            zip.closeEntry()
        }

        val moved = callerOf(
            "const/4 v0, 0\niget v0, p1, Lowner;->value:I", locals = 3, constructor = "const/4 v0, 0\nreturn-void"
        )
        verifier.verifyDexDirectory(writeDexFiles("patched", listOf(owner), listOf(moved)), apk)

        val patched = callerOf("iget v0, p1, Lowner;->value:I\nmove-object v0, p0\niget v0, p1, Lowner;->count:I")
        val message = assertFailsWith<DexVerificationException> {
            verifier.verifyDexDirectory(writeDexFiles("patched", listOf(owner), listOf(patched)), apk)
        }.message!!
        assertContains(message, "found 1 issue(s)")
        assertContains(message, "move-object at instruction 1")
        assertFalse("Lowner;->value:I" in message)
    }

    private fun callerOf(
        code: String,
        locals: Int = 1,
        constructor: String = "invoke-direct { p0 }, Ljava/lang/Object;-><init>()V\nreturn-void"
    ) = compile(
        """
            .class public Lcaller;
            .super Ljava/lang/Object;
            .method public constructor <init>()V
                .locals 1
                $constructor
            .end method
            .method public static run(ILcaller;)V
                .locals $locals
                $code
                return-void
            .end method
        """
    )

    private fun compile(smali: String): ClassDef = SmaliTestUtils.compileSmali(smali.trimIndent())

    private fun writeDexFiles(directoryName: String, vararg dexFiles: List<ClassDef>): File {
        val directory = temporaryDirectory.resolve(directoryName).apply { deleteRecursively(); mkdirs() }
        dexFiles.forEachIndexed { index, classes ->
            val dexPool = DexPool(Opcodes.forDexVersion(35))
            classes.forEach(dexPool::internClass)
            dexPool.writeTo(FileDataStore(directory.resolve(if (index == 0) "classes.dex" else "classes${index + 1}.dex")))
        }
        return directory
    }
}
