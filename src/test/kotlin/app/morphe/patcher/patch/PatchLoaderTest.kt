@file:Suppress("unused")

package app.morphe.patcher.patch

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.reflect.KFunction
import kotlin.reflect.full.companionObject
import kotlin.reflect.full.declaredFunctions
import kotlin.reflect.jvm.isAccessible
import kotlin.reflect.jvm.javaField
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// region Test patches.

// Not loaded, because it's unnamed.
val publicUnnamedPatch = bytecodePatch(default = true) {
}

// Not loaded, because it's private, but remembers the bundle of the patch that depends on it.
private val privateUnnamedDependency = bytecodePatch {
}

// Loaded, because it's named.
val publicPatch = bytecodePatch("Public") {
    dependsOn(privateUnnamedDependency)
}

// Loaded, because it's named.
val publicDeclaredPatch = patch("Public declared") {
}

// Not loaded, because it's private.
private val privateUnnamedPatch = bytecodePatch(default = true) {
}

// Not loaded, because it's private.
private val privatePatch = bytecodePatch("Private") {
}

// Not loaded, because it's unnamed.
fun publicUnnamedPatchFunction() = publicUnnamedPatch

// Loaded, because it's named.
fun publicNamedPatchFunction() = bytecodePatch("Public") { }

// Not loaded, because it's parameterized.
fun parameterizedFunction(@Suppress("UNUSED_PARAMETER") param: Any) = publicNamedPatchFunction()

// Not loaded, because it's private.
private fun privateUnnamedPatchFunction() = privateUnnamedPatch

// Not loaded, because it's private.
private fun privateNamedPatchFunction() = privatePatch

// endregion

internal object PatchLoaderTest {
    private const val LOAD_PATCHES_FUNCTION_NAME = "loadPatches"
    private val TEST_PATCHES_CLASS = ::publicPatch.javaField!!.declaringClass.name
    private val TEST_PATCHES_CLASS_LOADER = ::publicPatch.javaClass.classLoader

    /**
     * Calls the private PatchLoader.Companion.loadPatches function with the test patches.
     *
     * @param classLoader The class loader to load the classes with.
     * @param getBinaryClassNames The classes to search if the patches file has no patch class index.
     */
    private fun loadPatches(
        patchesFile: File,
        classLoader: ClassLoader = TEST_PATCHES_CLASS_LOADER,
        getBinaryClassNames: (File) -> Collection<String> = { setOf(TEST_PATCHES_CLASS) }
    ): Set<Patch> {
        // Get instance of private PatchLoader.Companion class.
        val patchLoaderCompanionObject = getPrivateFieldByType(
            PatchLoader::class.java,
            PatchLoader::class.companionObject!!.javaObjectType
        )

        // Get private PatchLoader.Companion.loadPatches function from PatchLoader.Companion.
        @Suppress("UNCHECKED_CAST")
        val loadPatchesFunction = getPrivateFunctionByName(
            patchLoaderCompanionObject,
            LOAD_PATCHES_FUNCTION_NAME
        ) as KFunction<Map<File, Set<Patch>>>

        // Call private PatchLoader.Companion.loadPatches function.
        return loadPatchesFunction.call(
            patchLoaderCompanionObject,
            classLoader,
            setOf(patchesFile),
            getBinaryClassNames
        ).values.first()
    }

    @Test
    fun `loads patches correctly`() {
        val patches = loadPatches(File("patchesFile"))

        assertEquals(
            3,
            patches.size,
            "Expected 3 patches to be loaded, " +
                "because there's only three named patches declared as public static fields " +
                "or returned by public static and non-parametrized methods."
        )
    }

    @Test
    fun `unnamed patches go by the property that holds them`() {
        loadPatches(File("patchesFile"))

        assertEquals("Public", publicPatch.toString())
        assertEquals("PatchLoaderTest.publicUnnamedPatch", publicUnnamedPatch.toString())
        assertEquals("PatchLoaderTest.privateUnnamedDependency", privateUnnamedDependency.toString())
    }

    @Test
    fun `loaded patches remember the bundle they were loaded from`(@TempDir tempDir: File) {
        val patchesFile = tempDir.resolve("patches.mpp")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Name", "Test patches")
            mainAttributes.putValue("Version", "2.3.4")
            mainAttributes.putValue("Patcher-Version", "1.16.0")
        }
        JarOutputStream(patchesFile.outputStream(), manifest).close()

        val patches = loadPatches(patchesFile)

        patches.forEach { patch ->
            assertEquals(
                PatchBundleInfo(patchesFile, "Test patches", "2.3.4", "1.16.0", retryingFiltersCanChangeMatches = false),
                patch.bundle
            )
        }
        assertEquals(
            publicPatch.bundle,
            publicPatch.dependencies.single().bundle,
            "a dependency that is not loaded itself is built with the patch that depends on it"
        )

        // A bundle that has no manifest declares nothing.
        loadPatches(tempDir.resolve("missing.mpp")).forEach { patch ->
            assertNull(patch.bundle!!.patcherVersion)
            assertEquals("missing.mpp", patch.bundle.toString())
        }
        assertEquals(publicPatch.bundle, publicPatch.dependencies.single().bundle)
    }

    @Test
    fun `universal patches declared with default true fail to load from bundles built for 2_0_0`(@TempDir tempDir: File) {
        assertTrue(publicPatch.declaredUniversalWithDefault)
        assertFalse(publicPatch.default)
        assertEquals("PatchLoaderTest.kt", publicPatch.declaredAt?.fileName, "the patch is declared in this file")

        fun bundle(patcherVersion: String) = tempDir.resolve("patches-$patcherVersion.mpp").also {
            val manifest = Manifest().apply {
                mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
                mainAttributes.putValue("Name", "Test patches")
                mainAttributes.putValue("Patcher-Version", patcherVersion)
            }
            JarOutputStream(it.outputStream(), manifest).close()
        }

        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level == Level.WARNING) warnings += record.message
            }

            override fun flush() {}
            override fun close() {}
        }
        val logger = Logger.getLogger(PatchLoader::class.java.name)
        logger.addHandler(handler)
        try {
            loadPatches(bundle("1.16.0")).forEach { assertFalse(it.default) }
        } finally {
            logger.removeHandler(handler)
        }

        val warning = warnings.single()
        assertTrue("so they are loaded with default false" in warning, warning)
        assertTrue("Test patches (${bundle("1.16.0")})" in warning, "the bundle is named: $warning")
        assertTrue("\"Public\" declared at" in warning && "PatchLoaderTest.kt" in warning, warning)

        val exception = assertFails { loadPatches(bundle("2.0.0-dev.5")) }
        val message = generateSequence(exception) { it.cause }.filterIsInstance<PatchException>().first().message!!
        assertTrue("Test patches (${bundle("2.0.0-dev.5")})" in message, message)
        assertTrue("\"Public\" declared at" in message && "PatchLoaderTest.kt" in message, message)
    }

    /**
     * A bundle with entries by name, holding the header of a class file of the version.
     */
    private fun bundleWithClassFileVersions(file: File, versions: Map<String, Int>) = file.also {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Name", "Test patches")
        }
        JarOutputStream(it.outputStream(), manifest).use { jar ->
            versions.forEach { (name, version) ->
                jar.putNextEntry(JarEntry(name))
                jar.write(ByteBuffer.allocate(8).putInt(0xCAFEBABE.toInt()).putShort(0).putShort(version.toShort()).array())
                jar.closeEntry()
            }
        }
    }

    @Test
    fun `bundles with classes compiled for Java 21 or older load`(@TempDir tempDir: File) {
        val patchesFile = bundleWithClassFileVersions(
            tempDir.resolve("patches.mpp"),
            mapOf(
                "app/Java11.class" to 55,
                "app/Java17.class" to 61,
                "app/Java21.class" to 65,
                // Never loaded.
                "META-INF/versions/25/app/Java25.class" to 69,
                "app/Java25.txt" to 69
            )
        )

        assertEquals(3, loadPatches(patchesFile).size)
    }

    @Test
    fun `bundles with classes compiled for a newer Java version than 21 fail to load`(@TempDir tempDir: File) {
        val patchesFile = tempDir.resolve("patches.mpp")
        val versions = mapOf("app/Java21.class" to 65) + (1..12).associate { "app/Java25_$it.class" to 69 }
        bundleWithClassFileVersions(patchesFile, versions)

        val exception = assertFails { loadPatches(patchesFile) }
        val message = generateSequence(exception) { it.cause }.filterIsInstance<PatchException>().first().message!!

        assertTrue("Test patches ($patchesFile)" in message, "the bundle is named: $message")
        assertTrue("Java 21 or older" in message, message)
        assertTrue("app/Java25_1.class (Java 25, class file version 69)" in message, message)
        assertTrue("app/Java25_10.class" in message && "app/Java25_11.class" !in message, message)
        assertTrue("... and 2 more" in message, message)
        assertFalse("app/Java21.class" in message, message)
    }

    /**
     * A bundle with a patch class index of the lines, and entries by name holding the header of a class file
     * of the version.
     */
    private fun bundleWithIndex(file: File, indexLines: List<String>, versions: Map<String, Int> = emptyMap()) =
        bundleWithClassFileVersions(file, versions).also {
            val entries = JarFile(it).use { jar ->
                jar.entries().asSequence().filterNot { entry -> entry.name == JarFile.MANIFEST_NAME }
                    .associate { entry -> entry.name to jar.getInputStream(entry).readBytes() }
            }
            val manifest = JarFile(it).use { jar -> jar.manifest }
            JarOutputStream(it.outputStream(), manifest).use { jar ->
                (entries + (PatchClassIndex.ENTRY_NAME to indexLines.joinToString("\n").toByteArray()))
                    .forEach { (name, bytes) ->
                        jar.putNextEntry(JarEntry(name))
                        jar.write(bytes)
                        jar.closeEntry()
                    }
            }
        }

    private val notCalled: (File) -> Collection<String> = { error("The classes of a bundle with an index are not listed") }

    /**
     * Messages of warnings logged by [logger] while [block] runs.
     */
    private fun warningsOf(logger: Logger, block: () -> Unit): List<String> {
        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level == Level.WARNING) warnings += record.message
            }

            override fun flush() {}
            override fun close() {}
        }
        logger.addHandler(handler)
        try {
            block()
        } finally {
            logger.removeHandler(handler)
        }
        return warnings
    }

    @Test
    fun `bundles with a patch class index load only the classes it names`(@TempDir tempDir: File) {
        val patchesFile = bundleWithIndex(
            tempDir.resolve("patches.mpp"),
            listOf("version=1", "max-class-file-version=61", "unknown-key=ignored", TEST_PATCHES_CLASS),
            // Not read, as the index declares the newest class file version.
            mapOf("app/Java25.class" to 69)
        )

        assertEquals(3, loadPatches(patchesFile, getBinaryClassNames = notCalled).size)
    }

    @Test
    fun `bundles with a patch class index that names a missing class fail to load`(@TempDir tempDir: File) {
        val patchesFile = bundleWithIndex(
            tempDir.resolve("patches.mpp"),
            listOf("version=1", "max-class-file-version=61", TEST_PATCHES_CLASS, "app.Missing")
        )

        val exception = assertFails { loadPatches(patchesFile, getBinaryClassNames = notCalled) }
        val message = generateSequence(exception) { it.cause }.filterIsInstance<PatchException>().first().message!!
        assertTrue("app.Missing" in message && "patch class index" in message, message)
    }

    /**
     * Cannot load "app.Broken", as if its superclass did not exist.
     */
    private val brokenClassLoader = object : ClassLoader(TEST_PATCHES_CLASS_LOADER) {
        override fun loadClass(name: String): Class<*> {
            if (name == "app.Broken") throw NoClassDefFoundError("app/MissingSuperclass")
            return super.loadClass(name)
        }
    }

    @Test
    fun `bundles with a patch class index that names a class that cannot be loaded fail to load`(@TempDir tempDir: File) {
        val patchesFile = bundleWithIndex(
            tempDir.resolve("patches.mpp"),
            listOf("version=1", "max-class-file-version=61", TEST_PATCHES_CLASS, "app.Broken")
        )

        val exception = assertFails { loadPatches(patchesFile, brokenClassLoader, notCalled) }
        val patchException = generateSequence(exception) { it.cause }.filterIsInstance<PatchException>().first()
        assertTrue("app.Broken" in patchException.message!!, patchException.message)
        assertEquals("app/MissingSuperclass", patchException.cause?.message)
    }

    @Test
    fun `classes that cannot be loaded are logged if the bundle has no patch class index`(@TempDir tempDir: File) {
        val patchesFile = bundleWithClassFileVersions(tempDir.resolve("patches.mpp"), mapOf("app/Java17.class" to 61))

        val warnings = warningsOf(Logger.getLogger(PatchLoader::class.java.name)) {
            val patches = loadPatches(patchesFile, brokenClassLoader) {
                listOf("app.Broken", "app.Missing", TEST_PATCHES_CLASS)
            }
            assertEquals(3, patches.size)
        }.filter { "Cannot load" in it }

        assertEquals(2, warnings.size, warnings.toString())
        assertTrue("app.Broken" in warnings[0] && "$patchesFile" in warnings[0], warnings[0])
        assertTrue("app.Missing" in warnings[1] && "$patchesFile" in warnings[1], warnings[1])
    }

    @Test
    fun `bundles with a patch class index of classes too new fail to load`(@TempDir tempDir: File) {
        val patchesFile = bundleWithIndex(
            tempDir.resolve("patches.mpp"),
            listOf("version=1", "max-class-file-version=69", TEST_PATCHES_CLASS),
            mapOf("app/Java25.class" to 69)
        )

        val exception = assertFails { loadPatches(patchesFile, getBinaryClassNames = notCalled) }
        val message = generateSequence(exception) { it.cause }.filterIsInstance<PatchException>().first().message!!
        assertTrue("app/Java25.class (Java 25, class file version 69)" in message, message)
    }

    @Test
    fun `bundles with a patch class index of an unknown format search all classes`(@TempDir tempDir: File) {
        val patchesFile = bundleWithIndex(
            tempDir.resolve("patches.mpp"),
            listOf("version=2", "max-class-file-version=61", "app.Missing")
        )

        var listed = false
        val warnings = warningsOf(Logger.getLogger(PatchClassIndex::class.java.name)) {
            val patches = loadPatches(patchesFile) { listed = true; setOf(TEST_PATCHES_CLASS) }
            assertEquals(3, patches.size)
        }

        assertTrue(listed, "the classes of the bundle are listed")
        assertTrue(warnings.single().let { "format version 2 is not 1" in it }, warnings.toString())
    }

    private fun getPrivateFieldByType(cls: Class<*>, fieldType: Class<*>) =
        cls.declaredFields.first { it.type == fieldType }.apply { isAccessible = true }.get(null)

    private fun getPrivateFunctionByName(obj: Any, @Suppress("SameParameterValue") methodName: String) =
        obj::class.declaredFunctions.first { it.name == methodName }.apply { isAccessible = true }
}
