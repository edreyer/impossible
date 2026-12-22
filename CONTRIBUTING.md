# Contributing

Rules for code, tests and documentation are in [AGENTS.md](AGENTS.md); they hold for
people and for coding agents. Releases go to Maven Central, and [RELEASING.md](RELEASING.md)
has the steps.

```sh
./gradlew allTests   # every target this machine can run
./gradlew build
```

## Build and checks

The library is Kotlin Multiplatform, built with Kotlin **2.5**, a **Java 17**
toolchain for the JVM target, and the Gradle wrapper. Java 17 is the floor: the JVM
artifacts contain Java 17 bytecode and use only the JDK 17 API, the JVM tests run on
JDK 17, and the artifacts run on JDK 17 and later. Gradle downloads JDK 17 when it is
not installed. Targets:

| Target | Tests |
| --- | --- |
| `jvm` | `./gradlew jvmTest` |
| `js` (browser and Node.js) | `./gradlew jsNodeTest`; browser tests are disabled because they would need a local browser |
| `wasmJs` (browser and Node.js) | `./gradlew wasmJsNodeTest`; browser tests are disabled, as for `js` |
| `macosArm64`, `iosArm64`, `iosSimulatorArm64` | `./gradlew macosArm64Test iosSimulatorArm64Test`; Apple targets build only on macOS |

Every pull request runs the [Checks](.github/workflows/checks.yml) workflow:
detekt, the JVM, JS and Wasm tests with a coverage floor on a Linux runner, and the macOS
and iOS simulator tests on macOS. A separate [Workflow lint](.github/workflows/workflow-lint.yml)
workflow runs [actionlint](https://github.com/rhysd/actionlint) over the workflow files, so a
broken `checks.yml`, which GitHub would otherwise skip without running a single job, fails
visibly. The same checks run locally:

| Check | Command |
| --- | --- |
| Lint and formatting ([detekt](https://detekt.dev) with ktlint's rules) | `./gradlew detekt`; `./gradlew detekt -PdetektAutoCorrect` fixes formatting |
| Coverage ([Kover](https://github.com/Kotlin/kotlinx-kover)), at least 90% of lines | `./gradlew koverVerify`; `./gradlew koverHtmlReport` writes `build/reports/kover/html` |
| Binary compatibility (the Kotlin Gradle plugin's [ABI validation](https://kotlinlang.org/docs/gradle-binary-compatibility-validation.html)) | `./gradlew checkKotlinAbi`; `./gradlew updateKotlinAbi` rewrites the dumps |
| Workflow files ([actionlint](https://github.com/rhysd/actionlint)) | `actionlint` from the repository root |

The settings shared by the three multiplatform modules (targets, toolchain, JVM bytecode
level, explicit API mode, ABI validation, group and version) live in one convention plugin,
[build-logic/src/main/kotlin/impossible.kotlin-library.gradle.kts](build-logic/src/main/kotlin/impossible.kotlin-library.gradle.kts).
Each of them applies `id("impossible.kotlin-library")` and declares only its own
dependencies. The JVM-only `impossible-jackson` applies
[impossible.jvm-library](build-logic/src/main/kotlin/impossible.jvm-library.gradle.kts)
instead, which shares the group, version and JDK floor through `ImpossibleBuild`. Both apply
[impossible.publishing](build-logic/src/main/kotlin/impossible.publishing.gradle.kts), which
adds the Maven Central POM, the Dokka javadoc jars and signing.

[config/detekt/detekt.yml](config/detekt/detekt.yml) lists this repository's changes
to detekt's defaults, each with its reason.

All modules compile in Kotlin's
[explicit API mode](https://kotlinlang.org/docs/api-guidelines-simplicity.html#use-explicit-api-mode):
every declaration visible outside the module states its visibility (`public`,
`internal` or `private`) and every public function or property states its type,
so nothing becomes public API by default. A missing modifier fails compilation.

Each module's public API is recorded in its `api/` folder: a `.api` file for the JVM
and a `.klib.api` file for the JS, Wasm and native targets. `checkKotlinAbi` fails when the
compiled API differs from those files, so every addition, removal or signature change
shows up in review as a diff to them. After an intended API change, run
`./gradlew updateKotlinAbi` and commit the updated files with the change. The
validation is an experimental Kotlin Gradle plugin feature, built in, with no extra
dependency.

Common code lives in `src/commonMain` and `src/commonTest`; it uses no JDK types,
so validation behaves the same on every platform. Every dependency and plugin version
is declared once in [gradle/libs.versions.toml](gradle/libs.versions.toml) (the npm
package below is the exception, declared in the build script), and
[Dependabot](.github/dependabot.yml) proposes all updates together in one weekly pull
request. Versions are listed only there, not here, so this page cannot fall behind.

## Documentation

| Page | Holds | Checked by |
| --- | --- | --- |
| [README.md](README.md) | What the library is, in a few minutes | `TutorialSnippetsTest`, for blocks marked `<!-- checked -->` |
| [Quick start and tutorial](docs/tutorial/README.md) | How to use it, step by step | `TutorialSnippetsTest`, every Kotlin block |
| [Recipes](docs/recipes/README.md) | How to use it with a framework | reading, except where the recipe says otherwise |
| [Reference](docs/reference.md) | Every type, rule and error | `TutorialSnippetsTest`, for blocks marked `<!-- checked -->` |

## Dependencies

- [Arrow Core](https://github.com/arrow-kt/arrow), an API
  dependency because `Raise` appears in the public signatures.
- [kotlinx-datetime](https://github.com/Kotlin/kotlinx-datetime), an API
  dependency for `LocalDate`. `Clock`, `Instant` and `Duration` come from the
  standard library's `kotlin.time`.
- [bignum](https://github.com/ionspin/kotlin-multiplatform-bignum), an
  implementation dependency behind `Decimal`.
- [@js-joda/timezone 2.23.0](https://www.npmjs.com/package/@js-joda/timezone), an npm
  dependency of the JS and Wasm targets only that gives `TimeZoneId`
  the IANA database there. It is the newest release compatible with the `@js-joda/core`
  version kotlinx-datetime uses. The library
  loads the full database, about 730 KB minified (about 40 KB gzipped), so every JS and
  Wasm bundle that depends on the library carries it, even one that never uses
  `TimeZoneId`.
- [kotest-property](https://kotest.io/docs/proptest/property-based-testing.html) 6.x,
  an API dependency of `impossible-testing` only; the library itself does not use it.
  That module's tests also use kotlinx-coroutines-test to run suspending checks.
- [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization), an
  dependency of `impossible-serialization` only: core as an API dependency, and JSON
  inside, to report everything that is wrong with a document.
- [Jackson](https://github.com/FasterXML/jackson-databind) databind 3.x, an API
  dependency of `impossible-jackson` only. Its tests also use jackson-module-kotlin,
  which the module itself does not need.
- Build tooling only, not shipped: [detekt](https://detekt.dev) with its
  ktlint rules (a detekt 2 pre-release, built on the Kotlin 2.4 compiler), and
  [Kover](https://github.com/Kotlin/kotlinx-kover) for coverage.
