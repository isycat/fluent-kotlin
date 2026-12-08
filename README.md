# fluent-kotlin

[Project Fluent](https://projectfluent.org) (`.ftl`) for Kotlin Multiplatform: a spec-conformant parser, an
allocation-free runtime, CLDR plural rules, and a Gradle plugin that turns `.ftl` files into typed Kotlin
accessors, either **baked** (one language compiled into code) or **live** (load and switch languages at
runtime).

| Module | What it is |
|---|---|
| `fluent-core` | Parser, AST, `FluentBundle`, `FluentLocalization`, plural rules, number formatting. JVM, JS, wasmJs, wasmWasi, and Kotlin/Native (Linux, Windows, macOS, iOS, tvOS, watchOS, Android native). No dependencies. |
| `fluent-compose` | Optional. `LocalizedState<S>`: the current language's strings in Compose snapshot state. Same targets as `fluent-core` except wasmWasi and Android native (not published for Compose). |
| `fluent-codegen` | Generates the accessor object from `.ftl` sources (JVM). |
| `fluent-gradle-plugin` | `com.isycat.fluent`: runs the codegen in your build and wires the output into your source set. |

## Setup

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://repo.isycat.com")
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.isycat.com") { content { includeGroupAndSubgroups("com.isycat") } }
    }
}
```

```kotlin
// build.gradle.kts
plugins {
    kotlin("multiplatform") version "2.3.10"
    id("com.isycat.fluent") version "<version>"
}

fluent {
    bundles.register("strings") {           // generates object Strings
        packageName.set("com.example.l10n")
        locale.set("en")                     // reference locale: its messages define the accessors
        mode.set(FluentMode.LIVE)            // or FluentMode.BAKED (import com.isycat.fluent.codegen.FluentMode)
    }
}
```

Sources live in `src/fluent/strings/<locale>/*.ftl` (any depth; set `sourceDir` to change it). The plugin
adds `com.isycat:fluent-core` to `commonMain` (or `main` for JVM/Android/JS projects).

## Generated accessors

```ftl
welcome = Welcome back, { $player }!
lives = { $count ->
    [0] Game over
    [one] One life left
   *[other] { $count } lives left
}
menu-start = Start
    .tooltip = Start a new game
```

```kotlin
Strings.welcome(player = "Ada")      // "Welcome back, Ada!"
Strings.lives(3)                     // "3 lives left"
Strings.menuStartTooltip()           // attributes become <message><Attribute>()

val line = StringBuilder()
Strings.lives(line, 3L)              // appends; no allocation (Long and Double overloads)
```

Variables used as numbers (plural selectors, `NUMBER()`) are typed `Number`, others `Any` (strings,
`FluentValue`s, anything with `toString()`). Every accessor has a `String` version and a `StringBuilder`
version. `Strings.Ids` holds the message ids as constants.

**Live mode** embeds every locale's sources and reads them through `Strings.localization`:

```kotlin
Strings.localization.setLocales("de", "en")   // German, falling back to English per message
Strings.localization.addListener { redrawUi() }
```

Replace `Strings.localization` to load files from elsewhere (`embedResources.set(false)` stops embedding).

**Baked mode** compiles one locale into straight-line Kotlin: no parser, no lookups and nothing to load at
runtime. Every part that does not depend on arguments (text, terms, literals, messages without
variables) is evaluated at build time by the runtime itself, so the output is exactly what live mode prints.
`-Pfluent.bake=de` bakes German into every bundle for one build, e.g. for per-language release builds.
Baked mode supports `NUMBER()` and `DATETIME()`; custom functions need live mode.

Both modes generate the same signatures, so switching modes needs no code changes. Generated objects reuse
buffers: format from one thread at a time.

**Swappable mode** (`FluentMode.SWAPPABLE`) generates one interface plus interchangeable implementations:

```
interface Strings            // a function per message, plus `locale`
class StringsEn : Strings    // one compiled class per locale: no parsing, no allocation
class StringsDe : Strings    // messages missing from a translation are compiled in from the reference locale
class StringsLive : Strings  // over a FluentLocalization: load .ftl at runtime, hot reload, user-supplied packs
```

```kotlin
var strings: Strings = StringsEn()
strings = StringsDe()                                    // swap the language
strings = StringsLive.embedded(listOf("fr", "en"))       // or the runtime loader
strings = StringsLive(FluentLocalization(listOf("xx"), myPackLoader))
```

Code depends only on `Strings`. A translation may use fewer variables than the reference message, never more
(that fails the build).

Pick the class at runtime by tag, without reflection (works on Native and in the browser):

```kotlin
Strings.locales                          // ["en", "de"]: what this build compiled in
strings = Strings.forLocale("de-AT") ?: StringsEn()   // tries de-AT, then de; null when not shipped
```

Ship only some languages by listing them; the reference locale is always included, and the live class embeds
the same list:

```kotlin
bundles.register("strings") {
    mode.set(FluentMode.SWAPPABLE)
    locale.set("en")
    locales.set(listOf("de", "fr"))      // unset: every locale directory
}
```

`-Pfluent.locales=de,fr` does the same for one build. The accessors and the runtime read the same `.ftl`
files.

## Compose

`com.isycat:fluent-compose` holds the current strings in snapshot state, so composables that read them redraw
when the language changes, with no CompositionLocal or `remember` at call sites:

```kotlin
object CurrentStrings : LocalizedState<Strings>(StringsEn())

@Composable fun Lives(n: Int) = Text(CurrentStrings.value.lives(n))

CurrentStrings.value = Strings.forLocale("de") ?: StringsEn()   // readers recompose
CurrentStrings.follow(liveStrings.localization)                 // a StringsLive switching locales itself
```

It depends only on `fluent-core` and Compose's runtime (`google()` must be among your repositories, as for
any Compose project). `fluent-core` has no Compose dependency.

## Runtime API

```kotlin
val bundle = FluentBundle("en-US")
bundle.addResource(ftlSource)                         // returns syntax errors, never throws
bundle.format("lives", FluentArgs.of("count" to 3))  // "3 lives left"

// Hot path: keep the pattern, reuse args and the output builder.
val lives = bundle.getMessage("lives")!!.value!!
val args = FluentArgs()
val formatter = bundle.newFormatter()                 // one per thread
args.clear()["count"] = 3                             // typed setters store numbers unboxed
formatter.formatTo(out, lives, args)
formatter.formatTo(frameText, lives, args)            // any Appendable, e.g. a game's own text buffer
```

`FluentLocalization(locales, loader)` chains bundles with per-message fallback, switches locales atomically
and hands out `FluentMessageHandle`s (`localization.message("lives")`) that cache their lookup until the next
switch; `handle.formatTo(out, args)` takes a `StringBuilder` or any `Appendable`.

Tools that check `.ftl` files can walk the AST from `FluentParser`: `message.variableNames()` and
`pattern.variableNames()` give the variables a message, attribute or variant uses. `useIsolating` is set per
bundle (or per `FluentLocalization`), e.g. on only for right-to-left languages. Custom functions are
`FluentFunction`s passed to the bundle; application values that format themselves (or match variant keys,
e.g. grammatical gender) implement `FluentValue`.

Behaviour follows fluent.js: Unicode isolation marks around placeables (`useIsolating`, on by default),
`{$var}`-style fallbacks with errors reported to an optional list, cycle detection, and a cap of 100
expanded placeables per format.

## Performance

- Parsing happens once; bundles compile the AST into a resolved form (cached references, `NUMBER()` options
  built once, plural keys pre-mapped).
- Formatting into a `StringBuilder`, or any other `Appendable`, allocates nothing for strings, integers,
  decimals, plural and ordinal selection, terms, message references and `NUMBER()`, whether through a
  bundle's pattern or a localization's handle, with `FluentArgs` cleared and refilled through the unboxed
  `Int`, `Long`, `Float` and `Double` setters. `AllocationTest` asserts this by counting the bytes the
  thread allocates over hundreds of thousands of formats.
- `FluentFormatter.stats` counts patterns, placeables, calls and plural selections, so tests and benchmarks
  measure work rather than time.

## Locale data

- Plural rules: CLDR 49 cardinal and ordinal rules for every CLDR locale, generated into Kotlin by
  `tools/gen_plural_rules.py` (`python3 tools/gen_plural_rules.py plurals.json ordinals.json >
  fluent-core/src/commonMain/kotlin/com/isycat/fluent/PluralRulesData.kt`).
- Number symbols: decimal and grouping separators, grouping sizes (e.g. Indian 12,34,567), minimum
  grouping digits, minus sign, and percent and currency placement for every CLDR locale, generated by
  `tools/gen_number_symbols.py` from cldr-numbers-full. Latin digits everywhere; unknown locales fall back to
  their parent, then English. Currency symbols cover the major currencies; others show their ISO code.
- `DATETIME()` prints ISO 8601 dates from epoch milliseconds. Pass `FluentValue`s or register your own
  `DATETIME` for localized dates.

## Building

```sh
./gradlew build                           # all targets; tests on JVM, Node (JS, wasm) and the host's native target
./gradlew --project-dir example build     # the example consumer (composite build)
./gradlew -Pfluent.native=false build     # skip Kotlin/Native targets
```

The public API of `fluent-core` and `fluent-compose` is recorded in each module's `api/` directory; `check`
fails when it changes. After an intended change, run `./gradlew updateLegacyAbi` and commit the dump.

The parser is checked against every reference fixture of the Fluent specification
(`fluent-core/src/jvmTest/resources/fixtures`, Apache-2.0, Mozilla).

## Publishing

`.github/workflows/publish.yml` publishes all modules to `https://repo.isycat.com`:

- automatically on tags `release-<version>` (`release-1.2.0`, `release-1.2.0-rc1`, `release-1.3.0-SNAPSHOT`);
- manually from the Actions tab with a version, an optional commit, and public or private
  (`https://repo.isycat.com/private`).

It needs the `ISYCAT_REPO_MASTER_TOKEN` Actions secret.

## License

Apache-2.0
