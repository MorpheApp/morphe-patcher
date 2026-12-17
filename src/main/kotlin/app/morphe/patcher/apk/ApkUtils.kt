/*
 * Code hard forked from:
 * https://github.com/revanced/revanced-library/tree/06733072045c8016a75f232dec76505c0ba2e1cd
 */

package app.morphe.patcher.apk

import app.morphe.patcher.PatcherResult
import app.morphe.patcher.TaskProgress
import app.morphe.patcher.apk.ApkSigner.newApkSigner
import app.morphe.patcher.apk.ApkSigner.newPrivateKeyCertificatePair
import app.morphe.patcher.logging.PhaseTimings
import app.morphe.patcher.profile.BaselineProfile
import com.android.apksig.ApkVerifier
import com.android.apksig.apk.ApkFormatException
import com.android.tools.build.apkzlib.zip.AlignmentRules
import com.android.tools.build.apkzlib.zip.CompressionMethod
import com.android.tools.build.apkzlib.zip.DataDescriptorType
import com.android.tools.build.apkzlib.zip.StoredEntry
import com.android.tools.build.apkzlib.zip.ZFile
import com.android.tools.build.apkzlib.zip.ZFileOptions
import com.android.tools.build.apkzlib.zip.compress.DeflateExecutionCompressor
import com.reandroid.apk.ApkModule
import com.reandroid.archive.WriteProgress
import com.reandroid.archive.writer.ZipAligner
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.ForkJoinPool
import java.util.logging.Logger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.time.Duration.Companion.days

/**
 * Utility functions to work with APK files.
 */
@Suppress("MemberVisibilityCanBePrivate", "unused")
object ApkUtils {
    private val logger = Logger.getLogger(ApkUtils::class.java.name)

    private const val LIBRARY_EXTENSION = ".so"

    // Alignment for native libraries. A device with 16 KiB pages maps a stored library only
    // from a 16 KiB boundary, and the larger boundary is also a 4 KiB one.
    private const val LIBRARY_ALIGNMENT = 1024 * 16

    // Alignment for all other files.
    private const val DEFAULT_ALIGNMENT = 4

    // The fastest level. The dex files it compresses are about 3% larger than at level 3, which takes
    // about 40% longer, and well within 10% of the default level, which takes about three times as long.
    internal const val COMPRESSION_LEVEL = 1

    internal val dexEntryName = Regex("""classes(?:\d+)?\.dex""")

    // v1 signature files, which the signer would otherwise leave stale beside its own signature.
    internal val v1SignatureEntryName = Regex("""META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]*)""", RegexOption.IGNORE_CASE)

    /**
     * The options every archive is written with: aligned as [writeAlignedApk] aligns, and compressed in
     * parallel at [COMPRESSION_LEVEL]. An entry that does not shrink is stored.
     */
    internal val zFileOptions =
        ZFileOptions().setAlignmentRule(
            AlignmentRules.compose(
                AlignmentRules.constantForSuffix(LIBRARY_EXTENSION, LIBRARY_ALIGNMENT),
                AlignmentRules.constant(DEFAULT_ALIGNMENT)
            )
        ).setCompressor(DeflateExecutionCompressor(ForkJoinPool.commonPool(), COMPRESSION_LEVEL))

    /**
     * Copies [source] over [target] with the file copy of the platform, which is several times faster
     * than copying through a stream for a file the size of an APK.
     */
    internal fun copyApk(source: File, target: File) {
        target.absoluteFile.parentFile?.mkdirs()
        Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * Whether [applyTo] replaces or deletes the entry [name] of its output base, so that a resource APK
     * written for it can leave the entry out.
     *
     * An entry deleted from the middle of an archive leaves a gap, and apkzlib moves every entry after a
     * gap larger than it can cover with an extra field. The DEX files are near the start of an APK, so
     * replacing them moved most of the archive.
     */
    internal fun isReplacedOnApply(
        name: String,
        dexFileNames: Set<String>,
        dexFilesComplete: Boolean,
        retainsV1Signature: Boolean
    ) =
        name in dexFileNames ||
            (!retainsV1Signature && name.matches(v1SignatureEntryName)) ||
            (dexFilesComplete && dexFileNames.isNotEmpty() && name.matches(dexEntryName))

    /**
     * Writes this module to [file] aligned as [applyTo] aligns, so that it has nothing left to move.
     *
     * @param progress Counts the entries as they are written, up to the number of entries of the module.
     */
    internal fun ApkModule.writeAlignedApk(file: File, progress: TaskProgress? = null) = createApkFileWriter(file).apply {
        zipAligner = ZipAligner().apply {
            setDefaultAlignment(DEFAULT_ALIGNMENT)
            setFileAlignment({ it.endsWith(LIBRARY_EXTENSION) }, LIBRARY_ALIGNMENT)
        }
        if (progress != null) {
            setWriteProgress(object : WriteProgress {
                override fun onCompressFile(path: String, mode: Int, writtenBytes: Long) = Unit

                override fun onWriteFile(path: String, written: Int, total: Int) = progress.advance()
            })
        }
    }.write()

    /**
     * Applies the [PatcherResult] to the given [apkFile].
     *
     * The order of operation is as follows:
     * 1. Use resources.apk compiled by AAPT as the output base, when present.
     * 2. Delete resources staged for deletion.
     * 3. Write raw resources. This comes after the deletion so that an entry a patch deleted and
     *    then recreated ends up with the recreated content rather than removed.
     * 4. Write patched dex files, stored uncompressed only for an app that runs them from the APK, see
     *    [usesEmbeddedDex].
     * 5. Realign the APK.
     * 6. Rewrite data descriptor entries, only when the archive changed.
     *
     * Without a compiled resource APK, [apkFile] must be a copy of the input APK so that
     * unchanged entries remain available. Otherwise, the compiled resource APK replaces it.
     * Either way it holds the input's DEX files, which a complete patched DEX set replaces and
     * a partial one overwrites by name. v1 signature files are dropped, as signing replaces them,
     * unless a patch called [app.morphe.patcher.patch.retainOriginalV1Signature]. If a patch called
     * [app.morphe.patcher.patch.retainOriginalV2Signature], the v2 signature of the input is handed to the
     * signer in the APK Signing Block, see [ApkSigningBlock.RETAINED_V2_SIGNATURE_ID].
     *
     * @param apkFile A copy of the patched APK, to apply the patched files to.
     */
    fun PatcherResult.applyTo(apkFile: File) {
        val timings = PhaseTimings(logger, "applyTo")

        resources.resourcesApk?.let { resourcesApk ->
            logger.info("Using compiled resource APK as output base")

            if (resourcesApk.canonicalFile != apkFile.canonicalFile) {
                timings.measure("copyBase") { copyApk(resourcesApk, apkFile) }
            }
        }

        val targetApkZFile = timings.measure("open") { openReadWrite(apkFile) }
        // Closing writes the archive, so it is measured on its own, while it is closed as use closes it.
        Closeable { timings.measure("close") { targetApkZFile.close() } }.use {
            val replacesAllDexFiles = dexFilesComplete && dexFiles.isNotEmpty()
            timings.measure("deleteSigDex") {
                targetApkZFile.entries().filter { entry ->
                    val name = entry.centralDirectoryHeader.name
                    !retainsV1Signature && name.matches(v1SignatureEntryName) ||
                        replacesAllDexFiles && name.matches(dexEntryName) ||
                        profileEntries != null && name in BaselineProfile.ENTRIES
                }.forEach(StoredEntry::delete)
            }

            resources.let { resources ->
                // Delete resources that were staged for deletion, before adding the raw resources:
                // everything in otherResources is the newest version of its entry by construction.
                if (resources.deleteResources.isNotEmpty()) {
                    timings.measure("deleteResources") {
                        targetApkZFile.entries().filter { entry ->
                            entry.centralDirectoryHeader.name in resources.deleteResources
                        }.forEach(StoredEntry::delete)
                    }
                }

                // Add resources not compiled by AAPT.
                resources.otherResources?.let { otherResources ->
                    timings.measure("otherFiles") {
                        targetApkZFile.addAllRecursively(otherResources) { file ->
                            file.relativeTo(otherResources).invariantSeparatorsPath !in resources.doNotCompress
                        }
                    }
                }
            }

            // Run this after resource updates to ensure our dex files don't get overwritten.
            timings.measure("addDex") {
                profileEntries?.entries?.forEach { (name, contents) ->
                    targetApkZFile.add(name, ByteArrayInputStream(contents), false)
                }
                try {
                    dexFiles.forEach { dexFile ->
                        targetApkZFile.add(dexFile.name, dexFile.stream, !storeDexUncompressed)
                    }
                } finally {
                    dexFiles.forEach { dexFile ->
                        runCatching { dexFile.stream.close() }
                    }
                }
            }

            timings.measure("finishTasks") { targetApkZFile.finishAllBackgroundTasks() }

            logger.info("Aligning APK")

            timings.measure("realign") { targetApkZFile.realign() }

            timings.measure("dataDescriptors") {
                // An untouched archive keeps its data descriptor headers consistent, because close
                // rewrites neither header. Only a changed archive gets its central directory rewritten
                // without bit 3 while local headers keep it, so only then are entries rewritten.
                if (targetApkZFile.hasPendingChangesWithWait()) {
                    rewriteDataDescriptorEntries(targetApkZFile)
                    // Entries are compressed in the background. Waiting here counts that time in this
                    // phase rather than in close. Running after realign is fine, because add places
                    // each entry by the alignment rule.
                    targetApkZFile.finishAllBackgroundTasks()
                }
            }

            logger.fine("Writing changes")
        }

        retainedV2Signature?.let { signature ->
            timings.measure("retainV2Signature") { ApkSigningBlock.writeRetainedV2Signature(apkFile, signature) }
        }

        timings.log()
    }

    /**
     * Opens [apkFile] for writing, first rewriting it without overlapping entries if apkzlib rejects it.
     *
     * APKs modified by signature killer tools can have central directory entries whose data ranges overlap,
     * such as an asset covering `AndroidManifest.xml`. The platform zip reader reads them, apkzlib rejects
     * them, and the rewritten archive no longer overlaps.
     */
    private fun openReadWrite(apkFile: File): ZFile = try {
        ZFile.openReadWrite(apkFile, zFileOptions)
    } catch (exception: IOException) {
        if (!exception.hasOverlappingEntries()) throw exception
        logger.warning("Rewriting APK with overlapping zip entries: $apkFile")
        rewriteOverlappingEntries(apkFile)
        ZFile.openReadWrite(apkFile, zFileOptions)
    }

    private fun IOException.hasOverlappingEntries(): Boolean {
        var cause: Throwable? = this
        while (cause != null) {
            if (cause.message?.contains("overlaps with") == true) return true
            cause = cause.cause
        }
        return false
    }

    private fun rewriteOverlappingEntries(apkFile: File) {
        val tempFile = File(apkFile.absoluteFile.parentFile, "${apkFile.name}.rewrite.tmp")
        try {
            ZipFile(apkFile).use { zip ->
                ZipOutputStream(tempFile.outputStream().buffered()).use { output ->
                    zip.entries().asSequence().forEach { entry ->
                        val rewritten = ZipEntry(entry.name).apply {
                            if (entry.time >= 0) time = entry.time
                            entry.comment?.let { comment = it }
                            if (entry.method == ZipEntry.STORED) {
                                method = ZipEntry.STORED
                                size = entry.size
                                compressedSize = entry.size
                                crc = entry.crc
                            }
                        }
                        output.putNextEntry(rewritten)
                        if (!entry.isDirectory) {
                            zip.getInputStream(entry).use { input -> input.copyTo(output) }
                        }
                        output.closeEntry()
                    }
                }
            }
            Files.move(tempFile.toPath(), apkFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Rewrites every entry that was written with a data descriptor (general purpose bit 3).
     *
     * Once the archive changes, apkzlib writes each central directory header again, without
     * bit 3, but it leaves the local header of an entry it does not move as it was, bit 3 and
     * zeroed sizes included. The headers then disagree and apksig refuses to sign the APK. Old
     * build tools wrote deflated entries this way, and entries reused from such an input keep it.
     * Adding the entry again makes apkzlib write both headers itself.
     *
     * This must run before the archive is first written (update or close): reopening it for
     * writing clears the data descriptor type of every entry, after which none are found here.
     */
    private fun rewriteDataDescriptorEntries(zFile: ZFile) {
        zFile.entries()
            .filter { it.dataDescriptorType != DataDescriptorType.NO_DATA_DESCRIPTOR }
            .forEach { entry ->
                val name = entry.centralDirectoryHeader.name
                val deflated = entry.centralDirectoryHeader.compressionInfoWithWait.method ==
                        CompressionMethod.DEFLATE
                // Streamed instead of read into an array first. add copies the stream into
                // its storage before returning, so the entry it replaces is no longer read.
                entry.open().use { zFile.add(name, it, deflated) }
            }
    }

    /**
     * Creates a new private key and certificate pair and saves it to the keystore in [keyStoreDetails].
     *
     * @param privateKeyCertificatePairDetails The details for the private key and certificate pair.
     * @param keyStoreDetails The details for the keystore.
     *
     * @return The newly created private key and certificate pair.
     */
    internal fun newPrivateKeyCertificatePair(
        privateKeyCertificatePairDetails: PrivateKeyCertificatePairDetails,
        keyStoreDetails: KeyStoreDetails
    ) = newPrivateKeyCertificatePair(
        privateKeyCertificatePairDetails.commonName,
        privateKeyCertificatePairDetails.validUntil
    ).also { privateKeyCertificatePair ->
        val keyStoreFile = keyStoreDetails.keyStore
        // Written beside the target and moved over it, so an interrupted write cannot leave a
        // truncated keystore that the next run takes for an existing one
        val stagingFile = File(keyStoreFile.absoluteFile.parentFile, "${keyStoreFile.name}.tmp")
        try {
            stagingFile.outputStream().use { stream ->
                ApkSigner.writeKeyStore(
                    stream,
                    keyStoreDetails.storePassword,
                    mapOf(keyStoreDetails.alias to privateKeyCertificatePair)
                )
            }
            try {
                Files.move(
                    stagingFile.toPath(),
                    keyStoreFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(stagingFile.toPath(), keyStoreFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            stagingFile.delete()
        }
    }

    /**
     * Reads the private key and certificate pair from an existing keystore.
     *
     * @param keyStoreDetails The details for the keystore.
     *
     * @return The private key and certificate pair.
     */
    internal fun readPrivateKeyCertificatePairFromKeyStore(
        keyStoreDetails: KeyStoreDetails
    ) = ApkSigner.readPrivateKeyCertificatePair(
        readKeyStore(keyStoreDetails),
        keyStoreDetails.alias,
        keyStoreDetails.password
    )

    /**
     * Reads the keystore in [keyStoreDetails], whichever [ApkSigner.KeyStoreType] it is.
     *
     * @throws IllegalArgumentException If the keystore format is not recognized or its password is invalid.
     */
    fun readKeyStore(keyStoreDetails: KeyStoreDetails): KeyStore {
        val data = keyStoreDetails.keyStore.readBytes()
        val type = ApkSigner.keyStoreType(data)
        // A BKS keystore Morphe wrote has no password of its own
        val password = if (type == ApkSigner.KeyStoreType.BKS) keyStoreDetails.keyStorePassword
        else keyStoreDetails.storePassword
        return ApkSigner.readKeyStore(data, type, password)
    }

    /**
     * Writes the signing key in [keyStoreDetails] to [outputStream] as a PKCS12 keystore that
     * opens with the key's password alone, the form other signing tools expect.
     *
     * @throws IllegalArgumentException If the keystore cannot be read or holds no such key.
     */
    fun exportKeyStore(keyStoreDetails: KeyStoreDetails, outputStream: OutputStream) = ApkSigner.writeKeyStore(
        outputStream,
        keyStoreDetails.password,
        mapOf(keyStoreDetails.alias to readPrivateKeyCertificatePairFromKeyStore(keyStoreDetails))
    )

    /**
     * Signs [inputApkFile] with the given options and saves the signed apk to [outputApkFile].
     * If [KeyStoreDetails.keyStore] does not exist,
     * a new private key and certificate pair will be created and saved to the keystore.
     *
     * @param inputApkFile The apk file to sign.
     * @param outputApkFile The file to save the signed apk to. Passing [inputApkFile] signs it in place.
     * @param signer The name of the signer.
     * @param keyStoreDetails The details for the keystore.
     * @param minSdkVersion The lowest API level the APK will be installed on,
     *   if higher than the minimum it declares. From API level 24 no v1 signature is needed.
     */
    @JvmOverloads
    fun signApk(
        inputApkFile: File,
        outputApkFile: File,
        signer: String,
        keyStoreDetails: KeyStoreDetails,
        minSdkVersion: Int = 0
    ) = newApkSigner(
        signer,
        if (keyStoreDetails.keyStore.exists()) {
            readPrivateKeyCertificatePairFromKeyStore(keyStoreDetails)
        } else {
            newPrivateKeyCertificatePair(PrivateKeyCertificatePairDetails(), keyStoreDetails)
        }
    ).signApk(inputApkFile, outputApkFile, minSdkVersion)

    /**
     * Verifies the signature of [apkFile] as a device running [platformVersion] checks it on
     * install, and returns the certificates the APK is signed with.
     *
     * A signer that rotated its key reports its whole lineage, oldest first, as Android reports
     * it for an installed package, so a certificate the app was once signed with still matches.
     *
     * @param apkFile The APK file to verify.
     * @param platformVersion The Android API level to verify for, such as `Build.VERSION.SDK_INT`.
     *
     * @return The certificates of [apkFile], an empty list if it is unsigned, malformed or its
     *   signature does not verify, or null if it could not be read, which a later attempt may not repeat.
     */
    fun verifiedSigningCertificates(apkFile: File, platformVersion: Int): List<X509Certificate>? =
        try {
            val result = ApkVerifier.Builder(apkFile)
                .setMinCheckedPlatformVersion(platformVersion)
                .setMaxCheckedPlatformVersion(platformVersion)
                .build()
                .verify()

            if (result.isVerified) {
                result.signingCertificateLineage?.certificatesInLineage ?: result.signerCertificates
            } else {
                emptyList()
            }
        } catch (_: ApkFormatException) {
            emptyList()
        } catch (e: IOException) {
            logger.warning("Failed to read $apkFile for verification: $e")
            null
        } catch (e: NoSuchAlgorithmException) {
            logger.warning("Failed to verify $apkFile: $e")
            null
        }

    /**
     * Details for a keystore.
     *
     * @param keyStore The file to save the keystore to.
     * @param keyStorePassword The password for the keystore. Null means the one of the signing key,
     *   which a PKCS12 keystore shares by convention, or none for a BKS keystore Morphe wrote before.
     * @param alias The alias of the key store entry to use for signing.
     * @param password The password for recovering the signing key.
     */
    class KeyStoreDetails(
        val keyStore: File,
        val keyStorePassword: String? = null,
        val alias: String,
        val password: String
    ) {
        internal val storePassword get() = keyStorePassword ?: password
    }

    /**
     * Details for a private key and certificate pair.
     *
     * @param commonName The common name for the certificate saved in the keystore.
     * @param validUntil The date until which the certificate is valid.
     */
    class PrivateKeyCertificatePairDetails(
        val commonName: String = "Morphe",
        val validUntil: Date = Date(System.currentTimeMillis() + (365.days * 8).inWholeMilliseconds * 24)
    )
}
