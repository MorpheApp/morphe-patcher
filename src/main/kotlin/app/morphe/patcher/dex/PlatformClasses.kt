/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * The classes of an Android platform, read from its `android.jar` when they are asked for.
 * The file only has what apps can use officially, so not every class that exists on a device is found.
 */
internal class PlatformClasses(androidJar: File) : Closeable {
    private val jar = ZipFile(androidJar)

    /** Most classes that are looked up are not in the file, which a lookup in the ZIP file is slow to tell. */
    private val types = jar.entries().asSequence().map { it.name }.filter { it.endsWith(CLASS_FILE_EXTENSION) }
        .mapTo(HashSet()) { "L${it.removeSuffix(CLASS_FILE_EXTENSION)};" }

    private val classes = ConcurrentHashMap<String, ClassInfo>()

    fun find(type: String): ClassInfo? {
        if (type !in types) return null
        return classes[type] ?: read(type).also { classes[type] = it }
    }

    private fun read(type: String): ClassInfo {
        val entry = jar.getEntry(type.substring(1, type.length - 1) + CLASS_FILE_EXTENSION)
        val contents = jar.getInputStream(entry).use { it.readBytes() }
        return readClassFile(DataInputStream(ByteArrayInputStream(contents)))
    }

    override fun close() = jar.close()

    private class PlatformClassInfo(
        override val superclass: String?,
        override val interfaces: List<String>,
        override val isInterface: Boolean,
        private val members: Set<String>
    ) : ClassInfo {
        override fun declares(member: String) = member in members
    }

    companion object {
        private const val CLASS_FILE_EXTENSION = ".class"
        private const val ACCESS_INTERFACE = 0x200

        /**
         * Finds the newest platform that is installed in an Android SDK.
         *
         * @return Its `android.jar`, or null if there is none.
         */
        fun newestAndroidJar(androidSdkPath: File): File? {
            // Such as android-36 or android-37.1. Previews have a name instead of an API level.
            val apiLevel = Regex("""android-(\d+)(?:\.(\d+))?.*""")
            return androidSdkPath.resolve("platforms").listFiles().orEmpty()
                .filter { it.resolve("android.jar").isFile }
                .maxWithOrNull(compareBy { platform ->
                    apiLevel.matchEntire(platform.name)?.destructured?.let { (major, minor) ->
                        major.toInt() * 1000 + (minor.toIntOrNull() ?: 0)
                    } ?: 0
                })
                ?.resolve("android.jar")
        }

        /** Reads a class file up to its methods, as the Java Virtual Machine Specification describes it. */
        private fun readClassFile(input: DataInputStream): ClassInfo = with(input) {
            skipBytes(8) // Magic and version.
            val constantCount = readUnsignedShort()
            val strings = arrayOfNulls<String>(constantCount)
            val classNames = IntArray(constantCount)
            var index = 1
            while (index < constantCount) {
                when (val tag = readUnsignedByte()) {
                    1 -> strings[index] = readUTF()
                    7 -> classNames[index] = readUnsignedShort()
                    8, 16, 19, 20 -> skipBytes(2)
                    15 -> skipBytes(3)
                    3, 4, 9, 10, 11, 12, 17, 18 -> skipBytes(4)
                    // A long or double takes the place of two constants.
                    5, 6 -> skipBytes(8).also { index++ }
                    else -> error("Unknown constant $tag in a class file")
                }
                index++
            }
            fun readType() = strings[classNames[readUnsignedShort()]]?.let { "L$it;" }

            val accessFlags = readUnsignedShort()
            skipBytes(2) // The class itself.
            val superclass = readType()
            val interfaces = List(readUnsignedShort()) { readType()!! }

            val members = HashSet<String>()
            for (separator in listOf(":", "")) { // Fields, then methods.
                repeat(readUnsignedShort()) {
                    skipBytes(2) // Access flags.
                    members += strings[readUnsignedShort()] + separator + strings[readUnsignedShort()]
                    repeat(readUnsignedShort()) {
                        skipBytes(2) // The name of the attribute.
                        skipBytes(readInt())
                    }
                }
            }
            PlatformClassInfo(superclass, interfaces, accessFlags and ACCESS_INTERFACE != 0, members)
        }
    }
}
