/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.parseXml
import app.morphe.patcher.resource.utf8Writer
import app.morphe.patcher.resource.xml.ANDROID_NAMESPACE
import app.morphe.patcher.resource.xml.ElementBase
import app.morphe.patcher.resource.xml.TextXmlDocument
import app.morphe.patcher.resource.xml.writeDocument
import app.morphe.patcher.util.mapInParallel
import app.morphe.patcher.xml.XmlElement
import com.reandroid.apk.ApkUtil
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.logging.Logger

internal class AaptMacroProcessor(
    internal val get: (path: String) -> File,
    internal val modifiedResResources: MutableSet<File>
) {
    private val logger = Logger.getLogger(AaptMacroProcessor::class.java.name)

    private val aaptNameToResourceType = mapOf(
        "android:animation" to "drawable",
        "android:drawable" to "drawable",
        "android:fillColor" to "drawable"
    )

    /**
     * @param onProgress Called with how many of the files that can hold macros are processed.
     */
    fun process(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        logger.info("Processing aapt macros")

        // Additionally, handle the process of creating new IDs here so we don't have to read the same files again.
        // (This will require refactoring of the code that handles public.xml id generation.)
        val newlyCreatedFiles = mutableSetOf<File>()
        // aapt2 inlines aapt:attr only in files compiled as file resources, never in values files,
        // which are most of what patches modify, so those are not opened.
        val files = modifiedResResources.filter { it.extension == "xml" && !it.isValuesFile() && it.exists() }
        // Few files have macros, so the files are checked on all cores first. Those that have them are
        // processed in order, as the files their macros are extracted to can have the same name.
        val hasMacros = files.mapInParallel(::declaresAaptNamespace)
        files.forEachIndexed { index, file ->
            if (hasMacros[index]) newlyCreatedFiles += processDocument(file)
            onProgress(index + 1, files.size)
        }
    }

    private fun File.isValuesFile() = parentFile?.let { ApkUtil.isValuesDirectoryName(it.name, true) } == true

    /**
     * If the root element of [file] declares the aapt namespace, which every file with macros does.
     */
    private fun declaresAaptNamespace(file: File): Boolean {
        var hasAaptNamespace = false
        file.parseXml { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.depth == 1) {
                    // Check if the root element declares the aapt namespace
                    val nsCount = parser.getNamespaceCount(1)
                    for (i in 0 until nsCount) {
                        if (parser.getNamespaceUri(i) == "http://schemas.android.com/aapt") {
                            hasAaptNamespace = true
                            break
                        }
                    }
                    break
                }
                event = parser.next()
            }
        }
        return hasAaptNamespace
    }

    private fun processDocument(file: File): Set<File> {
        val newlyCreatedFiles = mutableSetOf<File>()
        // Such as "-night". As with aapt2, an extracted file has the configuration of the file it was in,
        // so that the variants of a drawable do not overwrite the macros of each other.
        val qualifiers = file.parentFile.name.dropWhile { it != '-' }
        var aaptCounter = 0

        val document = file.inputStream().buffered().use { TextXmlDocument.read(it) }
        document.use {
            document.root.removeAttribute("xmlns:aapt")

            // Nested macros are extracted first, so that the element they are in no longer has them.
            document.root.postOrder().filter { it.tag == "aapt:attr" }.forEach { element ->
                val shadowedName = "$${file.nameWithoutExtension}__$aaptCounter"
                aaptCounter++

                val parentElement = element.parent!!
                val parentAttribute = element.attribute("name").orEmpty()
                val resourceType = aaptNameToResourceType[parentAttribute]
                    ?: throw PatchException("Unhandled XML attribute: $parentAttribute")
                parentElement.setAttribute(parentAttribute, "@$resourceType/$shadowedName")

                val sourceElement = element.children.firstOrNull()
                    ?: throw PatchException("aapt:attr element has no child element in ${file.name}")

                val newElementFile = get("res/$resourceType$qualifiers/$shadowedName.xml")
                newElementFile.parentFile.mkdirs()
                writeElementToFile(sourceElement, newElementFile)
                newlyCreatedFiles.add(newElementFile)

                // Removes the macro, and the element it holds, from the source document.
                element.remove()
            }
            file.utf8Writer().use { document.root.writeDocument(it) }
        }

        return newlyCreatedFiles
    }

    /**
     * Writes a copy of [element] as the root of [file]. The copy declares the namespaces it uses.
     */
    private fun writeElementToFile(element: XmlElement, file: File) {
        TextXmlDocument.detached(element.tag).use { copy ->
            copy.root.setAttribute("xmlns:android", ANDROID_NAMESPACE)
            copy.root.copyContentFrom(element as ElementBase)
            file.utf8Writer().use { copy.root.writeDocument(it) }
        }
        modifiedResResources.add(file)
    }

    /**
     * This element and every element below it, each after the elements below it.
     */
    private fun XmlElement.postOrder(): List<XmlElement> {
        val elements = mutableListOf<XmlElement>()
        fun visit(element: XmlElement) {
            element.children.forEach(::visit)
            elements += element
        }
        visit(this)
        return elements
    }
}
