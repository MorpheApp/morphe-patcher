/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

package app.morphe.patcher.util.proxy.mutableTypes

import app.morphe.patcher.util.proxy.mutableTypes.MutableAnnotation.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.base.reference.BaseTypeReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.util.FieldUtil
import com.android.tools.smali.dexlib2.util.MethodUtil

class MutableClass(classDef: ClassDef) :
    BaseTypeReference(),
    ClassDef {
    // Class
    private var type = classDef.type
    private var sourceFile = classDef.sourceFile
    private var accessFlags = classDef.accessFlags
    private var superclass = classDef.superclass

    private val _interfaces by lazy { classDef.interfaces.toMutableList() }
    private val _annotations by lazy {
        classDef.annotations.map { annotation -> annotation.toMutable() }.toMutableSet()
    }

    // Methods
    private val methodsDelegate = lazy { MethodSet(this, classDef.methods.map { method -> method.toMutable() }) }
    private val _methods: MutableSet<MutableMethod> by methodsDelegate
    private val _directMethods by lazy { MembersOfKind(_methods) { method -> MethodUtil.isDirect(method) } }
    private val _virtualMethods by lazy { MembersOfKind(_methods) { method -> !MethodUtil.isDirect(method) } }

    // Fields
    private val _fields: MutableSet<MutableField> by lazy {
        MemberSet(classDef.fields.map { field -> field.toMutable() })
    }
    private val _staticFields by lazy { MembersOfKind(_fields) { field -> FieldUtil.isStatic(field) } }
    private val _instanceFields by lazy { MembersOfKind(_fields) { field -> !FieldUtil.isStatic(field) } }

    /**
     * If the mutable methods were created. Until then, the methods
     * are the same as the methods of the class this class was created from.
     */
    internal val areMethodsCreated: Boolean
        get() = methodsDelegate.isInitialized()

    /**
     * The [ChangeStamps] stamp of the last method added to [getMethods] or of the last change of the
     * instructions of a method of it, or 0 if none. Removing methods changes only the number of methods.
     */
    internal var methodsChangeStamp = 0L
        private set

    internal fun methodsChanged(stamp: Long) {
        methodsChangeStamp = stamp
    }

    /**
     * The methods or the fields of a mutable class.
     *
     * A member can change after it was added, such as when it is given another name. This changes its hash
     * code, after which a hash set does not find it, so the members are in a list.
     */
    private open class MemberSet<T>(members: List<T>) : AbstractMutableSet<T>() {
        private val members = members.distinct().toMutableList()

        override val size: Int
            get() = members.size

        override fun contains(element: T): Boolean = members.contains(element)

        override fun add(element: T): Boolean = !members.contains(element) && members.add(element)

        override fun remove(element: T): Boolean = members.remove(element)

        override fun iterator(): MutableIterator<T> = members.iterator()
    }

    /**
     * The methods of a mutable class, which tells the class when a method is added,
     * and tells each added method about the class.
     */
    private class MethodSet(
        private val owner: MutableClass,
        methods: List<MutableMethod>
    ) : MemberSet<MutableMethod>(methods) {
        init {
            forEach { method -> method.addOwner(owner) }
        }

        override fun add(element: MutableMethod): Boolean {
            if (!super.add(element)) return false
            element.addOwner(owner)
            owner.methodsChanged(ChangeStamps.next())
            return true
        }
    }

    /**
     * The members of a class that are of one kind, such as the virtual methods.
     *
     * These are the members of the class and not a copy of them, since the DEX writer reads the members by
     * their kind. A member added to or removed from either set is also added to or removed from the other,
     * and a member whose access flags change can become one of another kind.
     *
     * Iterating goes over the members there are when it starts, so members can be added while iterating.
     */
    private class MembersOfKind<T>(
        private val members: MutableSet<T>,
        private val isOfKind: (T) -> Boolean
    ) : AbstractMutableSet<T>() {
        override val size: Int
            get() = members.count(isOfKind)

        override fun contains(element: T): Boolean = isOfKind(element) && members.contains(element)

        override fun add(element: T): Boolean = members.add(element)

        override fun remove(element: T): Boolean = isOfKind(element) && members.remove(element)

        override fun iterator(): MutableIterator<T> {
            val iterator = members.filterTo(ArrayList(), isOfKind).iterator()
            return object : MutableIterator<T> by iterator {
                private var last: T? = null

                override fun next(): T = iterator.next().also { last = it }

                override fun remove() {
                    iterator.remove()
                    members.remove(last!!)
                }
            }
        }
    }

    fun setType(type: String) {
        this.type = type
    }

    fun setSourceFile(sourceFile: String?) {
        this.sourceFile = sourceFile
    }

    fun setAccessFlags(accessFlags: Int) {
        this.accessFlags = accessFlags
    }

    fun setSuperClass(superclass: String?) {
        this.superclass = superclass
    }

    override fun getType(): String = type

    override fun getAccessFlags(): Int = accessFlags

    override fun getSourceFile(): String? = sourceFile

    override fun getSuperclass(): String? = superclass

    override fun getInterfaces(): MutableList<String> = _interfaces

    override fun getAnnotations(): MutableSet<MutableAnnotation> = _annotations

    override fun getStaticFields(): MutableSet<MutableField> = _staticFields

    override fun getInstanceFields(): MutableSet<MutableField> = _instanceFields

    override fun getFields(): MutableSet<MutableField> = _fields

    override fun getDirectMethods(): MutableSet<MutableMethod> = _directMethods

    override fun getVirtualMethods(): MutableSet<MutableMethod> = _virtualMethods

    override fun getMethods(): MutableSet<MutableMethod> = _methods

    /**
     * This class as the DEX writer reads it, with its methods as [MutableMethod.forWriting] gives
     * them, so the methods a patch left alone are written from the instructions they came with.
     */
    internal fun forWriting(): ClassDef = WritableClass(this)

    private class WritableClass(private val classDef: MutableClass) : BaseTypeReference(), ClassDef {
        override fun getType(): String = classDef.type

        override fun getAccessFlags(): Int = classDef.accessFlags

        override fun getSourceFile(): String? = classDef.sourceFile

        override fun getSuperclass(): String? = classDef.superclass

        override fun getInterfaces(): List<String> = classDef.interfaces

        override fun getAnnotations(): Set<MutableAnnotation> = classDef.annotations

        override fun getStaticFields(): Set<MutableField> = classDef.staticFields

        override fun getInstanceFields(): Set<MutableField> = classDef.instanceFields

        override fun getFields(): Set<MutableField> = classDef.fields

        override fun getDirectMethods(): List<Method> = classDef.directMethods.map(MutableMethod::forWriting)

        override fun getVirtualMethods(): List<Method> = classDef.virtualMethods.map(MutableMethod::forWriting)

        override fun getMethods(): List<Method> = classDef.methods.map(MutableMethod::forWriting)
    }

    companion object {
        fun ClassDef.toMutable(): MutableClass = MutableClass(this)
    }
}
