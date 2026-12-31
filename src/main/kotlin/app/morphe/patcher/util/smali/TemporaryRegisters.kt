/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util.smali

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.RegisterLiveness
import app.morphe.patcher.util.RegisterShift.Companion.TWO_ADDRESS_SUFFIX
import app.morphe.patcher.util.isWideOperand
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.orderedFreeRegisters
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.InlineSmaliAssembler.ScannedRegister
import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.smali.smaliFlexLexer
import com.android.tools.smali.smali.smaliParser
import org.antlr.runtime.CommonToken
import org.antlr.runtime.CommonTokenStream
import org.antlr.runtime.Token
import org.antlr.runtime.tree.CommonTree
import java.io.StringReader
import java.util.logging.Logger

/**
 * Temporary registers (t0, t1, t2, ...) in smali code added to a method are replaced with
 * registers that are free where the code is added. If not enough registers are free,
 * registers are added to the method with [MutableMethod.addRegistersBeforeParameters],
 * which adds no instructions.
 *
 * Preparing and compiling the code does not change the method, so a failure leaves it unchanged.
 * The registers are added with [Prepared.addRegisters] after the code is compiled.
 *
 * Temporary registers work like v registers: a wide (long or double) value in tN also uses tN+1,
 * and a register list or range keeps its registers in order. They hold no value when the code
 * starts, and do not keep their value after it.
 *
 * The code can change so its registers fit their instructions: an instruction with a register
 * above v15 in a 4-bit register field is changed to a larger format, such as `const/4` to `const/16`,
 * or the register is copied to a free register below v16 if the instruction has no larger format,
 * such as for `iget-object`. A method call with registers above v15 copies them to registers below v16,
 * or is changed to a range call if its registers are consecutive or no registers below v16 are free.
 *
 * Code without temporary registers is changed the same way, if its registers do not fit its instructions.
 * Registers are only added to the method for code with temporary registers.
 */
internal object TemporaryRegisters {
    private val temporaryRegister = Regex("^t[0-9]+$")

    private val opcodes = Opcodes.forApi(SMALI_API_LEVEL)

    private val logger = Logger.getLogger(TemporaryRegisters::class.java.name)

    /**
     * Smali code with its temporary registers replaced.
     *
     * @param smali The smali code to compile.
     * @param instructionStarts For each instruction of the code before it was prepared, the index in [smali]
     *                          of the instruction, or of the first instruction added before it.
     * @param addedRegisters The number of registers to add before the parameter registers.
     */
    class Prepared internal constructor(
        val smali: String,
        val instructionStarts: List<Int>,
        private val method: MutableMethod,
        private val addedRegisters: Int,
        private val temporaryRegisterNames: Map<Int, String>
    ) {
        /**
         * Compiles [smali], which is [Prepared.smali] with code added after it,
         * and checks that no temporary register is read before it is written.
         * The code is compiled as if the registers were already added.
         */
        fun compile(smali: String): MutableMethodImplementation {
            val compiled = InlineSmaliCompiler.compileMethod(smali, method, addedRegisters)
            if (temporaryRegisterNames.isNotEmpty()) {
                val live = RegisterLiveness(compiled, method).liveBefore(0)
                val readFirst = temporaryRegisterNames.filterKeys { live.get(it) }.values
                if (readFirst.isNotEmpty()) {
                    throw PatchException(
                        "Temporary registers are read before they are written: ${readFirst.joinToString()}"
                    )
                }
            }
            return compiled
        }

        /**
         * Adds the registers the code needs to [target], which is the method the code was prepared for,
         * or a method with the same instructions.
         */
        fun addRegisters(target: MutableMethod) {
            if (addedRegisters == 0) return
            logger.fine { "Adding $addedRegisters registers to $target for temporary registers" }
            target.addRegistersBeforeParameters(addedRegisters)
        }
    }

    /**
     * @return If [smali] uses temporary registers.
     */
    fun contains(smali: String) = canHaveTemporaryRegisters(smali) &&
            (Snippet.scan(smali)?.hasTemporaryRegisters() ?: temporaryRegisterTokens(smali).isNotEmpty())

    /**
     * @return If [smali] is known to have v or p registers that do not fit their instructions, without
     *         using the smali parser. False if only the parser can read the code.
     */
    fun hasUnfitRegisters(smali: String, firstParameterRegister: Int) =
        Snippet.scan(smali)?.explicitRegistersFit(firstParameterRegister) == false

    /**
     * @return The number of instructions of [smali], before its temporary registers are replaced.
     * @throws PatchException If [smali] cannot be parsed.
     */
    fun instructionCount(smali: String): Int =
        try {
            Snippet.of(smali).instructionCount
        } catch (e: PatchException) {
            throw PatchException("${e.message}\n${smali.trimIndent()}", e)
        }

    /**
     * Replaces the temporary registers of [smali] with registers that are free at [index],
     * and changes the code so its v and p registers fit their instructions.
     * The method is not changed, and the registers to add, if any, are added with [Prepared.addRegisters].
     *
     * A v or p register that does not fit its instruction, and no larger format of it, is copied
     * to a temporary register, before the instruction if it reads the register and after it if it
     * writes the register. In a method call, the arguments above v15 are copied, unless all arguments
     * are consecutive registers, which a range call can use without copies.
     *
     * @param externalLabelIndices The indices of instructions [smali] can jump to.
     * @param fitRegisters If code without temporary registers is changed, which is done only if its
     *                     registers do not fit its instructions. Registers are not added to the method
     *                     for such code, so the register numbers of its parameters stay the same.
     * @param canAddInstructions If registers can be copied with instructions added to the code.
     * @param asOriginalInstruction If the code takes the place of the instruction at [index], and is then
     *                              in the same try blocks, instead of going before it.
     * @return The prepared code, or null if [smali] has no temporary registers and either [fitRegisters]
     *         is false or all of its registers fit its instructions.
     * @throws PatchException If the temporary registers cannot be replaced or the registers cannot be fit.
     */
    fun prepare(
        method: MutableMethod,
        index: Int,
        smali: String,
        externalLabelIndices: List<Int> = emptyList(),
        fitRegisters: Boolean = false,
        canAddInstructions: Boolean = true,
        asOriginalInstruction: Boolean = false
    ): Prepared? {
        val scanned = if (fitRegisters || canHaveTemporaryRegisters(smali)) Snippet.scan(smali) else null
        val tokens = if (scanned == null) temporaryRegisterTokens(smali) else emptyList()
        val hasTemporaryRegisters = tokens.isNotEmpty() || scanned != null && scanned.hasTemporaryRegisters()
        if (!hasTemporaryRegisters && !fitRegisters) return null

        try {
            val firstParameterRegister = method.implementation!!.registerCount - method.numberOfParameterRegisters
            val parsed = scanned ?: Snippet.parse(smali, tokens)
            var uncopiedCalls = emptySet<Int>()
            while (true) {
                val copies = Copies.add(parsed, firstParameterRegister, canAddInstructions, uncopiedCalls)
                val snippet = copies?.let { Snippet.of(it.code) } ?: parsed
                if (!hasTemporaryRegisters && copies == null && snippet.explicitRegistersFit(firstParameterRegister)) {
                    return null
                }

                val allocation = Allocation(
                    method,
                    index,
                    snippet,
                    externalLabelIndices,
                    canAddRegisters = hasTemporaryRegisters,
                    asOriginalInstruction = asOriginalInstruction,
                    copies = copies
                )

                // A method call whose argument copies did not get registers below v16 copies its arguments
                // to consecutive registers for a range call, so it does not need the copies.
                val calls = allocation.callsWithCopiesForRangeCall()
                if (calls.isEmpty()) return allocation.prepare()
                uncopiedCalls = uncopiedCalls + calls
            }
        } catch (e: PatchException) {
            throw PatchException("${e.message}\nMethod: $method index: $index\n${smali.trimIndent()}", e)
        }
    }

    /**
     * @return False if no word of [smali] starts as a temporary register does, which is found
     *         without reading the code as smali. Labels and names of members can also start so.
     */
    private fun canHaveTemporaryRegisters(smali: String): Boolean {
        var index = smali.indexOf('t')
        while (index >= 0) {
            val isStart = index == 0 || smali[index - 1].let { it != '_' && !it.isLetterOrDigit() }
            if (isStart && index + 1 < smali.length && smali[index + 1] in '0'..'9') return true
            index = smali.indexOf('t', index + 1)
        }
        return false
    }

    /**
     * @return The tokens of the temporary registers in [smali].
     */
    internal fun temporaryRegisterTokens(smali: String): List<CommonToken> {
        if (!canHaveTemporaryRegisters(smali)) return emptyList()

        val lexer = smaliFlexLexer(StringReader(smali), SMALI_API_LEVEL)
        val tokens = mutableListOf<CommonToken>()
        var previousType = Token.INVALID_TOKEN_TYPE
        while (true) {
            val token = lexer.nextToken()
            if (token.type == Token.EOF) break
            if (token.channel == Token.HIDDEN_CHANNEL) continue

            // Labels and member names can also look like temporary registers.
            if (token.type == smaliParser.SIMPLE_NAME &&
                temporaryRegister.matches(token.text) &&
                previousType != smaliParser.COLON &&
                previousType != smaliParser.ARROW
            ) {
                tokens += token as CommonToken
            }
            previousType = token.type
        }
        return tokens
    }

    /**
     * An edit of smali code: the start and end of the replaced code, and its replacement.
     * An insertion has the same start and end.
     */
    private typealias Edit = Triple<Int, Int, String>

    /**
     * @return [code] with [edits] applied. The edits are applied from the end of the code,
     *         so each edit uses the offsets of [code]. Of two edits at the same start,
     *         a replacement is applied before an insertion, so the insertion comes before it.
     */
    private fun applyEdits(code: String, edits: List<Edit>): String {
        val builder = StringBuilder(code)
        edits.sortedWith(compareByDescending<Edit> { it.first }.thenByDescending { it.second })
            .forEach { (start, end, text) -> builder.replace(start, end, text) }
        return builder.toString()
    }

    /**
     * A register in smali code.
     *
     * @param start The index of its first character in the code.
     * @param end The index after its last character in the code.
     * @param prefix 't', 'v' or 'p'.
     * @param bits The size of its register field, 4, 8 or 16.
     * @param hasLargerFormat If the instruction has a format with a larger register field.
     * @param largerFormatMaxRegister The largest register of the larger format.
     * @param wide If it is the first register of a wide value.
     */
    internal class Operand(
        val start: Int,
        val end: Int,
        val prefix: Char,
        val number: Int,
        val bits: Int,
        val hasLargerFormat: Boolean,
        val largerFormatMaxRegister: Int,
        val wide: Boolean
    ) {
        val isTemporary get() = prefix == 't'
        val name get() = "$prefix$number"

        /**
         * The register of a v or p register.
         */
        fun methodRegister(firstParameterRegister: Int) = if (prefix == 'p') firstParameterRegister + number else number

        /**
         * The largest register this operand can use, if its instruction is changed to a larger format.
         */
        val maxRegister get() = if (hasLargerFormat) largerFormatMaxRegister else (1 shl bits) - 1
    }

    /**
     * @param count The number of instructions before any are added.
     * @param added The number of instructions added before and after an instruction, by the index of the instruction.
     * @return For each instruction, the new index of the instruction, or of the first instruction added before it.
     */
    private fun instructionStarts(count: Int, added: Map<Int, Int>): List<Int> {
        var start = 0
        return List(count) { index -> start.also { start += 1 + (added[index] ?: 0) } }
    }

    /**
     * An instruction in smali code.
     *
     * @param index The index of the instruction.
     * @param end The index after the last character of the instruction in the code.
     * @param moveOpcodes For a register list, the move opcode to copy each argument with,
     *                    or null for the second register of a wide argument. Null if unknown.
     */
    internal class Statement(
        val index: Int,
        val opcode: Opcode,
        val mnemonicStart: Int,
        val mnemonicEnd: Int,
        val end: Int,
        val registers: List<Operand>,
        val list: List<Operand>?,
        val range: List<Operand>?,
        val wideListPositions: List<Int>,
        val moveOpcodes: List<String?>?
    )

    internal class Snippet(
        val code: String,
        val statements: List<Statement>,
        val instructionCount: Int,
        val fallsThrough: Boolean
    ) {
        /**
         * @return If every v and p register of the code fits the register field of its instruction.
         */
        fun explicitRegistersFit(firstParameterRegister: Int) = statements.all { statement ->
            statement.registers.all { it.isTemporary || it.methodRegister(firstParameterRegister) < (1 shl it.bits) } &&
                    statement.list.orEmpty().all { it.isTemporary || it.methodRegister(firstParameterRegister) < 16 }
        }

        fun hasTemporaryRegisters() = statements.any { statement ->
            (statement.registers + statement.list.orEmpty() + statement.range.orEmpty()).any { it.isTemporary }
        }

        companion object {
            private const val PREFIX = ".class LTemporaryRegisters;\n.super Ljava/lang/Object;\n" +
                    ".method static parse()V\n.registers 1\n"
            private const val SUFFIX = "\n.end method\n"

            fun of(code: String) = scan(code) ?: parse(code, temporaryRegisterTokens(code))

            /**
             * Reads plain code without the smali parser.
             *
             * @return The same as [parse], or null for code that only the parser can read.
             */
            fun scan(code: String): Snippet? {
                val lines = InlineSmaliAssembler.scan(code) ?: return null
                val instructions = lines.filter { it.opcode != null }
                val statements = instructions.mapIndexed { index, line ->
                    val opcode = line.opcode!!
                    val isList = opcode.format == Format.Format35c
                    val isRange = opcode.format == Format.Format3rc
                    statement(
                        index, opcode, code, line.start, line.opcodeEnd, line.end,
                        if (isList || isRange) emptyList() else line.registers,
                        if (isList) line.registers else null,
                        if (isRange) line.registers else null
                    )
                }
                return Snippet(
                    code,
                    statements,
                    statements.size,
                    lines.last().opcode?.canContinue() ?: true
                )
            }

            fun parse(code: String, temporaryRegisterTokens: List<CommonToken>): Snippet {
                // Temporary registers are parsed as v registers. The register numbers do not matter here.
                val chars = code.toCharArray()
                val temporaryStarts = temporaryRegisterTokens.map { it.startIndex }.toSet()
                temporaryStarts.forEach { chars[it] = 'v' }

                val source = PREFIX + String(chars) + SUFFIX
                val lexer = smaliFlexLexer(StringReader(source), SMALI_API_LEVEL)
                val tokens = CommonTokenStream(lexer)
                val parser = smaliParser(tokens)
                val tree = parser.smali_file().tree as CommonTree
                if (parser.numberOfSyntaxErrors > 0 || lexer.numberOfSyntaxErrors > 0) {
                    throw PatchException(
                        "Encountered ${parser.numberOfSyntaxErrors} parser syntax errors and " +
                                "${lexer.numberOfSyntaxErrors} lexer syntax errors"
                    )
                }

                val items = tree.find(smaliParser.I_ORDERED_METHOD_ITEMS)
                    ?: throw PatchException("No instructions found")

                val statements = mutableListOf<Statement>()
                var instructionCount = 0
                // The code continues to the instruction after it, unless its last instruction returns,
                // throws or jumps, and no label is after the last instruction.
                var lastInstructionContinues = true
                var labelWithoutInstruction = false

                items.childList().forEach { item ->
                    when {
                        item.type == smaliParser.I_LABEL -> labelWithoutInstruction = true

                        smaliParser.tokenNames[item.type].startsWith("I_STATEMENT_") -> {
                            // The label of a payload is not a jump target.
                            labelWithoutInstruction = false
                            val index = instructionCount++
                            // A payload has no opcode name and no registers.
                            val opcode = opcodes.getOpcodeByName(item.getChild(0).text) ?: return@forEach

                            statements += parseStatement(item, index, opcode, code, temporaryStarts)
                            lastInstructionContinues = opcode.canContinue()
                        }

                        else -> if (item.registerTokens().any { it.startIndex - PREFIX.length in temporaryStarts }) {
                            throw PatchException("Temporary registers cannot be used in debug directives")
                        }
                    }
                }

                return Snippet(code, statements, instructionCount, lastInstructionContinues || labelWithoutInstruction)
            }

            private fun parseStatement(
                node: CommonTree,
                index: Int,
                opcode: Opcode,
                code: String,
                temporaryStarts: Set<Int>
            ): Statement {
                fun scanned(token: CommonToken): ScannedRegister {
                    val start = token.startIndex - PREFIX.length
                    val prefix = if (start in temporaryStarts) 't' else token.text[0]
                    return ScannedRegister(start, token.stopIndex + 1 - PREFIX.length, prefix, token.text.substring(1).toInt())
                }

                val mnemonic = (node.getChild(0) as CommonTree).token as CommonToken
                val direct = mutableListOf<ScannedRegister>()
                var list: List<ScannedRegister>? = null
                var range: List<ScannedRegister>? = null

                node.childList().forEach { child ->
                    when (child.type) {
                        smaliParser.REGISTER -> direct += scanned(child.token as CommonToken)
                        smaliParser.I_REGISTER_LIST -> list = child.registerTokens().map(::scanned)
                        smaliParser.I_REGISTER_RANGE -> range = child.registerTokens().map(::scanned)
                    }
                }

                val end = node.maxStopIndex() + 1 - PREFIX.length
                return statement(
                    index,
                    opcode,
                    code,
                    mnemonic.startIndex - PREFIX.length,
                    mnemonic.stopIndex + 1 - PREFIX.length,
                    end.coerceAtMost(code.length),
                    direct,
                    list,
                    range
                )
            }

            /**
             * @param start The index of the first character of the instruction in the code.
             * @param opcodeEnd The index after the last character of its opcode in the code.
             * @param end The index after its last character in the code.
             */
            private fun statement(
                index: Int,
                opcode: Opcode,
                code: String,
                start: Int,
                opcodeEnd: Int,
                end: Int,
                direct: List<ScannedRegister>,
                list: List<ScannedRegister>?,
                range: List<ScannedRegister>?
            ): Statement {
                fun ScannedRegister.toOperand(
                    bits: Int,
                    hasLargerFormat: Boolean,
                    largerFormatMaxRegister: Int,
                    wide: Boolean
                ) = Operand(this.start, this.end, prefix, number, bits, hasLargerFormat, largerFormatMaxRegister, wide)

                val widths = registerFieldBits(opcode.format)
                // The arguments of invoke-custom and invoke-polymorphic are not copied to other
                // registers, so these can only be a range call if the registers are consecutive.
                val canUseRange = opcode.format == Format.Format35c && opcode.referenceType != ReferenceType.CALL_SITE
                // The code of the statement has the types of the arguments of method calls.
                val (wideListPositions, moveOpcodes) =
                    argumentTypes(opcode, code.substring(start, end), list?.size ?: 0)

                return Statement(
                    index,
                    opcode,
                    start,
                    opcodeEnd,
                    end,
                    direct.mapIndexed { position, register ->
                        val bits = widths.getOrElse(position) { 16 }
                        register.toOperand(
                            bits,
                            hasLargerFormat(opcode, bits),
                            // move to move/16 has 16-bit registers, while const/4 to const/16
                            // and 2addr to three registers have 8-bit registers.
                            if (opcode.format == Format.Format12x && opcode.name.startsWith("move")) 65535 else 255,
                            opcode.isWideOperand(position)
                        )
                    },
                    list?.map { it.toOperand(4, canUseRange, 65535, false) },
                    range?.map { it.toOperand(16, false, 65535, false) },
                    wideListPositions,
                    moveOpcodes
                )
            }

            /**
             * @return The positions in a register list that hold the first register of a wide value,
             *         and the move opcode for each register of the list, or null if unknown.
             */
            private fun argumentTypes(opcode: Opcode, text: String, count: Int): Pair<List<Int>, List<String?>?> {
                if (count == 0) return emptyList<Int>() to emptyList()

                val types: List<String> = when {
                    opcode == Opcode.FILLED_NEW_ARRAY || opcode == Opcode.FILLED_NEW_ARRAY_RANGE -> {
                        val elementType = text.substringAfterLast('}').substringAfter(',').trim().removePrefix("[")
                        List(count) { elementType }
                    }

                    opcode.name.startsWith("invoke-") && opcode.referenceType == ReferenceType.METHOD &&
                            opcode.format != Format.Format45cc -> {
                        val reference = text.substringAfterLast('}').substringAfter(',')
                        val parameters = reference.substringAfter("->").substringAfter('(').substringBefore(')')
                        val receiver = if (opcode.name.startsWith("invoke-static")) emptyList() else listOf("L;")
                        receiver + parseTypes(parameters)
                    }

                    else -> return emptyList<Int>() to null
                }

                val widePositions = mutableListOf<Int>()
                val moves = mutableListOf<String?>()
                types.forEach { type ->
                    when (type.firstOrNull()) {
                        'J', 'D' -> {
                            widePositions += moves.size
                            moves += "move-wide/16"
                            moves += null
                        }
                        'L', '[' -> moves += "move-object/16"
                        else -> moves += "move/16"
                    }
                }
                // The compiler does not check the registers match the arguments, so neither does this.
                if (moves.size != count) return emptyList<Int>() to null
                return widePositions to moves
            }

            private fun parseTypes(descriptors: String): List<String> {
                val types = mutableListOf<String>()
                var i = 0
                while (i < descriptors.length) {
                    val start = i
                    while (i < descriptors.length && descriptors[i] == '[') i++
                    if (i < descriptors.length && descriptors[i] == 'L') {
                        i = descriptors.indexOf(';', i).takeIf { it >= 0 } ?: (descriptors.length - 1)
                    }
                    i++
                    types += descriptors.substring(start, i.coerceAtMost(descriptors.length))
                }
                return types
            }

            /**
             * @return The size of each register field of an instruction format, in the order of the registers.
             */
            private fun registerFieldBits(format: Format) = when (format) {
                Format.Format11n, Format.Format12x, Format.Format22c, Format.Format22cs,
                Format.Format22s, Format.Format22t -> listOf(4, 4)
                Format.Format22x -> listOf(8, 16)
                Format.Format32x -> listOf(16, 16)
                else -> listOf(8, 8, 8)
            }

            private fun hasLargerFormat(opcode: Opcode, bits: Int) = bits == 4 && when (opcode.format) {
                Format.Format11n -> true
                Format.Format12x -> opcode.name.startsWith("move") || opcode.name.endsWith(TWO_ADDRESS_SUFFIX)
                else -> false
            }

            private fun CommonTree.find(type: Int): CommonTree? {
                if (this.type == type) return this
                return childList().firstNotNullOfOrNull { it.find(type) }
            }

            private fun CommonTree.childList(): List<CommonTree> =
                (0 until childCount).map { getChild(it) as CommonTree }

            private fun CommonTree.registerTokens(): List<CommonToken> =
                if (type == smaliParser.REGISTER) {
                    listOf(token as CommonToken)
                } else {
                    childList().flatMap { it.registerTokens() }
                }

            private fun CommonTree.maxStopIndex(): Int =
                maxOf((token as? CommonToken)?.stopIndex ?: -1, childList().maxOfOrNull { it.maxStopIndex() } ?: -1)
        }
    }

    /**
     * Code with v and p registers copied to temporary registers, because their instructions cannot use them.
     *
     * @param descriptions What each temporary register added for copies is for, by its name.
     * @param firstCopyNumber The number of the first temporary register added for copies.
     * @param copiedCalls The indices of the method calls in the code before copies whose arguments are copied.
     * @param instructionStarts See [instructionStarts].
     */
    private class Copies(
        val code: String,
        val descriptions: Map<String, List<String>>,
        val firstCopyNumber: Int,
        val copiedCalls: List<Int>,
        val instructionStarts: List<Int>
    ) {
        /**
         * @return If [operand] is a copy of a method call argument.
         */
        fun isCallCopy(operand: Operand) = operand.isTemporary && operand.number >= firstCopyNumber

        /**
         * How an instruction uses one of its registers.
         *
         * @param type The type suffix of the move opcodes for the register: "", "-wide" or "-object".
         * @param written If the instruction writes the register, or else reads it.
         */
        private class Use(val type: String, val written: Boolean)

        companion object {
            /**
             * Copies the v and p registers of [snippet] that do not fit their instructions, and that no larger
             * format of their instructions fits, to new temporary registers.
             *
             * @param uncopiedCalls The indices of method calls of [snippet] whose arguments are not copied.
             * @return The code with the copies, or null if no register needs to be copied.
             * @throws PatchException If a register needs to be copied but cannot be.
             */
            fun add(
                snippet: Snippet,
                firstParameterRegister: Int,
                canAddInstructions: Boolean,
                uncopiedCalls: Set<Int>
            ): Copies? {
                fun Operand.register() = methodRegister(firstParameterRegister)

                val firstCopyNumber = snippet.statements
                    .flatMap { it.registers + it.list.orEmpty() + it.range.orEmpty() }
                    .filter { it.isTemporary }
                    .maxOfOrNull { it.number + if (it.wide) 2 else 1 } ?: 0

                val edits = mutableListOf<Edit>()
                val descriptions = mutableMapOf<String, MutableList<String>>()
                val copiedCalls = mutableListOf<Int>()
                val addedInstructions = mutableMapOf<Int, Int>()

                snippet.statements.forEachIndexed { statementIndex, statement ->
                    val opcode = statement.opcode.name

                    // A copy is only used by the moves around its instruction, so the copies of
                    // each instruction can use the same temporary registers as other instructions.
                    var nextNumber = firstCopyNumber

                    fun describe(name: String, description: String) {
                        val list = descriptions.getOrPut(name) { mutableListOf() }
                        if (description !in list) list += description
                    }

                    fun doesNotFit(operand: Operand) =
                        (if (operand.prefix == 'p') "${operand.name} is register v${operand.register()}, which"
                        else operand.name) + " is above v${operand.maxRegister}, the largest register $opcode can use"

                    // The temporary register of each copied register, by the name and type of the register.
                    val temporaries = mutableMapOf<Pair<String, String>, String>()
                    val read = mutableSetOf<String>()
                    val written = mutableSetOf<String>()
                    val before = StringBuilder()
                    val after = StringBuilder()

                    fun copy(operand: Operand, type: String, isWritten: Boolean): String {
                        if (!canAddInstructions) {
                            throw PatchException(
                                "${doesNotFit(operand)}. It must be copied to another register, which adds " +
                                        "instructions, so use addInstructions() or replaceInstructions()"
                            )
                        }

                        val temporary = temporaries.getOrPut(operand.name to type) {
                            val name = "t$nextNumber"
                            val description = "to copy ${operand.name} for $opcode"
                            describe(name, description)
                            if (type == "-wide") describe("t${nextNumber + 1}", description)
                            nextNumber += if (type == "-wide") 2 else 1
                            name
                        }
                        if (isWritten) {
                            if (written.add(temporary)) after.append("\nmove$type/16 ${operand.name}, $temporary")
                        } else {
                            if (read.add(temporary)) before.append("move$type/from16 $temporary, ${operand.name}\n")
                        }
                        return temporary
                    }

                    statement.registers.forEachIndexed { position, operand ->
                        if (operand.isTemporary || operand.register() <= operand.maxRegister) return@forEachIndexed

                        val use = use(statement.opcode, position) ?: throw PatchException(
                            "${doesNotFit(operand)}. Copy it to a temporary register with the move opcode " +
                                    "of its type, such as move-object/from16 t0, ${operand.name}"
                        )
                        edits += Edit(operand.start, operand.end, copy(operand, use.type, use.written))
                    }

                    statement.list?.let { list ->
                        // Without the types of the arguments, the call is changed to a range call if possible.
                        val moves = statement.moveOpcodes ?: return@let
                        if (list.any { !it.hasLargerFormat } || statementIndex in uncopiedCalls) return@let

                        val registers = list.map { if (it.isTemporary) null else it.register() }
                        if (registers.none { it != null && it >= 16 }) return@let
                        // A range call can use consecutive registers without copies.
                        if (registers.zipWithNext().all { (first, second) -> first != null && second == first + 1 }) {
                            return@let
                        }
                        copiedCalls += statementIndex

                        list.forEachIndexed { position, operand ->
                            val move = moves[position] ?: return@forEachIndexed
                            if (operand.isTemporary) return@forEachIndexed

                            val wide = move.startsWith("move-wide")
                            val last = if (wide) list[position + 1] else operand
                            if (last.isTemporary) return@forEachIndexed
                            if (operand.register() < 16 && last.register() < 16) return@forEachIndexed

                            val temporary = copy(operand, move.removePrefix("move").removeSuffix("/16"), false)
                            edits += Edit(operand.start, operand.end, temporary)
                            if (wide) edits += Edit(last.start, last.end, "t${temporary.drop(1).toInt() + 1}")
                        }
                    }

                    if (before.isNotEmpty()) {
                        edits += Edit(statement.mnemonicStart, statement.mnemonicStart, before.toString())
                    }
                    if (after.isNotEmpty()) edits += Edit(statement.end, statement.end, after.toString())
                    addedInstructions[statement.index] = read.size + written.size
                }

                if (edits.isEmpty()) return null

                return Copies(
                    applyEdits(snippet.code, edits),
                    descriptions,
                    firstCopyNumber,
                    copiedCalls,
                    instructionStarts(snippet.instructionCount, addedInstructions)
                )
            }

            /**
             * @return How an instruction uses the register at [position], for instructions with
             *         4-bit register fields and no larger format, or null if not known.
             */
            private fun use(opcode: Opcode, position: Int): Use? {
                val name = opcode.name

                fun type(javaType: String) = if (javaType == "long" || javaType == "double") "-wide" else ""

                return when (opcode.format) {
                    Format.Format22c -> when {
                        name.endsWith("-volatile") -> null
                        name.startsWith("iget") || name.startsWith("iput") -> when {
                            position == 1 -> Use("-object", false)
                            name.endsWith("-wide") -> Use("-wide", name.startsWith("iget"))
                            name.endsWith("-object") -> Use("-object", name.startsWith("iget"))
                            else -> Use("", name.startsWith("iget"))
                        }
                        opcode == Opcode.INSTANCE_OF -> if (position == 0) Use("", true) else Use("-object", false)
                        opcode == Opcode.NEW_ARRAY -> if (position == 0) Use("-object", true) else Use("", false)
                        else -> null
                    }

                    Format.Format12x -> when {
                        opcode == Opcode.ARRAY_LENGTH -> if (position == 0) Use("", true) else Use("-object", false)
                        "-to-" in name -> if (position == 0) {
                            Use(type(name.substringAfter("-to-")), true)
                        } else {
                            Use(type(name.substringBefore("-to-")), false)
                        }
                        name.startsWith("neg-") || name.startsWith("not-") -> Use(type(name.substringAfter('-')), position == 0)
                        else -> null
                    }

                    // if-eq and if-ne compare numbers or objects, so the move opcode is not known.
                    Format.Format22t -> if (opcode == Opcode.IF_EQ || opcode == Opcode.IF_NE) null else Use("", false)

                    Format.Format22s -> Use("", position == 0)

                    else -> null
                }
            }
        }
    }

    /**
     * Temporary registers that must be consecutive registers, in order.
     *
     * @param names The names of the registers, or null for registers that only copy
     *              the arguments of a method call.
     * @param prefersLowRegisters If a register is used in a 4-bit register field or a register list,
     *                            which needs a larger format or a range call for registers above v15.
     */
    private class Block(val names: List<String?>, val maxRegister: Int, val prefersLowRegisters: Boolean = false) {
        val size get() = names.size
    }

    /**
     * The registers chosen for the temporary registers.
     *
     * @param addedRegisters The number of registers to add before the parameter registers.
     * @param starts The first register of each block.
     */
    private class Plan(val addedRegisters: Int, val blocks: List<Block>, val starts: IntArray)

    /**
     * @param canAddRegisters If registers can be added to the method when not enough registers are free.
     * @param asOriginalInstruction If the code takes the place of the instruction at [index].
     * @param copies The copies of v and p registers added to the code, if any.
     */
    private class Allocation(
        private val method: MutableMethod,
        private val index: Int,
        private val snippet: Snippet,
        private val externalLabelIndices: List<Int>,
        private val canAddRegisters: Boolean,
        private val asOriginalInstruction: Boolean,
        private val copies: Copies?
    ) {
        private val registerCount = method.implementation!!.registerCount
        private val firstParameterRegister = registerCount - method.numberOfParameterRegisters
        private val copyDescriptions = copies?.descriptions.orEmpty()

        private val blocks = temporaryRegisterBlocks()

        /**
         * The registers for the temporary registers, without registers to copy method call arguments to.
         */
        private val firstPlan by lazy { plan(blocks) }

        /**
         * The register of a v or p register, before any registers are added.
         */
        private fun Operand.register() = methodRegister(firstParameterRegister)

        /**
         * The register of a v or p register after [added] registers are added before the parameter registers.
         */
        private fun Operand.register(added: Int): Int {
            val register = register()
            return if (register >= firstParameterRegister) register + added else register
        }

        /**
         * @return The indices of the method calls in the code before copies, whose argument copies did not get
         *         registers below v16, so the calls must also copy their arguments to consecutive registers.
         */
        fun callsWithCopiesForRangeCall(): Set<Int> {
            val copies = copies ?: return emptySet()
            // The calls with copied arguments, in the same order as their indices.
            val calls = snippet.statements.filter { statement -> statement.list.orEmpty().any { copies.isCallCopy(it) } }
            return calls.zip(copies.copiedCalls)
                .filter { (statement, _) -> needsCopy(statement, firstPlan) }
                .mapTo(mutableSetOf()) { (_, callIndex) -> callIndex }
        }

        fun prepare(): Prepared {
            // Method calls with registers above v15 that are not consecutive need registers to copy the
            // arguments to. The registers chosen can change which calls need them, so this is repeated.
            var copyBlock: Block? = null
            repeat(4) {
                val plan = copyBlock?.let { plan(blocks + it) } ?: firstPlan
                val copySize = snippet.statements.filter { needsCopy(it, plan) }.maxOfOrNull { it.list!!.size } ?: 0
                if (copySize <= (copyBlock?.size ?: 0)) return apply(plan)
                copyBlock = Block(List(copySize) { null }, 65535)
            }
            throw PatchException("Could not choose registers for the temporary registers")
        }

        /**
         * Groups the temporary registers into blocks of registers that must be consecutive.
         */
        private fun temporaryRegisterBlocks(): List<Block> {
            // A temporary register and the register after it that must be the next register.
            val next = mutableMapOf<Int, Int>()
            val maxRegister = mutableMapOf<Int, Int>()
            val prefersLowRegisters = mutableSetOf<Int>()

            fun use(number: Int, max: Int) {
                maxRegister[number] = minOf(maxRegister[number] ?: 65535, max)
            }

            fun link(first: Int, second: Int) {
                next[first] = second
                use(second, 65535)
            }

            snippet.statements.forEach { statement ->
                statement.registers.filter { it.isTemporary }.forEach { operand ->
                    use(operand.number, operand.maxRegister)
                    if (operand.wide) link(operand.number, operand.number + 1)
                    if (operand.bits < 8) prefersLowRegisters += operand.number
                }

                statement.list?.let { list ->
                    list.filter { it.isTemporary }.forEach {
                        use(it.number, it.maxRegister)
                        prefersLowRegisters += it.number
                    }
                    statement.wideListPositions.forEach { position ->
                        val low = list[position]
                        val high = list[position + 1]
                        if (low.isTemporary != high.isTemporary) {
                            throw PatchException("A wide argument uses ${low.name} and ${high.name}, " +
                                    "but both must be temporary registers or neither")
                        }
                        if (low.isTemporary) {
                            if (high.number != low.number + 1) {
                                throw PatchException("A wide argument uses ${low.name} and ${high.name}, " +
                                        "but the second register must be t${low.number + 1}")
                            }
                            link(low.number, high.number)
                        }
                    }
                }

                statement.range?.let { range ->
                    if (range.any { it.isTemporary } && !range.all { it.isTemporary }) {
                        throw PatchException("A register range must use only temporary registers or none: " +
                                range.joinToString(" .. ") { it.name })
                    }
                    if (range.firstOrNull()?.isTemporary == true) {
                        val first = range.first().number
                        val last = range.last().number
                        (first..last).forEach { use(it, 65535) }
                        (first until last).forEach { link(it, it + 1) }
                    }
                }
            }

            val linked = next.values.toSet()
            return maxRegister.keys.sorted().filter { it !in linked }.map { first ->
                val numbers = generateSequence(first) { next[it] }.toList()
                Block(
                    numbers.map { "t$it" },
                    numbers.minOf { maxRegister[it]!! },
                    numbers.any { it in prefersLowRegisters }
                )
            }
        }

        /**
         * Chooses registers for [blocks], adding as few registers to the method as possible.
         */
        private fun plan(blocks: List<Block>): Plan {
            // Code that only needs larger formats or consecutive range calls needs no free registers.
            if (blocks.isEmpty()) return Plan(0, blocks, IntArray(0))

            val excluded = mutableSetOf<Int>()
            snippet.statements.forEach { statement ->
                statement.registers.filter { !it.isTemporary }.forEach { operand ->
                    excluded += operand.register()
                    if (operand.wide) excluded += operand.register() + 1
                }
                statement.list.orEmpty().filter { !it.isTemporary }.forEach { excluded += it.register() }
                statement.range?.takeIf { range -> range.isNotEmpty() && !range.first().isTemporary }?.let { range ->
                    excluded += (range.first().register()..range.last().register())
                }
            }

            // A parameter register that is not read anymore still holds the parameter,
            // which code added later can read, so local registers are used first.
            fun preferred(firstParameter: Int) = compareBy<Int>({ it >= 16 }, { it >= firstParameter })

            fun freeRegisters(localsAtStart: Boolean) = method.orderedFreeRegisters(
                index = index,
                numberOfFreeRegistersNeeded = blocks.sumOf { it.size },
                registersToExclude = excluded,
                asOriginalInstruction = asOriginalInstruction,
                includeLiveBefore = snippet.fallsThrough,
                alsoLiveAt = externalLabelIndices,
                localsAtStart = localsAtStart
            ).sortedWith(preferred(firstParameterRegister))

            var freeRegisters = freeRegisters(localsAtStart = true)
            allocate(blocks, freeRegisters)?.let { starts -> return Plan(0, blocks, starts) }

            if (index == 0) {
                // At index 0 only the local registers are found, which can be enough in number but not
                // consecutive, so the free parameter registers are also tried before adding registers.
                freeRegisters = freeRegisters(localsAtStart = false)
                allocate(blocks, freeRegisters)?.let { starts -> return Plan(0, blocks, starts) }
            }

            if (!canAddRegisters) {
                throw PatchException(
                    "Not enough free registers ${describe(blocks)}. Registers are only added to the method " +
                            "for code with temporary registers (t0, t1, ...)"
                )
            }

            var reason: String? = null
            val maxAdded = blocks.sumOf { it.size }
            for (added in 1..maxAdded) {
                val blocker = checkExplicitRegisters(added) ?: method.registersBeforeParametersBlocker(added)
                if (blocker != null) {
                    reason = blocker
                    break
                }

                // Added registers come after the free local registers, so they are used only if needed.
                val candidates = (freeRegisters.map { if (it >= firstParameterRegister) it + added else it } +
                        (firstParameterRegister until firstParameterRegister + added))
                    .sortedWith(preferred(firstParameterRegister + added))
                allocate(blocks, candidates)?.let { starts -> return Plan(added, blocks, starts) }
            }

            throw PatchException(
                "Not enough free registers ${describe(blocks)}" +
                        (reason?.let { ". $it" } ?: ". The registers used in 4-bit register fields " +
                                "must be below v16, so use instructions with larger register fields")
            )
        }

        /**
         * @return What the registers of [blocks] are for.
         */
        private fun describe(blocks: List<Block>): String {
            val names = blocks.flatMap { it.names }
            val temporary = names.filterNotNull().filter { it !in copyDescriptions }
            val parts = listOfNotNull(
                temporary.takeIf { it.isNotEmpty() }?.let { "for the temporary registers ${it.joinToString()}" }
            ) + names.flatMap { copyDescriptions[it].orEmpty() }.distinct() +
                    listOfNotNull("to copy the arguments of a method call to consecutive registers".takeIf { null in names })
            return parts.joinToString(", ")
        }

        /**
         * Chooses the first registers of [candidates] for each block, in the order of the blocks, but with
         * the blocks that prefer low registers first. If that fails, blocks with a register limit are chosen first.
         *
         * @return The first register of each block, or null if not all blocks fit.
         */
        private fun allocate(blocks: List<Block>, candidates: List<Int>): IntArray? {
            val free = candidates.toSet()

            fun allocate(order: List<Int>): IntArray? {
                val used = mutableSetOf<Int>()
                val starts = IntArray(blocks.size)
                order.forEach { blockIndex ->
                    val block = blocks[blockIndex]
                    val start = candidates.firstOrNull { start ->
                        (start until start + block.size).all { it in free && it !in used } &&
                                start + block.size - 1 <= block.maxRegister
                    } ?: return null
                    used += start until start + block.size
                    starts[blockIndex] = start
                }
                return starts
            }

            return allocate(blocks.indices.sortedBy { !blocks[it].prefersLowRegisters })
                ?: allocate(blocks.indices.sortedBy { blocks[it].maxRegister })
        }

        /**
         * @return Why the v and p registers of the code do not fit their instructions after [added]
         *         registers are added, or null if they fit.
         */
        private fun checkExplicitRegisters(added: Int): String? {
            // Registers that must stay consecutive cannot be split by the added registers.
            fun splits(first: Operand, last: Operand) =
                first.register() < firstParameterRegister && last.register() >= firstParameterRegister

            snippet.statements.forEach { statement ->
                val opcode = statement.opcode.name
                statement.registers.filter { !it.isTemporary }.forEach { operand ->
                    if (operand.register(added) > operand.maxRegister) {
                        return "${operand.name} is register v${operand.register(added)} after " +
                                "adding $added registers, which $opcode cannot use"
                    }
                    if (operand.wide && operand.register() == firstParameterRegister - 1) {
                        return "The wide value in ${operand.name} of $opcode uses the registers " +
                                "on both sides of the added registers"
                    }
                }

                statement.list?.let { list ->
                    statement.wideListPositions.forEach { position ->
                        val low = list[position]
                        val high = list[position + 1]
                        if (!low.isTemporary && splits(low, high)) {
                            return "The wide argument in ${low.name} and ${high.name} of $opcode uses " +
                                    "the registers on both sides of the added registers"
                        }
                    }
                }

                statement.range?.takeIf { range -> range.isNotEmpty() && !range.first().isTemporary }?.let { range ->
                    if (splits(range.first(), range.last())) {
                        return "The register range ${range.first().name} .. ${range.last().name} of $opcode " +
                                "includes registers on both sides of the added registers"
                    }
                }
            }
            return null
        }

        /**
         * @return If the register list of [statement] needs to be copied to consecutive registers.
         */
        private fun needsCopy(statement: Statement, plan: Plan): Boolean {
            val list = statement.list ?: return false
            val registers = list.map { register(it, plan) }
            if (registers.all { it < 16 }) return false
            if (registers.zipWithNext().all { (first, second) -> second == first + 1 }) return false
            if (statement.moveOpcodes == null || list.any { !it.hasLargerFormat }) {
                throw PatchException("${statement.opcode.name} lists registers above v15 that are not " +
                        "consecutive: ${list.joinToString { it.name }}")
            }
            return true
        }

        private fun register(operand: Operand, plan: Plan): Int {
            if (!operand.isTemporary) return operand.register(plan.addedRegisters)
            plan.blocks.forEachIndexed { blockIndex, block ->
                val position = block.names.indexOf(operand.name)
                if (position >= 0) return plan.starts[blockIndex] + position
            }
            throw IllegalStateException("No register for ${operand.name}")
        }

        private fun apply(plan: Plan): Prepared {
            val copyStart = plan.blocks.indexOfFirst { it.names.first() == null }
                .takeIf { it >= 0 }?.let { plan.starts[it] }

            val edits = mutableListOf<Edit>()
            val addedInstructions = mutableMapOf<Int, Int>()

            fun registerText(operand: Operand) = when (operand.prefix) {
                // p registers are compiled with the register count after adding registers.
                'p' -> operand.name
                else -> "v${register(operand, plan)}"
            }

            fun replaceRegister(operand: Operand, text: String = registerText(operand)) {
                if (text != operand.name) edits += Edit(operand.start, operand.end, text)
            }

            snippet.statements.forEach { statement ->
                val opcode = statement.opcode
                val registers = statement.registers.map { register(it, plan) }
                val usesLargeRegister = statement.registers.zip(registers).any { (operand, register) ->
                    register >= (1 shl operand.bits)
                }

                fun replaceMnemonic(text: String) = edits.add(Edit(statement.mnemonicStart, statement.mnemonicEnd, text))

                when {
                    usesLargeRegister && opcode == Opcode.CONST_4 -> replaceMnemonic("const/16")

                    usesLargeRegister && opcode.format == Format.Format12x && opcode.name.startsWith("move") ->
                        replaceMnemonic("${opcode.name}/16")

                    usesLargeRegister && opcode.name.endsWith(TWO_ADDRESS_SUFFIX) -> {
                        // add-int/2addr vA, vB is the same as add-int vA, vA, vB.
                        replaceMnemonic(opcode.name.removeSuffix(TWO_ADDRESS_SUFFIX))
                        val first = statement.registers.first()
                        replaceRegister(first, registerText(first) + ", " + registerText(first))
                        statement.registers.drop(1).forEach { replaceRegister(it) }
                        return@forEach
                    }
                }
                statement.registers.forEach { replaceRegister(it) }
                statement.range?.forEach { replaceRegister(it) }

                val list = statement.list ?: return@forEach
                val listRegisters = list.map { register(it, plan) }
                if (listRegisters.all { it < 16 }) {
                    list.forEach { replaceRegister(it) }
                    return@forEach
                }

                // Change to a range call, which has 16-bit registers.
                replaceMnemonic("${opcode.name}/range")
                val listCode = if (listRegisters.zipWithNext().all { (first, second) -> second == first + 1 }) {
                    "v${listRegisters.first()} .. v${listRegisters.last()}"
                } else {
                    val start = checkNotNull(copyStart) { "No registers to copy arguments to" }
                    val moves = list.mapIndexedNotNull { position, operand ->
                        statement.moveOpcodes!![position]?.let { move -> "$move v${start + position}, ${registerText(operand)}\n" }
                    }
                    edits += Edit(statement.mnemonicStart, statement.mnemonicStart, moves.joinToString(""))
                    addedInstructions[statement.index] = moves.size
                    "v$start .. v${start + list.size - 1}"
                }
                edits += Edit(list.first().start, list.last().end, listCode)
            }

            val code = applyEdits(snippet.code, edits)

            val names = mutableMapOf<Int, String>()
            plan.blocks.forEachIndexed { blockIndex, block ->
                block.names.forEachIndexed { position, name ->
                    if (name != null) names[plan.starts[blockIndex] + position] = name
                }
            }

            val starts = instructionStarts(snippet.instructionCount, addedInstructions)
            return Prepared(
                code,
                // The code before it was prepared does not have the copies.
                copies?.instructionStarts?.map { starts[it] } ?: starts,
                method,
                plan.addedRegisters,
                names
            )
        }
    }
}
