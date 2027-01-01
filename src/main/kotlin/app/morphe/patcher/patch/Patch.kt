@file:Suppress("MemberVisibilityCanBePrivate", "unused", "DEPRECATION_ERROR", "DEPRECATION", "OVERRIDE_DEPRECATION")

package app.morphe.patcher.patch

import app.morphe.patcher.InternalApi
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherBehavior
import app.morphe.patcher.PatcherContext
import app.morphe.patcher.dex.DexReadWrite
import app.morphe.patcher.resolvePatcherBehaviors
import dalvik.system.DexClassLoader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Member
import java.lang.reflect.Modifier
import java.net.URLClassLoader
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.function.Supplier
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.Logger
import java.util.zip.ZipFile

@Deprecated("Use Compatibility instead", level = DeprecationLevel.HIDDEN)
typealias PackageName = String
@Deprecated("Use Compatibility instead", level = DeprecationLevel.HIDDEN)
typealias VersionName = String
@Deprecated("Use Compatibility instead", level = DeprecationLevel.HIDDEN)
typealias Package = Pair<PackageName, Set<VersionName>?>

/**
 * A patch. Patches are declared with [patch].
 *
 * @param name The name of the patch.
 *   If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param dependencies Other patches this patch depends on.
 * @param compatibility The packages the patch is compatible with.
 *   If null, the patch is compatible with all packages.
 * @param options The options of the patch.
 * @param executeBlock The execution block of the patch.
 * @param finalizeBlock The finalizing block of the patch. Called after all patches have been executed,
 * in reverse order of execution.
 * @param availability Optional resolver that decides the patch's [PatchAvailability] for a given
 *   [InstallerType] and [ApkArchitecture]. When null, callers should fall back to [default].
 * @param category Optional group this patch belongs to, used by callers to section their patch
 *   list. Free-form, so a bundle picks its own taxonomy. Null leaves the patch ungrouped.
 * @param extensionStreamProviders Providers of extension input streams, evaluated when the patch is
 *   executed. Each provider yields the extension input streams (precompiled DEX files) to merge into the
 *   patched app before this patch runs. A single extension added with `extendWith` is stored as a provider
 *   yielding one stream, while `extendWithAll` allows a variable number of extensions whose count is not
 *   known until patch time.
 *
 * @constructor Create a new patch.
 */
open class Patch internal constructor(
    val name: String?,
    val description: String?,
    val default: Boolean,
    dependencies: Set<Patch>,
    val compatibility: List<Compatibility>?,
    options: Set<Option<*>>,
    private val executeBlock: (PatchContext) -> Unit,
    // Must be internal and nullable, so that Patcher.invoke can check,
    // if a patch has a finalizing block in order to not emit it twice.
    internal var finalizeBlock: ((PatchContext) -> Unit)?,
    // Additive fields. Trailing position with a default keeps binary compatibility for existing
    // pre-compiled patch bundles: they call the previous constructor arity, and Kotlin generates
    // an overload that fills these in as null.
    val availability: AvailabilityResolver? = null,
    val category: String? = null,
    internal val extensionStreamProviders: List<Supplier<out Iterable<Supplier<InputStream>>>> = emptyList()
) {

    @Deprecated("Use constructor with Compatibility object", level = DeprecationLevel.HIDDEN)
    internal constructor(
        name: String?,
        description: String?,
        use: Boolean,
        dependencies: Set<Patch>,
        compatiblePackages: Set<Pair<String, Set<String>?>>,
        options: Set<Option<*>>,
        executeBlock: (PatchContext) -> Unit,
        finalizeBlock: ((PatchContext) -> Unit)?
    ) : this(
        name = name,
        description = description,
        default = use,
        dependencies = dependencies,
        compatibility = Compatibility.fromLegacy(compatiblePackages),
        options = options,
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock
    )

    /**
     * Legacy format. Experimental app targets are not present in this format.
     */
    @Deprecated("Instead use compatibility", level = DeprecationLevel.HIDDEN)
    val compatiblePackages: Set<Pair<String, Set<String>?>>? by lazy {
        compatibility?.mapNotNull { it.legacy }?.toSet()
    }

    @Deprecated(
        message = "Use 'default' instead of 'use'",
        replaceWith = ReplaceWith("default"),
        level = DeprecationLevel.HIDDEN
    )
    val use: Boolean get() = default

    /**
     * Other patches this patch depends on.
     *
     * Copied, as patch builders can still change their set after the patch is built. A patch can then only
     * depend on patches created before it, so dependencies are never circular.
     */
    val dependencies: Set<Patch> = dependencies.toSet()

    /**
     * The options of the patch.
     */
    val options = Options(options)

    /**
     * The patch bundle the patch was loaded from by [PatchLoader], or null if it was not loaded from one.
     */
    internal var bundle: PatchBundleInfo? = null

    /**
     * Whether the patch is universal but was declared with default true, which [default] ignores.
     * Loading such a patch fails if [PatcherBehavior.STRICT_UNIVERSAL_PATCH_DEFAULT] applies to it.
     */
    internal var declaredUniversalWithDefault = false

    /**
     * Where the patch was declared, such as `app.morphe.patches.ExamplePatchKt.<clinit>(ExamplePatch.kt:12)`,
     * or null if it is not known. Only known for patches with [declaredUniversalWithDefault],
     * to name them in the warning about it.
     */
    internal var declaredAt: StackTraceElement? = null

    /**
     * The property that holds the patch, such as `SettingsPatch.settingsResourcePatch`, or null if
     * [PatchLoader] found none. Only known for unnamed patches, which have no name to go by.
     */
    internal var declaredAs: String? = null

    /**
     * Calls the execution block of the patch.
     * This function is called by [Patcher.invoke].
     *
     * @param context The [PatcherContext] to get the [PatchContext] from to execute the patch with.
     */
    internal open fun execute(context: PatcherContext) {
        context.bytecodeContext.mergeExtension(this)
        execute(NoPatchContext)
    }

    /**
     * Calls the execution block of the patch.
     *
     * @param context The [PatchContext] to execute the patch with.
     */
    @Deprecated("Patches are executed by Patcher.")
    fun execute(context: PatchContext) = executeBlock(context)

    /**
     * Calls the finalizing block of the patch.
     * This function is called by [Patcher.invoke].
     *
     * @param context The [PatcherContext] to get the [PatchContext] from to finalize the patch with.
     */
    internal open fun finalize(context: PatcherContext) {
        finalize(NoPatchContext)
    }

    /**
     * Calls the finalizing block of the patch.
     *
     * @param context The [PatchContext] to finalize the patch with.
     */
    @Deprecated("Patches are finalized by Patcher.")
    fun finalize(context: PatchContext) {
        finalizeBlock?.invoke(context)
    }

    /**
     * The name of the patch. Patches are declared with a DSL, so an unnamed patch goes by the
     * property it was loaded from, see [declaredAs]. Failing that, it goes by the file that declares
     * its execution block, or its finalizing block if it only finalizes.
     */
    override fun toString() = name ?: declaredAs
        ?: (if (executeBlock === NoExecuteBlock) finalizeBlock else executeBlock)?.declaredClass?.sourceName
        ?: "${javaClass.simpleName}@${System.identityHashCode(this)}"
}

/**
 * This block as [Patch] stores it. A patch only calls its blocks with the context they were declared for.
 */
@Suppress("UNCHECKED_CAST")
private fun <C : PatchContext> ((C) -> Unit).forAnyContext() = this as (PatchContext) -> Unit

/**
 * The class of a block as the patch declares it.
 */
private val Function<*>.declaredClass
    get() = ((this as? ContextFreeBlock)?.block ?: this).javaClass

/**
 * The file a class of a patch bundle is compiled from, such as `SettingsPatch` for
 * `app.morphe.patches.SettingsPatchKt` and its lambdas. Only the file is kept, as the suffix a
 * compiled lambda gets (`$$Lambda/0x...` on the JVM, `$$ExternalSyntheticLambda0` from D8) differs
 * between runs and VMs.
 */
internal val Class<*>.sourceName get() = name.substringAfterLast('.').substringBefore('$').removeSuffix("Kt")

/**
 * Whether the patch can use bytecode. Only the deprecated resource patch types cannot.
 */
internal val Patch.usesBytecode
    get() = this !is ResourcePatch && this !is RawResourcePatch

/**
 * Whether the patch can use decoded resources. Only [BytecodePatch] and [RawResourcePatch] cannot.
 */
internal val Patch.usesDecodedResources
    get() = this !is BytecodePatch && this !is RawResourcePatch

/**
 * Whether what the patch uses is decoded when it first needs it. The deprecated patch types declare what
 * they use, so that is decoded before patches execute.
 */
internal val Patch.decodesOnFirstUse
    get() = usesBytecode && usesDecodedResources

internal fun Patch.anyRecursively(
    visited: MutableSet<Patch> = mutableSetOf(),
    predicate: (Patch) -> Boolean
): Boolean {
    if (this in visited) return false

    if (predicate(this)) return true

    visited += this

    return dependencies.any { it.anyRecursively(visited, predicate) }
}

internal fun Iterable<Patch>.forEachRecursively(
    visited: MutableSet<Patch> = mutableSetOf(),
    action: (Patch) -> Unit
): Unit = forEach {
    if (it in visited) return@forEach

    visited += it
    action(it)

    it.dependencies.forEachRecursively(visited, action)
}

/**
 * A bytecode patch.
 *
 * Patches are now all declared with [patch], which can use both bytecode and resources.
 * This class is kept for existing patch bundles, which refer to it.
 *
 * @param name The name of the patch.
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @property compatibility The packages the patch is compatible with.
 *   If null, then the patch is universal and could be applied to all apps.
 * @param dependencies Other patches this patch depends on.
 * @param options The options of the patch.
 * @param extensionStreamProviders Providers of extension input streams, evaluated when the patch is
 *   executed. Each provider yields the extension input streams (precompiled DEX files) to merge into the
 *   patched app before this patch runs. A single extension added with [BytecodePatchBuilder.extendWith]
 *   is stored as a provider yielding one stream, while [BytecodePatchBuilder.extendWithAll] allows a
 *   variable number of extensions whose count is not known until patch time.
 * @param executeBlock The execution block of the patch.
 * @param finalizeBlock The finalizing block of the patch. Called after all patches have
 *   been executed, in reverse order of execution.
 */
@Deprecated("Use Patch, which is declared with patch().")
class BytecodePatch internal constructor(
    name: String?,
    description: String?,
    default: Boolean,
    compatibility: List<Compatibility>?,
    dependencies: Set<Patch>,
    options: Set<Option<*>>,
    extensionStreamProviders: List<Supplier<out Iterable<Supplier<InputStream>>>>,
    executeBlock: (BytecodePatchContext) -> Unit,
    finalizeBlock: ((BytecodePatchContext) -> Unit)?,
    availability: AvailabilityResolver? = null,
    category: String? = null
) : Patch(
    name,
    description,
    default,
    dependencies,
    compatibility,
    options,
    executeBlock.forAnyContext(),
    finalizeBlock?.forAnyContext(),
    availability,
    category,
    extensionStreamProviders
) {

    @Deprecated("Use constructor with extensionInputStreams parameter", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String?,
        description: String?,
        default: Boolean,
        compatibility: List<Compatibility>?,
        dependencies: Set<Patch>,
        options: Set<Option<*>>,
        extensionInputStream: Supplier<InputStream>?,
        executeBlock: (BytecodePatchContext) -> Unit,
        finalizeBlock: ((BytecodePatchContext) -> Unit)?
    ) : this(
        name = name,
        description = description,
        default = default,
        compatibility = compatibility,
        dependencies = dependencies,
        options = options,
        extensionStreamProviders = extensionInputStream?.let { listOf(Supplier { listOf(it) }) } ?: emptyList(),
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock
    )

    @Deprecated("Use constructor with Compatibility object", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String?,
        description: String?,
        use: Boolean = true,
        compatiblePackages: Set<Pair<String, Set<String>?>>?,
        dependencies: Set<Patch>,
        options: Set<Option<*>>,
        extensionInputStream: Supplier<InputStream>?,
        executeBlock: (BytecodePatchContext) -> Unit,
        finalizeBlock: ((BytecodePatchContext) -> Unit)?
    ) : this(
        name = name,
        description = description,
        default = use,
        compatibility = Compatibility.fromLegacy(compatiblePackages),
        dependencies = dependencies,
        options = options,
        extensionStreamProviders = extensionInputStream?.let { listOf(Supplier { listOf(it) }) } ?: emptyList(),
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock
    )

    @Deprecated("extensionInputStream will be made private in a future release.", level = DeprecationLevel.HIDDEN)
    fun getExtensionInputStream(): Supplier<InputStream>? =
        extensionStreamProviders.firstOrNull()?.let { provider -> Supplier { provider.get().first().get() } }

    override fun execute(context: PatcherContext) = with(context.bytecodeContext) {
        mergeExtension(this@BytecodePatch)
        execute(this)
    }

    override fun finalize(context: PatcherContext) = finalize(context.bytecodeContext)
}

/**
 * A raw resource patch.
 *
 * Patches are now all declared with [patch], which can use both bytecode and resources.
 * This class is kept for existing patch bundles, which refer to it.
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param compatibility The packages the patch is compatible with.
 * If null, the patch is compatible with all packages.
 * @param dependencies Other patches this patch depends on.
 * @param options The options of the patch.
 * @param executeBlock The execution block of the patch.
 * @param finalizeBlock The finalizing block of the patch. Called after all patches have been executed,
 * in reverse order of execution.
 *
 * @constructor Create a new raw resource patch.
 */
@Deprecated("Use Patch, which is declared with patch().")
class RawResourcePatch internal constructor(
    name: String?,
    description: String?,
    default: Boolean,
    compatibility: List<Compatibility>?,
    dependencies: Set<Patch>,
    options: Set<Option<*>>,
    executeBlock: (ResourcePatchContext) -> Unit,
    finalizeBlock: ((ResourcePatchContext) -> Unit)?,
    availability: AvailabilityResolver? = null,
    category: String? = null
) : Patch(
    name,
    description,
    default,
    dependencies,
    compatibility,
    options,
    executeBlock.forAnyContext(),
    finalizeBlock?.forAnyContext(),
    availability,
    category
) {

    @Deprecated("Use constructor with Compatibility object", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String?,
        description: String?,
        use: Boolean,
        compatiblePackages: Set<Pair<String, Set<String>?>>?,
        dependencies: Set<Patch>,
        options: Set<Option<*>>,
        executeBlock: (ResourcePatchContext) -> Unit,
        finalizeBlock: ((ResourcePatchContext) -> Unit)?
    ) : this(
        name = name,
        description = description,
        default = use,
        compatibility = Compatibility.fromLegacy(compatiblePackages),
        dependencies = dependencies,
        options = options,
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock
    )

    override fun execute(context: PatcherContext) = execute(context.resourceContext)

    override fun finalize(context: PatcherContext) = finalize(context.resourceContext)
}

/**
 * A resource patch.
 *
 * Patches are now all declared with [patch], which can use both bytecode and resources.
 * This class is kept for existing patch bundles, which refer to it.
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param compatibility The packages the patch is compatible with.
 * If null, the patch is compatible with all packages.
 * @param dependencies Other patches this patch depends on.
 * @param options The options of the patch.
 * @param executeBlock The execution block of the patch.
 * @param finalizeBlock The finalizing block of the patch. Called after all patches have been executed,
 * in reverse order of execution.
 *
 * @constructor Create a new resource patch.
 */
@Deprecated("Use Patch, which is declared with patch().")
class ResourcePatch internal constructor(
    name: String?,
    description: String?,
    default: Boolean,
    compatibility: List<Compatibility>?,
    dependencies: Set<Patch>,
    options: Set<Option<*>>,
    executeBlock: (ResourcePatchContext) -> Unit,
    finalizeBlock: ((ResourcePatchContext) -> Unit)?,
    availability: AvailabilityResolver? = null,
    category: String? = null
) : Patch(
    name,
    description,
    default,
    dependencies,
    compatibility,
    options,
    executeBlock.forAnyContext(),
    finalizeBlock?.forAnyContext(),
    availability,
    category
) {

    @Deprecated("Use constructor with Compatibility object", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String?,
        description: String?,
        use: Boolean,
        compatiblePackages: Set<Pair<String, Set<String>?>>?,
        dependencies: Set<Patch>,
        options: Set<Option<*>>,
        executeBlock: (ResourcePatchContext) -> Unit,
        finalizeBlock: ((ResourcePatchContext) -> Unit)?
    ) : this(
        name = name,
        description = description,
        default = use,
        compatibility = Compatibility.fromLegacy(compatiblePackages),
        dependencies = dependencies,
        options = options,
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock
    )

    override fun execute(context: PatcherContext) = execute(context.resourceContext)

    override fun finalize(context: PatcherContext) = finalize(context.resourceContext)
}

/**
 * The execution block of a patch built without one. A single instance, so that [Patch.toString]
 * can tell it apart from a block the patch declares.
 */
internal object NoExecuteBlock : (Any?) -> Unit {
    override fun invoke(context: Any?) = Unit
}

/**
 * The base of [Patch] builders. Patches are declared with [patch], which is built by [PatchDefinition].
 *
 * @param C The [PatchContext] to execute and finalize the patch with.
 * @param name The name of the patch.
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @property compatibility The packages the patch is compatible with.
 *   If null, then the patch is universal and could be applied to all apps.
 * @property dependencies Other patches this patch depends on.
 * @property options The options of the patch.
 * @property executeBlock The execution block of the patch.
 * @property finalizeBlock The finalizing block of the patch. Called after all patches
 *   have been executed, in reverse order of execution.
 *
 * @constructor Create a new [Patch] builder.
 */
sealed class PatchBuilder<C : PatchContext>(
    protected val name: String?,
    protected val description: String?,
    protected val default: Boolean
) {
    protected var compatibility: MutableList<Compatibility>? = null
    protected var dependencies = mutableSetOf<Patch>()
    protected val options = mutableSetOf<Option<*>>()

    protected var executeBlock: ((C) -> Unit) = NoExecuteBlock
    protected var finalizeBlock: ((C) -> Unit)? = null
    protected var availability: AvailabilityResolver? = null
    protected var category: String? = null

    /**
     * Extension input streams. Each is a precompiled DEX file that is merged into the patched app
     * before this patch runs.
     */
    internal val extensionInputStreams: MutableList<Supplier<InputStream>> = mutableListOf()

    /**
     * Providers of extension input streams, evaluated at patch time. Use these when the number of
     * extensions to merge is not known until then, for example when the extensions are derived by
     * a dependency patch that has already executed.
     */
    internal val extensionStreamProviders: MutableList<Supplier<out Iterable<Supplier<InputStream>>>> = mutableListOf()

    /**
     * All extensions as providers. Each eager extension becomes a provider yielding a single stream,
     * merged before the patch-time providers.
     */
    internal fun buildExtensionStreamProviders(): List<Supplier<out Iterable<Supplier<InputStream>>>> = buildList {
        extensionInputStreams.forEach { extension -> add(Supplier { listOf(extension) }) }
        addAll(extensionStreamProviders)
    }

    @Deprecated(
        message = "Use 'default' instead of 'use'",
        replaceWith = ReplaceWith("default"),
        level = DeprecationLevel.HIDDEN
    )
    protected val use: Boolean get() = default

    /**
     * Add an option to the patch.
     *
     * @return The added option.
     */
    operator fun <T> Option<T>.invoke() = apply {
        options += this
    }

    /**
     * Create a package a patch is compatible with.
     *
     * @param versions The versions of the package.
     */
    operator fun String.invoke(vararg versions: String) = invoke(versions.toSet())

    /**
     * Create a package a patch is compatible with.
     *
     * @param versions The versions of the package.
     */
    private operator fun String.invoke(versions: Set<String>? = null) = this to versions

    @Deprecated("Instead use Compatibility object", level = DeprecationLevel.HIDDEN)
    protected fun getCompatiblePackages(): Set<Pair<String, Set<String>?>>? {
        return compatibility?.mapNotNull { it.legacy }?.toSet()
    }

    @Deprecated("Instead use Compatibility object", level = DeprecationLevel.HIDDEN)
    protected fun setCompatiblePackages(packages: Set<Pair<String, Set<String>?>>?) {
        compatibility = packages?.map { Compatibility.fromLegacy(it) }?.toMutableList()
    }

    @Deprecated("Instead use getExecuteBlock()", level = DeprecationLevel.HIDDEN)
    protected fun getExecutionBlock(): (C) -> Unit {
        return executeBlock
    }

    @Deprecated("Instead use setExecuteBlock()", level = DeprecationLevel.HIDDEN)
    protected fun setExecutionBlock(block: (C) -> Unit) {
        executeBlock = block
    }

    /**
     * Add packages the patch is compatible with.
     *
     * @param compatibility The compatibility of this patch.
     */
    fun compatibleWith(vararg compatibility: Compatibility) {
        if (this.compatibility == null) {
            this.compatibility = mutableListOf()
        }

        this.compatibility!!.addAll(compatibility)
    }

    /**
     * Add packages the patch is compatible with.
     *
     * @param packages The packages the patch is compatible with.
     */
    @Deprecated("Instead use Compatibility object", level = DeprecationLevel.HIDDEN)
    fun compatibleWith(vararg packages: Pair<String, Set<String>?>) {
        if (compatibility == null) {
            compatibility = mutableListOf()
        }

        compatibility!!.addAll(packages.map { Compatibility.fromLegacy(it) })
    }

    /**
     * Set the compatible packages of the patch.
     *
     * @param packages The packages the patch is compatible with.
     */
    @Deprecated("Instead use Compatibility object", level = DeprecationLevel.HIDDEN)
    fun compatibleWith(vararg packages: String) {
        if (compatibility == null) {
            compatibility = mutableListOf()
        }

        compatibility!!.addAll(packages.map { Compatibility.fromLegacy(it to null) })
    }

    /**
     * Add dependencies to the patch.
     *
     * @param patches The patches the patch depends on.
     */
    fun dependsOn(vararg patches: Patch) {
        dependencies += patches
    }

    /**
     * Set the execution block of the patch.
     *
     * Hidden so that [PatchDefinition] only has its own function. The deprecated builders override this.
     *
     * @param block The execution block of the patch.
     */
    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    open fun execute(block: C.() -> Unit) {
        executeBlock = block
    }

    /**
     * Set the finalizing block of the patch.
     *
     * Hidden so that [PatchDefinition] only has its own function. The deprecated builders override this.
     *
     * @param block The finalizing block of the patch.
     */
    @Deprecated("Kept only for backwards compatibility with older patch bundles.", level = DeprecationLevel.HIDDEN)
    open fun finalize(block: C.() -> Unit) {
        finalizeBlock = block
    }

    /**
     * Declare how this patch behaves for a given install target.
     *
     * The [block] receives the [InstallerType] and [ApkArchitecture] chosen by the caller and
     * returns a [PatchAvailability]. It runs off the patching hot path (before execute), so it
     * must be pure and cheap. Patches that do not call [availability] fall back to their
     * [default] flag.
     *
     * @param block Resolver evaluated by the caller (Manager / CLI) before patch selection is
     *   finalized.
     */
    fun availability(block: AvailabilityResolver) {
        availability = block
    }

    /**
     * Declare the group this patch belongs to, so callers can section a long patch list.
     *
     * The taxonomy belongs to the bundle rather than to the patcher: [name] is free-form and is
     * matched by callers as an opaque key. Patches that do not call this stay ungrouped.
     *
     * @param name The category name, as the user reads it.
     */
    fun category(name: String) {
        category = name
    }

    /**
     * Whether the patch is universal but declared with default true.
     */
    internal val isUniversalWithDefault
        get() = name != null && default &&
            (compatibility == null || compatibility!!.any { it.packageName == null })

    /**
     * The bundle is not known yet, so universal patches declared with default true are only warned
     * about, or fail, once they are loaded, see [PatchLoader].
     */
    internal fun resolveDefaultValue() = default && !isUniversalWithDefault

    /**
     * Build the patch.
     *
     * @return The built patch.
     */
    internal abstract fun build(): Patch
}

/**
 * Builds a [Patch].
 *
 * @param B The [PatchBuilder] to build the patch with.
 * @param block The block to build the patch.
 *
 * @return The built [Patch].
 */
private fun <B : PatchBuilder<*>> B.buildPatch(block: B.() -> Unit = {}) = apply(block).build().also {
    if (!isUniversalWithDefault) return@also

    it.declaredUniversalWithDefault = true
    // The patch is declared by whoever called the patch functions of this file. Patches are declared
    // with the DSL, so this is the only hint of the class or file that declares them.
    val stackTrace = Throwable().stackTrace
    val builderClass = stackTrace.firstOrNull()?.className
    it.declaredAt = stackTrace.dropWhile { frame -> frame.className == builderClass }.firstOrNull()
}

/**
 * A [BytecodePatch] builder.
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 *
 * @constructor Create a new [BytecodePatchBuilder] builder.
 */
@Deprecated("Use PatchDefinition, which builds patches declared with patch().")
class BytecodePatchBuilder internal constructor(
    name: String?,
    description: String?,
    default: Boolean
) : PatchBuilder<BytecodePatchContext>(name, description, default) {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun execute(block: BytecodePatchContext.() -> Unit) {
        executeBlock = block
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun finalize(block: BytecodePatchContext.() -> Unit) {
        finalizeBlock = block
    }
    // Inlining is necessary to get the class loader that loaded the patch
    // to load the extension from the resources.
    /**
     * Set the extension of the patch.
     *
     * @param extension The name of the extension resource.
     */
    @Suppress("NOTHING_TO_INLINE")
    inline fun extendWith(extension: String) = apply {
        val classLoader = object {}.javaClass.classLoader

        extendWith {
            classLoader.getResourceAsStream(extension)
                ?: throw PatchException("Extension \"$extension\" not found")
        }
    }

    fun extendWith(extension: Supplier<InputStream>) = apply {
        extensionInputStreams.add(extension)
    }

    /**
     * Extend the patch with a variable number of extensions that are resolved at patch time.
     *
     * Unlike [extendWith], the [provider] is not evaluated when the patch is built but when the patch
     * is executed, before the patch's `execute` block runs. This makes it possible to merge a number
     * of extensions that is not known until patch time, such as extensions derived by a dependency
     * patch that has already executed.
     *
     * @param provider A provider, evaluated at patch time, of the extension input streams to merge.
     */
    fun extendWithAll(provider: Supplier<out Iterable<Supplier<InputStream>>>) = apply {
        extensionStreamProviders.add(provider)
    }

    @Deprecated(
        "Kept only for backwards compatibility with older patch bundles, use extendWith(Supplier<InputStream>).",
        level = DeprecationLevel.HIDDEN
    )
    fun setExtensionInputStream(supplier: Supplier<InputStream>) {
        extendWith(supplier)
    }

    @Deprecated(
        "Kept only for backwards compatibility with older patch bundles.",
        level = DeprecationLevel.HIDDEN
    )
    fun getExtensionInputStream(): Supplier<InputStream>? = extensionInputStreams.firstOrNull()

    override fun build() = BytecodePatch(
        name = name,
        description = description,
        default = resolveDefaultValue(),
        compatibility = compatibility,
        dependencies = dependencies,
        options = options,
        extensionStreamProviders = buildExtensionStreamProviders(),
        executeBlock = executeBlock,
        finalizeBlock = finalizeBlock,
        availability = availability,
        category = category
    )
}

/**
 * Create a new [BytecodePatch].
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param block The block to build the patch.
 *
 * @return The created [BytecodePatch].
 */
@Deprecated(
    "Use patch(), which can use both bytecode and resources.",
    ReplaceWith("patch(name, description, default, block)", "app.morphe.patcher.patch.patch")
)
fun bytecodePatch(
    name: String? = null,
    description: String? = null,
    default: Boolean = true,
    block: BytecodePatchBuilder.() -> Unit = {}
) = BytecodePatchBuilder(name, description, default).buildPatch(block) as BytecodePatch

/**
 * A [RawResourcePatch] builder.
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 *
 * @constructor Create a new [RawResourcePatch] builder.
 */
@Deprecated("Use PatchDefinition, which builds patches declared with patch().")
class RawResourcePatchBuilder internal constructor(
    name: String?,
    description: String?,
    default: Boolean = true
) : PatchBuilder<ResourcePatchContext>(name, description, default) {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun execute(block: ResourcePatchContext.() -> Unit) {
        executeBlock = block
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun finalize(block: ResourcePatchContext.() -> Unit) {
        finalizeBlock = block
    }
    override fun build() = RawResourcePatch(
        name,
        description,
        resolveDefaultValue(),
        compatibility,
        dependencies,
        options,
        executeBlock,
        finalizeBlock,
        availability,
        category
    )
}

/**
 * Create a new [RawResourcePatch].
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param block The block to build the patch.
 *
 * @return The created [RawResourcePatch].
 */
@Deprecated(
    "Use patch(), which can use both bytecode and resources.",
    ReplaceWith("patch(name, description, default, block)", "app.morphe.patcher.patch.patch")
)
fun rawResourcePatch(
    name: String? = null,
    description: String? = null,
    default: Boolean = true,
    block: RawResourcePatchBuilder.() -> Unit = {}
) = RawResourcePatchBuilder(name, description, default).buildPatch(block) as RawResourcePatch

/**
 * A [ResourcePatch] builder.
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 *
 * @constructor Create a new [ResourcePatch] builder.
 */
@Deprecated("Use PatchDefinition, which builds patches declared with patch().")
class ResourcePatchBuilder internal constructor(
    name: String?,
    description: String?,
    default: Boolean = true
) : PatchBuilder<ResourcePatchContext>(name, description, default) {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun execute(block: ResourcePatchContext.() -> Unit) {
        executeBlock = block
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun finalize(block: ResourcePatchContext.() -> Unit) {
        finalizeBlock = block
    }
    override fun build() = ResourcePatch(
        name,
        description,
        resolveDefaultValue(),
        compatibility,
        dependencies,
        options,
        executeBlock,
        finalizeBlock,
        availability,
        category
    )
}

/**
 * Create a new [ResourcePatch].
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param block The block to build the patch.
 *
 * @return The created [ResourcePatch].
 */
@Deprecated(
    "Use patch(), which can use both bytecode and resources.",
    ReplaceWith("patch(name, description, default, block)", "app.morphe.patcher.patch.patch")
)
fun resourcePatch(
    name: String? = null,
    description: String? = null,
    default: Boolean = true,
    block: ResourcePatchBuilder.() -> Unit = {}
) = ResourcePatchBuilder(name, description, default).buildPatch(block) as ResourcePatch

/**
 * What patches declared with [patch] are executed with, which [ContextFreeBlock] ignores.
 */
private object NoPatchContext : PatchContext {
    override val fileWorkspace get() = app.morphe.patcher.patch.fileWorkspace

    override val validate get() = app.morphe.patcher.patch.validate

    @InternalApi
    override fun get() = Unit
}

/**
 * An execute or finalize block of a patch declared with [patch], which takes no context.
 */
private class ContextFreeBlock(val block: () -> Unit) : (PatchContext) -> Unit {
    override fun invoke(context: PatchContext) = block()
}

/**
 * A builder of the [Patch] declared with [patch].
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 *
 * @constructor Create a new [PatchDefinition] builder.
 */
class PatchDefinition internal constructor(
    name: String?,
    description: String?,
    default: Boolean
) : PatchBuilder<PatchContext>(name, description, default) {
    /**
     * Set the execution block of the patch.
     *
     * @param block The execution block of the patch.
     */
    fun execute(block: () -> Unit) {
        executeBlock = ContextFreeBlock(block)
    }

    /**
     * Set the finalizing block of the patch.
     *
     * @param block The finalizing block of the patch.
     */
    fun finalize(block: () -> Unit) {
        finalizeBlock = ContextFreeBlock(block)
    }

    // Inlining is necessary to get the class loader that loaded the patch
    // to load the extension from the resources.
    /**
     * Set the extension of the patch.
     *
     * @param extension The name of the extension resource.
     */
    @Suppress("NOTHING_TO_INLINE")
    inline fun extendWith(extension: String) = apply {
        val classLoader = object {}.javaClass.classLoader

        extendWith {
            classLoader.getResourceAsStream(extension)
                ?: throw PatchException("Extension \"$extension\" not found")
        }
    }

    /**
     * Add an extension to the patch, a precompiled DEX file merged into the patched app before
     * this patch is executed.
     *
     * @param extension Opens the extension.
     */
    fun extendWith(extension: Supplier<InputStream>) = apply {
        extensionInputStreams.add(extension)
    }

    /**
     * Extend the patch with a variable number of extensions that are resolved at patch time.
     *
     * Unlike [extendWith], the [provider] is not evaluated when the patch is built but when the patch
     * is executed, before the patch's `execute` block runs. This makes it possible to merge a number
     * of extensions that is not known until patch time, such as extensions derived by a dependency
     * patch that has already executed.
     *
     * @param provider A provider, evaluated at patch time, of the extension input streams to merge.
     */
    fun extendWithAll(provider: Supplier<out Iterable<Supplier<InputStream>>>) = apply {
        extensionStreamProviders.add(provider)
    }

    override fun build() = Patch(
        name,
        description,
        resolveDefaultValue(),
        dependencies,
        compatibility,
        options,
        executeBlock.forAnyContext(),
        finalizeBlock?.forAnyContext(),
        availability,
        category,
        buildExtensionStreamProviders()
    )
}

/**
 * Create a new [Patch].
 *
 * A patch can use both the bytecode and the resources of the app, with the global functions such as
 * [mutableClassDefBy], [document] and [resourceFile] and with [app.morphe.patcher.Fingerprint]. What it
 * uses is decoded when it first needs it, and what no patch uses is copied to the patched APK as it is.
 *
 * ```kt
 * val examplePatch = patch(name = "Example") {
 *     compatibleWith(Compatibility(...))
 *
 *     execute {
 *         ExampleFingerprint.method.returnEarly()
 *
 *         document("AndroidManifest.xml").use { document -> }
 *     }
 * }
 * ```
 *
 * @param name The name of the patch.
 * If null, the patch is named "Patch" and will not be loaded by [PatchLoader].
 * @param description The description of the patch.
 * @param default Whether the patch is enabled by default.
 * @param block The block to build the patch.
 *
 * @return The created [Patch].
 */
fun patch(
    name: String? = null,
    description: String? = null,
    default: Boolean = true,
    block: PatchDefinition.() -> Unit = {}
): Patch = PatchDefinition(name, description, default).buildPatch(block)

/**
 * An exception thrown when patching.
 *
 * @param errorMessage The exception message.
 * @param cause The corresponding [Throwable].
 */
class PatchException(errorMessage: String?, cause: Throwable?) : Exception(errorMessage, cause) {
    constructor(errorMessage: String) : this(errorMessage, null)
    constructor(cause: Throwable) : this(cause.message, cause)
}

/**
 * A result of executing a [Patch].
 *
 * @param patch The [Patch] that was executed.
 * @param exception The [PatchException] thrown, if any.
 */
class PatchResult internal constructor(val patch: Patch, val exception: PatchException? = null)

/**
 * A loader for patches.
 *
 * Loads unnamed patches from JAR or DEX files declared as public static fields
 * or returned by public static and non-parametrized methods.
 * Only the classes that the [PatchClassIndex] of a bundle names are searched, or all its classes
 * if it has no index.
 *
 * @param byPatchesFile The patches associated by the patches file they were loaded from.
 */
@Suppress("JavaDefaultMethodsNotOverriddenByDelegation")
sealed class PatchLoader(
    val byPatchesFile: Map<File, Set<Patch>>
) : Set<Patch> by byPatchesFile.values.flatten().toSet() {
    /**
     * @param patchesFiles A set of JAR or DEX files to load the patches from.
     * @param getBinaryClassNames A function that returns the binary names of all classes accessible by the class loader.
     * Only called for a patches file without a [PatchClassIndex].
     * @param classLoader The [ClassLoader] to use for loading the classes.
     */
    constructor(
        patchesFiles: Set<File>,
        getBinaryClassNames: (patchesFile: File) -> List<String>,
        classLoader: ClassLoader
    ) : this(classLoader.loadPatches(patchesFiles, getBinaryClassNames))

    /**
     * A [PatchLoader] for JAR files.
     *
     * @param patchesFiles The JAR files to load the patches from.
     *
     * @constructor Create a new [PatchLoader] for JAR files.
     */
    class Jar(patchesFiles: Set<File>) :
        PatchLoader(
            patchesFiles,
            ::classFileNames,
            URLClassLoader(patchesFiles.map { it.toURI().toURL() }.toTypedArray())
        )

    /**
     * A [PatchLoader] for [Dex] files.
     *
     * @param patchesFiles The DEX files to load the patches from.
     * @param optimizedDexDirectory The directory to store optimized DEX files in.
     * This parameter is deprecated and has no effect since API level 26.
     *
     * @constructor Create a new [PatchLoader] for [Dex] files.
     */
    class Dex(patchesFiles: Set<File>, optimizedDexDirectory: File? = null) :
        PatchLoader(
            patchesFiles,
            { patchBundle ->
                // A bundle ships its classes as class files too, which name them without reading the DEX
                classFileNames(patchBundle).ifEmpty {
                    val tempDir = Files.createTempDirectory("morphe-extracted-patches").toFile()
                    try {
                        DexReadWrite.readMultidexFileFromZip(patchBundle, tempDir).use { readResult ->
                            readResult.dexFile.classes
                                .map { classDef ->
                                    classDef.type.substring(1, classDef.length - 1)
                                }
                        }
                    } finally {
                        // The extracted DEX only serves to list class names, and the class loader
                        // reads the bundle itself, so nothing needs it once the mappings are closed
                        tempDir.deleteRecursively()
                    }
                }
            },
            DexClassLoader(
                patchesFiles.joinToString(File.pathSeparator) { it.absolutePath },
                optimizedDexDirectory?.absolutePath,
                null,
                this::class.java.classLoader
            )
        )

    // Companion object required for unit tests.
    private companion object {
        private val logger = Logger.getLogger(PatchLoader::class.java.name)

        /**
         * The newest class file version patches can be compiled for, which is that of Java 21.
         * Morphe Desktop runs on Java 21 or newer, and Morphe Manager runs patches in an embedded Java 25 VM.
         */
        private const val MAX_CLASS_FILE_VERSION = 65

        /**
         * The most classes named when a bundle has classes that are too new.
         */
        private const val MAX_NAMED_CLASSES = 10

        val Class<*>.isPatch get() = Patch::class.java.isAssignableFrom(this)

        /**
         * The binary names of the classes [patchesFile] holds as class files. Classes under
         * META-INF/versions/ are never loaded, and a module-info is no class, so they are left out.
         */
        private fun classFileNames(patchesFile: File): List<String> = JarFile(patchesFile).use { jar ->
            jar.entries().asSequence()
                .filter { it.name.endsWith(".class") && !it.name.startsWith("META-INF/versions/") }
                .map { it.name.substringBeforeLast('.').replace('/', '.') }
                .filter { it != "module-info" }
                .toList()
        }

        /**
         * Public static fields that are patches.
         */
        private val Class<*>.patchFields
            get() = fields.filter { field ->
                field.type.isPatch && field.canAccess()
            }.map { field ->
                field.get(null) as Patch
            }

        /**
         * Public static and non-parametrized methods that return patches.
         */
        private val Class<*>.patchMethods
            get() = methods.filter { method ->
                method.returnType.isPatch && method.parameterCount == 0 && method.canAccess()
            }.map { method ->
                method.invoke(null) as Patch
            }

        /**
         * Names the unnamed patches that static fields of the class hold after the property, see
         * [Patch.declaredAs]. Private fields too, as that is how most dependencies are declared. Only
         * for a class that is initialized already, which reading a field of it would otherwise do.
         */
        private fun Class<*>.nameUnnamedPatches() = declaredFields.forEach { field ->
            if (!field.type.isPatch || !Modifier.isStatic(field.modifiers)) return@forEach

            field.isAccessible = true
            val patch = field.get(null) as? Patch ?: return@forEach
            if (patch.name == null && patch.declaredAs == null) patch.declaredAs = "$sourceName.${field.name}"
        }

        /**
         * Loads unnamed patches declared as public static fields
         * or returned by public static and non-parametrized methods.
         * Each patch remembers the patch bundle it was loaded from, see [Patch.bundle],
         * and so do its dependencies that are not loaded themselves, such as unnamed patches.
         *
         * @param patchesFiles The patches files to load the patches from.
         * @param getBinaryClassNames A function that returns the binary names of all classes of a patches file,
         * to search the classes of a patches file that has no [PatchClassIndex].
         *
         * @return The loaded patches associated by the patches file.
         */
        private fun ClassLoader.loadPatches(
            patchesFiles: Set<File>,
            getBinaryClassNames: (patchesFile: File) -> Collection<String>
        ) = patchesFiles.associateWith { patchesFile ->
            val bundle = PatchBundleInfo.read(patchesFile)
            val index = PatchClassIndex.read(patchesFile)
            // Before any class is loaded, as this VM may not be able to load them.
            // An index declares the newest class file version, so the class files are only read
            // to name those that are too new.
            if (index == null || index.maxClassFileVersion > MAX_CLASS_FILE_VERSION) {
                checkClassFileVersions(bundle)
            }

            val binaryClassNames = index?.classNames ?: getBinaryClassNames(patchesFile)
            binaryClassNames.asSequence().distinct().mapNotNull { name ->
                // An error can be of a class this one needs, such as a superclass only a newer patcher has.
                val failure = try {
                    return@mapNotNull loadClass(name)
                } catch (e: ClassNotFoundException) {
                    e
                } catch (e: NoClassDefFoundError) {
                    e
                }
                // The patches the class should hold would be missing without notice. An index names only
                // classes that hold patches, while any other class of the bundle may hold none.
                if (index != null) {
                    throw PatchException(
                        "Patch bundle $bundle (${bundle.file}) names the class $name in its patch class index, " +
                            "but the class cannot be loaded",
                        failure
                    )
                }
                logger.log(
                    Level.WARNING,
                    "Cannot load the class $name of patch bundle $bundle (${bundle.file}), " +
                        "so any patches it holds are missing",
                    failure
                )
                null
            }.flatMap { patchClass ->
                (patchClass.patchFields + patchClass.patchMethods).also { patches ->
                    if (patches.isNotEmpty()) patchClass.nameUnnamedPatches()
                }
            }.filter {
                it.name != null
            }.onEach {
                it.bundle = bundle
                it.assignBundleToDependencies(bundle)
            }.toSet()
        }.also { checkUniversalPatchDefaults(it.values.flatten()) }

        /**
         * Fails if a class of the bundle is compiled for a newer Java version than [MAX_CLASS_FILE_VERSION],
         * even if this VM can load it, so that a bundle loads the same in every Morphe host.
         * Bundles loaded from DEX files are checked too, because their classes are loaded
         * from the class files when patching in Morphe Manager.
         * Classes under META-INF/versions/ are never loaded, so they are not checked.
         * If the bundle cannot be read, then it is not checked.
         */
        private fun checkClassFileVersions(bundle: PatchBundleInfo) {
            val tooNew = try {
                ZipFile(bundle.file).use { zip ->
                    zip.entries().asSequence().filter { entry ->
                        entry.name.endsWith(".class") && !entry.name.startsWith("META-INF/versions/")
                    }.mapNotNull { entry ->
                        val version = zip.getInputStream(entry).use { it.classFileVersion() }
                        if (version != null && version > MAX_CLASS_FILE_VERSION) entry.name to version else null
                    }.toList()
                }
            } catch (exception: IOException) {
                logger.log(Level.WARNING, "Failed to read the class files of the patch bundle ${bundle.file}", exception)
                return
            }
            if (tooNew.isEmpty()) return

            fun javaVersion(classFileVersion: Int) = classFileVersion - 44

            val message = buildString {
                appendLine(
                    "Patch bundle $bundle (${bundle.file}) has classes compiled for a newer Java version than " +
                        "Java ${javaVersion(MAX_CLASS_FILE_VERSION)}, which not every Morphe app can load. " +
                        "Compile the patches and the dependencies they bundle for " +
                        "Java ${javaVersion(MAX_CLASS_FILE_VERSION)} or older:"
                )
                tooNew.take(MAX_NAMED_CLASSES).forEach { (name, version) ->
                    appendLine("  - $name (Java ${javaVersion(version)}, class file version $version)")
                }
                if (tooNew.size > MAX_NAMED_CLASSES) appendLine("  ... and ${tooNew.size - MAX_NAMED_CLASSES} more")
            }.trimEnd()

            throw PatchException(message)
        }

        /**
         * The major version of the class file this stream reads, or null if it does not read a class file.
         */
        private fun InputStream.classFileVersion(): Int? {
            // The magic number, then the minor and the major version.
            // Read by hand, because readNBytes(Int) needs Android 13.
            val header = ByteArray(8)
            var read = 0
            while (read < header.size) {
                val count = read(header, read, header.size - read)
                if (count < 0) return null
                read += count
            }

            val buffer = ByteBuffer.wrap(header)
            if (buffer.int != 0xCAFEBABE.toInt()) return null
            return buffer.getShort(6).toInt() and 0xFFFF
        }

        /**
         * Fails if universal patches are declared with default true and
         * [PatcherBehavior.STRICT_UNIVERSAL_PATCH_DEFAULT] applies to them.
         * Otherwise, they are warned about and load with default false.
         */
        private fun checkUniversalPatchDefaults(patches: Collection<Patch>) {
            val misdeclared = mutableSetOf<Patch>()
            patches.forEachRecursively { if (it.declaredUniversalWithDefault) misdeclared += it }
            if (misdeclared.isEmpty()) return

            val behavior = PatcherBehavior.STRICT_UNIVERSAL_PATCH_DEFAULT
            val fails = behavior in resolvePatcherBehaviors(null, misdeclared, logger, listOf(behavior))

            val message = buildString {
                append("Universal patches must be declared with default false")
                if (!fails) append(", so they are loaded with default false")
                appendLine(":")
                misdeclared.groupBy { it.bundle }.forEach { (bundle, patches) ->
                    appendLine("  ${bundle ?: "Unknown patch bundle"}${bundle?.let { " (${it.file})" } ?: ""}")
                    patches.forEach { patch ->
                        appendLine("    - \"$patch\"${patch.declaredAt?.let { " declared at $it" } ?: ""}")
                    }
                }
            }.trimEnd()

            if (fails) throw PatchException(message)
            logger.warning(message)
        }

        /**
         * Dependencies are built with the patch that depends on them, unless they are loaded from
         * a bundle themselves. Otherwise, they would count as built for an unknown version.
         */
        private fun Patch.assignBundleToDependencies(bundle: PatchBundleInfo) {
            dependencies.forEach { dependency ->
                if (dependency.name == null || dependency.bundle == null) {
                    if (dependency.bundle == bundle) return@forEach
                    dependency.bundle = bundle
                    dependency.assignBundleToDependencies(bundle)
                }
            }
        }

        private fun Member.canAccess() = Modifier.isStatic(modifiers) && Modifier.isPublic(modifiers)
    }
}

/**
 * Loads patches from JAR files declared as public static fields
 * or returned by public static and non-parametrized methods.
 * Patches with no name are not loaded.
 *
 * @param patchesFiles The JAR files to load the patches from.
 *
 * @return The loaded patches.
 */
fun loadPatchesFromJar(patchesFiles: Set<File>) =
    PatchLoader.Jar(patchesFiles)

/**
 * Loads patches from DEX files declared as public static fields
 * or returned by public static and non-parametrized methods.
 * Patches with no name are not loaded.
 *
 * @param patchesFiles The DEX files to load the patches from.
 *
 * @return The loaded patches.
 */
fun loadPatchesFromDex(patchesFiles: Set<File>, optimizedDexDirectory: File? = null) =
    PatchLoader.Dex(patchesFiles, optimizedDexDirectory)
