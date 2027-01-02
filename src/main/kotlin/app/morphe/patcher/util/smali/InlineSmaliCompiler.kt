/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 *
 * Original forked code:
 * https://github.com/LisoUseInAIKyrios/revanced-patcher
 */

package app.morphe.patcher.util.smali

import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder
import com.android.tools.smali.smali.InvalidToken
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import com.android.tools.smali.smali.smaliTreeWalker
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.tree.CommonTreeNodeStream
import java.io.InputStreamReader
import java.util.*

/**
 * The API level smali code is compiled for. This is the newest level that has its own DEX version,
 * so the code can use every instruction, such as `invoke-polymorphic` and `invoke-custom`.
 */
internal const val SMALI_API_LEVEL = 35

private const val METHOD_TEMPLATE = """
    .class LInlineCompiler;
    .super Ljava/lang/Object;
    .method %s dummyMethod(%s)V
        .registers %d
        %s
    .end method
"""

class InlineSmaliCompiler {
    companion object {
        /**
         * Compiles a string of Smali code to a list of instructions.
         * Special registers (such as p0, p1) will only work correctly
         * if the parameters and registers of the method are passed.
         */
        fun compile(
            instructions: String,
            parameters: String,
            registers: Int,
            forStaticMethod: Boolean
        ): List<BuilderInstruction> = compileMethod(instructions, parameters, registers, forStaticMethod)
            .instructions.toList()

        /**
         * Compiles smali code for [method], with its parameters and registers.
         *
         * @param addedRegisters Registers to compile with in addition to the registers of [method].
         * @return The compiled code.
         */
        internal fun compileMethod(
            instructions: String,
            method: MutableMethod,
            addedRegisters: Int = 0
        ): MutableMethodImplementation = compileMethod(
            instructions,
            method.parameters.joinToString("") { it },
            method.implementation!!.registerCount + addedRegisters,
            AccessFlags.STATIC.isSet(method.accessFlags)
        )

        /**
         * Compiles smali code for [method], or fails for registers that do not fit their instructions
         * without the smali parser, which takes long only to tell what is wrong with the code.
         *
         * @throws UncompilableInstructionsException If the code can be compiled only after changing it with
         * [TemporaryRegisters.prepare], or not at all.
         */
        internal fun compileFittingMethod(instructions: String, method: MutableMethod): MutableMethodImplementation {
            val parameters = method.parameters.joinToString("") { it }
            val registers = method.implementation!!.registerCount
            val isStatic = AccessFlags.STATIC.isSet(method.accessFlags)

            InlineSmaliAssembler.assemble(instructions, parameters, registers, isStatic)?.let { return it }
            if (TemporaryRegisters.hasUnfitRegisters(instructions, registers - method.numberOfParameterRegisters)) {
                throw UncompilableInstructionsException(
                    "Registers do not fit their instructions:\n${instructions.trimIndent()}"
                )
            }
            return parseMethod(instructions, parameters, registers, isStatic)
        }

        private fun compileMethod(
            instructions: String,
            parameters: String,
            registers: Int,
            forStaticMethod: Boolean
        ): MutableMethodImplementation =
            InlineSmaliAssembler.assemble(instructions, parameters, registers, forStaticMethod)
                ?: parseMethod(instructions, parameters, registers, forStaticMethod)

        /**
         * Compiles smali code with the smali parser, which supports all of the smali language.
         */
        internal fun parseMethod(
            instructions: String,
            parameters: String,
            registers: Int,
            forStaticMethod: Boolean
        ): MutableMethodImplementation {
            val input =
                METHOD_TEMPLATE.format(
                    Locale.ENGLISH,
                    if (forStaticMethod) {
                        "static"
                    } else {
                        ""
                    },
                    parameters,
                    registers,
                    instructions
                )
            val reader = InputStreamReader(input.byteInputStream(), Charsets.UTF_8)
            // Errors are part of the exception, instead of being printed where nobody reads them.
            val errors = mutableListOf<String>()
            fun describeErrors() = errors.joinToString("\n") + "\n" + instructions.trimIndent()

            val lexer = smaliFlexLexer(reader, SMALI_API_LEVEL).apply { setSuppressErrors(true) }
            val tokens = CommonTokenStream(lexer)
            val parser = object : smaliParser(tokens) {
                override fun emitErrorMessage(msg: String) {
                    errors += msg
                }
            }
            val result = parser.smali_file()
            if (parser.numberOfSyntaxErrors > 0 || lexer.numberOfSyntaxErrors > 0) {
                val temporaryRegisters = if (TemporaryRegisters.contains(instructions)) {
                    " Temporary registers (t0, t1, ...) can only be used with addInstructions()" +
                            " and replaceInstructions()."
                } else {
                    ""
                }
                tokens.tokens.filterIsInstance<InvalidToken>().forEach { token ->
                    errors += "${lexer.getErrorHeader(token)} Error for input '${token.text}': ${token.message}"
                }
                throw IllegalStateException(
                    "Encountered ${parser.numberOfSyntaxErrors} parser syntax errors and ${lexer.numberOfSyntaxErrors} lexer syntax errors!" +
                            "$temporaryRegisters\n${describeErrors()}"
                )
            }
            val treeStream = CommonTreeNodeStream(result.tree)
            treeStream.tokenStream = tokens
            // The tree walker skips an instruction it cannot compile, such as one with a register
            // that does not fit its register field, so its errors must fail the compilation.
            val dexGen = object : smaliTreeWalker(treeStream) {
                override fun emitErrorMessage(msg: String) {
                    errors += msg
                }
            }
            dexGen.setApiLevel(SMALI_API_LEVEL)
            dexGen.setDexBuilder(DexBuilder(Opcodes.forApi(SMALI_API_LEVEL)))
            val classDef = dexGen.smali_file()
            if (errors.isNotEmpty()) {
                throw UncompilableInstructionsException("Could not compile the instructions:\n${describeErrors()}")
            }
            return classDef.methods.first().implementation as MutableMethodImplementation
        }
    }
}

/**
 * Smali code that parses but cannot be compiled, such as an instruction with a register
 * that does not fit its register field.
 */
internal class UncompilableInstructionsException(message: String) : IllegalStateException(message)

/**
 * Compile lines of Smali code to a list of instructions.
 *
 * Note: Adding compiled instructions to an existing method with
 * offset instructions WITHOUT specifying a parent method will not work.
 * @param method The method to compile the instructions against.
 * @returns A list of instructions.
 */
fun String.toInstructions(method: MutableMethod? = null): List<BuilderInstruction> {
    return InlineSmaliCompiler.compile(
        this,
        method?.parameters?.joinToString("") { it } ?: "",
        method?.implementation?.registerCount ?: 1,
        method?.let { AccessFlags.STATIC.isSet(it.accessFlags) } ?: true
    )
}

/**
 * Compile a line of Smali code to an instruction.
 * @param templateMethod The method to compile the instructions against.
 * @return The instruction.
 */
fun String.toInstruction(templateMethod: MutableMethod? = null) = this.toInstructions(templateMethod).first()
