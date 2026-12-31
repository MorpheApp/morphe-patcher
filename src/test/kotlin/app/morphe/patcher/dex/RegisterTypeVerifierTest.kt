/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.smali.SmaliTestUtils
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

internal class RegisterTypeVerifierTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val appClasses = listOf(
        """
            .class public interface abstract Liface;
            .super Ljava/lang/Object;
            .method public abstract call()V
            .end method
        """,
        """
            .class public Lparent;
            .super Ljava/lang/Object;
            .field public value:I
            .field public name:Ljava/lang/String;
        """,
        """
            .class public Lchild;
            .super Lparent;
            .implements Liface;
            .field public time:J
        """,
        """
            .class public Lother;
            .super Ljava/lang/Object;
        """,
        """
            .class public Lorphan;
            .super Lmissing;
        """
    ).map(::compile)

    // region Problems

    @Test
    fun `an object of the wrong class is reported`() {
        assertProblem(
            "iget Lparent;->value:I at instruction 0 needs Lparent; in v1, which holds Lother;.",
            "Lother;", "iget v0, p0, Lparent;->value:I"
        )
        assertProblem(
            "iput Lparent;->value:I at instruction 1 needs Lparent; in v1, which holds Ljava/lang/Object;.",
            "Ljava/lang/Object;", "const/4 v0, 1\niput v0, p0, Lparent;->value:I"
        )
        assertProblem(
            "invoke-virtual Lchild;->run()V at instruction 0 needs Lchild; in v1, which holds Lother;.",
            "Lother;", "invoke-virtual { p0 }, Lchild;->run()V"
        )
        assertProblem(
            "needs Lparent; in v2, which holds Ljava/lang/String;.",
            "Lchild;Ljava/lang/String;", "invoke-static { p0, p1 }, Lother;->use(Lparent;Lparent;)V"
        )
        assertProblem("needs Lparent; in v1, which holds Lother;.", "Lother;", "return-object p0", returnType = "Lparent;")
        assertProblem("needs Ljava/lang/Throwable; in v1, which holds Lother;.", "Lother;", "throw p0")
    }

    @Test
    fun `the classes of Android are known`() {
        assertProblem(
            "needs Ljava/lang/Number; in v1, which holds Ljava/lang/String;.",
            "Ljava/lang/String;", "invoke-virtual { p0 }, Ljava/lang/Number;->intValue()I"
        )
        assertValid("Ljava/lang/Integer;", "invoke-virtual { p0 }, Ljava/lang/Number;->intValue()I")
        assertValid("Ljava/lang/IllegalStateException;", "throw p0")
    }

    @Test
    fun `values of the wrong kind are reported`() {
        assertProblem("needs int in v1, which holds Lother;.", "Lother;", "add-int/lit8 v0, p0, 1")
        assertProblem("needs int in v1, which holds float.", "F", "invoke-static { p0 }, Lother;->use(I)V")
        assertProblem("needs float in v1, which holds int.", "I", "invoke-static { p0 }, Lother;->use(F)V")
        assertProblem(
            "needs int in v1, which holds the first half of a long.", "J", "invoke-static { p0 }, Lother;->use(I)V"
        )
        assertProblem("needs Lparent; in v1, which holds int.", "I", "invoke-static { p0 }, Lother;->use(Lparent;)V")
        // Only 0 is also null.
        assertProblem(
            "needs Lparent; in v0, which holds a number constant.",
            "", "const/4 v0, 1\ninvoke-static { v0 }, Lother;->use(Lparent;)V"
        )
        assertProblem("needs two ints or two objects in v1 and v2, which hold int and Lother;.", "ILother;", "if-eq p0, p1, :end\n:end\nnop")
    }

    @Test
    fun `wide values that are not a pair are reported`() {
        assertProblem(
            "needs a long in v0 and v1, which hold int and the first half of a long.",
            "JI", "const/4 v0, 0\nadd-int v0, v0, v0\ninvoke-static { v0, v1 }, Lother;->use(J)V"
        )
        // Writing a register of the pair breaks the other half.
        assertProblem(
            "needs a long in v1 and v2, which hold the first half of a long and 0 or null.",
            "J", "const/4 p1, 0\ninvoke-static { p0, p1 }, Lother;->use(J)V"
        )
        assertProblem(
            "needs a double in v1 and v2, which hold the first half of a long and the second half of a long.",
            "J", "invoke-static { p0, p1 }, Lother;->use(D)V"
        )
        assertProblem(
            "needs a pair of registers for a long, but passes v1 and v3",
            "JI", "invoke-static { p0, p2 }, Lother;->use(J)V"
        )
    }

    @Test
    fun `a result that does not exist or is of another kind is reported`() {
        assertProblem(
            "move-result-object at instruction 1 follows invoke-static Lother;->nothing()V, whose result is V.",
            "", "invoke-static { }, Lother;->nothing()V\nmove-result-object v0"
        )
        assertProblem(
            "move-result at instruction 1 follows invoke-static Lother;->time()J, whose result is J.",
            "", "invoke-static { }, Lother;->time()J\nmove-result v0"
        )
        assertProblem(
            "move-result at instruction 2 follows const/4, which has no result.",
            "", "invoke-static { }, Lother;->count()I\nconst/4 v0, 0\nmove-result v0"
        )
    }

    @Test
    fun `a register that is not set on every path is reported`() {
        assertProblem(
            "needs int in v0, which holds nothing.",
            "I", "if-eqz p0, :end\nconst/4 v0, 1\n:end\nadd-int/lit8 v0, v0, 1"
        )
        assertProblem(
            "needs Ljava/lang/String; in v0, which holds values of different types.",
            "I",
            """
                const-string v0, "text"
                if-eqz p0, :end
                const/4 v0, 1
                :end
                invoke-static { v0 }, Lother;->use(Ljava/lang/String;)V
            """
        )
    }

    @Test
    fun `an exception handler has the registers from before the instruction that failed`() {
        assertProblem(
            "needs Ljava/lang/String; in v0, which holds nothing.",
            "I",
            """
                :start
                invoke-static { }, Lother;->text()Ljava/lang/String;
                move-result-object v0
                :end
                .catch Ljava/lang/Exception; { :start .. :end } :handler
                return-void
                :handler
                move-exception v1
                invoke-static { v0 }, Lother;->use(Ljava/lang/String;)V
            """
        )
    }

    @Test
    fun `an object of which the constructor was not called is reported`() {
        assertProblem(
            "needs Lparent; in v0, which holds Lparent; before its constructor is called.",
            "", "new-instance v0, Lparent;\ninvoke-static { v0 }, Lother;->use(Lparent;)V"
        )
        assertProblem(
            "needs a Lparent; whose constructor was not called yet in v1, which holds Lparent;.",
            "Lparent;", "invoke-direct { p0 }, Lparent;-><init>()V"
        )
        assertProblem(
            "The constructor returns at instruction 0 without calling another constructor.",
            method(".method public constructor <init>()V", "return-void")
        )
    }

    @Test
    fun `an array of other elements is reported`() {
        assertProblem("needs an array in v1, which holds Lother;.", "Lother;", "array-length v0, p0")
        assertProblem(
            "needs an array that aget-byte can access in v1, which holds [I.", "[I", "const/4 v0, 0\naget-byte v0, p0, v0"
        )
        assertProblem(
            "needs [Lparent; in v1, which holds [Ljava/lang/Object;.",
            "[Ljava/lang/Object;", "invoke-static { p0 }, Lother;->use([Lparent;)V"
        )
    }

    @Test
    fun `an instruction for another type is reported`() {
        assertProblem(
            "return-object at instruction 0 is used in a method that returns I.", "Lother;", "return-object p0", returnType = "I"
        )
        assertProblem(
            "iget-object Lparent;->value:I at instruction 0 accesses a field of a type it is not for.",
            "Lparent;", "iget-object v0, p0, Lparent;->value:I"
        )
    }

    @Test
    fun `code that runs past its end is reported`() {
        assertProblem(
            "The code runs past instruction 0, which is the last one.",
            method(".method public static run()V", "nop")
        )
    }

    @Test
    fun `a wrong value is reported only where it is first used`() {
        val problems = findProblems(
            "Lother;",
            """
                iget v0, p0, Lparent;->value:I
                iget v0, p0, Lparent;->value:I
                invoke-static { v0 }, Lother;->use(F)V
            """
        )

        assertEquals(2, problems.size, problems.toString())
        assertContains(problems[0], "at instruction 0 needs Lparent;")
        assertContains(problems[1], "at instruction 2 needs float in v0, which holds int.")
    }

    // endregion

    // region Valid code

    @Test
    fun `inherited members are valid`() {
        assertValid(
            "Lchild;",
            """
                iget v0, p0, Lparent;->value:I
                iget v0, p0, Lchild;->value:I
                invoke-static { p0 }, Lother;->use(Lparent;)V
                invoke-virtual { p0 }, Lchild;->hashCode()I
            """
        )
        // The object only has to be of the class that declares the member.
        assertValid("Lparent;", "iget v0, p0, Lchild;->value:I")
        assertValid("Lother;", "invoke-virtual { p0 }, Lparent;->hashCode()I")
    }

    @Test
    fun `any object can be used as an interface`() {
        assertValid(
            "Lother;",
            """
                invoke-interface { p0 }, Liface;->call()V
                invoke-static { p0 }, Lother;->use(Liface;)V
                invoke-static { p0 }, Lother;->use(Ljava/lang/Runnable;)V
            """
        )
    }

    @Test
    fun `constants can be used as more than one type`() {
        assertValid(
            "I",
            """
                const/4 v0, 0
                invoke-static { v0 }, Lother;->use(Lparent;)V
                invoke-static { v0 }, Lother;->use(F)V
                invoke-static { v0 }, Lother;->use(I)V
                iget v0, v0, Lparent;->value:I
                const v0, 0x3f800000
                invoke-static { v0 }, Lother;->use(F)V
                invoke-static { v0 }, Lother;->use(I)V
                const-wide/16 v0, 1
                invoke-static { v0, v1 }, Lother;->use(J)V
                invoke-static { v0, v1 }, Lother;->use(D)V
            """
        )
    }

    @Test
    fun `values of several paths can be used as what they have in common`() {
        fun choose(use: String) = """
            if-eqz p0, :else
            move-object v0, p1
            goto :end
            :else
            move-object v0, p2
            :end
            $use
        """

        val useAsParent = "iget v0, v0, Lparent;->value:I"
        assertValid("ILchild;Lparent;", choose(useAsParent))
        assertValid("I[Lchild;[Lparent;", choose("invoke-static { v0 }, Lother;->use([Lparent;)V"))
        assertProblem("which holds Ljava/lang/Object;.", "ILchild;Lother;", choose(useAsParent))
    }

    @Test
    fun `a constructor is valid if every path calls another constructor`() {
        assertValid(
            method(
                ".method public constructor <init>(I)V",
                """
                    iput p1, p0, Lcaller;->own:I
                    if-eqz p1, :else
                    invoke-direct { p0 }, Ljava/lang/Object;-><init>()V
                    goto :end
                    :else
                    invoke-direct { p0, p1 }, Lcaller;-><init>(I)V
                    :end
                    invoke-virtual { p0 }, Lcaller;->hashCode()I
                    return-void
                """
            )
        )
        // Every register with the new object can be used after its constructor was called.
        assertValid(
            "I",
            """
                new-instance v0, Lparent;
                move-object v1, v0
                invoke-direct { v0 }, Lparent;-><init>()V
                invoke-static { v0, v1 }, Lother;->use(Lparent;Lparent;)V
            """
        )
    }

    @Test
    fun `an instance-of tells the type where its condition is met`() {
        assertValid(
            "Ljava/lang/Object;",
            "instance-of v0, p0, Lparent;\nif-eqz v0, :end\niget v0, p0, Lparent;->value:I\n:end\nnop"
        )
        assertProblem(
            "needs Lparent; in v1, which holds Ljava/lang/Object;.",
            "Ljava/lang/Object;",
            "instance-of v0, p0, Lparent;\nif-nez v0, :end\niget v0, p0, Lparent;->value:I\n:end\nnop"
        )
    }

    @Test
    fun `code with classes that are not known is valid`() {
        assertValid(
            "Lmissing;Lorphan;",
            """
                iget v0, p0, Lparent;->value:I
                invoke-static { p0 }, Lother;->use(Lparent;)V
                invoke-static { p1 }, Lother;->use(Lparent;)V
                invoke-virtual { p1 }, Lunknown;->run()V
                throw p1
            """
        )
    }

    @Test
    fun `code that never runs is not checked`() {
        assertValid("Lother;", "return-void\niget v0, p0, Lparent;->value:I")
        // Android uses its own class instead.
        assertEquals(
            emptyList(),
            findProblems(
                compile(
                    """
                        .class public Ljava/lang/Number;
                        .super Ljava/lang/Object;
                        .method public static run()V
                            .registers 1
                            add-int/lit8 v0, v0, 1
                            return-void
                        .end method
                    """
                )
            )
        )
    }

    // endregion

    @Test
    fun `the newest platform is used`() {
        listOf("android-9", "android-36", "android-37.0", "android-37.1", "android-36-ext19", "android-Preview").forEach { name ->
            temporaryDirectory.resolve("sdk/platforms/$name").apply { mkdirs() }.resolve("android.jar").createNewFile()
        }
        // Its download was not completed.
        temporaryDirectory.resolve("sdk/platforms/android-38").mkdirs()

        val androidJar = PlatformClasses.newestAndroidJar(temporaryDirectory.resolve("sdk"))

        assertEquals("android-37.1", androidJar?.parentFile?.name)
        assertEquals(null, PlatformClasses.newestAndroidJar(temporaryDirectory.resolve("other")))
    }

    private fun assertValid(parameters: String, code: String) = assertValid(staticMethod(parameters, code))

    private fun assertValid(method: String) = assertEquals(emptyList(), findProblems(callerWith(method)))

    private fun assertProblem(description: String, parameters: String, code: String, returnType: String = "V") =
        assertProblem(description, staticMethod(parameters, code, returnType))

    private fun assertProblem(description: String, method: String) {
        val problem = findProblems(callerWith(method)).single()
        assertContains(problem, description)
    }

    private fun findProblems(parameters: String, code: String) = findProblems(callerWith(staticMethod(parameters, code)))

    private fun findProblems(classDef: ClassDef): List<String> {
        val classes = (appClasses + classDef).associateBy { it.type }
        return PlatformClasses(androidJar).use { platformClasses ->
            val verifier = RegisterTypeVerifier(ClassHierarchy(classes, platformClasses))
            classDef.methods.flatMap(verifier::findProblems).map { it.description }
        }
    }

    /** A platform with a few of the classes that the JVM has as well, and everything they extend and implement. */
    private val androidJar by lazy {
        fun supertypesOf(type: Class<*>): List<Class<*>> =
            listOf(type) + (listOfNotNull(type.superclass) + type.interfaces).flatMap(::supertypesOf)

        temporaryDirectory.resolve("android.jar").also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                listOf(String::class.java, Int::class.javaObjectType, Runnable::class.java, IllegalStateException::class.java)
                    .flatMap(::supertypesOf).distinct().forEach { type ->
                        val name = type.name.replace('.', '/') + ".class"
                        zip.putNextEntry(ZipEntry(name))
                        ClassLoader.getSystemResourceAsStream(name)!!.use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
        }
    }

    /** A method with v0 and then its parameters, which returns after [code] if it has nothing to return. */
    private fun staticMethod(parameters: String, code: String, returnType: String = "V") =
        method(".method public static run($parameters)$returnType", if (returnType == "V") "$code\nreturn-void" else code)

    private fun method(declaration: String, code: String) = "$declaration\n    .locals 1\n    $code\n.end method"

    private fun callerWith(method: String) = compile(
        """
            .class public Lcaller;
            .super Ljava/lang/Object;
            .field public own:I

            $method
        """
    )

    private fun compile(smali: String): ClassDef = SmaliTestUtils.compileSmali(smali.trimIndent())
}
