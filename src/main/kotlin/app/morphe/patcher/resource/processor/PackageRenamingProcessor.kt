/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.resource.PublicIds
import app.morphe.patcher.resource.PublicXmlIds
import app.morphe.patcher.resource.PublicXmlManager
import app.morphe.patcher.resource.writeJson
import com.reandroid.arsc.coder.ReferenceString
import com.reandroid.json.JSONObject
import java.io.File
import java.util.logging.Logger

/**
 * Rewrites references to a renamed package in resource XML. The declarations of the name itself,
 * in `public.xml` and `package.json`, are the caller's, see [renameDeclarations] and [renamePackageInfo].
 */
internal class PackageRenamingProcessor(
    private val get: (String, String) -> File,
    private val packageDirectories: Map<String, File>,
    private val originalPackageName: String,
    private val newPackageName: String
) {
    private val logger = Logger.getLogger(PackageRenamingProcessor::class.java.name)

    /**
     * Every resource XML of every package but the renamed one. The renamed package refers to its
     * own resources without a package name; other packages may name it.
     */
    fun resourceXmlFiles(): List<File> = buildList {
        otherPackageDirectories().forEach { rootDir ->
            rootDir.resolve("res").listFiles { it.isDirectory }?.forEach { dir ->
                dir.listFiles { it.extension == "xml" }?.forEach { add(it) }
            }
        }
    }

    /**
     * Updates the declaration of the package name in `public.xml` through [publicXmlManager].
     */
    fun renameDeclarations(publicXmlManager: PublicXmlManager) = renameDeclarations(PublicXmlIds(publicXmlManager))

    /**
     * Updates the declaration of the package name of the public ids through [publicIds].
     */
    fun renameDeclarations(publicIds: PublicIds) {
        if (originalPackageName != newPackageName) publicIds.changePackageName(newPackageName)
    }

    /**
     * Updates the declaration of the package name in `package.json`, which only rebuilding the resource
     * table from the working directory reads.
     */
    fun renamePackageInfo() {
        if (originalPackageName == newPackageName) return
        get("package.json", originalPackageName).apply {
            val packageJson = JSONObject(this)
            packageJson.put("package_name", newPackageName)
            writeJson(packageJson)
        }
    }

    /**
     * @param files The resource files whose references to the package are rewritten. Compiled
     * resources reference a package by id, so only files that are encoded again need this.
     * Files of the renamed package are ignored.
     * @return The files this changed.
     */
    fun process(files: Collection<File> = resourceXmlFiles()): Set<File> {
        if (originalPackageName == newPackageName) return emptySet()

        logger.info("Post-processing package name change")
        val otherPackageDirectories = otherPackageDirectories()
        return files.filterTo(mutableSetOf()) { file ->
            file.isFile && file.extension == "xml" &&
                    otherPackageDirectories.any { file.startsWith(it) } &&
                    processFile(file)
        }
    }

    private fun otherPackageDirectories() = packageDirectories.filter { it.key != originalPackageName }.values

    private fun processFile(file: File): Boolean {
        val xml = file.readText(Charsets.UTF_8)
        val renamed = renameReferences(xml)
        if (renamed === xml) return false
        file.writeText(renamed, Charsets.UTF_8)
        return true
    }

    /**
     * Renames the package in the text of the document instead of parsing and writing it again, which is
     * slow on Android and fails there if a string has a control character.
     *
     * @return The document with every reference to the package renamed and everything else kept as it is,
     * or the same instance if it has no such reference.
     */
    private fun renameReferences(xml: String): String {
        val oldPrefix = "$originalPackageName:"
        val result = StringBuilder()
        // End of the document text copied to the result so far.
        var copied = 0
        var index = xml.indexOf(oldPrefix)
        while (index >= 0) {
            val end = index + oldPrefix.length
            if (isPackageOfReference(xml, index)) {
                result.append(xml, copied, index).append(newPackageName).append(':')
                copied = end
            }
            index = xml.indexOf(oldPrefix, end)
        }
        return if (copied == 0) xml else result.append(xml, copied, xml.length).toString()
    }

    /**
     * Whether the package name at [index] is the package of a reference. Strings are free text that can
     * hold anything, so the whole attribute value or text between two tags has to be a reference.
     */
    private fun isPackageOfReference(xml: String, index: Int): Boolean {
        var start = index
        while (start > 0 && xml[start - 1] in "@?+") start--
        if (start == index || start == 0) return false

        // Text can hold quotes and '>' as well, so check where the tag before the value ends.
        val tagEnd = tagEnd(xml, xml.lastIndexOf('<', start - 1))
        val delimiter = xml[start - 1]
        val end = when {
            delimiter == '>' && tagEnd == start -> xml.indexOf('<', index)
            (delimiter == '"' || delimiter == '\'') && tagEnd > start -> xml.indexOf(delimiter, index)
            else -> return false
        }
        if (end < 0) return false

        return ReferenceString.parseReference(xml.substring(start, end))?.packageName == originalPackageName
    }
}
