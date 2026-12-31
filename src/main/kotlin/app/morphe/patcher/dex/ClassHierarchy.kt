/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.concurrent.ConcurrentHashMap

/**
 * What the types of registers depend on of a class or interface.
 */
internal interface ClassInfo {
    val superclass: String?
    val interfaces: List<String>
    val isInterface: Boolean

    /**
     * @param member A field such as `count:I`, or a method such as `size()I`.
     * @return If the class has the field or method itself, and does not only inherit it.
     */
    fun declares(member: String): Boolean
}

/**
 * Which types an object can be used as, according to the rules of the verifier of ART. Those differ
 * from the rules of Java: any object can be used as an interface.
 *
 * The code can refer to classes that do not exist. ART does not reject code because of them, and the
 * functions here return the result that is accepted in that case.
 *
 * @param appClasses The classes of the DEX files.
 * @param platformClasses The classes of Android, or null if they are not known. As on a device, they are
 * used in place of classes of the app with the same name.
 */
internal class ClassHierarchy(
    private val appClasses: Map<String, ClassDef>,
    private val platformClasses: PlatformClasses?
) {
    private val appClassInfo = ConcurrentHashMap<String, ClassInfo>()

    private fun find(type: String): ClassInfo? = platformClasses?.find(type)
        ?: appClassInfo[type]
        ?: appClasses[type]?.let(::AppClassInfo)?.also { appClassInfo[type] = it }

    fun isPlatformClass(type: String) = platformClasses?.find(type) != null

    /**
     * @return If ART accepts an object of the type [held] where an object of the type [expected] is needed.
     */
    fun isAssignable(held: String, expected: String): Boolean =
        held == expected || isInterface(expected) || isSubtype(held, expected) != false

    /**
     * @return The type of an object that is either of the type [first] or [second], or null if it is not known.
     */
    fun commonSupertype(first: String, second: String): String? {
        if (isSubtype(second, first) ?: return null) return first
        if (isSubtype(first, second) ?: return null) return second

        if (first[0] == '[' && second[0] == '[') {
            val firstElement = first.substring(1)
            val secondElement = second.substring(1)
            if (isPrimitive(firstElement) || isPrimitive(secondElement)) return OBJECT_TYPE
            // Android 10 and later find an interface that both have, which matters for arrays only.
            if (isInterface(firstElement) || isInterface(secondElement)) return null
            return commonSupertype(firstElement, secondElement)?.let { "[$it" }
        }

        val superclassesOfFirst = superclassesOf(first).toSet()
        return superclassesOf(second).firstOrNull { it in superclassesOfFirst } ?: OBJECT_TYPE
    }

    /**
     * @param member A member as [ClassInfo.declares] takes it, which code refers to as one of [type].
     * @return The class that has the member, which can be a superclass, or [type] if no class is known to have it.
     */
    fun declaringClassOf(type: String, member: String): String =
        superclassesOf(type).firstOrNull { find(it)?.declares(member) == true } ?: type

    /**
     * @param held The type of an object, or null if it is null.
     * @return If ART uses the object as [type] where an instance-of [type] is true.
     */
    fun canNarrow(held: String?, type: String): Boolean = held != type && !isInterface(type) &&
        (held == null || isSubtype(type, held) == true)

    private fun isInterface(type: String) = find(type)?.isInterface == true

    /**
     * @return If [type] is, extends or implements [supertype], or null if that depends on a class that is not known.
     */
    private fun isSubtype(type: String, supertype: String): Boolean? {
        if (type == supertype) return true
        if (isPrimitive(type) || isPrimitive(supertype)) return false
        if (supertype == OBJECT_TYPE) return true

        if (type[0] == '[') {
            if (supertype[0] == '[') return isSubtype(type.substring(1), supertype.substring(1))
            if (supertype in ARRAY_INTERFACES) return true
        } else if (superclassesOf(type).any { it == supertype }) {
            return true
        }

        val supertypes = LinkedHashSet<String>()
        val isKnown = addSupertypes(type, supertypes)
        if (supertype in supertypes) return true
        return if (isKnown && addSupertypes(supertype, LinkedHashSet())) false else null
    }

    /**
     * Adds [type] and every class and interface it extends and implements to [supertypes].
     *
     * @return If all of them are known. ART cannot load the class otherwise.
     */
    private fun addSupertypes(type: String, supertypes: MutableSet<String>): Boolean {
        // Object is known to extend nothing, even if the classes of Android are not known.
        if (!supertypes.add(type) || type == OBJECT_TYPE) return true
        if (type[0] == '[') {
            val elementType = type.trimStart('[')
            return isPrimitive(elementType) || addSupertypes(elementType, LinkedHashSet())
        }

        val classInfo = find(type) ?: return false
        var isKnown = classInfo.superclass?.let { addSupertypes(it, supertypes) } ?: true
        classInfo.interfaces.forEach { if (!addSupertypes(it, supertypes)) isKnown = false }
        return isKnown
    }

    /** [type], its superclass, and so on. */
    private fun superclassesOf(type: String): Sequence<String> =
        generateSequence(type) { if (it[0] == '[') OBJECT_TYPE else find(it)?.superclass }

    private fun isPrimitive(type: String) = type.length == 1

    private class AppClassInfo(private val classDef: ClassDef) : ClassInfo {
        override val superclass = classDef.superclass
        override val interfaces: List<String> = classDef.interfaces.toList()
        override val isInterface = AccessFlags.INTERFACE.isSet(classDef.accessFlags)

        override fun declares(member: String) =
            classDef.fields.any { memberOf(it) == member } || classDef.methods.any { memberOf(it) == member }
    }

    companion object {
        const val OBJECT_TYPE = "Ljava/lang/Object;"

        private val ARRAY_INTERFACES = setOf("Ljava/lang/Cloneable;", "Ljava/io/Serializable;")

        /** The field as [ClassInfo.declares] takes it. */
        fun memberOf(field: FieldReference): String = DexFormatter.INSTANCE.getShortFieldDescriptor(field)

        /** The method as [ClassInfo.declares] takes it. */
        fun memberOf(method: MethodReference): String = DexFormatter.INSTANCE.getShortMethodDescriptor(method)
    }
}
