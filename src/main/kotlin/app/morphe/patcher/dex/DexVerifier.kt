/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Debugging utility — validates DEX files and APKs using official Android SDK tools
 * and cross-DEX class hierarchy checks via dexlib2.
 * Not intended for production use.
 */

package app.morphe.patcher.dex

import app.morphe.patcher.apk.ApkSigner
import app.morphe.patcher.apk.ApkUtils
import app.morphe.patcher.util.mapInParallel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.MethodHandleType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.VersionMap
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.dexbacked.raw.HeaderItem
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.DualReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodHandleReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.Reference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import java.io.Reader
import java.util.logging.Logger
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory

interface DexVerifier {
    fun verifyDexFile(dexFile: File)
    fun verifyDexDirectory(dexDir: File)
    fun verifyApkFile(apkFile: File)
}

object NoOpDexVerifier : DexVerifier {
    override fun verifyDexFile(dexFile: File) {
        require(dexFile.isFile) { "DEX file does not exist" }
    }

    override fun verifyDexDirectory(dexDir: File) {
        require(dexDir.isDirectory) { "DEX directory does not exist" }
        dexDir.listFiles()?.forEach { verifyDexFile(it) }
    }

    override fun verifyApkFile(apkFile: File) {
        require(apkFile.isFile) { "APK file does not exist" }
    }
}

/**
 * Validates DEX files and APKs by shelling out to official Android SDK tools
 * and by performing cross-DEX class hierarchy and register type verification using dexlib2.
 *
 * This is a **debugging-only** utility. The SDK-tool methods require the Android SDK
 * build-tools to be installed. The class hierarchy checks have no external
 * dependencies beyond dexlib2 (already on the classpath).
 *
 * The register type check finds code that a device rejects with a `VerifyError`, such as a register that
 * holds an object of the wrong class for a field or method. It reads the classes of Android from the newest
 * platform that is installed in the Android SDK. Without one it still runs, but does not find a problem
 * that depends on how the classes of Android are related.
 *
 * Usage:
 * ```
 * val verifier = SdkDexVerifier(File("/path/to/android-sdk"))
 * verifier.verifyDexFile(File("classes.dex"))       // dexdump + d8 + register types
 * verifier.verifyDexDirectory(dexDir)               // dexdump + d8 + cross-DEX hierarchy checks + register types
 * verifier.verifyApkFile(File("patched.apk"))       // aapt2 + apksigner + zipalign
 * ```
 *
 * @param androidSdkPath Root of the Android SDK (i.e. the directory containing `build-tools/` and `platforms/`).
 * @param buildToolsVersion Specific build-tools version to use, or `null` to auto-detect the latest.
 */
class SdkDexVerifier(
    androidSdkPath: File,
    buildToolsVersion: String? = null
) : DexVerifier {
    private val logger = Logger.getLogger(this::class.java.name)

    private val buildToolsDir: File = run {
        val btRoot = androidSdkPath.resolve("build-tools")
        require(btRoot.isDirectory) {
            "Android SDK build-tools directory not found: $btRoot"
        }
        if (buildToolsVersion != null) {
            btRoot.resolve(buildToolsVersion).also {
                require(it.isDirectory) { "Build-tools version directory not found: $it" }
            }
        } else {
            // Pick the newest version directory (lexicographic sort works for semver with same-length segments).
            btRoot.listFiles { it.isDirectory }
                ?.maxByOrNull { it.name }
                ?: error("No build-tools versions found in $btRoot")
        }
    }

    private fun resolveTool(name: String): File {
        val candidates = listOf(name, "$name.exe", "$name.bat")
        return candidates.map { buildToolsDir.resolve(it) }
            .firstOrNull { it.exists() }
            ?: error("$name not found in $buildToolsDir (tried: ${candidates.joinToString()})")
    }

    private val dexdump = resolveTool("dexdump")
    private val d8 = resolveTool("d8")
    private val aapt2 = resolveTool("aapt2")
    private val apksigner = resolveTool("apksigner")
    private val zipalign = resolveTool("zipalign")

    private val androidJar = PlatformClasses.newestAndroidJar(androidSdkPath)

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Validate a single DEX file with both `dexdump` and `d8`, and check what its registers hold.
     * Classes that are in another DEX file are not known, so [verifyDexDirectory] can find more problems.
     *
     * @throws DexVerificationException if any check fails.
     */
    override fun verifyDexFile(dexFile: File) {
        require(dexFile.isFile) { "DEX file does not exist: $dexFile" }
        verifyWithDexdump(dexFile)
        verifyWithD8(dexFile)

        val classMap = DexBackedDexFile.fromInputStream(null, dexFile.inputStream().buffered())
            .classes.associateBy { it.type }
        val issues = withPlatformClasses { platformClasses ->
            findRegisterTypeIssues(classMap, classMap.mapValues { dexFile.name }, platformClasses)
        }
        reportProblems(toolFailures = emptyList(), issues)
    }

    /**
     * Validate every `.dex` file in [dexDir] (non-recursive).
     *
     * @throws DexVerificationException if any check fails on any file.
     */
    override fun verifyDexDirectory(dexDir: File) = verifyDexDirectory(dexDir, originalApk = null)

    /**
     * Validate every `.dex` file in [dexDir] (non-recursive), which was patched from the DEX files
     * of [originalApk], and ignore the problems the original DEX files already have.
     *
     * Unpatched apps can have hundreds of problems, such as code of a library that refers to an
     * optional dependency the app does not include. The original DEX files are checked only if the
     * patched ones have a problem, so an app without any takes no longer to verify.
     *
     * Methods and fields that do not exist are logged as a warning, and do not make the check fail.
     *
     * @param originalApk The APK before patching, or null to report every problem.
     * @throws DexVerificationException if any check fails that does not fail for the original.
     */
    internal fun verifyDexDirectory(dexDir: File, originalApk: File?) {
        require(dexDir.isDirectory) { "Not a directory: $dexDir" }
        val dexFiles = dexFilesIn(dexDir)
        logger.info { "Verifying ${dexFiles.size} DEX files with dexdump/d8" }
        val toolFailures = dexFiles.flatMap { dexFile ->
            DexTool.values().mapNotNull { tool -> findToolFailure(tool, dexFile) }
        }
        withPlatformClasses { platformClasses ->
            val issues = findIssues(dexDir, platformClasses)
            if (toolFailures.isEmpty() && issues.isEmpty()) return

            if (originalApk == null) {
                reportProblems(toolFailures, issues)
                return
            }

            logger.info { "Verifying the original DEX files to find which problems are new" }
            val originalDexDir = createTempDir("original-dex-verify-")
            try {
                extractDexFiles(originalApk, originalDexDir)
                reportProblems(
                    findNewToolFailures(toolFailures, originalDexDir),
                    findNewIssues(issues, originalDexDir, platformClasses)
                )
            } finally {
                originalDexDir.deleteRecursively()
            }
        }
    }

    /** Runs [action] with the classes of Android, or null if no platform is installed in the Android SDK. */
    private inline fun <T> withPlatformClasses(action: (PlatformClasses?) -> T): T {
        if (androidJar != null) return PlatformClasses(androidJar).use(action)

        logger.warning(
            "No Android platform is installed in the Android SDK, so register types are not checked against the " +
                "classes of Android"
        )
        return action(null)
    }

    /**
     * Validate an APK with `aapt2 dump`, `apksigner verify`, and `zipalign -c`.
     *
     * @throws DexVerificationException if any check fails.
     */
    override fun verifyApkFile(apkFile: File) {
        require(apkFile.isFile) { "APK file does not exist: $apkFile" }
        logger.info { "Verifying APK" }
        verifyWithAapt2(apkFile)
        verifyWithApksigner(apkFile)
        verifyWithZipalign(apkFile)
    }

    // -------------------------------------------------------------------------
    // Comparison with the original DEX files
    // -------------------------------------------------------------------------

    /**
     * @return The [failures] that are not also a failure of the original DEX files.
     */
    private fun findNewToolFailures(failures: List<ToolFailure>, originalDexDir: File): List<ToolFailure> {
        if (failures.isEmpty()) return emptyList()

        // Only whether a tool fails is compared. The output of d8 for the same file is not always the same.
        val originalDexFiles = dexFilesIn(originalDexDir)
        val originalFails = HashMap<Pair<DexTool, File>, Boolean>()
        fun failsOnOriginal(tool: DexTool, dexFile: File) =
            originalFails.getOrPut(tool to dexFile) { findToolFailure(tool, dexFile) != null }

        return failures.filter { failure ->
            val name = failure.dexFile.name
            val originalDexFile = originalDexFiles.find { it.name == name }
            if (originalDexFile != null) {
                if (!failsOnOriginal(failure.tool, originalDexFile)) return@filter true
                logger.warning(
                    "${failure.tool.toolName} cannot check $name, because it also fails on the original $name"
                )
                return@filter false
            }

            // Patched classes are moved to new DEX files. If d8 already fails on a class of the
            // original app, it also fails on the new file the class was moved to.
            if (failure.tool != DexTool.D8 || originalDexFiles.none { failsOnOriginal(DexTool.D8, it) }) {
                return@filter true
            }
            logger.warning(
                "d8 fails on $name, which patching added. This may not be a problem of the patches, " +
                    "because d8 also fails on an original DEX file:\n${failure.exception.message}"
            )
            false
        }
    }

    /**
     * @return The [issues] that the original DEX files do not have.
     */
    private fun findNewIssues(
        issues: List<DexIssue>,
        originalDexDir: File,
        platformClasses: PlatformClasses?
    ): List<DexIssue> {
        if (issues.isEmpty()) return emptyList()

        val methods = issues.filter { it.isRegisterType }.mapTo(HashSet()) { it.location }
        val originalKeys = findIssues(originalDexDir, platformClasses, methods).mapTo(HashSet()) { it.key }
        val newIssues = issues.filter { it.key !in originalKeys }
        val ignoredCount = issues.size - newIssues.size
        if (ignoredCount > 0) {
            logger.info("Ignored $ignoredCount issue(s) that the original app already has")
        }
        return newIssues
    }

    /**
     * Logs the issues that are only warnings.
     *
     * @throws DexVerificationException with a report of every other problem, if there are any.
     */
    private fun reportProblems(toolFailures: List<ToolFailure>, issues: List<DexIssue>) {
        val (warnings, errors) = issues.partition { it.isWarning }
        if (warnings.isNotEmpty()) {
            logger.warning(buildString {
                appendLine("Found ${warnings.size} use(s) of a method or field that does not exist, which fail if they are run:")
                appendLine()
                warnings.forEachIndexed { i, issue ->
                    appendLine("  ${i + 1}. ${issue.message}")
                }
            })
        }
        if (toolFailures.isEmpty() && errors.isEmpty()) return

        val (registerTypeIssues, hierarchyIssues) = errors.partition { it.isRegisterType }
        val report = buildString {
            toolFailures.forEach { appendLine(it.exception.message) }
            appendIssues("Cross-DEX class hierarchy verification", hierarchyIssues)
            appendIssues("Register type verification", registerTypeIssues)
        }
        logger.severe(report)
        throw DexVerificationException(report)
    }

    private fun StringBuilder.appendIssues(check: String, issues: List<DexIssue>) {
        if (issues.isEmpty()) return
        appendLine("$check found ${issues.size} issue(s):")
        appendLine()
        issues.forEachIndexed { i, issue ->
            appendLine("  ${i + 1}. ${issue.message}")
        }
    }

    private fun findToolFailure(tool: DexTool, dexFile: File): ToolFailure? = try {
        when (tool) {
            DexTool.DEXDUMP -> verifyWithDexdump(dexFile)
            DexTool.D8 -> verifyWithD8(dexFile)
        }
        null
    } catch (exception: DexVerificationException) {
        ToolFailure(tool, dexFile, exception)
    }

    private fun dexFilesIn(directory: File): List<File> {
        val dexFiles = directory.listFiles { f -> f.isFile && f.extension == "dex" }
            ?.sorted()
            ?: emptyList()
        require(dexFiles.isNotEmpty()) { "No .dex files found in $directory" }
        return dexFiles
    }

    private fun extractDexFiles(apkFile: File, directory: File) = ZipFile(apkFile).use { zip ->
        zip.entries().asSequence().filter { ApkUtils.dexEntryName.matches(it.name) }.forEach { entry ->
            zip.getInputStream(entry).use { input ->
                directory.resolve(entry.name).outputStream().use { input.copyTo(it) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Cross-DEX class hierarchy and register type verification (dexlib2-based)
    // -------------------------------------------------------------------------

    /**
     * Performs cross-DEX class hierarchy and register type verification on all `.dex` files in [directory].
     *
     * This catches errors that per-file tools (`dexdump`, `d8`) cannot detect, including:
     * - **Duplicate class definitions** across DEX files (undefined behavior in ART).
     * - **Hollowed-out class_defs** (STRIP_FAST artifacts with zeroed data offsets that still
     *   appear as empty shells — if ART picks these over the real definitions, you get
     *   `IncompatibleClassChangeError` or `NoSuchMethodError` at runtime).
     * - **Broken superclass chains** (a class references a superclass that doesn't exist in
     *   any DEX file).
     * - **Broken interface declarations** (a class declares it implements an interface that
     *   doesn't exist or isn't actually an interface).
     * - **invoke-interface on non-interfaces** (an `invoke-interface` instruction targets a
     *   method whose defining class is not an interface).
     * - **Wrong register types** (see [RegisterTypeVerifier]).
     *
     * @param registerTypeMethods The [Caller.signature] of the methods to check the register types of,
     * or null for all.
     * @return The issues found, which is empty if there are none.
     */
    private fun findIssues(
        directory: File,
        platformClasses: PlatformClasses?,
        registerTypeMethods: Set<String>? = null
    ): List<DexIssue> {
        require(directory.isDirectory) { "Not a directory: $directory" }
        val dexFiles = dexFilesIn(directory)

        logger.info("Running cross-DEX class hierarchy verification on ${dexFiles.size} files")

        // 1. Parse all DEX files and build a unified class map.
        //    Track which file each class came from for diagnostics.
        val classMap = HashMap<String, ClassDef>(65536)          // type -> ClassDef
        val classSourceMap = HashMap<String, String>(65536)      // type -> source filename
        val errors = mutableListOf<DexIssue>()

        for (file in dexFiles) {
            val dex = DexBackedDexFile.fromInputStream(null, file.inputStream().buffered())
            for (classDef in dex.classes) {
                val type = classDef.type
                val existing = classMap[type]
                if (existing != null) {
                    // Check if this is a hollowed-out duplicate (STRIP_FAST artifact).
                    val existingHollowed = isHollowedClass(existing)
                    val newHollowed = isHollowedClass(classDef)
                    if (existingHollowed && !newHollowed) {
                        // The existing entry is a hollow shell — replace with the real one.
                        classMap[type] = classDef
                        val hollowFile = classSourceMap[type]
                        errors.add(
                            DexIssue(
                                "DUPLICATE/HOLLOW", type, type,
                                "Class $type has a hollowed-out definition in " +
                                    "$hollowFile and a real definition in ${file.name}. " +
                                    "ART may load the wrong one depending on DEX ordering."
                            )
                        )
                        classSourceMap[type] = file.name
                    } else if (!existingHollowed && newHollowed) {
                        errors.add(
                            DexIssue(
                                "DUPLICATE/HOLLOW", type, type,
                                "Class $type has a real definition in " +
                                    "${classSourceMap[type]} and a hollowed-out definition in ${file.name}. " +
                                    "ART may load the wrong one depending on DEX ordering."
                            )
                        )
                    } else {
                        errors.add(
                            DexIssue(
                                "DUPLICATE", type, type,
                                "Class $type is defined in both " +
                                    "${classSourceMap[type]} and ${file.name}. " +
                                    "Duplicate class_defs within one APK have undefined behavior in ART."
                            )
                        )
                    }
                } else {
                    classMap[type] = classDef
                    classSourceMap[type] = file.name
                }
            }
        }

        // 2. Check superclass chains.
        for ((type, classDef) in classMap) {
            val superclass = classDef.superclass ?: continue // java.lang.Object has no super
            if (superclass !in classMap && !isFrameworkType(superclass)) {
                errors.add(
                    DexIssue(
                        "MISSING_SUPER", type, superclass,
                        "Class $type (in ${classSourceMap[type]}) declares " +
                            "superclass $superclass which is not defined in any DEX file " +
                            "(and is not a known framework type)."
                    )
                )
            }
        }

        // 3. Check interface declarations.
        for ((type, classDef) in classMap) {
            for (iface in classDef.interfaces) {
                val ifaceType = "L${iface.removePrefix("L")}" // normalize just in case
                val ifaceDef = classMap[ifaceType]
                if (ifaceDef == null) {
                    if (!isFrameworkType(ifaceType)) {
                        errors.add(
                            DexIssue(
                                "MISSING_IFACE", type, ifaceType,
                                "Class $type (in ${classSourceMap[type]}) declares " +
                                    "interface $ifaceType which is not defined in any DEX file."
                            )
                        )
                    }
                    continue
                }
                if (!AccessFlags.INTERFACE.isSet(ifaceDef.accessFlags)) {
                    errors.add(
                        DexIssue(
                            "NOT_INTERFACE", type, ifaceType,
                            "Class $type (in ${classSourceMap[type]}) declares it " +
                                "implements $ifaceType, but $ifaceType (in ${classSourceMap[ifaceType]}) " +
                                "is not an interface (access flags: 0x${ifaceDef.accessFlags.toString(16)})."
                        )
                    )
                }
            }
        }

        // 4. Validate all instruction references: method invokes, field accesses,
        //    type references, method handles, and polymorphic/custom invokes.
        //
        //    Pre-build lookup indices for methods and fields.
        val methodIndex = HashMap<String, HashSet<String>>(classMap.size * 2)
        val fieldIndex = HashMap<String, HashSet<String>>(classMap.size * 2)
        for ((type, cd) in classMap) {
            val mSigs = HashSet<String>()
            for (m in cd.methods) mSigs.add(methodSignature(m))
            methodIndex[type] = mSigs

            val fSigs = HashSet<String>()
            for (f in cd.fields) fSigs.add(fieldSignature(f))
            fieldIndex[type] = fSigs
        }

        // Memoizes the hierarchy walks below: real apps repeat the same (type, signature)
        // lookups across huge numbers of call sites (e.g. every call into a common base class).
        val hierarchyCache = HierarchyCache()

        for ((type, classDef) in classMap) {
            for (method in classDef.methods) {
                val impl = method.implementation ?: continue
                val caller = Caller(method, type, classSourceMap[type])
                for (insn in impl.instructions) {
                    if (insn !is ReferenceInstruction) continue

                    // Primary reference (present on all ReferenceInstructions).
                    validateReference(
                        insn.reference, insn.opcode, caller, type,
                        classMap, classSourceMap, methodIndex, fieldIndex, hierarchyCache, errors
                    )

                    // Secondary reference (invoke-polymorphic has a METHOD_PROTO as reference2).
                    if (insn is DualReferenceInstruction) {
                        validateReference(
                            insn.reference2, insn.opcode, caller, type,
                            classMap, classSourceMap, methodIndex, fieldIndex, hierarchyCache, errors
                        )
                    }
                }
            }
        }

        if (errors.isEmpty()) {
            logger.info { "Cross-DEX class hierarchy verification: OK (${classMap.size} classes across ${dexFiles.size} files)" }
        }
        return errors + findRegisterTypeIssues(classMap, classSourceMap, platformClasses, registerTypeMethods)
    }

    /**
     * Checks what the registers hold in every method, and not only in the patched ones. A patch that changes
     * a class can also break the code of another class that uses it.
     *
     * @param methods The [Caller.signature] of the methods to check, or null for all.
     */
    private fun findRegisterTypeIssues(
        classMap: Map<String, ClassDef>,
        classSourceMap: Map<String, String>,
        platformClasses: PlatformClasses?,
        methods: Set<String>? = null
    ): List<DexIssue> {
        if (methods?.isEmpty() == true) return emptyList()

        val verifier = RegisterTypeVerifier(ClassHierarchy(classMap, platformClasses))
        val issues = classMap.values.chunked(CLASSES_PER_TASK).mapInParallel { classDefs ->
            classDefs.flatMap { classDef ->
                val type = classDef.type
                classDef.methods.flatMap { method ->
                    val caller = Caller(method, type, classSourceMap[type])
                    if (methods != null && caller.signature !in methods) return@flatMap emptyList()
                    verifier.findProblems(method).map { problem ->
                        DexIssue(
                            REGISTER_TYPE, caller.signature, problem.cause,
                            "In ${DexFormatter.INSTANCE.getMethodDescriptor(method)} (${classSourceMap[type]}): " +
                                problem.description
                        )
                    }
                }
            }
        }.flatten()

        if (issues.isEmpty() && methods == null) logger.info { "Register type verification: OK" }
        return issues
    }

    // -------------------------------------------------------------------------
    // Individual tool wrappers
    // -------------------------------------------------------------------------

    /**
     * `dexdump -d <file>` — full disassembly validates header, checksum,
     * class_defs, and instruction encoding.
     */
    private fun verifyWithDexdump(dexFile: File) {
        logger.fine { "Running dexdump on ${dexFile.name}" }
        exec(
            listOf(dexdump.absolutePath, "-d", dexFile.absolutePath),
            toolName = "dexdump",
            targetName = dexFile.name
        )
        logger.fine { "dexdump: ${dexFile.name} OK" }
    }

    /**
     * `d8 [--min-api 26] --output <tmpDir> <file>` - re-processes the DEX
     * through Google's compiler front-end, catching deeper structural issues.
     *
     * Without `--min-api`, d8 compiles for the oldest API level that loads the DEX version of the
     * file, which is API level 1 for version 035. Everything must then fit in a single DEX file,
     * and desugaring for API level 1 adds methods, so a valid DEX file close to the 64K method
     * limit fails with "Cannot fit requested classes in a single dex file". Files of these old
     * versions are compiled for [D8_MIN_API] instead. Newer versions are left to d8, which refuses
     * some of them with any `--min-api`.
     */
    private fun verifyWithD8(dexFile: File) {
        logger.fine { "Running d8 on ${dexFile.name}" }
        val tmpDir = createTempDir("d8-verify-")
        try {
            val minApi = if (readDexVersion(dexFile) < VersionMap.mapApiToDexVersion(D8_MIN_API)) {
                listOf("--min-api", D8_MIN_API.toString())
            } else {
                emptyList()
            }
            exec(
                listOf(d8.absolutePath) + minApi + listOf(
                    "--output", tmpDir.absolutePath,
                    dexFile.absolutePath
                ),
                toolName = "d8",
                targetName = dexFile.name
            )
            logger.fine { "d8: ${dexFile.name} OK" }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /**
     * `aapt2 dump badging <apk>` — validates manifest and resource table.
     */
    private fun verifyWithAapt2(apkFile: File) {
        logger.fine { "Running aapt2 dump on ${apkFile.name}" }
        exec(
            listOf(aapt2.absolutePath, "dump", "badging", apkFile.absolutePath),
            toolName = "aapt2",
            targetName = apkFile.name
        )
        logger.fine { "aapt2: ${apkFile.name} OK" }
    }

    /**
     * `apksigner verify --min-sdk-version <level> --verbose <apk>` - validates APK signature schemes and
     * ZIP integrity.
     *
     * Without `--min-sdk-version`, an APK is verified for the oldest version it declares. Versions before
     * Android 7 only know the v1 scheme, which Morphe does not sign with, as it does not support them.
     */
    private fun verifyWithApksigner(apkFile: File) {
        logger.fine { "Running apksigner verify on ${apkFile.name}" }
        exec(
            listOf(
                apksigner.absolutePath, "verify",
                "--min-sdk-version", ApkSigner.lowestSdkVersion(apkFile).toString(),
                "--verbose", apkFile.absolutePath
            ),
            toolName = "apksigner",
            targetName = apkFile.name
        )
        logger.fine { "apksigner: ${apkFile.name} OK" }
    }

    /**
     * `zipalign -c -v 4 <apk>` — checks 4-byte alignment.
     */
    private fun verifyWithZipalign(apkFile: File) {
        logger.fine { "Running zipalign check on ${apkFile.name}" }
        exec(
            listOf(zipalign.absolutePath, "-c", "-v", "4", apkFile.absolutePath),
            toolName = "zipalign",
            targetName = apkFile.name
        )
        logger.fine { "zipalign: ${apkFile.name} OK" }
    }

    // -------------------------------------------------------------------------
    // Internals
    // -------------------------------------------------------------------------

    /**
     * Runs [command] and reads its stdout and stderr. Throws [DexVerificationException]
     * with the start and end of that output if the exit code is non-zero.
     */
    private fun exec(command: List<String>, toolName: String, targetName: String) {
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()

        val output = process.inputStream.bufferedReader().use(::readBoundedOutput)
        val exitCode = process.waitFor()

        if (exitCode != 0) {
            throw DexVerificationException(
                "$toolName failed on $targetName (exit code $exitCode):\n$output"
            )
        }
    }

    private fun createTempDir(prefix: String): File =
        createTempDirectory(prefix).toFile()

    /**
     * Reads the DEX version from the header of [dexFile], such as 35.
     *
     * @return The version, or -1 if the file does not start with a DEX magic.
     */
    private fun readDexVersion(dexFile: File): Int =
        HeaderItem.getVersion(dexFile.inputStream().use { it.readNBytes(HeaderItem.MAGIC_SIZE) }, 0)

    private enum class DexTool(val toolName: String) {
        DEXDUMP("dexdump"),
        D8("d8")
    }

    private class ToolFailure(val tool: DexTool, val dexFile: File, val exception: DexVerificationException)

    /**
     * A problem of the class hierarchy or of the types of registers.
     *
     * @param kind The check that failed.
     * @param location The class or method that has the problem.
     * @param target What the class or method refers to.
     * @param description The problem in words, for the report.
     */
    private class DexIssue(kind: String, val location: String, target: String, description: String) {
        /**
         * Is the same for the same problem before and after patching. The message is not, as it has
         * the name of the DEX file, and patched classes are written to a different DEX file.
         */
        val key = Triple(kind, location, target)

        val message = "[$kind] $description"

        /**
         * Whether the problem does not make the verification fail. Extensions support several versions
         * of an app, and can have code for other versions that uses methods and fields this one does not have.
         */
        val isWarning = kind == "INVOKE_MISSING_METHOD" || kind == "FIELD_MISSING"

        val isRegisterType = kind == REGISTER_TYPE
    }

    /**
     * The method an instruction is in.
     */
    private class Caller(private val method: Method, private val type: String, private val dexName: String?) {
        /**
         * Has the parameters and return type, to tell overloaded methods apart.
         */
        val signature get() = "$type->${methodSignature(method)}"

        override fun toString() = "$type->${method.name} ($dexName)"
    }

    companion object {
        /**
         * The API level d8 compiles DEX files of old versions for: Android 8.0, the oldest
         * release Morphe supports.
         */
        private const val D8_MIN_API = 26

        /** The kind of the issues that [RegisterTypeVerifier] finds. */
        private const val REGISTER_TYPE = "REGISTER_TYPE"

        /** How many classes a task checks the register types of. An app has too many for a task each. */
        private const val CLASSES_PER_TASK = 256

        /**
         * Well-known framework type prefixes that won't be present in the APK's DEX files.
         * We skip verification for these since they're provided by the Android framework at runtime.
         */
        private val FRAMEWORK_PREFIXES = arrayOf(
            "Ljava/",
            "Ljavax/",
            "Ldalvik/",
            "Landroid/",
            "Landroidx/",
            "Lcom/android/",
            "Lcom/google/android/",
            "Lsun/",
            "Llibcore/",
            "Lorg/json/",
            "Lorg/xml/",
            "Lorg/w3c/",
            "Lorg/xmlpull/",
            "Lorg/apache/",
            "Ljunit/",
            "Lkotlin/",
            "Lkotlinx/",

            // OEM frameworks
            "Lcom/miui/",
            "Lcom/huawei/",
            "Lcom/samsung/",

            // okhttp references these crypto frameworks even if not available, which can cause false alarms.
            "Lorg/conscrypt/",
            "Lorg/bouncycastle/",
            "Lorg/openjsse/"
        )

        private const val OBJECT_TYPE = "Ljava/lang/Object;"

        /**
         * The methods of `java.lang.Object` that other classes inherit, as [methodSignature] formats them.
         * ART also resolves a constructor that a class does not have to the one of its superclass.
         */
        private val OBJECT_METHODS = setOf(
            "<init>||V",
            "clone||Ljava/lang/Object;",
            "equals|Ljava/lang/Object;|Z",
            "finalize||V",
            "getClass||Ljava/lang/Class;",
            "hashCode||I",
            "notify||V",
            "notifyAll||V",
            "toString||Ljava/lang/String;",
            "wait||V",
            "wait|J|V",
            "wait|J,I|V"
        )

        /**
         * Returns `true` if [type] is a well-known Android framework or standard library type
         * that would not be defined in the APK's DEX files, or if it is an array type
         * (array types are synthetic runtime types that inherit from java.lang.Object).
         */
        private fun isFrameworkType(type: String): Boolean =
            type.startsWith("[") || FRAMEWORK_PREFIXES.any { type.startsWith(it) }

        /**
         * Returns `true` if [classDef], which has the name of a framework type, is a stub that R8 adds
         * for Android versions without that type. Other versions use the class of the framework instead.
         */
        private fun isFrameworkStub(classDef: ClassDef): Boolean =
            AccessFlags.SYNTHETIC.isSet(classDef.accessFlags) &&
                classDef.fields.none() &&
                classDef.methods.all { it.name == "<clinit>" }

        // -----------------------------------------------------------------
        // Reference validation dispatcher
        // -----------------------------------------------------------------

        /**
         * Validates a single [Reference] extracted from an instruction.
         * Dispatches to the appropriate check based on the reference's runtime type.
         */
        private fun validateReference(
            ref: Reference,
            opcode: Opcode,
            caller: Caller,
            callerType: String,
            classMap: Map<String, ClassDef>,
            classSourceMap: Map<String, String>,
            methodIndex: Map<String, Set<String>>,
            fieldIndex: Map<String, Set<String>>,
            cache: HierarchyCache,
            errors: MutableList<DexIssue>
        ) {
            when (ref) {
                is MethodReference -> validateMethodRef(ref, opcode, caller, callerType, classMap, classSourceMap, methodIndex, cache, errors)
                is FieldReference -> validateFieldRef(ref, opcode, caller, classMap, classSourceMap, fieldIndex, cache, errors)
                is TypeReference -> validateTypeRef(ref, opcode, caller, classMap, errors)
                is MethodHandleReference -> validateMethodHandleRef(ref, opcode, caller, callerType, classMap, classSourceMap, methodIndex, fieldIndex, cache, errors)
                // MethodProtoReference (const-method-type, invoke-polymorphic reference2):
                //   Contains only parameter types and a return type — no class or member name.
                //   Nothing to cross-validate against the class pool.
                // CallSiteReference (invoke-custom): the bootstrap method handle is typically
                //   a framework method (e.g. LambdaMetafactory). We validate the embedded
                //   MethodHandleReference if present.
                is com.android.tools.smali.dexlib2.iface.reference.CallSiteReference -> {
                    validateMethodHandleRef(
                        ref.methodHandle, opcode, caller, callerType,
                        classMap, classSourceMap, methodIndex, fieldIndex, cache, errors
                    )
                }
                // StringReference, MethodProtoReference, etc. — no class/member to validate.
            }
        }

        // -----------------------------------------------------------------
        // Method reference validation
        // -----------------------------------------------------------------

        private val INVOKE_INTERFACE_OPCODES = setOf(
            Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE
        )

        private val INVOKE_SUPER_OPCODES = setOf(
            Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE
        )

        private fun validateMethodRef(
            ref: MethodReference,
            opcode: Opcode,
            caller: Caller,
            callerType: String,
            classMap: Map<String, ClassDef>,
            classSourceMap: Map<String, String>,
            methodIndex: Map<String, Set<String>>,
            cache: HierarchyCache,
            errors: MutableList<DexIssue>
        ) {
            val definingClass = ref.definingClass
            if (isFrameworkType(definingClass)) return

            val targetClassDef = classMap[definingClass]
            if (targetClassDef == null) {
                errors.add(
                    DexIssue(
                        "INVOKE_MISSING_CLASS", caller.signature, methodTarget(ref),
                        "In $caller: ${opcode.name} targets " +
                            "${definingClass}->${ref.name}, but $definingClass is not " +
                            "defined in any DEX file."
                    )
                )
                return
            }

            // invoke-interface: defining class must be an interface.
            if (opcode in INVOKE_INTERFACE_OPCODES) {
                if (!AccessFlags.INTERFACE.isSet(targetClassDef.accessFlags)) {
                    errors.add(
                        DexIssue(
                            "INVOKE_IFACE_NOT_IFACE", caller.signature, methodTarget(ref),
                            "In $caller: invoke-interface targets " +
                                "${definingClass}->${ref.name}, but $definingClass " +
                                "(in ${classSourceMap[definingClass]}) is not an interface " +
                                "(access flags: 0x${targetClassDef.accessFlags.toString(16)})."
                        )
                    )
                }
            }

            // invoke-super: the defining class must be a supertype of the class of the caller. Any
            // other invoke can be of an unrelated object.
            if (opcode in INVOKE_SUPER_OPCODES && !isSupertype(definingClass, callerType, classMap)) {
                errors.add(
                    DexIssue(
                        "INVOKE_SUPER_NOT_SUPER", caller.signature, methodTarget(ref),
                        "In $caller: ${opcode.name} targets " +
                            "${definingClass}->${ref.name}, but $definingClass is not " +
                            "a supertype of $callerType. ART rejects the class at runtime."
                    )
                )
            }

            // Check method existence.
            val refSig = methodRefSignature(ref)
            val found = findMethodInHierarchyCached(definingClass, refSig, classMap, methodIndex, cache)

            if (!found) {
                errors.add(
                    DexIssue(
                        "INVOKE_MISSING_METHOD", caller.signature, methodTarget(ref),
                        "In $caller: ${opcode.name} targets " +
                            "${definingClass}->${ref.name}(${ref.parameterTypes.joinToString(",")})${ref.returnType}, " +
                            "but no such method exists on $definingClass or any of its supertypes."
                    )
                )
            }
        }

        // -----------------------------------------------------------------
        // Field reference validation
        // -----------------------------------------------------------------

        private fun validateFieldRef(
            ref: FieldReference,
            opcode: Opcode,
            caller: Caller,
            classMap: Map<String, ClassDef>,
            classSourceMap: Map<String, String>,
            fieldIndex: Map<String, Set<String>>,
            cache: HierarchyCache,
            errors: MutableList<DexIssue>
        ) {
            val definingClass = ref.definingClass
            if (isFrameworkType(definingClass)) return

            if (definingClass !in classMap) {
                errors.add(
                    DexIssue(
                        "FIELD_MISSING_CLASS", caller.signature, fieldTarget(ref),
                        "In $caller: ${opcode.name} targets " +
                            "${definingClass}->${ref.name}:${ref.type}, but $definingClass is not " +
                            "defined in any DEX file."
                    )
                )
                return
            }

            val refSig = fieldRefSignature(ref)

            // Fields resolve up the hierarchy (both instance and static).
            val found = findFieldInHierarchyCached(definingClass, refSig, classMap, fieldIndex, cache)

            if (!found) {
                errors.add(
                    DexIssue(
                        "FIELD_MISSING", caller.signature, fieldTarget(ref),
                        "In $caller: ${opcode.name} targets " +
                            "${definingClass}->${ref.name}:${ref.type}, " +
                            "but no such field exists on $definingClass or any of its supertypes."
                    )
                )
            }
        }

        // -----------------------------------------------------------------
        // Type reference validation
        // -----------------------------------------------------------------

        private fun validateTypeRef(
            ref: TypeReference,
            opcode: Opcode,
            caller: Caller,
            classMap: Map<String, ClassDef>,
            errors: MutableList<DexIssue>
        ) {
            var typeDesc = ref.type

            // Array types: peel off leading '[' to get the element type.
            while (typeDesc.startsWith("[")) typeDesc = typeDesc.substring(1)

            // Primitive types (Z, B, C, S, I, J, F, D, V) are always valid.
            if (typeDesc.length == 1) return

            if (isFrameworkType(typeDesc)) return

            if (typeDesc !in classMap) {
                errors.add(
                    DexIssue(
                        "TYPE_MISSING", caller.signature, typeDesc,
                        "In $caller: ${opcode.name} references type " +
                            "${ref.type}, but $typeDesc is not defined in any DEX file."
                    )
                )
            }
        }

        // -----------------------------------------------------------------
        // MethodHandle reference validation
        // -----------------------------------------------------------------

        private fun validateMethodHandleRef(
            ref: MethodHandleReference,
            opcode: Opcode,
            caller: Caller,
            callerType: String,
            classMap: Map<String, ClassDef>,
            classSourceMap: Map<String, String>,
            methodIndex: Map<String, Set<String>>,
            fieldIndex: Map<String, Set<String>>,
            cache: HierarchyCache,
            errors: MutableList<DexIssue>
        ) {
            val member = ref.memberReference
            when (ref.methodHandleType) {
                MethodHandleType.INVOKE_STATIC,
                MethodHandleType.INVOKE_INSTANCE,
                MethodHandleType.INVOKE_CONSTRUCTOR,
                MethodHandleType.INVOKE_DIRECT,
                MethodHandleType.INVOKE_INTERFACE -> {
                    if (member is MethodReference) {
                        // Treat invoke-instance/invoke-interface handles as virtual dispatch,
                        // others as direct.
                        val pseudoOpcode = when (ref.methodHandleType) {
                            MethodHandleType.INVOKE_INTERFACE -> Opcode.INVOKE_INTERFACE
                            MethodHandleType.INVOKE_INSTANCE -> Opcode.INVOKE_VIRTUAL
                            else -> Opcode.INVOKE_STATIC // direct/static/constructor → no hierarchy walk
                        }
                        validateMethodRef(member, pseudoOpcode, caller, callerType, classMap, classSourceMap, methodIndex, cache, errors)
                    }
                }
                MethodHandleType.STATIC_PUT,
                MethodHandleType.STATIC_GET,
                MethodHandleType.INSTANCE_PUT,
                MethodHandleType.INSTANCE_GET -> {
                    if (member is FieldReference) {
                        val pseudoOpcode = when (ref.methodHandleType) {
                            MethodHandleType.STATIC_GET -> Opcode.SGET
                            MethodHandleType.STATIC_PUT -> Opcode.SPUT
                            MethodHandleType.INSTANCE_GET -> Opcode.IGET
                            else -> Opcode.IPUT
                        }
                        validateFieldRef(member, pseudoOpcode, caller, classMap, classSourceMap, fieldIndex, cache, errors)
                    }
                }
            }
        }

        private fun methodTarget(ref: MethodReference) = "${ref.definingClass}->${methodRefSignature(ref)}"

        private fun fieldTarget(ref: FieldReference) = "${ref.definingClass}->${fieldRefSignature(ref)}"

        /**
         * Creates a signature string for a declared [Method] for use in lookup.
         * Format: "name|param1,param2,...|returnType"
         */
        private fun methodSignature(method: Method): String = buildString {
            append(method.name)
            append('|')
            method.parameterTypes.joinTo(this, ",")
            append('|')
            append(method.returnType)
        }

        /**
         * Creates a signature string from a [MethodReference] to match against [methodSignature].
         */
        private fun methodRefSignature(ref: MethodReference): String = buildString {
            append(ref.name)
            append('|')
            ref.parameterTypes.joinTo(this, ",")
            append('|')
            append(ref.returnType)
        }

        /**
         * Creates a signature string for a declared [Field] for use in lookup.
         * Format: "name|type"
         */
        private fun fieldSignature(field: Field): String = "${field.name}|${field.type}"

        /**
         * Creates a signature string from a [FieldReference] to match against [fieldSignature].
         */
        private fun fieldRefSignature(ref: FieldReference): String = "${ref.name}|${ref.type}"

        /**
         * Per-run memoization for the hierarchy walks below, keyed first by the walk's starting
         * class since the same start type recurs across many call sites (e.g. common base
         * classes), then by the signature/candidate checked from that start.
         */
        private class HierarchyCache {
            val methods = HashMap<String, HashMap<String, Boolean>>(1024, 0.5f)
            val fields = HashMap<String, HashMap<String, Boolean>>(1024, 0.5f)
        }

        private fun findMethodInHierarchyCached(
            startType: String,
            signature: String,
            classMap: Map<String, ClassDef>,
            methodIndex: Map<String, Set<String>>,
            cache: HierarchyCache
        ): Boolean {
            val bySignature = cache.methods.getOrPut(startType) { HashMap() }
            bySignature[signature]?.let { return it }

            val found = findMethodInHierarchy(startType, signature, classMap, methodIndex)
            bySignature[signature] = found
            return found
        }

        private fun findFieldInHierarchyCached(
            startType: String,
            signature: String,
            classMap: Map<String, ClassDef>,
            fieldIndex: Map<String, Set<String>>,
            cache: HierarchyCache
        ): Boolean {
            val bySignature = cache.fields.getOrPut(startType) { HashMap() }
            bySignature[signature]?.let { return it }

            val found = findFieldInHierarchy(startType, signature, classMap, fieldIndex)
            bySignature[signature] = found
            return found
        }

        /**
         * Walks the class hierarchy (superclasses and interfaces) starting from [startType],
         * looking for a method matching [signature]. Returns `true` if found.
         * Assumes that framework types (which we can't inspect) have the method, except for
         * `java.lang.Object`. Every walk reaches it, so no method would ever be missing.
         */
        private fun findMethodInHierarchy(
            startType: String,
            signature: String,
            classMap: Map<String, ClassDef>,
            methodIndex: Map<String, Set<String>>
        ): Boolean {
            val visited = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(startType)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!visited.add(current)) continue

                if (current == OBJECT_TYPE) {
                    if (signature in OBJECT_METHODS) return true
                    continue
                }

                // Check if the method is declared on this class.
                if (methodIndex[current]?.contains(signature) == true) return true

                // If this is a framework type we can't inspect, assume the method exists.
                val classDef = classMap[current]
                if (isFrameworkType(current) && (classDef == null || isFrameworkStub(classDef))) return true
                if (classDef == null) continue

                // Walk superclass.
                classDef.superclass?.let { sup ->
                    if (sup !in visited) queue.add(sup)
                }

                // Walk interfaces.
                for (iface in classDef.interfaces) {
                    if (iface !in visited) queue.add(iface)
                }
            }

            return false
        }

        /**
         * Returns `true` if [candidateSupertype], a class of the app, is in the supertype hierarchy
         * of [subtype]. Walks superclasses and interfaces. No type of the framework extends a class of
         * the app, so the walk ends there. Returns `true` if a class is missing, which is another problem.
         */
        private fun isSupertype(
            candidateSupertype: String,
            subtype: String,
            classMap: Map<String, ClassDef>
        ): Boolean {
            val visited = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(subtype)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!visited.add(current)) continue

                if (current == candidateSupertype) return true

                val classDef = classMap[current] ?: if (isFrameworkType(current)) continue else return true

                classDef.superclass?.let { sup ->
                    if (sup !in visited) queue.add(sup)
                }
                for (iface in classDef.interfaces) {
                    if (iface !in visited) queue.add(iface)
                }
            }

            return false
        }

        /**
         * Walks the class hierarchy (superclasses and interfaces) starting from [startType],
         * looking for a field matching [signature]. Returns `true` if found.
         * Assumes that framework types (which we can't inspect) have the field, except for
         * `java.lang.Object`, which has none that apps can use.
         */
        private fun findFieldInHierarchy(
            startType: String,
            signature: String,
            classMap: Map<String, ClassDef>,
            fieldIndex: Map<String, Set<String>>
        ): Boolean {
            val visited = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(startType)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!visited.add(current)) continue

                if (current == OBJECT_TYPE) continue

                if (fieldIndex[current]?.contains(signature) == true) return true

                val classDef = classMap[current]
                if (isFrameworkType(current) && (classDef == null || isFrameworkStub(classDef))) return true
                if (classDef == null) continue
                classDef.superclass?.let { sup ->
                    if (sup !in visited) queue.add(sup)
                }
                for (iface in classDef.interfaces) {
                    if (iface !in visited) queue.add(iface)
                }
            }

            return false
        }

        /**
         * Heuristic: a "hollowed-out" class is a STRIP_FAST artifact where the class_def
         * exists but all data-referencing fields were zeroed. This manifests as a class with
         * no methods, no fields, and no interfaces — which is extremely unusual for a real class
         * (even marker interfaces usually extend something meaningful).
         *
         * We also check: if the class has a non-trivial superclass but zero methods/fields/interfaces,
         * it's almost certainly hollowed.
         */
        private fun isHollowedClass(classDef: ClassDef): Boolean {
            if (classDef.methods.none() &&
                classDef.fields.none() &&
                classDef.interfaces.isEmpty() &&
                classDef.superclass != null &&
                classDef.superclass != "Ljava/lang/Object;"
            ) {
                return true
            }
            // A class with a superclass other than Object, no interfaces, AND no methods
            // is suspicious but might be legitimate (e.g. a class that only inherits).
            // Be conservative: also flag classes with Object super but originally had interfaces.
            if (classDef.methods.none() &&
                classDef.fields.none() &&
                classDef.interfaces.isEmpty() &&
                classDef.annotations.none()
            ) {
                // Truly empty — could be a hollowed shell or a trivial marker.
                // Only flag if it's not java.lang.Object itself.
                return classDef.type != "Ljava/lang/Object;"
            }
            return false
        }

        /**
         * Kotlin-friendly extension: checks if an [Iterable] has no elements
         * without materializing a collection.
         */
        private fun <T> Iterable<T>.none(): Boolean = !iterator().hasNext()
    }
}

/**
 * Number of characters [readBoundedOutput] keeps from each end of the output.
 */
private const val OUTPUT_EDGE_LENGTH = 2048

/**
 * Reads [reader] to the end, keeping only the first and last [OUTPUT_EDGE_LENGTH] characters.
 * Output such as that of `dexdump -d` can be far too large to hold in memory.
 *
 * @return The whole output if nothing was dropped, otherwise both ends with the number of
 * dropped characters between them.
 */
internal fun readBoundedOutput(reader: Reader): String {
    val head = StringBuilder()
    // The last characters that did not fit in head.
    val tail = StringBuilder()
    var dropped = 0L

    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = reader.read(buffer)
        if (read < 0) break

        val headCount = minOf(read, OUTPUT_EDGE_LENGTH - head.length)
        head.append(buffer, 0, headCount)
        tail.append(buffer, headCount, read - headCount)

        val excess = tail.length - OUTPUT_EDGE_LENGTH
        if (excess > 0) {
            tail.delete(0, excess)
            dropped += excess
        }
    }

    if (dropped > 0) head.append("\n\n... [truncated $dropped chars] ...\n\n")
    return head.append(tail).toString()
}

/**
 * Thrown when an Android SDK verification tool reports a failure.
 */
class DexVerificationException(message: String) : RuntimeException(message)
