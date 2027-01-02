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
import app.morphe.patcher.resource.isRawResource
import app.morphe.patcher.resource.mayContainXmlText
import app.morphe.patcher.resource.parseXml
import app.morphe.patcher.resource.utf8Writer
import app.morphe.patcher.resource.xml.BinaryXmlState
import app.morphe.patcher.resource.xml.TextXmlDocument
import app.morphe.patcher.resource.xml.TreeElement
import app.morphe.patcher.resource.xml.writeDocument
import app.morphe.patcher.util.mapInParallel
import com.reandroid.apk.ApkUtil
import com.reandroid.apk.xmlencoder.EncodeUtil
import com.reandroid.arsc.coder.ReferenceString
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.logging.Logger

internal class ResourceIdProcessor(
    internal val get: (path: String) -> File,
    internal val publicIdManager: PublicIds,
    internal val modifiedResResources: Set<File>,
    private val listFiles: (directory: File) -> Array<File>? = File::listFiles,
    private val heldDeclarations: List<Declarations> = emptyList()
) {
    /**
     * What a resource file declares.
     *
     * @param file The file, or where it would be decoded to if patches changed it as a document. It orders
     * the declarations among those of the other changed files.
     * @param resources The resources of a values file, by type and name, in the order of the file.
     * @param ids The names of the ids the file declares where it uses them: with `@+id/` references, and as
     * the enums and flags of an attribute.
     */
    internal class Declarations(
        val file: File,
        val resources: List<Pair<String, String>>,
        val ids: Collection<String>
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

        // The files are read on all cores first, and what they declare is then numbered in order.
        val changedFiles = modifiedResResources.filter { it.extension == "xml" && !it.isRawResource() && it.exists() }
        val declarations = (changedFiles.mapInParallel(::readDeclarations) + heldDeclarations)
            .sortedBy { it.file.invariantSeparatorsPath }
        declarations.forEachIndexed { index, declared ->
            declared.createPublicIds()
            onProgress(index + 1, declarations.size)
        }

        // An id has no file of its own to be encoded from, so the new ones are declared in ids.xml. It is not
        // among the changed files, as every id of it is given a public id here.
        val idsFile = get("res/values/ids.xml")
        val newIds = declarations.flatMapTo(LinkedHashSet()) { it.ids }.filterNot { publicIdManager.idExists("id", it) }
        if (newIds.isNotEmpty()) {
            TextXmlDocument.read(idsFile).use { ids ->
                if (ids.root.tag != "resources") {
                    throw IllegalStateException("ids.xml is missing the <resources> root element.")
                }
                newIds.forEach { name -> ids.root.appendChild("id") { setAttribute("name", name) } }
            }
        }
        readDeclarations(idsFile).createPublicIds()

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

    private fun Declarations.createPublicIds() =
        resources.forEach { (type, name) -> publicIdManager.createPublicId(type, name) }

    /**
     * Reads what [file] declares in one streaming pass, as parsing it as a document is much slower. The parser
     * resolves character references, so a declaration that is spelled with one is found too.
     */
    private fun readDeclarations(file: File): Declarations {
        val collector = DeclarationCollector()
        // Only a values file declares resources by name. In any other file, a name is one of the app's.
        val isValuesFile = ApkUtil.isValuesDirectoryName(file.parentFile.name, true)
        if (!isValuesFile && !file.mayContainXmlText(BinaryXmlState.NEW_ID_PREFIX)) return collector.declarationsOf(file)

        // The pull parser reads UTF-8 only, while the document parser detects the encoding.
        if (file.isUtf16()) file.convertToUtf8()

        val openTags = ArrayList<String>()
        file.parseXml { parser ->
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        for (i in 0 until parser.attributeCount) collector.addReference(parser.getAttributeValue(i))
                        if (isValuesFile && openTags.isNotEmpty()) {
                            collector.addElement(
                                openTags, parser.name, parser.getAttributeValue(null, "type"), parser.getAttributeValue(null, "name")
                            )
                        }
                        openTags += parser.name
                    }
                    XmlPullParser.TEXT -> if (isValuesFile) collector.addReference(parser.text)
                    XmlPullParser.END_TAG -> openTags.removeAt(openTags.lastIndex)
                }
                eventType = parser.next()
            }
        }
        return collector.declarationsOf(file)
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

    private fun File.convertToUtf8() {
        inputStream().buffered().use { TextXmlDocument.read(it) }.use { document ->
            utf8Writer().use { document.root.writeDocument(it) }
        }
    }

    internal companion object {
        /**
         * What resources declare that patches changed as part of the document of a values file.
         *
         * @param file Where the values file would be decoded to.
         * @param elements The resources, which are the child elements of the root of the document.
         */
        fun declarationsOf(file: File, elements: Collection<TreeElement>): Declarations {
            val collector = DeclarationCollector()
            val openTags = arrayListOf("resources")
            fun collect(element: TreeElement) {
                element.attributes.values.forEach(collector::addReference)
                collector.addElement(openTags, element.tag, element.attributes["type"], element.attributes["name"])
                openTags += element.tag
                element.nodeList().forEach { node ->
                    when (node) {
                        is TreeElement -> collect(node)
                        is String -> collector.addReference(node)
                    }
                }
                openTags.removeAt(openTags.lastIndex)
            }
            elements.forEach(::collect)
            return collector.declarationsOf(file)
        }
    }

    /**
     * Collects the declarations of a file from its elements, in the order of the file.
     */
    private class DeclarationCollector {
        private val resources = mutableListOf<Pair<String, String>>()
        private val ids = LinkedHashSet<String>()

        fun declarationsOf(file: File) = Declarations(file, resources, ids)

        /**
         * Adds what an element of a values file declares by its name.
         *
         * @param openTags The tags of the elements this one is in, from the root on.
         */
        fun addElement(openTags: List<String>, tag: String, type: String?, name: String?) {
            if (name.isNullOrEmpty()) return
            if (openTags.size == 1) {
                declaredType(tag, type)?.let { resources += it to name }
            } else if (openTags.last() == "attr" && (tag == "enum" || tag == "flag")) {
                ids += name
            }
        }

        /**
         * Adds the id that [text], which is the value of an attribute or of a style item, declares if it is an
         * `@+id/` reference.
         */
        fun addReference(text: String) {
            val value = text.trim()
            if (!value.startsWith(BinaryXmlState.NEW_ID_PREFIX)) return
            // Text that only starts like a reference is not one.
            ReferenceString.parseReference(value)?.let { ids += it.name }
        }

        /**
         * The type of the resource an element inside `<resources>` declares, or null if it declares none.
         */
        private fun declaredType(tag: String, type: String?): String? = when (tag) {
            "item" -> type
            "string-array", "integer-array" -> "array"
            "overlayable" -> null
            else -> tag
        }
    }
}
