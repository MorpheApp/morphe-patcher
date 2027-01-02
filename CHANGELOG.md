# [2.10.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.2...v2.10.0) (2027-01-02)


### Bug Fixes

* Accept every position of a float slider with a fine step ([4f994da](https://github.com/MorpheApp/morphe-patcher/commit/4f994da0ca9d727db9e0bc53c8fa507f2b1628ff))
* Accept multi-dimensional arrays in smali method and field signatures ([2d3891e](https://github.com/MorpheApp/morphe-patcher/commit/2d3891ed6936af61754b1a1509f888686c51c4d5))
* Add code at the control flow label of a switch or a distant goto ([8ed03f7](https://github.com/MorpheApp/morphe-patcher/commit/8ed03f7edfe7eb2e28dc0998e7d7c993f9c1c0d0))
* Add smali to the compile classpath of projects that use the patcher ([0d520ab](https://github.com/MorpheApp/morphe-patcher/commit/0d520ab83acc3017dbfc22caa15d09c4a879bfcd))
* Add the try blocks of added code ([e25f728](https://github.com/MorpheApp/morphe-patcher/commit/e25f728f6dfc39e936f65a87fd955e0bd3d29d09))
* Clear the matches of fingerprints declared on several threads ([b33f66a](https://github.com/MorpheApp/morphe-patcher/commit/b33f66a8eff3581e58e9d66b55d16e3af755b837))
* Clone methods that have parameter registers above v255 ([6d7eec9](https://github.com/MorpheApp/morphe-patcher/commit/6d7eec9236e3cabe4e0c8ffc3f6bf7b0e5cccc07))
* Compare a string with a type reference as equal if the text is the same ([0abec49](https://github.com/MorpheApp/morphe-patcher/commit/0abec492732e4b02b37a75f6363cf7cb742e2385))
* Compare versions with large numbers and different pre-releases ([2f6d868](https://github.com/MorpheApp/morphe-patcher/commit/2f6d868767be08aca4b979c1d5662208d6c7da00))
* Correct several problems of merging split APKs ([a04aa32](https://github.com/MorpheApp/morphe-patcher/commit/a04aa32721f1b8239153d29afc11628efa08bc2d))
* Correct several problems of XML documents ([eab10fd](https://github.com/MorpheApp/morphe-patcher/commit/eab10fdd2b3cd3bb80a5843869f882a635e184ee))
* Create signing certificates with a valid serial number and any name ([da7edc7](https://github.com/MorpheApp/morphe-patcher/commit/da7edc70944ac459d7ce482f44bafc46095bbb0a))
* Declare the resources and ids of patches as aapt does ([76c0e18](https://github.com/MorpheApp/morphe-patcher/commit/76c0e18ebcc834b8a016815b1cb65d88e1d7f3ae))
* Do not take a module named database for the base of a split archive ([8fb520d](https://github.com/MorpheApp/morphe-patcher/commit/8fb520d601b04385130d41b463c167f6512a209b))
* Do not use up a register if getFreeRegister4Bit fails ([a4300b0](https://github.com/MorpheApp/morphe-patcher/commit/a4300b012b25230406b1d23ebd0938631340ec5d))
* Find inherited members in addPatchInterface ([cb2aaf5](https://github.com/MorpheApp/morphe-patcher/commit/cb2aaf55b376c01f612535fc29589f970317f337))
* Jump to the added code from the cases of an added switch ([ce44121](https://github.com/MorpheApp/morphe-patcher/commit/ce441219c8a23beb5f4abc37ba39b9f8c8047cfc))
* Keep the labels of added code if a payload is aligned differently ([2012dc7](https://github.com/MorpheApp/morphe-patcher/commit/2012dc7c73af857dd30054f469a4bfe9240e59a7))
* Keep the labels of instructions replaced with replaceInstructions ([0f97f81](https://github.com/MorpheApp/morphe-patcher/commit/0f97f81fad82d5d8311a288eb60b40cb7cf060e2))
* Keep the language splits of bundles named after obsolete language codes ([1fc5351](https://github.com/MorpheApp/morphe-patcher/commit/1fc53512baf70dbdbb3c3ef9a01c0921e95fe824))
* Keep the match of the class fingerprint when all methods are matched ([a833910](https://github.com/MorpheApp/morphe-patcher/commit/a833910ddd7d0ca374011b8fdd46f953639c7858))
* Keep the native libraries of the next ABI if a bundle lacks the preferred one ([5142075](https://github.com/MorpheApp/morphe-patcher/commit/51420759b0adf5269cda97203246a4613a821660))
* Leave out deleted resource directories and stripped architectures ([24d4a2e](https://github.com/MorpheApp/morphe-patcher/commit/24d4a2ebaddcc5034ed8c876bfc56788ebe2a07d))
* Log exceptions that were ignored ([9ade4eb](https://github.com/MorpheApp/morphe-patcher/commit/9ade4eb6aee438cb08b4042f16afceb4644b2925))
* Match fingerprint strings no matter the order they are declared in ([d407f61](https://github.com/MorpheApp/morphe-patcher/commit/d407f61d0878a83bdfec53d368debfc3dca093d5))
* Match instance-of with the old instanceOf functions ([02db189](https://github.com/MorpheApp/morphe-patcher/commit/02db189d42df5b9c4df68e42db3878c3d7f562e0))
* Name the type an option expects ([55b12a0](https://github.com/MorpheApp/morphe-patcher/commit/55b12a06ff7bb66461cc13546c90b719e7435e13))
* Read the version of apps that declare none or keep it in the resources ([e2812c6](https://github.com/MorpheApp/morphe-patcher/commit/e2812c6fd23925b602e681e4ae28d8796331b5e5))
* Report classes of a patch bundle that cannot be loaded ([3272a6e](https://github.com/MorpheApp/morphe-patcher/commit/3272a6eae6307ddabaeef4496c9dda22eaf517c3))
* Report errors thrown by a patch as a failure of the patch ([042da9c](https://github.com/MorpheApp/morphe-patcher/commit/042da9c7279e570cd0e4facc538a1e6f96873730))
* Report no bad receivers for calls that are valid ([262f7bd](https://github.com/MorpheApp/morphe-patcher/commit/262f7bd95d95404c5b7a9b131b4c0bd60897116a))
* Return a long or double early from a method with one register ([e51fdc7](https://github.com/MorpheApp/morphe-patcher/commit/e51fdc746a8acf9c150f6b53dfe256a15b4f03e6))
* Return any byte or char value with returnEarly and returnLate ([9c07ad9](https://github.com/MorpheApp/morphe-patcher/commit/9c07ad952abc650287b2293063dd36f12d31f469))
* Return null from matchOrNull if the class fingerprint does not match ([5f9af2e](https://github.com/MorpheApp/morphe-patcher/commit/5f9af2e0146b79e78e784ffe4352c272dc5d86e0))
* Return strings with special characters with returnEarly and returnLate ([cbb489a](https://github.com/MorpheApp/morphe-patcher/commit/cbb489a3f8bffdc58b15fdcb6d7f0461b820d401))
* Say what is wrong with smali code that has a syntax error ([6901bbd](https://github.com/MorpheApp/morphe-patcher/commit/6901bbd82dbf43f2787da337b16154cf495cf985))
* Support invoke-polymorphic and invoke-custom in added code ([cef69f3](https://github.com/MorpheApp/morphe-patcher/commit/cef69f38da4a4fc7a3ca6499ca720670bad30ae8))
* Update ARSCLib and smali dependencies ([2ade418](https://github.com/MorpheApp/morphe-patcher/commit/2ade418b15b4ec346ab4fb6a2eb4c9afbf845f06))
* Update ARSCLib and smali dependencies ([39f3f2f](https://github.com/MorpheApp/morphe-patcher/commit/39f3f2f73509e916709c3eff11d555be6941528a))
* Update smali to write valid DEX files of version 041 and newer ([145c7ed](https://github.com/MorpheApp/morphe-patcher/commit/145c7ed5d348c06854776309dc8b7c1c6327cf22))
* Verify patched apps that declare an Android version older than 7 ([2b80235](https://github.com/MorpheApp/morphe-patcher/commit/2b80235cc123e24b6dccd3808bdb105d488798c4))
* Write every method and field added to a class ([62786bf](https://github.com/MorpheApp/morphe-patcher/commit/62786bf1709956ce488b991f158721839fbe2400))


### Features

* Add `namedDependencies` to list the patches applied with a patch ([a4aee43](https://github.com/MorpheApp/morphe-patcher/commit/a4aee433b4be3f68c6e06890a3a9685f5dd3cee5))
* Check the types of registers when verifying DEX files ([#363](https://github.com/MorpheApp/morphe-patcher/issues/363)) ([c99a081](https://github.com/MorpheApp/morphe-patcher/commit/c99a081410db1bb5b6db88ac074a7a7a2ebdfd22))
* Find what sets or uses the value of a register ([1cd668d](https://github.com/MorpheApp/morphe-patcher/commit/1cd668d65fa9a2398448daf78f50cbb16fbf1a38))


### Performance Improvements

* Add inline smali without the smali parser ([1f3cb26](https://github.com/MorpheApp/morphe-patcher/commit/1f3cb2617826676ad1257a338656cd197aeb05fa))
* Encode the resources in less time ([603880a](https://github.com/MorpheApp/morphe-patcher/commit/603880ab52a3640b668ab780e01d0b75a44194bd))
* Find the live registers of a method seven times faster ([2f62332](https://github.com/MorpheApp/morphe-patcher/commit/2f62332200fb0052ad37fae7b8c43d65cc527029))
* Match fingerprints on all cores and against fewer changed classes ([029ee0a](https://github.com/MorpheApp/morphe-patcher/commit/029ee0abfa6731efabf7494867b5408c3a7fb83a))
* Read the resources in the background ([0b3ee83](https://github.com/MorpheApp/morphe-patcher/commit/0b3ee832985b8a9ab7360566da9188f8f43b93d9))
* Write the APK and the DEX files on all cores ([23cb1b9](https://github.com/MorpheApp/morphe-patcher/commit/23cb1b9f61dbb718115dc3f9c525959641056843))

# [2.10.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.6...v2.10.0-dev.7) (2027-01-01)


### Bug Fixes

* Add smali to the compile classpath of projects that use the patcher ([0d520ab](https://github.com/MorpheApp/morphe-patcher/commit/0d520ab83acc3017dbfc22caa15d09c4a879bfcd))

# [2.10.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.5...v2.10.0-dev.6) (2027-01-01)


### Features

* Find what sets or uses the value of a register ([1cd668d](https://github.com/MorpheApp/morphe-patcher/commit/1cd668d65fa9a2398448daf78f50cbb16fbf1a38))

# [2.10.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.4...v2.10.0-dev.5) (2027-01-01)


### Features

* Check the types of registers when verifying DEX files ([#363](https://github.com/MorpheApp/morphe-patcher/issues/363)) ([c99a081](https://github.com/MorpheApp/morphe-patcher/commit/c99a081410db1bb5b6db88ac074a7a7a2ebdfd22))

# [2.10.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.3...v2.10.0-dev.4) (2026-12-31)


### Bug Fixes

* Update ARSCLib and smali dependencies ([2ade418](https://github.com/MorpheApp/morphe-patcher/commit/2ade418b15b4ec346ab4fb6a2eb4c9afbf845f06))


### Performance Improvements

* Add inline smali without the smali parser ([1f3cb26](https://github.com/MorpheApp/morphe-patcher/commit/1f3cb2617826676ad1257a338656cd197aeb05fa))
* Encode the resources in less time ([603880a](https://github.com/MorpheApp/morphe-patcher/commit/603880ab52a3640b668ab780e01d0b75a44194bd))
* Find the live registers of a method seven times faster ([2f62332](https://github.com/MorpheApp/morphe-patcher/commit/2f62332200fb0052ad37fae7b8c43d65cc527029))
* Match fingerprints on all cores and against fewer changed classes ([029ee0a](https://github.com/MorpheApp/morphe-patcher/commit/029ee0abfa6731efabf7494867b5408c3a7fb83a))
* Read the resources in the background ([0b3ee83](https://github.com/MorpheApp/morphe-patcher/commit/0b3ee832985b8a9ab7360566da9188f8f43b93d9))
* Write the APK and the DEX files on all cores ([23cb1b9](https://github.com/MorpheApp/morphe-patcher/commit/23cb1b9f61dbb718115dc3f9c525959641056843))

# [2.10.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.2...v2.10.0-dev.3) (2026-12-28)


### Bug Fixes

* Update smali to write valid DEX files of version 041 and newer ([145c7ed](https://github.com/MorpheApp/morphe-patcher/commit/145c7ed5d348c06854776309dc8b7c1c6327cf22))

# [2.10.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.10.0-dev.1...v2.10.0-dev.2) (2026-12-28)


### Bug Fixes

* Accept every position of a float slider with a fine step ([4f994da](https://github.com/MorpheApp/morphe-patcher/commit/4f994da0ca9d727db9e0bc53c8fa507f2b1628ff))
* Accept multi-dimensional arrays in smali method and field signatures ([2d3891e](https://github.com/MorpheApp/morphe-patcher/commit/2d3891ed6936af61754b1a1509f888686c51c4d5))
* Clear the matches of fingerprints declared on several threads ([b33f66a](https://github.com/MorpheApp/morphe-patcher/commit/b33f66a8eff3581e58e9d66b55d16e3af755b837))
* Clone methods that have parameter registers above v255 ([6d7eec9](https://github.com/MorpheApp/morphe-patcher/commit/6d7eec9236e3cabe4e0c8ffc3f6bf7b0e5cccc07))
* Compare versions with large numbers and different pre-releases ([2f6d868](https://github.com/MorpheApp/morphe-patcher/commit/2f6d868767be08aca4b979c1d5662208d6c7da00))
* Correct several problems of merging split APKs ([a04aa32](https://github.com/MorpheApp/morphe-patcher/commit/a04aa32721f1b8239153d29afc11628efa08bc2d))
* Correct several problems of XML documents ([eab10fd](https://github.com/MorpheApp/morphe-patcher/commit/eab10fdd2b3cd3bb80a5843869f882a635e184ee))
* Create signing certificates with a valid serial number and any name ([da7edc7](https://github.com/MorpheApp/morphe-patcher/commit/da7edc70944ac459d7ce482f44bafc46095bbb0a))
* Declare the resources and ids of patches as aapt does ([76c0e18](https://github.com/MorpheApp/morphe-patcher/commit/76c0e18ebcc834b8a016815b1cb65d88e1d7f3ae))
* Do not take a module named database for the base of a split archive ([8fb520d](https://github.com/MorpheApp/morphe-patcher/commit/8fb520d601b04385130d41b463c167f6512a209b))
* Find inherited members in addPatchInterface ([cb2aaf5](https://github.com/MorpheApp/morphe-patcher/commit/cb2aaf55b376c01f612535fc29589f970317f337))
* Keep the language splits of bundles named after obsolete language codes ([1fc5351](https://github.com/MorpheApp/morphe-patcher/commit/1fc53512baf70dbdbb3c3ef9a01c0921e95fe824))
* Keep the match of the class fingerprint when all methods are matched ([a833910](https://github.com/MorpheApp/morphe-patcher/commit/a833910ddd7d0ca374011b8fdd46f953639c7858))
* Keep the native libraries of the next ABI if a bundle lacks the preferred one ([5142075](https://github.com/MorpheApp/morphe-patcher/commit/51420759b0adf5269cda97203246a4613a821660))
* Leave out deleted resource directories and stripped architectures ([24d4a2e](https://github.com/MorpheApp/morphe-patcher/commit/24d4a2ebaddcc5034ed8c876bfc56788ebe2a07d))
* Log exceptions that were ignored ([9ade4eb](https://github.com/MorpheApp/morphe-patcher/commit/9ade4eb6aee438cb08b4042f16afceb4644b2925))
* Match fingerprint strings no matter the order they are declared in ([d407f61](https://github.com/MorpheApp/morphe-patcher/commit/d407f61d0878a83bdfec53d368debfc3dca093d5))
* Name the type an option expects ([55b12a0](https://github.com/MorpheApp/morphe-patcher/commit/55b12a06ff7bb66461cc13546c90b719e7435e13))
* Read the version of apps that declare none or keep it in the resources ([e2812c6](https://github.com/MorpheApp/morphe-patcher/commit/e2812c6fd23925b602e681e4ae28d8796331b5e5))
* Report classes of a patch bundle that cannot be loaded ([3272a6e](https://github.com/MorpheApp/morphe-patcher/commit/3272a6eae6307ddabaeef4496c9dda22eaf517c3))
* Report errors thrown by a patch as a failure of the patch ([042da9c](https://github.com/MorpheApp/morphe-patcher/commit/042da9c7279e570cd0e4facc538a1e6f96873730))
* Report no bad receivers for calls that are valid ([262f7bd](https://github.com/MorpheApp/morphe-patcher/commit/262f7bd95d95404c5b7a9b131b4c0bd60897116a))
* Return a long or double early from a method with one register ([e51fdc7](https://github.com/MorpheApp/morphe-patcher/commit/e51fdc746a8acf9c150f6b53dfe256a15b4f03e6))
* Return null from matchOrNull if the class fingerprint does not match ([5f9af2e](https://github.com/MorpheApp/morphe-patcher/commit/5f9af2e0146b79e78e784ffe4352c272dc5d86e0))
* Say what is wrong with smali code that has a syntax error ([6901bbd](https://github.com/MorpheApp/morphe-patcher/commit/6901bbd82dbf43f2787da337b16154cf495cf985))
* Update ARSCLib and smali dependencies ([39f3f2f](https://github.com/MorpheApp/morphe-patcher/commit/39f3f2f73509e916709c3eff11d555be6941528a))
* Verify patched apps that declare an Android version older than 7 ([2b80235](https://github.com/MorpheApp/morphe-patcher/commit/2b80235cc123e24b6dccd3808bdb105d488798c4))
* Write every method and field added to a class ([62786bf](https://github.com/MorpheApp/morphe-patcher/commit/62786bf1709956ce488b991f158721839fbe2400))

# [2.10.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.2...v2.10.0-dev.1) (2026-12-27)


### Bug Fixes

* Add code at the control flow label of a switch or a distant goto ([8ed03f7](https://github.com/MorpheApp/morphe-patcher/commit/8ed03f7edfe7eb2e28dc0998e7d7c993f9c1c0d0))
* Add the try blocks of added code ([e25f728](https://github.com/MorpheApp/morphe-patcher/commit/e25f728f6dfc39e936f65a87fd955e0bd3d29d09))
* Compare a string with a type reference as equal if the text is the same ([0abec49](https://github.com/MorpheApp/morphe-patcher/commit/0abec492732e4b02b37a75f6363cf7cb742e2385))
* Do not use up a register if getFreeRegister4Bit fails ([a4300b0](https://github.com/MorpheApp/morphe-patcher/commit/a4300b012b25230406b1d23ebd0938631340ec5d))
* Jump to the added code from the cases of an added switch ([ce44121](https://github.com/MorpheApp/morphe-patcher/commit/ce441219c8a23beb5f4abc37ba39b9f8c8047cfc))
* Keep the labels of added code if a payload is aligned differently ([2012dc7](https://github.com/MorpheApp/morphe-patcher/commit/2012dc7c73af857dd30054f469a4bfe9240e59a7))
* Keep the labels of instructions replaced with replaceInstructions ([0f97f81](https://github.com/MorpheApp/morphe-patcher/commit/0f97f81fad82d5d8311a288eb60b40cb7cf060e2))
* Match instance-of with the old instanceOf functions ([02db189](https://github.com/MorpheApp/morphe-patcher/commit/02db189d42df5b9c4df68e42db3878c3d7f562e0))
* Return any byte or char value with returnEarly and returnLate ([9c07ad9](https://github.com/MorpheApp/morphe-patcher/commit/9c07ad952abc650287b2293063dd36f12d31f469))
* Return strings with special characters with returnEarly and returnLate ([cbb489a](https://github.com/MorpheApp/morphe-patcher/commit/cbb489a3f8bffdc58b15fdcb6d7f0461b820d401))
* Support invoke-polymorphic and invoke-custom in added code ([cef69f3](https://github.com/MorpheApp/morphe-patcher/commit/cef69f38da4a4fc7a3ca6499ca720670bad30ae8))


### Features

* Add `namedDependencies` to list the patches applied with a patch ([a4aee43](https://github.com/MorpheApp/morphe-patcher/commit/a4aee433b4be3f68c6e06890a3a9685f5dd3cee5))

## [2.9.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1...v2.9.2) (2026-12-27)


### Bug Fixes

* Give new animator, navigation and nine-patch files a resource id ([6279be1](https://github.com/MorpheApp/morphe-patcher/commit/6279be1d6259e2b76aae215b7928cf23f92223ae))
* Keep the aapt macros of drawable variants apart ([#361](https://github.com/MorpheApp/morphe-patcher/issues/361)) ([39b3b4c](https://github.com/MorpheApp/morphe-patcher/commit/39b3b4c859b5f2bcfcd46b126d2acb17b0be9828))
* Rename package references in strings files ([#359](https://github.com/MorpheApp/morphe-patcher/issues/359)) ([626fca0](https://github.com/MorpheApp/morphe-patcher/commit/626fca0b80249e5f6b146089e648006a5c8a8223))

## [2.9.2-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.2-dev.2...v2.9.2-dev.3) (2026-12-24)


### Bug Fixes

* Keep the aapt macros of drawable variants apart ([#361](https://github.com/MorpheApp/morphe-patcher/issues/361)) ([39b3b4c](https://github.com/MorpheApp/morphe-patcher/commit/39b3b4c859b5f2bcfcd46b126d2acb17b0be9828))

## [2.9.2-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.2-dev.1...v2.9.2-dev.2) (2026-12-24)


### Bug Fixes

* Give new animator, navigation and nine-patch files a resource id ([6279be1](https://github.com/MorpheApp/morphe-patcher/commit/6279be1d6259e2b76aae215b7928cf23f92223ae))

## [2.9.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1...v2.9.2-dev.1) (2026-12-23)


### Bug Fixes

* Rename package references in strings files ([#359](https://github.com/MorpheApp/morphe-patcher/issues/359)) ([626fca0](https://github.com/MorpheApp/morphe-patcher/commit/626fca0b80249e5f6b146089e648006a5c8a8223))

## [2.9.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0...v2.9.1) (2026-12-20)


### Bug Fixes

* Cache binary child indexes per parent ([#342](https://github.com/MorpheApp/morphe-patcher/issues/342)) ([50d1f3a](https://github.com/MorpheApp/morphe-patcher/commit/50d1f3a78e95610b494272628d10f72aba7ed0a9))
* Check for superclass cycles with `--validate` ([#337](https://github.com/MorpheApp/morphe-patcher/issues/337)) ([69adbc5](https://github.com/MorpheApp/morphe-patcher/commit/69adbc5f33b5da4b5489bf8c2514fb7e76c8694e))
* Count binary element index without building the children list ([#340](https://github.com/MorpheApp/morphe-patcher/issues/340)) ([8326d29](https://github.com/MorpheApp/morphe-patcher/commit/8326d29e49254ce015ed6155befcbf63cd5e13f2))
* Ignore DEX problems of the original app when verifying with the Android SDK ([d2fab67](https://github.com/MorpheApp/morphe-patcher/commit/d2fab672720bafd6bd67c209ac8d8f3f609b8896))
* Look up loaded values resources by name instead of scanning ([#326](https://github.com/MorpheApp/morphe-patcher/issues/326)) ([1ec0cbd](https://github.com/MorpheApp/morphe-patcher/commit/1ec0cbdad06c5f5dc6e26f85d363c888ca181c01))
* maintain element index instead of rescanning siblings ([#335](https://github.com/MorpheApp/morphe-patcher/issues/335)) ([717f8ce](https://github.com/MorpheApp/morphe-patcher/commit/717f8cea762b8c0464dc262ebf4f7a5479dad4ba))
* reuse whole-method analysis across free register searches ([#329](https://github.com/MorpheApp/morphe-patcher/issues/329)) ([2250089](https://github.com/MorpheApp/morphe-patcher/commit/2250089dc3186cbd54e76ea34df431609afb0022))
* Rewrite APKs with overlapping zip entries before patching ([#194](https://github.com/MorpheApp/morphe-patcher/issues/194)) ([#351](https://github.com/MorpheApp/morphe-patcher/issues/351)) ([758cc28](https://github.com/MorpheApp/morphe-patcher/commit/758cc289b589c46d2aa65ae5a24b1968fed51e71))
* Rewrite data descriptor entries only when the archive changed ([#338](https://github.com/MorpheApp/morphe-patcher/issues/338)) ([a356d22](https://github.com/MorpheApp/morphe-patcher/commit/a356d220ed3846e891209d36d9da0630f6482f70))
* search free registers iteratively instead of recursing ([#333](https://github.com/MorpheApp/morphe-patcher/issues/333)) ([d9b88d1](https://github.com/MorpheApp/morphe-patcher/commit/d9b88d1b979a02f0307a97ba28154f0c0c665cd0))
* Stop revisiting shared patch dependencies when adding patches ([#348](https://github.com/MorpheApp/morphe-patcher/issues/348)) ([5122077](https://github.com/MorpheApp/morphe-patcher/commit/5122077e5485d24e10984080fcb7a29e1667b827))
* Stream data descriptor entries instead of reading them into memory ([f4c5ad4](https://github.com/MorpheApp/morphe-patcher/commit/f4c5ad44b18aed818d0e034be33635d6b1b4d0c5))
* Stream patch bundle entries and cap the class index read ([#344](https://github.com/MorpheApp/morphe-patcher/issues/344)) ([fc32ade](https://github.com/MorpheApp/morphe-patcher/commit/fc32ade687873944866aa9bb8fd90f4407d9a61e))
* Stream SDK tool output instead of holding it whole ([#346](https://github.com/MorpheApp/morphe-patcher/issues/346)) ([bbdea99](https://github.com/MorpheApp/morphe-patcher/commit/bbdea996c07f10e6e6703b8565acccb043cffbca))
* Update ARSCLib to read APKs in parallel safely ([ed4cd67](https://github.com/MorpheApp/morphe-patcher/commit/ed4cd670a0c7a9cc2733752cb88c93ec78240801))
* Use the local registers at index 0 without a search ([cac1879](https://github.com/MorpheApp/morphe-patcher/commit/cac18791762e9885bf89d8f43733ee3e01c20b17))
* Warn about missing methods and fields when verifying with the Android SDK ([9398bf2](https://github.com/MorpheApp/morphe-patcher/commit/9398bf2663ab0ef3b9cd2f95c6b8e69ae0c4e237))

## [2.9.1-dev.13](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.12...v2.9.1-dev.13) (2026-12-18)


### Bug Fixes

* Rewrite APKs with overlapping zip entries before patching ([#194](https://github.com/MorpheApp/morphe-patcher/issues/194)) ([#351](https://github.com/MorpheApp/morphe-patcher/issues/351)) ([758cc28](https://github.com/MorpheApp/morphe-patcher/commit/758cc289b589c46d2aa65ae5a24b1968fed51e71))

## [2.9.1-dev.12](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.11...v2.9.1-dev.12) (2026-12-15)


### Bug Fixes

* Ignore DEX problems of the original app when verifying with the Android SDK ([d2fab67](https://github.com/MorpheApp/morphe-patcher/commit/d2fab672720bafd6bd67c209ac8d8f3f609b8896))
* Warn about missing methods and fields when verifying with the Android SDK ([9398bf2](https://github.com/MorpheApp/morphe-patcher/commit/9398bf2663ab0ef3b9cd2f95c6b8e69ae0c4e237))

## [2.9.1-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.10...v2.9.1-dev.11) (2026-12-15)


### Bug Fixes

* Stop revisiting shared patch dependencies when adding patches ([#348](https://github.com/MorpheApp/morphe-patcher/issues/348)) ([5122077](https://github.com/MorpheApp/morphe-patcher/commit/5122077e5485d24e10984080fcb7a29e1667b827))
* Stream patch bundle entries and cap the class index read ([#344](https://github.com/MorpheApp/morphe-patcher/issues/344)) ([fc32ade](https://github.com/MorpheApp/morphe-patcher/commit/fc32ade687873944866aa9bb8fd90f4407d9a61e))
* Stream SDK tool output instead of holding it whole ([#346](https://github.com/MorpheApp/morphe-patcher/issues/346)) ([bbdea99](https://github.com/MorpheApp/morphe-patcher/commit/bbdea996c07f10e6e6703b8565acccb043cffbca))

## [2.9.1-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.9...v2.9.1-dev.10) (2026-12-14)


### Bug Fixes

* Update ARSCLib to read APKs in parallel safely ([ed4cd67](https://github.com/MorpheApp/morphe-patcher/commit/ed4cd670a0c7a9cc2733752cb88c93ec78240801))

## [2.9.1-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.8...v2.9.1-dev.9) (2026-12-14)


### Bug Fixes

* Use the local registers at index 0 without a search ([cac1879](https://github.com/MorpheApp/morphe-patcher/commit/cac18791762e9885bf89d8f43733ee3e01c20b17))

## [2.9.1-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.7...v2.9.1-dev.8) (2026-12-13)


### Bug Fixes

* Cache binary child indexes per parent ([#342](https://github.com/MorpheApp/morphe-patcher/issues/342)) ([50d1f3a](https://github.com/MorpheApp/morphe-patcher/commit/50d1f3a78e95610b494272628d10f72aba7ed0a9))

## [2.9.1-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.6...v2.9.1-dev.7) (2026-12-13)


### Bug Fixes

* Check for superclass cycles with `--validate` ([#337](https://github.com/MorpheApp/morphe-patcher/issues/337)) ([69adbc5](https://github.com/MorpheApp/morphe-patcher/commit/69adbc5f33b5da4b5489bf8c2514fb7e76c8694e))
* Count binary element index without building the children list ([#340](https://github.com/MorpheApp/morphe-patcher/issues/340)) ([8326d29](https://github.com/MorpheApp/morphe-patcher/commit/8326d29e49254ce015ed6155befcbf63cd5e13f2))

## [2.9.1-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.5...v2.9.1-dev.6) (2026-12-13)


### Bug Fixes

* Rewrite data descriptor entries only when the archive changed ([#338](https://github.com/MorpheApp/morphe-patcher/issues/338)) ([a356d22](https://github.com/MorpheApp/morphe-patcher/commit/a356d220ed3846e891209d36d9da0630f6482f70))

## [2.9.1-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.4...v2.9.1-dev.5) (2026-12-13)


### Bug Fixes

* maintain element index instead of rescanning siblings ([#335](https://github.com/MorpheApp/morphe-patcher/issues/335)) ([717f8ce](https://github.com/MorpheApp/morphe-patcher/commit/717f8cea762b8c0464dc262ebf4f7a5479dad4ba))

## [2.9.1-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.3...v2.9.1-dev.4) (2026-12-13)


### Bug Fixes

* search free registers iteratively instead of recursing ([#333](https://github.com/MorpheApp/morphe-patcher/issues/333)) ([d9b88d1](https://github.com/MorpheApp/morphe-patcher/commit/d9b88d1b979a02f0307a97ba28154f0c0c665cd0))

## [2.9.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.2...v2.9.1-dev.3) (2026-12-13)


### Bug Fixes

* Stream data descriptor entries instead of reading them into memory ([f4c5ad4](https://github.com/MorpheApp/morphe-patcher/commit/f4c5ad44b18aed818d0e034be33635d6b1b4d0c5))

## [2.9.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.1-dev.1...v2.9.1-dev.2) (2026-12-13)


### Bug Fixes

* reuse whole-method analysis across free register searches ([#329](https://github.com/MorpheApp/morphe-patcher/issues/329)) ([2250089](https://github.com/MorpheApp/morphe-patcher/commit/2250089dc3186cbd54e76ea34df431609afb0022))

## [2.9.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0...v2.9.1-dev.1) (2026-12-13)


### Bug Fixes

* Look up loaded values resources by name instead of scanning ([#326](https://github.com/MorpheApp/morphe-patcher/issues/326)) ([1ec0cbd](https://github.com/MorpheApp/morphe-patcher/commit/1ec0cbdad06c5f5dc6e26f85d363c888ca181c01))

# [2.9.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.8.2...v2.9.0) (2026-12-11)


### Bug Fixes

* Allow any `CharSequence` for Fingerprint `parameters` ([834e28e](https://github.com/MorpheApp/morphe-patcher/commit/834e28ea1d68576736bba4a7c970ddb94b3ea95f))
* Escape array and plural strings, and fail raw resource patches that change the manifest ([#318](https://github.com/MorpheApp/morphe-patcher/issues/318)) ([49ca0a8](https://github.com/MorpheApp/morphe-patcher/commit/49ca0a8e9317d125983b250e802d93644140a423))
* Fail if added registers split explicit registers of code with temporary registers ([7981168](https://github.com/MorpheApp/morphe-patcher/commit/7981168cb82e01a427c80d5874672c6f4da1e2e0))
* Keep payloads when adding registers changes the size of instructions ([04d2c9c](https://github.com/MorpheApp/morphe-patcher/commit/04d2c9c55f53b9addd11fab2720fa4d96baf8d25))
* Leave the method unchanged if adding or replacing instructions with temporary registers fails ([c134054](https://github.com/MorpheApp/morphe-patcher/commit/c1340543e563cd939c85d6f0b6f11f6883bad2a6))
* Store native libraries a patch adds uncompressed when the app does not extract them ([da32e9a](https://github.com/MorpheApp/morphe-patcher/commit/da32e9a0acbf8f5078210583467ecaa1375c34b8))


### Features

* Add `Fingerprint.matchAllClasses()` to get the classes of all matched methods ([96a6897](https://github.com/MorpheApp/morphe-patcher/commit/96a6897b4af523571b6867c690d54e35caba1d56))
* Add `removeClasses()` functionality ([#313](https://github.com/MorpheApp/morphe-patcher/issues/313)) ([0959572](https://github.com/MorpheApp/morphe-patcher/commit/09595723a1f2da8a6ecdb9f0328708897aac6a60))
* Allow using any register with `addInstructions()` ([#322](https://github.com/MorpheApp/morphe-patcher/issues/322)) ([56bc5ad](https://github.com/MorpheApp/morphe-patcher/commit/56bc5ad846c6c1c0637e209d74e28240e1b291ec))
* Fail validation if a class does not implement every method of an interface added with `addPatchInterface()` ([cfb7085](https://github.com/MorpheApp/morphe-patcher/commit/cfb7085955d2d46649725410e42bec10155b001f))
* Load only the classes a patch bundle's index names ([2f2847d](https://github.com/MorpheApp/morphe-patcher/commit/2f2847d531fe994be46ff7b6504ba0af34ba00d4))
* Publish to Maven Central as io.github.morpheapp:morphe-patcher ([1e0dee7](https://github.com/MorpheApp/morphe-patcher/commit/1e0dee7ee197dc937f51651c67f76593aa20b366))
* Repack original DEX files containing deleted classes ([#321](https://github.com/MorpheApp/morphe-patcher/issues/321)) ([4799b14](https://github.com/MorpheApp/morphe-patcher/commit/4799b14a1715fa9fc43bed7c0ac005a84157a2d2))

# [2.9.0-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.10...v2.9.0-dev.11) (2026-12-10)


### Features

* Repack original DEX files containing deleted classes ([#321](https://github.com/MorpheApp/morphe-patcher/issues/321)) ([4799b14](https://github.com/MorpheApp/morphe-patcher/commit/4799b14a1715fa9fc43bed7c0ac005a84157a2d2))

# [2.9.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.9...v2.9.0-dev.10) (2026-12-10)


### Features

* Allow using any register with `addInstructions()` ([#322](https://github.com/MorpheApp/morphe-patcher/issues/322)) ([56bc5ad](https://github.com/MorpheApp/morphe-patcher/commit/56bc5ad846c6c1c0637e209d74e28240e1b291ec))

# [2.9.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.8...v2.9.0-dev.9) (2026-12-09)


### Features

* Publish to Maven Central as io.github.morpheapp:morphe-patcher ([1e0dee7](https://github.com/MorpheApp/morphe-patcher/commit/1e0dee7ee197dc937f51651c67f76593aa20b366))

# [2.9.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.7...v2.9.0-dev.8) (2026-12-08)


### Bug Fixes

* Allow any `CharSequence` for Fingerprint `parameters` ([834e28e](https://github.com/MorpheApp/morphe-patcher/commit/834e28ea1d68576736bba4a7c970ddb94b3ea95f))

# [2.9.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.6...v2.9.0-dev.7) (2026-12-06)


### Features

* Add `Fingerprint.matchAllClasses()` to get the classes of all matched methods ([96a6897](https://github.com/MorpheApp/morphe-patcher/commit/96a6897b4af523571b6867c690d54e35caba1d56))

# [2.9.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.5...v2.9.0-dev.6) (2026-12-05)


### Features

* Fail validation if a class does not implement every method of an interface added with `addPatchInterface()` ([cfb7085](https://github.com/MorpheApp/morphe-patcher/commit/cfb7085955d2d46649725410e42bec10155b001f))

# [2.9.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.4...v2.9.0-dev.5) (2026-12-05)


### Bug Fixes

* Escape array and plural strings, and fail raw resource patches that change the manifest ([#318](https://github.com/MorpheApp/morphe-patcher/issues/318)) ([49ca0a8](https://github.com/MorpheApp/morphe-patcher/commit/49ca0a8e9317d125983b250e802d93644140a423))

# [2.9.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.3...v2.9.0-dev.4) (2026-12-05)


### Bug Fixes

* Fail if added registers split explicit registers of code with temporary registers ([7981168](https://github.com/MorpheApp/morphe-patcher/commit/7981168cb82e01a427c80d5874672c6f4da1e2e0))
* Keep payloads when adding registers changes the size of instructions ([04d2c9c](https://github.com/MorpheApp/morphe-patcher/commit/04d2c9c55f53b9addd11fab2720fa4d96baf8d25))
* Leave the method unchanged if adding or replacing instructions with temporary registers fails ([c134054](https://github.com/MorpheApp/morphe-patcher/commit/c1340543e563cd939c85d6f0b6f11f6883bad2a6))

# [2.9.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.2...v2.9.0-dev.3) (2026-12-05)


### Bug Fixes

* Store native libraries a patch adds uncompressed when the app does not extract them ([da32e9a](https://github.com/MorpheApp/morphe-patcher/commit/da32e9a0acbf8f5078210583467ecaa1375c34b8))

# [2.9.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.9.0-dev.1...v2.9.0-dev.2) (2026-12-05)


### Features

* Load only the classes a patch bundle's index names ([2f2847d](https://github.com/MorpheApp/morphe-patcher/commit/2f2847d531fe994be46ff7b6504ba0af34ba00d4))

# [2.9.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.8.2...v2.9.0-dev.1) (2026-12-03)


### Features

* Add `removeClasses()` functionality ([#313](https://github.com/MorpheApp/morphe-patcher/issues/313)) ([0959572](https://github.com/MorpheApp/morphe-patcher/commit/09595723a1f2da8a6ecdb9f0328708897aac6a60))

## [2.8.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.8.1...v2.8.2) (2026-12-03)


### Bug Fixes

* Update smali dependency ([05e0f8f](https://github.com/MorpheApp/morphe-patcher/commit/05e0f8f57d7165014492324c6e75a59b5028609a))

## [2.8.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.8.0...v2.8.1) (2026-12-02)


### Bug Fixes

* Support a label after the last instruction in `addInstructions()` and `replaceInstructions()` ([734cdb8](https://github.com/MorpheApp/morphe-patcher/commit/734cdb8419bfdd019a68c9e19ac779fd44898fcf)), closes [#311](https://github.com/MorpheApp/morphe-patcher/issues/311)

## [2.8.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.8.0...v2.8.1-dev.1) (2026-12-02)


### Bug Fixes

* Support a label after the last instruction in `addInstructions()` and `replaceInstructions()` ([734cdb8](https://github.com/MorpheApp/morphe-patcher/commit/734cdb8419bfdd019a68c9e19ac779fd44898fcf)), closes [#311](https://github.com/MorpheApp/morphe-patcher/issues/311)

# [2.8.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0...v2.8.0) (2026-12-02)


### Bug Fixes

* Support external labels in `addInstructions()` and deprecate `addInstructionsWithLabels()` ([#308](https://github.com/MorpheApp/morphe-patcher/issues/308)) ([9d88cd7](https://github.com/MorpheApp/morphe-patcher/commit/9d88cd7dd40452ced45dc0db4ba9f9388f7552c6))


### Features

* Declare and use temporary registers without finding them ([#307](https://github.com/MorpheApp/morphe-patcher/issues/307)) ([c745d6b](https://github.com/MorpheApp/morphe-patcher/commit/c745d6bc22713bff4a2996b790d0f32aba50640f))

# [2.8.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.1-dev.1...v2.8.0-dev.1) (2026-12-01)


### Features

* Declare and use temporary registers without finding them ([#307](https://github.com/MorpheApp/morphe-patcher/issues/307)) ([c745d6b](https://github.com/MorpheApp/morphe-patcher/commit/c745d6bc22713bff4a2996b790d0f32aba50640f))

## [2.7.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0...v2.7.1-dev.1) (2026-12-01)


### Bug Fixes

* Support external labels in `addInstructions()` and deprecate `addInstructionsWithLabels()` ([#308](https://github.com/MorpheApp/morphe-patcher/issues/308)) ([9d88cd7](https://github.com/MorpheApp/morphe-patcher/commit/9d88cd7dd40452ced45dc0db4ba9f9388f7552c6))

# [2.7.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.6.0...v2.7.0) (2026-11-30)


### Bug Fixes

* Keep split modules from being extracted outside the work directory ([4240521](https://github.com/MorpheApp/morphe-patcher/commit/4240521a412901647c18ae9af8122d998a84006d))
* Reject baseline profiles with impossible sizes instead of failing to allocate ([98ff4d4](https://github.com/MorpheApp/morphe-patcher/commit/98ff4d4611b8f2c7e0963a8728065b54e5a8c568))
* Remove BytecodeMode ([4679489](https://github.com/MorpheApp/morphe-patcher/commit/46794897eb3d25a473cd1d0cd2a711bcaa380dd9))
* Verify DEX files at the method limit with d8 for Android 8.0 ([80471d8](https://github.com/MorpheApp/morphe-patcher/commit/80471d867c8fc3a5ded6b22ce22331cd2fa8fc78))


### Features

* Add `MutableClass.addMethod()` to add a method from smali code ([75eefb0](https://github.com/MorpheApp/morphe-patcher/commit/75eefb08c8edacb00a9f63be759d6f25a3799b23))
* Expose the patcher version and refuse patch bundles cut short ([6f0ea87](https://github.com/MorpheApp/morphe-patcher/commit/6f0ea87589b920512442c989d081af9c4c863a43))
* Map an Android ABI name to the architecture app targets declare ([9c348c5](https://github.com/MorpheApp/morphe-patcher/commit/9c348c5e422d713cbab428ba51c7de76321dc975))
* Read the form factor an APK is built for ([#304](https://github.com/MorpheApp/morphe-patcher/issues/304)) ([0f0e60a](https://github.com/MorpheApp/morphe-patcher/commit/0f0e60a0f485070faf47a823244e6b4eddaceb55))
* Read what an app declares in its manifest straight from the APK ([cf57fc7](https://github.com/MorpheApp/morphe-patcher/commit/cf57fc760b9a802bd5eb3eafff4ff146bd83eddc))
* Share bundle merging, split selection and compatibility checks with the apps ([d403dc9](https://github.com/MorpheApp/morphe-patcher/commit/d403dc968a82d4684776869bd40100f5171b0a9e))
* Share one version comparison with the apps ([806cae6](https://github.com/MorpheApp/morphe-patcher/commit/806cae64f51d9e74473654d2262d053b49a3a814))
* Share split archive, ABI and merge handling with the apps ([472a19b](https://github.com/MorpheApp/morphe-patcher/commit/472a19b7825beb0f1582c5775064f1f04b561d62))
* Validate the minSdk of the app target being patched ([00f3e17](https://github.com/MorpheApp/morphe-patcher/commit/00f3e170f5571abd4d52b5ab2207781608345931))


### Performance Improvements

* Compare arrays of primitive types as equal so fingerprints can use the type indexes ([438c828](https://github.com/MorpheApp/morphe-patcher/commit/438c8288e08668d49ed3f5f944849d0718c432bf))
* Compress the other files patches change on all cores ([1ab5f7d](https://github.com/MorpheApp/morphe-patcher/commit/1ab5f7dfce81777c74e987808cd8e3fbf2a282fb))
* Do not build the class descriptors of every DEX file to carry a profile over ([54de783](https://github.com/MorpheApp/morphe-patcher/commit/54de7835b1b214528b6331a713eb11c5af357d8d))
* Limit the candidate classes with the declared method if the instruction values are common ([440aa26](https://github.com/MorpheApp/morphe-patcher/commit/440aa262faeb72cd0c5d7fa1d15342b8ee42b8cf))
* Size the compression buffers of a file to the file ([2c4233c](https://github.com/MorpheApp/morphe-patcher/commit/2c4233c010e4b9e530ef04f65098d7bc3928c31a))
* Speed up writing the patched APK ([#301](https://github.com/MorpheApp/morphe-patcher/issues/301)) ([f831fff](https://github.com/MorpheApp/morphe-patcher/commit/f831fff5a9e17fb282f7600caaf79062170219c5))
* Stop shipping kotlin-reflect and kotlinx-serialization ([64c6c29](https://github.com/MorpheApp/morphe-patcher/commit/64c6c29c8bc71fc65740dbfe53e027bac172b51f))

# [2.7.0-dev.14](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.13...v2.7.0-dev.14) (2026-11-30)


### Features

* Add `MutableClass.addMethod()` to add a method from smali code ([75eefb0](https://github.com/MorpheApp/morphe-patcher/commit/75eefb08c8edacb00a9f63be759d6f25a3799b23))

# [2.7.0-dev.13](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.12...v2.7.0-dev.13) (2026-11-29)


### Performance Improvements

* Stop shipping kotlin-reflect and kotlinx-serialization ([64c6c29](https://github.com/MorpheApp/morphe-patcher/commit/64c6c29c8bc71fc65740dbfe53e027bac172b51f))

# [2.7.0-dev.12](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.11...v2.7.0-dev.12) (2026-11-29)


### Features

* Map an Android ABI name to the architecture app targets declare ([9c348c5](https://github.com/MorpheApp/morphe-patcher/commit/9c348c5e422d713cbab428ba51c7de76321dc975))

# [2.7.0-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.10...v2.7.0-dev.11) (2026-11-29)


### Features

* Validate the minSdk of the app target being patched ([00f3e17](https://github.com/MorpheApp/morphe-patcher/commit/00f3e170f5571abd4d52b5ab2207781608345931))

# [2.7.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.9...v2.7.0-dev.10) (2026-11-29)


### Bug Fixes

* Verify DEX files at the method limit with d8 for Android 8.0 ([80471d8](https://github.com/MorpheApp/morphe-patcher/commit/80471d867c8fc3a5ded6b22ce22331cd2fa8fc78))

# [2.7.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.8...v2.7.0-dev.9) (2026-11-28)


### Features

* Share one version comparison with the apps ([806cae6](https://github.com/MorpheApp/morphe-patcher/commit/806cae64f51d9e74473654d2262d053b49a3a814))

# [2.7.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.7...v2.7.0-dev.8) (2026-11-28)


### Features

* Expose the patcher version and refuse patch bundles cut short ([6f0ea87](https://github.com/MorpheApp/morphe-patcher/commit/6f0ea87589b920512442c989d081af9c4c863a43))

# [2.7.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.6...v2.7.0-dev.7) (2026-11-28)


### Features

* Share bundle merging, split selection and compatibility checks with the apps ([d403dc9](https://github.com/MorpheApp/morphe-patcher/commit/d403dc968a82d4684776869bd40100f5171b0a9e))

# [2.7.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.5...v2.7.0-dev.6) (2026-11-28)


### Bug Fixes

* Keep split modules from being extracted outside the work directory ([4240521](https://github.com/MorpheApp/morphe-patcher/commit/4240521a412901647c18ae9af8122d998a84006d))

# [2.7.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.4...v2.7.0-dev.5) (2026-11-28)


### Features

* Share split archive, ABI and merge handling with the apps ([472a19b](https://github.com/MorpheApp/morphe-patcher/commit/472a19b7825beb0f1582c5775064f1f04b561d62))

# [2.7.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.3...v2.7.0-dev.4) (2026-11-28)


### Features

* Read what an app declares in its manifest straight from the APK ([cf57fc7](https://github.com/MorpheApp/morphe-patcher/commit/cf57fc760b9a802bd5eb3eafff4ff146bd83eddc))

# [2.7.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.2...v2.7.0-dev.3) (2026-11-28)


### Bug Fixes

* Remove BytecodeMode ([4679489](https://github.com/MorpheApp/morphe-patcher/commit/46794897eb3d25a473cd1d0cd2a711bcaa380dd9))

# [2.7.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.7.0-dev.1...v2.7.0-dev.2) (2026-11-28)


### Bug Fixes

* Reject baseline profiles with impossible sizes instead of failing to allocate ([98ff4d4](https://github.com/MorpheApp/morphe-patcher/commit/98ff4d4611b8f2c7e0963a8728065b54e5a8c568))


### Performance Improvements

* Do not build the class descriptors of every DEX file to carry a profile over ([54de783](https://github.com/MorpheApp/morphe-patcher/commit/54de7835b1b214528b6331a713eb11c5af357d8d))
* Size the compression buffers of a file to the file ([2c4233c](https://github.com/MorpheApp/morphe-patcher/commit/2c4233c010e4b9e530ef04f65098d7bc3928c31a))

# [2.7.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.6.1-dev.3...v2.7.0-dev.1) (2026-11-28)


### Features

* Read the form factor an APK is built for ([#304](https://github.com/MorpheApp/morphe-patcher/issues/304)) ([0f0e60a](https://github.com/MorpheApp/morphe-patcher/commit/0f0e60a0f485070faf47a823244e6b4eddaceb55))

## [2.6.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.6.1-dev.2...v2.6.1-dev.3) (2026-11-28)


### Performance Improvements

* Compress the other files patches change on all cores ([1ab5f7d](https://github.com/MorpheApp/morphe-patcher/commit/1ab5f7dfce81777c74e987808cd8e3fbf2a282fb))

## [2.6.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.6.1-dev.1...v2.6.1-dev.2) (2026-11-27)


### Performance Improvements

* Compare arrays of primitive types as equal so fingerprints can use the type indexes ([438c828](https://github.com/MorpheApp/morphe-patcher/commit/438c8288e08668d49ed3f5f944849d0718c432bf))
* Limit the candidate classes with the declared method if the instruction values are common ([440aa26](https://github.com/MorpheApp/morphe-patcher/commit/440aa262faeb72cd0c5d7fa1d15342b8ee42b8cf))

## [2.6.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.6.0...v2.6.1-dev.1) (2026-11-27)


### Performance Improvements

* Speed up writing the patched APK ([#301](https://github.com/MorpheApp/morphe-patcher/issues/301)) ([f831fff](https://github.com/MorpheApp/morphe-patcher/commit/f831fff5a9e17fb282f7600caaf79062170219c5))

# [2.6.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0...v2.6.0) (2026-11-26)


### Bug Fixes

* Parse the resource table once on small heaps ([ca35030](https://github.com/MorpheApp/morphe-patcher/commit/ca35030463cf46635ea7120b8295413a0e845249))
* Update ARSCLib dependency ([3d5df0b](https://github.com/MorpheApp/morphe-patcher/commit/3d5df0bfed0f17ae7d536aae600e1f16aff42b9f))


### Features

* Carry the baseline profile over to the patched DEX files ([d56a631](https://github.com/MorpheApp/morphe-patcher/commit/d56a6312f6e3dfbf001c8a1fe378526d9598ea61))
* Remove the FULL bytecode mode ([06a7fbf](https://github.com/MorpheApp/morphe-patcher/commit/06a7fbff007a3ad3a6eb194d76c8022bbb73ddde))


### Performance Improvements

* Index declared methods, and index instructions in the background ([b8e5a3c](https://github.com/MorpheApp/morphe-patcher/commit/b8e5a3c19bf665e20a9b5d7743ad4db6fb1f387d))

# [2.6.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.1-dev.2...v2.6.0-dev.1) (2026-11-25)


### Features

* Carry the baseline profile over to the patched DEX files ([d56a631](https://github.com/MorpheApp/morphe-patcher/commit/d56a6312f6e3dfbf001c8a1fe378526d9598ea61))
* Remove the FULL bytecode mode ([06a7fbf](https://github.com/MorpheApp/morphe-patcher/commit/06a7fbff007a3ad3a6eb194d76c8022bbb73ddde))

## [2.5.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.1-dev.1...v2.5.1-dev.2) (2026-11-25)


### Performance Improvements

* Index declared methods, and index instructions in the background ([b8e5a3c](https://github.com/MorpheApp/morphe-patcher/commit/b8e5a3c19bf665e20a9b5d7743ad4db6fb1f387d))

## [2.5.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0...v2.5.1-dev.1) (2026-11-24)


### Bug Fixes

* Parse the resource table once on small heaps ([ca35030](https://github.com/MorpheApp/morphe-patcher/commit/ca35030463cf46635ea7120b8295413a0e845249))
* Update ARSCLib dependency ([3d5df0b](https://github.com/MorpheApp/morphe-patcher/commit/3d5df0bfed0f17ae7d536aae600e1f16aff42b9f))

# [2.5.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0...v2.5.0) (2026-11-21)


### Features

* Add `replaceStrings()` to replace const-string instructions with a single search ([1f626de](https://github.com/MorpheApp/morphe-patcher/commit/1f626de5d8cc13ac7d268fbae0a6c22864da0c55))
* Add `retainOriginalV1Signature()` function to allow keeping the original v1 signature ([#288](https://github.com/MorpheApp/morphe-patcher/issues/288)) ([850c5cc](https://github.com/MorpheApp/morphe-patcher/commit/850c5cc09386cb0600e4b3a85a9fb30dc747a32b))
* Retain the original signature v2 block ([#293](https://github.com/MorpheApp/morphe-patcher/issues/293)) ([007b77a](https://github.com/MorpheApp/morphe-patcher/commit/007b77a415fca1ca4b474ce42d8cd4c38b4055c5))


### Performance Improvements

* Use the instruction indexes for fingerprints with a defining class prefix ([b63a438](https://github.com/MorpheApp/morphe-patcher/commit/b63a4381805f91a6ab0b02306b8d717341d9e5de))
* Write the methods patches left alone from their own instructions ([#292](https://github.com/MorpheApp/morphe-patcher/issues/292)) ([7b23e2a](https://github.com/MorpheApp/morphe-patcher/commit/7b23e2ad437ca0b6f7ef261555e4a09908f66f0a))

# [2.5.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0-dev.4...v2.5.0-dev.5) (2026-11-21)


### Features

* Retain the original signature v2 block ([#293](https://github.com/MorpheApp/morphe-patcher/issues/293)) ([007b77a](https://github.com/MorpheApp/morphe-patcher/commit/007b77a415fca1ca4b474ce42d8cd4c38b4055c5))

# [2.5.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0-dev.3...v2.5.0-dev.4) (2026-11-18)


### Performance Improvements

* Write the methods patches left alone from their own instructions ([#292](https://github.com/MorpheApp/morphe-patcher/issues/292)) ([7b23e2a](https://github.com/MorpheApp/morphe-patcher/commit/7b23e2ad437ca0b6f7ef261555e4a09908f66f0a))

# [2.5.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0-dev.2...v2.5.0-dev.3) (2026-11-18)


### Features

* Add `replaceStrings()` to replace const-string instructions with a single search ([1f626de](https://github.com/MorpheApp/morphe-patcher/commit/1f626de5d8cc13ac7d268fbae0a6c22864da0c55))

# [2.5.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.5.0-dev.1...v2.5.0-dev.2) (2026-11-17)


### Performance Improvements

* Use the instruction indexes for fingerprints with a defining class prefix ([b63a438](https://github.com/MorpheApp/morphe-patcher/commit/b63a4381805f91a6ab0b02306b8d717341d9e5de))

# [2.5.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0...v2.5.0-dev.1) (2026-11-16)


### Features

* Add `retainOriginalV1Signature()` function to allow keeping the original v1 signature ([#288](https://github.com/MorpheApp/morphe-patcher/issues/288)) ([850c5cc](https://github.com/MorpheApp/morphe-patcher/commit/850c5cc09386cb0600e4b3a85a9fb30dc747a32b))

# [2.4.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.0...v2.4.0) (2026-11-15)


### Bug Fixes

* Allow Fingerprint fields to reference other Fingerprints ([87bdb41](https://github.com/MorpheApp/morphe-patcher/commit/87bdb41788fb044c8056087a1d39a04380cf0307))
* Compress the DEX files unless the app runs them from the APK ([#284](https://github.com/MorpheApp/morphe-patcher/issues/284)) ([d4fa42b](https://github.com/MorpheApp/morphe-patcher/commit/d4fa42bfe5cece23176424621bdf6c502845acd0))
* Internally process resource XML files with ARCSLib ([#279](https://github.com/MorpheApp/morphe-patcher/issues/279)) ([1e27114](https://github.com/MorpheApp/morphe-patcher/commit/1e27114f5f07f80250ec67b33c20ab2ba8a3b012))
* Rename `addPatchInterfaceMethod` to `addPatchInterface` ([bd6e902](https://github.com/MorpheApp/morphe-patcher/commit/bd6e902c38d65358637b5227cf5696c00b235b67))
* Update ARSCLib dependency ([64d572a](https://github.com/MorpheApp/morphe-patcher/commit/64d572a1d08ca4e924ae7c16d8f8a1d24acc16c6))
* Update ARSCLib dependency ([97ca1a0](https://github.com/MorpheApp/morphe-patcher/commit/97ca1a075de5a658c0c40b94d2602c80f8a59fcf))
* Update smali dependency ([487e02d](https://github.com/MorpheApp/morphe-patcher/commit/487e02d83141fa872970bda0c3984def652f0b3c))


### Features

* Add `addPatchInterfaceMethod` to add extension interface methods to a class ([#283](https://github.com/MorpheApp/morphe-patcher/issues/283)) ([6b13459](https://github.com/MorpheApp/morphe-patcher/commit/6b13459cdb4db22dcf4b32f5ffa33703182c3b22))
* Let patches read the OBB of a bundle ([#281](https://github.com/MorpheApp/morphe-patcher/issues/281)) ([67464b0](https://github.com/MorpheApp/morphe-patcher/commit/67464b0438cfc5f613111b05140192601712d5a0))


### Performance Improvements

* Read, strip and compress DEX files in parallel, and keep them in memory ([e694e89](https://github.com/MorpheApp/morphe-patcher/commit/e694e89ac264ba6309e997089f1e701805d97554))
* Sign every APK with v2 alone, in place ([3d4c3f3](https://github.com/MorpheApp/morphe-patcher/commit/3d4c3f37f3728bb22d3d8852287b16112ff517e1))

# [2.4.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.7...v2.4.0-dev.8) (2026-11-15)


### Performance Improvements

* Read, strip and compress DEX files in parallel, and keep them in memory ([e694e89](https://github.com/MorpheApp/morphe-patcher/commit/e694e89ac264ba6309e997089f1e701805d97554))
* Sign every APK with v2 alone, in place ([3d4c3f3](https://github.com/MorpheApp/morphe-patcher/commit/3d4c3f37f3728bb22d3d8852287b16112ff517e1))

# [2.4.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.6...v2.4.0-dev.7) (2026-11-14)


### Bug Fixes

* Compress the DEX files unless the app runs them from the APK ([#284](https://github.com/MorpheApp/morphe-patcher/issues/284)) ([d4fa42b](https://github.com/MorpheApp/morphe-patcher/commit/d4fa42bfe5cece23176424621bdf6c502845acd0))

# [2.4.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.5...v2.4.0-dev.6) (2026-11-14)


### Bug Fixes

* Rename `addPatchInterfaceMethod` to `addPatchInterface` ([bd6e902](https://github.com/MorpheApp/morphe-patcher/commit/bd6e902c38d65358637b5227cf5696c00b235b67))

# [2.4.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.4...v2.4.0-dev.5) (2026-11-14)


### Features

* Add `addPatchInterfaceMethod` to add extension interface methods to a class ([#283](https://github.com/MorpheApp/morphe-patcher/issues/283)) ([6b13459](https://github.com/MorpheApp/morphe-patcher/commit/6b13459cdb4db22dcf4b32f5ffa33703182c3b22))

# [2.4.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.3...v2.4.0-dev.4) (2026-11-13)


### Bug Fixes

* Update ARSCLib dependency ([64d572a](https://github.com/MorpheApp/morphe-patcher/commit/64d572a1d08ca4e924ae7c16d8f8a1d24acc16c6))

# [2.4.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.2...v2.4.0-dev.3) (2026-11-09)


### Bug Fixes

* Update ARSCLib dependency ([97ca1a0](https://github.com/MorpheApp/morphe-patcher/commit/97ca1a075de5a658c0c40b94d2602c80f8a59fcf))

# [2.4.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.4.0-dev.1...v2.4.0-dev.2) (2026-11-09)


### Bug Fixes

* Update smali dependency ([487e02d](https://github.com/MorpheApp/morphe-patcher/commit/487e02d83141fa872970bda0c3984def652f0b3c))

# [2.4.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.1-dev.2...v2.4.0-dev.1) (2026-11-08)


### Features

* Let patches read the OBB of a bundle ([#281](https://github.com/MorpheApp/morphe-patcher/issues/281)) ([67464b0](https://github.com/MorpheApp/morphe-patcher/commit/67464b0438cfc5f613111b05140192601712d5a0))

## [2.3.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.1-dev.1...v2.3.1-dev.2) (2026-11-08)


### Bug Fixes

* Allow Fingerprint fields to reference other Fingerprints ([87bdb41](https://github.com/MorpheApp/morphe-patcher/commit/87bdb41788fb044c8056087a1d39a04380cf0307))

## [2.3.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.0...v2.3.1-dev.1) (2026-11-07)


### Bug Fixes

* Internally process resource XML files with ARCSLib ([#279](https://github.com/MorpheApp/morphe-patcher/issues/279)) ([1e27114](https://github.com/MorpheApp/morphe-patcher/commit/1e27114f5f07f80250ec67b33c20ab2ba8a3b012))

# [2.3.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0...v2.3.0) (2026-11-06)


### Features

* Add patch() and global functions, and deprecate patch types and contexts ([#275](https://github.com/MorpheApp/morphe-patcher/issues/275)) ([e080460](https://github.com/MorpheApp/morphe-patcher/commit/e080460990960454fcad73fe30dbbaf6ef85ce1d))
* Edit XML files using ARSCLib without decoding them ([#277](https://github.com/MorpheApp/morphe-patcher/issues/277)) ([da7543a](https://github.com/MorpheApp/morphe-patcher/commit/da7543a6ddbf028aeb42fa31f9542fb025539586))
* Report progress of the work besides executing patches ([2564834](https://github.com/MorpheApp/morphe-patcher/commit/2564834b0c5d9181c2e209dcfe1589447260dc15))

# [2.3.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.0-dev.2...v2.3.0-dev.3) (2026-11-05)


### Features

* Edit XML files using ARSCLib without decoding them ([#277](https://github.com/MorpheApp/morphe-patcher/issues/277)) ([da7543a](https://github.com/MorpheApp/morphe-patcher/commit/da7543a6ddbf028aeb42fa31f9542fb025539586))

# [2.3.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.3.0-dev.1...v2.3.0-dev.2) (2026-11-05)


### Features

* Report progress of the work besides executing patches ([2564834](https://github.com/MorpheApp/morphe-patcher/commit/2564834b0c5d9181c2e209dcfe1589447260dc15))

# [2.3.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0...v2.3.0-dev.1) (2026-11-05)


### Features

* Add patch() and global functions, and deprecate patch types and contexts ([#275](https://github.com/MorpheApp/morphe-patcher/issues/275)) ([e080460](https://github.com/MorpheApp/morphe-patcher/commit/e080460990960454fcad73fe30dbbaf6ef85ce1d))

# [2.2.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0...v2.2.0) (2026-11-04)


### Bug Fixes

* Change internal logging to default off ([13bf14c](https://github.com/MorpheApp/morphe-patcher/commit/13bf14c3536b25958522d046ae8beef711edf738))
* Show log timings in the unit that suits them ([2913b71](https://github.com/MorpheApp/morphe-patcher/commit/2913b71bbb618bbc97c98510f0d3a1324d0e95be))


### Features

* Name unnamed patches by the class that declares them ([c1b5367](https://github.com/MorpheApp/morphe-patcher/commit/c1b5367dc99e34a011a4438b434060982e63b70c))
* Name unnamed patches by the property that holds them ([f8d156d](https://github.com/MorpheApp/morphe-patcher/commit/f8d156d67f0863d111a126dced6d213cac14305f))
* Report the patch about to run ([75d482d](https://github.com/MorpheApp/morphe-patcher/commit/75d482d0f4a2bd2379963de1c30e4e1b64f8ff54))
* Write keystores as PKCS12 and export them with a password ([21d6b4f](https://github.com/MorpheApp/morphe-patcher/commit/21d6b4ffdced71e44ad274719a82cd77a7f5be62))
* Write PKCS12 keystores that OpenSSL 3 reads ([3e6929a](https://github.com/MorpheApp/morphe-patcher/commit/3e6929ac309dfb307a3a256b87eda06b346c4db3))
* Write the patched APK in one pass and compile resources faster ([#274](https://github.com/MorpheApp/morphe-patcher/issues/274)) ([f283217](https://github.com/MorpheApp/morphe-patcher/commit/f2832173018bc3f53942caeffe43062cffb417c9))

# [2.2.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.7...v2.2.0-dev.8) (2026-11-03)


### Bug Fixes

* Show log timings in the unit that suits them ([2913b71](https://github.com/MorpheApp/morphe-patcher/commit/2913b71bbb618bbc97c98510f0d3a1324d0e95be))

# [2.2.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.6...v2.2.0-dev.7) (2026-11-03)


### Features

* Name unnamed patches by the property that holds them ([f8d156d](https://github.com/MorpheApp/morphe-patcher/commit/f8d156d67f0863d111a126dced6d213cac14305f))

# [2.2.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.5...v2.2.0-dev.6) (2026-11-03)


### Features

* Name unnamed patches by the class that declares them ([c1b5367](https://github.com/MorpheApp/morphe-patcher/commit/c1b5367dc99e34a011a4438b434060982e63b70c))

# [2.2.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.4...v2.2.0-dev.5) (2026-11-03)


### Features

* Report the patch about to run ([75d482d](https://github.com/MorpheApp/morphe-patcher/commit/75d482d0f4a2bd2379963de1c30e4e1b64f8ff54))

# [2.2.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.3...v2.2.0-dev.4) (2026-11-02)


### Bug Fixes

* Change internal logging to default off ([13bf14c](https://github.com/MorpheApp/morphe-patcher/commit/13bf14c3536b25958522d046ae8beef711edf738))

# [2.2.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.2...v2.2.0-dev.3) (2026-11-02)


### Features

* Write the patched APK in one pass and compile resources faster ([#274](https://github.com/MorpheApp/morphe-patcher/issues/274)) ([f283217](https://github.com/MorpheApp/morphe-patcher/commit/f2832173018bc3f53942caeffe43062cffb417c9))

# [2.2.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.2.0-dev.1...v2.2.0-dev.2) (2026-11-01)


### Features

* Write PKCS12 keystores that OpenSSL 3 reads ([3e6929a](https://github.com/MorpheApp/morphe-patcher/commit/3e6929ac309dfb307a3a256b87eda06b346c4db3))

# [2.2.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0...v2.2.0-dev.1) (2026-11-01)


### Features

* Write keystores as PKCS12 and export them with a password ([21d6b4f](https://github.com/MorpheApp/morphe-patcher/commit/21d6b4ffdced71e44ad274719a82cd77a7f5be62))

# [2.1.0](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.1...v2.1.0) (2026-10-30)


### Bug Fixes

* Allow ExternalLabel to target an instruction index or instruction match ([d6a326b](https://github.com/MorpheApp/morphe-patcher/commit/d6a326b6c47aa3467c0d3bf951d3399b51b0e592))
* Index array payloads of element width 0 as dexlib2 reads them ([#271](https://github.com/MorpheApp/morphe-patcher/issues/271)) ([05be160](https://github.com/MorpheApp/morphe-patcher/commit/05be16043b8b0711a765277562103da53b70597a))
* Refuse to load patch bundles with classes compiled for newer than Java 17 as used by Morphe Manager ([099b0dd](https://github.com/MorpheApp/morphe-patcher/commit/099b0dd5d12daa5bc35d9f0078df11b6418acbbd))
* Show a concise stack trace if a patch throw an exception ([20f1d65](https://github.com/MorpheApp/morphe-patcher/commit/20f1d65e31f7b2e0024e00103a563e13fa742675))
* Speed up patches that add many new files to large APKs ([538e85f](https://github.com/MorpheApp/morphe-patcher/commit/538e85fdbce42e977c4207badc34beadd892684a))


### Features

* Add methodReference and fieldReference to InstructionMatch ([9f0458f](https://github.com/MorpheApp/morphe-patcher/commit/9f0458f164a361084eab64eca9f25ae936d833b5))
* Expose validate flag to patches for optional development checks ([0d41596](https://github.com/MorpheApp/morphe-patcher/commit/0d41596a82e72fbbd09dc147b78c2c376866e3b2))
* Sign and verify patch bundles ([8dd3818](https://github.com/MorpheApp/morphe-patcher/commit/8dd381823175665624ef21c6b468821d3fdbe7bb))

# [2.1.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.6...v2.1.0-dev.7) (2026-10-29)


### Bug Fixes

* Index array payloads of element width 0 as dexlib2 reads them ([#271](https://github.com/MorpheApp/morphe-patcher/issues/271)) ([05be160](https://github.com/MorpheApp/morphe-patcher/commit/05be16043b8b0711a765277562103da53b70597a))

# [2.1.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.5...v2.1.0-dev.6) (2026-10-28)


### Bug Fixes

* Speed up patches that add many new files to large APKs ([538e85f](https://github.com/MorpheApp/morphe-patcher/commit/538e85fdbce42e977c4207badc34beadd892684a))

# [2.1.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.4...v2.1.0-dev.5) (2026-10-28)


### Features

* Expose validate flag to patches for optional development checks ([0d41596](https://github.com/MorpheApp/morphe-patcher/commit/0d41596a82e72fbbd09dc147b78c2c376866e3b2))

# [2.1.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.3...v2.1.0-dev.4) (2026-10-27)


### Features

* Add methodReference and fieldReference to InstructionMatch ([9f0458f](https://github.com/MorpheApp/morphe-patcher/commit/9f0458f164a361084eab64eca9f25ae936d833b5))

# [2.1.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.2...v2.1.0-dev.3) (2026-10-27)


### Bug Fixes

* Show a concise stack trace if a patch throw an exception ([20f1d65](https://github.com/MorpheApp/morphe-patcher/commit/20f1d65e31f7b2e0024e00103a563e13fa742675))

# [2.1.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.1.0-dev.1...v2.1.0-dev.2) (2026-10-26)


### Bug Fixes

* Refuse to load patch bundles with classes compiled for newer than Java 17 as used by Morphe Manager ([099b0dd](https://github.com/MorpheApp/morphe-patcher/commit/099b0dd5d12daa5bc35d9f0078df11b6418acbbd))

# [2.1.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.2-dev.1...v2.1.0-dev.1) (2026-10-26)


### Features

* Sign and verify patch bundles ([8dd3818](https://github.com/MorpheApp/morphe-patcher/commit/8dd381823175665624ef21c6b468821d3fdbe7bb))

## [2.0.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.1...v2.0.2-dev.1) (2026-10-25)


### Bug Fixes

* Allow ExternalLabel to target an instruction index or instruction match ([d6a326b](https://github.com/MorpheApp/morphe-patcher/commit/d6a326b6c47aa3467c0d3bf951d3399b51b0e592))

## [2.0.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0...v2.0.1) (2026-10-25)


### Bug Fixes

* Reduce memory footprint and GC churn during patching ([#265](https://github.com/MorpheApp/morphe-patcher/issues/265)) ([0b071b6](https://github.com/MorpheApp/morphe-patcher/commit/0b071b6022e2e32f93a532dfc0015f491b6d28d4))
* Release native memory of APK entries once read ([2fbfeb5](https://github.com/MorpheApp/morphe-patcher/commit/2fbfeb59c58861c58209e6274acbbf2e9204d9c8))

## [2.0.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.1-dev.1...v2.0.1-dev.2) (2026-10-25)


### Bug Fixes

* Release native memory of APK entries once read ([2fbfeb5](https://github.com/MorpheApp/morphe-patcher/commit/2fbfeb59c58861c58209e6274acbbf2e9204d9c8))

## [2.0.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0...v2.0.1-dev.1) (2026-10-25)


### Bug Fixes

* Reduce memory footprint and GC churn during patching ([#265](https://github.com/MorpheApp/morphe-patcher/issues/265)) ([0b071b6](https://github.com/MorpheApp/morphe-patcher/commit/0b071b6022e2e32f93a532dfc0015f491b6d28d4))

# [2.0.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1...v2.0.0) (2026-10-22)


### Bug Fixes

* `MatchFirst()` doesn't always match first ([bc165cf](https://github.com/MorpheApp/morphe-patcher/commit/bc165cf6994285d882a10cad7329f0baa26acda6))
* Allow static versus non-static access flag filtering ([#244](https://github.com/MorpheApp/morphe-patcher/issues/244)) ([a74bcf5](https://github.com/MorpheApp/morphe-patcher/commit/a74bcf53b44401ce67095813e1966df3c271fd85))
* Change raw unordered string declarations to equals comparison ([#248](https://github.com/MorpheApp/morphe-patcher/issues/248)) ([d5e668a](https://github.com/MorpheApp/morphe-patcher/commit/d5e668afb184cbdd0d048cbb777295861aeeddcc))
* Change to forked Google smali ([c3e34ef](https://github.com/MorpheApp/morphe-patcher/commit/c3e34ef970db11f5570e996d67f969cf93cbbb1f))
* Do not log unmodified resource packages ([f122935](https://github.com/MorpheApp/morphe-patcher/commit/f1229354abda0f8b363327237b4c1f1c0c7d6089))
* Do not over count encoded resources ([50f389c](https://github.com/MorpheApp/morphe-patcher/commit/50f389c8a9d598236e3b9b767f34be77f34a63de))
* Do not write duplicate attributes after setAttributeNS ([743859b](https://github.com/MorpheApp/morphe-patcher/commit/743859bfa192c0c29a786647223b0e982a65c5ca))
* Drop dex files left without classes in STRIP_FAST ([#260](https://github.com/MorpheApp/morphe-patcher/issues/260)) ([f79fae4](https://github.com/MorpheApp/morphe-patcher/commit/f79fae46860ddacd5c7eefb296f82ab1d2d8fbcc))
* Keep the description in the AppTarget binary compatibility constructor ([#255](https://github.com/MorpheApp/morphe-patcher/issues/255)) ([290d087](https://github.com/MorpheApp/morphe-patcher/commit/290d087aa3e426826a1245edee2475030a48b655))
* Universal patches declared default true do not give enough feedback what patch is at fault. Change 2.0.0 behavior from logger warning to an exception ([5c2f42f](https://github.com/MorpheApp/morphe-patcher/commit/5c2f42fd126d2b8a5e2e9f85f148556dabdc0b55))
* Update ARSCLib dependency ([c2f3bc7](https://github.com/MorpheApp/morphe-patcher/commit/c2f3bc767c4e7bce4cda30be57fd3a805d2ce1af))
* Update ARSCLib dependency ([de9a1ea](https://github.com/MorpheApp/morphe-patcher/commit/de9a1ea6cbf4baad7890af410b0c7535d29ce105))
* Update ARSCLib dependency ([7b940ae](https://github.com/MorpheApp/morphe-patcher/commit/7b940ae9705274f8af8edbb14b00113b2272ea0c))
* Update ARSCLib dependency, do not sort resource strings ([27c9afa](https://github.com/MorpheApp/morphe-patcher/commit/27c9afaa6077ee04e021e426d0e5543f8baa0ae6))
* Use regex to escape/unescape strings to avoid Android slow XML processing ([#256](https://github.com/MorpheApp/morphe-patcher/issues/256)) ([e0f99b8](https://github.com/MorpheApp/morphe-patcher/commit/e0f99b8f4756ffcd40ef01fcd4c4c409a7591dd9))


### Features

* Add additional instruction location searching ([#249](https://github.com/MorpheApp/morphe-patcher/issues/249)) ([09bd529](https://github.com/MorpheApp/morphe-patcher/commit/09bd529ea521e5764dcf6934409fdb7782909161))
* Add Compatibility form factor type ([#261](https://github.com/MorpheApp/morphe-patcher/issues/261)) ([d36ea84](https://github.com/MorpheApp/morphe-patcher/commit/d36ea84d022c061c80b846f0cd2b72c00f7785ce))
* Add Fingerprint `superclass` and `interfaces` matching ([dd36ef3](https://github.com/MorpheApp/morphe-patcher/commit/dd36ef3340a97bf415f767f8ab247f51031a9161))
* Add FreeRegisterProvider and basic BytecodeUtils ([#246](https://github.com/MorpheApp/morphe-patcher/issues/246)) ([eae7c7d](https://github.com/MorpheApp/morphe-patcher/commit/eae7c7dc81fd6e7383341d47742545fb9001fd8a))
* Add overloaded `strings` declaration with more precise matching ([21ea8a6](https://github.com/MorpheApp/morphe-patcher/commit/21ea8a68fc14e13078a8757132696d142b36664a))
* Add validation flag to perform additional fingerprint checks and logging ([#253](https://github.com/MorpheApp/morphe-patcher/issues/253)) ([966da3f](https://github.com/MorpheApp/morphe-patcher/commit/966da3f8fbbff374d42c3e98818fed09d3c29db6))
* Retry matching certain instruction sequences if a partial match is encountered ([#250](https://github.com/MorpheApp/morphe-patcher/issues/250)) ([b413e80](https://github.com/MorpheApp/morphe-patcher/commit/b413e8068020a5ed2a19b7f438e849076c9eece4))
* Use selective resource decoding ([#247](https://github.com/MorpheApp/morphe-patcher/issues/247)) ([9471442](https://github.com/MorpheApp/morphe-patcher/commit/9471442a11f87587beb6be4bcc9f2e2e8f6a3f05))


### Performance Improvements

* Copy unchanged extension DEX files, index instructions without decoding them, and skip unchanged mutable methods when matching fingerprints ([#251](https://github.com/MorpheApp/morphe-patcher/issues/251)) ([aa883a2](https://github.com/MorpheApp/morphe-patcher/commit/aa883a2e50f1439c9f07d62d00d63da89a19240c))
* Leave replaced entries out of the resource APK ([446cd3b](https://github.com/MorpheApp/morphe-patcher/commit/446cd3b30db66de5255ce190a3045782004719a7))
* Match file names directly when decoding resources by pattern ([4554677](https://github.com/MorpheApp/morphe-patcher/commit/45546770e6c211a99b92f85e8775913a0d06a7c2))
* Speed up XML saving, path matching and JSON writing on Android, and assign new resource IDs in a stable order ([f13a39d](https://github.com/MorpheApp/morphe-patcher/commit/f13a39d5855f8382d5733d47de3a5505fe142f99))


### BREAKING CHANGES

* Resources are now decoded on request instead of all up front. Patches compiled with previous patcher versions still retain old "decode everything" behavior

# [2.0.0-dev.24](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.23...v2.0.0-dev.24) (2026-10-22)


### Features

* Add Compatibility form factor type ([#261](https://github.com/MorpheApp/morphe-patcher/issues/261)) ([d36ea84](https://github.com/MorpheApp/morphe-patcher/commit/d36ea84d022c061c80b846f0cd2b72c00f7785ce))

# [2.0.0-dev.23](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.22...v2.0.0-dev.23) (2026-10-21)


### Bug Fixes

* Do not log unmodified resource packages ([f122935](https://github.com/MorpheApp/morphe-patcher/commit/f1229354abda0f8b363327237b4c1f1c0c7d6089))

# [2.0.0-dev.22](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.21...v2.0.0-dev.22) (2026-10-21)


### Bug Fixes

* Update ARSCLib dependency ([c2f3bc7](https://github.com/MorpheApp/morphe-patcher/commit/c2f3bc767c4e7bce4cda30be57fd3a805d2ce1af))

# [2.0.0-dev.21](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.20...v2.0.0-dev.21) (2026-10-21)


### Bug Fixes

* Drop dex files left without classes in STRIP_FAST ([#260](https://github.com/MorpheApp/morphe-patcher/issues/260)) ([f79fae4](https://github.com/MorpheApp/morphe-patcher/commit/f79fae46860ddacd5c7eefb296f82ab1d2d8fbcc))

# [2.0.0-dev.20](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.19...v2.0.0-dev.20) (2026-10-20)


### Bug Fixes

* Do not write duplicate attributes after setAttributeNS ([743859b](https://github.com/MorpheApp/morphe-patcher/commit/743859bfa192c0c29a786647223b0e982a65c5ca))

# [2.0.0-dev.19](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.18...v2.0.0-dev.19) (2026-10-19)


### Bug Fixes

* Update ARSCLib dependency ([de9a1ea](https://github.com/MorpheApp/morphe-patcher/commit/de9a1ea6cbf4baad7890af410b0c7535d29ce105))

# [2.0.0-dev.18](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.17...v2.0.0-dev.18) (2026-10-19)


### Bug Fixes

* Do not over count encoded resources ([50f389c](https://github.com/MorpheApp/morphe-patcher/commit/50f389c8a9d598236e3b9b767f34be77f34a63de))

# [2.0.0-dev.17](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.16...v2.0.0-dev.17) (2026-10-19)


### Performance Improvements

* Match file names directly when decoding resources by pattern ([4554677](https://github.com/MorpheApp/morphe-patcher/commit/45546770e6c211a99b92f85e8775913a0d06a7c2))

# [2.0.0-dev.16](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.15...v2.0.0-dev.16) (2026-10-19)


### Bug Fixes

* Update ARSCLib dependency, do not sort resource strings ([27c9afa](https://github.com/MorpheApp/morphe-patcher/commit/27c9afaa6077ee04e021e426d0e5543f8baa0ae6))

# [2.0.0-dev.15](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.14...v2.0.0-dev.15) (2026-10-19)


### Bug Fixes

* Update ARSCLib dependency ([7b940ae](https://github.com/MorpheApp/morphe-patcher/commit/7b940ae9705274f8af8edbb14b00113b2272ea0c))

# [2.0.0-dev.14](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.13...v2.0.0-dev.14) (2026-10-19)


### Bug Fixes

* Use regex to escape/unescape strings to avoid Android slow XML processing ([#256](https://github.com/MorpheApp/morphe-patcher/issues/256)) ([e0f99b8](https://github.com/MorpheApp/morphe-patcher/commit/e0f99b8f4756ffcd40ef01fcd4c4c409a7591dd9))

# [2.0.0-dev.13](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.12...v2.0.0-dev.13) (2026-10-18)


### Bug Fixes

* Keep the description in the AppTarget binary compatibility constructor ([#255](https://github.com/MorpheApp/morphe-patcher/issues/255)) ([290d087](https://github.com/MorpheApp/morphe-patcher/commit/290d087aa3e426826a1245edee2475030a48b655))

# [2.0.0-dev.12](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.11...v2.0.0-dev.12) (2026-10-17)


### Features

* Add validation flag to perform additional fingerprint checks and logging ([#253](https://github.com/MorpheApp/morphe-patcher/issues/253)) ([966da3f](https://github.com/MorpheApp/morphe-patcher/commit/966da3f8fbbff374d42c3e98818fed09d3c29db6))

# [2.0.0-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.10...v2.0.0-dev.11) (2026-10-16)


### Performance Improvements

* Leave replaced entries out of the resource APK ([446cd3b](https://github.com/MorpheApp/morphe-patcher/commit/446cd3b30db66de5255ce190a3045782004719a7))

# [2.0.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.9...v2.0.0-dev.10) (2026-10-16)


### Performance Improvements

* Speed up XML saving, path matching and JSON writing on Android, and assign new resource IDs in a stable order ([f13a39d](https://github.com/MorpheApp/morphe-patcher/commit/f13a39d5855f8382d5733d47de3a5505fe142f99))

# [2.0.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.8...v2.0.0-dev.9) (2026-10-16)


### Bug Fixes

* Change to forked Google smali ([c3e34ef](https://github.com/MorpheApp/morphe-patcher/commit/c3e34ef970db11f5570e996d67f969cf93cbbb1f))

# [2.0.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.7...v2.0.0-dev.8) (2026-10-16)


### Performance Improvements

* Copy unchanged extension DEX files, index instructions without decoding them, and skip unchanged mutable methods when matching fingerprints ([#251](https://github.com/MorpheApp/morphe-patcher/issues/251)) ([aa883a2](https://github.com/MorpheApp/morphe-patcher/commit/aa883a2e50f1439c9f07d62d00d63da89a19240c))

# [2.0.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.6...v2.0.0-dev.7) (2026-10-16)


### Features

* Retry matching certain instruction sequences if a partial match is encountered ([#250](https://github.com/MorpheApp/morphe-patcher/issues/250)) ([b413e80](https://github.com/MorpheApp/morphe-patcher/commit/b413e8068020a5ed2a19b7f438e849076c9eece4))

# [2.0.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.5...v2.0.0-dev.6) (2026-10-16)


### Bug Fixes

* Universal patches declared default true do not give enough feedback what patch is at fault. Change 2.0.0 behavior from logger warning to an exception ([5c2f42f](https://github.com/MorpheApp/morphe-patcher/commit/5c2f42fd126d2b8a5e2e9f85f148556dabdc0b55))

# [2.0.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.4...v2.0.0-dev.5) (2026-10-16)


### Features

* Add additional instruction location searching ([#249](https://github.com/MorpheApp/morphe-patcher/issues/249)) ([09bd529](https://github.com/MorpheApp/morphe-patcher/commit/09bd529ea521e5764dcf6934409fdb7782909161))

# [2.0.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.3...v2.0.0-dev.4) (2026-10-14)


### Features

* Add Fingerprint `superclass` and `interfaces` matching ([dd36ef3](https://github.com/MorpheApp/morphe-patcher/commit/dd36ef3340a97bf415f767f8ab247f51031a9161))

# [2.0.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.2...v2.0.0-dev.3) (2026-10-14)


### Bug Fixes

* Change raw unordered string declarations to equals comparison ([#248](https://github.com/MorpheApp/morphe-patcher/issues/248)) ([d5e668a](https://github.com/MorpheApp/morphe-patcher/commit/d5e668afb184cbdd0d048cbb777295861aeeddcc))

# [2.0.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v2.0.0-dev.1...v2.0.0-dev.2) (2026-10-14)


### Bug Fixes

* Allow static versus non-static access flag filtering ([#244](https://github.com/MorpheApp/morphe-patcher/issues/244)) ([a74bcf5](https://github.com/MorpheApp/morphe-patcher/commit/a74bcf53b44401ce67095813e1966df3c271fd85))

# [2.0.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.16.0-dev.2...v2.0.0-dev.1) (2026-10-14)


### Features

* Use selective resource decoding ([#247](https://github.com/MorpheApp/morphe-patcher/issues/247)) ([9471442](https://github.com/MorpheApp/morphe-patcher/commit/9471442a11f87587beb6be4bcc9f2e2e8f6a3f05))


### BREAKING CHANGES

* Resources are now decoded on request instead of all up front. Patches compiled with previous patcher versions still retain old "decode everything" behavior

# [1.16.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.16.0-dev.1...v1.16.0-dev.2) (2026-10-13)


### Features

* Add overloaded `strings` declaration with more precise matching ([21ea8a6](https://github.com/MorpheApp/morphe-patcher/commit/21ea8a68fc14e13078a8757132696d142b36664a))

# [1.16.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.2-dev.1...v1.16.0-dev.1) (2026-10-13)


### Features

* Add FreeRegisterProvider and basic BytecodeUtils ([#246](https://github.com/MorpheApp/morphe-patcher/issues/246)) ([eae7c7d](https://github.com/MorpheApp/morphe-patcher/commit/eae7c7dc81fd6e7383341d47742545fb9001fd8a))

## [1.15.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1...v1.15.2-dev.1) (2026-10-11)


### Bug Fixes

* `MatchFirst()` doesn't always match first ([bc165cf](https://github.com/MorpheApp/morphe-patcher/commit/bc165cf6994285d882a10cad7329f0baa26acda6))

## [1.15.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0...v1.15.1) (2026-10-05)


### Bug Fixes

* Do not use stale Match class and method objects if Fingerprint Match result is later reused ([5dcc801](https://github.com/MorpheApp/morphe-patcher/commit/5dcc8012afb423a34febd691b19064db41907c5b))
* Validate DEX entry paths, write the keystore atomically, align libraries to 16 KiB ([#239](https://github.com/MorpheApp/morphe-patcher/issues/239)) ([f8d1a84](https://github.com/MorpheApp/morphe-patcher/commit/f8d1a84be720499d9e31ddcbad1131cfb7c6c8ec))


### Performance Improvements

* Do not escape non-ASCII characters in strings.xml and skip copying unchanged strings ([730f3b2](https://github.com/MorpheApp/morphe-patcher/commit/730f3b2cbbdaf5b1ed077b14041b5b7ea406e44e))
* Faster signing, DEX output and fingerprint matching ([#240](https://github.com/MorpheApp/morphe-patcher/issues/240)) ([257dcf3](https://github.com/MorpheApp/morphe-patcher/commit/257dcf35eff1d33142683964be32093c5789d0bd))
* Hash method signatures and field names in class merger ([#242](https://github.com/MorpheApp/morphe-patcher/issues/242)) ([5c62be4](https://github.com/MorpheApp/morphe-patcher/commit/5c62be4750524e8b50fe90ec5510eeba6d200b93))
* Optimize class indexing and candidate lookups ([#237](https://github.com/MorpheApp/morphe-patcher/issues/237)) ([e3717a7](https://github.com/MorpheApp/morphe-patcher/commit/e3717a74b809282dee8bcb84d4a97f78ac372dc5))
* Skip XML parsing in ResourceIdProcessor for files without ID or theme attribute declarations ([faaac98](https://github.com/MorpheApp/morphe-patcher/commit/faaac9876796340d7acaa6307760d4e891640c09))

## [1.15.1-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.6...v1.15.1-dev.7) (2026-10-04)


### Bug Fixes

* Do not use stale Match class and method objects if Fingerprint Match result is later reused ([5dcc801](https://github.com/MorpheApp/morphe-patcher/commit/5dcc8012afb423a34febd691b19064db41907c5b))

## [1.15.1-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.5...v1.15.1-dev.6) (2026-10-03)


### Performance Improvements

* Do not escape non-ASCII characters in strings.xml and skip copying unchanged strings ([730f3b2](https://github.com/MorpheApp/morphe-patcher/commit/730f3b2cbbdaf5b1ed077b14041b5b7ea406e44e))

## [1.15.1-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.4...v1.15.1-dev.5) (2026-10-03)


### Performance Improvements

* Hash method signatures and field names in class merger ([#242](https://github.com/MorpheApp/morphe-patcher/issues/242)) ([5c62be4](https://github.com/MorpheApp/morphe-patcher/commit/5c62be4750524e8b50fe90ec5510eeba6d200b93))

## [1.15.1-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.3...v1.15.1-dev.4) (2026-10-03)


### Performance Improvements

* Skip XML parsing in ResourceIdProcessor for files without ID or theme attribute declarations ([faaac98](https://github.com/MorpheApp/morphe-patcher/commit/faaac9876796340d7acaa6307760d4e891640c09))

## [1.15.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.2...v1.15.1-dev.3) (2026-10-03)


### Bug Fixes

* Validate DEX entry paths, write the keystore atomically, align libraries to 16 KiB ([#239](https://github.com/MorpheApp/morphe-patcher/issues/239)) ([f8d1a84](https://github.com/MorpheApp/morphe-patcher/commit/f8d1a84be720499d9e31ddcbad1131cfb7c6c8ec))

## [1.15.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.1-dev.1...v1.15.1-dev.2) (2026-10-03)


### Performance Improvements

* Optimize class indexing and candidate lookups ([#237](https://github.com/MorpheApp/morphe-patcher/issues/237)) ([e3717a7](https://github.com/MorpheApp/morphe-patcher/commit/e3717a74b809282dee8bcb84d4a97f78ac372dc5))

## [1.15.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0...v1.15.1-dev.1) (2026-10-03)


### Performance Improvements

* Faster signing, DEX output and fingerprint matching ([#240](https://github.com/MorpheApp/morphe-patcher/issues/240)) ([257dcf3](https://github.com/MorpheApp/morphe-patcher/commit/257dcf35eff1d33142683964be32093c5789d0bd))

# [1.15.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.1...v1.15.0) (2026-09-30)


### Bug Fixes

* Add additional deprecated binary backwards compatibility ([528ddfa](https://github.com/MorpheApp/morphe-patcher/commit/528ddfacea953b0bf969395c71347dab47d99f4b))
* Add binary backwards compatibility for now hidden fingerprint fields ([f214fa9](https://github.com/MorpheApp/morphe-patcher/commit/f214fa93c880225a4abd4d1a15897cce37310659))
* Clear parent fingerprint ([2e9005e](https://github.com/MorpheApp/morphe-patcher/commit/2e9005e4883446afceabf92cdc2966da74c0160d))
* Delete the DEX extracted to list a bundle's classes once they are read ([802875e](https://github.com/MorpheApp/morphe-patcher/commit/802875e6121f7efcb2b1bc57f487fb08b021d8c6))
* Drop strings no resource uses any more from the table ([#233](https://github.com/MorpheApp/morphe-patcher/issues/233)) ([7fa2160](https://github.com/MorpheApp/morphe-patcher/commit/7fa2160b9c755452445aab7ac8af9d552596d670))
* Hide partial match declarations that may be confused with the matched full type names ([#230](https://github.com/MorpheApp/morphe-patcher/issues/230)) ([bcc019e](https://github.com/MorpheApp/morphe-patcher/commit/bcc019eda7ba1f17be743eaf8f5c0b449e908253))
* Index classes added while patches are executing ([#229](https://github.com/MorpheApp/morphe-patcher/issues/229)) ([87d26a1](https://github.com/MorpheApp/morphe-patcher/commit/87d26a18222beec198503f5eca2a147c16a685c9))
* Keep archive names of shared resource files in edited values files ([#220](https://github.com/MorpheApp/morphe-patcher/issues/220)) ([03aee7a](https://github.com/MorpheApp/morphe-patcher/commit/03aee7abb3ed8a81f53d771110d0fa182222b5d4))
* Keep the description in the AppTarget version code constructor ([#222](https://github.com/MorpheApp/morphe-patcher/issues/222)) ([e9998c5](https://github.com/MorpheApp/morphe-patcher/commit/e9998c5332046dca6e4e8bb703d5a4cd73d639cd))


### Features

* Describe fingerprints without a class name in toString() ([#218](https://github.com/MorpheApp/morphe-patcher/issues/218)) ([2f3f218](https://github.com/MorpheApp/morphe-patcher/commit/2f3f21817b7579fe1d9c6361f85bb74037303429))
* Verify an APK's signature and return its certificates ([f10ce04](https://github.com/MorpheApp/morphe-patcher/commit/f10ce041612ad0f6dca2941680386c844f1ff14a))


### Performance Improvements

* Look up exact string matches directly instead of scanning the whole index ([#227](https://github.com/MorpheApp/morphe-patcher/issues/227)) ([67f6328](https://github.com/MorpheApp/morphe-patcher/commit/67f6328ad9646fdff5fab7a7cb034255b42457ad))
* Memoize class hierarchy walks in the debug verifier ([#228](https://github.com/MorpheApp/morphe-patcher/issues/228)) ([23ceada](https://github.com/MorpheApp/morphe-patcher/commit/23ceada5bbd8a48897e7e7cb2510002b62727f69))
* Stream root entry content hashing instead of loading the whole file into memory ([#226](https://github.com/MorpheApp/morphe-patcher/issues/226)) ([65cc108](https://github.com/MorpheApp/morphe-patcher/commit/65cc10893f85b9d5df69323f8a802496f1896a37))
* Use the MorpheApp ARSCLib fork with faster, leaner split merging ([#231](https://github.com/MorpheApp/morphe-patcher/issues/231)) ([4a6e437](https://github.com/MorpheApp/morphe-patcher/commit/4a6e4370852ca85a89895da42ea34e7221973bcf))

# [1.15.0-dev.15](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.14...v1.15.0-dev.15) (2026-09-30)


### Bug Fixes

* Add additional deprecated binary backwards compatibility ([528ddfa](https://github.com/MorpheApp/morphe-patcher/commit/528ddfacea953b0bf969395c71347dab47d99f4b))

# [1.15.0-dev.14](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.13...v1.15.0-dev.14) (2026-09-30)


### Bug Fixes

* Drop strings no resource uses any more from the table ([#233](https://github.com/MorpheApp/morphe-patcher/issues/233)) ([7fa2160](https://github.com/MorpheApp/morphe-patcher/commit/7fa2160b9c755452445aab7ac8af9d552596d670))

# [1.15.0-dev.13](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.12...v1.15.0-dev.13) (2026-09-30)


### Features

* Verify an APK's signature and return its certificates ([f10ce04](https://github.com/MorpheApp/morphe-patcher/commit/f10ce041612ad0f6dca2941680386c844f1ff14a))

# [1.15.0-dev.12](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.11...v1.15.0-dev.12) (2026-09-29)


### Bug Fixes

* Add binary backwards compatibility for now hidden fingerprint fields ([f214fa9](https://github.com/MorpheApp/morphe-patcher/commit/f214fa93c880225a4abd4d1a15897cce37310659))

# [1.15.0-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.10...v1.15.0-dev.11) (2026-09-29)


### Performance Improvements

* Use the MorpheApp ARSCLib fork with faster, leaner split merging ([#231](https://github.com/MorpheApp/morphe-patcher/issues/231)) ([4a6e437](https://github.com/MorpheApp/morphe-patcher/commit/4a6e4370852ca85a89895da42ea34e7221973bcf))

# [1.15.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.9...v1.15.0-dev.10) (2026-09-29)


### Bug Fixes

* Hide partial match declarations that may be confused with the matched full type names ([#230](https://github.com/MorpheApp/morphe-patcher/issues/230)) ([bcc019e](https://github.com/MorpheApp/morphe-patcher/commit/bcc019eda7ba1f17be743eaf8f5c0b449e908253))

# [1.15.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.8...v1.15.0-dev.9) (2026-09-28)


### Bug Fixes

* Delete the DEX extracted to list a bundle's classes once they are read ([802875e](https://github.com/MorpheApp/morphe-patcher/commit/802875e6121f7efcb2b1bc57f487fb08b021d8c6))

# [1.15.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.7...v1.15.0-dev.8) (2026-09-28)


### Performance Improvements

* Memoize class hierarchy walks in the debug verifier ([#228](https://github.com/MorpheApp/morphe-patcher/issues/228)) ([23ceada](https://github.com/MorpheApp/morphe-patcher/commit/23ceada5bbd8a48897e7e7cb2510002b62727f69))

# [1.15.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.6...v1.15.0-dev.7) (2026-09-28)


### Performance Improvements

* Stream root entry content hashing instead of loading the whole file into memory ([#226](https://github.com/MorpheApp/morphe-patcher/issues/226)) ([65cc108](https://github.com/MorpheApp/morphe-patcher/commit/65cc10893f85b9d5df69323f8a802496f1896a37))

# [1.15.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.5...v1.15.0-dev.6) (2026-09-28)


### Bug Fixes

* Index classes added while patches are executing ([#229](https://github.com/MorpheApp/morphe-patcher/issues/229)) ([87d26a1](https://github.com/MorpheApp/morphe-patcher/commit/87d26a18222beec198503f5eca2a147c16a685c9))

# [1.15.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.4...v1.15.0-dev.5) (2026-09-28)


### Performance Improvements

* Look up exact string matches directly instead of scanning the whole index ([#227](https://github.com/MorpheApp/morphe-patcher/issues/227)) ([67f6328](https://github.com/MorpheApp/morphe-patcher/commit/67f6328ad9646fdff5fab7a7cb034255b42457ad))

# [1.15.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.3...v1.15.0-dev.4) (2026-09-25)


### Bug Fixes

* Keep the description in the AppTarget version code constructor ([#222](https://github.com/MorpheApp/morphe-patcher/issues/222)) ([e9998c5](https://github.com/MorpheApp/morphe-patcher/commit/e9998c5332046dca6e4e8bb703d5a4cd73d639cd))

# [1.15.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.2...v1.15.0-dev.3) (2026-09-25)


### Bug Fixes

* Keep archive names of shared resource files in edited values files ([#220](https://github.com/MorpheApp/morphe-patcher/issues/220)) ([03aee7a](https://github.com/MorpheApp/morphe-patcher/commit/03aee7abb3ed8a81f53d771110d0fa182222b5d4))

# [1.15.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.15.0-dev.1...v1.15.0-dev.2) (2026-09-24)


### Bug Fixes

* Clear parent fingerprint ([2e9005e](https://github.com/MorpheApp/morphe-patcher/commit/2e9005e4883446afceabf92cdc2966da74c0160d))

# [1.15.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.1...v1.15.0-dev.1) (2026-09-24)


### Features

* Describe fingerprints without a class name in toString() ([#218](https://github.com/MorpheApp/morphe-patcher/issues/218)) ([2f3f218](https://github.com/MorpheApp/morphe-patcher/commit/2f3f21817b7579fe1d9c6361f85bb74037303429))

## [1.14.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.0...v1.14.1) (2026-09-24)


### Bug Fixes

* Accept APKs without a framework version ([#214](https://github.com/MorpheApp/morphe-patcher/issues/214)) ([9ed8bcd](https://github.com/MorpheApp/morphe-patcher/commit/9ed8bcd10d1b62610055e9c074b3c710200d3c2b))
* Rewrite data descriptor entries before editing the APK ([#215](https://github.com/MorpheApp/morphe-patcher/issues/215)) ([3b2c7cd](https://github.com/MorpheApp/morphe-patcher/commit/3b2c7cd2299b40ace868dd1667ae1150e54b29a4))
* Take emptied entries out of sparse resource chunks ([#217](https://github.com/MorpheApp/morphe-patcher/issues/217)) ([40938b8](https://github.com/MorpheApp/morphe-patcher/commit/40938b80c07841e885710c9050788aa4e8071695))


### Performance Improvements

* Encode changed resources into the input APK's resource table ([#209](https://github.com/MorpheApp/morphe-patcher/issues/209)) ([06a0469](https://github.com/MorpheApp/morphe-patcher/commit/06a0469497b29abf16c98a344c1540719ae4c213))

## [1.14.1-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.1-dev.3...v1.14.1-dev.4) (2026-09-23)


### Bug Fixes

* Take emptied entries out of sparse resource chunks ([#217](https://github.com/MorpheApp/morphe-patcher/issues/217)) ([40938b8](https://github.com/MorpheApp/morphe-patcher/commit/40938b80c07841e885710c9050788aa4e8071695))

## [1.14.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.1-dev.2...v1.14.1-dev.3) (2026-09-20)


### Bug Fixes

* Accept APKs without a framework version ([#214](https://github.com/MorpheApp/morphe-patcher/issues/214)) ([9ed8bcd](https://github.com/MorpheApp/morphe-patcher/commit/9ed8bcd10d1b62610055e9c074b3c710200d3c2b))

## [1.14.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.1-dev.1...v1.14.1-dev.2) (2026-09-20)


### Bug Fixes

* Rewrite data descriptor entries before editing the APK ([#215](https://github.com/MorpheApp/morphe-patcher/issues/215)) ([3b2c7cd](https://github.com/MorpheApp/morphe-patcher/commit/3b2c7cd2299b40ace868dd1667ae1150e54b29a4))

## [1.14.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.14.0...v1.14.1-dev.1) (2026-09-17)


### Performance Improvements

* Encode changed resources into the input APK's resource table ([#209](https://github.com/MorpheApp/morphe-patcher/issues/209)) ([06a0469](https://github.com/MorpheApp/morphe-patcher/commit/06a0469497b29abf16c98a344c1540719ae4c213))

# [1.14.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.0...v1.14.0) (2026-09-14)


### Bug Fixes

* Carry the input DEX files into the compiled resource APK ([#203](https://github.com/MorpheApp/morphe-patcher/issues/203)) ([9da07ed](https://github.com/MorpheApp/morphe-patcher/commit/9da07edd158ef8956c73f43187c131ddc0ab5be7))


### Features

* Add resource ids and `resourceLiteral` instruction filter ([#207](https://github.com/MorpheApp/morphe-patcher/issues/207)) ([5ab050b](https://github.com/MorpheApp/morphe-patcher/commit/5ab050b3a676c0c4226fcd15918226633bf60f9b))

# [1.14.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.1-dev.1...v1.14.0-dev.1) (2026-09-12)


### Features

* Add resource ids and `resourceLiteral` instruction filter ([#207](https://github.com/MorpheApp/morphe-patcher/issues/207)) ([5ab050b](https://github.com/MorpheApp/morphe-patcher/commit/5ab050b3a676c0c4226fcd15918226633bf60f9b))

## [1.13.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.0...v1.13.1-dev.1) (2026-09-11)


### Bug Fixes

* Carry the input DEX files into the compiled resource APK ([#203](https://github.com/MorpheApp/morphe-patcher/issues/203)) ([9da07ed](https://github.com/MorpheApp/morphe-patcher/commit/9da07edd158ef8956c73f43187c131ddc0ab5be7))

# [1.13.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.12.0...v1.13.0) (2026-09-10)


### Bug Fixes

* Keep the input DEX files when no bytecode was patched ([#201](https://github.com/MorpheApp/morphe-patcher/issues/201)) ([90d9715](https://github.com/MorpheApp/morphe-patcher/commit/90d9715f23b5d866bb023f0de90d6cecf244cd79))


### Features

* Add an optional patch category ([#198](https://github.com/MorpheApp/morphe-patcher/issues/198)) ([fa2b47f](https://github.com/MorpheApp/morphe-patcher/commit/fa2b47f86669b62522aaada863d1c67d6b847f35))
* Let delete() exclude unstaged archive entries from the patched APK ([#199](https://github.com/MorpheApp/morphe-patcher/issues/199)) ([cb2b7fd](https://github.com/MorpheApp/morphe-patcher/commit/cb2b7fdf2965749ef90a95405d3bc0d032b38d7b))


### Performance Improvements

* Avoid rebuilding unchanged APK resources ([#169](https://github.com/MorpheApp/morphe-patcher/issues/169)) ([883bd28](https://github.com/MorpheApp/morphe-patcher/commit/883bd289a4572f68822d0087c5fe4e942805e980))
* Avoid redundant fingerprint and resource work ([#170](https://github.com/MorpheApp/morphe-patcher/issues/170)) ([5c7d2f6](https://github.com/MorpheApp/morphe-patcher/commit/5c7d2f6e8fe0372046a514983d2a03ffd131700e))

# [1.13.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.0-dev.3...v1.13.0-dev.4) (2026-09-10)


### Bug Fixes

* Keep the input DEX files when no bytecode was patched ([#201](https://github.com/MorpheApp/morphe-patcher/issues/201)) ([90d9715](https://github.com/MorpheApp/morphe-patcher/commit/90d9715f23b5d866bb023f0de90d6cecf244cd79))

# [1.13.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.0-dev.2...v1.13.0-dev.3) (2026-09-09)


### Features

* Add an optional patch category ([#198](https://github.com/MorpheApp/morphe-patcher/issues/198)) ([fa2b47f](https://github.com/MorpheApp/morphe-patcher/commit/fa2b47f86669b62522aaada863d1c67d6b847f35))

# [1.13.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.13.0-dev.1...v1.13.0-dev.2) (2026-09-09)


### Performance Improvements

* Avoid redundant fingerprint and resource work ([#170](https://github.com/MorpheApp/morphe-patcher/issues/170)) ([5c7d2f6](https://github.com/MorpheApp/morphe-patcher/commit/5c7d2f6e8fe0372046a514983d2a03ffd131700e))

# [1.13.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.12.1-dev.1...v1.13.0-dev.1) (2026-09-05)


### Features

* Let delete() exclude unstaged archive entries from the patched APK ([#199](https://github.com/MorpheApp/morphe-patcher/issues/199)) ([cb2b7fd](https://github.com/MorpheApp/morphe-patcher/commit/cb2b7fdf2965749ef90a95405d3bc0d032b38d7b))

## [1.12.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.12.0...v1.12.1-dev.1) (2026-09-04)


### Performance Improvements

* Avoid rebuilding unchanged APK resources ([#169](https://github.com/MorpheApp/morphe-patcher/issues/169)) ([883bd28](https://github.com/MorpheApp/morphe-patcher/commit/883bd289a4572f68822d0087c5fe4e942805e980))

# [1.12.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.0...v1.12.0) (2026-09-03)


### Bug Fixes

* Prevent STRIP_SAFE from crashing and stabilise its DEX file naming ([#185](https://github.com/MorpheApp/morphe-patcher/issues/185)) ([81bac92](https://github.com/MorpheApp/morphe-patcher/commit/81bac92fea5237766f4bf1fb32444e92b2b0c495))
* Report a deleted root file when the working directory is relative ([#190](https://github.com/MorpheApp/morphe-patcher/issues/190)) ([57674e2](https://github.com/MorpheApp/morphe-patcher/commit/57674e2b917a249209686869fae6dfec7cc854ba))
* Stage root entries other than native libraries ([#192](https://github.com/MorpheApp/morphe-patcher/issues/192)) ([b2e20fd](https://github.com/MorpheApp/morphe-patcher/commit/b2e20fd4a932f5d0ccade7dd28ec0fbeedb7accd))


### Features

* Add function to list the entries of the APK being patched ([#193](https://github.com/MorpheApp/morphe-patcher/issues/193)) ([37b9494](https://github.com/MorpheApp/morphe-patcher/commit/37b9494acba70bd6b780f9cc5ab48f4ed0988993))


### Performance Improvements

* Leave unchanged root entries in the input APK ([#188](https://github.com/MorpheApp/morphe-patcher/issues/188)) ([3263df5](https://github.com/MorpheApp/morphe-patcher/commit/3263df5857e1f091deeb76d7ffbca5277a627296))

# [1.12.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.1-dev.4...v1.12.0-dev.1) (2026-09-02)


### Features

* Add function to list the entries of the APK being patched ([#193](https://github.com/MorpheApp/morphe-patcher/issues/193)) ([37b9494](https://github.com/MorpheApp/morphe-patcher/commit/37b9494acba70bd6b780f9cc5ab48f4ed0988993))

## [1.11.1-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.1-dev.3...v1.11.1-dev.4) (2026-09-01)


### Bug Fixes

* Stage root entries other than native libraries ([#192](https://github.com/MorpheApp/morphe-patcher/issues/192)) ([b2e20fd](https://github.com/MorpheApp/morphe-patcher/commit/b2e20fd4a932f5d0ccade7dd28ec0fbeedb7accd))

## [1.11.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.1-dev.2...v1.11.1-dev.3) (2026-08-29)


### Bug Fixes

* Report a deleted root file when the working directory is relative ([#190](https://github.com/MorpheApp/morphe-patcher/issues/190)) ([57674e2](https://github.com/MorpheApp/morphe-patcher/commit/57674e2b917a249209686869fae6dfec7cc854ba))

## [1.11.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.1-dev.1...v1.11.1-dev.2) (2026-08-29)


### Performance Improvements

* Leave unchanged root entries in the input APK ([#188](https://github.com/MorpheApp/morphe-patcher/issues/188)) ([3263df5](https://github.com/MorpheApp/morphe-patcher/commit/3263df5857e1f091deeb76d7ffbca5277a627296))

## [1.11.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.11.0...v1.11.1-dev.1) (2026-08-29)


### Bug Fixes

* Prevent STRIP_SAFE from crashing and stabilise its DEX file naming ([#185](https://github.com/MorpheApp/morphe-patcher/issues/185)) ([81bac92](https://github.com/MorpheApp/morphe-patcher/commit/81bac92fea5237766f4bf1fb32444e92b2b0c495))

# [1.11.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.10.0...v1.11.0) (2026-08-25)


### Bug Fixes

* Build the resource configurations of patches without a dense entry table ([cd53b38](https://github.com/MorpheApp/morphe-patcher/commit/cd53b38ba629aca8a56c1aae3011cbfd96bbc1e1))
* Recognize a patched resource configuration by a mobile code no device can report ([e87ed1f](https://github.com/MorpheApp/morphe-patcher/commit/e87ed1ffb8e2fc609acbc84ec81be2a4aa053c0d))


### Features

* Add patch context `fileWorkspace` ([#184](https://github.com/MorpheApp/morphe-patcher/issues/184)) ([a0cb775](https://github.com/MorpheApp/morphe-patcher/commit/a0cb775a913609b3e0457bbba728b1589c9fdcd6))

# [1.11.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.10.1-dev.2...v1.11.0-dev.1) (2026-08-25)


### Features

* Add patch context `fileWorkspace` ([#184](https://github.com/MorpheApp/morphe-patcher/issues/184)) ([a0cb775](https://github.com/MorpheApp/morphe-patcher/commit/a0cb775a913609b3e0457bbba728b1589c9fdcd6))

## [1.10.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.10.1-dev.1...v1.10.1-dev.2) (2026-08-24)


### Bug Fixes

* Build the resource configurations of patches without a dense entry table ([cd53b38](https://github.com/MorpheApp/morphe-patcher/commit/cd53b38ba629aca8a56c1aae3011cbfd96bbc1e1))

## [1.10.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.10.0...v1.10.1-dev.1) (2026-08-23)


### Bug Fixes

* Recognize a patched resource configuration by a mobile code no device can report ([e87ed1f](https://github.com/MorpheApp/morphe-patcher/commit/e87ed1ffb8e2fc609acbc84ec81be2a4aa053c0d))

# [1.10.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.9.0...v1.10.0) (2026-08-22)


### Bug Fixes

* Change from context receivers to context parameters, update patcher to Kotlin 2.4.10 ([#179](https://github.com/MorpheApp/morphe-patcher/issues/179)) ([9bb2951](https://github.com/MorpheApp/morphe-patcher/commit/9bb295176fc60e63d82b8c6833c08d47d50ddd6f))


### Features

* Store the resource configurations of patches with sparse entries ([#180](https://github.com/MorpheApp/morphe-patcher/issues/180)) ([0f8aca2](https://github.com/MorpheApp/morphe-patcher/commit/0f8aca2f1075eee0599af5677896d8854b001bdf))

# [1.10.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.9.1-dev.1...v1.10.0-dev.1) (2026-08-21)


### Features

* Store the resource configurations of patches with sparse entries ([#180](https://github.com/MorpheApp/morphe-patcher/issues/180)) ([0f8aca2](https://github.com/MorpheApp/morphe-patcher/commit/0f8aca2f1075eee0599af5677896d8854b001bdf))

## [1.9.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.9.0...v1.9.1-dev.1) (2026-08-21)


### Bug Fixes

* Change from context receivers to context parameters, update patcher to Kotlin 2.4.10 ([#179](https://github.com/MorpheApp/morphe-patcher/issues/179)) ([9bb2951](https://github.com/MorpheApp/morphe-patcher/commit/9bb295176fc60e63d82b8c6833c08d47d50ddd6f))

# [1.9.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0...v1.9.0) (2026-08-18)


### Features

* Add slider and range patch options ([#172](https://github.com/MorpheApp/morphe-patcher/issues/172)) ([2a326a5](https://github.com/MorpheApp/morphe-patcher/commit/2a326a527389b52d015cf3123a06dfac8f5663a0))

# [1.9.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0...v1.9.0-dev.1) (2026-08-16)


### Features

* Add slider and range patch options ([#172](https://github.com/MorpheApp/morphe-patcher/issues/172)) ([2a326a5](https://github.com/MorpheApp/morphe-patcher/commit/2a326a527389b52d015cf3123a06dfac8f5663a0))

# [1.8.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.7.0...v1.8.0) (2026-08-06)


### Bug Fixes

* Fix backwards compatibility with patcher versions before 1.8.0 ([12a4d42](https://github.com/MorpheApp/morphe-patcher/commit/12a4d4266202f533c57145dc345421c221253d7f))
* Validate Compatibility uses a valid Android package name ([0d8c3e7](https://github.com/MorpheApp/morphe-patcher/commit/0d8c3e7da34d79de6ab29bcd5010a07cefb2c084))


### Features

* Add ability to add multiple precompiled DEX files from input streams ([#157](https://github.com/MorpheApp/morphe-patcher/issues/157)) ([7bcb745](https://github.com/MorpheApp/morphe-patcher/commit/7bcb745741f69d428b53abd35d90d04b2ad25285))
* Add extendWithAll() to handle dynamic number of extensions ([a668bf9](https://github.com/MorpheApp/morphe-patcher/commit/a668bf947dc804e0ae4a14561730820dd1d1cb5a))
* Add patch availability ([#156](https://github.com/MorpheApp/morphe-patcher/issues/156)) ([fa6c52b](https://github.com/MorpheApp/morphe-patcher/commit/fa6c52bfb88b4dd64d4aaed46202f423598f63e1))

# [1.8.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0-dev.4...v1.8.0-dev.5) (2026-08-03)


### Features

* Add patch availability ([#156](https://github.com/MorpheApp/morphe-patcher/issues/156)) ([fa6c52b](https://github.com/MorpheApp/morphe-patcher/commit/fa6c52bfb88b4dd64d4aaed46202f423598f63e1))

# [1.8.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0-dev.3...v1.8.0-dev.4) (2026-08-01)


### Bug Fixes

* Validate Compatibility uses a valid Android package name ([0d8c3e7](https://github.com/MorpheApp/morphe-patcher/commit/0d8c3e7da34d79de6ab29bcd5010a07cefb2c084))

# [1.8.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0-dev.2...v1.8.0-dev.3) (2026-07-27)


### Features

* Add extendWithAll() to handle dynamic number of extensions ([a668bf9](https://github.com/MorpheApp/morphe-patcher/commit/a668bf947dc804e0ae4a14561730820dd1d1cb5a))

# [1.8.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.8.0-dev.1...v1.8.0-dev.2) (2026-07-24)


### Bug Fixes

* Fix backwards compatibility with patcher versions before 1.8.0 ([12a4d42](https://github.com/MorpheApp/morphe-patcher/commit/12a4d4266202f533c57145dc345421c221253d7f))

# [1.8.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.7.0...v1.8.0-dev.1) (2026-07-23)


### Features

* Add ability to add multiple precompiled DEX files from input streams ([#157](https://github.com/MorpheApp/morphe-patcher/issues/157)) ([7bcb745](https://github.com/MorpheApp/morphe-patcher/commit/7bcb745741f69d428b53abd35d90d04b2ad25285))

# [1.7.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.6.0...v1.7.0) (2026-07-23)


### Bug Fixes

* Ignore and warn if universal patch is default on ([7298b31](https://github.com/MorpheApp/morphe-patcher/commit/7298b310e5f36e0fcab3c600f8edc3f8ae51fc03))


### Features

* Add typed patch options ([#152](https://github.com/MorpheApp/morphe-patcher/issues/152)) ([4000555](https://github.com/MorpheApp/morphe-patcher/commit/4000555b3b01d7a4dc14dd9976e9e4c33d4768d9))

# [1.7.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.6.1-dev.1...v1.7.0-dev.1) (2026-07-18)


### Features

* Add typed patch options ([#152](https://github.com/MorpheApp/morphe-patcher/issues/152)) ([4000555](https://github.com/MorpheApp/morphe-patcher/commit/4000555b3b01d7a4dc14dd9976e9e4c33d4768d9))

## [1.6.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.6.0...v1.6.1-dev.1) (2026-07-14)


### Bug Fixes

* Ignore and warn if universal patch is default on ([7298b31](https://github.com/MorpheApp/morphe-patcher/commit/7298b310e5f36e0fcab3c600f8edc3f8ae51fc03))

# [1.6.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.2...v1.6.0) (2026-07-11)


### Bug Fixes

* Don't use --file-per-class when calling D8 to prevent issues with reserved filenames on Windows ([424c041](https://github.com/MorpheApp/morphe-patcher/commit/424c041755ec28980d8f88dd220ae518db7ddd7f))
* Ignore versioned classes from multi-release JARs ([ecb54a8](https://github.com/MorpheApp/morphe-patcher/commit/ecb54a834c7d7db162271c3f1c3de5ee71bf0168))
* Memory map files using FFM on JDK22+ to fix file locking on Windows ([#143](https://github.com/MorpheApp/morphe-patcher/issues/143)) ([713d342](https://github.com/MorpheApp/morphe-patcher/commit/713d34220f6f78a9b77f5404dbf3bcbc8edc8253))
* Reuse mapped files in fast mode ([f3f77e2](https://github.com/MorpheApp/morphe-patcher/commit/f3f77e2a5da12ee750ec3014bdc8ccaa511a38f2))
* Show more verbose exception if an instruction from the immutable method is passed to mutable method in `addInstructionsWithLabels()`. Fix wrong label can be used if multiple labels are specified ([d955d8a](https://github.com/MorpheApp/morphe-patcher/commit/d955d8abda5b2624985dd3620a52a83baac10113))


### Features

* Expose APK signing certificates to patches ([#145](https://github.com/MorpheApp/morphe-patcher/issues/145)) ([2284e22](https://github.com/MorpheApp/morphe-patcher/commit/2284e220cea3a701b5dcdcb00ac0643a21fbee73))

# [1.6.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.6.0-dev.1...v1.6.0-dev.2) (2026-07-09)


### Bug Fixes

* Ignore versioned classes from multi-release JARs ([ecb54a8](https://github.com/MorpheApp/morphe-patcher/commit/ecb54a834c7d7db162271c3f1c3de5ee71bf0168))
* Reuse mapped files in fast mode ([f3f77e2](https://github.com/MorpheApp/morphe-patcher/commit/f3f77e2a5da12ee750ec3014bdc8ccaa511a38f2))

# [1.6.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.3-dev.3...v1.6.0-dev.1) (2026-06-30)


### Features

* Expose APK signing certificates to patches ([#145](https://github.com/MorpheApp/morphe-patcher/issues/145)) ([2284e22](https://github.com/MorpheApp/morphe-patcher/commit/2284e220cea3a701b5dcdcb00ac0643a21fbee73))

## [1.5.3-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.3-dev.2...v1.5.3-dev.3) (2026-06-29)


### Bug Fixes

* Don't use --file-per-class when calling D8 to prevent issues with reserved filenames on Windows ([424c041](https://github.com/MorpheApp/morphe-patcher/commit/424c041755ec28980d8f88dd220ae518db7ddd7f))

## [1.5.3-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.3-dev.1...v1.5.3-dev.2) (2026-06-29)


### Bug Fixes

* Memory map files using FFM on JDK22+ to fix file locking on Windows ([#143](https://github.com/MorpheApp/morphe-patcher/issues/143)) ([713d342](https://github.com/MorpheApp/morphe-patcher/commit/713d34220f6f78a9b77f5404dbf3bcbc8edc8253))

## [1.5.3-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.2...v1.5.3-dev.1) (2026-06-20)


### Bug Fixes

* Show more verbose exception if an instruction from the immutable method is passed to mutable method in `addInstructionsWithLabels()`. Fix wrong label can be used if multiple labels are specified ([d955d8a](https://github.com/MorpheApp/morphe-patcher/commit/d955d8abda5b2624985dd3620a52a83baac10113))

## [1.5.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.1...v1.5.2) (2026-06-10)


### Bug Fixes

* Change Compatibility app name to required if package name is also declared ([f68e855](https://github.com/MorpheApp/morphe-patcher/commit/f68e855cbe83733fdf4d01c974b6f8c14e778939))
* Deprecate `MatchAfterAtLeast` and `MatchAfterRange` ([172a8aa](https://github.com/MorpheApp/morphe-patcher/commit/172a8aa7882e69ab9ee288a0c10cac8f83dd9117))
* Update to latest ARSCLib ([d30cf05](https://github.com/MorpheApp/morphe-patcher/commit/d30cf05e5b638608edb3e07a5f6e834a242cb26c))

## [1.5.2-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.2-dev.2...v1.5.2-dev.3) (2026-06-10)


### Bug Fixes

* Change Compatibility app name to required if package name is also declared ([f68e855](https://github.com/MorpheApp/morphe-patcher/commit/f68e855cbe83733fdf4d01c974b6f8c14e778939))

## [1.5.2-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.2-dev.1...v1.5.2-dev.2) (2026-06-07)


### Bug Fixes

* Deprecate `MatchAfterAtLeast` and `MatchAfterRange` ([172a8aa](https://github.com/MorpheApp/morphe-patcher/commit/172a8aa7882e69ab9ee288a0c10cac8f83dd9117))

## [1.5.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.1...v1.5.2-dev.1) (2026-05-31)


### Bug Fixes

* Update to latest ARSCLib ([d30cf05](https://github.com/MorpheApp/morphe-patcher/commit/d30cf05e5b638608edb3e07a5f6e834a242cb26c))

## [1.5.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.0...v1.5.1) (2026-05-11)


### Bug Fixes

* Change to fixed upstream ARSCLib ([4b3add9](https://github.com/MorpheApp/morphe-patcher/commit/4b3add92fc64d64ea369a4838cdb559fe0cc44ad))
* Handle fingerprint matchAll() when a method contains multiple string matches ([46e06ac](https://github.com/MorpheApp/morphe-patcher/commit/46e06acc48babad478462e652781a8c0aef45c8c))
* Restore backwards compatibility for previously compiled code ([c2536be](https://github.com/MorpheApp/morphe-patcher/commit/c2536be831f7a8542c4e9eb8eae49f3513e1e426))
* Try all file extensions during dex verification ([16bcfdf](https://github.com/MorpheApp/morphe-patcher/commit/16bcfdf5394c371751ab942d1e0806814206af52))

## [1.5.1-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.1-dev.3...v1.5.1-dev.4) (2026-05-10)


### Bug Fixes

* Handle fingerprint matchAll() when a method contains multiple string matches ([46e06ac](https://github.com/MorpheApp/morphe-patcher/commit/46e06acc48babad478462e652781a8c0aef45c8c))

## [1.5.1-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.1-dev.2...v1.5.1-dev.3) (2026-05-09)


### Bug Fixes

* Restore backwards compatibility for previously compiled code ([c2536be](https://github.com/MorpheApp/morphe-patcher/commit/c2536be831f7a8542c4e9eb8eae49f3513e1e426))

## [1.5.1-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.1-dev.1...v1.5.1-dev.2) (2026-05-03)


### Bug Fixes

* Try all file extensions during dex verification ([16bcfdf](https://github.com/MorpheApp/morphe-patcher/commit/16bcfdf5394c371751ab942d1e0806814206af52))

## [1.5.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.0...v1.5.1-dev.1) (2026-05-02)


### Bug Fixes

* Change to fixed upstream ARSCLib ([4b3add9](https://github.com/MorpheApp/morphe-patcher/commit/4b3add92fc64d64ea369a4838cdb559fe0cc44ad))

# [1.5.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.2...v1.5.0) (2026-04-26)


### Features

* `AppTarget` `versionCodes` field to restrict patching to specific version code releases ([#120](https://github.com/MorpheApp/morphe-patcher/issues/120)) ([393fc8f](https://github.com/MorpheApp/morphe-patcher/commit/393fc8f81b9b1ce307bd68577f8b80d2ea9402c6))
* `Compatibility` `including()` and `excluding()` methods ([#122](https://github.com/MorpheApp/morphe-patcher/issues/122)) ([1e0f468](https://github.com/MorpheApp/morphe-patcher/commit/1e0f468db2f834af87b3cfecb30f5ec7723e614b))
* Instruction match helper methods to get a called method or accessed field ([#121](https://github.com/MorpheApp/morphe-patcher/issues/121)) ([4908e7b](https://github.com/MorpheApp/morphe-patcher/commit/4908e7bd97e7e4155f72cec749d0d16a76d554f7))

# [1.5.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.0-dev.2...v1.5.0-dev.3) (2026-04-24)


### Features

* `Compatibility` `including()` and `excluding()` methods ([#122](https://github.com/MorpheApp/morphe-patcher/issues/122)) ([1e0f468](https://github.com/MorpheApp/morphe-patcher/commit/1e0f468db2f834af87b3cfecb30f5ec7723e614b))

# [1.5.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.5.0-dev.1...v1.5.0-dev.2) (2026-04-23)


### Features

* Instruction match helper methods to get a called method or accessed field ([#121](https://github.com/MorpheApp/morphe-patcher/issues/121)) ([4908e7b](https://github.com/MorpheApp/morphe-patcher/commit/4908e7bd97e7e4155f72cec749d0d16a76d554f7))

# [1.5.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.2...v1.5.0-dev.1) (2026-04-23)


### Features

* `AppTarget` `versionCodes` field to restrict patching to specific version code releases ([#120](https://github.com/MorpheApp/morphe-patcher/issues/120)) ([393fc8f](https://github.com/MorpheApp/morphe-patcher/commit/393fc8f81b9b1ce307bd68577f8b80d2ea9402c6))

## [1.4.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.1...v1.4.2) (2026-04-20)


### Bug Fixes

* Do not allow universal patches to be default on ([12a4fc1](https://github.com/MorpheApp/morphe-patcher/commit/12a4fc125634face6fe1b571178456fd3552ff3e))
* Return defensive copy from `ArsclibResourceCoder.getDeletedFiles` ([#119](https://github.com/MorpheApp/morphe-patcher/issues/119)) ([b0e2dc8](https://github.com/MorpheApp/morphe-patcher/commit/b0e2dc872cdb091db546ea8c450ddeb127badd7a))
* Update to Android tools 9.1.1 ([9779d9b](https://github.com/MorpheApp/morphe-patcher/commit/9779d9bcee0fb01dfd7bc44594936026e54da04c))

## [1.4.2-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.2-dev.2...v1.4.2-dev.3) (2026-04-20)


### Bug Fixes

* Return defensive copy from `ArsclibResourceCoder.getDeletedFiles` ([#119](https://github.com/MorpheApp/morphe-patcher/issues/119)) ([b0e2dc8](https://github.com/MorpheApp/morphe-patcher/commit/b0e2dc872cdb091db546ea8c450ddeb127badd7a))

## [1.4.2-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.2-dev.1...v1.4.2-dev.2) (2026-04-19)


### Bug Fixes

* Update to Android tools 9.1.1 ([9779d9b](https://github.com/MorpheApp/morphe-patcher/commit/9779d9bcee0fb01dfd7bc44594936026e54da04c))

## [1.4.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.1...v1.4.2-dev.1) (2026-04-19)


### Bug Fixes

* Do not allow universal patches to be default on ([12a4fc1](https://github.com/MorpheApp/morphe-patcher/commit/12a4fc125634face6fe1b571178456fd3552ff3e))

## [1.4.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0...v1.4.1) (2026-04-18)


### Bug Fixes

* Bump smali version ([7c82594](https://github.com/MorpheApp/morphe-patcher/commit/7c82594bec04426a85e4147f71f9f76cb19b8272))

## [1.4.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0...v1.4.1-dev.1) (2026-04-18)


### Bug Fixes

* Bump smali version ([7c82594](https://github.com/MorpheApp/morphe-patcher/commit/7c82594bec04426a85e4147f71f9f76cb19b8272))

# [1.4.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.3...v1.4.0) (2026-04-17)


### Bug Fixes

* Separate out desugar libs into separate dex ([7fc7a9e](https://github.com/MorpheApp/morphe-patcher/commit/7fc7a9e8788e9167756edc596c4aeb85972e1fc3))
* Track deleted files in detectFileChanges so getDeletedFiles reports them   ([#107](https://github.com/MorpheApp/morphe-patcher/issues/107)) ([6264104](https://github.com/MorpheApp/morphe-patcher/commit/6264104ba233101412cac4c801c4f64138b53763))
* Write modified dex files to final APK when no resource patches are used ([#109](https://github.com/MorpheApp/morphe-patcher/issues/109)) ([0f401c6](https://github.com/MorpheApp/morphe-patcher/commit/0f401c6445655a5ee27f59c67d035c119f54446e))


### Features

* Add `matchAll(range)` to validate the number of matches ([#104](https://github.com/MorpheApp/morphe-patcher/issues/104)) ([b28d21a](https://github.com/MorpheApp/morphe-patcher/commit/b28d21aadd8f6f4505a19885acb2fb399b2f882c))
* Add DEX/APK verification ([#110](https://github.com/MorpheApp/morphe-patcher/issues/110)) ([61b5de0](https://github.com/MorpheApp/morphe-patcher/commit/61b5de0dd073139bb8ad8999a6c16b85d411e009))
* Map dex files in memory to reduce memory requirements ([#106](https://github.com/MorpheApp/morphe-patcher/issues/106)) ([85df75e](https://github.com/MorpheApp/morphe-patcher/commit/85df75ef8b4614f5cf89d8ba1700335559cb0c9b))
* Optimize dex patching ([#105](https://github.com/MorpheApp/morphe-patcher/issues/105)) ([4e70edb](https://github.com/MorpheApp/morphe-patcher/commit/4e70edb7d3e0568dd32cddb10a55ddfbc13edb05))

# [1.4.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.6...v1.4.0-dev.7) (2026-04-17)


### Bug Fixes

* Separate out desugar libs into separate dex ([7fc7a9e](https://github.com/MorpheApp/morphe-patcher/commit/7fc7a9e8788e9167756edc596c4aeb85972e1fc3))

# [1.4.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.5...v1.4.0-dev.6) (2026-04-16)


### Features

* Add DEX/APK verification ([#110](https://github.com/MorpheApp/morphe-patcher/issues/110)) ([61b5de0](https://github.com/MorpheApp/morphe-patcher/commit/61b5de0dd073139bb8ad8999a6c16b85d411e009))

# [1.4.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.4...v1.4.0-dev.5) (2026-04-14)


### Bug Fixes

* Track deleted files in detectFileChanges so getDeletedFiles reports them   ([#107](https://github.com/MorpheApp/morphe-patcher/issues/107)) ([6264104](https://github.com/MorpheApp/morphe-patcher/commit/6264104ba233101412cac4c801c4f64138b53763))

# [1.4.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.3...v1.4.0-dev.4) (2026-04-13)


### Bug Fixes

* Write modified dex files to final APK when no resource patches are used ([#109](https://github.com/MorpheApp/morphe-patcher/issues/109)) ([0f401c6](https://github.com/MorpheApp/morphe-patcher/commit/0f401c6445655a5ee27f59c67d035c119f54446e))

# [1.4.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.2...v1.4.0-dev.3) (2026-04-07)


### Features

* Map dex files in memory to reduce memory requirements ([#106](https://github.com/MorpheApp/morphe-patcher/issues/106)) ([85df75e](https://github.com/MorpheApp/morphe-patcher/commit/85df75ef8b4614f5cf89d8ba1700335559cb0c9b))

# [1.4.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.4.0-dev.1...v1.4.0-dev.2) (2026-04-06)


### Features

* Optimize dex patching ([#105](https://github.com/MorpheApp/morphe-patcher/issues/105)) ([4e70edb](https://github.com/MorpheApp/morphe-patcher/commit/4e70edb7d3e0568dd32cddb10a55ddfbc13edb05))

# [1.4.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.3...v1.4.0-dev.1) (2026-04-05)


### Features

* Add `matchAll(range)` to validate the number of matches ([#104](https://github.com/MorpheApp/morphe-patcher/issues/104)) ([b28d21a](https://github.com/MorpheApp/morphe-patcher/commit/b28d21aadd8f6f4505a19885acb2fb399b2f882c))

## [1.3.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.2...v1.3.3) (2026-03-28)


### Bug Fixes

* Add Compatibility convenience constructor for patches with 'any' app target ([5969af5](https://github.com/MorpheApp/morphe-patcher/commit/5969af542ea5a8ba9a47541dce51fa2ae03ac2e2))
* Handle matchAll when a class fingerprint exists ([107f168](https://github.com/MorpheApp/morphe-patcher/commit/107f16825d61adb79c7f42206d4444d5929845a2))

## [1.3.3-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.3-dev.1...v1.3.3-dev.2) (2026-03-24)


### Bug Fixes

* Handle matchAll when a class fingerprint exists ([107f168](https://github.com/MorpheApp/morphe-patcher/commit/107f16825d61adb79c7f42206d4444d5929845a2))

## [1.3.3-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.2...v1.3.3-dev.1) (2026-03-23)


### Bug Fixes

* Add Compatibility convenience constructor for patches with 'any' app target ([5969af5](https://github.com/MorpheApp/morphe-patcher/commit/5969af542ea5a8ba9a47541dce51fa2ae03ac2e2))

## [1.3.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.1...v1.3.2) (2026-03-22)


### Bug Fixes

* Restore binary backwards compatibility ([#91](https://github.com/MorpheApp/morphe-patcher/issues/91)) ([a556413](https://github.com/MorpheApp/morphe-patcher/commit/a556413455539d534f129430a5145d6c62756884))

## [1.3.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.1...v1.3.2-dev.1) (2026-03-22)


### Bug Fixes

* Restore binary backwards compatibility ([#91](https://github.com/MorpheApp/morphe-patcher/issues/91)) ([a556413](https://github.com/MorpheApp/morphe-patcher/commit/a556413455539d534f129430a5145d6c62756884))

## [1.3.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0...v1.3.1) (2026-03-22)


### Bug Fixes

* Remove overloaded deprecated patch 'use' constructor ([#89](https://github.com/MorpheApp/morphe-patcher/issues/89)) ([c4db0ca](https://github.com/MorpheApp/morphe-patcher/commit/c4db0cac9ecbaced8b25e4443db6a19a61830e2f))

## [1.3.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0...v1.3.1-dev.1) (2026-03-22)


### Bug Fixes

* Remove overloaded deprecated patch 'use' constructor ([#89](https://github.com/MorpheApp/morphe-patcher/issues/89)) ([c4db0ca](https://github.com/MorpheApp/morphe-patcher/commit/c4db0cac9ecbaced8b25e4443db6a19a61830e2f))

# [1.3.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0...v1.3.0) (2026-03-22)


### Bug Fixes

* Changes to resources in RAW_ONLY mode were not being picked up ([#78](https://github.com/MorpheApp/morphe-patcher/issues/78)) ([5dc1c48](https://github.com/MorpheApp/morphe-patcher/commit/5dc1c484c7d134fac7b95912dd842549c63149a7))
* RAW_ONLY handling on Windows, uncompressed files ([#79](https://github.com/MorpheApp/morphe-patcher/issues/79)) ([c25e5f8](https://github.com/MorpheApp/morphe-patcher/commit/c25e5f832e24854805758168359a0ec9c432f9ae))
* Set extractNativeLibs to value in manifest by default ([#88](https://github.com/MorpheApp/morphe-patcher/issues/88)) ([5944eef](https://github.com/MorpheApp/morphe-patcher/commit/5944eef0ad7d152f2286fff862ec456ded2bdaad))
* Speed up slow resource decoding for APKs with duplicate spec strings ([#75](https://github.com/MorpheApp/morphe-patcher/issues/75)) ([6eff16e](https://github.com/MorpheApp/morphe-patcher/commit/6eff16eda5b247b6c3b5bf63f62489e4f1e89268))
* Wire keepArchitectures to resource coders ([d3519f8](https://github.com/MorpheApp/morphe-patcher/commit/d3519f8c305fe9327044c4cd37bd4e80360a5356))


### Features

* Add `classFingerprint` field to Fingerprint ([#71](https://github.com/MorpheApp/morphe-patcher/issues/71)) ([c808b09](https://github.com/MorpheApp/morphe-patcher/commit/c808b0912e6d889bea8a315936b2ea62ff284ca6))
* Add support for stripping native libraries ([#83](https://github.com/MorpheApp/morphe-patcher/issues/83)) ([bc629ed](https://github.com/MorpheApp/morphe-patcher/commit/bc629ed5159bf1d8b4c774870bf1103fe4f0996e))
* Expand Compatibility declaration ([#73](https://github.com/MorpheApp/morphe-patcher/issues/73)) ([ed99716](https://github.com/MorpheApp/morphe-patcher/commit/ed99716309e96ceef1817411314a092601691560))
* Fingerprint matchAll() functionality ([#87](https://github.com/MorpheApp/morphe-patcher/issues/87)) ([7660630](https://github.com/MorpheApp/morphe-patcher/commit/7660630964de43a0d2f590b9e4f98b347325e8be))

# [1.3.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.9...v1.3.0-dev.10) (2026-03-21)


### Bug Fixes

* Set extractNativeLibs to value in manifest by default ([#88](https://github.com/MorpheApp/morphe-patcher/issues/88)) ([5944eef](https://github.com/MorpheApp/morphe-patcher/commit/5944eef0ad7d152f2286fff862ec456ded2bdaad))

# [1.3.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.8...v1.3.0-dev.9) (2026-03-20)

# [1.3.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.7...v1.3.0-dev.8) (2026-03-20)


### Features

* Fingerprint matchAll() functionality ([#87](https://github.com/MorpheApp/morphe-patcher/issues/87)) ([7660630](https://github.com/MorpheApp/morphe-patcher/commit/7660630964de43a0d2f590b9e4f98b347325e8be))

# [1.3.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.6...v1.3.0-dev.7) (2026-03-19)


### Bug Fixes

* Wire keepArchitectures to resource coders ([d3519f8](https://github.com/MorpheApp/morphe-patcher/commit/d3519f8c305fe9327044c4cd37bd4e80360a5356))

# [1.3.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.5...v1.3.0-dev.6) (2026-03-19)


### Features

* Add support for stripping native libraries ([#83](https://github.com/MorpheApp/morphe-patcher/issues/83)) ([bc629ed](https://github.com/MorpheApp/morphe-patcher/commit/bc629ed5159bf1d8b4c774870bf1103fe4f0996e))

# [1.3.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.4...v1.3.0-dev.5) (2026-03-16)


### Bug Fixes

* RAW_ONLY handling on Windows, uncompressed files ([#79](https://github.com/MorpheApp/morphe-patcher/issues/79)) ([c25e5f8](https://github.com/MorpheApp/morphe-patcher/commit/c25e5f832e24854805758168359a0ec9c432f9ae))

# [1.3.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.3...v1.3.0-dev.4) (2026-03-15)


### Features

* Expand Compatibility declaration ([#73](https://github.com/MorpheApp/morphe-patcher/issues/73)) ([ed99716](https://github.com/MorpheApp/morphe-patcher/commit/ed99716309e96ceef1817411314a092601691560))

# [1.3.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.2...v1.3.0-dev.3) (2026-03-15)


### Bug Fixes

* Changes to resources in RAW_ONLY mode were not being picked up ([#78](https://github.com/MorpheApp/morphe-patcher/issues/78)) ([5dc1c48](https://github.com/MorpheApp/morphe-patcher/commit/5dc1c484c7d134fac7b95912dd842549c63149a7))

# [1.3.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.3.0-dev.1...v1.3.0-dev.2) (2026-03-13)


### Bug Fixes

* Speed up slow resource decoding for APKs with duplicate spec strings ([#75](https://github.com/MorpheApp/morphe-patcher/issues/75)) ([6eff16e](https://github.com/MorpheApp/morphe-patcher/commit/6eff16eda5b247b6c3b5bf63f62489e4f1e89268))

# [1.3.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0...v1.3.0-dev.1) (2026-03-10)


### Features

* Add `classFingerprint` field to Fingerprint ([#71](https://github.com/MorpheApp/morphe-patcher/issues/71)) ([c808b09](https://github.com/MorpheApp/morphe-patcher/commit/c808b0912e6d889bea8a315936b2ea62ff284ca6))

# [1.2.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.1.1...v1.2.0) (2026-03-07)


### Bug Fixes

* Add missing XML namespaces when renaming package ([#65](https://github.com/MorpheApp/morphe-patcher/issues/65)) ([6568009](https://github.com/MorpheApp/morphe-patcher/commit/6568009327c2d106ca8c194adbd473623abc03e4))
* Add some extension methods from morphe-library ([c2b667b](https://github.com/MorpheApp/morphe-patcher/commit/c2b667b2eb249598260f721924e2bbd7ed20dca4))
* additional use of streaming XML parser to speed up XML processing ([#66](https://github.com/MorpheApp/morphe-patcher/issues/66)) ([b2d45df](https://github.com/MorpheApp/morphe-patcher/commit/b2d45dffab5f903556e16179bdc63a381cd6d363))
* Expand theme attribute references during XML processing ([#69](https://github.com/MorpheApp/morphe-patcher/issues/69)) ([9a2f1ff](https://github.com/MorpheApp/morphe-patcher/commit/9a2f1ffce7c0d34f701104f7227273ff28edf492))
* process generic item XML tags, only process modified XMLs instead of all XMLs ([#67](https://github.com/MorpheApp/morphe-patcher/issues/67)) ([91e9624](https://github.com/MorpheApp/morphe-patcher/commit/91e962487dedf73104e23a71b82141d31c21d15d))
* Sanitize invalid XML characters in unpatched apk ([#54](https://github.com/MorpheApp/morphe-patcher/issues/54)) ([86a4087](https://github.com/MorpheApp/morphe-patcher/commit/86a4087c6345b5150ffa43e3695eba9e96224070))
* Sanitize strings.xml after decoding resources ([#55](https://github.com/MorpheApp/morphe-patcher/issues/55)) ([4155343](https://github.com/MorpheApp/morphe-patcher/commit/41553432f784dda34ddc3c2364279c6d2d87c3df))
* Specify UTF-8 during XML processing to prevent encoding issues on Windows ([#58](https://github.com/MorpheApp/morphe-patcher/issues/58)) ([842604d](https://github.com/MorpheApp/morphe-patcher/commit/842604d0504c904ac2abd6f2b268c164388384fc))
* Use streaming XML processing ([#56](https://github.com/MorpheApp/morphe-patcher/issues/56)) ([e9d56d0](https://github.com/MorpheApp/morphe-patcher/commit/e9d56d0a1f06e04a72ff031974c894bd113985f5))


### Features

* Add a version code field to `PackageMetadata` ([#47](https://github.com/MorpheApp/morphe-patcher/issues/47)) ([c8800fd](https://github.com/MorpheApp/morphe-patcher/commit/c8800fd725a32009542e45743dc533b73f97d747))
* Add public packageMetadata to `ResourcePatchContext` ([b2e7df8](https://github.com/MorpheApp/morphe-patcher/commit/b2e7df87c5b40a73c654e9d618d84d6d6ede77ac))
* Decouple morphe-library and morphe-patcher ([#60](https://github.com/MorpheApp/morphe-patcher/issues/60)) ([1785631](https://github.com/MorpheApp/morphe-patcher/commit/1785631d74e32475e6128713ab9c51d3a33645e1))
* Use arsclib during resource encoding/decoding and fix memory leaks ([#48](https://github.com/MorpheApp/morphe-patcher/issues/48)) ([7d0f837](https://github.com/MorpheApp/morphe-patcher/commit/7d0f837c939df44b78d81fff6c4f100c6afada49))

# [1.2.0-dev.13](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.12...v1.2.0-dev.13) (2026-03-05)


### Bug Fixes

* Expand theme attribute references during XML processing ([#69](https://github.com/MorpheApp/morphe-patcher/issues/69)) ([9a2f1ff](https://github.com/MorpheApp/morphe-patcher/commit/9a2f1ffce7c0d34f701104f7227273ff28edf492))

# [1.2.0-dev.12](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.11...v1.2.0-dev.12) (2026-03-05)


### Bug Fixes

* process generic item XML tags, only process modified XMLs instead of all XMLs ([#67](https://github.com/MorpheApp/morphe-patcher/issues/67)) ([91e9624](https://github.com/MorpheApp/morphe-patcher/commit/91e962487dedf73104e23a71b82141d31c21d15d))

# [1.2.0-dev.11](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.10...v1.2.0-dev.11) (2026-03-02)


### Bug Fixes

* additional use of streaming XML parser to speed up XML processing ([#66](https://github.com/MorpheApp/morphe-patcher/issues/66)) ([b2d45df](https://github.com/MorpheApp/morphe-patcher/commit/b2d45dffab5f903556e16179bdc63a381cd6d363))

# [1.2.0-dev.10](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.9...v1.2.0-dev.10) (2026-03-02)


### Bug Fixes

* Add missing XML namespaces when renaming package ([#65](https://github.com/MorpheApp/morphe-patcher/issues/65)) ([6568009](https://github.com/MorpheApp/morphe-patcher/commit/6568009327c2d106ca8c194adbd473623abc03e4))

# [1.2.0-dev.9](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.8...v1.2.0-dev.9) (2026-02-28)


### Bug Fixes

* Add some extension methods from morphe-library ([c2b667b](https://github.com/MorpheApp/morphe-patcher/commit/c2b667b2eb249598260f721924e2bbd7ed20dca4))

# [1.2.0-dev.8](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.7...v1.2.0-dev.8) (2026-02-28)


### Features

* Decouple morphe-library and morphe-patcher ([#60](https://github.com/MorpheApp/morphe-patcher/issues/60)) ([1785631](https://github.com/MorpheApp/morphe-patcher/commit/1785631d74e32475e6128713ab9c51d3a33645e1))

# [1.2.0-dev.7](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.6...v1.2.0-dev.7) (2026-02-28)


### Bug Fixes

* Specify UTF-8 during XML processing to prevent encoding issues on Windows ([#58](https://github.com/MorpheApp/morphe-patcher/issues/58)) ([842604d](https://github.com/MorpheApp/morphe-patcher/commit/842604d0504c904ac2abd6f2b268c164388384fc))

# [1.2.0-dev.6](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.5...v1.2.0-dev.6) (2026-02-26)


### Bug Fixes

* Use streaming XML processing ([#56](https://github.com/MorpheApp/morphe-patcher/issues/56)) ([e9d56d0](https://github.com/MorpheApp/morphe-patcher/commit/e9d56d0a1f06e04a72ff031974c894bd113985f5))

# [1.2.0-dev.5](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.4...v1.2.0-dev.5) (2026-02-25)


### Bug Fixes

* Sanitize strings.xml after decoding resources ([#55](https://github.com/MorpheApp/morphe-patcher/issues/55)) ([4155343](https://github.com/MorpheApp/morphe-patcher/commit/41553432f784dda34ddc3c2364279c6d2d87c3df))

# [1.2.0-dev.4](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.3...v1.2.0-dev.4) (2026-02-24)


### Bug Fixes

* Sanitize invalid XML characters in unpatched apk ([#54](https://github.com/MorpheApp/morphe-patcher/issues/54)) ([86a4087](https://github.com/MorpheApp/morphe-patcher/commit/86a4087c6345b5150ffa43e3695eba9e96224070))

# [1.2.0-dev.3](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.2...v1.2.0-dev.3) (2026-02-21)


### Features

* Add a version code field to `PackageMetadata` ([#47](https://github.com/MorpheApp/morphe-patcher/issues/47)) ([c8800fd](https://github.com/MorpheApp/morphe-patcher/commit/c8800fd725a32009542e45743dc533b73f97d747))

# [1.2.0-dev.2](https://github.com/MorpheApp/morphe-patcher/compare/v1.2.0-dev.1...v1.2.0-dev.2) (2026-02-21)


### Features

* Use arsclib during resource encoding/decoding and fix memory leaks ([#48](https://github.com/MorpheApp/morphe-patcher/issues/48)) ([7d0f837](https://github.com/MorpheApp/morphe-patcher/commit/7d0f837c939df44b78d81fff6c4f100c6afada49))

# [1.2.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.1.1...v1.2.0-dev.1) (2026-02-09)


### Features

* Add public packageMetadata to `ResourcePatchContext` ([b2e7df8](https://github.com/MorpheApp/morphe-patcher/commit/b2e7df87c5b40a73c654e9d618d84d6d6ede77ac))

## [1.1.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.1.0...v1.1.1) (2026-02-04)


### Bug Fixes

* Resolve 'this' class type can match using 'contains' semantics ([#43](https://github.com/MorpheApp/morphe-patcher/issues/43)) ([8aff750](https://github.com/MorpheApp/morphe-patcher/commit/8aff7503fbee7752c48064fca5bd55030177143e))

## [1.1.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.1.0...v1.1.1-dev.1) (2026-02-04)


### Bug Fixes

* Resolve 'this' class type can match using 'contains' semantics ([#43](https://github.com/MorpheApp/morphe-patcher/issues/43)) ([8aff750](https://github.com/MorpheApp/morphe-patcher/commit/8aff7503fbee7752c48064fca5bd55030177143e))

# [1.1.0](https://github.com/MorpheApp/morphe-patcher/compare/v1.0.1...v1.1.0) (2026-02-02)


### Features

* Extend `methodCall` defining class/name to `Fingerprint`, add additional defining class comparison methods ([#38](https://github.com/MorpheApp/morphe-patcher/issues/38)) ([2a7b618](https://github.com/MorpheApp/morphe-patcher/commit/2a7b6185fb47a2f2d5ec1bfda2d03b8a17f75de7))


### Performance Improvements

* Add methods to find all classes by String ([dcb13f3](https://github.com/MorpheApp/morphe-patcher/commit/dcb13f37a02b23735cc8fa0116aea7a0ace61954))

# [1.1.0-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.0.2-dev.1...v1.1.0-dev.1) (2026-02-01)


### Features

* Extend `methodCall` defining class/name to `Fingerprint`, add additional defining class comparison methods ([#38](https://github.com/MorpheApp/morphe-patcher/issues/38)) ([2a7b618](https://github.com/MorpheApp/morphe-patcher/commit/2a7b6185fb47a2f2d5ec1bfda2d03b8a17f75de7))

## [1.0.2-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.0.1...v1.0.2-dev.1) (2026-01-22)


### Performance Improvements

* Add methods to find all classes by String ([dcb13f3](https://github.com/MorpheApp/morphe-patcher/commit/dcb13f37a02b23735cc8fa0116aea7a0ace61954))

## [1.0.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.0.0...v1.0.1) (2026-01-10)


### Bug Fixes

* Allow `matchAfterWithin()` to be used on the first filter ([2fe26bc](https://github.com/MorpheApp/morphe-patcher/commit/2fe26bcea7a2b63cc9240c234744b2fd4cb5288a))

## [1.0.1-dev.1](https://github.com/MorpheApp/morphe-patcher/compare/v1.0.0...v1.0.1-dev.1) (2026-01-08)


### Bug Fixes

* Allow `matchAfterWithin()` to be used on the first filter ([2fe26bc](https://github.com/MorpheApp/morphe-patcher/commit/2fe26bcea7a2b63cc9240c234744b2fd4cb5288a))

# 1.0.0 (2025-12-11)


### Features

* Add methodCall and fieldAccess filters from Reference objects ([d7f6ac2](https://github.com/MorpheApp/morphe-patcher/commit/d7f6ac2039f9c11c10b49231448a80c3032478ed))
* First release ([5fc0c46](https://github.com/MorpheApp/morphe-patcher/commit/5fc0c46599fc9e3365be574aef0cc7512285fb62))
