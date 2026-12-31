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
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal object InlineSmaliAssemblerTest {
    private const val PARAMETERS = "ILjava/lang/String;J[[D"
    private const val REGISTERS = 14

    private fun assemble(smali: String, parameters: String = PARAMETERS, registers: Int = REGISTERS, static: Boolean = false) =
        InlineSmaliAssembler.assemble(smali, parameters, registers, static)

    private fun parse(smali: String, parameters: String = PARAMETERS, registers: Int = REGISTERS, static: Boolean = false) =
        InlineSmaliCompiler.parseMethod(smali, parameters, registers, static)

    /**
     * Everything the instructions are made of, to compare them.
     */
    private fun describe(implementation: MutableMethodImplementation) =
        listOf("${implementation.registerCount} registers") + implementation.instructions.map { describe(it) }

    private fun describe(instruction: BuilderInstruction): String {
        val values = mutableListOf<Any?>(instruction.javaClass.simpleName, instruction.opcode, instruction.codeUnits)
        if (instruction is OneRegisterInstruction) values.add(instruction.registerA)
        if (instruction is TwoRegisterInstruction) values.add(instruction.registerB)
        if (instruction is ThreeRegisterInstruction) values.add(instruction.registerC)
        if (instruction is FiveRegisterInstruction) {
            values.addAll(
                listOf(
                    instruction.registerCount, instruction.registerC, instruction.registerD,
                    instruction.registerE, instruction.registerF, instruction.registerG
                )
            )
        }
        if (instruction is RegisterRangeInstruction) values.addAll(listOf(instruction.registerCount, instruction.startRegister))
        if (instruction is WideLiteralInstruction) values.add(instruction.wideLiteral)
        if (instruction is ReferenceInstruction) {
            values.addAll(listOf(instruction.reference.toString(), instruction.reference.hashCode()))
        }
        if (instruction is BuilderOffsetInstruction) values.add("to ${instruction.target.location.index}")
        values.add("${instruction.location.labels.size} labels")
        return values.joinToString(" ")
    }

    private fun assertSameAsParser(
        smali: String,
        parameters: String = PARAMETERS,
        registers: Int = REGISTERS,
        static: Boolean = false
    ) {
        val assembled = assertNotNull(assemble(smali, parameters, registers, static), "Not assembled: $smali")
        assertEquals(describe(parse(smali, parameters, registers, static)), describe(assembled), smali)
    }

    /**
     * Code for every instruction with [opcode], or null if the instruction is not assembled.
     */
    private fun smaliFor(opcode: Opcode): List<String>? {
        val references = when (opcode.referenceType) {
            ReferenceType.STRING -> listOf("\"\"", "\"text # with 'signs' ; { v0 } :a\"", "\"\u00e9 \u4e2d \ud83d\ude00\"")
            ReferenceType.TYPE -> listOf("Lfoo/Bar\$1;", "[I", "[[Lfoo_1;", "La;")
            ReferenceType.FIELD -> listOf("Lfoo/Bar;->field:I", "La;->a:[[Lb/c;", "Lfoo;->\$v0_1:Ljava/lang/Object;", "[I->length:I")
            ReferenceType.METHOD -> listOf(
                "Lfoo/Bar;-><init>()V", "La;-><clinit>()V", "La;->I(IJ[ZLfoo/Bar;[[La;D)[Lfoo;", "[I->clone()Ljava/lang/Object;",
                "Lfoo;->move(ZBSCIJFD)J", "Lfoo;->v0(Ljava/lang/String;Ljava/lang/String;)V"
            )
            ReferenceType.NONE -> emptyList()
            else -> return null
        }
        val name = opcode.name
        val ints = listOf("0", "1", "0x1", "-1", "-0x1")
        return when (opcode.format) {
            Format.Format10x -> listOf(name)
            Format.Format11x -> listOf("$name v0", "$name p0", "$name v13")
            Format.Format12x -> listOf("$name v0, p1", "$name p5, v13")
            Format.Format22x, Format.Format32x -> listOf("$name v0, v300", "$name p1, p2")
            Format.Format23x -> listOf("$name v0, v1, v2", "$name p0, p1, v255")
            Format.Format11n -> (ints + listOf("7", "-8", "0x7")).map { "$name v0, $it" }
            Format.Format21s -> (ints + listOf("0x7fff", "-0x8000", "32767")).map { "$name v20, $it" }
            Format.Format21ih -> listOf("0", "0x10000", "0x7f010000", "-0x10000", "0x80000000").map { "$name v0, $it" }
            Format.Format21lh -> listOf("0x1000000000000L", "0L", "-0x1000000000000L", "0x8000000000000000L").map { "$name v0, $it" }
            Format.Format31i -> (ints + listOf("0x7fffffff", "0xffffffff", "-0x80000000", "2147483647")).map { "$name p1, $it" }
            Format.Format51l ->
                (ints + listOf("0x7fffffffffffffffL", "0xffffffffffffffffL", "-0x8000000000000000L", "0xffffffff", "5L"))
                    .map { "$name v0, $it" }
            Format.Format22b -> (ints + listOf("127", "-128", "0x7f")).map { "$name v0, v200, $it" }
            Format.Format22s -> (ints + listOf("0x7fff", "-0x8000")).map { "$name v0, v3, $it" }
            Format.Format21c, Format.Format31c -> references.map { "$name v3, $it" }
            Format.Format22c -> references.map { "$name v3, p4, $it" }
            Format.Format10t, Format.Format20t, Format.Format30t -> listOf(":a\nnop\n$name :a", "$name :end\nnop\n:end\nnop")
            Format.Format21t ->
                if (opcode.name.startsWith("if-")) listOf(":a_1\nnop\n$name v3, :a_1", "$name v200, :b\n:b\nnop") else null
            Format.Format22t -> listOf(":goto_0\nnop\n$name v3, p1, :goto_0", "$name v3, p1, :b\nnop\n:b\n:c\nnop")
            Format.Format35c -> references.flatMap { reference ->
                listOf("{}", "{ }", "{v0}", "{ v0, p1 }", "{v1,v2,v3}", "{ p0, p1, p2, p3 }", "{ v4, v3, v2, v1, v0 }")
                    .map { "$name $it, $reference" }
            }
            Format.Format3rc -> references.flatMap { reference ->
                listOf("{v0}", "{ v200 .. v200 }", "{v0..v6}", "{ p0 .. p2 }").map { "$name $it, $reference" }
            }
            else -> null
        }
    }

    @Test
    fun `assembles every plain instruction the same as the parser`() {
        val opcodes = Opcodes.forApi(SMALI_API_LEVEL)
        val assembled = Opcode.entries.filter { opcode ->
            if (opcode.odexOnly() || opcodes.getOpcodeByName(opcode.name) != opcode) return@filter false
            val smali = smaliFor(opcode) ?: return@filter false
            smali.forEach { assertSameAsParser(it) }
            true
        }
        // Everything but payloads, instructions that use one, and references patches rarely use.
        assertTrue(assembled.size > 205, "Only ${assembled.size} instructions are assembled")
    }

    @Test
    fun `reads lines the same as the parser`() {
        listOf(
            "\n\n   \n  nop",
            "# a comment\nnop",
            "nop # a comment \"with a string\"",
            "\tnop\t\r\n  return-void\r\n",
            "const-string v0, \"a # b\" # comment \"c\"",
            "const-string v0 , \"a\"",
            "const/4 v0,1#comment",
            "invoke-static{v0},La;->a(I)V",
            "invoke-static { v0 , v1 } , La;->a(II)V",
            ":a # comment\n:b\ngoto :a\ngoto :b",
            ": a\nnop\ngoto : a",
            "const/4 v00, 0x0",
            "iget-object v0, p0, La;->a:La; # p1"
        ).forEach { smali ->
            val assembled = assemble(smali)
            // Code the assembler does not support is not an error, but it must never be read differently.
            if (assembled != null) assertEquals(describe(parse(smali)), describe(assembled), smali)
        }
    }

    /**
     * Everything [TemporaryRegisters.Snippet] has of the code, to compare it.
     */
    private fun describe(snippet: TemporaryRegisters.Snippet): String {
        fun describe(operands: List<TemporaryRegisters.Operand>?) = operands?.map {
            listOf(it.start, it.end, it.name, it.bits, it.hasLargerFormat, it.largerFormatMaxRegister, it.wide)
        }
        return snippet.statements.joinToString("\n", "${snippet.instructionCount} ${snippet.fallsThrough}\n") {
            listOf(
                it.index, it.opcode, it.mnemonicStart, it.mnemonicEnd, it.end, describe(it.registers),
                describe(it.list), describe(it.range), it.wideListPositions, it.moveOpcodes
            ).joinToString(" ")
        }
    }

    @Test
    fun `scans every plain instruction the same as the parser`() {
        val opcodes = Opcodes.forApi(SMALI_API_LEVEL)
        val instructions = Opcode.entries
            .filter { !it.odexOnly() && opcodes.getOpcodeByName(it.name) == it }
            .flatMap { smaliFor(it).orEmpty() }
        val random = Random(1)
        // Registers that are not part of a name or a string, some of which become temporary registers.
        val register = Regex("(?<=[ {,])[vp](?=[0-9])(?![^{]*;)(?![^\"]*\"\\s*$)")
        fun assertSameAsParser(smali: String) {
            val scanned = assertNotNull(TemporaryRegisters.Snippet.scan(smali), "Not scanned: $smali")
            val parsed = TemporaryRegisters.Snippet.parse(smali, TemporaryRegisters.temporaryRegisterTokens(smali))
            assertEquals(describe(parsed), describe(scanned), smali)
            assertEquals(TemporaryRegisters.temporaryRegisterTokens(smali).isNotEmpty(), scanned.hasTemporaryRegisters(), smali)
        }

        instructions.forEach { smali ->
            assertSameAsParser(smali)
            assertSameAsParser(smali.lines().joinToString("\n") { line -> line.replace(register) { "t" } })
        }

        val extras = listOf("", "# t0 a comment", "  :LABEL", ":LABEL # t2", "\t", "goto :elsewhere", "return-void")
        repeat(1000) {
            val lines = List(1 + random.nextInt(6)) { index ->
                // A label can only be added once.
                val line = if (random.nextInt(3) == 0) {
                    extras.random(random).replace("LABEL", "t$index")
                } else {
                    instructions.random(random).lines().last { !it.startsWith(":") }
                }
                val temporary = if (random.nextBoolean()) line.replace(register) { "t" } else line
                listOf("", " ", "\t").random(random) + temporary + listOf("", " ", " # t5 and v5").random(random)
            }
            // Without an instruction, nothing is scanned and the parser fails.
            val smali = (lines + "nop").shuffled(random).joinToString(if (random.nextBoolean()) "\n" else "\r\n")
            assertSameAsParser(smali)
        }
    }

    @Test
    fun `finds registers that do not fit if the parser fails for them`() {
        val opcodes = Opcodes.forApi(SMALI_API_LEVEL)
        val instructions = Opcode.entries
            .filter { !it.odexOnly() && opcodes.getOpcodeByName(it.name) == it }
            .flatMap { smaliFor(it).orEmpty() }
        val random = Random(2)
        val register = Regex("(?<=[ {,])[vp][0-9]+(?![^{]*;)(?![^\"]*\"\\s*$)")
        val registers = listOf("v0", "v15", "v16", "v255", "v256", "v300", "v65535", "p0", "p6", "p7", "p250")
        val firstParameterRegister = REGISTERS - 6
        var unfit = 0

        repeat(20) {
            instructions.forEach { instruction ->
                // The registers of a range must stay in order.
                if (".." in instruction) return@forEach
                val smali = instruction.lines().joinToString("\n") { line ->
                    line.replace(register) { if (random.nextInt(3) == 0) registers.random(random) else it.value }
                }
                val scanned = assertNotNull(TemporaryRegisters.Snippet.scan(smali), "Not scanned: $smali")
                assertEquals(describe(TemporaryRegisters.Snippet.parse(smali, emptyList())), describe(scanned), smali)

                val fails = try {
                    parse(smali)
                    false
                } catch (_: UncompilableInstructionsException) {
                    true
                }
                assertEquals(fails, TemporaryRegisters.hasUnfitRegisters(smali, firstParameterRegister), smali)
                if (fails) unfit++
            }
        }
        assertTrue(unfit > 1000, "$unfit")
    }

    @Test
    fun `leaves code it cannot scan to the parser`() {
        listOf(
            "", ":a", "const/4 t0", "const/4 v65536, 0x0", "const-string t0, \"a\\n\"", ".line 5\nnop",
            "const/4 t0,\n0x0", "const/4 t0, 0x0 const/4 t1, 0x0",
            "invoke-custom { t0 }, a(\"b\", (I)V)@La;->b(I)V", "const/4 t, 0x0", "const/4 tt0, 0x0", "goto t0"
        ).forEach { smali -> assertNull(TemporaryRegisters.Snippet.scan(smali), smali) }
    }

    @Test
    fun `parameter registers depend on the method`() {
        val smali = "move-object/16 v0, p0\nmove-object/16 v0, p3"
        listOf("", "I", "J", "JD", "[J", "Ljava/lang/String;[[Ljava/lang/String;ZD").forEach { parameters ->
            assertSameAsParser(smali, parameters, registers = 9, static = false)
            assertSameAsParser(smali, parameters, registers = 9, static = true)
        }
    }

    @Test
    fun `leaves everything else to the parser`() {
        val supportedByParser = listOf(
            "const-string v0, \"a\\n\"",
            "const v0, 0x1t",
            "const v0, 1.0f",
            "const/16 v0, 010",
            "const-wide v0, 1.0",
            "const/4 v0, 0x0 const/4 v1, 0x0",
            "const/4 v0,\n0x0",
            "sget-object v0, La;->`a b`:I",
            "sget-object v0, La-b;->a:I",
            ".line 5\nnop",
            ":a\nnop\n:b\n.catchall { :a .. :b } :c\n:c\nnop",
            "invoke-polymorphic { v0, v1 }, La;->a([Ljava/lang/Object;)Ljava/lang/Object;, (I)V",
            "const-method-type v0, (I)V",
            "fill-array-data v0, :a\n:a\n.array-data 1\n0x1t\n.end array-data"
        )
        supportedByParser.forEach { smali ->
            assertNull(assemble(smali), smali)
            parse(smali)
        }

        val invalid = listOf(
            "",
            "# only a comment",
            ":a",
            "const/4 v0",
            "const/4 v0, 0x8",
            "const/4 v16, 0x0",
            "const/4 v0, 0x0,",
            "const/4 t0, 0x0",
            "const/4 v0, 0x100000000",
            "const v0, 0x100000000",
            "const-wide v0, 0x100000000",
            "const-string v0, \"a",
            "const-string v0, \"a\" b",
            "move v0, v16",
            "move v0 v1",
            "goto :missing",
            "goto a",
            ":a\n:a\nnop",
            ":\nnop",
            "nop v0",
            "nope",
            "invoke-static { v0, v1, v2, v3, v4, v5 }, La;->a(IIIIII)V",
            "invoke-static { v16 }, La;->a(I)V",
            "invoke-static { v0, }, La;->a(I)V",
            "invoke-static { v0 }, La;->a(I)",
            "invoke-static { v0 }, La;->a(V)V",
            "invoke-static { v0 }, La;->a:I",
            "invoke-static { v0 }, I->a(I)V",
            "invoke-static/range { v1 .. v0 }, La;->a(I)V",
            "invoke-static/range { v0, v1 }, La;->a(I)V",
            "iget v0, p0, La;->a(I)V",
            "iget v0, p0, La;->a:V",
            "iget v0, p0, La->a:I",
            "check-cast v0, V",
            "check-cast v0, L;",
            "check-cast v0, La/;",
            "move/16 v0, v65536",
            "return-void-barrier",
            "iget-quick v0, p0, field@0x4"
        )
        invalid.forEach { smali -> assertNull(assemble(smali), smali) }
        assertNull(assemble("nop", parameters = "JJ", registers = 3, static = true))
    }
}
