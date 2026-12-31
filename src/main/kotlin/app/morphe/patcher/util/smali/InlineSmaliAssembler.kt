/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.util.smali

import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.Label
import com.android.tools.smali.dexlib2.builder.MethodImplementationBuilder
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.*
import com.android.tools.smali.dexlib2.iface.reference.Reference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import com.android.tools.smali.dexlib2.immutable.util.ParamUtil
import com.android.tools.smali.dexlib2.util.MethodUtil
import com.android.tools.smali.smali.LiteralTools
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Assembles the smali code patches usually add, which is one plain instruction, label or comment per line,
 * without the smali parser. A patch adds only a few instructions at a time, and the parser takes far longer
 * to set up and to build and walk its syntax tree than to read them.
 *
 * All other code is left to the parser, such as payloads, catch blocks and string escapes. So is invalid code,
 * because the parser reports what is wrong with it.
 */
internal class InlineSmaliAssembler private constructor(
    private val registerCount: Int,
    private val parameterRegisterCount: Int,
    private val scannedLines: MutableList<ScannedLine>? = null
) {
    /**
     * A register in smali code.
     *
     * @param start The index of its first character in the code.
     * @param end The index after its last character in the code.
     * @param prefix 'v', 'p', or 't' for a temporary register.
     */
    class ScannedRegister(val start: Int, val end: Int, val prefix: Char, val number: Int)

    /**
     * A label or an instruction in smali code.
     *
     * @param opcode The opcode, or null for a label.
     * @param start The index of its first character in the code.
     * @param opcodeEnd The index after the last character of the opcode in the code.
     * @param end The index after its last character in the code.
     */
    class ScannedLine(
        val opcode: Opcode?,
        val start: Int,
        val opcodeEnd: Int,
        val end: Int,
        val registers: List<ScannedRegister>
    )

    /**
     * Thrown for code that is left to the smali parser. It is always caught by [assemble],
     * so it has no stack trace.
     */
    private class UnsupportedException : Exception(null, null, false, false)

    private val builder = MethodImplementationBuilder(registerCount)
    private val usedLabels = ArrayList<Label>()

    /**
     * The line that is assembled, and the index of its next character.
     */
    private var line = ""
    private var position = 0

    /** The index of the line in the code, and its registers, if they are [scanned][scan]. */
    private var lineStart = 0
    private var scannedRegisters = ArrayList<ScannedRegister>()

    private fun assembleLine(source: String) {
        line = source
        position = 0
        if (atEnd()) return

        val start = position
        if (line[position] == ':') {
            builder.addLabel(labelName())
            addScannedLine(null, start, start)
            return
        }

        val name = takeWhile { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '/' }
        if (position < line.length && line[position] != ' ' && line[position] != '\t') unsupported()
        val opcode = opcodes.getOpcodeByName(name) ?: unsupported()
        if (opcode.odexOnly()) unsupported()

        val nameEnd = position
        val instruction = instruction(opcode)
        addScannedLine(opcode, start, nameEnd)
        if (!atEnd()) unsupported()
        builder.addInstruction(instruction)
    }

    private fun addScannedLine(opcode: Opcode?, start: Int, opcodeEnd: Int) {
        if (scannedLines == null) return
        var end = position
        while (line[end - 1] == ' ' || line[end - 1] == '\t') end--
        scannedLines += ScannedLine(opcode, lineStart + start, lineStart + opcodeEnd, lineStart + end, scannedRegisters)
        scannedRegisters = ArrayList()
    }

    private fun instruction(opcode: Opcode): BuilderInstruction = when (opcode.format) {
        Format.Format10x -> BuilderInstruction10x(opcode)
        Format.Format11x -> BuilderInstruction11x(opcode, register())
        Format.Format12x -> BuilderInstruction12x(opcode, register(), nextRegister())
        Format.Format22x -> BuilderInstruction22x(opcode, register(), nextRegister())
        Format.Format32x -> BuilderInstruction32x(opcode, register(), nextRegister())
        Format.Format23x -> BuilderInstruction23x(opcode, register(), nextRegister(), nextRegister())
        Format.Format11n -> BuilderInstruction11n(opcode, register(), nextInt())
        Format.Format21s -> BuilderInstruction21s(opcode, register(), nextInt())
        Format.Format21ih -> BuilderInstruction21ih(opcode, register(), nextInt())
        Format.Format21lh -> BuilderInstruction21lh(opcode, register(), nextLong())
        Format.Format31i -> BuilderInstruction31i(opcode, register(), nextInt())
        Format.Format51l -> BuilderInstruction51l(opcode, register(), nextLong())
        Format.Format22b -> BuilderInstruction22b(opcode, register(), nextRegister(), nextInt())
        Format.Format22s -> BuilderInstruction22s(opcode, register(), nextRegister(), nextInt())
        Format.Format21c -> BuilderInstruction21c(opcode, register(), nextReference(opcode))
        Format.Format31c -> BuilderInstruction31c(opcode, register(), nextReference(opcode))
        Format.Format22c -> BuilderInstruction22c(opcode, register(), nextRegister(), nextReference(opcode))
        Format.Format10t -> BuilderInstruction10t(opcode, target())
        Format.Format20t -> BuilderInstruction20t(opcode, target())
        Format.Format30t -> BuilderInstruction30t(opcode, target())
        Format.Format21t -> BuilderInstruction21t(opcode, register(), nextTarget())
        Format.Format22t -> BuilderInstruction22t(opcode, register(), nextRegister(), nextTarget())
        Format.Format35c -> {
            val registers = registerList()
            BuilderInstruction35c(
                opcode,
                registers.size,
                registers.getOrElse(0) { 0 },
                registers.getOrElse(1) { 0 },
                registers.getOrElse(2) { 0 },
                registers.getOrElse(3) { 0 },
                registers.getOrElse(4) { 0 },
                nextReference(opcode)
            )
        }
        Format.Format3rc -> {
            val registers = registerRange()
            BuilderInstruction3rc(opcode, registers.first, registers.count(), nextReference(opcode))
        }
        else -> unsupported()
    }

    private fun unsupported(): Nothing = throw UnsupportedException()

    /**
     * Skips spaces.
     *
     * @return If only a comment or nothing is left of the line.
     */
    private fun atEnd(): Boolean {
        while (position < line.length && (line[position] == ' ' || line[position] == '\t')) position++
        return position == line.length || line[position] == '#'
    }

    /**
     * Takes [char] if it is the next character.
     */
    private fun takeHere(char: Char): Boolean {
        if (position == line.length || line[position] != char) return false
        position++
        return true
    }

    /**
     * Takes [char] if it is the next character after spaces.
     */
    private fun take(char: Char) = !atEnd() && takeHere(char)

    private fun expectHere(char: Char) {
        if (!takeHere(char)) unsupported()
    }

    private fun expect(char: Char) {
        if (!take(char)) unsupported()
    }

    private inline fun takeWhile(predicate: (Char) -> Boolean): String {
        val start = position
        while (position < line.length && predicate(line[position])) position++
        if (position == start) unsupported()
        return line.substring(start, position)
    }

    private fun register(): Int {
        if (atEnd()) unsupported()
        val start = position
        val prefix = line[position++]
        if (prefix != 'v' && prefix != 'p' && (prefix != 't' || scannedLines == null)) unsupported()
        val digits = takeWhile { it in '0'..'9' }
        // A name can also start like a register, and the highest register is v65535.
        if (digits.length > 5 || position < line.length && isNamePart(line[position])) unsupported()

        val number = digits.toInt()
        if (scannedLines != null) {
            if (number > 65535) unsupported()
            scannedRegisters += ScannedRegister(lineStart + start, lineStart + position, prefix, number)
            // The registers do not have to fit the instruction.
            return 0
        }
        return if (prefix == 'p') registerCount - parameterRegisterCount + number else number
    }

    private fun nextRegister(): Int {
        expect(',')
        return register()
    }

    private fun registerList(): List<Int> {
        expect('{')
        if (take('}')) return emptyList()

        val registers = ArrayList<Int>(5)
        do registers += register() while (take(','))
        expect('}')
        if (registers.size > 5) unsupported()
        return registers
    }

    private fun registerRange(): IntRange {
        expect('{')
        val first = register()
        if (take('}')) return first..first

        expect('.')
        expectHere('.')
        val last = register()
        expect('}')
        if (last < first) unsupported()
        return first..last
    }

    /**
     * Takes a decimal or hexadecimal number.
     */
    private fun number(): String {
        if (atEnd()) unsupported()
        val start = position
        takeHere('-')
        if (line.startsWith("0x", position)) {
            position += 2
            takeWhile { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        } else {
            val digits = takeWhile { it in '0'..'9' }
            // An octal number.
            if (digits.length > 1 && digits[0] == '0') unsupported()
        }
        return line.substring(start, position)
    }

    private fun nextInt(): Int {
        expect(',')
        val number = number()
        if (!atEnd()) unsupported()
        return LiteralTools.parseInt(number)
    }

    private fun nextLong(): Long {
        expect(',')
        val number = number()
        val isLong = takeHere('L')
        if (!atEnd()) unsupported()
        // The same as the parser, for which a number without the suffix is an int even if a long is needed.
        return if (isLong) LiteralTools.parseLong(number) else LiteralTools.parseInt(number).toLong()
    }

    private fun name(): String {
        // Names that start with a digit can also be numbers.
        if (position < line.length && line[position] in '0'..'9') unsupported()
        return takeWhile(::isNamePart)
    }

    private fun labelName(): String {
        expect(':')
        return name().also { if (!atEnd()) unsupported() }
    }

    private fun target(): Label = builder.getLabel(labelName()).also { usedLabels += it }

    private fun nextTarget(): Label {
        expect(',')
        return target()
    }

    private fun type(): String {
        val start = position
        while (takeHere('[')) Unit
        if (position == line.length) unsupported()
        when (line[position++]) {
            'L' -> {
                do takeWhile(::isNamePart) while (takeHere('/'))
                expectHere(';')
            }
            'Z', 'B', 'S', 'C', 'I', 'J', 'F', 'D' -> Unit
            else -> unsupported()
        }
        return line.substring(start, position)
    }

    /**
     * Takes the defining class of a field or method, and the arrow after it.
     */
    private fun definingClass(): String {
        // The parser does not accept a primitive type.
        if (position == line.length || line[position] != 'L' && line[position] != '[') unsupported()
        return type().also {
            expectHere('-')
            expectHere('>')
        }
    }

    private fun fieldReference(): Reference {
        val definingClass = definingClass()
        val name = name()
        expectHere(':')
        return ImmutableFieldReference(definingClass, name, type())
    }

    private fun methodReference(): Reference {
        val definingClass = definingClass()
        val name = specialMethodNames.find { line.startsWith(it, position) }?.also { position += it.length } ?: name()
        expectHere('(')
        val parameters = ArrayList<String>()
        while (!takeHere(')')) parameters += type()
        val returnType = if (takeHere('V')) "V" else type()
        return ImmutableMethodReference(definingClass, name, parameters, returnType)
    }

    private fun stringReference(): Reference {
        expectHere('"')
        val start = position
        // The parser replaces escapes.
        while (position < line.length && line[position] != '"' && line[position] != '\\') position++
        val end = position
        expectHere('"')
        return ImmutableStringReference(line.substring(start, end))
    }

    private fun nextReference(opcode: Opcode): Reference {
        expect(',')
        if (atEnd()) unsupported()
        return when (opcode.referenceType) {
            ReferenceType.STRING -> stringReference()
            ReferenceType.TYPE -> ImmutableTypeReference(type())
            ReferenceType.FIELD -> fieldReference()
            ReferenceType.METHOD -> methodReference()
            else -> unsupported()
        }
    }

    companion object {
        private val opcodes = Opcodes.forApi(SMALI_API_LEVEL)

        private val specialMethodNames = listOf("<init>", "<clinit>")

        private val logger = Logger.getLogger(InlineSmaliAssembler::class.java.name)

        private fun isNamePart(char: Char) =
            char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '_' || char == '$'

        /**
         * Assembles [instructions] for a method with the given parameters and registers.
         *
         * @param parameters The types of the parameters, one after another.
         * @return The assembled code, or null if it must be compiled with the smali parser.
         */
        fun assemble(
            instructions: String,
            parameters: String,
            registers: Int,
            forStaticMethod: Boolean
        ): MutableMethodImplementation? = try {
            val parameterTypes = ParamUtil.parseParamString(parameters).map { it.type }
            val parameterRegisters = MethodUtil.getParameterRegisterCount(parameterTypes, forStaticMethod)
            if (parameterRegisters > registers) throw UnsupportedException()

            val assembler = InlineSmaliAssembler(registers, parameterRegisters)
            instructions.lineSequence().forEach(assembler::assembleLine)
            // The parser fails for both.
            if (assembler.usedLabels.any { !it.isPlaced }) throw UnsupportedException()
            val implementation = assembler.builder.methodImplementation as MutableMethodImplementation
            if (implementation.instructions.isEmpty()) throw UnsupportedException()
            implementation
        } catch (_: UnsupportedException) {
            null
        } catch (e: IllegalArgumentException) {
            // A register or number that does not fit its instruction, which the parser also fails for.
            logger.log(Level.FINE, "Code to compile with the smali parser: $instructions", e)
            null
        }

        /**
         * Finds the registers of [instructions], which can use temporary registers, registers that do not fit
         * them, and labels that are not part of the code.
         *
         * @return The labels and instructions, or null if the code must be read with the smali parser.
         */
        fun scan(instructions: String): List<ScannedLine>? = try {
            val lines = ArrayList<ScannedLine>()
            val assembler = InlineSmaliAssembler(0, 0, lines)
            instructions.lineSequence().forEach { line ->
                assembler.assembleLine(line)
                val lineEnd = assembler.lineStart + line.length
                assembler.lineStart = lineEnd + if (instructions.startsWith("\r\n", lineEnd)) 2 else 1
            }
            lines.takeIf { it.any { line -> line.opcode != null } }
        } catch (_: UnsupportedException) {
            null
        } catch (e: IllegalArgumentException) {
            logger.log(Level.FINE, "Code to read with the smali parser: $instructions", e)
            null
        }
    }
}
