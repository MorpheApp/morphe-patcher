/*
 * Copyright 2026 Morphe.
 * https://github.com/morpheapp/morphe-patcher
 */

package app.morphe.patcher.util.proxy.mutableTypes

import app.morphe.patcher.util.proxy.mutableTypes.MutableAnnotation.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethodParameter.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableAnnotationElement.Companion.toMutable
import app.morphe.patcher.util.smali.assembleClass
import app.morphe.patcher.util.smali.assembleMethod
import app.morphe.patcher.util.smali.writeAndRead
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.immutable.ImmutableAnnotation
import com.android.tools.smali.dexlib2.immutable.ImmutableAnnotationElement
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.value.ImmutableArrayEncodedValue
import com.android.tools.smali.dexlib2.immutable.value.ImmutableStringEncodedValue
import com.android.tools.smali.dexlib2.AnnotationVisibility
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Checks that a collection of a mutable type is its own copy of [original], the collection of what it was
 * created from, which holds one item: clearing it empties what [copy] returns and leaves [original] as it is.
 */
private fun assertChangesStayInTheCopy(original: Iterable<*>, copy: () -> MutableCollection<*>) {
    val collection = copy()
    assertEquals(1, collection.size)
    collection.clear()
    assertTrue(copy().isEmpty(), "a change is kept")
    assertEquals(1, original.count(), "what it was created from is unchanged")
}

internal object MutableClassTest {

    @Test
    fun `MutableClass is created from ClassDef`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            AccessFlags.PUBLIC.value,
            "Ljava/lang/Object;",
            null,
            "TestClass.java",
            null,
            null,
            null
        )

        val mutableClass = classDef.toMutable()

        assertEquals("Lcom/test/TestClass;", mutableClass.type)
        assertEquals(AccessFlags.PUBLIC.value, mutableClass.accessFlags)
        assertEquals("Ljava/lang/Object;", mutableClass.superclass)
        assertEquals("TestClass.java", mutableClass.sourceFile)
    }

    @Test
    fun `MutableClass setType changes type`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/OldClass;",
            AccessFlags.PUBLIC.value,
            null, null, null, null, null, null
        )

        val mutableClass = MutableClass(classDef)
        mutableClass.setType("Lcom/test/NewClass;")

        assertEquals("Lcom/test/NewClass;", mutableClass.type)
    }

    @Test
    fun `MutableClass setAccessFlags changes access flags`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            AccessFlags.PUBLIC.value,
            null, null, null, null, null, null
        )

        val mutableClass = MutableClass(classDef)
        mutableClass.setAccessFlags(AccessFlags.PRIVATE.value)

        assertEquals(AccessFlags.PRIVATE.value, mutableClass.accessFlags)
    }

    @Test
    fun `MutableClass setSourceFile changes source file`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, "OldSource.java", null, null, null
        )

        val mutableClass = MutableClass(classDef)
        mutableClass.setSourceFile("NewSource.java")

        assertEquals("NewSource.java", mutableClass.sourceFile)
    }

    @Test
    fun `MutableClass setSuperClass changes superclass`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, "Ljava/lang/Object;", null, null, null, null, null
        )

        val mutableClass = MutableClass(classDef)
        mutableClass.setSuperClass("Ljava/lang/Exception;")

        assertEquals("Ljava/lang/Exception;", mutableClass.superclass)
    }

    @Test
    fun `MutableClass interfaces are mutable`() {
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null,
            listOf("Ljava/io/Serializable;"),
            null, null, null, null
        )

        val mutableClass = MutableClass(classDef)
        assertChangesStayInTheCopy(classDef.interfaces) { mutableClass.interfaces }
    }

    @Test
    fun `MutableClass annotations are mutable`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Ljava/lang/Deprecated;",
            emptySet()
        )
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, null,
            setOf(annotation),
            null, null
        )

        val mutableClass = MutableClass(classDef)
        assertChangesStayInTheCopy(classDef.annotations) { mutableClass.annotations }
    }

    @Test
    fun `changes of the methods and their instructions are stamped`() {
        val implementation = MutableMethodImplementation(1).apply {
            addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
        }
        val method = ImmutableMethod(
            "Lcom/test/Stamped;", "method", null, "V", AccessFlags.PUBLIC.value, null, null, implementation
        )
        val mutableClass = ImmutableClassDef(
            "Lcom/test/Stamped;", AccessFlags.PUBLIC.value, null, null, null, null, null, listOf(method)
        ).toMutable()

        val mutableMethod = mutableClass.methods.single()
        mutableMethod.implementation!!.instructions.toList()
        assertEquals(0L, mutableMethod.instructionsChangeStamp, "Reading instructions is not a change")
        assertEquals(0L, mutableClass.methodsChangeStamp)

        mutableMethod.implementation!!.addInstruction(0, BuilderInstruction10x(Opcode.NOP))
        assertTrue(mutableMethod.instructionsChangeStamp > 0)
        assertEquals(mutableMethod.instructionsChangeStamp, mutableClass.methodsChangeStamp)

        val addedMethod = ImmutableMethod(
            "Lcom/test/Stamped;", "added", null, "V", AccessFlags.PUBLIC.value, null, null, null
        ).toMutable()
        mutableClass.methods.add(addedMethod)
        assertTrue(mutableClass.methodsChangeStamp > mutableMethod.instructionsChangeStamp)
    }

    @Test
    fun `MutableClass methods are mutable`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null, null, null
        )
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, null, null, null,
            listOf(method)
        )

        val mutableClass = MutableClass(classDef)
        assertChangesStayInTheCopy(classDef.methods) { mutableClass.methods }
    }

    @Test
    fun `MutableClass fields are mutable`() {
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "testField",
            "I",
            AccessFlags.PUBLIC.value,
            null, null, null
        )
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, null, null,
            listOf(field),
            null
        )

        val mutableClass = MutableClass(classDef)
        assertChangesStayInTheCopy(classDef.fields) { mutableClass.fields }
    }

    @Test
    fun `MutableClass separates static and instance fields`() {
        val staticField = ImmutableField(
            "Lcom/test/TestClass;",
            "staticField",
            "I",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null, null, null
        )
        val instanceField = ImmutableField(
            "Lcom/test/TestClass;",
            "instanceField",
            "I",
            AccessFlags.PUBLIC.value,
            null, null, null
        )
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, null, null,
            listOf(staticField, instanceField),
            null
        )

        val mutableClass = MutableClass(classDef)

        assertEquals(2, mutableClass.fields.size)
        assertEquals(1, mutableClass.staticFields.size)
        assertEquals(1, mutableClass.instanceFields.size)
    }

    @Test
    fun `MutableClass separates direct and virtual methods`() {
        val directMethod = ImmutableMethod(
            "Lcom/test/TestClass;",
            "<init>",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value or AccessFlags.CONSTRUCTOR.value,
            null, null, null
        )
        val virtualMethod = ImmutableMethod(
            "Lcom/test/TestClass;",
            "virtualMethod",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null, null, null
        )
        val classDef = ImmutableClassDef(
            "Lcom/test/TestClass;",
            0, null, null, null, null, null,
            listOf(directMethod, virtualMethod)
        )

        val mutableClass = MutableClass(classDef)

        assertEquals(2, mutableClass.methods.size)
        assertEquals(1, mutableClass.directMethods.size)
        assertEquals(1, mutableClass.virtualMethods.size)
    }

    private fun classWithMembersOfEachKind() = assembleClass(
        """
            .class public LTest;
            .super Ljava/lang/Object;
            .field public static staticField:I
            .field public instanceField:I
            .method private direct()V
                .registers 1
                return-void
            .end method
            .method public virtual()V
                .registers 1
                return-void
            .end method
        """.trimIndent()
    ).toMutable().apply {
        // A patch that uses the members of each kind before the class is changed.
        assertEquals(listOf("staticField"), staticFields.map { it.name })
        assertEquals(listOf("instanceField"), instanceFields.map { it.name })
        assertEquals(listOf("direct"), directMethods.map { it.name })
        assertEquals(listOf("virtual"), virtualMethods.map { it.name })
    }

    private fun field(name: String, accessFlags: Int = AccessFlags.PUBLIC.value) =
        ImmutableField("LTest;", name, "I", accessFlags, null, null, null).toMutable()

    private fun method(name: String, accessFlags: Int = AccessFlags.PUBLIC.value) =
        assembleMethod(registers = 1, "return-void", static = false).apply {
            setName(name)
            setAccessFlags(accessFlags)
        }

    @Test
    fun `members added to a class are written with their kind`() {
        val mutableClass = classWithMembersOfEachKind()

        mutableClass.fields += field("addedField")
        mutableClass.fields += field("addedStaticField", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value)
        mutableClass.instanceFields += field("addedInstanceField")
        mutableClass.methods += method("addedMethod")
        mutableClass.methods += method("addedDirectMethod", AccessFlags.PRIVATE.value)
        mutableClass.virtualMethods += method("addedVirtualMethod")

        listOf(mutableClass, writeAndRead(mutableClass.forWriting())).forEach { classDef ->
            assertEquals(
                setOf("staticField", "addedStaticField"),
                classDef.staticFields.map { it.name }.toSet()
            )
            assertEquals(
                setOf("instanceField", "addedField", "addedInstanceField"),
                classDef.instanceFields.map { it.name }.toSet()
            )
            assertEquals(5, classDef.fields.count())
            assertEquals(
                setOf("direct", "addedDirectMethod"),
                classDef.directMethods.map { it.name }.toSet()
            )
            assertEquals(
                setOf("virtual", "addedMethod", "addedVirtualMethod"),
                classDef.virtualMethods.map { it.name }.toSet()
            )
            assertEquals(5, classDef.methods.count())
        }
    }

    @Test
    fun `members removed from a class are not written`() {
        val mutableClass = classWithMembersOfEachKind()

        assertTrue(mutableClass.methods.removeIf { it.name == "virtual" })
        assertTrue(mutableClass.directMethods.removeIf { it.name == "direct" })
        assertTrue(mutableClass.fields.remove(mutableClass.staticFields.single()))
        mutableClass.instanceFields.clear()

        listOf(mutableClass, writeAndRead(mutableClass.forWriting())).forEach { classDef ->
            assertEquals(emptyList(), classDef.methods.toList())
            assertEquals(emptyList(), classDef.fields.toList())
        }
    }

    @Test
    fun `a method is written with the kind its access flags have`() {
        val mutableClass = classWithMembersOfEachKind()

        mutableClass.directMethods.single().setAccessFlags(AccessFlags.PUBLIC.value)

        listOf(mutableClass, writeAndRead(mutableClass.forWriting())).forEach { classDef ->
            assertEquals(emptyList(), classDef.directMethods.toList())
            assertEquals(setOf("direct", "virtual"), classDef.virtualMethods.map { it.name }.toSet())
        }
    }

    @Test
    fun `members can be added while iterating over the members of a kind`() {
        val mutableClass = classWithMembersOfEachKind()

        mutableClass.virtualMethods.forEach { mutableClass.methods += method("${it.name}Copy") }
        mutableClass.instanceFields.forEach { mutableClass.fields += field("${it.name}Copy") }

        assertEquals(listOf("virtual", "virtualCopy"), mutableClass.virtualMethods.map { it.name })
        assertEquals(listOf("instanceField", "instanceFieldCopy"), mutableClass.instanceFields.map { it.name })
    }

    @Test
    fun `a renamed member is still found in its class`() {
        val mutableClass = classWithMembersOfEachKind()
        val method = mutableClass.virtualMethods.single()
        val field = mutableClass.staticFields.single()

        method.setName("renamed")
        field.setName("renamed")

        assertTrue(method in mutableClass.methods)
        assertTrue(field in mutableClass.fields)
        assertFalse(mutableClass.methods.add(method), "added twice")
        assertFalse(mutableClass.fields.add(field), "added twice")
        // The name the members had before can be used again.
        assertTrue(mutableClass.methods.add(method("virtual")))

        assertTrue(mutableClass.methods.remove(method))
        assertTrue(mutableClass.fields.remove(field))
        assertEquals(listOf("direct", "virtual"), mutableClass.methods.map { it.name })
        assertEquals(listOf("instanceField"), mutableClass.fields.map { it.name })
    }
}

internal object MutableMethodTest {

    @Test
    fun `MutableMethod is created from Method`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            listOf(ImmutableMethodParameter("I", null, "param1")),
            "Ljava/lang/String;",
            AccessFlags.PUBLIC.value,
            null, null, null
        )

        val mutableMethod = method.toMutable()

        assertEquals("Lcom/test/TestClass;", mutableMethod.definingClass)
        assertEquals("testMethod", mutableMethod.name)
        assertEquals("Ljava/lang/String;", mutableMethod.returnType)
        assertEquals(AccessFlags.PUBLIC.value, mutableMethod.accessFlags)
    }

    @Test
    fun `MutableMethod setDefiningClass changes defining class`() {
        val method = ImmutableMethod(
            "Lcom/test/OldClass;",
            "testMethod",
            emptyList(), "V", 0, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        mutableMethod.setDefiningClass("Lcom/test/NewClass;")

        assertEquals("Lcom/test/NewClass;", mutableMethod.definingClass)
    }

    @Test
    fun `MutableMethod setName changes name`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "oldName",
            emptyList(), "V", 0, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        mutableMethod.setName("newName")

        assertEquals("newName", mutableMethod.name)
    }

    @Test
    fun `MutableMethod setAccessFlags changes access flags`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(), "V", AccessFlags.PUBLIC.value, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        mutableMethod.setAccessFlags(AccessFlags.PRIVATE.value)

        assertEquals(AccessFlags.PRIVATE.value, mutableMethod.accessFlags)
    }

    @Test
    fun `MutableMethod setReturnType changes return type`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(), "V", 0, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        mutableMethod.setReturnType("I")

        assertEquals("I", mutableMethod.returnType)
    }

    @Test
    fun `MutableMethod parameters are mutable`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            listOf(ImmutableMethodParameter("I", null, "param1")),
            "V", 0, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        assertChangesStayInTheCopy(method.parameters) { mutableMethod.parameters }
    }

    @Test
    fun `MutableMethod parameterTypes are mutable`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            listOf(ImmutableMethodParameter("I", null, "param1")),
            "V", 0, null, null, null
        )

        val mutableMethod = MutableMethod(method)
        assertChangesStayInTheCopy(method.parameterTypes) { mutableMethod.parameterTypes }
    }

    @Test
    fun `MutableMethod implementation is accessible`() {
        val implementation = MutableMethodImplementation(4)
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(), "V", 0, null, null,
            implementation
        )

        val mutableMethod = MutableMethod(method)

        assertNotNull(mutableMethod.implementation)
    }

    @Test
    fun `MutableMethod without implementation returns null`() {
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(), "V", AccessFlags.ABSTRACT.value, null, null, null
        )

        val mutableMethod = MutableMethod(method)

        assertNull(mutableMethod.implementation)
    }

    @Test
    fun `MutableMethod annotations are mutable`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Ljava/lang/Override;",
            emptySet()
        )
        val method = ImmutableMethod(
            "Lcom/test/TestClass;",
            "testMethod",
            emptyList(), "V", 0,
            setOf(annotation),
            null, null
        )

        val mutableMethod = MutableMethod(method)
        assertChangesStayInTheCopy(method.annotations) { mutableMethod.annotations }
    }
}

internal object MutableFieldTest {

    @Test
    fun `MutableField is created from Field`() {
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "testField",
            "I",
            AccessFlags.PUBLIC.value,
            null, null, null
        )

        val mutableField = field.toMutable()

        assertEquals("Lcom/test/TestClass;", mutableField.definingClass)
        assertEquals("testField", mutableField.name)
        assertEquals("I", mutableField.type)
        assertEquals(AccessFlags.PUBLIC.value, mutableField.accessFlags)
    }

    @Test
    fun `MutableField setDefiningClass changes defining class`() {
        val field = ImmutableField(
            "Lcom/test/OldClass;",
            "testField",
            "I", 0, null, null, null
        )

        val mutableField = MutableField(field)
        mutableField.setDefiningClass("Lcom/test/NewClass;")

        assertEquals("Lcom/test/NewClass;", mutableField.definingClass)
    }

    @Test
    fun `MutableField setName changes name`() {
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "oldName",
            "I", 0, null, null, null
        )

        val mutableField = MutableField(field)
        mutableField.setName("newName")

        assertEquals("newName", mutableField.name)
    }

    @Test
    fun `MutableField setType changes type`() {
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "testField",
            "I", 0, null, null, null
        )

        val mutableField = MutableField(field)
        mutableField.setType("J")

        assertEquals("J", mutableField.type)
    }

    @Test
    fun `MutableField setAccessFlags changes access flags`() {
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "testField",
            "I", AccessFlags.PUBLIC.value, null, null, null
        )

        val mutableField = MutableField(field)
        mutableField.setAccessFlags(AccessFlags.PRIVATE.value)

        assertEquals(AccessFlags.PRIVATE.value, mutableField.accessFlags)
    }

    @Test
    fun `MutableField annotations are mutable`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Ljava/lang/Deprecated;",
            emptySet()
        )
        val field = ImmutableField(
            "Lcom/test/TestClass;",
            "testField",
            "I", 0,
            null,
            setOf(annotation),
            null
        )

        val mutableField = MutableField(field)
        assertChangesStayInTheCopy(field.annotations) { mutableField.annotations }
    }
}

internal object MutableMethodParameterTest {

    @Test
    fun `MutableMethodParameter setName changes and removes the name`() {
        val mutableParameter = ImmutableMethodParameter("I", null, "oldName").toMutable()

        mutableParameter.setName("newName")
        assertEquals("newName", mutableParameter.name)

        mutableParameter.setName(null)
        assertNull(mutableParameter.name)
    }

    // A generic signature is split into parts such as Ljava/util/List<, which are no words to spell check.
    @Suppress("SpellCheckingInspection")
    @Test
    fun `MutableMethodParameter signature follows its Signature annotation`() {
        val signatureAnnotation = ImmutableAnnotation(
            AnnotationVisibility.SYSTEM,
            "Ldalvik/annotation/Signature;",
            setOf(
                ImmutableAnnotationElement(
                    "value",
                    ImmutableArrayEncodedValue(
                        listOf(
                            ImmutableStringEncodedValue("Ljava/util/List<"),
                            ImmutableStringEncodedValue("Ljava/lang/String;>;")
                        )
                    )
                )
            )
        )
        val parameter = ImmutableMethodParameter("Ljava/util/List;", setOf(signatureAnnotation), "list")

        val mutableParameter = parameter.toMutable()
        assertEquals("Ljava/util/List<Ljava/lang/String;>;", mutableParameter.signature)

        // A patch that removes the annotation removes the signature.
        mutableParameter.annotations.clear()
        assertNull(mutableParameter.signature)
    }

    @Test
    fun `MutableMethodParameter is created from MethodParameter`() {
        val parameter = ImmutableMethodParameter(
            "Ljava/lang/String;",
            null,
            "paramName"
        )

        val mutableParameter = parameter.toMutable()

        assertEquals("Ljava/lang/String;", mutableParameter.type)
        assertEquals("paramName", mutableParameter.name)
    }

    @Test
    fun `MutableMethodParameter preserves type`() {
        val parameter = ImmutableMethodParameter("I", null, null)

        val mutableParameter = MutableMethodParameter(parameter)

        assertEquals("I", mutableParameter.type)
    }

    @Test
    fun `MutableMethodParameter preserves name`() {
        val parameter = ImmutableMethodParameter("I", null, "myParam")

        val mutableParameter = MutableMethodParameter(parameter)

        assertEquals("myParam", mutableParameter.name)
    }

    @Test
    fun `MutableMethodParameter handles null name`() {
        val parameter = ImmutableMethodParameter("I", null, null)

        val mutableParameter = MutableMethodParameter(parameter)

        assertNull(mutableParameter.name)
    }

    @Test
    fun `MutableMethodParameter preserves signature`() {
        val parameter = ImmutableMethodParameter("Ljava/util/List;", setOf(), "listParam")

        val mutableParameter = MutableMethodParameter(parameter)

        // Signature is typically null in most cases
        assertNull(mutableParameter.signature)
    }

    @Test
    fun `MutableMethodParameter annotations are mutable`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Landroid/annotation/NonNull;",
            emptySet()
        )
        val parameter = ImmutableMethodParameter(
            "Ljava/lang/String;",
            setOf(annotation),
            null
        )

        val mutableParameter = MutableMethodParameter(parameter)
        assertChangesStayInTheCopy(parameter.annotations) { mutableParameter.annotations }
    }
}

internal object MutableAnnotationTest {

    @Test
    fun `MutableAnnotation is created from Annotation`() {
        val element = ImmutableAnnotationElement("value", ImmutableStringEncodedValue("test"))
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Ljava/lang/Deprecated;",
            setOf(element)
        )

        val mutableAnnotation = annotation.toMutable()

        assertEquals(AnnotationVisibility.RUNTIME, mutableAnnotation.visibility)
        assertEquals("Ljava/lang/Deprecated;", mutableAnnotation.type)
        assertEquals(1, mutableAnnotation.elements.size)
    }

    @Test
    fun `MutableAnnotation elements are mutable`() {
        val element = ImmutableAnnotationElement("value", ImmutableStringEncodedValue("test"))
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Lcom/test/Annotation;",
            setOf(element)
        )

        val mutableAnnotation = MutableAnnotation(annotation)
        assertChangesStayInTheCopy(annotation.elements) { mutableAnnotation.elements }
    }

    @Test
    fun `MutableAnnotation preserves visibility`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.BUILD,
            "Lcom/test/Annotation;",
            emptySet()
        )

        val mutableAnnotation = MutableAnnotation(annotation)

        assertEquals(AnnotationVisibility.BUILD, mutableAnnotation.visibility)
    }

    @Test
    fun `MutableAnnotation preserves type`() {
        val annotation = ImmutableAnnotation(
            AnnotationVisibility.RUNTIME,
            "Lcom/test/CustomAnnotation;",
            emptySet()
        )

        val mutableAnnotation = MutableAnnotation(annotation)

        assertEquals("Lcom/test/CustomAnnotation;", mutableAnnotation.type)
    }
}

internal object MutableAnnotationElementTest {

    @Test
    fun `MutableAnnotationElement is created from AnnotationElement`() {
        val element = ImmutableAnnotationElement("testName", ImmutableStringEncodedValue("testValue"))

        val mutableElement = element.toMutable()

        assertEquals("testName", mutableElement.name)
        assertNotNull(mutableElement.value)
    }

    @Test
    fun `MutableAnnotationElement setName changes name`() {
        val element = ImmutableAnnotationElement("oldName", ImmutableStringEncodedValue("value"))

        val mutableElement = MutableAnnotationElement(element)
        mutableElement.setName("newName")

        assertEquals("newName", mutableElement.name)
    }

    @Test
    fun `swapped instructions and added catch blocks of a method are written`() {
        val method = ImmutableMethod(
            "LTest;", "test", null, "V", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(
                1,
                listOf(
                    ImmutableInstruction10x(Opcode.NOP),
                    ImmutableInstruction11n(Opcode.CONST_4, 0, 1),
                    ImmutableInstruction10x(Opcode.RETURN_VOID),
                    ImmutableInstruction11x(Opcode.MOVE_EXCEPTION, 0),
                    ImmutableInstruction10x(Opcode.RETURN_VOID)
                ),
                null, null
            )
        ).toMutable()
        val implementation = method.implementation!!

        implementation.swapInstructions(0, 1)
        assertEquals(listOf(Opcode.CONST_4, Opcode.NOP), implementation.instructions.take(2).map { it.opcode })

        val (start, middle, end, handler) = listOf(0, 1, 2, 3).map(implementation::newLabelForIndex)
        implementation.addCatch("Ljava/lang/Exception;", start, middle, handler)
        implementation.addCatch(ImmutableTypeReference("Ljava/lang/Error;"), start, middle, handler)
        implementation.addCatch(middle, end, handler)

        assertEquals(
            listOf("0 Ljava/lang/Exception;", "0 Ljava/lang/Error;", "1 null"),
            implementation.tryBlocks.map { "${it.startCodeAddress} ${it.exceptionHandlers.single().exceptionType}" }
        )
    }
}
