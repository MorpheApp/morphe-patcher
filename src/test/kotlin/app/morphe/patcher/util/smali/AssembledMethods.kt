/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util.smali

import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import com.android.tools.smali.smali.smaliTreeWalker
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.tree.CommonTreeNodeStream
import java.io.StringReader
import java.nio.ByteBuffer

private const val API_LEVEL = 34

/**
 * Assembles a smali file. Unlike code added with `addInstructions()`,
 * this does not depend on any code of the patcher.
 */
internal fun assembleClass(smali: String): ClassDef {
    val lexer = smaliFlexLexer(StringReader(smali), API_LEVEL)
    val tokens = CommonTokenStream(lexer)
    val parser = smaliParser(tokens)
    val tree = parser.smali_file().tree
    check(lexer.numberOfSyntaxErrors == 0 && parser.numberOfSyntaxErrors == 0) {
        "Invalid test smali:\n$smali"
    }

    val nodes = CommonTreeNodeStream(tree)
    nodes.tokenStream = tokens
    val walker = object : smaliTreeWalker(nodes) {
        // An instruction that cannot be assembled is otherwise left out.
        override fun emitErrorMessage(message: String) = error("$message\n$smali")
    }
    walker.setApiLevel(API_LEVEL)
    walker.setDexBuilder(DexBuilder(Opcodes.forApi(API_LEVEL)))

    return walker.smali_file()
}

/**
 * Assembles a method, which can have try blocks.
 */
internal fun assembleMethod(
    registers: Int,
    body: String,
    parameters: String = "",
    returnType: String = "V",
    static: Boolean = true
): MutableMethod = assembleClass(
    """
        .class public LTest;
        .super Ljava/lang/Object;
        .method public ${if (static) "static" else ""} test($parameters)$returnType
            .registers $registers
            $body
        .end method
    """.trimIndent()
).methods.single().toMutable()

/**
 * Writes a class to a DEX file, the same as the classes of an app, and reads it.
 */
internal fun writeAndRead(classDef: ClassDef, apiLevel: Int = API_LEVEL): ClassDef {
    val pool = DexPool(Opcodes.forApi(apiLevel))
    pool.internClass(classDef)
    val store = MemoryDataStore()
    pool.writeTo(store)
    return DexBackedDexFile(null, ByteBuffer.wrap(store.buffer, 0, store.size).slice()).classes.single()
}
