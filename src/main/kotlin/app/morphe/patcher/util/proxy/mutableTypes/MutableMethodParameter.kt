package app.morphe.patcher.util.proxy.mutableTypes

import app.morphe.patcher.util.proxy.mutableTypes.MutableAnnotation.Companion.toMutable
import com.android.tools.smali.dexlib2.base.BaseMethodParameter
import com.android.tools.smali.dexlib2.iface.MethodParameter

/**
 * A [MethodParameter] whose name and annotations can be changed.
 *
 * The type cannot be changed here: the DEX writer takes the types of a method from
 * [MutableMethod.getParameterTypes], which this does not change, so a type changed here would not
 * match the type written. Change [MutableMethod.getParameterTypes] and the parameters together instead.
 *
 * The signature is read from the `dalvik.annotation.Signature` annotation, as the platform reads it, so it
 * follows changes to [getAnnotations].
 */
class MutableMethodParameter(parameter: MethodParameter) :
    BaseMethodParameter(),
    MethodParameter {
    private val type = parameter.type
    private var name = parameter.name
    private val _annotations by lazy {
        parameter.annotations.map { annotation -> annotation.toMutable() }.toMutableSet()
    }

    /**
     * Sets the name of the parameter, which is kept in the debug information, or null to leave it out.
     */
    fun setName(name: String?) {
        this.name = name
    }

    override fun getType(): String = type

    override fun getName(): String? = name

    override fun getAnnotations(): MutableSet<MutableAnnotation> = _annotations

    companion object {
        fun MethodParameter.toMutable(): MutableMethodParameter = MutableMethodParameter(this)
    }
}
