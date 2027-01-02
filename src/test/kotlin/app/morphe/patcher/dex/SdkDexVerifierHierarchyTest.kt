/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.MethodHandleType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodHandleReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableCallSiteReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodHandleReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodProtoReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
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
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Uses shell scripts that do nothing in place of the SDK tools. */
@DisabledOnOs(OS.WINDOWS)
internal class SdkDexVerifierHierarchyTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val parent = classOf("Lparent;", methods = listOf("run"))
    private val other = classOf("Lother;", methods = listOf("run"), fields = listOf("value"))
    private val iface = classOf("Liface;", flags = INTERFACE_FLAGS, methods = listOf("run"))

    @Test
    fun `nothing is reported for classes that fit together`() {
        assertEquals(
            emptyList(),
            verify(
                listOf(parent, iface),
                listOf(classOf("Lchild;", "Lparent;", listOf("Liface;"), methods = listOf("run")), other)
            )
        )
    }

    @Test
    fun `classes defined twice are reported`() {
        val hollowOther = classOf("Lother;")

        assertEquals(listOf("DUPLICATE Lother; is defined in both classes.dex and classes2.dex"), duplicates(other, other))
        assertEquals(
            listOf("DUPLICATE/HOLLOW Lother; has a real definition in classes.dex and a hollowed-out definition in classes2.dex"),
            duplicates(other, hollowOther)
        )
        assertEquals(
            listOf("DUPLICATE/HOLLOW Lother; has a hollowed-out definition in classes.dex and a real definition in classes2.dex"),
            duplicates(hollowOther, other)
        )
    }

    private fun duplicates(first: ClassDef, second: ClassDef) = verify(listOf(first), listOf(second)).map {
        it.replace(Regex("""\[(\S+)] Class (.+?)\. .*"""), "$1 $2")
    }

    @Test
    fun `a missing superclass is reported once, whatever the class calls`() {
        val caller = classOf(
            "Lcaller;", "Lmissing;",
            code = listOf(
                invoke(Opcode.INVOKE_VIRTUAL, "Lother;"),
                invoke(Opcode.INVOKE_DIRECT, "Lother;"),
                invoke(Opcode.INVOKE_INTERFACE, "Liface;"),
                invoke(Opcode.INVOKE_SUPER, "Lother;")
            )
        )

        val issue = verify(listOf(caller, other, iface)).single()

        assertContains(issue, "[MISSING_SUPER] Class Lcaller; (in classes.dex) declares superclass Lmissing;")
    }

    @Test
    fun `interfaces that are missing or are classes are reported`() {
        assertContains(
            verify(listOf(classOf("Lcaller;", interfaces = listOf("Lmissing;"), methods = listOf("run")))).single(),
            "[MISSING_IFACE]"
        )
        assertContains(
            verify(listOf(classOf("Lcaller;", interfaces = listOf("Lother;"), methods = listOf("run")), other)).single(),
            "[NOT_INTERFACE]"
        )
        assertEquals(
            emptyList(),
            verify(listOf(classOf("Lcaller;", interfaces = listOf("Ljava/lang/Runnable;"), methods = listOf("run"))))
        )
    }

    @Test
    fun `a call of super must be of a superclass or an interface of the class`() {
        fun caller(target: String) = classOf(
            "Lcaller;", "Lparent;", listOf("Liface;"), code = listOf(invoke(Opcode.INVOKE_SUPER, target))
        )

        assertEquals(emptyList(), verify(listOf(caller("Lparent;"), parent, iface)))
        assertEquals(emptyList(), verify(listOf(caller("Liface;"), parent, iface)))
        assertContains(
            verify(listOf(caller("Lother;"), parent, iface, other)).single(),
            "[INVOKE_SUPER_NOT_SUPER] In Lcaller;->code (classes.dex): invoke-super targets Lother;->run, " +
                "but Lother; is not a supertype of Lcaller;"
        )
    }

    @Test
    fun `an interface call must be of an interface`() {
        assertContains(verifyCode(invoke(Opcode.INVOKE_INTERFACE, "Lother;")).single(), "[INVOKE_IFACE_NOT_IFACE]")
    }

    @Test
    fun `types, methods and fields of missing classes are reported`() {
        fun type(opcode: Opcode, type: String) = ImmutableInstruction21c(opcode, 0, ImmutableTypeReference(type))

        listOf("Lmissing;", "[Lmissing;", "[[Lmissing;").forEach { type ->
            val issue = verifyCode(type(Opcode.CONST_CLASS, type)).single()
            assertContains(issue, "[TYPE_MISSING]")
            assertContains(issue, "const-class references type $type, but Lmissing; is not defined")
        }
        assertContains(verifyCode(invoke(Opcode.INVOKE_STATIC, "Lmissing;")).single(), "[INVOKE_MISSING_CLASS]")
        assertContains(verifyCode(getStatic("Lmissing;", "value")).single(), "[FIELD_MISSING_CLASS]")

        assertEquals(
            emptyList(),
            verifyCode(
                type(Opcode.CONST_CLASS, "Lother;"), type(Opcode.CONST_CLASS, "[[I"),
                type(Opcode.CONST_CLASS, "[Lother;"), type(Opcode.CHECK_CAST, "Landroid/view/View;"),
                getStatic("Lother;", "value"), invoke(Opcode.INVOKE_STATIC, "[Lother;", "clone")
            )
        )
    }

    @Test
    fun `what a method handle refers to is checked`() {
        fun method(type: Int, target: String) =
            ImmutableMethodHandleReference(type, ImmutableMethodReference(target, "run", null, "V"))

        fun field(type: Int, target: String) =
            ImmutableMethodHandleReference(type, ImmutableFieldReference(target, "value", "I"))

        fun handle(handle: ImmutableMethodHandleReference) =
            ImmutableInstruction21c(Opcode.CONST_METHOD_HANDLE, 0, handle)

        listOf(
            MethodHandleType.INVOKE_STATIC, MethodHandleType.INVOKE_INSTANCE,
            MethodHandleType.INVOKE_CONSTRUCTOR, MethodHandleType.INVOKE_DIRECT
        ).forEach { type ->
            assertEquals(emptyList(), verifyCode(handle(method(type, "Lother;"))))
            assertContains(verifyCode(handle(method(type, "Lmissing;"))).single(), "[INVOKE_MISSING_CLASS]")
        }
        assertEquals(emptyList(), verifyCode(handle(method(MethodHandleType.INVOKE_INTERFACE, "Liface;"))))
        assertContains(
            verifyCode(handle(method(MethodHandleType.INVOKE_INTERFACE, "Lother;"))).single(), "[INVOKE_IFACE_NOT_IFACE]"
        )
        listOf(
            MethodHandleType.STATIC_GET, MethodHandleType.STATIC_PUT,
            MethodHandleType.INSTANCE_GET, MethodHandleType.INSTANCE_PUT
        ).forEach { type ->
            assertEquals(emptyList(), verifyCode(handle(field(type, "Lother;"))))
            assertContains(verifyCode(handle(field(type, "Lmissing;"))).single(), "[FIELD_MISSING_CLASS]")
        }
        assertContains(
            verifyCode(invokeCustom(method(MethodHandleType.INVOKE_STATIC, "Lmissing;"))).single(), "[INVOKE_MISSING_CLASS]"
        )
        assertEquals(emptyList(), verifyCode(invokeCustom(method(MethodHandleType.INVOKE_STATIC, "Lother;"))))
    }

    /** Verifies [other], [iface], and a class with a method that has the instructions. */
    private fun verifyCode(vararg instructions: Instruction) =
        verify(listOf(classOf("Lcaller;", code = instructions.asList()), other, iface))

    /**
     * Verifies DEX files with the given classes.
     *
     * @return The problems of the report, without their numbers.
     */
    private fun verify(vararg dexFiles: List<ClassDef>): List<String> {
        val buildTools = temporaryDirectory.resolve("sdk/build-tools/1.0.0").apply { mkdirs() }
        listOf("dexdump", "d8", "aapt2", "apksigner", "zipalign").forEach { name ->
            buildTools.resolve(name).apply {
                writeText("#!/bin/sh\nexit 0\n")
                setExecutable(true)
            }
        }
        val directory = temporaryDirectory.resolve("dex").apply { deleteRecursively() }.apply { mkdirs() }
        dexFiles.forEachIndexed { index, classes ->
            val dexPool = DexPool(Opcodes.forDexVersion(39))
            classes.forEach(dexPool::internClass)
            dexPool.writeTo(FileDataStore(directory.resolve(if (index == 0) "classes.dex" else "classes${index + 1}.dex")))
        }

        val reports = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level.intValue() >= Level.WARNING.intValue()) reports += record.message
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        val logger = Logger.getLogger(SdkDexVerifier::class.java.name)
        logger.addHandler(handler)
        try {
            val failure = runCatching {
                SdkDexVerifier(temporaryDirectory.resolve("sdk")).verifyDexDirectory(directory)
            }.exceptionOrNull()
            // The verification fails if a report is more than a warning, with the report as the message.
            if (failure != null) assertEquals(reports.last(), failure.message)
        } finally {
            logger.removeHandler(handler)
        }
        return reports.flatMap { it.lines() }.mapNotNull { Regex("""\s*\d+\. (\[.+)""").matchEntire(it)?.groupValues?.get(1) }
    }

    private fun classOf(
        type: String,
        superclass: String = "Ljava/lang/Object;",
        interfaces: List<String> = emptyList(),
        flags: Int = AccessFlags.PUBLIC.value,
        methods: List<String> = emptyList(),
        fields: List<String> = emptyList(),
        code: List<Instruction> = emptyList()
    ) = ImmutableClassDef(
        type, flags, superclass, interfaces, null, null,
        fields.map { ImmutableField(type, it, "I", STATIC_FLAGS, null, null, null) },
        methods.map { ImmutableMethod(type, it, null, "V", STATIC_FLAGS, null, null, implementation(emptyList())) } +
            listOfNotNull(
                code.takeIf { it.isNotEmpty() }?.let {
                    ImmutableMethod(type, "code", null, "V", STATIC_FLAGS, null, null, implementation(it))
                }
            )
    )

    /** The code starts with null in the only register, which can be used as an object of any class. */
    private fun implementation(code: List<Instruction>) = ImmutableMethodImplementation(
        1, listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0)) + code + ImmutableInstruction10x(Opcode.RETURN_VOID),
        null, null
    )

    private fun invoke(opcode: Opcode, type: String, name: String = "run") = ImmutableInstruction35c(
        opcode, if (opcode == Opcode.INVOKE_STATIC) 0 else 1, 0, 0, 0, 0, 0, ImmutableMethodReference(type, name, null, "V")
    )

    private fun invokeCustom(handle: MethodHandleReference) = ImmutableInstruction35c(
        Opcode.INVOKE_CUSTOM, 0, 0, 0, 0, 0, 0,
        ImmutableCallSiteReference("site", handle, "run", ImmutableMethodProtoReference(emptyList(), "V"), emptyList())
    )

    private fun getStatic(type: String, name: String) =
        ImmutableInstruction21c(Opcode.SGET, 0, ImmutableFieldReference(type, name, "I"))

    private companion object {
        val STATIC_FLAGS = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
        val INTERFACE_FLAGS = AccessFlags.PUBLIC.value or AccessFlags.INTERFACE.value or AccessFlags.ABSTRACT.value
    }
}
