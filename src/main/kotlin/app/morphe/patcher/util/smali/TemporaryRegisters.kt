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
import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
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
 * The code can change: registers above v15 in a 4-bit register field are moved to a larger
 * format, such as `const/4` to `const/16`, and a method call is changed to a range call,
 * with the arguments copied to consecutive registers if needed.
 */
internal object TemporaryRegisters {
    /**
     * The API level the inline smali compiler uses.
     */
    private const val API_LEVEL = 15

    private val temporaryRegister = Regex("^t[0-9]+$")
    private val maybeTemporaryRegister = Regex("\\bt[0-9]")

    private val opcodes = Opcodes.getDefault()

    private val logger = Logger.getLogger(TemporaryRegisters::class.java.name)

    /**
     * Smali code with its temporary registers replaced.
     *
     * @param smali The smali code to compile.
     * @param addedRegisters The number of registers to add before the parameter registers.
     */
    class Prepared internal constructor(
        val smali: String,
        private val method: MutableMethod,
        private val addedRegisters: Int,
        private val temporaryRegisterNames: Map<Int, String>
    ) {
        /**
         * Compiles [smali], which is [Prepared.smali] with code added after it,
         * and checks that no temporary register is read before it is written.
         * The code is compiled as if the registers were already added.
         */
        fun compile(smali: String): List<BuilderInstruction> {
            val compiled = InlineSmaliCompiler.compileMethod(smali, method, addedRegisters)
            val live = RegisterLiveness(compiled).liveBefore(0)
            val readFirst = temporaryRegisterNames.filterKeys { live.get(it) }.values
            if (readFirst.isNotEmpty()) {
                throw PatchException(
                    "Temporary registers are read before they are written: ${readFirst.joinToString()}"
                )
            }
            return compiled.implementation!!.instructions.map { it as BuilderInstruction }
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
    fun contains(smali: String) = temporaryRegisterTokens(smali).isNotEmpty()

    /**
     * @return The number of instructions of [smali], before its temporary registers are replaced.
     * @throws PatchException If [smali] cannot be parsed.
     */
    fun instructionCount(smali: String): Int =
        try {
            Snippet.parse(smali, temporaryRegisterTokens(smali)).instructionCount
        } catch (e: PatchException) {
            throw PatchException("${e.message}\n${smali.trimIndent()}", e)
        }

    /**
     * Replaces the temporary registers of [smali] with registers that are free at [index].
     * The method is not changed, and the registers to add, if any, are added with [Prepared.addRegisters].
     *
     * @param externalLabelIndices The indices of instructions [smali] can jump to.
     * @return The prepared code, or null if [smali] has no temporary registers.
     * @throws PatchException If the temporary registers cannot be replaced.
     */
    fun prepare(
        method: MutableMethod,
        index: Int,
        smali: String,
        externalLabelIndices: List<Int> = emptyList()
    ): Prepared? {
        val tokens = temporaryRegisterTokens(smali)
        if (tokens.isEmpty()) return null

        try {
            val snippet = Snippet.parse(smali, tokens)
            return Allocation(method, index, snippet, externalLabelIndices).prepare()
        } catch (e: PatchException) {
            throw PatchException("${e.message}\nMethod: $method index: $index\n${smali.trimIndent()}", e)
        }
    }

    /**
     * @return The tokens of the temporary registers in [smali].
     */
    private fun temporaryRegisterTokens(smali: String): List<CommonToken> {
        if (!maybeTemporaryRegister.containsMatchIn(smali)) return emptyList()

        val lexer = smaliFlexLexer(StringReader(smali), API_LEVEL)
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
    private class Operand(
        val start: Int,
        val end: Int,
        val prefix: Char,
        val number: Int,
        val bits: Int,
        val hasLargerFormat: Boolean,
        private val largerFormatMaxRegister: Int,
        val wide: Boolean
    ) {
        val isTemporary get() = prefix == 't'
        val name get() = "$prefix$number"

        /**
         * The largest register this operand can use, if its instruction is changed to a larger format.
         */
        val maxRegister get() = if (hasLargerFormat) largerFormatMaxRegister else (1 shl bits) - 1
    }

    /**
     * An instruction in smali code.
     *
     * @param moveOpcodes For a register list, the move opcode to copy each argument with,
     *                    or null for the second register of a wide argument. Null if unknown.
     */
    private class Statement(
        val opcode: Opcode,
        val mnemonicStart: Int,
        val mnemonicEnd: Int,
        val registers: List<Operand>,
        val list: List<Operand>?,
        val range: List<Operand>?,
        val wideListPositions: List<Int>,
        val moveOpcodes: List<String?>?
    )

    private class Snippet(
        val code: String,
        val statements: List<Statement>,
        val instructionCount: Int,
        val fallsThrough: Boolean
    ) {
        companion object {
            private const val PREFIX = ".class LTemporaryRegisters;\n.super Ljava/lang/Object;\n" +
                    ".method static parse()V\n.registers 1\n"
            private const val SUFFIX = "\n.end method\n"

            fun parse(code: String, temporaryRegisterTokens: List<CommonToken>): Snippet {
                // Temporary registers are parsed as v registers. The register numbers do not matter here.
                val chars = code.toCharArray()
                val temporaryStarts = temporaryRegisterTokens.map { it.startIndex }.toSet()
                temporaryStarts.forEach { chars[it] = 'v' }

                val source = PREFIX + String(chars) + SUFFIX
                val lexer = smaliFlexLexer(StringReader(source), API_LEVEL)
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
                            instructionCount++
                            val opcode = opcodes.getOpcodeByName(item.getChild(0).text) ?: return@forEach

                            statements += parseStatement(item as CommonTree, opcode, code, temporaryStarts)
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
                opcode: Opcode,
                code: String,
                temporaryStarts: Set<Int>
            ): Statement {
                fun operand(
                    token: CommonToken,
                    bits: Int,
                    hasLargerFormat: Boolean,
                    largerFormatMaxRegister: Int,
                    wide: Boolean
                ): Operand {
                    val start = token.startIndex - PREFIX.length
                    val prefix = if (start in temporaryStarts) 't' else token.text[0]
                    return Operand(
                        start,
                        token.stopIndex + 1 - PREFIX.length,
                        prefix,
                        token.text.substring(1).toInt(),
                        bits,
                        hasLargerFormat,
                        largerFormatMaxRegister,
                        wide
                    )
                }

                val mnemonic = (node.getChild(0) as CommonTree).token as CommonToken
                val widths = registerFieldBits(opcode.format)
                val direct = mutableListOf<Operand>()
                var list: List<Operand>? = null
                var range: List<Operand>? = null

                node.childList().forEach { child ->
                    when (child.type) {
                        smaliParser.REGISTER -> {
                            val position = direct.size
                            val bits = widths.getOrElse(position) { 16 }
                            direct += operand(
                                child.token as CommonToken,
                                bits,
                                hasLargerFormat(opcode, bits),
                                // move to move/16 has 16-bit registers, while const/4 to const/16
                                // and 2addr to three registers have 8-bit registers.
                                if (opcode.format == Format.Format12x && opcode.name.startsWith("move")) 65535 else 255,
                                opcode.isWideOperand(position)
                            )
                        }

                        smaliParser.I_REGISTER_LIST -> {
                            // invoke-custom and invoke-polymorphic have no range call this code can change to.
                            val canUseRange = opcode.format == Format.Format35c &&
                                    opcode.referenceType != ReferenceType.CALL_SITE
                            list = child.registerTokens().map { token ->
                                operand(token, 4, canUseRange, 65535, false)
                            }
                        }

                        smaliParser.I_REGISTER_RANGE -> {
                            range = child.registerTokens().map { token -> operand(token, 16, false, 65535, false) }
                        }
                    }
                }

                // The code of the statement, for the types of the arguments of method calls.
                val end = node.maxStopIndex() + 1 - PREFIX.length
                val text = code.substring(mnemonic.startIndex - PREFIX.length, end.coerceAtMost(code.length))
                val (wideListPositions, moveOpcodes) = argumentTypes(opcode, text, list?.size ?: 0)

                return Statement(
                    opcode,
                    mnemonic.startIndex - PREFIX.length,
                    mnemonic.stopIndex + 1 - PREFIX.length,
                    direct,
                    list,
                    range,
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
     * Temporary registers that must be consecutive registers, in order.
     *
     * @param names The names of the registers, or null for registers that only copy
     *              the arguments of a method call.
     */
    private class Block(val names: List<String?>, val maxRegister: Int) {
        val size get() = names.size
    }

    /**
     * The registers chosen for the temporary registers.
     *
     * @param addedRegisters The number of registers to add before the parameter registers.
     * @param starts The first register of each block.
     */
    private class Plan(val addedRegisters: Int, val blocks: List<Block>, val starts: IntArray)

    private class Allocation(
        private val method: MutableMethod,
        private val index: Int,
        private val snippet: Snippet,
        private val externalLabelIndices: List<Int>
    ) {
        private val registerCount = method.implementation!!.registerCount
        private val firstParameterRegister = registerCount - method.numberOfParameterRegisters

        /**
         * The register of a v or p register, before any registers are added.
         */
        private fun Operand.register() = if (prefix == 'p') firstParameterRegister + number else number

        /**
         * The register of a v or p register after [added] registers are added before the parameter registers.
         */
        private fun Operand.register(added: Int): Int {
            val register = register()
            return if (register >= firstParameterRegister) register + added else register
        }

        fun prepare(): Prepared {
            val blocks = temporaryRegisterBlocks()

            // Method calls with registers above v15 that are not consecutive need registers to copy the
            // arguments to. The registers chosen can change which calls need them, so this is repeated.
            var copyBlock: Block? = null
            repeat(4) {
                val plan = plan(blocks + listOfNotNull(copyBlock))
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
                }

                statement.list?.let { list ->
                    list.filter { it.isTemporary }.forEach { use(it.number, it.maxRegister) }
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
                Block(numbers.map { "t$it" }, numbers.minOf { maxRegister[it]!! })
            }
        }

        /**
         * Chooses registers for [blocks], adding as few registers to the method as possible.
         */
        private fun plan(blocks: List<Block>): Plan {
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

            val freeRegisters = method.orderedFreeRegisters(
                index = index,
                numberOfFreeRegistersNeeded = blocks.sumOf { it.size },
                registersToExclude = excluded,
                includeLiveBefore = snippet.fallsThrough,
                alsoLiveAt = externalLabelIndices
            ).sortedWith(preferred(firstParameterRegister))

            allocate(blocks, freeRegisters)?.let { starts -> return Plan(0, blocks, starts) }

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
                "Not enough free registers for the temporary registers " +
                        blocks.flatMap { it.names.filterNotNull() }.joinToString() +
                        (reason?.let { ". $it" } ?: ". The registers used in 4-bit register fields " +
                                "must be below v16, so use instructions with larger register fields")
            )
        }

        /**
         * Chooses the first registers of [candidates] for each block, in the order of the blocks.
         * If that fails, blocks with a register limit are chosen first.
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

            return allocate(blocks.indices.toList())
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

            // Edits of the code, as the start and end of the replaced code and its replacement.
            val edits = mutableListOf<Triple<Int, Int, String>>()

            fun registerText(operand: Operand) = when (operand.prefix) {
                // p registers are compiled with the register count after adding registers.
                'p' -> operand.name
                else -> "v${register(operand, plan)}"
            }

            fun replaceRegister(operand: Operand, text: String = registerText(operand)) {
                if (text != operand.name) edits += Triple(operand.start, operand.end, text)
            }

            snippet.statements.forEach { statement ->
                val opcode = statement.opcode
                val registers = statement.registers.map { register(it, plan) }
                val usesLargeRegister = statement.registers.zip(registers).any { (operand, register) ->
                    register >= (1 shl operand.bits)
                }

                fun replaceMnemonic(text: String) = edits.add(Triple(statement.mnemonicStart, statement.mnemonicEnd, text))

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
                    edits += Triple(statement.mnemonicStart, statement.mnemonicStart, moves.joinToString(""))
                    "v$start .. v${start + list.size - 1}"
                }
                edits += Triple(list.first().start, list.last().end, listCode)
            }

            val code = StringBuilder(snippet.code)
            edits.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second })
                .forEach { (start, end, text) -> code.replace(start, end, text) }

            val names = mutableMapOf<Int, String>()
            plan.blocks.forEachIndexed { blockIndex, block ->
                block.names.forEachIndexed { position, name ->
                    if (name != null) names[plan.starts[blockIndex] + position] = name
                }
            }
            return Prepared(code.toString(), method, plan.addedRegisters, names)
        }
    }
}
