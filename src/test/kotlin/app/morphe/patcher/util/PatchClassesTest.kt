/*
 * Copyright 2026 Morphe.
 * https://github.com/morpheapp/morphe-patcher
 */

package app.morphe.patcher.util

import app.morphe.patcher.dex.DexReadWrite
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction31i
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal object PatchClassesTest {

    private lateinit var patchClasses: PatchClasses

    private fun createClassDef(
        type: String,
        methods: List<ImmutableMethod> = emptyList()
    ) = ImmutableClassDef(
        type,
        AccessFlags.PUBLIC.value,
        "Ljava/lang/Object;",
        null, null, null, null,
        methods
    )

    private fun createMethodWithStrings(
        definingClass: String,
        methodName: String,
        strings: List<String>
    ): ImmutableMethod {
        val implementation = MutableMethodImplementation(2)
        strings.forEach { str ->
            implementation.addInstruction(
                BuilderInstruction21c(Opcode.CONST_STRING, 0, ImmutableStringReference(str))
            )
        }
        return ImmutableMethod(
            definingClass,
            methodName,
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null, null,
            implementation
        )
    }

    @BeforeEach
    fun setup() {
        val class1 = createClassDef(
            "Lcom/test/Class1;",
            listOf(createMethodWithStrings("Lcom/test/Class1;", "method1", listOf("hello", "world")))
        )
        val class2 = createClassDef(
            "Lcom/test/Class2;",
            listOf(createMethodWithStrings("Lcom/test/Class2;", "method2", listOf("foo", "bar")))
        )
        val class3 = createClassDef(
            "Lcom/test/Class3;",
            listOf(createMethodWithStrings("Lcom/test/Class3;", "method3", listOf("hello", "bar")))  // Shares strings
        )
        val classNoStrings = createClassDef("Lcom/test/EmptyClass;")

        patchClasses = PatchClasses(setOf(class1, class2, class3, classNoStrings))
    }

    // ==================== classByOrNull tests ====================

    @Test
    fun `classByOrNull returns class when found by type`() {
        val result = patchClasses.classByOrNull("Lcom/test/Class1;")

        assertNotNull(result)
        assertEquals("Lcom/test/Class1;", result.type)
    }

    @Test
    fun `classByOrNull returns null when not found`() {
        val result = patchClasses.classByOrNull("Lcom/test/NonExistent;")

        assertNull(result)
    }

    @Test
    fun `classByOrNull with predicate returns matching class`() {
        val result = patchClasses.classByOrNull { it.type.contains("Class2") }

        assertNotNull(result)
        assertEquals("Lcom/test/Class2;", result.type)
    }

    @Test
    fun `classByOrNull with predicate returns null when no match`() {
        val result = patchClasses.classByOrNull { it.type.contains("NonExistent") }

        assertNull(result)
    }

    // ==================== classBy tests ====================

    @Test
    fun `classBy returns class when found`() {
        val result = patchClasses.classBy("Lcom/test/Class1;")

        assertEquals("Lcom/test/Class1;", result.type)
    }

    @Test
    fun `classBy throws PatchException when not found`() {
        assertThrows<PatchException> {
            patchClasses.classBy("Lcom/test/NonExistent;")
        }
    }

    @Test
    fun `classBy with predicate returns matching class`() {
        val result = patchClasses.classBy { it.type.contains("Class2") }

        assertEquals("Lcom/test/Class2;", result.type)
    }

    @Test
    fun `classBy with predicate throws PatchException when no match`() {
        assertThrows<PatchException> {
            patchClasses.classBy { it.type.contains("NonExistent") }
        }
    }

    // ==================== mutableClassByOrNull tests ====================

    @Test
    fun `mutableClassByOrNull returns mutable class when found`() {
        val result = patchClasses.mutableClassByOrNull("Lcom/test/Class1;")

        assertNotNull(result)
        assertEquals("Lcom/test/Class1;", result.type)
    }

    @Test
    fun `mutableClassByOrNull returns null when not found`() {
        val result = patchClasses.mutableClassByOrNull("Lcom/test/NonExistent;")

        assertNull(result)
    }

    @Test
    fun `mutableClassByOrNull with predicate returns mutable class when found`() {
        val result = patchClasses.mutableClassByOrNull { it.type.contains("Class2") }

        assertNotNull(result)
        assertEquals("Lcom/test/Class2;", result.type)
    }

    // ==================== mutableClassBy tests ====================

    @Test
    fun `mutableClassBy returns mutable class when found`() {
        val result = patchClasses.mutableClassBy("Lcom/test/Class1;")

        assertEquals("Lcom/test/Class1;", result.type)
    }

    @Test
    fun `mutableClassBy throws PatchException when not found`() {
        assertThrows<PatchException> {
            patchClasses.mutableClassBy("Lcom/test/NonExistent;")
        }
    }

    @Test
    fun `mutableClassBy from ClassDef returns mutable version`() {
        val classDef = patchClasses.classBy("Lcom/test/Class1;")
        val mutableClass = patchClasses.mutableClassBy(classDef)

        assertEquals("Lcom/test/Class1;", mutableClass.type)
    }

    @Test
    fun `mutableClassBy with predicate returns mutable class when found`() {
        val result = patchClasses.mutableClassBy { it.type.contains("Class2") }

        assertEquals("Lcom/test/Class2;", result.type)
    }

    @Test
    fun `mutableClassBy with predicate throws PatchException when no match`() {
        assertThrows<PatchException> {
            patchClasses.mutableClassBy { it.type.contains("NonExistent") }
        }
    }

    // ==================== forEach tests ====================

    @Test
    fun `forEach iterates over all classes`() {
        val classTypes = mutableListOf<String>()

        patchClasses.forEach { classDef ->
            classTypes.add(classDef.type)
        }

        assertEquals(4, classTypes.size)
        assertTrue(classTypes.contains("Lcom/test/Class1;"))
        assertTrue(classTypes.contains("Lcom/test/Class2;"))
        assertTrue(classTypes.contains("Lcom/test/Class3;"))
        assertTrue(classTypes.contains("Lcom/test/EmptyClass;"))
    }

    // ==================== addClass tests ====================

    @Test
    fun `addClass adds new class`() {
        val newClass = createClassDef("Lcom/test/NewClass;")

        assertNull(patchClasses.classByOrNull("Lcom/test/NewClass;"))

        patchClasses.addClass(newClass)

        assertNotNull(patchClasses.classByOrNull("Lcom/test/NewClass;"))
    }

    @Test
    fun `addClass replaces existing class`() {
        val replacementClass = ImmutableClassDef(
            "Lcom/test/Class1;",
            AccessFlags.PRIVATE.value,  // Different access flags
            "Ljava/lang/Object;",
            null, null, null, null, null
        )

        patchClasses.addClass(replacementClass)

        val result = patchClasses.classBy("Lcom/test/Class1;")
        assertEquals(AccessFlags.PRIVATE.value, result.accessFlags)
    }

    @Test
    fun `removeClasses removes exact types and keeps indexes valid`() {
        val classes = patchClasses
        classes.getClassesByReferenceMap()

        val removed = classes.removeClasses(listOf("Lcom/test/Class1;", "Lcom/test/Class2;", "Lcom/test/Missing;"))

        assertEquals(listOf("Lcom/test/Class1;", "Lcom/test/Class2;"), removed.map { it.classDef.type })
        assertNull(classes.classByOrNull("Lcom/test/Class1;"))
        assertNull(classes.classByOrNull("Lcom/test/Class2;"))
        assertNotNull(classes.classByOrNull("Lcom/test/Class3;"))
        assertEquals(
            setOf("Lcom/test/Class3;", "Lcom/test/EmptyClass;"),
            buildSet { classes.forEach { add(it.type) } }
        )
    }

    @Test
    fun `removeClasses supports predicates and is safe while indexes are built`() {
        val classes = patchClasses
        classes.startBuildingIndexes()

        val removed = classes.removeClasses { it.type.startsWith("Lcom/test/Class") }
        classes.getClassesByReferenceMap()

        assertEquals(
            setOf("Lcom/test/Class1;", "Lcom/test/Class2;", "Lcom/test/Class3;"),
            removed.mapTo(HashSet()) { it.classDef.type }
        )
        assertNull(classes.classByOrNull("Lcom/test/Class1;"))
        assertNotNull(classes.classByOrNull("Lcom/test/EmptyClass;"))
        assertNull(classes.getClassesFromOpcodeStringLiteral("hello"))
    }

    // ==================== String map tests ====================

    @Test
    fun `getClassesByStringMap returns map of strings to classes`() {
        val stringMap = patchClasses.getClassesByReferenceMap()

        assertTrue(stringMap.isNotEmpty())
        assertTrue(stringMap.containsKey("hello"))
        assertTrue(stringMap.containsKey("world"))
        assertTrue(stringMap.containsKey("foo"))
        assertTrue(stringMap.containsKey("bar"))
    }

    @Test
    fun `getClassFromOpcodeStringLiteral returns classes containing string`() {
        val classes = patchClasses.getClassesFromOpcodeStringLiteral("hello")

        assertNotNull(classes)
        assertEquals(2, classes.size)  // Class1 and Class3 both have "hello"
    }

    @Test
    fun `getClassFromOpcodeStringLiteral returns null for non-existent string`() {
        val classes = patchClasses.getClassesFromOpcodeStringLiteral("nonexistent")

        assertNull(classes)
    }

    @Test
    fun `getAllClassesWithStrings returns all classes that have strings`() {
        val classesWithStrings = patchClasses.getAllClassesWithStrings()

        assertEquals(3, classesWithStrings.size)  // Class1, Class2, Class3 (EmptyClass excluded)
    }

    @Test
    fun `getClassesReferencingType uses instruction references`() {
        val implementation = MutableMethodImplementation(1).apply {
            addInstruction(
                BuilderInstruction21c(
                    Opcode.NEW_INSTANCE,
                    0,
                    ImmutableTypeReference("Lcom/test/Target;")
                )
            )
        }
        val method = ImmutableMethod(
            "Lcom/test/Referrer;",
            "create",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null,
            null,
            implementation
        )
        val classes = PatchClasses(setOf(createClassDef("Lcom/test/Referrer;", listOf(method))))

        assertEquals(
            listOf("Lcom/test/Referrer;"),
            classes.getClassesReferencingType("Lcom/test/Target;")?.map { it.classDef.type }
        )
        assertNull(classes.getClassesReferencingType("Lcom/test/Missing;"))
    }

    @Test
    fun `getClassesContainingLiteral uses instruction literals`() {
        val implementation = MutableMethodImplementation(1).apply {
            addInstruction(BuilderInstruction31i(Opcode.CONST, 0, 0x7f123456))
        }
        val method = ImmutableMethod(
            "Lcom/test/LiteralOwner;",
            "value",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null,
            null,
            implementation
        )
        val classes = PatchClasses(setOf(createClassDef("Lcom/test/LiteralOwner;", listOf(method))))

        assertEquals(
            listOf("Lcom/test/LiteralOwner;"),
            classes.getClassesContainingLiteral(0x7f123456)?.map { it.classDef.type }
        )
        assertNull(classes.getClassesContainingLiteral(0x7f654321))
    }

    @Test
    fun `classes added after index build are indexed incrementally`() {
        patchClasses.getClassesByReferenceMap()
        val implementation = MutableMethodImplementation(2).apply {
            addInstruction(BuilderInstruction31i(Opcode.CONST, 0, 123))
            addInstruction(
                BuilderInstruction21c(
                    Opcode.NEW_INSTANCE,
                    0,
                    ImmutableTypeReference("Lcom/test/AddedTarget;")
                )
            )
        }
        val method = ImmutableMethod(
            "Lcom/test/NewAfterIndex;",
            "value",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null,
            null,
            implementation
        )

        patchClasses.addClass(createClassDef("Lcom/test/NewAfterIndex;", listOf(method)))

        assertEquals(
            listOf("Lcom/test/NewAfterIndex;"),
            patchClasses.getClassesContainingLiteral(123)?.map { it.classDef.type }
        )
        assertNull(patchClasses.getClassesContainingLiteral(456))
        assertEquals(
            listOf("Lcom/test/NewAfterIndex;"),
            patchClasses.getClassesReferencingType("Lcom/test/AddedTarget;")?.map { it.classDef.type }
        )
        assertNull(patchClasses.getClassesReferencingType("Lcom/test/Missing;"))
    }

    @Test
    fun `strings of classes added after index build are found`() {
        patchClasses.getClassesFromOpcodeStringLiteral("hello")

        val lateClass = createClassDef(
            "Lcom/test/LateClass;",
            listOf(createMethodWithStrings("Lcom/test/LateClass;", "lateMethod", listOf("lateString")))
        )
        patchClasses.addClass(lateClass)

        assertEquals(
            listOf("Lcom/test/LateClass;"),
            patchClasses.getClassesFromOpcodeStringLiteral("lateString")?.map { it.classDef.type }
        )
        assertTrue(patchClasses.getAllClassesWithStrings().any { it.classDef.type == "Lcom/test/LateClass;" })
    }

    @Test
    fun `strings of replaced classes are reindexed`() {
        patchClasses.getClassesFromOpcodeStringLiteral("hello")

        val mergedClass = createClassDef(
            "Lcom/test/Class1;",
            listOf(
                createMethodWithStrings("Lcom/test/Class1;", "method1", listOf("hello", "world")),
                createMethodWithStrings("Lcom/test/Class1;", "extraMethod", listOf("brandNew"))
            )
        )
        patchClasses.addClass(mergedClass)

        assertEquals(
            "Lcom/test/Class1;",
            patchClasses.getClassesFromOpcodeStringLiteral("brandNew")?.single()?.classDef?.type
        )
        assertTrue(patchClasses.getClassesFromOpcodeStringLiteral("hello")!!.any { it.classDef === mergedClass })
        assertTrue(patchClasses.classByOrNull("Lcom/test/Class1;") === mergedClass)
    }

    @Test
    fun `instruction indexes retain mutable classes as candidates`() {
        patchClasses.getClassesByReferenceMap()
        patchClasses.classMap.getValue("Lcom/test/Class1;").getMutableClass()

        assertEquals(
            listOf("Lcom/test/Class1;"),
            patchClasses.getClassesContainingLiteral(123)?.map { it.classDef.type }
        )
        assertEquals(
            listOf("Lcom/test/Class1;"),
            patchClasses.getClassesReferencingType("Lcom/test/ChangedTarget;")?.map { it.classDef.type }
        )
    }

    @Test
    fun `reference hash collisions remain safe false positives`() {
        val indexedType = "LAa;"
        val collidingType = "LBB;"
        assertEquals(indexedType.hashCode(), collidingType.hashCode())

        val implementation = MutableMethodImplementation(1).apply {
            addInstruction(
                BuilderInstruction21c(
                    Opcode.NEW_INSTANCE,
                    0,
                    ImmutableTypeReference(indexedType)
                )
            )
        }
        val method = ImmutableMethod(
            "Lcom/test/CollisionOwner;",
            "create",
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value,
            null,
            null,
            implementation
        )
        val classes = PatchClasses(setOf(createClassDef("Lcom/test/CollisionOwner;", listOf(method))))

        assertEquals(
            listOf("Lcom/test/CollisionOwner;"),
            classes.getClassesReferencingType(collidingType)?.map { it.classDef.type }
        )
    }

    // ==================== close tests ====================

    @Test
    fun `close clears class map`() {
        assertNotNull(patchClasses.classByOrNull("Lcom/test/Class1;"))

        patchClasses.close()

        assertNull(patchClasses.classByOrNull("Lcom/test/Class1;"))
    }

    @Test
    fun `getClassesByReferenceMap clears only reference map`() {
        // First build the string map
        patchClasses.getClassesByReferenceMap()

        // Close string map
        patchClasses.closeReferenceMap()

        // Classes should still be accessible
        assertNotNull(patchClasses.classByOrNull("Lcom/test/Class1;"))
    }

    // ==================== ClassDefWrapper tests ====================

    @Test
    fun `ClassDefWrapper getMutableClass returns mutable version`() {
        val classDef = createClassDef("Lcom/test/TestClass;")
        val wrapper = PatchClasses.ClassDefWrapper(classDef)

        val mutableClass = wrapper.getMutableClass()

        assertEquals("Lcom/test/TestClass;", mutableClass.type)
    }

    @Test
    fun `ClassDefWrapper getMutableClass returns same instance on repeated calls`() {
        val classDef = createClassDef("Lcom/test/TestClass;")
        val wrapper = PatchClasses.ClassDefWrapper(classDef)

        val mutableClass1 = wrapper.getMutableClass()
        val mutableClass2 = wrapper.getMutableClass()

        assertTrue(mutableClass1 === mutableClass2)
    }

    // ==================== Dex backed index tests ====================

    private fun createMethodWithSmali(definingClass: String, methodName: String, smali: String) = ImmutableMethod.of(
        ImmutableMethod(
            definingClass,
            methodName,
            emptyList(),
            "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            MutableMethodImplementation(2)
        ).toMutable().apply { addInstructions(0, smali) }
    )

    /**
     * Writes the classes to a dex file and reads the dex backed classes, in the same order.
     */
    private fun dexBackedClasses(vararg classDefs: ClassDef): Set<ClassDef> {
        val dexPool = DexPool(Opcodes.getDefault())
        classDefs.forEach(dexPool::internClass)
        val dataStore = MemoryDataStore()
        dexPool.writeTo(dataStore)

        val classes = DexReadWrite.readDexStream(ByteArrayInputStream(dataStore.data)).classes
            .associateBy { it.type }
        return classDefs.mapTo(LinkedHashSet()) { classes.getValue(it.type) }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `instruction references are indexed`(dexBacked: Boolean) {
        val classDefs = arrayOf(
            createClassDef(
                "Lcom/test/Referrer;",
                listOf(
                    createMethodWithSmali(
                        "Lcom/test/Referrer;",
                        "references",
                        """
                            invoke-static { }, Lcom/test/MethodOwner;->calledMethod()V
                            invoke-static { v0, v1 }, Lcom/test/MethodOwner;->signature(Lcom/test/ParameterType;I)Lcom/test/ReturnType;
                            sget v0, Lcom/test/FieldOwner;->accessedField:I
                            sget-object v0, Lcom/test/FieldOwner;->objectField:Lcom/test/FieldType;
                            new-instance v0, Lcom/test/NewType;
                            const-string v0, "dexString"
                            const v0, 0x7f010203
                            return-void
                        """
                    )
                )
            ),
            createClassDef(
                "Lcom/test/Other;",
                listOf(createMethodWithSmali("Lcom/test/Other;", "other", "return-void"))
            )
        )
        val classes = PatchClasses(if (dexBacked) dexBackedClasses(*classDefs) else classDefs.toSet())

        fun List<PatchClasses.ClassDefWrapper>.types() = map { it.classDef.type }
        val referrer = listOf("Lcom/test/Referrer;")

        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/MethodOwner;").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/FieldOwner;").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/NewType;").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/ParameterType;").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/ReturnType;").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingType("Lcom/test/FieldType;").types())
        // Primitive types are in most classes and are not indexed.
        assertTrue(classes.getIndexedClassesReferencingType("I").isEmpty())
        assertTrue(classes.getIndexedClassesReferencingType("V").isEmpty())
        assertEquals(referrer, classes.getIndexedClassesReferencingMemberName("calledMethod").types())
        assertEquals(referrer, classes.getIndexedClassesReferencingMemberName("accessedField").types())
        assertEquals(referrer, classes.getIndexedClassesContainingLiteral(0x7f010203).types())
        assertEquals(referrer, classes.getClassesFromOpcodeStringLiteral("dexString")?.types())
        assertEquals(referrer, classes.getAllClassesWithStrings().types())

        assertTrue(classes.getIndexedClassesReferencingType("Lcom/test/Missing;").isEmpty())
        assertTrue(classes.getIndexedClassesReferencingMemberName("missing").isEmpty())
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `literals of every format are indexed`(dexBacked: Boolean) {
        val classDef = createClassDef(
            "Lcom/test/Literals;",
            listOf(
                createMethodWithSmali(
                    "Lcom/test/Literals;",
                    "literals",
                    """
                        const/4 v0, -0x3
                        const/16 v0, -0x1234
                        const/high16 v0, 0x7f010000
                        const v0, 0x12345678
                        const-wide/16 v0, 0x7fff
                        const-wide/32 v0, -0x12345678
                        const-wide v0, 0x123456789abcdef0L
                        const-wide/high16 v0, 0x4024000000000000L
                        add-int/lit8 v0, v1, -0x5
                        add-int/lit16 v0, v1, 0x1235
                        packed-switch v0, :packed
                        sparse-switch v0, :sparse
                        fill-array-data v0, :array
                        goto :end
                        :packed
                        .packed-switch 0x1
                            :end
                            :end
                        .end packed-switch
                        :sparse
                        .sparse-switch
                            0x10 -> :end
                            0x20 -> :end
                        .end sparse-switch
                        :array
                        .array-data 4
                            0x1
                            0x2
                            0x3
                        .end array-data
                        :end
                        const v0, 0x7f020304
                        return-void
                    """
                )
            )
        )
        val classes = PatchClasses(if (dexBacked) dexBackedClasses(classDef) else setOf(classDef))

        listOf(
            -0x3L, -0x1234L, 0x7f010000L, 0x12345678L, 0x7fffL, -0x12345678L,
            0x123456789abcdef0L, 0x4024000000000000L, -0x5L, 0x1235L,
            // Read after the payloads.
            0x7f020304L
        ).forEach { literal ->
            assertEquals(
                listOf("Lcom/test/Literals;"),
                classes.getIndexedClassesContainingLiteral(literal).map { it.classDef.type },
                "Literal $literal"
            )
        }
        assertTrue(classes.getIndexedClassesContainingLiteral(0x7f999999).isEmpty())
    }

    @Test
    fun `array payloads of width zero are indexed as dexlib2 reads them`() {
        val classDef = createClassDef(
            "Lcom/test/ZeroWidthArray;",
            listOf(
                createMethodWithSmali(
                    "Lcom/test/ZeroWidthArray;",
                    "zeroWidthArray",
                    """
                        fill-array-data v0, :array
                        goto :end
                        :array
                        .array-data 1
                        .end array-data
                        :end
                        const v0, 0x7f020304
                        return-void
                    """
                )
            )
        )
        val dexPool = DexPool(Opcodes.getDefault())
        dexPool.internClass(classDef)
        val dataStore = MemoryDataStore()
        dexPool.writeTo(dataStore)
        val bytes = dataStore.data
        val emptyPayload = byteArrayOf(0x00, 0x03, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00)
        val payloadStart = (0..bytes.size - emptyPayload.size).single { start ->
            emptyPayload.indices.all { bytes[start + it] == emptyPayload[it] }
        }
        byteArrayOf(0x00, 0x03, 0x00, 0x00, 0xde.toByte(), 0x1e, 0x26, 0xa1.toByte())
            .copyInto(bytes, payloadStart)

        val classes = PatchClasses(DexReadWrite.readDexStream(ByteArrayInputStream(bytes)).classes)

        assertEquals(
            listOf("Lcom/test/ZeroWidthArray;"),
            classes.getIndexedClassesContainingLiteral(0x7f020304).map { it.classDef.type }
        )
    }

    @Test
    fun `candidates of mutable classes are the methods that changed and can satisfy the conditions`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    listOf(
                        createMethodWithSmali("Lcom/test/A;", "a1", "const v0, 0x1234\nreturn-void"),
                        createMethodWithSmali("Lcom/test/A;", "a2", "return-void")
                    )
                )
            )
        )
        classes.getClassesByReferenceMap()
        val wrapper = classes.classMap.getValue("Lcom/test/A;")
        fun candidates(literal: Long) = classes.candidateConditionClasses(listOf(classes.literalCondition(literal))).classes

        // Reading the instructions of a mutable method does not change them.
        val mutableClass = wrapper.getMutableClass()
        val a2 = mutableClass.methods.first { it.name == "a2" }
        a2.implementation!!.instructions.toList()
        assertTrue(wrapper.changedMethods().isEmpty())

        a2.addInstructions(0, "const v0, 0x5678")
        assertEquals(listOf<Any>(a2), wrapper.changedMethods())
        assertEquals(listOf(wrapper), candidates(0x5678))
        assertEquals(listOf<Any>(a2), classes.candidateConditionClasses(listOf(classes.literalCondition(0x5678))).methodsOf(wrapper).toList())
        assertTrue(candidates(0x9999).isEmpty(), "The changed method does not have the literal")
        assertEquals(
            listOf(wrapper),
            classes.candidateClasses(listOf(classes.getIndexedClassesContainingLiteral(0x9999))).classes,
            "Lists of classes alone cannot exclude the changed method"
        )

        val added = ImmutableMethod(
            "Lcom/test/A;", "added", emptyList(), "V", AccessFlags.PUBLIC.value, null, null,
            MutableMethodImplementation(1)
        ).toMutable().apply { addInstructions(0, "const v0, 0x9999") }
        mutableClass.methods.add(added)
        assertEquals(listOf<Any>(a2, added), wrapper.changedMethods())
        assertEquals(listOf(wrapper), candidates(0x9999))

        mutableClass.methods.remove(a2)
        assertEquals(listOf<Any>(added), wrapper.changedMethods())
        assertTrue(candidates(0x5678).isEmpty())
    }

    @Test
    fun `a renamed method is found by its new name and the instructions it always had`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    listOf(createMethodWithSmali("Lcom/test/A;", "original", "const v0, 0x1234\nreturn-void"))
                )
            )
        )
        classes.getClassesByReferenceMap()
        val wrapper = classes.classMap.getValue("Lcom/test/A;")
        wrapper.getMutableClass().methods.single().apply {
            addInstructions(0, "nop")
            setName("renamed")
        }

        fun candidates(name: String) = classes.candidateConditionClasses(
            listOf(classes.literalCondition(0x1234)),
            PatchClasses.MethodDeclaration(name, "V", 0, emptyList())
        ).classes
        assertEquals(listOf(wrapper), candidates("renamed"))
        assertTrue(candidates("other").isEmpty())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8])
    fun `random changes give the same candidates as checking every changed class`(seed: Int) {
        val random = Random(seed)
        fun literalSmali() = "const v0, 0x${(0x1000 + random.nextInt(12)).toString(16)}"
        fun callSmali() = "invoke-static { }, Lcom/test/Called${random.nextInt(6)};->called${random.nextInt(6)}()V"
        fun stringSmali() = "const-string v0, \"string${random.nextInt(8)}\""
        fun randomSmali() = when (random.nextInt(3)) {
            0 -> literalSmali()
            1 -> callSmali()
            else -> stringSmali()
        }
        fun type(index: Int) = "Lcom/test/Random$index;"
        fun method(type: String, name: String) =
            createMethodWithSmali(type, name, List(random.nextInt(4)) { randomSmali() }.plus("return-void").joinToString("\n"))

        val classes = PatchClasses(
            dexBackedClasses(
                *Array(12) { index -> createClassDef(type(index), List(3) { method(type(index), "method$it") }) }
            )
        )
        fun randomClass() = classes.classMap.getValue(type(random.nextInt(12))).getMutableClass()

        fun valuesOf(classDef: ClassDef, method: Method): PatchClasses.ClassIndexValues {
            val instructions = method.implementation!!.instructions
            val references = instructions.mapNotNull { (it as? ReferenceInstruction)?.reference }
            val calls = references.filterIsInstance<MethodReference>()
            fun List<Int>.sortedArray() = toIntArray().apply { sort() }
            return PatchClasses.ClassIndexValues(
                classDef,
                references.filterIsInstance<StringReference>().map { it.string },
                calls.map { it.definingClass.hashCode() }.sortedArray(),
                calls.map { it.name.hashCode() }.sortedArray(),
                instructions.mapNotNull { (it as? WideLiteralInstruction)?.wideLiteral?.hashCode() }.sortedArray(),
                null, null, 0
            )
        }

        var matching = 0
        fun assertSameCandidates() {
            val literal = 0x1000L + random.nextInt(12)
            val type = "Lcom/test/Called${random.nextInt(6)};"
            val name = "called${random.nextInt(6)}"
            val string = "string${random.nextInt(8)}"
            val conditions = listOf(
                classes.literalCondition(literal), classes.typeCondition(type), classes.memberNameCondition(name),
                PatchClasses.IndexCondition(
                    classes.getClassesByReferenceMap()[string].orEmpty(),
                    classes.getClassesByAddedStrings()[string].orEmpty()
                ) { string in it.strings }
            ).shuffled(random).take(1 + random.nextInt(3))

            fun find(conditions: List<PatchClasses.IndexCondition>) = classes.candidateConditionClasses(conditions)
                .let { candidates -> candidates.classes.map { it.classDef.type to candidates.methodsOf(it).toList() } }
            assertEquals(
                find(conditions.map { PatchClasses.IndexCondition(it.indexedClasses, null, it.isSatisfiedBy) }),
                find(conditions)
            )

            // Whatever is found, it must have every method that has all the values.
            val names = classes.classMap.values.flatMap { wrapper -> wrapper.methods.map { it.name } }
            listOf(null, names.random(random)).forEach { methodName ->
                val candidates = classes.candidateConditionClasses(
                    conditions,
                    methodName?.let { PatchClasses.MethodDeclaration(it, "V", 0, emptyList()) }
                )
                classes.classMap.values.forEach { wrapper ->
                    wrapper.methods.filter { method ->
                        (methodName == null || method.name == methodName) &&
                            valuesOf(wrapper.classDef, method).let { values -> conditions.all { it.isSatisfiedBy(values) } }
                    }.forEach { method ->
                        matching++
                        assertTrue(wrapper in candidates, "$method")
                        assertTrue(candidates.methodsOf(wrapper).any { it === method || it == method }, "$method")
                    }
                }
            }
        }

        var added = 0
        repeat(400) {
            val mutableClass = randomClass()
            val methods = mutableClass.methods
            val method = methods.elementAtOrNull(random.nextInt(4))
            when (random.nextInt(8)) {
                0, 1 -> {
                    method?.addInstructions(0, randomSmali())
                    if (random.nextInt(4) == 0) method?.setName("renamed${added++}")
                }
                2 -> method?.replaceInstruction(0, randomSmali())
                3 -> if (method != null && method.implementation!!.instructions.size > 1) method.removeInstructions(0, 1)
                4 -> methods.add(method(mutableClass.type, "added${added++}").toMutable())
                // Moves the method with its changes to another class.
                5 -> if (method != null) {
                    methods.remove(method)
                    val newOwner = randomClass()
                    method.setDefiningClass(newOwner.type)
                    method.setName("moved${added++}")
                    newOwner.methods.add(method)
                }
                // Replaces the method with a copy of it.
                6 -> if (method != null) {
                    methods.remove(method)
                    methods.add(ImmutableMethod.of(method).toMutable().apply { setName("copied${added++}") })
                }
                else -> if (method != null) methods.remove(method)
            }
            repeat(random.nextInt(3)) { assertSameCandidates() }
        }
        repeat(50) { assertSameCandidates() }
        assertTrue(matching > 100, "$matching")
    }

    @Test
    fun `candidates follow every change of several changed methods of a class`() {
        val names = listOf("a1", "a2", "a3")
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    names.map { createMethodWithSmali("Lcom/test/A;", it, "return-void") }
                ),
                createClassDef("Lcom/test/B;", listOf(createMethodWithSmali("Lcom/test/B;", "b", "const v0, 0x1111\nreturn-void")))
            )
        )
        classes.getClassesByReferenceMap()
        val wrapper = classes.classMap.getValue("Lcom/test/A;")
        fun isCandidate(vararg literals: Long) = wrapper in classes.candidateConditionClasses(
            literals.map(classes::literalCondition)
        )

        val methods = names.map { name -> wrapper.getMutableClass().methods.first { it.name == name } }
        methods.forEachIndexed { index, method ->
            method.addInstructions(0, "const v0, 0x${index + 1}111\nconst-string v0, \"string $index\"\nsget-object v0, Lcom/test/T$index;->f$index:Lcom/test/F$index;")
        }
        // The values of all methods count, in any order.
        assertTrue(isCandidate(0x1111) && isCandidate(0x2111) && isCandidate(0x3111) && isCandidate(0x3111, 0x1111, 0x2111))
        val values = wrapper.changedMethodsIndexValues()
        assertEquals(listOf("string 0", "string 1", "string 2"), values.strings.sorted())
        (0..2).forEach { index ->
            assertTrue(values.hasType("Lcom/test/T$index;") && values.hasType("Lcom/test/F$index;") && values.hasMemberName("f$index"))
        }

        // Only one method changes, and what it had before no longer counts.
        methods[1].replaceInstruction(0, "const v0, 0x4111")
        assertFalse(isCandidate(0x2111))
        assertTrue(isCandidate(0x1111, 0x4111, 0x3111))

        methods[0].removeInstructions(0, 1)
        assertFalse(isCandidate(0x1111))
        assertTrue(isCandidate(0x4111, 0x3111))

        methods[2].addInstructions(0, "const v0, 0x5111")
        assertTrue(isCandidate(0x5111, 0x4111, 0x3111))
        assertEquals(listOf("string 0", "string 1", "string 2"), wrapper.changedMethodsIndexValues().strings.sorted())
    }

    @Test
    fun `classes that are mutable when indexed have the methods that changed after`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    listOf(createMethodWithSmali("Lcom/test/A;", "a", "const v0, 0x1234\nreturn-void"))
                )
            )
        )
        val wrapper = classes.classMap.getValue("Lcom/test/A;")
        val method = wrapper.getMutableClass().methods.single()
        method.addInstructions(0, "const v0, 0x5678")
        classes.getClassesByReferenceMap()

        assertTrue(wrapper.changedMethods().isEmpty(), "The indexes have the changes made before")
        assertEquals(listOf(wrapper), classes.getClassesContainingLiteral(0x5678))

        method.addInstructions(0, "const v0, 0x9abc")
        assertEquals(listOf<Any>(method), wrapper.changedMethods())
        assertEquals(listOf(wrapper), classes.getClassesContainingLiteral(0x9abc))
    }

    @Test
    fun `candidates of mutable dex backed classes are only the changed methods`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    listOf(createMethodWithSmali("Lcom/test/A;", "a", "const v0, 0x1234\nreturn-void"))
                ),
                createClassDef(
                    "Lcom/test/B;",
                    listOf(
                        createMethodWithSmali("Lcom/test/B;", "b1", "return-void"),
                        createMethodWithSmali("Lcom/test/B;", "b2", "return-void")
                    )
                ),
                createClassDef(
                    "Lcom/test/C;",
                    listOf(createMethodWithSmali("Lcom/test/C;", "c", "const v0, 0x1234\nreturn-void"))
                )
            )
        )
        fun candidates() = classes.candidateClasses(listOf(classes.getIndexedClassesContainingLiteral(0x1234)))
        classes.getClassesByReferenceMap()
        val wrapperB = classes.classMap.getValue("Lcom/test/B;")

        // Mutable methods that are not changed cannot have the literal.
        val mutableB = wrapperB.getMutableClass()
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/C;"), candidates().classes.map { it.classDef.type })
        assertEquals(2, mutableB.methods.size)
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/C;"), candidates().classes.map { it.classDef.type })
        assertTrue(mutableB.methods.none { it.isImplementationCreated })

        val changedMethod = mutableB.methods.first { it.name == "b2" }
        changedMethod.addInstructions(0, "const v0, 0x1234")

        val candidates = candidates()
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/B;", "Lcom/test/C;"), candidates.classes.map { it.classDef.type })
        assertEquals(listOf<Any>(changedMethod), candidates.methodsOf(wrapperB).toList())

        val wrapperA = classes.classMap.getValue("Lcom/test/A;")
        assertEquals(wrapperA.methods.toList(), candidates.methodsOf(wrapperA).toList())
    }

    @Test
    fun `methods added to mutable dex backed classes are changed methods`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/A;",
                    listOf(createMethodWithSmali("Lcom/test/A;", "a", "return-void"))
                )
            )
        )
        classes.getClassesByReferenceMap()

        val wrapper = classes.classMap.getValue("Lcom/test/A;")
        val addedMethod = ImmutableMethod(
            "Lcom/test/A;", "added", emptyList(), "V", AccessFlags.PUBLIC.value, null, null, null
        ).toMutable()
        wrapper.getMutableClass().methods.add(addedMethod)

        assertEquals(listOf<Any>(addedMethod), wrapper.changedMethods())
        assertFalse(addedMethod.isImplementationCreated)
    }

    @Test
    fun `HashIndex properly handles single items, collisions and table growth`() {
        val classDefs = (0 until 300).map { i ->
            val literal1 = 0x10000L + i
            val literal2 = 0x20000L + i
            createClassDef(
                "Lcom/test/Class$i;",
                listOf(
                    createMethodWithSmali(
                        "Lcom/test/Class$i;",
                        "m",
                        "const v0, $literal1\nconst v1, $literal2\nconst v2, 0x9999\nreturn-void"
                    )
                )
            )
        }
        val classes = PatchClasses(dexBackedClasses(*classDefs.toTypedArray()))
        classes.getClassesByReferenceMap()

        // Test unique literals (single-item buckets) after table growth
        for (i in 0 until 300) {
            for (literal in listOf(0x10000L + i, 0x20000L + i)) {
                val found = classes.getClassesContainingLiteral(literal)
                assertNotNull(found)
                assertEquals(1, found.size)
                assertEquals("Lcom/test/Class$i;", found.single().classDef.type)
            }
        }

        // Test shared literal across all 300 classes (collided bucket)
        val sharedFound = classes.getClassesContainingLiteral(0x9999L)
        assertNotNull(sharedFound)
        assertEquals(300, sharedFound.size)
    }

    @Test
    fun `instruction indexes are built lazily on first lookup`() {
        val classes = PatchClasses(
            dexBackedClasses(
                createClassDef(
                    "Lcom/test/LazyClass;",
                    listOf(createMethodWithStrings("Lcom/test/LazyClass;", "m", listOf("lazyString")))
                )
            )
        )

        assertEquals(0L, classes.indexBuildNanos)
        classes.addClass(createClassDef("Lcom/test/AddedBeforeIndex;"))
        assertEquals(0L, classes.indexBuildNanos)

        val found = classes.getClassesFromOpcodeStringLiteral("lazyString")
        assertNotNull(found)
        assertEquals(1, found.size)
        assertTrue(classes.indexBuildNanos > 0L)
    }

    @Test
    fun `empty string literals are properly indexed and retrievable`() {
        val classWithEmpty = createClassDef(
            "Lcom/test/ClassWithEmptyString;",
            listOf(createMethodWithStrings("Lcom/test/ClassWithEmptyString;", "methodEmpty", listOf("")))
        )
        val classWithOther = createClassDef(
            "Lcom/test/ClassWithOther;",
            listOf(createMethodWithStrings("Lcom/test/ClassWithOther;", "methodOther", listOf("nonEmpty")))
        )
        val classes = PatchClasses(setOf(classWithEmpty, classWithOther))

        val emptyStringClasses = classes.getClassesFromOpcodeStringLiteral("")
        assertNotNull(emptyStringClasses)
        assertEquals(1, emptyStringClasses.size)
        assertEquals("Lcom/test/ClassWithEmptyString;", emptyStringClasses.single().classDef.type)

        val stringMap = classes.getClassesByReferenceMap()
        assertTrue(stringMap.containsKey(""))
        assertEquals(listOf("Lcom/test/ClassWithEmptyString;"), stringMap[""]!!.map { it.classDef.type })

        val classesWithStrings = classes.getAllClassesWithStrings()
        assertTrue(classesWithStrings.any { it.classDef.type == "Lcom/test/ClassWithEmptyString;" })
    }

    private fun declaringMethod(type: String, name: String, returnType: String, vararg parameters: String) =
        ImmutableMethod(
            type, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType,
            AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value, null, null, null
        )

    private fun declaringClasses() = arrayOf(
        createClassDef("Lcom/test/A;", listOf(declaringMethod("Lcom/test/A;", "a", "V"))),
        createClassDef(
            "Lcom/test/B;",
            listOf(
                declaringMethod("Lcom/test/B;", "b", "Z", "I", "Lcom/test/Parameter;"),
                declaringMethod("Lcom/test/B;", "other", "V", "I")
            )
        ),
        createClassDef("Lcom/test/C;", listOf(declaringMethod("Lcom/test/C;", "b", "Lcom/test/R;", "I", "J"))),
        createClassDef("Lcom/test/Empty;")
    )

    private fun PatchClasses.typesDeclaring(
        name: String? = null,
        returnType: String? = null,
        parameterCount: Int? = null,
        vararg parameterTypes: String
    ): List<String>? {
        val declaration = PatchClasses.MethodDeclaration(name, returnType, parameterCount, parameterTypes.toList())
        val declaring = classesDeclaring(declaration) ?: return null
        classMap.values.forEach { wrapper ->
            assertEquals(wrapper in declaring, canDeclare(wrapper, declaration), wrapper.classDef.type)
        }
        return declaring.map { it.classDef.type }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `classes are found by the methods they declare`(dexBacked: Boolean) {
        val classDefs = declaringClasses()
        val classes = PatchClasses(if (dexBacked) dexBackedClasses(*classDefs) else classDefs.toSet())
        assertNull(classes.typesDeclaring(name = "a"), "The indexes are not built")
        classes.getClassesByReferenceMap()

        assertNull(classes.typesDeclaring(), "Every method can be one that declares nothing")
        assertEquals(listOf("Lcom/test/A;"), classes.typesDeclaring(name = "a"))
        assertEquals(listOf("Lcom/test/B;", "Lcom/test/C;"), classes.typesDeclaring(name = "b"))
        assertEquals(listOf("Lcom/test/C;"), classes.typesDeclaring(name = "b", returnType = "Lcom/test/R;"))
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/B;"), classes.typesDeclaring(returnType = "V"))
        assertEquals(listOf("Lcom/test/A;"), classes.typesDeclaring(parameterCount = 0))
        assertEquals(listOf("Lcom/test/B;", "Lcom/test/C;"), classes.typesDeclaring(parameterCount = 2))
        assertEquals(
            listOf("Lcom/test/B;"),
            classes.typesDeclaring(parameterCount = 2, parameterTypes = arrayOf("Lcom/test/Parameter;"))
        )
        assertEquals(
            listOf("Lcom/test/C;"),
            classes.typesDeclaring(parameterCount = 2, parameterTypes = arrayOf("I", "J"))
        )
        // The name is of a method, and the return type of another.
        assertEquals(emptyList(), classes.typesDeclaring(name = "other", returnType = "Z"))
        assertEquals(emptyList(), classes.typesDeclaring(name = "missing"))
    }

    @Test
    fun `mutable and added classes can declare any method`() {
        val classes = PatchClasses(dexBackedClasses(*declaringClasses()))
        classes.getClassesByReferenceMap()

        classes.mutableClassBy("Lcom/test/B;")
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/B;"), classes.typesDeclaring(name = "a"))
        assertEquals(listOf("Lcom/test/B;", "Lcom/test/C;"), classes.typesDeclaring(name = "b"))

        classes.addClass(createClassDef("Lcom/test/Added;", listOf(declaringMethod("Lcom/test/Added;", "added", "V"))))
        assertEquals(listOf("Lcom/test/B;", "Lcom/test/Added;"), classes.typesDeclaring(name = "added"))

        // A replaced class keeps its position, and what it declared no longer counts.
        classes.addClass(createClassDef("Lcom/test/A;", listOf(declaringMethod("Lcom/test/A;", "replaced", "V"))))
        assertEquals(listOf("Lcom/test/B;"), classes.typesDeclaring(name = "a"))
        assertEquals(listOf("Lcom/test/A;", "Lcom/test/B;"), classes.typesDeclaring(name = "replaced"))
    }

    private fun literalClasses(count: Int) = dexBackedClasses(
        *Array(count) { i ->
            createClassDef(
                "Lcom/test/Class$i;",
                listOf(createMethodWithSmali("Lcom/test/Class$i;", "m", "const v0, ${0x10000 + i}\nconst v0, 0x9999\nreturn-void"))
            )
        }
    )

    @Test
    fun `indexes built in the background have the classes that changed meanwhile`() {
        val classes = PatchClasses(literalClasses(300))
        classes.startBuildingIndexes()
        assertEquals(0L, classes.indexBuildNanos, "Nothing waited for the indexes")

        // Changed, replaced and added before anything waits for the indexes.
        val mutableClass = classes.mutableClassBy("Lcom/test/Class1;")
        mutableClass.methods.single().addInstructions(0, "const v0, 0x5678")
        classes.addClass(
            createClassDef(
                "Lcom/test/Class2;",
                listOf(createMethodWithSmali("Lcom/test/Class2;", "m", "const v0, 0x5678\nreturn-void"))
            )
        )
        val (added) = dexBackedClasses(
            createClassDef(
                "Lcom/test/Added;",
                listOf(createMethodWithSmali("Lcom/test/Added;", "m", "const v0, 0x5678\nreturn-void"))
            )
        ).toList()
        classes.addClass(added)

        fun typesWith(literal: Long) = classes.getClassesContainingLiteral(literal)?.map { it.classDef.type }
        assertEquals(listOf("Lcom/test/Class1;", "Lcom/test/Class2;", "Lcom/test/Added;"), typesWith(0x5678))
        // Without the changed class, which the list of classes alone cannot exclude.
        fun otherTypesWith(literal: Long) = typesWith(literal).orEmpty() - "Lcom/test/Class1;"
        assertEquals(emptyList(), otherTypesWith(0x10002), "The class was replaced")
        for (i in 3 until 300) assertEquals(listOf("Lcom/test/Class$i;"), otherTypesWith(0x10000L + i))
        assertEquals(299, typesWith(0x9999)?.size)
        assertTrue(classes.indexBuildNanos > 0L)

        // Classes added once the indexes are built are indexed as before.
        classes.addClass(
            createClassDef(
                "Lcom/test/Later;",
                listOf(createMethodWithSmali("Lcom/test/Later;", "m", "const v0, 0x9999\nreturn-void"))
            )
        )
        assertEquals(300, typesWith(0x9999)?.size)
    }

    @Test
    fun `indexes are built when needed after building them in the background was canceled`() {
        val classes = PatchClasses(literalClasses(300))
        classes.startBuildingIndexes()
        classes.cancelBuildingIndexes()
        classes.cancelBuildingIndexes()

        assertEquals(1, classes.getClassesContainingLiteral(0x10005)?.size)
        assertEquals(300, classes.getClassesContainingLiteral(0x9999)?.size)
    }

    @Test
    fun `indexes are built on one thread while there is other work`() {
        val threads = ConcurrentHashMap.newKeySet<Thread>()
        class RecordedClass(private val classDef: ClassDef) : ClassDef by classDef {
            override fun getMethods() = classDef.methods.also { threads += Thread.currentThread() }
        }

        val otherWork = CompletableFuture<Unit>()
        fun startBuilding(onBuilt: () -> Unit = {}) = PatchClasses(
            literalClasses(1000).mapTo(LinkedHashSet()) { RecordedClass(it) },
            { _, done, total -> if (done == total) onBuilt() }
        ).also { it.startBuildingIndexes(otherWork) }

        val built = CompletableFuture<Unit>()
        val classes = startBuilding { built.complete(Unit) }
        built.get(30, TimeUnit.SECONDS)
        assertEquals(1, threads.size)
        assertEquals(1000, classes.getClassesContainingLiteral(0x9999)?.size)

        // The indexes can be needed or canceled, or the other work can end, before they are built.
        assertEquals(1000, startBuilding().getClassesContainingLiteral(0x9999)?.size)
        val canceled = startBuilding()
        canceled.cancelBuildingIndexes()
        val waiting = startBuilding()
        otherWork.complete(Unit)
        listOf(canceled, waiting).forEach { assertEquals(1000, it.getClassesContainingLiteral(0x9999)?.size) }
    }

    @Test
    fun `closing ends building the indexes in the background`() {
        val classes = PatchClasses(literalClasses(300))
        classes.startBuildingIndexes()
        classes.close()

        assertTrue(classes.classMap.isEmpty())
        assertTrue(classes.getClassesByReferenceMap().isEmpty())
    }
}
