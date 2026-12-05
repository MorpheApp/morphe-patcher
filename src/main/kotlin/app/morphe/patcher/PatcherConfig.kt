/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

package app.morphe.patcher

import app.morphe.patcher.dex.DexVerifier
import app.morphe.patcher.dex.NoOpDexVerifier
import app.morphe.patcher.resource.CpuArchitecture
import app.morphe.patcher.resource.ResourceMode
import java.io.File
import java.util.logging.Logger

/**
 * The configuration for the patcher.
 *
 * @param apkFile The apk file to patch.
 * @param temporaryFilesPath A path to a folder to store temporary files in.
 * @param verifier The output verifier to use.
 * @param fileWorkspacePath Temporary file workspace that patches may use.
 * @param targetPatcherVersion The version of Morphe Patcher whose behavior patching uses, such as `2.0.0`.
 * Every behavior of that version applies, regardless of the versions the patch bundles were built for.
 * Null, the default, decides each behavior that changed in a way older patches may not expect by the
 * versions the patch bundles of the added patches were built for, as the `Patcher-Version` attribute of
 * their manifests declares it. Some apply once any bundle is built for the version that changed it, others
 * only if every bundle is. Patches not loaded from a bundle, or loaded from a bundle that does not declare
 * its version, use the newest fingerprint matching behavior and the oldest version of every other behavior.
 * @param validate If extra validation checks are done. Currently, every [Fingerprint.match] and
 * [Fingerprint.matchOrNull] must match at most one method, the same as using `matchSingle()`.
 * Slow fingerprints and patches are also logged, as is an [app.morphe.patcher.patch.AppTarget] of the version
 * being patched whose `minSdk` does not match the minSdkVersion of the APK. Patching fails if a class given
 * an interface with `addPatchInterface()` does not implement every method of the interface.
 * Patches can check [app.morphe.patcher.patch.validate] to do their own validation checks.
 * @param progress Receives how far the patcher got with the work it does besides executing patches.
 * @param obbFiles The OBB files of the bundle the APK was merged from, keyed by their path inside the bundle,
 * such as `Android/obb/com.example/main.1.com.example.obb`. [app.morphe.patcher.apk.ApkMerger.extractObbFiles]
 * extracts them. Patches read them through [PackageMetadata.obbFiles]. The files must exist until patching
 * is done, and patches do not change them.
 */
class PatcherConfig(
    internal val apkFile: File,
    private val temporaryFilesPath: File = File("morphe-temporary-files"),
    internal val keepArchitectures: Set<CpuArchitecture> = emptySet(),
    internal val verifier: DexVerifier = NoOpDexVerifier,
    private val fileWorkspacePath: File? = null,
    internal val targetPatcherVersion: String? = null,
    internal val validate: Boolean = false,
    internal val progress: PatcherProgress? = null,
    internal val obbFiles: Map<String, File> = emptyMap()
) {
    private val logger = Logger.getLogger(PatcherConfig::class.java.name)

    /**
     * The path to the file workspace directory.
     * This directory has write access and can be used for temporary files.
     */
    val fileWorkspace: File = fileWorkspacePath ?: temporaryFilesPath.resolve("workspace")

    /**
     * The mode to use for resource decoding and compiling.
     *
     * @see ResourceMode
     */
    internal var resourceMode = ResourceMode.NONE

    /**
     * Whether bytecode is decoded and compiled, which only bytecode patches need.
     */
    internal var bytecodeEnabled = false

    /**
     * The behaviors of Morphe Patcher that apply to the patches being applied.
     * Resolved when patches are added, see [resolvePatcherBehaviors].
     */
    internal var behaviors: Set<PatcherBehavior> = emptySet()

    /**
     * Whether [behavior] applies to the patches being applied.
     */
    internal fun uses(behavior: PatcherBehavior) = behavior in behaviors

    /**
     * The path to the temporary apk files directory.
     */
    internal val apkFiles = temporaryFilesPath.resolve("apk")

    /**
     * The path to the temporary patched files directory.
     */
    internal val patchedFiles = temporaryFilesPath.resolve("patched")

    /**
     * Initialize the temporary files' directories.
     * This will delete the existing temporary files directory if it exists.
     */
    internal fun initializeTemporaryFilesDirectories() {
        temporaryFilesPath.apply {
            if (exists()) {
                logger.info("Deleting existing temporary files directory")

                if (!deleteRecursively()) {
                    logger.severe("Failed to delete existing temporary files directory")
                }
            }
        }

        apkFiles.mkdirs()
        patchedFiles.mkdirs()
    }
}
