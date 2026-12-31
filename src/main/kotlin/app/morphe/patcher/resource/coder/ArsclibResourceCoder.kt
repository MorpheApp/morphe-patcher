/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.coder

import app.morphe.patcher.PackageMetadata
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherProgress
import app.morphe.patcher.PatcherResult
import app.morphe.patcher.PatcherTask
import app.morphe.patcher.StagedProgress
import app.morphe.patcher.apk.ApkUtils
import app.morphe.patcher.apk.ApkUtils.writeAlignedApk
import app.morphe.patcher.apk.CompressedDexFiles
import app.morphe.patcher.apk.CopiedEntries
import app.morphe.patcher.apk.DexArchiveWriter
import app.morphe.patcher.apk.compressedEntry
import app.morphe.patcher.apk.longVersionCode
import app.morphe.patcher.apk.resolveVersionName
import app.morphe.patcher.apk.usesEmbeddedDex
import app.morphe.patcher.logging.PhaseTimings
import app.morphe.patcher.logging.measure
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.profile.BaselineProfile
import app.morphe.patcher.resource.CpuArchitecture
import app.morphe.patcher.resource.PathMap
import app.morphe.patcher.resource.PathPatterns
import app.morphe.patcher.resource.PublicIds
import app.morphe.patcher.resource.PublicXmlIds
import app.morphe.patcher.resource.PublicXmlManager
import app.morphe.patcher.resource.TablePublicIds
import app.morphe.patcher.resource.ResourceMode
import app.morphe.patcher.resource.UncompressedFiles
import app.morphe.patcher.resource.writeJson
import app.morphe.patcher.resource.processor.AaptMacroProcessor
import app.morphe.patcher.resource.processor.PackageRenamingProcessor
import app.morphe.patcher.resource.processor.ResourceIdProcessor
import app.morphe.patcher.resource.processor.StringsXmlEscapeProcessor
import app.morphe.patcher.resource.processor.StringsXmlSanitizeProcessor
import app.morphe.patcher.resource.processor.StringsXmlUnEscapeProcessor
import app.morphe.patcher.resource.processor.stringElementOf
import app.morphe.patcher.resource.utf8Writer
import app.morphe.patcher.resource.xml.MANIFEST_PATH
import app.morphe.patcher.resource.xml.ResourceXmlHost
import app.morphe.patcher.resource.xml.ResourceXmlStore
import app.morphe.patcher.resource.xml.TextXmlDocument
import app.morphe.patcher.resource.xml.XmlValueException
import app.morphe.patcher.resource.xml.writeDocument
import app.morphe.patcher.runTask
import app.morphe.patcher.xml.ResourceXml
import app.morphe.patcher.xml.XmlElement
import app.morphe.patcher.util.FileUtils.safelyDelete
import app.morphe.patcher.util.FileUtils.safelyMoveTo
import app.morphe.patcher.util.closeAll
import app.morphe.patcher.util.forEachInParallel
import app.morphe.patcher.util.joinUninterruptibly
import com.reandroid.apk.ApkModule
import com.reandroid.apk.ApkModuleRawDecoder
import com.reandroid.apk.ApkModuleXmlDecoder
import com.reandroid.apk.ApkModuleXmlEncoder
import com.reandroid.apk.ApkUtil
import com.reandroid.apk.UncompressedFiles as ApkUncompressedFiles
import com.reandroid.apk.xmlencoder.XMLEncodeSource
import com.reandroid.archive.Archive
import com.reandroid.archive.ArchiveFile
import com.reandroid.archive.BlockInputSource
import com.reandroid.archive.FileInputSource
import com.reandroid.archive.InputSource
import com.reandroid.archive.block.ApkSignatureBlock
import com.reandroid.archive.io.InflatingInputStream
import com.reandroid.archive.io.ZipFileInput
import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.coder.xml.XmlCoder
import com.reandroid.arsc.io.ReadProgress
import com.reandroid.arsc.value.ResConfig
import com.reandroid.identifiers.TableIdentifier
import com.reandroid.xml.XMLFactory
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.logging.Level
import java.util.zip.CRC32
import java.util.logging.Logger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime
import kotlin.concurrent.thread

/**
 * A mobile country code and a mobile network code are three digits, so a device never reports one
 * above 999. A patch that adds a resource configuration the app must never select on its own uses
 * a code of this range for one of the two.
 */
internal val PATCH_MOBILE_CODES = 1000..9999

/**
 * Set to `true` to rebuild the resource table from every decoded values file instead of encoding
 * only the resources patches changed into the table of the input APK.
 */
internal const val FULL_RESOURCE_ENCODE_PROPERTY = "morphe.patcher.fullResourceEncode"

/** The stages [PatcherTask.DECODING_RESOURCES] counts, in the bytes each table is read in. */
private enum class DecodingStage { TABLE, FRAMEWORK }

/** The stages [PatcherTask.COMPILING_RESOURCES] counts, in the files each goes through. */
private enum class CompilingStage { PREPARING, UNESCAPING, EXPANDING_MACROS, GENERATING_IDS, ENCODING }

/**
 * The heap below which the parsed resource table is not kept between the resource id lookups of
 * fingerprints and the encoding of the resources. A VM with a heap of 1 GB reports a bit less.
 */
private const val RETAINED_TABLE_MIN_HEAP = 960L * 1024 * 1024

/**
 * A resource table that uses sparse entries cannot be read below Android 8.
 */
internal const val SPARSE_ENTRIES_MIN_SDK = 26

/**
 * Holds the resource configurations of patches while the rest of the table is built.
 * Outside the directories the encoder scans, so that it never sees them.
 */
private const val PATCHED_CONFIGURATIONS_DIRECTORY = "patched-configurations"

/**
 * Holds root files a patch changed while the resource apk is built. Outside the directories the
 * encoder scans, so they travel through the other-files route only, instead of being compressed
 * into resources.apk as well.
 */
private const val PATCHED_ROOT_DIRECTORY = "patched-root"

/**
 * Holds what patches staged in raw mode, while every resource is decoded after all.
 */
private const val RAW_ROOT_DIRECTORY = "raw-root"

/**
 * Holds what patches wrote to values files before they were decoded, while those are decoded to be
 * merged with it.
 */
private const val PENDING_MERGE_DIRECTORY = "pending-merge"

private const val IDS_XML = "res/values/ids.xml"

/**
 * Stands in the snapshot for a file that was never decoded as it is now: one a patch deleted without it
 * being decoded, so that it reads as deleted, or one merged with what a patch wrote before it was decoded,
 * so that it reads as changed.
 */
private val UNDECODED_SNAPSHOT = ArsclibResourceCoder.FileSnapshot(FileTime.fromMillis(0), FileTime.fromMillis(0), -1, null)

/** The one archive directory left unstaged, because it dominates the APK's size. */
private const val NATIVE_LIBRARY_DIRECTORY = "lib"
private val DEX_ENTRY_NAME = Regex("classes\\d*\\.dex")

/**
 * @param fullResourceEncode Whether to rebuild the resource table from every decoded values file
 * instead of encoding only the resources patches changed into the table of the input APK.
 * @param retainsInputModule Whether the heap can afford to keep the parsed resource table until the resources
 * are encoded.
 */
internal class ArsclibResourceCoder(
    internal val workingDir: File,
    internal val apkFile: File,
    private val keepArchitectures: Set<CpuArchitecture> = emptySet(),
    private val fullResourceEncode: Boolean = System.getProperty(FULL_RESOURCE_ENCODE_PROPERTY).toBoolean(),
    private val progress: PatcherProgress? = null,
    private val retainsInputModule: Boolean = Runtime.getRuntime().maxMemory() >= RETAINED_TABLE_MIN_HEAP
) : ResourceCoder {
    private val logger = Logger.getLogger(ArsclibResourceCoder::class.java.name)

    internal val packageDirectories = mutableMapOf<String, File>()
    internal val otherResourcesRootDirectory = workingDir.resolve("root")
    internal val modifiedResResources = mutableSetOf<File>()
    internal val modifiedBinaryResources = mutableSetOf<File>()

    /**
     * Set of file paths (relative to the APK root e.g: "lib/armeabi-v7a/libfoo.so")
     * that existed at decode time but no longer exist on disk after patches and
     * other transformations have run. Populated by [detectFileChanges] and returned
     * by [getDeletedFiles] so [ApkUtils.applyTo] can exclude them from the rebuilt APK.
     */
    internal val deletedFiles = mutableSetOf<String>()

    /**
     * Archive entry names of decoded resource files under `res/` a patch deleted. The entries
     * of the table that named them are emptied, and the archive entries are not carried over.
     */
    internal val deletedResourceFiles = mutableSetOf<String>()

    /** Decoded values files a patch deleted, whose resources are gone from their configuration. */
    internal val deletedValuesFiles = mutableSetOf<File>()

    /**
     * Snapshot of file metadata and identity captured after decoding resources.
     * High-resolution timestamps and file keys improve same-size change detection when the filesystem exposes
     * distinguishable metadata, without rereading every decoded resource payload.
     *
     * @param checksum The CRC32 of the content, recorded for files decoded on request. A patch typically
     * edits such a file right after it was decoded, within one tick of the file system's timestamp clock,
     * so an edit that keeps the size leaves every other attribute as it was.
     */
    internal class FileSnapshot(
        val creationTime: FileTime,
        val lastModified: FileTime,
        val size: Long,
        val fileKey: Any?,
        val checksum: Long? = null
    )
    internal var fileSnapshotCache: MutableMap<String, FileSnapshot> = mutableMapOf()

    /**
     * Native libraries are left in the input APK instead of being staged to disk:
     * [reuseUnchangedArchiveEntries] carries them into the compiled resource APK without extraction.
     * They are extracted through [getFile] only when requested. Other root entries are staged
     * during decode so patches can find them by walking the directory.
     */
    private val lazilyExtractedRootFiles = mutableMapOf<String, ExtractedRootFile>()

    /** Relocated root files, mapped to the archive entry name they must be written back as. */
    private val relocatedRootFiles = mutableMapOf<String, String>()

    /**
     * Content of a root entry as extracted, for detecting whether a patch went on to change it.
     * Length is compared alongside the hash, which is [java.util.Arrays.hashCode] over the bytes:
     * fast and good enough to spot a patch's edit, but not a cryptographic digest.
     */
    internal data class ExtractedRootFile(val length: Long, val hash: Int)

    /**
     * Files are keyed by a canonical path string rather than by [File], whose equality is a plain
     * path comparison and so misses when the same file is reached by a differently spelled path.
     */
    private fun pathKey(file: File) = file.absoluteFile.invariantSeparatorsPath

    /**
     * The working directory holds *alias* paths (readable, e.g. `res/drawable-mdpi/icon.png`)
     * while the archive holds *original* entry names (often obfuscated, e.g. `res/-5N.png`).
     * [PathMap.getAlias] maps archive name to on-disk alias; [PathMap.getOriginalName] maps back.
     * Everything that crosses that boundary goes through these two helpers.
     */
    private fun archiveNameOf(aliasedPath: String) = pathMap.getOriginalName(aliasedPath) ?: aliasedPath

    private fun aliasOf(archiveName: String) = pathMap.getAlias(archiveName) ?: archiveName

    /**
     * Native library entries removed by [stripNativeLibraries], as in-APK paths.
     * Held separately from [deletedFiles] because [detectFileChanges] clears that set.
     */
    private val strippedLibraries = mutableSetOf<String>()

    /**
     * Archive entries a patch deleted by name through [deleteFile] that are not decoded resources:
     * native libraries, or root entries a patch discovered with [listApkEntries]. Held apart from
     * [deletedFiles] for the same reason as [strippedLibraries].
     */
    private val deletedArchiveEntries = mutableSetOf<String>()

    /** Where an entry of the input APK lies in it, so it is read without parsing the archive again. */
    private class InputEntry(val offset: Long, val size: Long, val compressed: Boolean, val isFile: Boolean)

    /**
     * The entries of the input APK by name, directories included, in the order of the archive. Parsing
     * the archive of a large app takes long, and patches request its entries many times.
     */
    private val inputEntries: Map<String, InputEntry> by lazy {
        openedInputEntries ?: ArchiveFile(apkFile).use { it.inputEntries() }
    }

    /** What [inputEntries] returns if the input module was loaded before that, which parses the archive as well. */
    @Volatile
    private var openedInputEntries: Map<String, InputEntry>? = null

    private fun ArchiveFile.inputEntries(): Map<String, InputEntry> =
        iterator().asSequence().associateTo(LinkedHashMap(2 * size())) { entry ->
            entry.name to InputEntry(entry.fileOffset, entry.dataSize, entry.isCompressed, entry.isFile)
        }

    /** Entry names of the input APK, read once, since [deleteFile] is often called per entry. */
    private val apkEntryNames: Set<String> get() = inputEntries.keys

    /** Reads entries of the input APK, opening it once for all of them and one entry at a time. */
    private inline fun <T> readInputEntries(read: (ZipFileInput) -> T): T = ZipFileInput(apkFile).use(read)

    private inline fun <T> ZipFileInput.read(entry: InputEntry, read: (InputStream) -> T): T {
        val raw = getInputStream(entry.offset, entry.size)
        return (if (entry.compressed) InflatingInputStream(raw, DEFAULT_BUFFER_SIZE) else raw).use(read)
    }

    /** Paths that must be stored uncompressed regardless of what the input APK did. */
    private val uncompressedOverrides = mutableSetOf<String>()
    internal var pathMap: PathMap = PathMap.EMPTY

    /**
     * Decodes resources when patches request them, or null if every resource was decoded up front.
     */
    internal var onRequestDecoder: OnRequestDecoder? = null
        private set

    /**
     * Whether the public ids of a package are read from its resource table when resources are
     * decoded on request, instead of from the `public.xml` decoded from that table. Tests turn this
     * off to compare against the file.
     */
    internal var publicIdsFromTable = true

    /** Makes the incremental encoder fail after it changed the table, for tests of the fallback. */
    internal var failIncrementalForTest = false

    /**
     * Entries patches can request in a raw resource mode that extracts them on request, or null if
     * every entry was extracted up front.
     */
    private var rawEntriesOnRequest: Set<String>? = null

    /** How many files were decoded on request. */
    private var decodedOnRequestCount = 0

    /**
     * What was decoded up front, as [listDecodableFiles] lists it: package name to the paths of the
     * package, and the root entries under the empty name.
     */
    private var decodedUpFront: Map<String, List<String>> = emptyMap()

    /**
     * Whether the parsed resource table is kept even on a small heap, because files are decoded from it
     * when patches request them.
     */
    private var holdInputModule = false

    /**
     * Whether the input module is prepared the way the decoder of every resource prepares the module it
     * decodes, so that files decoded from it on request read the same.
     */
    private var validateResourceNames = false
    private var validatedModule: ApkModule? = null

    /**
     * Whether the manifest was decoded to text. When resources are decoded on request, it is decoded only
     * once something reads it as a file, and patches otherwise edit it in its binary form.
     */
    @Volatile
    private var manifestDecoded = false

    /**
     * The XML files patches opened as documents: compiled files and values files they changed are held
     * there until the APK is written, instead of being decoded to text.
     */
    internal val xmlStore = ResourceXmlStore(object : ResourceXmlHost {
        override val onRequestDecoder get() = this@ArsclibResourceCoder.onRequestDecoder
        override val packageName get() = packageInfo.packageName
        override fun aliasOf(path: String) = this@ArsclibResourceCoder.aliasOf(path)
        override fun file(path: String, packageName: String, copy: Boolean) = getFile(path, packageName, copy)
        override fun decodedManifest(): File {
            ensureManifestDecoded()
            return workingDir.resolve(MANIFEST_PATH)
        }
        override val manifestFile get() = workingDir.resolve(MANIFEST_PATH)
        override val manifestDecoded get() = this@ArsclibResourceCoder.manifestDecoded
        override fun onManifestWritten() {
            this@ArsclibResourceCoder.manifestDecoded = true
        }
        override fun isDeleted(file: File) = !file.exists() && pathKey(file) in fileSnapshotCache
        override fun markChanged(file: File) {
            fileSnapshotCache[pathKey(file)] = UNDECODED_SNAPSHOT
        }
        override fun decodeValues(decodablePackage: DecodablePackage, paths: List<String>) =
            decodeOnRequest(decodablePackage, paths)
        override fun onDocumentsClosed() = releaseInputModuleUnlessRetainable()
    })

    /**
     * Opens an XML file of the APK as a document, see [ResourceXmlStore.open].
     */
    override fun openXml(path: String, packageName: String?, copy: Boolean): ResourceXml? =
        xmlStore.open(path, packageName, copy)

    /**
     * Decodes the manifest to text, if resources are decoded on request, and it is not decoded yet. A
     * manifest a patch changed in its binary form is written out instead.
     */
    private fun ensureManifestDecoded() {
        val decoder = onRequestDecoder ?: return
        // The lock of the store, which reads the manifest under it.
        synchronized(xmlStore) {
            if (manifestDecoded) return
            if (!xmlStore.writeOutManifest()) decoder.decodeManifest()
            manifestDecoded = true
        }
    }

    /**
     * Recursively scan the working directory and build a map of file paths to their metadata.
     */
    internal fun buildFileSnapshot(): MutableMap<String, FileSnapshot> {
        val snapshot = mutableMapOf<String, FileSnapshot>()
        sequenceOf(workingDir.resolve("resources"), otherResourcesRootDirectory).forEach { dir ->
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                snapshot[pathKey(file)] = file.snapshot()
            }
        }
        return snapshot
    }

    /**
     * Compare the current file state against the cached snapshot to populate
     * [modifiedResResources] and [modifiedBinaryResources].
     */
    internal fun detectFileChanges() {
        modifiedResResources.clear()
        modifiedBinaryResources.clear()
        deletedFiles.clear()
        deletedResourceFiles.clear()
        deletedValuesFiles.clear()

        // Sorted, because walk order follows the file system, which is not stable on every one,
        // and new resource ids are numbered in the order of this set.
        packageDirectories.forEach { (_, packageDir) ->
            packageDir.resolve("res").walkTopDown().filter { it.isFile }.filter { file ->
                val relativePath = file.relativeTo(packageDir).invariantSeparatorsPath
                !excludedPaths.contains(relativePath) && file.differsFrom(fileSnapshotCache[pathKey(file)])
            }.sortedBy { it.invariantSeparatorsPath }.forEach { modifiedResResources.add(it) }
        }

        otherResourcesRootDirectory.walkTopDown().filter { it.isFile }.forEach { file ->
            val extracted = lazilyExtractedRootFiles[pathKey(file)]
            if (extracted != null) {
                // Extracted mid-run, so a timestamp comparison is unreliable here; compare the
                // content instead, length first since that settles most edits without a read.
                if (file.length() != extracted.length ||
                    file.contentHashStreaming() != extracted.hash
                ) modifiedBinaryResources.add(file)
                return@forEach
            }
            val cached = fileSnapshotCache[pathKey(file)]
            if (file.differsFrom(cached)) {
                modifiedBinaryResources.add(file)
            }
        }

        // Detect files that existed at decode time but are now removed.
        // These need to be communicated to applyTo() so that they're excluded from the rebuilt APK.
        val rootPathPrefix = otherResourcesRootDirectory.absoluteFile.invariantSeparatorsPath
        fileSnapshotCache.keys.forEach { key ->
            if (File(key).exists()) return@forEach
            val deleted = File(key)
            packageDirectories.values.firstNotNullOfOrNull { deleted.archivePathRelativeToOrNull(it) }?.let {
                if (ApkUtil.isValuesDirectoryName(deleted.parentFile.name, true)) deletedValuesFiles += deleted
                else deletedResourceFiles += it
            }
            if (key.startsWith("$rootPathPrefix/")) {
                // Snapshot keys are absolute while the working directory may be relative
                // (PatcherConfig defaults it to one), and relativising across that throws.
                // The prefix has already matched, so take the remainder of the key.
                val relativePath = key.removePrefix("$rootPathPrefix/")
                // applyTo matches against archive entry names, not on-disk aliases.
                deletedFiles += archiveNameOf(relativePath)
            }
        }
    }

    // Exclude these files from being tracked by modification/adding to prevent issues during resource encoding.
    private val excludedPaths = setOf(
        "AndroidManifest.xml",
        "res/values/public.xml",
        "res/values/ids.xml"
    )

    class PackageInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: String,
        // Null when the manifest declares none of compileSdkVersion, platformBuildVersionCode or
        // targetSdkVersion, as old APKs that only carry minSdkVersion do. ARSCLib then loads its
        // latest framework by itself.
        val frameworkVersion: Int?,
        val signatureBlock: ApkSignatureBlock?,
        val usesEmbeddedDex: Boolean,
        // Null if the manifest declares none or names a preview release by its codename.
        val minSdkVersion: Int?
    )

    /**
     * `android:extractNativeLibs` as the input APK declares it. Libraries are not rebuilt into
     * resources.apk anymore, so if a patch flips this the target's own libraries would keep the
     * old compression. [routeNativeLibrariesIfCompressionChanged] handles that case.
     */
    private var originalExtractNativeLibs: Boolean? = null

    /**
     * The files the input APK stores uncompressed, when resources are decoded on request. The decoder of every
     * resource writes them to the working directory instead.
     */
    private var uncompressedInputFiles: ApkUncompressedFiles? = null

    /** `android:extractNativeLibs` as the patched manifest declares it, once [extractsNativeLibraries] read it. */
    private var patchedExtractNativeLibs: Boolean? = null

    /** Read once from the module the input APK is first loaded into. */
    @Volatile
    private var packageInfoOrNull: PackageInfo? = null

    private val packageInfo: PackageInfo
        // Read without waiting for the resources that are being cataloged in the background.
        get() = packageInfoOrNull ?: loadPackageInfo()

    @Synchronized
    private fun loadPackageInfo(): PackageInfo {
        packageInfoOrNull?.let { return it }
        // The module loaded to read the manifest is kept as the input module, so the APK is opened once.
        // Reading the manifest does not parse the resource table, which is parsed when first accessed.
        val timings = PhaseTimings(logger, "startup")
        val module = inputModule ?: loadInputModule(timings, timings)
        // Only an APK without a manifest has none yet, and reading it fails as it always did.
        return (packageInfoOrNull ?: readPackageInfo(module, timings)).also { timings.log() }
    }

    private fun readPackageInfo(module: ApkModule, timings: PhaseTimings) = timings.measure("manifest") {
        val manifest = module.androidManifest
        originalExtractNativeLibs = manifest.isExtractNativeLibs
        PackageInfo(
            manifest.packageName,
            // Parses the resource table if the name is kept there, which few apps do.
            manifest.resolveVersionName(module::getTableBlock).orEmpty(),
            manifest.longVersionCode().toString(),
            // Read before the preferred framework is set, which this would return.
            module.androidFrameworkVersion,
            module.apkSignatureBlock,
            manifest.usesEmbeddedDex(),
            manifest.minSdkVersion
        ).also { packageInfoOrNull = it }
    }

    /**
     * The input APK with its resource table parsed, shared by the resource id lookups of
     * fingerprints and the incremental encoder, which builds the output from it. Parsing the
     * table of a large app takes over a second on a phone, so it is done once and kept until
     * [close].
     */
    private var inputModule: ApkModule? = null

    /** The timings of cataloging the resources to decode on request, while they are being cataloged. */
    private var catalogTimings: PhaseTimings? = null

    /**
     * Loads the input APK and keeps it as [inputModule]. The package info is read from the first
     * module loaded, before anything changes it.
     *
     * @param timings The timings the load is measured in.
     * @param startupTimings The timings reading the package info is measured in, which the caller logs,
     * or null to measure it in timings of its own, logged here.
     */
    @Synchronized
    private fun loadInputModule(timings: PhaseTimings?, startupTimings: PhaseTimings?): ApkModule {
        val module = timings.measure("loadApk") {
            val archive = ArchiveFile(apkFile)
            if (openedInputEntries == null) openedInputEntries = archive.inputEntries()
            ApkModule(ApkUtil.DEF_MODULE_NAME, archive.createZipEntryMap()).apply {
                apkSignatureBlock = archive.apkSignatureBlock
                setCloseable(archive)
            }
        }
        try {
            if (module.hasAndroidManifest()) {
                val info = packageInfoOrNull ?: if (startupTimings != null) {
                    readPackageInfo(module, startupTimings)
                } else {
                    PhaseTimings(logger, "startup").let { own -> readPackageInfo(module, own).also { own.log() } }
                }
                info.frameworkVersion?.let { version ->
                    catalogTimings.measure("framework") { module.setPreferredFramework(version) }
                }
            }
        } catch (throwable: Throwable) {
            module.close()
            throw throwable
        }
        inputModule = module
        return module
    }

    @Synchronized
    private fun inputModule(): ApkModule = (inputModule ?: loadInputModule(catalogTimings, null)).also { module ->
        // Names that are not valid resource names are renamed, as the decoder of every resource does.
        // The incremental encoder gives the output those same names from public.xml, so encoding into a
        // table that already has them changes nothing.
        if (validateResourceNames && validatedModule !== module) {
            // The pool keeps its order, as in the incremental encoder, so the new names go at its end.
            module.tableBlock?.forEach { it.specStringPool.isKeepStringOrder = true }
            catalogTimings.measure("validateNames") {
                // The decoder would also remove the names nothing refers to anymore, which moves every
                // name after them and changes the key of nearly every entry in the table. They are left
                // in place instead, as nothing refers to them.
                module.tableBlock?.let { tableBlock -> TableIdentifier().apply { load(tableBlock) }.validateSpecNames() }
            }
            validatedModule = module
        }
    }

    /** Hands the module over to a consumer that changes it, so no lookup uses it afterward. */
    @Synchronized
    private fun takeInputModule(): ApkModule = inputModule().also {
        inputModule = null
        validatedModule = null
        onRequestDecoder?.releaseModule()
    }

    /**
     * Releases the parsed table unless the heap can afford to hold it until the resources are
     * encoded. It is parsed again then, which costs about a second on a phone, while holding the
     * table of a large app through the DEX compilation costs a few hundred megabytes right
     * where small heaps run out.
     */
    @Synchronized
    private fun releaseInputModuleUnlessRetainable() {
        if (holdInputModule || xmlStore.hasOpenDocuments || retainsInputModule) return
        inputModule?.close()
        inputModule = null
        // Closing keeps the parsed table, so no reference to the module may remain for it to be freed.
        validatedModule = null
        onRequestDecoder?.releaseModule()
    }

    private fun readPathMap(): PathMap {
        val pathMapJsonFile = workingDir.resolve("path-map.json")
        return if (pathMapJsonFile.exists()) {
            PathMap(pathMapJsonFile.readText(Charsets.UTF_8))
        } else {
            PathMap.EMPTY
        }
    }

    override fun getPackageMetadata(): PackageMetadata {
        return PackageMetadata(
            packageInfo.packageName,
            packageInfo.versionName,
            packageInfo.versionCode,
            packageInfo.signatureBlock,
            usesEmbeddedDex = packageInfo.usesEmbeddedDex,
            minSdkVersion = packageInfo.minSdkVersion
        )
    }

    override fun decodeRaw(onRequest: Boolean): PackageMetadata =
        progress.runTask(PatcherTask.EXTRACTING_RESOURCES) { decodeRawResources(onRequest) }

    private fun decodeRawResources(onRequest: Boolean): PackageMetadata {
        if (onRequest) {
            // Nothing is staged up front: getFile and decode extract what patches ask for.
            otherResourcesRootDirectory.mkdirs()
            rawEntriesOnRequest = apkEntryNames.filterTo(HashSet()) { name ->
                !name.endsWith("/") && name != "AndroidManifest.xml" && name != "resources.arsc" &&
                        !name.startsWith("res/") && stagesRootEntry(name)
            }
            fileSnapshotCache = mutableMapOf()
            pathMap = PathMap.EMPTY
            return getPackageMetadata()
        }

        ApkModule.loadApkFile(apkFile).use { apkModule ->
            val rawDecoder = ApkModuleRawDecoder(apkModule)

            rawDecoder.setDexDecoder { _, _ -> }
            rawDecoder.dexProfileDecoder = null
            rawDecoder.decode(workingDir)
        }

        // Build a snapshot of all file metadata after decoding, so we can detect
        // which files are added or modified when it's time to encode.
        fileSnapshotCache = buildFileSnapshot()
        pathMap = readPathMap()
        decodedUpFront = listDecodedUpFront(includeResources = false)

        return getPackageMetadata()
    }

    override fun decodeResources(onRequest: Boolean): PackageMetadata {
        val decoding = StagedProgress.of<DecodingStage>(progress, PatcherTask.DECODING_RESOURCES)
        catalogProgress = decoding
        try {
            return decodeAllOrOnRequest(onRequest).also { decoding.finish() }
        } finally {
            catalogProgress = null
        }
    }

    private fun decodeAllOrOnRequest(onRequest: Boolean): PackageMetadata {
        val timings = PhaseTimings(logger, "decode")
        // A full rebuild of the resource table needs every values file, so it decodes everything.
        if (onRequest && !fullResourceEncode && prepareDecodingOnRequest(timings)) return getPackageMetadata()

        // Files a patch extracted or added in raw mode are its work, and not what the decoder extracts.
        val rawRootFiles = workingDir.resolve(RAW_ROOT_DIRECTORY)
        if (rawEntriesOnRequest != null) otherResourcesRootDirectory.safelyMoveTo(rawRootFiles)
        rawEntriesOnRequest = null

        timings.measure("decodeAll") {
            // The decoder renames the resource files of the table it works on to the paths it writes
            // them under, so the module is not the one the encoder builds the output from.
            ApkModule.loadApkFile(apkFile).use { apkModule ->
                apkModule.setCountTableReading(true)
                val xmlDecoder = object : ApkModuleXmlDecoder(apkModule) {
                    override fun extractRootFiles(mainDirectory: File) {
                        var skipped = 0
                        apkModule.inputSources.forEach { source ->
                            if (!stagesRootEntry(source.alias)) {
                                addDecodedPath(source.alias)
                                skipped++
                            }
                        }
                        if (skipped != 0) logger.info("Leaving $skipped native library files in the input APK")
                        super.extractRootFiles(mainDirectory)
                    }
                }.also {
                    it.setKeepResPath(false)
                }

                xmlDecoder.setDexDecoder { _, _ -> }
                xmlDecoder.dexProfileDecoder = null
                // Decoded as in a new process, whatever setting an earlier run of this one left.
                XmlCoderSettings.withSetting(XmlCoderSettings.decoding()) { xmlDecoder.decode(workingDir) }

                // The decoder declares the package in public.xml only. Its package.json tells the
                // packages apart in the working directory, as the decoder on request writes it.
                apkModule.tableBlock.forEach { packageBlock ->
                    val dir = workingDir.resolve(TableBlock.DIRECTORY_NAME).resolve(packageBlock.buildDecodeDirectoryName())
                    dir.resolve(PackageBlock.FILE_NAME_JSON).writeJson(packageBlock.toJson(false, true))
                    packageDirectories[packageBlock.name] = dir
                }
            }

            StringsXmlSanitizeProcessor(
                { path, pkg -> getFile(path, pkg) },
                packageDirectories
            ).process()

            StringsXmlEscapeProcessor(
                { path, pkg -> getFile(path, pkg) },
                packageDirectories
            ).process()

            // Build a snapshot of all file metadata after decoding, so we can detect
            // which files are added or modified when it's time to encode.
            // Native libraries are not staged here, and patches also add files of their own, so
            // make sure the directory exists for both.
            otherResourcesRootDirectory.mkdirs()

            fileSnapshotCache = buildFileSnapshot()
            pathMap = readPathMap()
            decodedUpFront = listDecodedUpFront(includeResources = true)

            if (rawRootFiles.exists()) {
                rawRootFiles.walkTopDown().filter { it.isFile }.toList().forEach { file ->
                    file.safelyMoveTo(otherResourcesRootDirectory.resolve(file.relativeTo(rawRootFiles)))
                }
                rawRootFiles.safelyDelete()
            }
        }
        timings.log()

        return getPackageMetadata()
    }

    /** The thread [catalogInBackground] started, if any. */
    private var catalogThread: Thread? = null

    /** What [catalogInBackground] cataloged, until decoding on request uses it. */
    private var catalogedDecoder: OnRequestDecoder? = null

    /** The resource ids [catalogInBackground] read, until [resourceIds] returns them. */
    private var idsReadAhead: Map<String, Long>? = null

    /** What the progress of reading the resource table is reported to, once a patch waits for it. */
    @Volatile
    private var catalogProgress: StagedProgress<DecodingStage>? = null

    /**
     * Catalogs what can be decoded on another thread, which takes seconds for a large app on a phone, so that
     * it is done or well on its way when the first patch needs a resource. Whatever needs the resource table
     * waits for it, as the thread holds the lock of this coder. The resource ids are read after that, unless
     * something else got the lock first and has read them or changes the table.
     *
     * On a small heap the table is read only when it is needed, as patches may not use resources at all.
     */
    override fun catalogInBackground(): CompletableFuture<*> {
        if (fullResourceEncode || !retainsInputModule) return super.catalogInBackground()

        val cataloged = CompletableFuture<Unit>()
        // Nothing else may use the table until the thread has the lock.
        val locked = CountDownLatch(1)
        catalogThread = thread(isDaemon = true, name = "ResourceCatalog") {
            synchronized(this) {
                locked.countDown()
                try {
                    catalogedDecoder = catalog()
                } catch (throwable: Throwable) {
                    // The patch that needs the resources catalogs them again, and fails with the reason if it cannot.
                    logger.log(Level.WARNING, "Could not catalog the resources in the background", throwable)
                }
            }
            cataloged.complete(Unit)
            readIdsAhead()
        }
        locked.await()
        return cataloged
    }

    @Synchronized
    private fun readIdsAhead() {
        if (areIdsRead || inputModule == null) return
        try {
            idsReadAhead = readResourceIds()
        } catch (exception: Exception) {
            // The patch that needs the ids reads them again, and fails with the reason if it cannot.
            logger.log(Level.WARNING, "Could not read the resource ids in the background", exception)
        }
    }

    /**
     * Catalogs what can be decoded on request, which reads the resource table but decodes nothing.
     *
     * @return Null if the APK lacks a manifest or a resource table, which only the decoder of every
     * resource handles.
     */
    @Synchronized
    private fun catalog(): OnRequestDecoder? {
        val timings = PhaseTimings(logger, "catalog")
        catalogTimings = timings
        try {
            val module = inputModule()
            // The resource table is parsed when it is first accessed.
            module.setCountTableReading(true)
            val undecodable = try {
                timings.measure("table") {
                    !module.hasAndroidManifest() || !module.hasTableBlock() || module.tableBlock.size() == 0
                }
            } finally {
                module.setCountTableReading(false)
            }
            if (undecodable) return null

            validateResourceNames = true
            holdInputModule = true
            return OnRequestDecoder(workingDir, ::inputModule, timings)
        } finally {
            catalogTimings = null
            timings.log()
        }
    }

    /**
     * Prepares decoding resources when patches request them, from the catalog of what can be decoded.
     *
     * @return False if the APK lacks a manifest or a resource table, which only the decoder of every
     * resource handles.
     */
    @Synchronized
    private fun prepareDecodingOnRequest(timings: PhaseTimings): Boolean {
        val decoder = catalogedDecoder ?: catalog()
        catalogedDecoder = null
        if (decoder == null) {
            logger.info("Decoding all resources, the APK has no manifest or resource table to decode on request")
            return false
        }

        uncompressedInputFiles = timings.measure("uncompressed") { inputModule().uncompressedInputFiles() }
        // The manifest is decoded once something reads it as a file, see ensureManifestDecoded.

        timings.measure("mkdirs") {
            decoder.packages.values.forEach { decodablePackage ->
                packageDirectories[decodablePackage.name] = decodablePackage.directory
                // The directories exist as when every resource is decoded, so a patch can check for one or
                // write a file into one without decoding anything first.
                decodablePackage.directory.resolve("res").mkdirs()
                decodablePackage.paths.mapNotNullTo(HashSet()) { it.substringBeforeLast('/', "").ifEmpty { null } }
                    .forEach { decodablePackage.directory.resolve(it).mkdirs() }
            }
            otherResourcesRootDirectory.mkdirs()
        }

        pathMap = decoder.pathMap
        onRequestDecoder = decoder
        rawEntriesOnRequest = null

        logger.info("Decoding resources on request, ${decoder.size} files can be decoded")
        releaseInputModuleUnlessRetainable()
        timings.log()
        return true
    }

    /**
     * Counts the bytes of the resource table and of the framework table it links as they are parsed, for
     * [catalogProgress].
     */
    private fun ApkModule.setCountTableReading(count: Boolean) {
        fun stage(stage: DecodingStage) = if (!count) null else {
            ReadProgress { position, length -> catalogProgress?.report(stage, position.toLong(), length.toLong()) }
        }
        setTableReadProgress(stage(DecodingStage.TABLE))
        setFrameworkReadProgress(stage(DecodingStage.FRAMEWORK))
    }

    /**
     * Lists what the decoder of every resource decoded, from the snapshot it took.
     *
     * @param includeResources Whether the manifest and the resources were decoded, not only root entries.
     */
    private fun listDecodedUpFront(includeResources: Boolean): Map<String, List<String>> = buildMap {
        val rootPrefix = "${otherResourcesRootDirectory.absoluteFile.invariantSeparatorsPath}/"
        put("", fileSnapshotCache.keys.mapNotNull { key ->
            key.takeIf { it.startsWith(rootPrefix) }?.removePrefix(rootPrefix)?.takeUnless { it.startsWith("res/") }
        })

        if (!includeResources) return@buildMap
        packageDirectories.forEach { (packageName, packageDirectory) ->
            val resPrefix = "${packageDirectory.absoluteFile.invariantSeparatorsPath}/"
            put(packageName, listOf("AndroidManifest.xml") + fileSnapshotCache.keys.mapNotNull { key ->
                key.takeIf { it.startsWith("${resPrefix}res/") }?.removePrefix(resPrefix)
            })
        }
    }

    /**
     * Remove native library directories for architectures not in [keepArchitectures].
     * This is a no-op if [keepArchitectures] is empty.
     */
    internal fun stripNativeLibraries() {
        if (keepArchitectures.isEmpty()) return

        logger.info("Stripping libs (keeping architectures " +
                "${keepArchitectures.joinToString(", ") { it.arch }})")

        // Libraries are not staged on disk, so mark them for deletion from the rebuilt APK
        // instead of deleting extracted copies.
        apkEntryNames.filterTo(strippedLibraries, ::isStrippedLibrary)

        // A patch may have pulled one of these in; drop the staged copy so it is not re-added.
        otherResourcesRootDirectory.resolve(NATIVE_LIBRARY_DIRECTORY)
            .takeIf { it.exists() }
            ?.listFiles { dir ->
                dir.isDirectory && CpuArchitecture.valueOfOrNull(dir.name) !in keepArchitectures
            }?.forEach { it.safelyDelete() }

        logger.info("Stripped ${strippedLibraries.size} lib files")
    }

    /** Whether an entry is a native library for an architecture not in [keepArchitectures]. */
    private fun isStrippedLibrary(name: String) =
        keepArchitectures.isNotEmpty() && name.startsWith("$NATIVE_LIBRARY_DIRECTORY/") &&
            CpuArchitecture.valueOfOrNull(name.split("/")[1]) !in keepArchitectures

    /**
     * If a patch changed `android:extractNativeLibs`, the native libraries the target APK already
     * holds are compressed the old way. Stage them so they travel through the other-files route
     * and are re-added with the compression the new value calls for.
     */
    private fun routeNativeLibrariesIfCompressionChanged() {
        packageInfo // populates originalExtractNativeLibs
        // Absent means the platform default (true since API 23), so treat it as a value rather
        // than skipping: adding or removing the attribute is exactly the interesting case.
        val original = originalExtractNativeLibs ?: true
        val current = extractsNativeLibraries(ResourceMode.FULL)
        if (current == original) return

        logger.info("extractNativeLibs changed to $current, restaging native libraries")
        val staging = workingDir.resolve(PATCHED_ROOT_DIRECTORY)
        readInputEntries { apk ->
            inputEntries.forEach entries@{ (name, entry) ->
                if (!name.startsWith("$NATIVE_LIBRARY_DIRECTORY/") || !entry.isFile ||
                    name in strippedLibraries || name in deletedArchiveEntries) return@entries
                // Straight into the staging directory: these only need to reach the output,
                // no patch is going to read them.
                val destination = resolveInside(staging, name) ?: return@entries
                if (!destination.exists()) {
                    destination.parentFile?.mkdirs()
                    apk.read(entry) { input -> destination.outputStream().use { output -> input.copyTo(output) } }
                }
                if (destination.exists()) {
                    relocatedRootFiles[pathKey(destination)] = name
                    if (!current) uncompressedOverrides += name
                }
            }
        }
    }

    /**
     * `android:extractNativeLibs` as the patched manifest declares it. Without a decoded manifest,
     * as in [ResourceMode.RAW_ONLY], it is the value of the input APK, read with the package metadata
     * when patching starts.
     *
     * Only used after the patches are done, so the manifest is read once. Reading it again after the encoder
     * took the input module would parse the whole resource table again.
     */
    private fun extractsNativeLibraries(resourceMode: ResourceMode): Boolean {
        if (resourceMode != ResourceMode.FULL) return originalExtractNativeLibs ?: true
        return patchedExtractNativeLibs ?: xmlStore.readManifest { manifest ->
            manifest.elements("application").firstOrNull()?.attribute("android:extractNativeLibs")?.toBooleanStrictOrNull()
                ?: true
        }.also { patchedExtractNativeLibs = it }
    }

    /**
     * Move root files a patch changed out of the directory the encoder scans, so they are
     * written back through the other-files route rather than compressed into the resource apk as
     * well. Unchanged files a patch merely read are dropped, since the target APK still holds
     * them; unchanged files staged during decode are left in place for the encoder.
     */
    private fun relocateChangedRootFiles() {
        val staging = workingDir.resolve(PATCHED_ROOT_DIRECTORY)

        // An extraction a patch only read is already correct in the target apk.
        val changed = modifiedBinaryResources.mapTo(mutableSetOf()) { pathKey(it) }
        lazilyExtractedRootFiles.keys
            .filter { it !in changed }
            .forEach { File(it).safelyDelete() }

        modifiedBinaryResources.toList().forEach { file ->
            if (!file.exists()) return@forEach
            val aliased = file.relativeTo(otherResourcesRootDirectory).invariantSeparatorsPath
            val destination = staging.resolve(aliased)
            destination.parentFile?.mkdirs()
            file.safelyMoveTo(destination)
            relocatedRootFiles[pathKey(destination)] = archiveNameOf(aliased)
            modifiedBinaryResources -= file
        }
    }

    override fun encodeResources(outputDir: File, omitEntry: (String) -> Boolean): File =
        encodeResources(outputDir, omitEntry, null)

    /**
     * Encodes the resources into the module the APK is written from, and hands it to [writeModule], or
     * writes it to `resources.apk` in [outputDir] if that is null.
     *
     * @param writeModule Writes the finished module, which stays open until it returns.
     * @return The resource APK, which is only written if [writeModule] is null.
     */
    private fun encodeResources(
        outputDir: File,
        omitEntry: (String) -> Boolean,
        writeModule: ((ApkModule) -> Unit)?
    ): File {
        val outputApk = outputDir.resolve("resources.apk")
        // Compiling ends where writing the output begins, which the encoders reach on their own.
        val compiling = StagedProgress.of<CompilingStage>(progress, PatcherTask.COMPILING_RESOURCES)
        val write = { module: ApkModule ->
            compiling.finish()
            if (writeModule != null) {
                // Sorts the entries itself, once the DEX and other files are added.
                writeModule(module)
            } else {
                module.zipEntryMap.autoSortApkFiles()
                module.writeAlignedApk(outputApk)
            }
        }

        val timings = PhaseTimings(logger, "compile")

        // Several steps before the encoder read the table the encoder then takes. A small heap released it
        // while the DEX files were compiled, and parses it again only once.
        holdInputModule = onRequestDecoder != null

        timings.measure("stripLibs") { stripNativeLibraries() }

        // Resource splits a device has no use for, of other densities and languages, are left out while
        // the splits are merged (see TargetDevice), before the merged table this encodes exists.

        // Detect which files were added or modified since decoding.
        timings.measure("detectChanges") { detectFileChanges() }

        timings.measure("nativeLibs") { routeNativeLibrariesIfCompressionChanged() }
        timings.measure("relocateRoot") { relocateChangedRootFiles() }
        val tablePackages = packagesWithPublicIdsFromTable()
        timings.measure("bookkeeping") { prepareBookkeepingFiles(tablePackages) }
        compiling.finished(CompilingStage.PREPARING)

        val newPackageName = timings.measure("packageName") {
            xmlStore.readManifest { manifest -> manifest.root.attribute("package").orEmpty() }
        }
        val originalPackageName = packageInfo.packageName
        val packageRenamed = originalPackageName != newPackageName

        val incremental = !fullResourceEncode

        // The incremental encoder re-encodes only the files patches changed, so only those need
        // the processing the encoder expects. The full rebuild reads every file.
        // These look up files they found or create, so none of them asks to decode one.
        val unescaper = StringsXmlUnEscapeProcessor({ path, pkg -> getFile(path, pkg, false) }, packageDirectories)
        val renamer = PackageRenamingProcessor(
            { path, pkg -> getFile(path, pkg, false) },
            packageDirectories,
            originalPackageName,
            newPackageName
        )
        val changedFiles = modifiedResResources.toList()

        // The ids of the app's package come from its table unless its public.xml was decoded or
        // written, in which case they come from the file as when every resource is decoded.
        val tablePublicIds = tablePackages.firstOrNull { it.name == originalPackageName }?.let { decodablePackage ->
            timings.measure("tableIds") { TablePublicIds(onRequestDecoder!!.packageBlockOf(decodablePackage), timings) }
        }
        val publicXmlManager = timings.measure("publicXmlRead") {
            if (tablePublicIds != null) null else PublicXmlManager(getFile("res/values/public.xml", null, false))
        }
        val publicIds: PublicIds = tablePublicIds ?: PublicXmlIds(publicXmlManager!!)
        // Closing writes public.xml, so it is measured on its own, while it is closed as use closes it.
        val idsToDeclare = Closeable { timings.measure("publicXmlWrite") { publicXmlManager?.close() } }.use {
            timings.measure("unescape") {
                unescaper.process(if (incremental) changedFiles else unescaper.stringsFiles()) { done, total ->
                    compiling.report(CompilingStage.UNESCAPING, done.toLong(), total.toLong())
                }
            }

            timings.measure("renameDecl") { renamer.renameDeclarations(publicIds) }
            timings.measure("rename") {
                modifiedResResources += renamer.process(if (incremental) changedFiles else renamer.resourceXmlFiles())
            }
            compiling.finished(CompilingStage.UNESCAPING)

            // Post process all aapt:attr macros in XML files.
            timings.measure("aaptMacro") {
                AaptMacroProcessor(
                    { path -> getFile(path, null, false) },
                    modifiedResResources
                ).process { done, total -> compiling.report(CompilingStage.EXPANDING_MACROS, done.toLong(), total.toLong()) }
            }
            compiling.finished(CompilingStage.EXPANDING_MACROS)

            // Process all XMLs to ensure we have IDs generated for each one.
            timings.measure("resourceIds") {
                ResourceIdProcessor(
                    { path -> getFile(path, null, false) },
                    publicIds,
                    modifiedResResources,
                    heldDeclarations = heldDeclarations(originalPackageName)
                ).process { done, total -> compiling.report(CompilingStage.GENERATING_IDS, done.toLong(), total.toLong()) }
            }

            timings.measure("definedIds") { publicIds.idsToDeclare() }
                .also { compiling.finished(CompilingStage.GENERATING_IDS) }
        }
        // The encoder changes the table, so nothing may look it up anymore.
        tablePublicIds?.releaseTable()

        // A package whose ids come from the table has no public.xml, while every other package is
        // encoded only if it has one, as when every resource is decoded.
        val tablePackageNames = tablePackages.mapTo(mutableSetOf()) { it.name }
        val packagesToEncode = packageDirectories.filter { (name, directory) ->
            name in tablePackageNames || directory.resolve(PUBLIC_XML).isFile
        }.keys.toSet()

        logger.info("Writing resource APK")
        // The coder is shared by the process, so its setting is installed only while encoding.
        return XmlCoderSettings.withSetting(XmlCoderSettings.encoding()) {
            fun fallBack(cause: Throwable) {
                logger.log(
                    Level.WARNING,
                    "Encoding the changed resources into the resource table failed, rebuilding the table: $cause",
                    cause
                )
                // The rebuild reads decoded files only, so what patches changed as documents is written out.
                modifiedResResources += xmlStore.writeOutAll()
                ensureManifestDecoded()
                // The rebuild reads every values file, so whatever was not decoded on request is decoded now.
                // No patch edits what is decoded now, so the files are not read back for a checksum.
                onRequestDecoder?.let { decoder ->
                    decoder.packages.values.forEach {
                        decodeOnRequest(it, it.paths.toList(), checksums = false)
                        decoder.writePackageInfo(it)
                    }
                }
                uncompressedInputFiles?.let { workingDir.resolve(ApkUncompressedFiles.JSON_FILE).writeJson(it.toJson()) }

                // The rebuild reads the ids from public.xml, which was decoded from the table just now,
                // so the ids given to new resources are given again, in the same order.
                tablePublicIds?.let { ids ->
                    val publicXml = getFile("res/values/public.xml", null, false)
                    if (!publicXml.isFile) throw PatchException("public.xml of $originalPackageName was not decoded", cause)
                    PublicXmlManager(publicXml).use { ids.replayOn(PublicXmlIds(it)) }
                }

                // Finish the processing the incremental path limited to the changed files.
                unescaper.process(unescaper.stringsFiles() - changedFiles.toSet())
                modifiedResResources += renamer.process()
                renamer.renamePackageInfo()
            }

            if (incremental) {
                try {
                    return encodeResourcesIncrementally(
                        outputApk, idsToDeclare, originalPackageName, newPackageName, packagesToEncode, omitEntry, write,
                        compiling, timings
                    ).also { timings.log() }
                } catch (failure: DexFilesFailure) {
                    // Not a failure of encoding the resources, which rebuilding the table would not help.
                    throw failure
                } catch (failure: XmlValueException) {
                    // A value no resource table can resolve, which rebuilding the table would not help either.
                    throw PatchException(failure.message, failure.cause)
                } catch (exception: Exception) {
                    fallBack(exception)
                } catch (error: LinkageError) {
                    // A host may run this against an ARSCLib that lacks something this path calls.
                    fallBack(error)
                }
            }

            // Falling back did this already
            if (!incremental) renamer.renamePackageInfo()
            modifiedResResources += xmlStore.writeOutAll()
            ensureManifestDecoded()
            encodeResourcesFully(outputApk, packageRenamed, omitEntry, write, timings).also { timings.log() }
        }
    }

    /**
     * The resources and ids the documents patches changed declare, which get public ids along with those
     * of the changed files of [packageName].
     */
    private fun heldDeclarations(packageName: String): List<ResourceIdProcessor.Declarations> {
        val directory = packageDirectories[packageName] ?: return emptyList()
        val values = xmlStore.changedValues().filter { it.packageName == packageName }.map { edits ->
            ResourceIdProcessor.declarationsOf(directory.resolve(edits.path), edits.elements.values)
        }
        val files = xmlStore.changedResourceFiles().filter { it.packageName == packageName }.map { state ->
            ResourceIdProcessor.Declarations(directory.resolve(state.path), emptyList(), state.declaredIds())
        }
        return values + files
    }

    /**
     * The packages whose public ids are read from the resource table instead of from `public.xml`:
     * when resources are decoded on request, those whose `public.xml` was neither decoded nor
     * written by a patch, and whose file a [PublicXmlManager] could read.
     */
    private fun packagesWithPublicIdsFromTable(): List<DecodablePackage> {
        val decoder = onRequestDecoder ?: return emptyList()
        if (!publicIdsFromTable) return emptyList()
        return decoder.packages.values.filter { decodablePackage ->
            val publicXml = decodablePackage.directory.resolve(PUBLIC_XML)
            !publicXml.exists() && pathKey(publicXml) !in fileSnapshotCache &&
                    TablePublicIds.mirrors(decoder.packageBlockOf(decodablePackage))
        }
    }

    /**
     * Makes sure the files the encoder reads to find resource ids exist. Decoding every resource writes
     * them, while decoding on request writes them only now: `public.xml` of every package from the
     * resource table, unless its ids are read from the table, and `ids.xml` empty, as only the ids
     * patches declare in it matter.
     *
     * @param tablePackages The packages whose ids are read from the table.
     */
    private fun prepareBookkeepingFiles(tablePackages: List<DecodablePackage>) {
        onRequestDecoder?.let { decoder ->
            decoder.packages.values.forEach { if (it !in tablePackages) decodeOnRequest(it, listOf(PUBLIC_XML)) }
            logger.info("Decoded $decodedOnRequestCount of ${decoder.size} files on request")
        }

        val idsXml = getFile(IDS_XML, null, false)
        if (!idsXml.exists()) {
            idsXml.parentFile.mkdirs()
            idsXml.writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n</resources>\n")
        }
    }

    /**
     * Encodes the resources patches changed into the resource table of the input APK, which is
     * then written out with the archive entries it still holds.
     */
    private fun encodeResourcesIncrementally(
        outputApk: File,
        publicIds: Map<Pair<String, String>, Int>,
        originalPackageName: String,
        newPackageName: String,
        packagesToEncode: Set<String>,
        omitEntry: (String) -> Boolean,
        write: (ApkModule) -> Unit,
        compiling: StagedProgress<CompilingStage>,
        timings: PhaseTimings
    ): File {
        takeInputModule().use { module ->
            val encoder = IncrementalResourceEncoder(
                module,
                workingDir,
                packageDirectories,
                archiveNameOf = { file ->
                    packageDirectories.values.firstNotNullOfOrNull { file.archivePathRelativeToOrNull(it) }
                        ?: throw PatchException("$file is not a decoded resource")
                },
                isNewFile = { file -> fileSnapshotCache[pathKey(file)] == null },
                originalNameOf = pathMap::getOriginalName,
                // A values file that was not decoded never held the resources it leaves out.
                isAddition = { file -> fileSnapshotCache[pathKey(file)] == null },
                timings = timings,
                uncompressedFiles = uncompressedInputFiles
            )

            val scanDuration = measureTime {
                timings.measure("encode") {
                    encoder.encode(
                        modifiedResResources,
                        deletedResourceFiles,
                        deletedValuesFiles,
                        packageDirectories.values.flatMap(::patchedConfigurationDirectories),
                        publicIds,
                        originalPackageName,
                        newPackageName,
                        packagesToEncode,
                        onProgress = { done, total -> compiling.report(CompilingStage.ENCODING, done.toLong(), total.toLong()) },
                        heldValues = xmlStore.changedValues(),
                        heldFiles = xmlStore.changedResourceFiles(),
                        heldManifest = if (manifestDecoded) null else xmlStore.changedManifest()
                    )
                }
                if (failIncrementalForTest) throw IllegalStateException("The incremental encoder fails for a test")
            }.roundToTenths()

            val (droppedEntries, omittedEntries) = timings.measure("dropOmit") {
                // A rename needs no rebuild here: compiled resources reference the package by id.
                // A manifest no patch changed is not encoded, and stays as the input APK has it.
                val droppedEntries = changedArchiveEntries(packageRenamed = false)
                    .filter { it !in encoder.encodedEntries && it != MANIFEST_PATH }
                    .count { module.zipEntryMap.remove(it) != null }
                val omittedEntries = module.omitEntries(omitEntry)
                droppedEntries to omittedEntries
            }

            logger.info(
                "Reusing ${module.zipEntryMap.listInputSources().size - encoder.encodedEntries.size} " +
                        "unchanged archive entries, rebuilding ${encoder.encodedEntries.size} entries, " +
                        "dropping $droppedEntries entries, leaving out $omittedEntries replaced entries"
            )

            val writeDuration = measureTime {
                timings.measure("write") { write(module) }
            }.roundToTenths()

            logger.info("Resource APK scan: $scanDuration write: $writeDuration")
        }

        return outputApk
    }

    /**
     * Rebuilds the resource table from every decoded values file.
     */
    private fun encodeResourcesFully(
        outputApk: File,
        packageRenamed: Boolean,
        omitEntry: (String) -> Boolean,
        write: (ApkModule) -> Unit,
        timings: PhaseTimings
    ): File {
        val patchedConfigurations = stashPatchedConfigurations()

        try {
            val encoder = ApkModuleXmlEncoder()
            encoder.apkModule.use { loadedModule ->
                packageInfo.frameworkVersion?.let { loadedModule.setPreferredFramework(it) }

                val scanDuration = measureTime {
                    timings.measure("scan") {
                        encoder.scanDirectory(workingDir)
                        loadedModule.encodePatchedConfigurations(patchedConfigurations)
                    }
                }.roundToTenths()

                ApkModule.loadApkFile(apkFile).use { originalModule ->
                    val changedEntries = changedArchiveEntries(packageRenamed)
                    val reusedEntries = reuseUnchangedArchiveEntries(originalModule, loadedModule, changedEntries)
                    val omittedEntries = loadedModule.omitEntries(omitEntry)
                    val rebuiltEntries = loadedModule.zipEntryMap.listInputSources().size - reusedEntries + omittedEntries

                    logger.info(
                        "Resource APK inputs: reusing ${reusedEntries - omittedEntries} unchanged archive entries, " +
                                "rebuilding $rebuiltEntries entries, leaving out $omittedEntries entries the patched APK replaces"
                    )

                    val writeDuration = measureTime {
                        timings.measure("write") { write(loadedModule) }
                    }.roundToTenths()

                    logger.info("Resource APK scan: $scanDuration write: $writeDuration")
                }
            }
        } finally {
            patchedConfigurations.forEach { it.restore() }
            workingDir.resolve(PATCHED_CONFIGURATIONS_DIRECTORY).safelyDelete()
        }

        return outputApk
    }

    /**
     * Leaves out the entries of this module that [omitEntry] matches.
     *
     * @return How many entries were left out.
     */
    private fun ApkModule.omitEntries(omitEntry: (String) -> Boolean): Int {
        val omitted = zipEntryMap.listInputSources().filter { source -> omitEntry(source.alias) }
        omitted.forEach { source -> zipEntryMap.remove(source) }
        return omitted.size
    }

    private fun Duration.roundToTenths(): Duration {
        val roundedMs = ((inWholeMilliseconds + 50) / 100) * 100
        return roundedMs.milliseconds
    }

    /**
     * Returns original APK entry names which cannot be reused.
     */
    internal fun changedArchiveEntries(packageRenamed: Boolean = false): Set<String> = buildSet {
        add("AndroidManifest.xml")
        add("resources.arsc")
        addAll(deletedFiles)
        addAll(deletedResourceFiles)
        addAll(strippedLibraries)
        addAll(deletedArchiveEntries)
        addAll(relocatedRootFiles.values)

        modifiedResResources.forEach { file ->
            packageDirectories.values.firstNotNullOfOrNull { packageDirectory ->
                file.archivePathRelativeToOrNull(packageDirectory)
            }?.let(::add)
        }

        modifiedBinaryResources.forEach { file ->
            file.archivePathRelativeToOrNull(otherResourcesRootDirectory)?.let(::add)
        }

        // PackageRenamingProcessor may rewrite resource XMLs which patches did not directly touch.
        // Rebuild all compiled resources when that processor ran, while still reusing unchanged APK-root files.
        if (packageRenamed) {
            packageDirectories.values.forEach { packageDirectory ->
                packageDirectory.resolve("res").walkTopDown().filter { it.isFile }.forEach { file ->
                    file.archivePathRelativeToOrNull(packageDirectory)?.let(::add)
                }
            }
        }
    }

    /**
     * Reuses unchanged archive entries, including root files omitted by the encoder.
     * ARSCLib copies their compressed data without recompressing it.
     */
    internal fun reuseUnchangedArchiveEntries(
        originalModule: ApkModule,
        encodedModule: ApkModule,
        changedEntries: Set<String>
    ): Int {
        val encodedEntries = encodedModule.zipEntryMap
        var reusedEntries = 0

        originalModule.zipEntryMap.listInputSources().forEach { originalSource: InputSource ->
            val entryName = originalSource.alias
            val alias = aliasOf(entryName)
            // Root entries are not staged when resources are decoded on request, so every one is kept.
            val rootEntry = onRequestDecoder?.let { entryName !in it.resourceArchiveNames }
                ?: (!stagesRootEntry(alias) || pathKey(otherResourcesRootDirectory.resolve(alias)) in fileSnapshotCache)
            if (entryName !in changedEntries && (encodedEntries.contains(entryName) || rootEntry)) {
                encodedEntries.add(originalSource)
                reusedEntries++
            }
        }

        return reusedEntries
    }

    private fun File.archivePathRelativeToOrNull(baseDirectory: File): String? {
        val filePath = absoluteFile.toPath().normalize()
        val basePath = baseDirectory.absoluteFile.toPath().normalize()
        if (!filePath.startsWith(basePath)) return null

        val alias = basePath.relativize(filePath).toString().replace(File.separatorChar, '/')
        return pathMap.getOriginalName(alias) ?: alias
    }

    /**
     * A resource configuration of a patch, held outside the working directory while the encoder
     * builds the table.
     *
     * @param publicXml The public.xml of the package the configuration belongs to, which is the
     * tag the encoder gives the package it builds from it.
     */
    internal class HeldConfiguration(
        val publicXml: File,
        private val originalDirectory: File,
        private val heldDirectory: File
    ) {
        /**
         * The directory keeps its name while it is held, so the qualifiers of the configuration
         * are still read off it.
         */
        val valuesFiles
            get() = heldDirectory.listFiles { file: File ->
                file.isFile && file.extension == "xml"
            }.orEmpty().asList()

        fun restore() = heldDirectory.safelyMoveTo(originalDirectory)
    }

    /**
     * Moves the resource configurations that patches add out of the directory the encoder scans,
     * to be encoded by [encodePatchedConfigurations] once the rest of the table stands.
     *
     * A configuration is given a dense entry table the moment the encoder creates it, sized to
     * the largest configuration of its type: an offset for every resource of the type, whether
     * this configuration defines it or not. That is a fair trade for the configurations of an
     * app, which are few and mostly populated. A patch can add more than a thousand of them to
     * select a color with, and each defines a handful of resources out of thousands. Building
     * those along with the app costs more memory than the whole rest of the table.
     *
     * A configuration of a patch is recognized by a mobile country or network code that no device
     * can report, which is how a patch keeps the app from selecting one of them on its own.
     */
    internal fun stashPatchedConfigurations(): List<HeldConfiguration> {
        val heldRoot = workingDir.resolve(PATCHED_CONFIGURATIONS_DIRECTORY)
        heldRoot.safelyDelete()

        return packageDirectories.values.flatMap { packageDirectory ->
            val publicXml = packageDirectory.resolve("res/values/public.xml")
            if (!publicXml.isFile) return@flatMap emptyList()

            patchedConfigurationDirectories(packageDirectory).map { valuesDirectory ->
                val heldDirectory = heldRoot
                    .resolve(packageDirectory.name)
                    .resolve(valuesDirectory.name)

                valuesDirectory.safelyMoveTo(heldDirectory)

                HeldConfiguration(publicXml, valuesDirectory, heldDirectory)
            }
        }.also { held ->
            if (held.isNotEmpty()) {
                logger.info("Holding back ${held.size} resource configurations of patches")
            }
        }
    }

    /**
     * The values directories of the resource configurations patches added to a package, told
     * apart by a mobile country or network code no device reports.
     */
    internal fun patchedConfigurationDirectories(packageDirectory: File): List<File> =
        packageDirectory.resolve("res").listFiles { file: File ->
            file.isDirectory && file.name.startsWith("values-")
        }.orEmpty().filter { valuesDirectory ->
            val config = ResConfig.parse(qualifiersOf(valuesDirectory))
            config.mcc in PATCH_MOBILE_CODES || config.mnc in PATCH_MOBILE_CODES
        }.sortedBy { it.name }

    /**
     * Encodes the configurations [stashPatchedConfigurations] held back, into a table that is
     * already built.
     *
     * A configuration created here carries a sparse offset table, which lists only the resources
     * it defines. It is set while the configuration is still empty, so no entry table is ever
     * built for the resources it leaves out.
     *
     * Below Android 8 the resource system cannot read a sparse table, so those apps keep the
     * dense one and pay for it in memory.
     */
    private fun ApkModule.encodePatchedConfigurations(configurations: List<HeldConfiguration>) {
        if (configurations.isEmpty()) return

        val useSparseEntries = useSparseEntries()
        if (!useSparseEntries) {
            logger.info("Not using sparse entries, the app supports Android ${androidManifest.minSdkVersion}")
        }

        val valuesCoder = XmlCoder.getInstance().VALUES_XML
        val encodedPackages = mutableSetOf<PackageBlock>()

        configurations.forEach { configuration ->
            val packageBlock = tableBlock.getPackageBlockByTag(configuration.publicXml)
                ?: throw PatchException(
                    "No resource package was built for ${configuration.publicXml}"
                )

            configuration.valuesFiles.forEach { valuesFile ->
                val typeBlock = packageBlock.patchedTypeBlock(valuesFile, useSparseEntries)
                valuesCoder.encode(XMLFactory.newPullParser(valuesFile), typeBlock)
            }

            encodedPackages += packageBlock
        }

        encodedPackages.forEach { packageBlock ->
            packageBlock.sortTypes()
            packageBlock.refresh()
        }
        tableBlock.refresh()

        logger.info(
            "Encoded ${configurations.size} resource configurations of patches " +
                    "(sparse=$useSparseEntries)"
        )
    }

    /**
     * The qualifiers a resource directory carries, in the form the encoder reads them, which
     * keeps the leading separator.
     */
    private fun qualifiersOf(resourceDirectory: File): String {
        val separator = resourceDirectory.name.indexOf('-')
        return if (separator > 0) resourceDirectory.name.substring(separator) else ""
    }

    /** @param withChecksum Whether to also record the CRC32 of the content, which reads the whole file. */
    private fun File.snapshot(withChecksum: Boolean = false): FileSnapshot {
        val attributes = Files.readAttributes(toPath(), BasicFileAttributes::class.java)
        return FileSnapshot(
            attributes.creationTime(),
            attributes.lastModifiedTime(),
            attributes.size(),
            attributes.fileKey(),
            if (withChecksum) crc32() else null
        )
    }

    private fun File.differsFrom(snapshot: FileSnapshot?): Boolean {
        if (snapshot == null) return true
        val attributes = Files.readAttributes(toPath(), BasicFileAttributes::class.java)
        return attributes.creationTime() != snapshot.creationTime ||
            attributes.lastModifiedTime() != snapshot.lastModified ||
            attributes.size() != snapshot.size ||
            attributes.fileKey() != snapshot.fileKey ||
            // Every attribute matching does not rule out an edit within one tick of the timestamp clock.
            (snapshot.checksum != null && crc32() != snapshot.checksum)
    }

    private fun File.crc32(): Long {
        val crc = CRC32()
        inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                crc.update(buffer, 0, read)
            }
        }
        return crc.value
    }

    override fun getOtherResourceFiles(outputDir: File, resourceMode: ResourceMode): File? {
        if (resourceMode == ResourceMode.NONE) return null

        val otherResourcesDir = outputDir.resolve("other")
        otherResourcesDir.mkdirs()

        val otherFiles = collectOtherResourceFiles(resourceMode).mapValuesTo(LinkedHashMap()) { (_, archiveName) ->
            otherResourcesDir.resolve(archiveName)
        }

        // In RAW_ONLY mode, AndroidManifest.xml is not decoded and is named AndroidManifest.xml.bin.
        // It is moved to where the manifest is, outside the other files, so it does not reach the APK.
        if (resourceMode == ResourceMode.RAW_ONLY) {
            val binaryManifest = workingDir.resolve("AndroidManifest.xml.bin")
            if (binaryManifest.exists()) {
                otherFiles[binaryManifest] = workingDir.resolve("AndroidManifest.xml")
            }
        }

        return if (otherFiles.isNotEmpty()) {
            logger.info("Moving ${otherFiles.size} resource files")
            otherFiles.forEach { (src, dest) ->
                src.safelyMoveTo(dest)
            }
            otherResourcesDir
        } else {
            null
        }
    }

    /**
     * Fails if a patch wrote the manifest while resources were extracted in raw mode, which copies the binary
     * manifest of the input APK as it is. The change would otherwise be left out of the patched APK without a
     * word. Raw mode only extracts the binary manifest, as `AndroidManifest.xml.bin`, so a decoded manifest
     * there is what a patch wrote.
     */
    private fun checkManifestUnchangedInRawMode() {
        if (!workingDir.resolve(MANIFEST_PATH).exists()) return
        throw PatchException(
            "A raw resource patch changed AndroidManifest.xml, which raw mode copies from the input APK as it " +
                "is. Change the manifest in a resource patch, which decodes and encodes it."
        )
    }

    /**
     * The files that are not encoded into the resource APK but added to the patched APK as they are,
     * mapped to their archive entry names. [getOtherResourceFiles] moves them to its directory, and
     * [writeApk] adds them from where they are. In [ResourceMode.RAW_ONLY], this detects which files
     * patches changed, which [getDeletedFiles] relies on.
     */
    private fun collectOtherResourceFiles(resourceMode: ResourceMode): Map<File, String> {
        if (resourceMode == ResourceMode.NONE) return emptyMap()

        // A manifest a raw resource patch wrote would be left out, as the binary manifest is copied as it is.
        if (resourceMode == ResourceMode.RAW_ONLY) checkManifestUnchangedInRawMode()

        val otherFiles = LinkedHashMap<File, String>()
        packageDirectories.forEach { (packageName, packageDirectory) ->
            packageDirectory.listFiles()?.filter {
                it.isFile && it.name != "package.json" && it.name != "AndroidManifest.xml"
            }?.forEach {
                // getFile stages a root entry, such as assets/data.bin, beside the package directories and
                // never in one. A file a patch wrote beside the res directory of a package by its own path
                // still reaches the root of the APK, as when copying to the resources folder of apktool did.
                logger.warning(
                    "${it.name} was written beside the resources of $packageName, which adds it to the root of " +
                        "the APK. Get it with resourceFile(\"${it.name}\") instead."
                )
                otherFiles[it] = it.name
            }
        }

        val workingDirPath = workingDir.absoluteFile.invariantSeparatorsPath

        // Add all touched files to the other files list in raw only mode since we won't be creating a resources.apk.
        if (resourceMode == ResourceMode.RAW_ONLY) {
            stripNativeLibraries()

            // Detect which files were added or modified since decoding.
            detectFileChanges()

            modifiedResResources.forEach {
                val path = it.absoluteFile.invariantSeparatorsPath.replace(workingDirPath, "")
                val subPath = path.substringAfter("/resources/").substringAfter("/")
                otherFiles[it] = pathMap.getOriginalName(subPath) ?: subPath
            }
        }

        // Root entries no longer travel inside resources.apk, so anything a patch added or
        // changed under root/ takes the same route raw mode has always used for them.
        // Root files a patch changed: relocated ones in FULL mode, and any still staged
        // under root/ in either mode.
        relocatedRootFiles.forEach { (key, apkPath) ->
            otherFiles[File(key)] = apkPath
        }
        modifiedBinaryResources.forEach {
            val path = it.absoluteFile.invariantSeparatorsPath.replace(workingDirPath, "")
            val subPath = path.substringAfter("/root/")
            otherFiles[it] = pathMap.getOriginalName(subPath) ?: subPath
        }

        // An app that does not extract its native libraries loads them from the APK, which needs them
        // stored. A library a patch added is not in the input's list of stored entries, and if it is
        // compressed the app does not install.
        val nativeLibraries = otherFiles.values.filter { name ->
            name.startsWith("$NATIVE_LIBRARY_DIRECTORY/") && name.endsWith(".so")
        }
        if (nativeLibraries.isNotEmpty() && !extractsNativeLibraries(resourceMode)) {
            uncompressedOverrides += nativeLibraries
        }

        return otherFiles
    }

    override fun writeApk(
        outputApk: File,
        outputDir: File,
        resourceMode: ResourceMode,
        omitEntry: (String) -> Boolean,
        dexFiles: CompressedDexFiles,
        copiedEntries: CopiedEntries,
        timings: PhaseTimings
    ) {
        try {
            if (resourceMode == ResourceMode.FULL) {
                encodeResources(outputDir, omitEntry) { module ->
                    finishApk(module, outputApk, outputDir, resourceMode, omitEntry, dexFiles, copiedEntries, timings)
                }
            } else {
                // A module of its own, whose table and manifest are not parsed, so that resources.arsc and
                // AndroidManifest.xml are copied as they are, as every other entry of the input APK. Its
                // entries keep how the input APK compresses them, as in the copy applyTo patches.
                timings.measure("loadApk") { ApkModule.loadApkFile(apkFile) }.use { module ->
                    finishApk(module, outputApk, outputDir, resourceMode, omitEntry, dexFiles, copiedEntries, timings)
                }
            }
        } catch (failure: DexFilesFailure) {
            outputApk.delete()
            throw failure.cause
        } catch (throwable: Throwable) {
            outputApk.delete()
            throw throwable
        }
    }

    /** Carries what compressing the DEX files failed with past the fallback of the incremental encoder. */
    private class DexFilesFailure(override val cause: Throwable) : RuntimeException(cause)

    /**
     * Makes [module] the patched APK, as [ApkUtils.applyTo] makes it of the resource APK or of a copy of
     * the input APK, and writes it to [outputApk].
     *
     * An entry of [module] that comes from an archive is copied as it is, as long as it is compressed the
     * way [ApkModule.getUncompressedFiles] says. The entries added here are compressed as
     * [ApkUtils.applyTo] compresses them, at the same level into a temporary archive, so that an entry that
     * does not shrink is stored, and they are copied from it.
     */
    private fun finishApk(
        module: ApkModule,
        outputApk: File,
        outputDir: File,
        resourceMode: ResourceMode,
        omitEntry: (String) -> Boolean,
        dexFiles: CompressedDexFiles,
        copiedEntries: CopiedEntries,
        timings: PhaseTimings
    ) {
        val zipEntryMap = module.zipEntryMap
        val uncompressedFiles = module.uncompressedFiles
        val otherFilesArchive = outputDir.resolve("other-files.zip")
        // Archives whose entries are copied, open until the APK is written.
        val archives = mutableListOf<ArchiveFile>()

        // Adds an entry, replacing the one of its name, compressed as it is.
        fun addAsCompressed(source: InputSource) {
            zipEntryMap.add(source)
            if (source.method == Archive.STORED) {
                uncompressedFiles.addPath(source.alias)
            } else {
                uncompressedFiles.removePath(source.alias)
            }
        }

        try {
            // The resource APK leaves these out already.
            timings.measure("omit") { module.omitEntries(omitEntry) }

            // Collected before the deleted files are, which this detects in raw mode.
            val otherFiles = timings.measure("collect") { collectOtherResourceFiles(resourceMode) }

            timings.measure("deletes") {
                getDeletedFiles(resourceMode).forEach { name -> zipEntryMap.remove(name) }
            }

            // After the deletions, so that an entry a patch deleted and then recreated has the recreated
            // content. A later file of the same name replaces an earlier one, as it does when they are moved.
            timings.measure("otherFiles") {
                val doNotCompress = getUncompressedFiles(resourceMode)
                val filesByName = LinkedHashMap<String, File>()
                otherFiles.forEach { (file, name) -> if (file.isFile) filesByName[name] = file }
                val (stored, compressed) = filesByName.entries.partition { (name, _) -> name in doNotCompress }

                stored.forEach { (name, file) ->
                    addAsCompressed(FileInputSource(file, name).apply { method = Archive.STORED })
                }
                if (compressed.isNotEmpty()) {
                    // On all cores, as the DEX files are compressed, rather than one after another by apkzlib.
                    // The entries are written in the order they are done in, which the patched APK sorts.
                    otherFilesArchive.absoluteFile.parentFile?.mkdirs()
                    DexArchiveWriter(otherFilesArchive).use { writer ->
                        compressed.sortedByDescending { (_, file) -> file.length() }.forEachInParallel { (name, file) ->
                            writer.add(FileInputStream(file).use { stream -> compressedEntry(name, stream) })
                        }
                    }
                    val archive = ArchiveFile(otherFilesArchive).also(archives::add)
                    archive.createZipEntryMap().listInputSources().forEach(::addAsCompressed)
                }
                timings.count("otherFileCount", filesByName.size.toLong())
            }

            // Last, as applyTo adds them, so that no other file replaces a DEX file.
            val dexArchiveFile = try {
                dexFiles.await()
            } catch (throwable: Throwable) {
                throw DexFilesFailure(throwable)
            }
            timings.measure("addDex") {
                dexArchiveFile?.let { file ->
                    val archive = ArchiveFile(file).also(archives::add)
                    archive.createZipEntryMap().listInputSources().forEach(::addAsCompressed)
                }
            }

            // The signature block of the input APK no longer matches, and signing replaces it anyway.
            module.apkSignatureBlock = null
            timings.measure("sort") { zipEntryMap.autoSortApkFiles() }
            // ARSCLib encodes the XML files it was given as text while it writes them, one after another.
            // They are encoded on all cores first. The resource table no longer changes, and encoding a file
            // only reads it, so the table is encoded beside them. A table that is still to be refreshed is not.
            timings.measure("encodeXml") {
                val table = (zipEntryMap.getInputSource(TableBlock.FILE_NAME) as? BlockInputSource<*>)
                    ?.takeUnless { it.isAutoRefresh }
                val xmlSources = zipEntryMap.listInputSources().filterIsInstance<XMLEncodeSource>()
                timings.count("encodeXmlCount", xmlSources.size.toLong())
                (listOfNotNull(table) + xmlSources).forEachInParallel { source ->
                    if (source is BlockInputSource<*>) source.encodeAhead() else source.length
                }
            }
            val copiedHead = copiedEntries.take()
            timings.measure("write") {
                progress.runTask(PatcherTask.WRITING_APK, zipEntryMap.size().toLong()) { task ->
                    module.writeAlignedApk(outputApk, task, copiedHead)
                }
            }
        } finally {
            archives.closeAll(logger)
            otherFilesArchive.delete()
        }
    }

    override fun unchangedRawEntries(resourceMode: ResourceMode): Set<String> {
        packageInfo // populates originalExtractNativeLibs
        // Every library is compressed another way then, see routeNativeLibrariesIfCompressionChanged
        val librariesChange = extractsNativeLibraries(resourceMode) != (originalExtractNativeLibs ?: true)
        return inputEntries.entries.filter { (name, entry) ->
            entry.isFile && name !in deletedArchiveEntries && when (name.substringBefore('/')) {
                NATIVE_LIBRARY_DIRECTORY -> !librariesChange && !isStrippedLibrary(name)
                // The profile belongs to the DEX files, and is replaced with them
                "assets" -> name !in BaselineProfile.ENTRIES
                else -> false
            } && resolveInside(otherResourcesRootDirectory, name)?.exists() == false
        }.mapTo(HashSet()) { it.key }
    }

    override fun getUncompressedFiles(resourceMode: ResourceMode): Set<String> {
        // Extracting raw resources on request loads no module.
        if (rawEntriesOnRequest != null && uncompressedInputFiles == null) {
            uncompressedInputFiles = ApkModule.loadApkFile(apkFile).use { it.uncompressedInputFiles() }
        }
        uncompressedInputFiles?.let {
            return UncompressedFiles(it.paths, it.extensions, pathMap, uncompressedOverrides.toSet())
        }

        val uncompressedJsonFile = workingDir.resolve(ApkUncompressedFiles.JSON_FILE)
        if (!uncompressedJsonFile.exists()) return uncompressedOverrides.toSet()

        // Defensive copy: close() clears the backing set, and applyTo commonly runs after the
        // enclosing Patcher use block. Same reason getDeletedFiles copies.
        return UncompressedFiles(
            uncompressedJsonFile.readText(Charsets.UTF_8),
            pathMap,
            uncompressedOverrides.toSet()
        )
    }

    /**
     * Returns the relative paths (in-zip APK paths, e.g: "lib/armeabi-v7a/libfoo.so")
     * of files that existed at decode time but are no longer present on disk after
     * patches and resource transformations have run. Populated by [detectFileChanges].
     * [PatcherResult] uses this set to exclude entries from the rebuilt apk when
     * assembling the output from the original input.
     *
     * Defensive copy: [close] clears [deletedFiles], and callers commonly hold this result past
     * the enclosing [Patcher] `use` block via [PatcherResult.PatchedResources.deleteResources].
     * Returning the raw reference caused `applyTo` to read an empty set and silently skip every
     * deletion, leaving stripped native libs in the final APK. Adding a `.toSet()` returns an
     * independent snapshot instead of a live reference to [deletedFiles] `.close()` clears the
     * backing field, and `applyTo` typically runs after the [Patcher] `.use` block exits.
     */
    override fun getDeletedFiles(resourceMode: ResourceMode): Set<String> {
        // Without resource patches nothing was encoded or collected, which strips them otherwise.
        if (resourceMode == ResourceMode.NONE) stripNativeLibraries()

        return deletedFiles + strippedLibraries + deletedArchiveEntries
    }

    /**
     * Get a file from the working directory.
     *
     * @param path The path of the file.
     * @param packageName The package name of the file. Defaults to the package name of the APK.
     * @param copy Whether to decode the file if it is not decoded yet, when files are decoded on
     * request. Directories are never decoded this way. When everything was decoded up front, a path
     * that is not staged is extracted from [apkFile] regardless, which is what makes native libraries
     * reachable even though [decodeResources] leaves them in the archive.
     * @return a File object representing the desired file.
     */
    override fun getFile(
        path: String,
        packageName: String?,
        copy: Boolean
    ): File {
        val aliasedPath = pathMap.getAlias(path) ?: path
        val decodesOnRequest = onRequestDecoder != null || rawEntriesOnRequest != null

        val retval = if (aliasedPath == "res" || aliasedPath.startsWith("res/") || aliasedPath == "package.json") {
            // Only resource paths are package scoped, so do not read the manifest for the rest.
            val pkgName = packageName ?: packageInfo.packageName
            val file = packageDirectories[pkgName]?.resolve(aliasedPath) ?: throw PatchException("Package $pkgName not found")
            // What a patch changed of the file as a document is written out, so that the file holds it.
            xmlStore.writeOut(aliasedPath, pkgName)
            if (copy) onRequestDecoder?.let { decoder ->
                decoder.packages[pkgName]?.let { decodablePackage ->
                    if (aliasedPath == PackageBlock.FILE_NAME_JSON) {
                        decoder.writePackageInfo(decodablePackage)
                    } else {
                        decodeOnRequest(decodablePackage, listOf(aliasedPath))
                    }
                }
            }
            file
        } else if (aliasedPath == MANIFEST_PATH) {
            // Decoded here when resources are decoded on request. Raw mode never decodes it, so a manifest
            // a raw resource patch writes here fails patching, see checkManifestUnchangedInRawMode.
            ensureManifestDecoded()
            workingDir.resolve(aliasedPath)
        } else {
            otherResourcesRootDirectory.resolve(aliasedPath).also { file ->
                if (!file.exists()) {
                    if (copy || !decodesOnRequest) extractRootEntries(aliasedPath)
                    // Not in the archive either, so a patch is adding it; staging used to
                    // guarantee the directory existed for that.
                    if (!file.exists()) file.parentFile?.mkdirs()
                }
            }
        }

        return retval
    }

    /** If [resourceIds] was called, after which nothing needs them again. */
    private var areIdsRead = false

    @Synchronized
    override fun resourceIds(): Map<String, Long> {
        areIdsRead = true
        return (idsReadAhead ?: readResourceIds()).also { idsReadAhead = null }
    }

    private fun readResourceIds(): Map<String, Long> = try {
        inputModule().let { module ->
            if (!module.hasTableBlock()) return@let emptyMap()

            val ids = HashMap<String, Long>(1 shl 16)
            module.tableBlock.forEach { packageBlock ->
                packageBlock.listSpecTypePairs().forEach { specTypePair ->
                    val typeName = specTypePair.typeName
                    // Each configuration, such as a language, has an entry of its own for a resource, all under
                    // the same name. Only the first of them is looked up, as a large app has hundreds of thousands.
                    val nameIndexes = IntArray(specTypePair.highestEntryId + 1) { Int.MIN_VALUE }
                    specTypePair.forEach { typeBlock ->
                        typeBlock.entryArray.iterator(true).forEach { entry ->
                            val entryId = entry.id
                            val nameIndex = entry.specReference
                            if (nameIndexes[entryId] != nameIndex) {
                                nameIndexes[entryId] = nameIndex
                                // Unsigned: ids are 0x7fxxxxxx for the app, so this is a plain Long.
                                ids.putIfAbsent("$typeName/${entry.name}", entry.resourceId.toLong() and 0xffffffffL)
                            }
                        }
                    }
                }
            }
            ids
        }
    } finally {
        releaseInputModuleUnlessRetainable()
    }

    override fun listDecodableFiles(pattern: String, packageName: String?): List<String> {
        val pkgName = packageName ?: packageInfo.packageName
        val matcher = PathPatterns(listOf(pattern))

        val paths = onRequestDecoder?.let { decoder ->
            val decodablePackage = decoder.packages[pkgName] ?: throw PatchException("Package $pkgName not found")
            (sequenceOf("AndroidManifest.xml") + decoder.rootEntries.asSequence()).filter(matcher::matches) +
                    decodablePackage.matchingPaths(matcher)
        } ?: (rawEntriesOnRequest?.asSequence()
            ?: (decodedUpFront[pkgName].orEmpty() + decodedUpFront[""].orEmpty()).asSequence()).filter(matcher::matches)

        return paths.sorted().toList()
    }

    override fun decode(patterns: Collection<String>, packageName: String?): List<String> {
        val pkgName = packageName ?: packageInfo.packageName
        val matcher = PathPatterns(patterns)

        onRequestDecoder?.let { decoder ->
            val decodablePackage = decoder.packages[pkgName] ?: throw PatchException("Package $pkgName not found")
            if (matcher.matches(MANIFEST_PATH)) ensureManifestDecoded()
            if (matcher.matches(PackageBlock.FILE_NAME_JSON)) decoder.writePackageInfo(decodablePackage)
            xmlStore.writeOutMatching(pkgName, matcher::matches)
            decodeOnRequest(decodablePackage, decodablePackage.matchingPaths(matcher).toList())
            extractRootEntriesOnRequest(decoder.rootEntries.filter(matcher::matches))
        }
        rawEntriesOnRequest?.let { entries -> extractRootEntriesOnRequest(entries.filter(matcher::matches)) }

        return workingFiles(pkgName, matcher).sorted().toList()
    }

    override fun finishDecoding() {
        if (onRequestDecoder == null && catalogThread?.isAlive == false) discardCatalog()
        // Without this check, a thread that still catalogs what no patch used would be waited for.
        if (!holdInputModule || retainsInputModule) return

        // Decoding a file afterward loads the table again, which nothing should need to.
        holdInputModule = false
        releaseInputModuleUnlessRetainable()
    }

    /** Releases what [catalogInBackground] read, which no patch decoded anything from. */
    @Synchronized
    private fun discardCatalog() {
        catalogedDecoder = null
        idsReadAhead = null
        validatedModule = null
        inputModule?.close()
        inputModule = null
    }

    /**
     * Decodes files of a package that are not decoded yet, which are files that are neither in the snapshot,
     * as decoded or deleted files are, nor in the working directory. A values file a patch wrote before it
     * was decoded is decoded as well, and what the patch wrote is merged into it.
     *
     * @param checksums Whether to record the checksum of each decoded file in its snapshot, so that an edit
     * that keeps the size within the timestamp tick of the decoding is noticed.
     */
    private fun decodeOnRequest(decodablePackage: DecodablePackage, paths: Collection<String>, checksums: Boolean = true) {
        val decoder = onRequestDecoder ?: return
        val pending = paths.filter { path ->
            val file = decodablePackage.directory.resolve(path)
            path in decodablePackage && pathKey(file) !in fileSnapshotCache &&
                    (!file.exists() || decodablePackage.isValuesFile(path))
        }
        if (pending.isEmpty()) return

        val written = pending.mapNotNull { path ->
            val file = decodablePackage.directory.resolve(path)
            if (!file.isFile) return@mapNotNull null
            val held = workingDir.resolve(PENDING_MERGE_DIRECTORY).resolve(decodablePackage.directory.name).resolve(path)
            held.parentFile.mkdirs()
            file.safelyMoveTo(held)
            file to held
        }

        val decoded = try {
            decoder.decode(decodablePackage, pending)
        } catch (exception: Exception) {
            written.forEach { (file, held) -> held.safelyMoveTo(file) }
            throw exception
        } finally {
            releaseInputModuleUnlessRetainable()
        }

        // Strings are escaped as when decoding every resource, which is the form patches expect.
        val stringsFiles = decoded.filter { stringElementOf(it.name) != null }
        if (stringsFiles.isNotEmpty()) {
            StringsXmlSanitizeProcessor({ path, pkg -> getFile(path, pkg, false) }, packageDirectories)
                .process(stringsFiles, log = false)
            StringsXmlEscapeProcessor({ path, pkg -> getFile(path, pkg, false) }, packageDirectories)
                .process(stringsFiles, log = false)
        }
        decoded.forEach { fileSnapshotCache[pathKey(it)] = it.snapshot(withChecksum = checksums) }

        written.forEach { (file, held) ->
            if (file.isFile) {
                mergeValues(file, held)
                held.safelyDelete()
                // Differs from what was decoded, and is now the whole configuration rather than an addition.
                fileSnapshotCache[pathKey(file)] = UNDECODED_SNAPSHOT
            } else {
                // The resource table has no values for it, so what the patch wrote stays an addition.
                held.safelyMoveTo(file)
            }
        }

        decodedOnRequestCount += pending.size
        logger.fine { "Decoded on request: ${pending.joinToString()}" }
    }

    /**
     * Merges the resources a patch wrote to a values file before it was decoded into the decoded file. A
     * resource the patch wrote replaces the decoded one of the same name, as encoding the patch's file into
     * the decoded resources would have.
     */
    private fun mergeValues(decoded: File, written: File) {
        // <item type="string" name="x"> declares the same resource as <string name="x">.
        fun XmlElement.resourceKey() = "${attribute("type").orEmpty().ifEmpty { tag }}/${attribute("name").orEmpty()}"

        val document = decoded.inputStream().buffered().use { TextXmlDocument.read(it) }
        document.use {
            written.inputStream().buffered().use { TextXmlDocument.read(it) }.use { writtenXml ->
                val resources = document.root
                val writtenElements = writtenXml.root.children
                val replaced = writtenElements.mapTo(HashSet()) { it.resourceKey() }
                resources.children.filter { it.resourceKey() in replaced }.forEach { it.remove() }
                writtenElements.forEach { resources.appendCopy(it) }
            }
            decoded.utf8Writer().use { document.root.writeDocument(it) }
        }
    }

    /**
     * Extracts root entries that are not extracted yet, unless a patch deleted them or removed what was
     * extracted.
     */
    private fun extractRootEntriesOnRequest(aliases: Collection<String>) {
        val pending = aliases.filter { alias ->
            val file = otherResourcesRootDirectory.resolve(alias)
            val archiveName = archiveNameOf(alias)
            !file.exists() && pathKey(file) !in fileSnapshotCache &&
                    archiveName !in deletedArchiveEntries && archiveName !in strippedLibraries
        }
        if (pending.isEmpty()) return

        readInputEntries { apk -> pending.forEach { alias -> apk.extractEntry(archiveNameOf(alias)) } }
        decodedOnRequestCount += pending.size
    }

    /**
     * The paths of the files in the working directory a patch can reach with [getFile] that match [matcher].
     */
    private fun workingFiles(packageName: String, matcher: PathPatterns): Sequence<String> {
        val manifest = sequenceOf("AndroidManifest.xml").filter { matcher.matches(it) && workingDir.resolve(it).isFile }

        val resources = packageDirectories[packageName]?.takeIf { matcher.mayMatchBelow("res") }?.let { packageDirectory ->
            matchingFiles(packageDirectory.resolve("res"), "res", matcher)
        }.orEmpty()

        // Root entries named like resources cannot be reached by their name, which reaches the resources.
        val rootFiles = matchingFiles(otherResourcesRootDirectory, "", matcher).filterNot { it.startsWith("res/") }

        return manifest + resources + rootFiles
    }

    /**
     * The paths of the files below [directory] that match [matcher], where [path] is the path of [directory].
     * Only the directories a match can be in are listed, and only the files whose path matches are read, since
     * the working directory holds every resource of a large app when they were all decoded up front.
     */
    private fun matchingFiles(directory: File, path: String, matcher: PathPatterns): Sequence<String> = sequence {
        directory.list()?.forEach { name ->
            val childPath = if (path.isEmpty()) name else "$path/$name"
            val matches = matcher.matches(childPath)
            if (!matches && !matcher.mayMatchBelow(childPath)) return@forEach

            // Most entries are files, so a matching file is told apart with one read of its attributes.
            val child = directory.resolve(name)
            if (matches && child.isFile) {
                yield(childPath)
            } else if (child.isDirectory) {
                yieldAll(matchingFiles(child, childPath, matcher))
            }
        }
    }

    override fun listApkEntries(prefix: String): List<String> =
        apkEntryNames.filter { it.startsWith(prefix) }

    /**
     * Whether a root entry is staged to the working directory during decode. Everything is,
     * except native libraries and DEX files. Native libraries are the bulk of an APK, and nothing
     * enumerates them on disk. DEX files are never written by the decoder either (the DEX decoder
     * is a no-op) and are handled by the bytecode side; declaring them unstaged here lets
     * [reuseUnchangedArchiveEntries] carry them into the compiled resource APK, which is what the
     * output is built from, so they survive when no bytecode was patched.
     * Staging the rest matters because a patch that discovers files by walking the directory can
     * only see what is on disk, and the on-demand extraction in [getFile] cannot serve a walk.
     */
    internal fun stagesRootEntry(alias: String) =
        !alias.startsWith("$NATIVE_LIBRARY_DIRECTORY/") && !DEX_ENTRY_NAME.matches(alias)

    /**
     * Extract a single root entry from the input APK into the working directory, and record it
     * in the snapshot so that [detectFileChanges] treats it as pre-existing rather than added.
     * A patch that goes on to modify or delete it is then detected exactly as before.
     * Entries are looked up in [apkEntryNames] first, since patches adding many new files request
     * paths the archive does not have, and opening a large APK for each of them dominates patching.
     */
    private fun extractRootEntries(aliasedPath: String) {
        // The working directory holds on-disk alias paths, the archive holds original names.
        val apkPath = archiveNameOf(aliasedPath)
        val entries = if (apkPath in apkEntryNames) {
            listOf(apkPath)
        } else {
            // A patch may ask for a directory (and then list it), which staging used to provide.
            val prefix = "${apkPath.trimEnd('/')}/"
            apkEntryNames.filter { it.startsWith(prefix) }
        }
        if (entries.isEmpty()) return

        readInputEntries { apk -> entries.forEach { name -> apk.extractEntry(name) } }
    }

    /**
     * Resolve an archive entry name inside a directory, refusing names that escape it. Archive
     * names come from the input APK, so a crafted entry like `lib/../../x` must not become a
     * write outside the working directory. ARSCLib's own staging sanitizes names when it builds
     * its input sources; this is the equivalent guard for the paths extracted here.
     */
    private fun resolveInside(directory: File, entryName: String): File? {
        val resolved = directory.resolve(entryName).normalize().absoluteFile
        if (!resolved.startsWith(directory.normalize().absoluteFile)) {
            logger.warning("Refusing archive entry escaping the working directory: $entryName")
            return null
        }
        return resolved
    }

    private fun ZipFileInput.extractEntry(apkPath: String) {
        val entry = inputEntries[apkPath]?.takeIf { it.isFile } ?: return
        val destination = resolveInside(otherResourcesRootDirectory, aliasOf(apkPath)) ?: return
        if (destination.exists()) return
        destination.parentFile?.mkdirs()
        val hash = read(entry) { input -> destination.copyFromComputingHash(input) }
        if (!destination.exists()) return
        // Hash rather than (mtime, size): a patch usually rewrites the file within the same
        // filesystem timestamp tick, and same-length edits would otherwise read as unchanged.
        lazilyExtractedRootFiles[pathKey(destination)] = ExtractedRootFile(destination.length(), hash)
        fileSnapshotCache[pathKey(destination)] = destination.snapshot()
        logger.fine("Extracted root entry on demand: $apkPath")
    }

    /**
     * Copies [input] into this file while hashing what was written in the same pass, so a root
     * entry as large as a native library or a bundled asset never needs a full second read.
     */
    internal fun File.copyFromComputingHash(input: InputStream): Int {
        var hash = 1
        outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                for (i in 0 until read) hash = 31 * hash + buffer[i]
            }
        }
        return hash
    }

    /** Same result as `readBytes().contentHashCode()`, bounded to one buffer instead of the whole file. */
    internal fun File.contentHashStreaming(): Int {
        var hash = 1
        inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                for (i in 0 until read) hash = 31 * hash + buffer[i]
            }
        }
        return hash
    }

    /**
     * Add a file to the working directory.
     *
     * @param destPath The path of the file to add, relative to the package directory.
     * @param srcFile The file to add.
     * @param packageName The package name of the resources bundle this file should be added to. Defaults to the package name of the application. The package name should be the original package name before any patches are applied.
     * @return a File object representing the copied file.
     */
    override fun addFile(destPath: String, srcFile: File, packageName: String?): File {
        val pkgName = packageName ?: packageInfo.packageName
        val destFile =
            packageDirectories[pkgName]?.resolve(destPath) ?: throw PatchException("Package $pkgName not found")
        Files.copy(srcFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)

        return destFile
    }

    override fun deleteFile(path: String, packageName: String?) {
        val alias = aliasOf(path)

        // Decoded resources are package scoped and live in the working directory; removing the
        // file there is enough, the snapshot diff reports it as deleted.
        if (alias == "res" || alias.startsWith("res/") || alias == "package.json") {
            val pkgName = packageName ?: packageInfo.packageName
            val packageDirectory = packageDirectories[pkgName] ?: throw PatchException("Package $pkgName not found")
            val file = resolveInside(packageDirectory, alias)
                ?: throw PatchException("Refusing to delete \"$path\": it escapes the working directory")
            xmlStore.forget(alias, pkgName)

            // A directory stands for every file below it. The directory itself stays, as those of resources
            // that were never decoded exist as well, for patches to write files to.
            if (file.isDirectory) {
                file.walkTopDown().filter { it.isFile }.toList().forEach { Files.delete(it.toPath()) }
            } else {
                Files.deleteIfExists(file.toPath())
            }

            // A resource that was never decoded has no copy whose removal the snapshot diff would notice,
            // so it is recorded as one that was decoded and then deleted.
            onRequestDecoder?.packages?.get(pkgName)?.let { decodablePackage ->
                val deleted = if (alias in decodablePackage) sequenceOf(alias) else decodablePackage.pathsBelow(alias)
                deleted.forEach {
                    fileSnapshotCache.putIfAbsent(pathKey(packageDirectory.resolve(it)), UNDECODED_SNAPSHOT)
                }
            }
            return
        }

        if (alias == "AndroidManifest.xml" || alias == "resources.arsc") {
            throw PatchException("\"$path\" cannot be deleted")
        }

        // Anything else is an archive entry, as named by listApkEntries. A staged copy is removed,
        // but that alone is not enough: native libraries are never staged, and a copy extracted on
        // demand is not in the decode snapshot, so its removal would only discard the extraction
        // and leave the original entry in the output. Record the entry for exclusion instead, the
        // same way stripped native libraries are.
        val staged = resolveInside(otherResourcesRootDirectory, alias)
            ?: throw PatchException("Refusing to delete \"$path\": it escapes the working directory")
        val archiveName = archiveNameOf(alias)

        // A directory, either named with a trailing slash as archives list them or staged as one,
        // stands for everything below it.
        if (alias.endsWith("/") || staged.isDirectory) {
            val prefix = "${archiveName.trimEnd('/')}/"
            val removedStagedCopies = staged.exists() && staged.deleteRecursively()
            val entries = apkEntryNames.filter { it == archiveName || it.startsWith(prefix) }
            deletedArchiveEntries += entries
            if (entries.isEmpty() && !removedStagedCopies) {
                logger.fine { "Nothing to delete for \"$path\": not a decoded resource or an APK entry" }
            }
            return
        }

        val removedStagedCopy = Files.deleteIfExists(staged.toPath())
        if (archiveName in apkEntryNames) {
            deletedArchiveEntries += archiveName
        } else if (!removedStagedCopy) {
            logger.fine { "Nothing to delete for \"$path\": not a decoded resource or an APK entry" }
        }
    }

    override fun close() {
        packageDirectories.clear()
        modifiedResResources.clear()
        modifiedBinaryResources.clear()
        deletedFiles.clear()
        deletedResourceFiles.clear()
        deletedValuesFiles.clear()
        lazilyExtractedRootFiles.clear()
        relocatedRootFiles.clear()
        strippedLibraries.clear()
        deletedArchiveEntries.clear()
        uncompressedOverrides.clear()
        fileSnapshotCache = mutableMapOf()
        // The thread reads the APK that is closed here.
        catalogThread?.joinUninterruptibly()
        catalogThread = null
        catalogedDecoder = null
        idsReadAhead = null
        onRequestDecoder = null
        rawEntriesOnRequest = null
        decodedUpFront = emptyMap()
        holdInputModule = false
        validatedModule = null
        inputModule?.close()
        inputModule = null
    }
}
