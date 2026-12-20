/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * Uses shell scripts in place of the SDK tools. The d8 script fails on
 * a DEX file that contains the text [D8_FAILS].
 */
@DisabledOnOs(OS.WINDOWS)
internal class SdkDexVerifierOriginalApkTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val verifier by lazy {
        val buildTools = temporaryDirectory.resolve("sdk/build-tools/1.0.0").apply { mkdirs() }
        listOf("dexdump", "d8", "aapt2", "apksigner", "zipalign").forEach { name ->
            val script = if (name == "d8") {
                "for last; do :; done\nif grep -q $D8_FAILS \"\$last\"; then echo crash; exit 1; fi\n"
            } else {
                "exit 0\n"
            }
            buildTools.resolve(name).apply {
                writeText("#!/bin/sh\n$script")
                setExecutable(true)
            }
        }
        SdkDexVerifier(temporaryDirectory.resolve("sdk"))
    }

    @Test
    fun `problems of the original are ignored if the class moved to another DEX file`() {
        val broken = classCalling("La;", "Lmissing/One;")
        val apk = apkOf(listOf(broken, classCalling("Lb;")))
        val patched = patchedOf(listOf(classCalling("Lb;")), listOf(broken))

        verifier.verifyDexDirectory(patched, apk)

        // Without the original every problem is reported.
        assertFailsWith<DexVerificationException> { verifier.verifyDexDirectory(patched) }
    }

    @Test
    fun `only new problems are reported`() {
        val apk = apkOf(listOf(classCalling("La;", "Lmissing/One;")))
        val patched = patchedOf(listOf(classCalling("La;", "Lmissing/One;", "Lmissing/Two;")))

        val message = assertFailsWith<DexVerificationException> { verifier.verifyDexDirectory(patched, apk) }.message!!

        assertContains(message, "found 1 issue(s)")
        assertContains(message, "Lmissing/Two;")
        assertFalse("Lmissing/One;" in message)
    }

    @Test
    fun `the same problem in an overload of the method is new`() {
        val apk = apkOf(listOf(classCalling("La;", "Lmissing/One;")))
        val patched = patchedOf(listOf(classCalling("La;", "Lmissing/One;", parameters = listOf("I"))))

        assertFailsWith<DexVerificationException> { verifier.verifyDexDirectory(patched, apk) }
    }

    @Test
    fun `d8 failure is reported only if d8 does not fail on the original`() {
        val fails = classCalling("L$D8_FAILS;")
        val works = classCalling("La;")

        // Same file, and a new file with the class moved to it.
        verifier.verifyDexDirectory(patchedOf(listOf(fails)), apkOf(listOf(fails)))
        verifier.verifyDexDirectory(patchedOf(listOf(works), listOf(fails)), apkOf(listOf(works, fails)))

        assertFailsWith<DexVerificationException> {
            verifier.verifyDexDirectory(patchedOf(listOf(fails)), apkOf(listOf(works)))
        }
        assertFailsWith<DexVerificationException> {
            verifier.verifyDexDirectory(patchedOf(listOf(works), listOf(fails)), apkOf(listOf(works)))
        }
        // A failure of another original file does not excuse a file that has an original.
        assertFailsWith<DexVerificationException> {
            verifier.verifyDexDirectory(patchedOf(listOf(fails), listOf(works)), apkOf(listOf(works), listOf(fails)))
        }
    }

    /** A class with a method that calls a static method of each of [targets]. */
    private fun classCalling(type: String, vararg targets: String, parameters: List<String> = emptyList()): ImmutableClassDef {
        val calls = targets.map { target ->
            val reference = ImmutableMethodReference(target, "call", emptyList(), "V")
            ImmutableInstruction35c(Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0, reference)
        }
        val method = ImmutableMethod(
            type, "run", parameters.map { ImmutableMethodParameter(it, null, null) }, "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(parameters.size, calls + ImmutableInstruction10x(Opcode.RETURN_VOID), null, null)
        )
        return ImmutableClassDef(type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(method))
    }

    private fun patchedOf(vararg dexFiles: List<ImmutableClassDef>) = writeDexFiles("patched", dexFiles)

    private fun apkOf(vararg dexFiles: List<ImmutableClassDef>): File {
        val apk = temporaryDirectory.resolve("original.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            writeDexFiles("original", dexFiles).listFiles()!!.forEach { dexFile ->
                zip.putNextEntry(ZipEntry(dexFile.name))
                zip.write(dexFile.readBytes())
                zip.closeEntry()
            }
        }
        return apk
    }

    private fun writeDexFiles(directoryName: String, dexFiles: Array<out List<ImmutableClassDef>>): File {
        val directory = temporaryDirectory.resolve(directoryName).apply { deleteRecursively(); mkdirs() }
        dexFiles.forEachIndexed { index, classes ->
            val dexPool = DexPool(Opcodes.forDexVersion(35))
            classes.forEach(dexPool::internClass)
            dexPool.writeTo(FileDataStore(directory.resolve(if (index == 0) "classes.dex" else "classes${index + 1}.dex")))
        }
        return directory
    }

    private companion object {
        const val D8_FAILS = "FailsInD8"
    }
}
