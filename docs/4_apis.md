# 💪 Advanced APIs

A handful of APIs are available to make patch development easier and more efficient.

Functions that work on the APK being patched, such as `classDefBy` and `document`, are in the
`app.morphe.patcher.patch` package. They can be called while an APK is being patched, but not when a patch or
a fingerprint is declared.

## 📙 Overview

1. 🔍 Find immutable classes with `classDefBy(String)`
2. 🔄️️ Change immutable classes to mutable with `mutableClassDefBy(String)` and `mutableClassDefBy(ClassDef)`
3. 💾 Read and write resource files with `resourceFile(String, Boolean)` and `deleteResource(String)`
4. 📃 Read and write DOM files using `document(String)` and  `document(InputStream)`, or edit XML files without decoding them with `resourceXml(String)` and `readXml(InputStream)`
5. 📜 List the entries of the APK being patched with `listApkEntries(String)`
6. 🗂️ Decode resources when they are needed with `decode(String...)` and `listDecodableFiles(String)`
7. 🧮 Use temporary registers `t0`, `t1`, ... in injected code, use any register in any instruction, or find free registers with `findFreeRegister(Int, Int...)` and `getFreeRegisterProvider(Int, Int, Int...)`
8. 🔬 Get the registers of an instruction with `registersUsed`
9. 🧭 Find what sets or uses the value of a register with `findRegisterSource()` and `findRegisterUse()`
10. ↩️ Override the return value of a method with `returnEarly()` and `returnLate()`
11. ➕ Add a method with smali code to a class with `addMethod()`
12. 🔌 Let extension code call obfuscated app code with `addPatchInterface()`
13. 🔁 Change every matching instruction in all methods with `matchAllMethodIndicesForEach()`
14. ✏️ Replace strings in all methods with `replaceStrings()`
15. 🏷️ Insert code that jumps to existing code with `addInstructions()` and `ExternalLabel`, or runs at a branch target with `addInstructionsAtControlFlowLabel()`
16. 🔤 Find classes by the strings they contain with `classDefByStrings(String)`
17. 🆔 Look up resource ids with `resourceId(ResourceType, String)` and `hasResourceId(ResourceType, String)`
18. ✅ Run extra checks while developing patches with `validate`
19. 🩺 Find patched code that Android rejects with `--verify-with-sdk`
20. 🔏 Keep the original signature for apps that check it with `retainOriginalV1Signature()` and `retainOriginalV2Signature()`
21. 🧰 Small helpers: `getReference()`, `getMutableMethod()`, `p0Register`

### 🧰 APIs

#### 🔍 `classDefBy(String)`

The `classDefBy(String)` function finds an immutable class by its type, such as a type from a constant
string or from a fingerprint match. `classDefByOrNull(String)` returns null if the class does not exist.
Both also accept a predicate to find a class by other characteristics.

```kt
execute {
    // Find the superclass of the return type of a fingerprint match.
    val superclassOfReturnType = classDefBy(ShowAdsFingerprint.originalMethod.returnType).superclass
}
```

#### 🔄️ `mutableClassDefBy(String)` and `mutableClassDefBy(ClassDef)`

By default, the classes are immutable and they cannot be modified.
To make a class mutable use the `mutableClassDefBy` function, with the type of the class or the class itself.
The first call replaces the original class definition with a mutable copy,
thus allowing you to make changes to the class. Subsequent calls return the same mutable copy.

```kt
execute {
    // Find the superclass of the return type of a fingerprint match.
    val superclassOfReturnType = classDefBy(ShowAdsFingerprint.originalMethod.returnType).superclass!!

    // Make the superclass mutable, and make all of its methods public.
    mutableClassDefBy(superclassOfReturnType).methods.forEach { method ->
        method.setAccessFlags(
            (method.accessFlags and (AccessFlags.PRIVATE.value or AccessFlags.PROTECTED.value).inv())
                    or AccessFlags.PUBLIC.value
        )
    }
}
```

To modify a method called by an instruction of a fingerprint match, use `getMethodCalled()` of the instruction
match. It returns the mutable method, making its class mutable if needed:

```kt
execute {
    // The first filter of ShowAdsFingerprint is a methodCall filter.
    ShowAdsFingerprint.instructionMatches.first().getMethodCalled().returnEarly()
}
```

`getFieldAccessed()` does the same for a field access instruction. If only the reference is needed
(the defining class, name or type), use `methodReference` or `fieldReference` instead:

```kt
execute {
    val methodReference = ShowAdsFingerprint.instructionMatches.first().methodReference
    val fieldReference = SomeFingerprint.instructionMatches.last().fieldReference
}
```

#### 💾 `resourceFile(String, Boolean)` and `deleteResource(String)`

The `resourceFile(String, Boolean)` function returns a `File` object that can be used to read and write resource files.

```kt
execute {
    val file = resourceFile("res/values/strings.xml")
    val content = file.readText()
    file.writeText(content)
}
```

When resources are decoded on request, as `decode(String...)` below describes, `resourceFile` decodes the file
first if it is not decoded yet. Pass `false` as the second argument to get the file without decoding it,
to replace or add a file. A values file written this way, such as
`res/values-de/strings.xml`, adds its resources to those of the APK and replaces the ones of the same name,
but removes none.

The `deleteResource` function can mark files for deletion when the APK is rebuilt. It accepts decoded
resource paths as well as any other entry of the APK as returned by `listApkEntries(String)`,
including native libraries, which are never staged to the working directory. A directory name
such as `lib/x86/` deletes everything below it. The manifest and `resources.arsc` cannot be deleted.

```kt
execute {
    deleteResource("res/values/strings.xml")

    // Keep only one architecture.
    listApkEntries("lib/")
        .filterNot { it.startsWith("lib/arm64-v8a/") }
        .forEach { deleteResource(it) }
}
```

#### 📃 Read and write DOM files using `document(String)` and `document(InputStream)`, or edit XML files without decoding them with `resourceXml(String)` and `readXml(InputStream)`

`resourceXml` is the preferred way to read and edit XML files of the APK. It edits compiled XML and the resource
table directly, without decoding the file to text, so it is much faster than `document`. Close the document to keep
the changes, which `use` does.

- Attributes are read and set as written in XML, such as `@string/title` or `match_parent`.
- A reference to a resource a patch adds, such as `@+id/morphe_button`, is resolved when the APK is written.
- `resource(String)` looks up one resource of a values file without decoding the rest of it.
- `resourceXmlOrNull` returns null when the APK has no such file.
- `readXml` reads XML bundled with the patches, to copy elements from it.

```kt
execute {
    resourceXml("res/layout/player.xml").use { layout ->
        val button = layout.elementByAttribute("android:id", "@id/play_button")
        button.setAttribute("android:visibility", "gone")

        // Adds an element before the button.
        button.parent!!.insertChild(button.index, "ImageView") {
            setAttribute("android:id", "@+id/morphe_button")
            setAttribute("android:src", "@drawable/morphe_icon")
        }
    }

    // Only this string is decoded, not the thousands of others of the file.
    resourceXml("res/values/strings.xml").use { strings ->
        strings.resource("app_name").text = "Morphe"
    }

    // Adds or replaces resources, without reading the file at all.
    resourceXml("res/values-night/colors.xml", copy = false).use { colors ->
        colors.root.appendChild("color") {
            setAttribute("name", "morphe_background")
            text = "#FF000000"
        }
    }

    // Copies elements of XML bundled with the patches.
    readXml(inputStream).use { source ->
        resourceXml("res/xml/preferences.xml").use { preferences ->
            source.root.children.forEach { preferences.root.appendCopy(it) }
        }
    }
}
```

The `document` function decodes a file to text and edits it as a DOM. It is much slower than `resourceXml`,
so use `resourceXml` when possible. Both can be used on the same file: `document` first writes out what a
`resourceXml` document changed.

```kt
execute {
    document("res/values/strings.xml").use { document ->
        val element = document.createElement("string").apply {
            textContent = "Hello, World!"
        }
        document.documentElement.appendChild(element)
    }
}
```

You can also read documents from an `InputStream`:

```kt
execute {
    val inputStream = classLoader.getResourceAsStream("some.xml")
    document(inputStream).use { document ->
        // ...
    }
}
```

#### 📜 `listApkEntries(String)`

The `listApkEntries` function lists the entries of the APK being patched, without staging them
to the working directory. Use it to discover what an APK contains, rather than walking the
working directory: not every entry is staged there, and native libraries in particular are left
in the archive. Names are archive names, so they can be passed straight to `resourceFile(String, Boolean)`.
An optional prefix restricts the listing.

```kt
execute {
    val nativeLibraries = listApkEntries("lib/")
}
```

The listing describes the input APK, so it does not reflect files a patch has since added,
changed or deleted.

#### 🗄️ `packageMetadata.obbFiles`

A bundle can carry the OBB expansion files of an app next to its APK modules. `.xapk` is the format
made for this, but the files are taken from any bundle format. Patches can read every file under
`Android/obb/` and every file with the `.obb` extension, wherever the bundle keeps them. No other file
of the bundle is available. OBB files never become a part of the APK, so `listApkEntries(String)` and
`get(String, Boolean)` do not see them either.
`packageMetadata.obbFiles` maps the path a file has inside the bundle to the extracted file.

```kt
execute {
    val obb = packageMetadata.obbFiles.entries
        .firstOrNull { it.key.endsWith(".obb", ignoreCase = true) }
        ?.value
        ?: throw PatchException("This patch needs the OBB of the app. Patch it from a bundle that carries it, such as an .xapk.")
}
```

The files are read-only to patches. A patch that needs a changed copy writes it to `fileWorkspace`.

A patch that needs an OBB must check for it as above. The map is empty when the app was patched from a
plain APK, the bundle has no OBB, or the caller of the patcher did not extract them, and no file type a
patch declares guarantees an OBB. Apps that use OBB files are usually distributed as `.xapk`, so such a
patch can declare `ApkFileType.XAPK` to suggest that file type to users. `ApkFileType.XAPK_REQUIRED`
would turn away other bundle formats that carry the OBB as well.

`ApkMerger.extractObbFiles(File, File)` extracts the files, for a caller that merges a bundle before
patching it and passes them to `PatcherConfig` as `obbFiles`.

#### 🗂️ `decode(String...)` and `listDecodableFiles(String)`

Resources are decoded when patches need them:

- A file a patch reads by its path, with `resourceFile(String, Boolean)` or `document(String)`, is decoded then,
  the manifest included.
- A directory only holds the files decoded or added so far. A patch that lists or walks a directory must
  first decode what it looks for with `decode`.

`decode` takes glob patterns: `*` matches within one segment of a path, `**` matches across segments and
`?` matches one character. A pattern that matches a directory matches everything below it, and `**`
decodes everything. It returns the matching files in the working directory, which include files patches
added. Files that are already decoded, or that a patch changed, added or deleted, are left as they are.

```kt
execute {
    // Every values file holding colors, such as res/values-night/colors.xml.
    decode("res/values*/colors.xml").forEach { path ->
        document(path).use { document ->
            // ...
        }
    }

    // Everything below a directory.
    decode("res/xml")
}
```

`listDecodableFiles` lists what can be decoded, by the path it is decoded to, without decoding anything.
It lists the manifest, the resource files, the values files `resources.arsc` is decoded to, and the other
entries of the APK, which are extracted as they are. Native libraries and DEX files are not listed.

```kt
execute {
    val locales = listDecodableFiles("res/values-*/strings.xml")
}
```

#### 🧮 Temporary registers `t0`, `t1`, ... in `addInstructions()` and `replaceInstructions()`

Injected code often needs a register to hold a temporary value. Using a hard coded register such as
`v0` is fragile, because the original code may still need the value in that register after the
injected code runs.

Smali code added with `addInstructions()` and `replaceInstructions()` can use temporary registers `t0`, `t1`,
`t2` and so on, anywhere a `v` or `p` register can be used. The patcher replaces them with registers that are
free where the code is added, so there is no need to find free registers or to list the registers the code uses.

```kt
execute {
    SettingsFingerprint.let {
        // Insert after the last instruction the fingerprint matched.
        val insertIndex = it.instructionMatches.last().index + 1

        it.method.addInstructions(
            insertIndex,
            """
                invoke-virtual { p0 }, Landroidx/preference/PreferenceFragmentCompat;->getPreferenceScreen()Landroidx/preference/PreferenceScreen;
                move-result-object t0
                if-eqz t0, :skip
                invoke-static { t0 }, Lapp/morphe/extension/SettingsPatch;->createPreference(Landroidx/preference/PreferenceScreen;)Landroidx/preference/Preference;
                move-result-object t1
                invoke-virtual { t0, t1 }, Landroidx/preference/PreferenceScreen;->addPreference(Landroidx/preference/Preference;)Z
                :skip
                nop
            """
        )
    }
}
```

How the registers are chosen:

- A temporary register gets a register that no path from the index reads before writing it,
  including paths through exception handlers. With an `ExternalLabel`, the register must also be
  free at the instruction of the label. If the code never continues to the
  instruction at the index, because it always returns, throws or jumps to an external label,
  the registers read after the index are free too.
- Registers the code uses as `v` and `p` registers are never chosen.
- Registers below `v16` are chosen first. A temporary register used by an instruction that only
  has 4-bit register fields, such as `iget` or `if-eq`, always gets a register below `v16`.
- Local registers are chosen before parameter registers. A parameter register that the method
  does not read anymore still holds the parameter, which code added later can read.
- Temporary registers work like `v` registers: a long or double in `t0` also uses `t1`,
  and `{ t0 .. t2 }` is three consecutive registers.
- Temporary registers hold no value when the code starts, and a temporary register that is read
  before it is written throws a `PatchException`. They do not keep their value after the code,
  and each call chooses its own registers.

If not enough registers are free, registers are added to the method without adding instructions,
so fingerprint match indexes stay valid. This moves the parameter registers up. The method and the added
code are updated for this, but a parameter register number read before the call (from an instruction or
`p0Register`) must be read again. A `PatchException` is thrown if an existing instruction cannot use a
moved parameter register, such as an `iget` of `p0` when `p0` moves above `v15`.

The added code may change to fit the chosen registers, such as `const/4` to `const/16`, a method call
to a range call, or a register copied before an instruction, so do not rely on its number of instructions.

`replaceInstructions(String)` replaces as many instructions as the smali code has, and the registers that
only those instructions read are free. Instructions added to fit the chosen registers do not replace more
instructions.

`addInstruction(String)` and `replaceInstruction(String)` do not accept temporary registers.

#### 🧮 Registers that do not fit their instructions

Many instructions can only use registers `v0` to `v15`, and a method call can only list registers below
`v16`. Smali code added with `addInstructions()` and `replaceInstructions()` can still use any register in
any instruction, with or without temporary registers. Instructions with 8-bit register fields, such as
`move-result`, `return`, `const-string`, `sget` and `aget`, accept registers up to `v255` and are not
changed. Other instructions are changed so their registers fit:

- An instruction with a larger format is changed to it, such as `const/4` to `const/16`, `move` to `move/16`
  and `add-int/2addr` to `add-int`.
- A method call or `filled-new-array` with consecutive registers is changed to a range call, which needs
  no copies and no free registers.
- Otherwise, the register is copied to a free register below `v16`, with a move before the instruction if
  it reads the register and after it if it writes the register. A method call or `filled-new-array` copies
  only its registers above `v15`. If no register below `v16` is free, a method call copies its arguments to consecutive
  registers and is changed to a range call.

```kt
// p0 and p1 can be above v15.
method.addInstructions(
    index,
    """
        iget-object v$register, p0, $field
        invoke-static { v$register, p1 }, $extensionMethod
    """
)

// Is added as, with v2 free and v$register below v16.
//   move-object/from16 v2, p0
//   iget-object v$register, v2, $field
//   move-object/from16 v2, p1
//   invoke-static { v$register, v2 }, $extensionMethod
```

The copies use free registers, chosen the same way as temporary registers. A copy is only used around its
instruction, so the copies of different instructions share registers. Code without temporary registers never
adds registers to the method, so the register numbers of the parameters stay the same, and a `PatchException`
is thrown if not enough registers are free. Code with temporary registers can add registers.

Registers are copied for `iget`, `iput`, `instance-of`, `new-array`, `array-length`, type conversions such as
`int-to-long`, `neg-` and `not-` instructions, `if-lt`, `if-ge`, `if-gt`, `if-le` and `/lit16` math. The move
opcode of a copy comes from the instruction, such as `move-object` for the object of an `iget`.
The registers of `if-eq` and `if-ne` must be copied by the patch, such as with `move-object/from16 t0, p1`,
since they compare numbers or objects, so the move opcode is not known.

`addInstruction(String)` and `replaceInstruction(String)` change an instruction to a larger format or
a range call, but fail if a register must be copied, since that adds instructions.

#### 🧮 `findFreeRegister(Int, Int...)` and `getFreeRegisterProvider(Int, Int, Int...)`

`findFreeRegister` returns a register that is safe to overwrite at an index, without changing the
register count of the method. Smali code added with `addInstructions()` can use temporary registers
instead.

A register is free if no path from the index reads it before writing it. Branches, switches, gotos
and the exception handlers of try blocks are followed. Registers written soon after the index come
first. Long and double values are handled as register pairs, and 4-bit registers (`v0` to `v15`) are
preferred because many instructions can only use those. If no 4-bit register is free,
a higher register is returned.

Pass every register the injected code reads from as an excluded register,
so the free register does not overwrite a value the injected code needs.

```kt
import app.morphe.patcher.util.findFreeRegister

execute {
    ShowTitleFingerprint.let {
        // The match is the move-result-object that holds the TextView.
        val moveResult = it.instructionMatches.last()
        val insertIndex = moveResult.index + 1
        val viewRegister = moveResult.getInstruction<OneRegisterInstruction>().registerA

        it.method.apply {
            val freeRegister = findFreeRegister(insertIndex, viewRegister)

            addInstructions(
                insertIndex,
                """
                    invoke-static { v$viewRegister }, Lapp/morphe/extension/TitlePatch;->getTitle(Landroid/widget/TextView;)Ljava/lang/String;
                    move-result-object v$freeRegister
                    invoke-virtual { v$viewRegister, v$freeRegister }, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V
                """
            )
        }
    }
}
```

If injected code needs more than one free register, use `getFreeRegisterProvider`.
The second parameter is the number of free registers to find, and the remaining parameters are
the registers to exclude, the same as with `findFreeRegister`.
Each call to `getFreeRegister()` returns a different register.

```kt
import app.morphe.patcher.util.getFreeRegisterProvider

execute {
    SettingsFingerprint.let {
        it.method.apply {
            // Insert before the last instruction, which is return-void.
            val insertIndex = implementation!!.instructions.size - 1
            val fragmentRegister = it.instructionMatches.first()
                .getInstruction<OneRegisterInstruction>().registerA

            val registerProvider = getFreeRegisterProvider(insertIndex, 2, fragmentRegister)
            // Non-range invoke instructions can only use 4-bit registers.
            val screenRegister = registerProvider.getFreeRegister4Bit()
            val preferenceRegister = registerProvider.getFreeRegister4Bit()

            addInstructions(
                insertIndex,
                """
                    invoke-virtual { v$fragmentRegister }, Landroidx/preference/PreferenceFragmentCompat;->getPreferenceScreen()Landroidx/preference/PreferenceScreen;
                    move-result-object v$screenRegister
                    invoke-static { v$screenRegister }, Lapp/morphe/extension/SettingsPatch;->createPreference(Landroidx/preference/PreferenceScreen;)Landroidx/preference/Preference;
                    move-result-object v$preferenceRegister
                    invoke-virtual { v$screenRegister, v$preferenceRegister }, Landroidx/preference/PreferenceScreen;->addPreference(Landroidx/preference/Preference;)Z
                """
            )
        }
    }
}
```

The provider has these functions:

- `getFreeRegister()`: Returns the next free register. Throws an `IllegalStateException` if none are left.
- `getFreeRegister4Bit()`: Same as `getFreeRegister()`, but throws an `IllegalStateException`
  if the next free register is not a 4-bit register. Use this if the register is used by an
  instruction that only accepts `v0` to `v15`, such as a non-range `invoke` or `const/4`.
- `availableCount()` and `hasFreeRegisters()`: How many free registers are left.
- `getAllocatedFreeRegisters()`: The registers already returned by `getFreeRegister()`.
- `getUsedAndUnAvailableRegisters()`: Every register that is not safe to use, including the
  excluded registers and the registers already returned. This can be passed as the excluded
  registers to a later search at a different index.

`findFreeRegister` and `getFreeRegisterProvider` throw an `IllegalArgumentException` if no
free register exists at the index.
This can happen if every register is read before it is written. Temporary registers add registers to
the method when needed. To add registers yourself, use `cloneParameters()` or `addFreeRegisters(Int)`.
`cloneParameters()` is also the way to read the original value of a parameter after the method
has overwritten its register.

Both replace the method in its class with a clone that has more registers, so the original method
must not be modified afterward and the returned method must be used instead. Instructions are added
to the start of the clone, so instruction indexes found before cloning, such as fingerprint match
indexes, must be increased by the number of added instructions.

- `cloneParameters()`: Copies the parameters to the registers they used in the original method,
  so the parameter registers `p0`, `p1`, etc. are free to use. The number of added instructions
  is `numberOfParameterRegistersLogical`. This cannot be used on a static method without parameters.
- `addFreeRegisters(Int)`: Use this if the method does not have enough parameter registers. Returns
  the cloned method and the number of added instructions. The free registers start at the
  `registerCount` of the original method, so they may be too large for instructions that only
  accept 4-bit registers.

```kt
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.numberOfParameterRegistersLogical

execute {
    val titleIndex = ShowTitleFingerprint.instructionMatches.last().index

    ShowTitleFingerprint.method.cloneParameters().apply {
        // Account for the instructions added to the start of the cloned method.
        val insertIndex = titleIndex + numberOfParameterRegistersLogical

        // The original p0 value was copied to another register, so p0 is free to use.
        addInstructions(
            insertIndex,
            """
                invoke-static { }, Lapp/morphe/extension/TitlePatch;->getTitle()Ljava/lang/String;
                move-result-object p0
                invoke-static { p0 }, Lapp/morphe/extension/TitlePatch;->logTitle(Ljava/lang/String;)V
            """
        )
    }

    val settingsIndex = SettingsFingerprint.instructionMatches.last().index
    val firstFreeRegister = SettingsFingerprint.method.implementation!!.registerCount
    val (clonedMethod, addedInstructions) = SettingsFingerprint.method.addFreeRegisters(3)

    // Registers firstFreeRegister to firstFreeRegister + 2 are free to use.
    clonedMethod.addInstructions(
        settingsIndex + addedInstructions,
        "const v$firstFreeRegister, 0x1"
    )
}
```

#### 🔬 `registersUsed`

The `registersUsed` extension property returns the registers of an `Instruction`, in the order they
are listed. An instruction that does not use any registers returns an empty list.

This is most useful for method calls. The same call can be compiled differently between app
versions, depending on which registers the compiler picked:

```smali
# All registers are 4-bit (v0 to v15), so the registers are listed individually.
invoke-static { v1, v2 }, Lcom/example/TitleView;->setTitle(Ljava/lang/String;I)V

# A register is v16 or higher, so a range of consecutive registers is used.
invoke-static/range { v16 .. v17 }, Lcom/example/TitleView;->setTitle(Ljava/lang/String;I)V
```

The registers of the first form are read with `FiveRegisterInstruction.registerC`, `registerD`,
etc., and the registers of the second form with `RegisterRangeInstruction.startRegister` and
`registerCount`. A patch that only handles one form breaks when the app is compiled the other way.
`registersUsed` handles both, and returns `[1, 2]` for the first call and `[16, 17]` for the second.

```kt
import app.morphe.patcher.util.registersUsed

execute {
    ShowTitleFingerprint.let {
        // Matches the call to setTitle(Ljava/lang/String;I)V, in either form.
        val setTitleMatch = it.instructionMatches.first()
        // A static call has no instance register, so the first register is the first parameter.
        val titleRegister = setTitleMatch.instruction.registersUsed.first()

        // Replace the title argument before the call.
        // A range of one register works with any register number.
        it.method.addInstructions(
            setTitleMatch.index,
            """
                invoke-static/range { v$titleRegister .. v$titleRegister }, Lapp/morphe/extension/TitlePatch;->getTitle(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v$titleRegister
            """
        )
    }
}
```

For a call that is not static, the first register is the instance the method is called on, and the
parameters follow. A `long` or `double` parameter uses two registers, and both are listed.

#### 🧭 `findRegisterSource()` and `findRegisterUse()`

These functions follow the value of a register from a known instruction:

- `findRegisterSource(Int, Int?, InstructionFilter)`: here is where the value is used, find what sets it.
- `findRegisterUse(Int, Int?, InstructionFilter)`: here is where the value is set, find what uses it.

All paths through the method are followed, with their branches, loops, switches and exception handlers.
The order of the instructions does not matter. A value can be set after the instruction that uses it, such as
in a loop, and a search by index can find a write of the same register that is replaced before it is used.
Moves of the value to other registers and casts are followed as well.

The filter is the same as in a fingerprint, such as `fieldAccess()`, `methodCall()` or `literal()`, without a
location. The match has the index and the instruction, and the same helpers as a match of a fingerprint.

```kt
import app.morphe.patcher.util.findRegisterSource
import app.morphe.patcher.util.findRegisterUse

execute {
    ShowTitleFingerprint.let {
        // Find the field of the title, which is the second register of the call to setText().
        val setTextCall = it.instructionMatches.last()
        val titleField = it.method.findRegisterSource(
            setTextCall.index,
            setTextCall.instruction.registersUsed[1],
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this")
        ).fieldReference
    }

    FeatureFlagFingerprint.let {
        // Find the call that the id of a feature flag is passed to.
        val flagCall = it.method.findRegisterUse(
            it.instructionMatches.first().index,
            filter = methodCall(returnType = "Z")
        )
    }
}
```

The register can be left out if it is the only register the instruction reads for `findRegisterSource()`,
or the register the instruction writes for `findRegisterUse()`. For a method call that is its result.

A value can be set in more than one place, such as in both branches of an `if`/`else`:

- Sources that the filter does not match are ignored, such as a branch that sets `null`.
- Sources that set the same value count as one, such as two reads of the same field.
- Otherwise a `PatchException` lists the different sources. Use a filter that matches only one of them, or
  `findAllRegisterSources()`, which returns all of them.

`findRegisterUse()` also throws if more than one instruction matches, and `findAllRegisterUses()` returns all of them.

All of these throw a `PatchException` if nothing matches. Each has a variant that returns null instead, such as
`findRegisterSourceOrNull()` and `findAllRegisterSourcesOrNull()`.

To change a value or add code where it is set, always use `findAllRegisterSources()`. All branches must be changed,
also if they set the same value. Add the code from the highest index to the lowest, as added code
moves the instructions after it.

```kt
method.findAllRegisterSources(callIndex, register, literal(1))
    .map { it.index }
    .sortedDescending()
    .forEach { index -> method.addInstruction(index + 1, "const/4 v$register, 0x0") }
```

Some values are not set by an instruction that can be found this way:

- A parameter has no source. Use `findAllParameterUses(Int, InstructionFilter)` to find what uses a parameter.
- The source of a new object is its `new-instance` instruction. The call of the constructor is a use of it.
- Only one method is searched, and values stored in fields or arrays are not followed.

#### ↩️ `returnEarly()` and `returnLate()`

These functions change a method to always return a constant value.

- `returnEarly(value)`: Inserts a return at the start of the method,
  so none of the original code runs.
- `returnLate(value)`: The original code runs as before, but every return instruction
  returns the value instead. Use this if the original code does something that must still happen,
  such as setting a field or registering a listener.

```kt
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.returnLate

execute {
    // Skip the method entirely and always return true.
    IsPremiumFingerprint.method.returnEarly(true)

    // Run the original code, but always return false.
    ShouldShowAdsFingerprint.method.returnLate(false)

    // Skip a method that returns void.
    LogAnalyticsFingerprint.method.returnEarly()

    // Return null from a method that returns an object or an array.
    GetAdConfigFingerprint.method.returnEarly(null)

    // Return a constant string.
    GetUserAgentFingerprint.method.returnLate("Morphe")
}
```

- Prefer `returnLate()` if the method has side effects that other code depends on, and `returnEarly()`
  if the original code should not run at all, such as code that loads ads or sends analytics.

#### ➕ `addMethod()`

`addMethod()` adds a method with smali code to a class, and returns the added method so it can be
changed further or called from other code. The number of registers is found from the parameters and the
smali code, so it is not counted by hand.

```kt
import app.morphe.patcher.util.addMethod

execute {
    MainActivityFingerprint.let {
        // A public method that returns void and has no parameters.
        it.classDef.addMethod(
            name = "patch_onCreate",
            smali = """
                invoke-static { p0 }, $EXTENSION_CLASS->onCreate(Landroid/app/Activity;)V
                return-void
            """
        )

        // A private static helper that the patched method calls.
        val helperMethod = it.classDef.addMethod(
            name = "patch_filterItems",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            returnType = "Ljava/util/List;",
            parameters = listOf("Ljava/util/List;"),
            smali = """
                if-eqz p0, :done
                invoke-static { p0 }, $EXTENSION_CLASS->filterItems(Ljava/util/List;)Ljava/util/List;
                move-result-object p0
                :done
                return-object p0
            """
        )

        it.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $helperMethod
                move-result-object p1
            """
        )
    }
}
```

- `accessFlags` defaults to `listOf(AccessFlags.PUBLIC)`, `returnType` to void (`V`), and `parameters` to none.
- Smali code can use any `v` registers, and they are not shared with the `p` registers. If the method is not
  static, `p0` is the class the method is added to and the parameters start at `p1`. If the method is static,
  the parameters start at `p0`.
- Smali code can use labels.
- The method must be complete when it is added, since the number of registers is found from its smali code.
  To add a method whose code is only known later, such as in `finalize`, add it in `finalize`.
- A `PatchException` is thrown if the class already has a method with the same name and parameter types,
  or if the smali code cannot be compiled.
- To add a method that extension code calls through an interface, use `addPatchInterface()` instead.

#### 🔌 `addPatchInterface()`

Extension code cannot call obfuscated app code directly, because the names differ between app versions.
Instead the extension declares an interface, and a patch adds that interface to the app class along with
the methods that implement it. The extension then casts the app object to the interface.

```java
// Extension code.
public interface PlayerInterface {
    long patch_getVideoTime();
    void patch_seekTo(long time);
    Object patch_getController();
    String patch_describe(int flags);
}

((PlayerInterface) player).patch_seekTo(0);
```

`addPatchInterface()` adds the interface to the class if the class does not have it already,
and adds one method of the interface. The parameters and the return type come from the interface method,
so they are not declared again in the patch. The method can be implemented in three ways:

```kt
import app.morphe.patcher.util.addPatchInterface

const val PLAYER_INTERFACE = "Lapp/morphe/extension/PlayerInterface;"

execute {
    val playerClass = PlayerFingerprint.classDef

    // Call an existing method. The parameters are passed on in the same order.
    playerClass.addPatchInterface(PLAYER_INTERFACE, "patch_getVideoTime", GetVideoTimeFingerprint.method)
    playerClass.addPatchInterface(PLAYER_INTERFACE, "patch_seekTo", SeekToFingerprint.method)

    // Get a field. An interface method with one parameter that returns void sets the field instead.
    val controllerField = playerClass.fields.single { it.type == controllerType }
    playerClass.addPatchInterface(PLAYER_INTERFACE, "patch_getController", controllerField)

    // Use smali code.
    playerClass.addPatchInterface(
        PLAYER_INTERFACE,
        "patch_describe",
        """
            invoke-virtual { p0, p1 }, $describeMethod
            move-result-object v0
            if-nez v0, :done
            const-string v0, ""
            :done
            return-object v0
        """
    )
}
```

- The interface can be given as a type such as `Lcom/foo/Outer$Inner;` or as a class name such as
  `com.foo.Outer$Inner`. It must exist in the app or in the extension code, and the method can be declared
  by an interface that the interface extends.
- Smali code can use any `v` registers, and the number of registers is found from the code. `p0` is the
  class the method is added to, and the parameters of the interface method start at `p1`.
- When calling a method or using a field, primitive types must be the same as the interface declares.
  Object types can differ and are then cast, so the interface can declare `Object` where the app uses an
  obfuscated class.
- If the interface has more than one method with the same name, pass the parameter types of the one to
  implement: `parameters = listOf("J", "Ljava/lang/String;")`.
- A `PatchException` is thrown if the interface or the interface method does not exist,
  or if the class already has the method.
- When patching with `--validate`, patching fails after all patches are done if a class does not implement
  every method of an interface given to it with `addPatchInterface()`. Calling such a method from extension
  code would crash the app with an `AbstractMethodError`.

#### 🔁 `matchAllMethodIndicesForEach()`

`matchAllMethodIndicesForEach()` finds every method a fingerprint matches, and calls the block once
for each instruction in those methods that matches the fingerprint's filter. The block is called
with the method as the receiver and the index of the instruction as the parameter.

This differs from `matchAll()`, which only gives the first matching index of each method.
If a method has the same string three times, `matchAll()` matches it once
and `matchAllMethodIndicesForEach()` calls the block three times.

For example, to change the text `original text` everywhere it is used in the app
(to only change strings, `replaceStrings()` below is simpler and replaces many strings with a single search):

```kt
import app.morphe.patcher.util.matchAllMethodIndicesForEach

object OriginalTextFingerprint : Fingerprint(
    filters = listOf(
        string("original text")
    )
)

execute {
    OriginalTextFingerprint.matchAllMethodIndicesForEach { index ->
        // const-string and const-string/jumbo both store the string in registerA.
        val register = getInstruction<OneRegisterInstruction>(index).registerA

        replaceInstruction(index, "const-string v$register, \"new text\"")
    }
}
```

Before the patch:

```java
void showTitle() {
    titleView.setText("original text");
    toolbar.setTitle("original text");
    Log.d(TAG, "original text");
}
```

After the patch, the block was called three times for this method:

```java
void showTitle() {
    titleView.setText("new text");
    toolbar.setTitle("new text");
    Log.d(TAG, "new text");
}
```

- The fingerprint must have exactly one filter, otherwise an `IllegalArgumentException` is thrown.
  Other fingerprint properties, such as `returnType`, `parameters` or `custom`, can be used to
  limit which methods are searched.
- The indices of each method are visited from last to first, so adding or removing instructions
  at the current index does not change the indices that have not been visited yet.
- If nothing matches, a `PatchException` is thrown. Use `requireMatches = false` if the
  instruction may not exist in some app versions:
  `OriginalTextFingerprint.matchAllMethodIndicesForEach(requireMatches = false) { index -> ... }`

A single filter can also be used directly, without declaring a fingerprint:

```kt
string("original text").matchAllMethodIndicesForEach { index ->
    val register = getInstruction<OneRegisterInstruction>(index).registerA

    replaceInstruction(index, "const-string v$register, \"new text\"")
}
```

#### ✏️ `replaceStrings()`

`replaceStrings()` replaces the strings of `const-string` instructions in all methods of the app.
Pass `string()` filters with their replacements:

```kt
execute {
    replaceStrings(
        string("original text") to "new text",
        string("https://old.example.com", StringComparisonType.STARTS_WITH) to "https://new.example.com",
    )
}
```

Each replacement replaces the part of the string its filter matches. For the string `abc-abc` and the
replacement `string("abc", comparison) to "x"`:

| Comparison    | Result       |
|---------------|--------------|
| `EQUALS`      | Not replaced |
| `STARTS_WITH` | `x-abc`      |
| `ENDS_WITH`   | `abc-x`      |
| `CONTAINS`    | `x-x`        |

For a replacement that depends on the string or on where it is used, pass a function instead. It is called with
the method, the index of the instruction and the string, and returns the replacement, or `null` to keep the string:

```kt
execute {
    replaceStrings(string("content://", StringComparisonType.STARTS_WITH)) { method, index, string ->
        if (string.contains("com.google")) string.replace("com.google", "app.morphe") else null
    }
}
```

- All strings are found with a single search of the classes, so pass all replacements in one call instead of a
  call for each string. A list of replacements or filters can be passed instead of varargs.
- A class is made mutable only if one of its strings is replaced. The method given to the function has the
  instructions from before any replacement, and is not mutable if its class is not mutable yet, so only read it.
- A string is replaced using the first declared filter it matches, and a replaced string is not matched again by
  the other filters.
- The number of replaced instructions is returned. Nothing is thrown if no string matches, so check the number if
  a string must exist.
- An exact string declared more than once in a call throws an `IllegalArgumentException`.
- Strings in annotations and the initial values of static fields are not changed.

#### 🏷️ Labels in `addInstructions()` and `addInstructionsAtControlFlowLabel()`

Smali code added with `addInstructions()` or `replaceInstructions()` can declare its own labels and jump to them.

**With a `nop`:** to skip to the end of the added code, end it with a label on a `nop`. Control flow stays
inside the added code, and the `nop` does nothing at runtime. A label at the end without a `nop` also works,
and points to the instruction after the added code.

```kt
execute {
    ShowAdsFingerprint.method.addInstructions(
        0,
        """
            invoke-static { }, Lapp/morphe/extension/AdsPatch;->hideAds()Z
            move-result v0
            if-eqz v0, :show
            return-void
            :show
            nop
        """
    )
}
```

This needs a free register for `v0`, see `findFreeRegister` above.

**With an `ExternalLabel`:** the added code jumps to an existing instruction instead.
Pass an `ExternalLabel(name, instruction)`, `ExternalLabel(name, targetIndex)`, or `ExternalLabel(name, instructionMatch)`
for each outside label the smali refers to. An index is the index of the instruction before the new instructions are added.

```kt
execute {
    val method = ShowAdsFingerprint.method

    method.addInstructions(
        0,
        """
            invoke-static { }, Lapp/morphe/extension/AdsPatch;->hideAds()Z
            move-result v0
            if-nez v0, :skip
        """,
        ExternalLabel("skip", method.instructions.lastIndex),
    )
}
```

**At a branch target:** if the insert index is the target of a branch in the original code, `addInstructions`
places the new code after that label, so the branch skips it. `addInstructionsAtControlFlowLabel(index, smali, labels...)`
places the new code before the original instruction instead, so the branch runs it.

```kt
execute {
    // Index 2 is the instruction at :label in the original code.
    ShowAdsFingerprint.method.addInstructionsAtControlFlowLabel(
        2,
        "invoke-static { }, Lapp/morphe/extension/AdsPatch;->onShowAds()V"
    )
}
```

Before the patch:

```smali
if-eqz v0, :label
return-void
:label
invoke-virtual { p0 }, Lcom/example/Ads;->show()V
```

After `addInstructions(index, ...)`, the branch skips the new code:

```smali
if-eqz v0, :label
return-void
invoke-static { }, Lapp/morphe/extension/AdsPatch;->onShowAds()V
:label
invoke-virtual { p0 }, Lcom/example/Ads;->show()V
```

After `addInstructionsAtControlFlowLabel(index, ...)`, the label is on the first new instruction:

```smali
if-eqz v0, :label
return-void
:label
invoke-static { }, Lapp/morphe/extension/AdsPatch;->onShowAds()V
invoke-virtual { p0 }, Lcom/example/Ads;->show()V
```

**When replacing instructions:** a branch to an instruction replaced with `replaceInstruction()` or
`replaceInstructions()` jumps to the instruction that replaces it.

**With `.catch`:** the added code can catch exceptions with `.catch` and `.catchall`, which use labels the same
way. If the code is added inside a try block of the method, its own handlers are used first.

```kt
execute {
    ShowAdsFingerprint.method.addInstructions(
        0,
        """
            :try_start
            invoke-static { }, Lapp/morphe/extension/AdsPatch;->onShowAds()V
            :try_end
            .catch Ljava/lang/Exception; {:try_start .. :try_end} :continue
            :continue
            nop
        """
    )
}
```

#### 🔤 `classDefByStrings(String)`

Returns every class that contains a string, as an exact match by default. Pass a `StringComparisonType`
to match differently. `classDefForEach` iterates over all classes of the app and its extensions.

```kt
execute {
    val classes = classDefByStrings("settings_", StringComparisonType.STARTS_WITH)
}
```

#### 🆔 `resourceId(ResourceType, String)` and `hasResourceId(ResourceType, String)`

Resource ids differ per app build. `resourceId` returns the id of a resource of the APK being patched,
and throws a `PatchException` if there is none. `hasResourceId` checks that the resource exists.
To match an id in a fingerprint, use `resourceLiteral` instead, see [Fingerprinting](2_2_1_fingerprinting.md).

```kt
execute {
    val id = resourceId(ResourceType.STRING, "app_name")
}
```

#### ✅ `validate`

`validate` is true when patching with extra validation checks, such as with the `--validate` parameter of
Morphe Desktop CLI. The patcher then requires every fingerprint to match a single method, and logs slow
fingerprints and patches. It also compares the `minSdk` of the `AppTarget` of the version being patched with
the `minSdkVersion` of the APK: a `minSdk` that is too low, or missing when the APK needs more than API level 26,
is logged as an error, and one that is higher than needed is logged as a warning. Keeping the original v2
signature with `retainOriginalV2Signature()` raises the needed `minSdk` to 28.

Patches can use it for their own optional checks that are useful while developing patches, but are not
required to patch the app and do not need to run every time for the end user. For example:

- Verify that app resources used by extension code exist in the target app.
- Verify that certain features are or are not present in the target app.
- Other optional checks that are slow or only useful for development.

#### 🩺 `--verify-with-sdk`

Patching can succeed and still write code that Android rejects, and the app then crashes when it uses the
patched class. The `--verify-with-sdk` parameter of Morphe Desktop CLI checks the patched app for this. It needs
an Android SDK, which is found with `ANDROID_HOME` or given as `--verify-with-sdk=/path/to/sdk`.

The patched DEX files are checked with:

- `dexdump` and `d8` of the SDK build tools.
- A check of the class hierarchy, such as a superclass that does not exist, or a class that is in two DEX files.
- A check of what each register holds, with the rules Android uses. It finds what causes a `VerifyError`, such as
  an object of the wrong class used for a field or method, a wrong argument type, a register of a `long` used as
  an `int`, or a `move-result-object` after a method that returns nothing.

A problem is reported with the method and instruction that has it, and what the register holds:

```
In Lcom/example/Player;->play(Lcom/example/Video;)V (classes2.dex): iget-object
Lcom/example/Player;->title:Ljava/lang/String; at instruction 1 needs Lcom/example/Player; in v0,
which holds Lcom/example/Video;.
```

Every method is checked, and not only patched ones, as changing a class can break other code that uses it.
Problems that the original app already has are not reported.

Registers are checked against the classes of Android only if the SDK has a platform installed, such as
`platforms/android-36`. The newest installed platform is used. Without one a warning is logged, and only
problems that do not depend on the classes of Android are found.

#### 🔏 `retainOriginalV1Signature()` and `retainOriginalV2Signature()`

Some apps check their own signature without asking Android: they open their APK file and read the
certificate of the original signature from it. The patched APK carries a new signature, so such a check
fails. A patch for such an app keeps the original signature, and users need to do nothing:

- `retainOriginalV1Signature()` keeps the v1 (JAR) signature files, such as `META-INF/CERT.RSA`, for an app
  that reads them, as older apps do.
- `retainOriginalV2Signature()` keeps the v2 block of the APK Signing Block, for an app that reads it, such as
  from native code.

A patch calls the one the app needs, or both:

```kt
execute {
    retainOriginalV1Signature()
    retainOriginalV2Signature()
}
```

Android verifies the new signature and ignores the original one, which no longer matches the patched files.
The patched APK is signed with v2 alone, unless the original v2 block is kept: it then takes the v2 slot, and
the patched APK is signed with v3 instead. Android 9 and later verify v3, but Android 8 verifies only v2, so
such an APK does not install there. Give the patch's `AppTarget`s a `minSdk` of 28 so Morphe does not offer it
on Android 8 devices. Separately, signing logs a warning whenever the APK it signs still declares a minimum
below API level 28, since such a build cannot install on Android 8. The original v2 block is carried by
Morphe's own signer only; signing the patched APK with another tool, or leaving it unsigned, does not keep it.

If the APK being patched has no signature of that version, the function does nothing. For split APKs, the v2
signature of the base APK is kept.

This helps an app that only reads its certificate from the original signature. An app that verifies the
original signature against its files still fails, because the patched files no longer match it.

#### 🧰 Small helpers

- `Instruction.getReference<T>()`: The method, field or type reference of an instruction as `T`, or `null`.
- `MethodReference.getMutableMethod()`: The mutable method a method reference points to,
  making its class mutable. Use this on `getReference<MethodReference>()` of a call instruction.
- `Method.p0Register`: The register number of `p0`.
- `MutableMethod.returnBoxedBooleanEarly(Boolean)`: `returnEarly` for methods returning `java.lang.Boolean`
  or `Object`.
- `Method.findInstructionIndicesReversed(filter)` and `findInstructionIndicesReversedOrThrow(filter)`:
  Every index matching an instruction filter, from last to first.
- `Fingerprint.matchSingle()`: Like `match`, but throws if more than one method matches.
  All fingerprints match as single when patching with Morphe Desktop CLI using `--validate` parameter.
  Use `matchSingle()` for apps with no Compatibility version constrain and the fingerprint may
  not unique match future app releases.
