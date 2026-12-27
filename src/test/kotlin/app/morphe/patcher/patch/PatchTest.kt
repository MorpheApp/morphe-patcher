@file:Suppress("DEPRECATION")

package app.morphe.patcher.patch

import io.mockk.mockk
import java.io.InputStream
import java.util.function.Supplier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal object PatchTest {
    @Test
    fun `can create patch with name`() {
        val patch = bytecodePatch(name = "Test") {}

        assertEquals("Test", patch.name)
    }

    @Test
    fun `can create patch with compatible packages`() {
        val patch = bytecodePatch(name = "Test", default = false) {
            compatibleWith(
                Compatibility("compatible.package", "1.0.0")
            )
        }

        assertEquals(1, patch.compatibility!!.size)
        assertEquals("compatible.package", patch.compatibility.first().packageName)
    }

    @Test
    fun `can create patch with dependencies`() {
        val patch = bytecodePatch(name = "Test") {
            dependsOn(resourcePatch(default = false) {})
        }

        assertEquals(1, patch.dependencies.size)
    }

    @Test
    fun `dependencies cannot be made circular after a patch is built`() {
        lateinit var builder: PatchDefinition
        val patch = patch("Patch") { builder = this }
        val dependant = patch("Dependant") { dependsOn(patch) }

        builder.dependsOn(dependant)

        assertEquals(emptySet(), patch.dependencies)
    }

    @Test
    fun `named dependencies include the ones behind unnamed patches`() {
        val indirect = patch("Indirect") {}
        val direct = patch("Direct") { dependsOn(indirect) }
        val unnamed = patch { dependsOn(indirect) }
        val dependant = patch("Dependant") { dependsOn(unnamed, direct) }

        assertEquals(setOf(indirect, direct), dependant.namedDependencies())
        assertEquals(setOf(indirect), unnamed.namedDependencies())
        assertEquals(emptySet(), indirect.namedDependencies())
    }

    @Test
    fun `can create patch with options`() {
        val patch = bytecodePatch(name = "Test") {
            val print by stringOption("print")
            val custom = option<String>("custom")()

            execute {
                println(print)
                println(custom.value)
            }
        }

        assertEquals(2, patch.options.size)
    }

    @Test
    fun `unnamed patches not loaded from a property go by the file that declares their blocks`() {
        assertEquals("PatchTest", bytecodePatch { execute { } }.toString())
        assertEquals("PatchTest", resourcePatch { finalize { } }.toString())
        assertTrue(bytecodePatch { }.toString().startsWith("BytecodePatch@"))
    }

    @Test
    fun `every patch type keeps its availability and category`() {
        val resolver = AvailabilityResolver { installer, architecture ->
            when {
                installer == InstallerType.MOUNT -> PatchAvailability.UNAVAILABLE
                architecture == ApkArchitecture.X86 -> PatchAvailability.REQUIRED
                else -> PatchAvailability.DISABLED
            }
        }

        listOf(
            patch("Patch") { availability(resolver); category("Category") },
            bytecodePatch("Patch") { availability(resolver); category("Category") },
            resourcePatch("Patch") { availability(resolver); category("Category") },
            rawResourcePatch("Patch") { availability(resolver); category("Category") }
        ).forEach { patch ->
            assertSame(resolver, patch.availability, patch.javaClass.simpleName)
            assertEquals("Category", patch.category, patch.javaClass.simpleName)
        }
        assertNull(patch("Patch") { }.availability)
        assertNull(patch("Patch") { }.category)

        assertEquals(PatchAvailability.UNAVAILABLE, resolver.resolve(InstallerType.MOUNT, ApkArchitecture.X86))
        InstallerType.entries.forEach { installer ->
            ApkArchitecture.entries.forEach { architecture ->
                assertEquals(PatchAvailability.ENABLED, defaultAvailability(true).resolve(installer, architecture))
                assertEquals(PatchAvailability.DISABLED, defaultAvailability(false).resolve(installer, architecture))
            }
        }
    }

    @Test
    fun `compatibility is added by every call`() {
        val patch = patch("Patch", default = false) {
            compatibleWith(Compatibility("app.one", "1.0.0"))
            compatibleWith(Compatibility("app.two", "2.0.0"), Compatibility("app.three", "3.0.0"))
        }

        assertEquals(listOf("app.one", "app.two", "app.three"), patch.compatibility!!.map { it.packageName })
        assertNull(patch("Patch", default = false) { }.compatibility)
    }

    @Test
    fun `functions of old patch bundles declare the same patch`() {
        val packages = setOf("app.one" to setOf("1.0.0", "2.0.0"), "app.two" to null)
        fun PatchBuilder<*>.call(name: String, argument: Any?) =
            PatchBuilder::class.java.declaredMethods
                .single { it.name == name && it.parameterCount == 1 && it.parameterTypes[0].isInstance(argument) }
                .apply { isAccessible = true }
                .invoke(this, argument)

        val declarations = listOf<Pair<Set<Pair<String, Set<String>?>>, PatchBuilder<*>.() -> Unit>>(
            packages to { call("compatibleWith", packages.toTypedArray()) },
            packages to { call("setCompatiblePackages", packages) },
            setOf("app.one" to null, "app.two" to null) to { call("compatibleWith", arrayOf("app.one", "app.two")) }
        )

        declarations.forEach { (expected, declare) ->
            val patch = bytecodePatch("Patch", default = false) { declare() }
            val compatiblePackages = Patch::class.java.getMethod("getCompatiblePackages").invoke(patch)

            assertEquals(expected.map { it.first }, patch.compatibility!!.map { it.packageName })
            assertEquals(expected, compatiblePackages)
        }
    }

    @Test
    fun `constructors of old patch bundles keep every argument`() {
        val packages = setOf<Pair<String, Set<String>?>>("app.one" to setOf("1.0.0"))
        val dependency = patch("Dependency") { }
        val option = stringOption("option", "value")
        val calls = mutableListOf<String>()
        val execute = { _: Any? -> calls += "execute" }
        val finalize = { _: Any? -> calls += "finalize" }
        val extension = Supplier<InputStream> { "extension".byteInputStream() }

        listOf(BytecodePatch::class.java, ResourcePatch::class.java, RawResourcePatch::class.java).forEach { type ->
            val isBytecode = type == BytecodePatch::class.java
            val constructor = type.constructors.single { constructor ->
                constructor.parameterTypes.getOrNull(3) == Set::class.java &&
                    constructor.parameterCount == if (isBytecode) 9 else 8
            }
            val arguments = listOfNotNull(
                "Patch", "Description", false, packages, setOf(dependency), setOf(option),
                extension.takeIf { isBytecode }, execute, finalize
            )

            val patch = constructor.newInstance(*arguments.toTypedArray()) as Patch

            assertEquals("Patch", patch.name)
            assertEquals("Description", patch.description)
            assertFalse(patch.default)
            assertEquals("app.one", patch.compatibility!!.single().packageName)
            assertEquals(setOf(dependency), patch.dependencies)
            assertSame<Option<*>>(option, patch.options["option"])
            if (isBytecode) {
                val stream = patch.extensionStreamProviders.single().get().single().get()
                assertEquals("extension", stream.reader().readText())
            } else {
                assertTrue(patch.extensionStreamProviders.isEmpty())
            }

            calls.clear()
            patch.execute(mockk<PatchContext>())
            patch.finalize(mockk<PatchContext>())
            assertEquals(listOf("execute", "finalize"), calls)
        }
    }

    @Test
    fun `an extension that does not exist is reported when it is read`() {
        val patch = bytecodePatch("Patch") { extendWith("missing.mpe") }

        val exception = assertFailsWith<PatchException> { patch.extensionStreamProviders.single().get().single().get() }
        assertTrue("missing.mpe" in exception.message!!)
    }
}
