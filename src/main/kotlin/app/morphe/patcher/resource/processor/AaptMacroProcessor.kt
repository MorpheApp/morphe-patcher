/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.isRawResource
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

    /**
     * @param onProgress Called with how many of the files that can hold macros are processed.
     */
    fun process(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        logger.info("Processing aapt macros")

        // Additionally, handle the process of creating new IDs here so we don't have to read the same files again.
        // (This will require refactoring of the code that handles public.xml id generation.)

        // aapt2 inlines aapt:attr only in files compiled as file resources, never in raw files, nor in
        // values files, which are most of what patches modify, so those are not opened.
        val files = modifiedResResources.filter {
            it.extension == "xml" && !it.isValuesFile() && !it.isRawResource() && it.exists()
        }
        // Few files have macros, so the files are checked on all cores first.
        val hasMacros = files.mapInParallel(::declaresAaptNamespace)
        files.forEachIndexed { index, file ->
            if (hasMacros[index]) processDocument(file)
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

    /**
     * Extracts each macro of [file] to a file of its own, which the element the macro was in then refers to.
     */
    private fun processDocument(file: File) {
        // As with aapt2, an extracted file has the type and the configuration of the file it was in. Files of
        // the same name, such as the variants of a drawable, would otherwise overwrite the macros of each other.
        val directory = file.parentFile.name
        val resourceType = directory.substringBefore('-')

        val document = file.inputStream().buffered().use { TextXmlDocument.read(it) }
        document.use {
            document.root.removeAttribute("xmlns:aapt")

            // Nested macros are extracted first, so that the element they are in no longer has them.
            document.root.postOrder().filter { it.tag == "aapt:attr" }.forEachIndexed { index, element ->
                val shadowedName = "$${file.nameWithoutExtension}__$index"
                val attributeName = element.attribute("name")
                    ?: throw PatchException("aapt:attr element has no name in $directory/${file.name}")
                element.parent!!.setAttribute(attributeName, "@$resourceType/$shadowedName")

                val sourceElement = element.children.firstOrNull()
                    ?: throw PatchException("aapt:attr element has no child element in $directory/${file.name}")

                // Only new resources of the app's own package are given an id, so the macros of a file of
                // another package are extracted there as well, where the directory may not exist.
                val extractedFile = get("res/$directory/$shadowedName.xml")
                extractedFile.parentFile.mkdirs()
                writeElementToFile(sourceElement, extractedFile)

                // Removes the macro, and the element it holds, from the source document.
                element.remove()
            }
            file.utf8Writer().use { document.root.writeDocument(it) }
        }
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
