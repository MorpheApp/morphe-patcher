# 🧩 Anatomy of a Morphe patch

Learn the API to create patches using Morphe Patcher.

## ⛳️ Example patch

The following example patch disables ads in an app.  
In the following sections, each part of the patch will be explained in detail.

```kt

// App compatibility declaration. See Compatibility class.
val COMPATIBILITY_XYZ = Compatibility(
  name = "XYZ App",
  packageName = "app.xyz.mobile",
  // App icon background color
  appIconColor = 0xFF3300,
  // Device form factor of the app. Default is FormFactor.MOBILE.
  formFactor = FormFactor.MOBILE,
  // Specific app targets. Do not include any app targets to indicate 'any' app version.
  targets = listOf(
    AppTarget(
      version = "2.0.0",
    ),
    AppTarget(
      version = "1.0.42",
    )
  )
)

val disableAdsPatch = patch(
    name = "Disable ads",
    description = "Disable ads in the app.",
    default = true
) {
    compatibleWith(COMPATIBILITY_XYZ)

    // Patches can depend on other patches, executing them first.
    dependsOn(disableAdsResourcePatch)

    // Merge precompiled DEX files into the patched app, before the patch is executed.
    extendWith("disable-ads.mpe")

    // Business logic of the patch to disable ads in the app.
    execute {
        // Fingerprint to find the method to patch.
        val showAdsFingerprint = Fingerprint(
            // More about fingerprints on the next page of the documentation.
        )

        // In the method that shows ads,
        // call DisableAdsPatch.shouldDisableAds() from the extension (precompiled DEX file)
        // to enable or disable ads.
        showAdsFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, LDisableAdsPatch;->shouldDisableAds()Z
                move-result v0
                return v0
            """
        )
    }
}
```

> [!TIP]
> If a method only needs to always return a constant value, `returnEarly()` and `returnLate()`
> do it without writing smali:
>
> ```kt
> // Skip the method and always return false.
> showAdsFingerprint.method.returnEarly(false)
> ```
>
> See the `returnEarly()` and `returnLate()` section of [Advanced APIs](4_apis.md) for details.

> [!TIP]
> To see real-world examples of patches,
> check out the repository for [Morphe Patches](https://github.com/MorpheApp/morphe-patches).

## 🧩 Patch API

### ⚙️ Patch options

Patches can have options to get and set before a patch is executed.
Options are useful for making patches configurable.
After loading the patches using `PatchLoader`, options can be set for a patch.
Multiple types are already built into Morphe Patcher and are supported by any application that uses Morphe Patcher.

To define an option, use the available `option` functions:

```kt
val patch = patch(name = "Patch", default = true) {
    // Add an inbuilt option and delegate it to a property.
    val value by stringOption(name = "Inbuilt option")

    // Add an option with a custom type and delegate it to a property.
    val string by option<String>(name = "String option")

    execute {
        println(value)
        println(string)
    }
}
```

Options of a patch can be set after loading the patches with `PatchLoader` by obtaining the instance for the patch:

```kt
loadPatchesFromJar(setOf(File("morphe-patches.mpp"))).apply {
    // Options are set by name, and the type is checked at runtime.
    first { it.name == "Patch" }.options["Inbuilt option"] = "Value"
}
```

The type of an option can be obtained from the `type` property of the option:

```kt
option.type // The KType of the option. Captures the full type information of the option.
```

Options can be declared outside a patch and added to a patch manually:

```kt
val option = stringOption(name = "Option")

patch(name = "Patch") {
    val value by option()
}
```

This is useful when the same option is referenced in multiple patches.

### 🧩 Extensions

An extension is a precompiled DEX file merged into the patched app before a patch is executed.
While patches are compile-time constructs, extensions are runtime constructs
that extend the patched app with additional classes.

Assume you want to add a complex feature to an app that would need multiple classes and methods:

```java
public class ComplexPatch {
    public static void doSomething() {
        // ...
    }
}
```

After compiling the above code as a DEX file, you can add the DEX file as a resource in the patches file
and use it in a patch:

```kt
val complexPatch = patch(name = "Complex patch", default = true) {
    extendWith("complex-patch.mpe")

    execute {
        fingerprint.method.addInstructions(0, "invoke-static { }, LComplexPatch;->doSomething()V")
    }
}
```

Morphe Patcher merges the classes from the extension into the app before executing the patch.
When the patch is executed, it can reference the classes and methods from the extension.

If the app already has a class of the extension, such as one of a library both include, the class of the app is kept
and the class of the extension is left out. It is only made public if the class of the extension is.
Extension code that uses methods or fields the class of the app does not have fails when it is run.
Relocate the library in the extension to a different package, or add what is missing with a patch.

#### Adding a variable number of extensions

Sometimes the extensions to merge are not known when the patch is defined — for example, when they
are derived by a patch that this patch depends on. Because `extendWith` is evaluated
when the patch is built, looping over a not-yet-populated list has no effect.

Use `extendWithAll` to register a provider that is evaluated at patch time instead. Because a patch's
dependencies are executed first, the provider sees whatever the dependency produced:

```kt
// Shared between the dependency and the patch.
internal val derivedExtensions = mutableListOf<Supplier<InputStream>>()

val prepareExtensionsPatch = patch {
    execute {
        // Derive a variable number of DEX files and expose them.
        derivedExtensions += Supplier { openDerivedDexStream() }
    }
}

val complexPatch = patch(name = "Complex patch", default = true) {
    dependsOn(prepareExtensionsPatch)

    // Evaluated at patch time, after the dependency has run and populated the list.
    extendWithAll { derivedExtensions }

    execute {
        fingerprint.method.addInstructions(0, "invoke-static { }, LComplexPatch;->doSomething()V")
    }
}
```

> [!NOTE]
>
> The [Morphe Patches template](https://github.com/MorpheApp/morphe-patches-template) repository
> is a template project to create patches and extensions.

> [!TIP]
> To see real-world examples of extensions,
> check out the repository for [Morphe Patches](https://github.com/MorpheApp/morphe-patches).

### ♻️ Finalization

Patches can have a finalization block called after all patches have been executed, in reverse order of patch execution.
The finalization block is called after all patches that depend on the patch have been executed.
This is useful for doing post-processing tasks.
A simple real-world example would be a patch that opens a resource file of the app for writing.
Other patches that depend on this patch can write to the file, and the finalization block can close the file.

```kt
val patch = patch(name = "Patch", default = true) {
    dependsOn(
        patch(name = "Dependency") {
            execute {
                print("1")
            }

            finalize {
                print("4")
            }
        }
    )

    execute {
        print("2")
    }

    finalize {
        print("3")
    }
}
```

Because `Patch` depends on `Dependency`, first `Dependency` is executed, then `Patch`.
Finalization blocks are called in reverse order of patch execution, which means,
first, the finalization block of `Patch`, then the finalization block of `Dependency` is called.
The output after executing the patch above would be `1234`.
The same order is followed for multiple patches depending on the patch.

## 💡 Additional tips

- When using `PatchLoader` to load patches, only patches with a name are loaded.
  Refer to the inline documentation of `PatchLoader` for detailed information.
- Patches can depend on others. Dependencies are executed first.
  The dependent patch will not be executed if a dependency raises an exception while executing.
- A patch can declare compatibility with specific packages and versions,
  but patches can still be executed on any package or version.
  It is recommended that compatibility is specified to present known compatible packages and versions.
  - If `compatibleWith` is not used, the patch is treated as compatible with any package.
  - If a package is specified with no versions, the patch is compatible with any version of the package.
  - If one package name is shared by builds for different devices, such as a phone app and its TV or
    Wear OS app, declare one `Compatibility` per build with its `formFactor`. A patch for both builds
    declares both, or one with `formFactor = null` when the versions are the same.
    `ApkFormFactor.of` reads the form factor of an APK, and `Compatibility.supports` matches it.
    Since every declaration is `FormFactor.MOBILE` by default, the form factor only narrows the patches
    of a package that declares more than one.
- A patch can raise a `PatchException` at any time of execution to indicate that the patch failed to execute.

## ⏭️ What's next

The next page explains the concept of fingerprinting in Morphe Patcher.

Continue: [🔎 Fingerprinting](2_2_1_fingerprinting.md)
