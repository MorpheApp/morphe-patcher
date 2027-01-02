/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.processor

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.isRawResource
import app.morphe.patcher.resource.mayContainXmlText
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Logger

/**
 * @param get The file at a path of the working directory. It is called from several threads.
 * @param modifiedResResources The files patches changed, which the extracted files are added to.
 */
internal class AaptMacroProcessor(
    internal val get: (path: String) -> File,
    internal val modifiedResResources: MutableSet<File>
) {
    private val logger = Logger.getLogger(AaptMacroProcessor::class.java.name)

    /**
     * @param onProgress Called with how many of the files that can hold macros are processed, from several threads.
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
        val processed = AtomicInteger()
        val extractedFiles = files.mapInParallel { file ->
            val extracted = if (declaresAaptNamespace(file)) processDocument(file) else emptyList()
            onProgress(processed.incrementAndGet(), files.size)
            extracted
        }
        extractedFiles.forEach(modifiedResResources::addAll)
    }

    private fun File.isValuesFile() = parentFile?.let { ApkUtil.isValuesDirectoryName(it.name, true) } == true

    /**
     * If the root element of [file] declares the aapt namespace, which every file with macros does.
     */
    private fun declaresAaptNamespace(file: File): Boolean {
        if (!file.mayContainXmlText(AAPT_NAMESPACE)) return false

        var hasAaptNamespace = false
        file.parseXml { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.depth == 1) {
                    // Check if the root element declares the aapt namespace
                    val nsCount = parser.getNamespaceCount(1)
                    for (i in 0 until nsCount) {
                        if (parser.getNamespaceUri(i) == AAPT_NAMESPACE) {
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
     *
     * @return The extracted files.
     */
    private fun processDocument(file: File): List<File> {
        // As with aapt2, an extracted file has the type and the configuration of the file it was in. Files of
        // the same name, such as the variants of a drawable, would otherwise overwrite the macros of each other.
        val directory = file.parentFile.name
        val resourceType = directory.substringBefore('-')

        val extractedFiles = mutableListOf<File>()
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
                extractedFiles += extractedFile

                // Removes the macro, and the element it holds, from the source document.
                element.remove()
            }
            file.utf8Writer().use { document.root.writeDocument(it) }
        }
        return extractedFiles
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

    private companion object {
        private const val AAPT_NAMESPACE = "http://schemas.android.com/aapt"
    }
}
