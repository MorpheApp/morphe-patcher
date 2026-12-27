/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.resource.coder

import app.morphe.patcher.apk.ID_USE_EMBEDDED_DEX
import com.android.tools.build.apkzlib.zip.ZFile
import com.reandroid.apk.AndroidFrameworks
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.coder.xml.XmlCoder
import com.reandroid.arsc.value.ResConfig
import com.reandroid.xml.XMLFactory
import java.io.ByteArrayInputStream
import java.io.File

/**
 * A small APK with the kinds of resources apps ship, built in code.
 */
internal object ResourceTestApk {
    /**
     * @param useEmbeddedDex Whether the manifest sets `android:useEmbeddedDex`.
     * @param extractNativeLibs What the manifest sets `android:extractNativeLibs` to, or null to leave it out.
     * @param secondPackage Whether the table has a second package, with a string that refers to one of the app.
     */
    fun build(
        dir: File,
        useEmbeddedDex: Boolean = false,
        extractNativeLibs: Boolean? = null,
        secondPackage: Boolean = false
    ): File {
        val packageName = "com.test.app"
        val table = TableBlock()
        table.addFramework(AndroidFrameworks.getLatest().tableBlock)
        val pkg = table.newPackage(0x7f, packageName)

        fun declare(type: String, vararg names: String) = names.forEach { pkg.getOrCreate("", type, it) }
        declare("attr", "myAttr")
        declare("string", "app_name", "hello", "keep", "styled", "escaped")
        declare("color", "accent", "selector", "shared_a", "shared_b")
        declare("style", "S")
        declare("array", "arr", "quotes")
        declare("plurals", "count")
        declare("layout", "main")
        declare("drawable", "icon", "sparse_a", "sparse_b", "sparse_c")
        declare("id", "existing_view")

        fun values(qualifiers: String, type: String, xml: String) {
            val typeBlock = pkg.getOrCreateTypeBlock(qualifiers, type)
            XmlCoder.getInstance().VALUES_XML.encode(XMLFactory.newPullParser("<resources>$xml</resources>"), typeBlock)
        }
        values("", "attr", """<attr name="myAttr" format="reference|color"/>""")
        values(
            "", "string",
            """<string name="app_name">Test</string>
               <string name="hello">Hello</string>
               <string name="keep">Keep</string>
               <string name="styled">A <b>bold</b> word</string>
               <string name="escaped">It's "quoted"</string>"""
        )
        values("-de", "string", """<string name="hello">Hallo</string><string name="keep">Behalten</string>""")
        values("", "color", """<color name="accent">#ffff0000</color>""")
        values("", "style", """<style name="S"><item name="myAttr">@color/accent</item></style>""")
        // The items of quotes have characters patches see escaped, as in strings files.
        values(
            "", "array",
            """<string-array name="arr"><item>one</item><item>two</item></string-array>
               <string-array name="quotes"><item>It's "q"</item><item>plain</item></string-array>"""
        )
        values(
            "", "plurals",
            """<plurals name="count"><item quantity="one">It's one</item><item quantity="other">It's many</item></plurals>"""
        )
        pkg.getOrCreate("", "id", "existing_view").setDataAsBoolean(false)
        pkg.getOrCreate("", "layout", "main").setDataAsString("res/layout/main.xml")
        pkg.getOrCreate("", "drawable", "icon").setDataAsString("res/drawable/icon.png")
        pkg.getOrCreate("-xxhdpi", "drawable", "icon").setDataAsString("res/drawable-xxhdpi/icon.png")
        // A sparse configuration, as apps built with aapt2 --enable-sparse-encoding ship them.
        pkg.getOrCreate("-hdpi", "drawable", "sparse_a").setDataAsString("res/drawable-hdpi/sparse_a.png")
        pkg.getOrCreate("-hdpi", "drawable", "sparse_b").setDataAsString("res/drawable-hdpi/sparse_b.png")
        pkg.getOrCreate("-hdpi", "drawable", "sparse_c").setDataAsString("res/drawable-hdpi/sparse_c.png")
        pkg.getOrCreateSpecTypePair("drawable").getTypeBlock(ResConfig.parse("-hdpi"))!!.headerBlock.isSparse = true
        pkg.getOrCreate("", "color", "selector").setDataAsString("res/color/selector.xml")
        // aapt shares one file between resources with the same content, under an obfuscated name.
        pkg.getOrCreate("", "color", "shared_a").setDataAsString("res/color/x.xml")
        pkg.getOrCreate("", "color", "shared_b").setDataAsString("res/color/x.xml")
        if (secondPackage) {
            val hello = pkg.getEntry("", "string", "hello")!!.resourceId
            table.newPackage(0x7d, "$packageName.memo").apply {
                getOrCreate("", "string", "memo_hello").setDataAsReference(hello)
                getOrCreate("", "string", "memo_text").setDataAsString("Memo")
            }
        }
        table.refresh()

        fun binaryXml(xml: String) = ResXmlDocument().apply {
            packageBlock = pkg
            parse(XMLFactory.newPullParser(xml))
            refreshFull()
        }.bytes

        val layout = binaryXml(
            """<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                   android:id="@id/existing_view" android:text="@string/hello"/>"""
        )
        val selector = binaryXml(
            """<selector xmlns:android="http://schemas.android.com/apk/res/android">
                   <item android:color="@color/accent"/>
               </selector>"""
        )

        val manifest = AndroidManifestBlock().apply {
            setPackageName(packageName)
            versionCode = 1
            versionName = "1.0"
            setMinSdkVersion(26)
            setTargetSdkVersion(34)
            compileSdkVersion = 34
            platformBuildVersionCode = 34
            getOrCreateApplicationElement().apply {
                if (useEmbeddedDex) getOrCreateAndroidAttribute("useEmbeddedDex", ID_USE_EMBEDDED_DEX).setValueAsBoolean(true)
            }
            extractNativeLibs?.let(::setExtractNativeLibs)
            refreshFull()
        }

        table.clearFrameworks()
        table.refresh()

        val apk = dir.resolve("input.apk")
        ZFile.openReadWrite(apk).use { zip ->
            zip.add("resources.arsc", ByteArrayInputStream(table.bytes))
            zip.add("AndroidManifest.xml", ByteArrayInputStream(manifest.bytes))
            zip.add("res/layout/main.xml", ByteArrayInputStream(layout))
            zip.add("res/color/selector.xml", ByteArrayInputStream(selector))
            zip.add("res/color/x.xml", ByteArrayInputStream(selector))
            zip.add("res/drawable/icon.png", ByteArrayInputStream("PNG default".toByteArray()))
            zip.add("res/drawable-xxhdpi/icon.png", ByteArrayInputStream("PNG xxhdpi".toByteArray()))
            for (name in listOf("sparse_a", "sparse_b", "sparse_c")) {
                zip.add("res/drawable-hdpi/$name.png", ByteArrayInputStream("PNG $name".toByteArray()))
            }
            zip.add("assets/data.bin", ByteArrayInputStream(ByteArray(1024) { it.toByte() }))
        }
        return apk
    }
}
