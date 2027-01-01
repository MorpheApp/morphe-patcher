# 🔀 Patcher changes by version

Patches built for an older Morphe Patcher keep the old behavior, decided by the `Patcher-Version`
attribute of the patch bundle manifest. A warning is logged when an older bundle gets a newer behavior.

## 2.10.0

### 🧭 Find what sets or uses the value of a register

`findRegisterSource()` finds the instruction that sets the value a register has at an index, and `findRegisterUse()`
finds the instruction that uses a value after it is set. They follow the value through branches, loops and moves
to other registers, so they replace searches by index, which can find a different value in the same register.

```kt
// Before. Finds the last field read above the call, which can be a different value.
val titleField = method.instructions
    .take(setTextIndex)
    .last { it.opcode == Opcode.IGET_OBJECT }
    .getReference<FieldReference>()

// After. Finds the field that is passed to the call.
val titleField = method.findRegisterSource(
    setTextIndex,
    method.getInstruction(setTextIndex).registersUsed[1],
    fieldAccess(opcode = Opcode.IGET_OBJECT)
).fieldReference
```

`findAllRegisterSources()` and `findAllRegisterUses()` return every match, such as both branches of an `if`/`else`,
and `findAllParameterUses()` finds what uses a parameter.

See [Advanced APIs](4_apis.md) for details.

### 🏷️ Catch exceptions in smali code

Smali code added with `addInstructions()` and `replaceInstructions()` can use `.catch` and `.catchall`.
Before, they were left out without an error.

```kt
addInstructions(
    0,
    """
        :try_start
        invoke-static { }, $extensionMethod
        :try_end
        .catch Ljava/lang/Exception; {:try_start .. :try_end} :continue
        :continue
        nop
    """
)
```

Code that jumps to an instruction replaced with `replaceInstructions()` now jumps to the instruction that
replaces it, the same as with `replaceInstruction()`. Before, it skipped the new instructions.

See [Advanced APIs](4_apis.md) for details.

### 🩺 `--verify-with-sdk` checks the types of registers

When patching with `--verify-with-sdk`, patched code that Android rejects with a `VerifyError` now fails the
verification, such as a field or method used with an object of the wrong class. Before, this was only noticed
when the patched app crashed.

See [Advanced APIs](4_apis.md) for details.

### 📦 No need to declare smali

Patches projects now get the matching smali version from Morphe Patcher. With version 2.4.0 or newer
of the patches Gradle plugin, remove the `smali` entry from `gradle/libs.versions.toml`.

## 2.9.0

### 🧮 Any register in any instruction

Smali code added with `addInstructions()` and `replaceInstructions()` can use registers above `v15` in
instructions that only have 4-bit register fields, and in method calls. The code is changed to fit:
a larger format such as `const/16`, a range call, or a copy to a free register below `v16`.

Before, such an instruction was left out without an error. This also changes patches built for older
versions: their instructions are fit the same way, or fail with a `PatchException` if they cannot be.

```kt
// Before.
addInstructions(
    index,
    """
        move-object/from16 t0, p1
        invoke-static { v$register, t0 }, $extensionMethod
    """
)

// After.
addInstructions(index, "invoke-static { v$register, p1 }, $extensionMethod")
```

See [Advanced APIs](4_apis.md) for details.

### 🔎 Match classes with `matchAllClasses()`

`matchAllClasses()` returns the mutable class of each method a fingerprint matches, and each class only once.

```kt
// Before.
SessionFingerprint.matchAll().map { it.classDef }.distinctBy { it.type }.forEach { classDef -> }

// After.
SessionFingerprint.matchAllClasses().forEach { classDef -> }
```

See [Fingerprinting](2_2_1_fingerprinting.md) for details.

### 🗑️ Remove classes with `removeClasses()`

`removeClasses()` removes classes from the patched APK, and returns how many were removed.

```kt
removeClasses("Lcom/example/ads/AdActivity;")

removeClasses { it.type.startsWith("Lcom/example/ads/") }
```

References to the classes are not changed, so make sure that no remaining code uses them. Do not use a class
or fingerprint match that was found before its class was removed.

### ✅ `--validate` checks the interfaces added with `addPatchInterface()`

When patching with `--validate`, patching fails if a class does not implement every method of an interface
added with `addPatchInterface()`. Calling such a method from extension code would crash the app.

### 📦 Morphe Patcher is on Maven Central

Morphe Patcher is published to Maven Central as `io.github.morpheapp:morphe-patcher`, so a GitHub token is no longer
needed. New versions are also still published to GitHub Packages as `app.morphe:morphe-patcher`.

**Migrate:** use version 2.3.0 or newer of the patches Gradle plugin, and change the `morphe-patcher` entry
of `gradle/libs.versions.toml`:

```toml
morphe-patcher = { module = "io.github.morpheapp:morphe-patcher", version.ref = "morphe-patcher" }
```

## 2.8.0

### 🏷️ External labels with `addInstructions()`

`addInstructions(Int, String, ExternalLabel...)` replaces `addInstructionsWithLabels()`, which is deprecated.

Labels declared in code added with `addInstructions()` and `replaceInstructions()` now work at any index.

```kt
// Before.
method.addInstructionsWithLabels(index, smali, ExternalLabel("skip", skipIndex))

// After.
method.addInstructions(index, smali, ExternalLabel("skip", skipIndex))
```

### 🧮 Temporary registers in smali code

Smali code added with `addInstructions()` and `replaceInstructions()` can use temporary registers
`t0`, `t1`, ..., which are replaced with free registers. If not enough registers are free, registers
are added to the method without adding instructions, so fingerprint match indexes stay the same.

```kt
// Before.
val registerProvider = getFreeRegisterProvider(insertIndex, 2, p0Register)
val screenRegister = registerProvider.getFreeRegister()
val preferenceRegister = registerProvider.getFreeRegister()

addInstructions(
    insertIndex,
    """
        invoke-virtual { p0 }, $getPreferenceScreen
        move-result-object v$screenRegister
        invoke-static { v$screenRegister }, $createPreference
        move-result-object v$preferenceRegister
        invoke-virtual { v$screenRegister, v$preferenceRegister }, $addPreference
    """
)

// After.
addInstructions(
    insertIndex,
    """
        invoke-virtual { p0 }, $getPreferenceScreen
        move-result-object t0
        invoke-static { t0 }, $createPreference
        move-result-object t1
        invoke-virtual { t0, t1 }, $addPreference
    """
)
```

See [Advanced APIs](4_apis.md) for details.

## 2.7.0

### ➕ Add methods with `addMethod()`

`addMethod()` adds a method with smali code to a class, and returns the added method. It replaces building the
method by hand with `ImmutableMethod`, `toMutable()` and `methods.add()`. The number of registers is found from
the parameters and the smali code. By default the method is public, returns void and has no parameters.

```kt
// Before.
val helperMethod = ImmutableMethod(
    classDef.type,
    "patch_isEnabled",
    listOf(ImmutableMethodParameter("Ljava/lang/String;", null, null)),
    "Z",
    AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(2),
).toMutable().apply {
    addInstructions(0, smali)
}
classDef.methods.add(helperMethod)

// After.
val helperMethod = classDef.addMethod(
    name = "patch_isEnabled",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;"),
    smali = smali
)
```

See [Advanced APIs](4_apis.md) for details.

### ✅ `--validate` checks the `minSdk` of the app target being patched

When patching with `--validate`, the `AppTarget` of the version being patched is compared with the
`minSdkVersion` of the APK. Morphe offers a version only to devices at or above its `minSdk`, and a `minSdk`
copied from another version is easy to miss:

- A `minSdk` lower than the APK needs, or none when the APK needs more than Android 8.0 (API level 26),
  is logged as an error. Devices that cannot install the patched app are offered it.
- A `minSdk` higher than the APK needs is logged as a warning. Devices that can install the patched app are
  not offered it, which is only correct if the patches need the higher level.
- A patch that calls `retainOriginalV2Signature()` raises the needed `minSdk` to 28.

```
SEVERE: AppTarget '20.14.43' of YouTube declares minSdk = 26, but the APK declares minSdkVersion 28,
so it needs minSdk = 28. Devices below API level 28 are offered a version they cannot install.
Declared by 'Hide ads', 'SponsorBlock' and 12 more.
```

Only a target that names the version being patched is checked. Each target is reported once, however
many patches declare it.

## 2.5.0

### ✏️ Replace strings with `replaceStrings()`

`replaceStrings()` replaces the strings of `const-string` instructions in all methods, and finds the strings of all
filters with a single search of the classes. It replaces `matchAllMethodIndicesForEach()` with `replaceInstruction()`
for changing strings, and `replaceStringPatch()` of the patches library.

```kt
// Replace with constants. A filter that is not exact replaces the part of the string it matches.
replaceStrings(
    string("com.google.android.gms") to "app.morphe.android.gms",
    string("content://com.google", StringComparisonType.STARTS_WITH) to "content://app.morphe",
)

// Replace with a function. Returning null keeps the string, and does not make the class mutable.
replaceStrings(string("content://", StringComparisonType.STARTS_WITH)) { method, index, string ->
    if (string.contains("com.google")) string.replace("com.google", "app.morphe") else null
}
```

See [Advanced APIs](4_apis.md) for details.

### 🔏 Keep the original signature

`retainOriginalV1Signature()` and `retainOriginalV2Signature()` keep the original signature of the app in the
patched APK, for apps that read their own signature from the APK file. An APK that keeps the v2 signature
does not install on Android 8, so declare a `minSdk` of 28 for its app targets.

```kt
execute {
    retainOriginalV1Signature()
    retainOriginalV2Signature()
}
```

See [Advanced APIs](4_apis.md) for details.

## 2.4.0

### 🔌 Add extension interface methods with `addPatchInterface()`

`addPatchInterface()` adds an extension interface to an app class, along with a method that implements
one of the interface methods. It replaces building the method by hand with `ImmutableMethod`. The parameters
and the return type come from the interface method, and the number of registers is found from the smali code.

```kt
// Call an existing method.
playerClass.addPatchInterface(PLAYER_INTERFACE, "patch_seekTo", SeekToFingerprint.method)

// Get or set a field.
playerClass.addPatchInterface(PLAYER_INTERFACE, "patch_getController", controllerField)

// Use smali code.
playerClass.addPatchInterface(
    PLAYER_INTERFACE,
    "patch_getVideoTime",
    """
        invoke-virtual { p0 }, $getVideoTimeMethod
        move-result-wide v0
        return-wide v0
    """
)
```

See [Advanced APIs](4_apis.md) for details.

### 🔎 More fingerprint fields can use another fingerprint

`definingClass`, `superclass`, `interfaces`, `returnType` and `parameters` of a fingerprint can be lambdas,
so they can use the match of another fingerprint.

```kt
object ContainerPropertiesFingerprint : Fingerprint(
    returnType = { ContainerPropertiesToStringFingerprint.originalClassDef },
    parameters = listOf("I", "I"),
)
```

See [Fingerprinting](2_2_1_fingerprinting.md) for details.

### 🗄️ Read the OBB files of a bundle

`packageMetadata.obbFiles` has the OBB files of the bundle that is patched, such as an `.xapk`. It is empty
if the bundle has none, or if a plain APK is patched.

```kt
val obbFile = packageMetadata.obbFiles.entries
    .firstOrNull { it.key.endsWith(".obb", ignoreCase = true) }?.value
    ?: throw PatchException("This patch needs the OBB file of the app")
```

See [Advanced APIs](4_apis.md) for details.

## 2.3.0

### 🧩 One patch type without a context

`bytecodePatch`, `resourcePatch` and `rawResourcePatch` are replaced by `patch`, and `BytecodePatchContext` and
`ResourcePatchContext` are replaced by global functions. A patch can now use both bytecode and resources, and the
global functions and fingerprints can be used from anywhere while an APK is being patched.

For example, an instruction filter can now depend on the match of another fingerprint:

```kt
object SearchBoxFingerprint : Fingerprint(
    filters = listOf(
        newInstance(type = { SearchBoxHintFingerprint.originalClassDef }),
    ),
)
```

`methodCall` and `fieldAccess` filters also accept lambdas, and a lambda for a type can return a class. See
[Fingerprinting](2_2_1_fingerprinting.md) for details.

Patch bundles that are already built keep working. Code that uses the old API still compiles, but with a
deprecation warning, and will stop compiling in a future release.

**Migrate:**

```kt
// Before.
val examplePatch = bytecodePatch(name = "Example") {
    execute {
        val superclass = classDefBy(ExampleFingerprint.originalMethod.returnType).superclass!!
        mutableClassDefBy(superclass).methods.forEach { it.accessFlags = it.accessFlags.toPublic() }
    }
}

context(_: BytecodePatchContext)
fun disableExample() = ExampleFingerprint.method.returnEarly()

fun ResourcePatchContext.readStrings() = this["res/values/strings.xml"].readText()

// After.
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile

val examplePatch = patch(name = "Example") {
    execute {
        val superclass = classDefBy(ExampleFingerprint.originalMethod.returnType).superclass!!
        mutableClassDefBy(superclass).methods.forEach { it.accessFlags = it.accessFlags.toPublic() }
    }
}

fun disableExample() = ExampleFingerprint.method.returnEarly()

fun readStrings() = resourceFile("res/values/strings.xml").readText()
```

| Before | After |
|---|---|
| `bytecodePatch`, `resourcePatch`, `rawResourcePatch` | `patch` |
| `BytecodePatch`, `ResourcePatch`, `RawResourcePatch` | `Patch` |
| `Patch<*>` | `Patch` |
| `BytecodePatchBuilder`, `ResourcePatchBuilder`, `RawResourcePatchBuilder` | `PatchDefinition` |
| `BytecodePatchContext.() -> Unit`, `ResourcePatchContext.() -> Unit` | `() -> Unit` |
| `fun BytecodePatchContext.helper()`, `context(_: BytecodePatchContext) fun helper()` | `fun helper()` |
| `get(path)`, `this[path]` | `resourceFile(path)` |
| `delete(name)` | `deleteResource(name)` |

Every other function and property keeps its name, such as `classDefBy`, `document`, `decode` and `validate`,
and is imported from `app.morphe.patcher.patch`. Fingerprints need no import, and work the same in an old patch.

Code that calls a helper of a library that still needs a context can use the deprecated `bytecodeContext` and
`resourceContext` properties until the library is updated:

```kt
with(resourceContext) { libraryHelper() }
```

### 📃 Edit XML files with `resourceXml()`

`resourceXml()` edits an XML file of the APK without decoding it to text, so it is much faster than `document()`.
`readXml()` reads XML that is bundled with the patches, to copy elements from it.

```kt
// Before.
document("res/values/strings.xml").use { document ->
    val strings = document.getElementsByTagName("string")
    (0 until strings.length).map { strings.item(it) as Element }
        .first { it.getAttribute("name") == "app_name" }
        .textContent = "Morphe"
}

// After.
resourceXml("res/values/strings.xml").use { strings ->
    strings.resource("app_name").text = "Morphe"
}
```

See [Advanced APIs](4_apis.md) for details.

### 🗂️ Only what patches use is decoded

A patch does not declare what it uses, so what it uses is decoded when it first needs it. Anything no patch
uses is copied to the patched APK as it is, and using only other files of the APK, such as native libraries,
keeps the manifest and `resources.arsc` as they are. A patch built with the old patch types is decoded as
before.

## 2.1.0

### 🔗 `methodReference` and `fieldReference` of an instruction match

`methodReference` and `fieldReference` return the reference of a matched method call or field access.
Unlike `getMethodCalled()` and `getFieldAccessed()`, they do not look up the method or field, and do not make
its class mutable.

```kt
val calledName = ShowAdsFingerprint.instructionMatches.first().methodReference.name
```

See [Fingerprinting](2_2_1_fingerprinting.md) for details.

### 🏷️ `ExternalLabel` for an index or an instruction match

`ExternalLabel` can be declared with an instruction index or an instruction match, and not only with an
instruction. The index is the index before the new instructions are added.

```kt
ExternalLabel("skip", skipIndex)
ExternalLabel("skip", ShowAdsFingerprint.instructionMatches.last())
```

### ✅ Optional checks with `validate`

`validate` is true when patching with `--validate`. Patches can use it for checks that are only useful
while developing the patches.

```kt
if (validate) {
    checkExtensionResourcesExist()
}
```

See [Advanced APIs](4_apis.md) for details.

### ☕ Patches must be compiled for Java 17 or older

A patch bundle with classes compiled for a newer version than Java 17 fails to load. This includes the
dependencies that are bundled with the patches. Since 2.10.0 the limit is Java 21.

## 2.0.0

### 🗂️ Resources are decoded on request

Only the manifest is decoded up front. Other files are decoded when read with `get()` or `document()`.
Applies only if every bundle is built for 2.0.0 or newer.

**Migrate:** before listing or walking a resource directory, decode what you need:

```kt
// Before: get("res").listFiles { ... }
decode("res/values*/strings.xml").forEach { path -> document(path).use { /* ... */ } }
```

Use `listDecodableFiles()` to see which files exist without decoding them. See [Advanced APIs](4_apis.md).

### 🔎 Fingerprint strings must match exactly

Raw strings in `strings = listOf("foo")` must now equal a string of the method, instead of only being
contained in one. Applies if any bundle is built for 2.0.0 or newer, or has no declared version.

**Migrate:** declare the entire string, or use a string filter with the comparison you need:

```kt
strings = listOf(
    string("player_", StringComparisonType.STARTS_WITH),
    string("state", StringComparisonType.CONTAINS),
)
```

String filters such as `string("foo")` are not affected.

### 🔁 Earlier filters are retried when a later filter cannot match

If a fingerprint filter cannot match, the filter before it is now retried with its next matching instruction,
then the filter before that one, and so on back to the first filter. Before, only the first filter was retried,
and not at all if it used `MatchAfterLast()`. `MatchAfterLast()` and `MatchBeforeFirst()` are now retried too,
instead of only using the last or first match. Applies if any bundle is built for 2.0.0 or newer, or has no declared version.

Retrying only changes what a fingerprint matches if it uses `MatchAfterImmediately()`, `MatchAfterWithin(int)`,
`MatchAfterLast()`, a `MatchBefore` location, a custom location, or `OpcodesFilter.opcodesToFilters()`.
Fingerprints that only use `MatchAfterAnywhere()` and `MatchFirst()` match the same instructions as before.

For example, an `invoke-static` without a `move-result-object` after it no longer stops this fingerprint
from matching a later `invoke-static` that has one, because the `invoke-static` filter is retried:

```kt
filters = listOf(
    literal(2.0),
    opcode(Opcode.INVOKE_STATIC),
    opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
)
```

**Migrate:** fingerprints using the locations above can now match methods they did not match before, and the
first matching method is used, so check they still match the intended method and instruction indexes.
An older bundle is only named in the warning if its bytecode uses one of them.

### ✨ New fingerprint features

- `isStatic` matches only static or only non-static methods, ignoring all other access flags.
- `superclass` and `interfaces` match the class the method is declared in.
- Instruction locations can match before the previous filter, or the last match after it:
  `MatchAfterLast()`, `MatchBeforeAnywhere()`, `MatchBeforeImmediately()`, `MatchBeforeWithin(int)`
  and `MatchBeforeFirst()`.
- `resourceLiteral(type, name)` matches an instruction loading the id of a resource of the APK being patched,
  looked up from its resource table

```kt
filters = listOf(
    resourceLiteral(ResourceType.LAYOUT, "account_compact_link"),
    opcode(Opcode.MOVE_RESULT_OBJECT, InstructionLocation.MatchAfterWithin(5)),
)
```

See [Fingerprinting](2_2_1_fingerprinting.md) for details.

### 📺 Form factor of an app

`Compatibility` has a `formFactor`, for apps that use the same package name for different devices, such as
a phone app and its Wear OS app. The default is `FormFactor.MOBILE`, and null is every form factor.

```kt
val COMPATIBILITY_EXAMPLE_TV = Compatibility(
    name = "Example TV",
    packageName = "com.example",
    formFactor = FormFactor.TV,
    targets = listOf(AppTarget("1.0.0"))
)
```

See [Patch anatomy](2_2_patch_anatomy.md) for details.

### ✅ `--validate` checks fingerprints

When patching with `--validate`, a fingerprint fails if it matches more than one method, and fingerprints that
are slow to match are logged.

## 1.16.0

### ↩️ `returnEarly()` and `returnLate()`

`MutableMethod.returnEarly(value)` makes a method return a constant before any of its code runs.
`returnLate(value)` runs the original code, but makes every return instruction return the value instead.
Both accept primitives, strings and `null`, and `returnEarly()` without a value skips a method that returns void.

```kt
IsPremiumFingerprint.method.returnEarly(true)
ShouldShowAdsFingerprint.method.returnLate(false)
```

### 🧮 Free registers

`Method.findFreeRegister(index, excludedRegisters...)` finds a register that is safe to overwrite at an index,
following every branch from it, and `getFreeRegisterProvider(index, count, excludedRegisters...)` finds several.
If no register is free, `cloneParameters()` and `addFreeRegisters(Int)` add registers to the method instead.

```kt
val freeRegister = method.findFreeRegister(insertIndex, viewRegister)
```

Since 2.8.0, almost all patches can use temporary registers instead. See [Advanced APIs](4_apis.md) for details.
