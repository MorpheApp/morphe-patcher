/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Uses shell scripts that do nothing in place of the SDK tools. */
@DisabledOnOs(OS.WINDOWS)
internal class SdkDexVerifierMissingMemberTest {
    @TempDir
    lateinit var temporaryDirectory: File

    @Test
    fun `missing methods are reported`() {
        assertMissing("INVOKE_MISSING_METHOD", invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "missing"))
        assertMissing("INVOKE_MISSING_METHOD", invoke(Opcode.INVOKE_INTERFACE, "Liface;", "missing"))
        // Same name but a different return type.
        assertMissing("INVOKE_MISSING_METHOD", invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "inherited", "I"))
    }

    @Test
    fun `constructors of superclasses are found`() {
        // ART resolves both to a constructor of a superclass.
        assertNoWarnings(
            invoke(Opcode.INVOKE_DIRECT, "Lchild;", "<init>", parameter = "I"),
            invoke(Opcode.INVOKE_DIRECT, "Lchild;", "<init>"),
        )
        assertMissing("INVOKE_MISSING_METHOD", invoke(Opcode.INVOKE_DIRECT, "Lchild;", "<init>", parameter = "J"))
    }

    @Test
    fun `inherited methods are found`() {
        assertNoWarnings(
            invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "inherited"),
            invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "declared"),
            invoke(Opcode.INVOKE_INTERFACE, "Liface;", "declared"),
            // Methods of java.lang.Object, which interfaces have as well.
            invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "hashCode", "I"),
            invoke(Opcode.INVOKE_INTERFACE, "Liface;", "toString", "Ljava/lang/String;"),
        )
    }

    @Test
    fun `missing fields are reported`() {
        assertMissing("FIELD_MISSING", getStatic("Lchild;", "missing"))
        assertNoWarnings(getStatic("Lchild;", "inherited"))
    }

    @Test
    fun `members of a class that extends a framework class are not reported`() {
        assertNoWarnings(
            invoke(Opcode.INVOKE_VIRTUAL, "Lactivity;", "finish"),
            getStatic("Lactivity;", "RESULT_OK"),
        )
    }

    @Test
    fun `members of a stub of a framework class are not reported`() {
        assertNoWarnings(invoke(Opcode.INVOKE_VIRTUAL, "Lengine;", "getBinder"))
    }

    @Test
    fun `missing methods of the original are ignored`() {
        val missing = invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "missing")
        val apk = temporaryDirectory.resolve("original.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(writeDex(missing).resolve("classes.dex").readBytes())
            zip.closeEntry()
        }

        assertEquals(emptyList(), verify(missing, originalApk = apk))

        val added = invoke(Opcode.INVOKE_VIRTUAL, "Lchild;", "added")
        val warning = verify(missing, added, originalApk = apk).single()
        assertContains(warning, "Found 1 use(s)")
        assertContains(warning, "Lchild;->added")
    }

    private fun assertMissing(kind: String, instruction: Instruction) {
        val warning = verify(instruction).single()
        assertContains(warning, "Found 1 use(s)")
        assertContains(warning, "[$kind]")
    }

    private fun assertNoWarnings(vararg instructions: Instruction) =
        assertEquals(emptyList(), verify(*instructions))

    /**
     * Verifies classes of which one has a method with [instructions].
     *
     * @return The logged warnings.
     */
    private fun verify(vararg instructions: Instruction, originalApk: File? = null): List<String> {
        val buildTools = temporaryDirectory.resolve("sdk/build-tools/1.0.0").apply { mkdirs() }
        listOf("dexdump", "d8", "aapt2", "apksigner", "zipalign").forEach { name ->
            buildTools.resolve(name).apply {
                writeText("#!/bin/sh\nexit 0\n")
                setExecutable(true)
            }
        }

        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level == Level.WARNING) warnings += record.message
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        val logger = Logger.getLogger(SdkDexVerifier::class.java.name)
        logger.addHandler(handler)
        try {
            SdkDexVerifier(temporaryDirectory.resolve("sdk")).verifyDexDirectory(writeDex(*instructions), originalApk)
        } finally {
            logger.removeHandler(handler)
        }
        return warnings
    }

    private fun writeDex(vararg instructions: Instruction): File {
        val dexPool = DexPool(Opcodes.forDexVersion(35))
        val interfaceFlags = AccessFlags.PUBLIC.value or AccessFlags.INTERFACE.value or AccessFlags.ABSTRACT.value
        listOf(
            classOf("Liface;", flags = interfaceFlags, methods = listOf(method("Liface;", "declared", AccessFlags.ABSTRACT))),
            classOf(
                "Lparent;",
                methods = listOf(
                    method("Lparent;", "<init>", AccessFlags.CONSTRUCTOR, parameter = "I"),
                    method("Lparent;", "inherited", AccessFlags.PUBLIC),
                ),
                fields = listOf(
                    ImmutableField("Lparent;", "inherited", "I", STATIC_FLAGS, null, null, null)
                ),
            ),
            classOf(
                "Lchild;", "Lparent;",
                methods = listOf(method("Lchild;", "declared", AccessFlags.PUBLIC)),
            ),
            classOf(
                "Lactivity;", "Landroid/app/Activity;",
                methods = listOf(method("Lactivity;", "declared", AccessFlags.PUBLIC)),
            ),
            // As R8 adds it for Android versions without the framework class.
            classOf(
                STUB_TYPE, flags = AccessFlags.PUBLIC.value or AccessFlags.SYNTHETIC.value,
                methods = listOf(method(STUB_TYPE, "<clinit>", AccessFlags.STATIC)),
            ),
            classOf("Lengine;", STUB_TYPE, methods = listOf(method("Lengine;", "declared", AccessFlags.PUBLIC))),
            classOf(
                "Lcaller;",
                methods = listOf(
                    ImmutableMethod(
                        "Lcaller;", "run", null, "V", STATIC_FLAGS, null, null,
                        ImmutableMethodImplementation(
                            1, instructions.asList() + ImmutableInstruction10x(Opcode.RETURN_VOID), null, null
                        )
                    )
                ),
            ),
        ).forEach(dexPool::internClass)

        val dexDirectory = temporaryDirectory.resolve("dex").apply { mkdirs() }
        dexPool.writeTo(FileDataStore(dexDirectory.resolve("classes.dex")))
        return dexDirectory
    }

    private fun classOf(
        type: String,
        superclass: String = "Ljava/lang/Object;",
        flags: Int = AccessFlags.PUBLIC.value,
        methods: List<ImmutableMethod>,
        fields: List<ImmutableField> = emptyList(),
    ) = ImmutableClassDef(type, flags, superclass, null, null, null, fields, methods)

    private fun method(type: String, name: String, flag: AccessFlags, parameter: String? = null): ImmutableMethod {
        val implementation = if (flag == AccessFlags.ABSTRACT) {
            null
        } else {
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null)
        }
        val parameters = listOfNotNull(parameter).map { ImmutableMethodParameter(it, null, null) }
        return ImmutableMethod(type, name, parameters, "V", AccessFlags.PUBLIC.value or flag.value, null, null, implementation)
    }

    private fun invoke(opcode: Opcode, type: String, name: String, returnType: String = "V", parameter: String? = null) =
        ImmutableInstruction35c(
            opcode, 1, 0, 0, 0, 0, 0,
            ImmutableMethodReference(type, name, listOfNotNull(parameter), returnType)
        )

    private fun getStatic(type: String, name: String) =
        ImmutableInstruction21c(Opcode.SGET, 0, ImmutableFieldReference(type, name, "I"))

    private companion object {
        const val STUB_TYPE = "Landroid/app/job/JobServiceEngine;"
        val STATIC_FLAGS = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
    }
}
