/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.PublicIds
import app.morphe.patcher.resource.PublicXmlIds
import app.morphe.patcher.resource.PublicXmlManager
import app.morphe.patcher.resource.fileResourceTypes
import app.morphe.patcher.resource.parseXml
import app.morphe.patcher.resource.resourceToTagOverrideMapping
import app.morphe.patcher.resource.utf8Writer
import app.morphe.patcher.resource.xml.TextXmlDocument
import app.morphe.patcher.resource.xml.writeDocument
import app.morphe.patcher.util.mapInParallel
import app.morphe.patcher.xml.ResourceXml
import com.reandroid.apk.xmlencoder.EncodeUtil
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.logging.Logger

internal class ResourceIdProcessor(
    internal val get: (path: String) -> File,
    internal val publicIdManager: PublicIds,
    internal val modifiedResResources: Set<File>,
    private val listFiles: (directory: File) -> Array<File>? = File::listFiles,
    private val heldDeclarations: List<HeldDeclarations> = emptyList()
) {
    /**
     * What a file patches changed as a document, rather than as a file, declares.
     *
     * @param file Where the file would be decoded to, which orders it among the changed files.
     * @param resources The resources of a values file, by type and name, in the order of the file.
     * @param ids The ids `@+id/` declarations of a compiled file declare, in the order of the file.
     */
    internal class HeldDeclarations(
        val file: File,
        val resources: List<Pair<String, String?>>,
        val ids: List<String>
    )

    constructor(
        get: (path: String) -> File,
        publicIdManager: PublicXmlManager,
        modifiedResResources: Set<File>,
        listFiles: (directory: File) -> Array<File>? = File::listFiles
    ) : this(get, PublicXmlIds(publicIdManager), modifiedResResources, listFiles)

    private val logger = Logger.getLogger(ResourceIdProcessor::class.java.name)

    /**
     * @param onProgress Called with how many of the changed files are read for the ids they declare.
     */
    fun process(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        logger.info("Generating new resource IDs")

        // New ids are numbered in the order resources are seen here, so every listing is sorted.
        // Directory listing order is not stable on every file system (Android's `f2fs` for one),
        // and an unsorted walk gives the same resource a different id from run to run.
        val resDirectories = (listFiles(get("res")) ?: throw PatchException("Resource directory not found"))
            .filter { it.isDirectory }
            .sortedBy { it.name }

        // Find all new ID declarations in XML files so we can create a corresponding entry in ids.xml
        // They will get added to public.xml later
        val idsFile = get("res/values/ids.xml")
        TextXmlDocument.read(idsFile).use { ids ->
            if (ids.root.tag != "resources") {
                throw IllegalStateException("ids.xml is missing the <resources> root element.")
            }

            val changedFiles = modifiedResResources.filter { it.exists() && it.extension == "xml" }
                .map { it to null }
            val units = (changedFiles + heldDeclarations.map { it.file to it })
                .sortedBy { it.first.invariantSeparatorsPath }
            // The files are read on all cores first, and what they declare is then numbered in order.
            // The document parser detects the encoding of a file that is not UTF-8, the pull parser does not.
            val unitDeclarations = units.mapInParallel { (file, held) ->
                if (held != null || file.isUtf16()) null else readDeclarations(file)
            }
            units.forEachIndexed { index, (file, held) ->
                if (held != null) {
                    held.ids.forEach { idName -> ids.addId(idName) }
                    held.resources.forEach { (type, name) -> publicIdManager.createPublicId(type, name) }
                } else {
                    val declarations = unitDeclarations[index]
                    if (declarations == null || declarations.needsRewrite) {
                        processIdAndAttrDeclarations(file, ids)
                        // The rewrite changes attribute values, so the declarations are read again.
                        createPublicIdsFromValuesXml(file)
                    } else {
                        declarations.createPublicIds()
                    }
                }
                onProgress(index + 1, units.size)
            }
        }

        createPublicIdsFromValuesXml(idsFile)

        // Ensure every file-based resource has a public ID. ARSCLib can decode synthetic inline-AAPT
        // resources which are not initially present in public.xml, so every file is enumerated, not only
        // the ones patches changed. Their names start with '$', which sorts before any name a patch adds.
        for (type in fileResourceTypes) {
            // The whole type is compared, as the name of an animator directory starts with anim as well.
            val directories = resDirectories.filter { it.name.substringBefore('-') == type }
            for (dir in directories) {
                val files = listFiles(dir) ?: continue
                for (file in files.filter { it.isFile }.sortedBy { it.name }) {
                    // The encoder looks a file up by this name, which leaves out the .9 of a nine-patch as well.
                    publicIdManager.createPublicId(type, EncodeUtil.getEntryNameFromResFile(file))
                }
            }
        }
    }

    private fun ResourceXml.addId(name: String) {
        root.appendChild("id") { setAttribute("name", name) }
    }

    /**
     * Declares the ids [file] declares with `@+id/` in [ids] and expands its shorthand theme attribute
     * references. The file is always written back, as UTF-8, so that a file of another encoding can then be
     * read as UTF-8.
     */
    private fun processIdAndAttrDeclarations(file: File, ids: ResourceXml) {
        val document = file.inputStream().buffered().use { TextXmlDocument.read(it) }
        document.use {
            document.elements().forEach { element ->
                val idString = element.attribute("android:id")
                if (idString != null && idString.startsWith("@+id/")) {
                    logger.fine { "Adding $idString to ids.xml" }
                    val idName = idString.substring(5)
                    ids.addId(idName)
                    element.setAttribute("android:id", "@id/$idName")
                }

                // Expand shorthand theme attribute references in all attributes.
                // e.g. ?someValue -> ?attr/someValue, ?android:someValue -> ?android:attr/someValue
                element.attributeNames.forEach { name ->
                    val value = element.attribute(name)!!
                    if (value.startsWith('?') && !value.contains('/')) {
                        val expanded = expandThemeAttrReference(value)
                        if (expanded != value) {
                            logger.fine { "Expanding theme attr reference '$name'='$value' to '$expanded'" }
                            element.setAttribute(name, expanded)
                        }
                    }
                }
            }
            file.utf8Writer().use { document.root.writeDocument(it) }
        }
    }

    private fun expandThemeAttrReference(value: String): String {
        // value starts with '?' and has no '/'
        val afterQuestion = value.substring(1)
        val colonIndex = afterQuestion.indexOf(':')
        return if (colonIndex >= 0) {
            // Has package prefix, e.g. ?android:someValue -> ?android:attr/someValue
            val packagePrefix = afterQuestion.substring(0, colonIndex)
            val attrName = afterQuestion.substring(colonIndex + 1)
            "?$packagePrefix:attr/$attrName"
        } else {
            // No package prefix, e.g. ?someValue -> ?attr/someValue
            "?attr/$afterQuestion"
        }
    }

    /**
     * The resources a file declares, in the order they appear, and whether it has an id declaration
     * or a shorthand theme attribute reference that [processIdAndAttrDeclarations] rewrites.
     */
    private inner class Declarations(
        val publicIds: List<Pair<String, String?>>,
        val needsRewrite: Boolean
    ) {
        fun createPublicIds() = publicIds.forEach { (type, name) -> publicIdManager.createPublicId(type, name) }
    }

    private fun createPublicIdsFromValuesXml(file: File) = readDeclarations(file).createPublicIds()

    /**
     * Reads [file] in one streaming pass. Most changed files are values files that need no rewrite,
     * and parsing them as a document and writing them back is much slower. The parser resolves
     * character references, so a reference that spells an id declaration is found too.
     */
    private fun readDeclarations(file: File): Declarations {
        val publicIds = mutableListOf<Pair<String, String?>>()
        var needsRewrite = false

        file.parseXml { parser ->
            var eventType = parser.eventType
            var depth = 0
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        if (!needsRewrite) needsRewrite = parser.hasIdOrThemeAttrDeclaration()

                        val tagName = parser.name
                        if (depth >= 1) {
                            val idName = parser.getAttributeValue(null, "name")

                            publicIds += declaredType(tagName, parser.getAttributeValue(null, "type")) to idName
                        }
                        depth += 1
                    }
                    XmlPullParser.END_TAG -> {
                        depth -= 1
                    }
                }
                eventType = parser.next()
            }
        }

        return Declarations(publicIds, needsRewrite)
    }

    internal companion object {
        /**
         * The type of the resource an element of a values file declares, such as `array` for a
         * `<string-array>` and the type attribute of an `<item>`.
         */
        fun declaredType(tag: String, type: String?): String {
            val resolved = if (tag == "item") type ?: tag else tag
            return resourceToTagOverrideMapping[resolved] ?: resolved
        }
    }

    /**
     * If this file starts with a UTF-16 byte order mark, or with a null byte, which UTF-16 text without one has.
     */
    private fun File.isUtf16(): Boolean {
        val head = ByteArray(2)
        val read = inputStream().use { it.read(head) }
        if (read < 2) return false
        val first = head[0].toInt() and 0xFF
        val second = head[1].toInt() and 0xFF
        return (first == 0xFE && second == 0xFF) || (first == 0xFF && second == 0xFE) || first == 0 || second == 0
    }

    /**
     * If the current tag has what [processIdAndAttrDeclarations] rewrites: an `android:id` that
     * declares an id, or an attribute value that is a shorthand theme attribute reference.
     */
    private fun XmlPullParser.hasIdOrThemeAttrDeclaration(): Boolean {
        for (i in 0 until attributeCount) {
            val value = getAttributeValue(i)
            if (value.startsWith('?') && !value.contains('/')) return true

            val prefix = getAttributePrefix(i)
            val qualifiedName = if (prefix == null) getAttributeName(i) else "$prefix:${getAttributeName(i)}"
            if (qualifiedName == "android:id" && value.startsWith("@+id/")) return true
        }
        return false
    }
}
