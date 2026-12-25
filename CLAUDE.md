# Skuare

Companion app for Casio G-Shock watches over BLE, built with Kotlin Multiplatform and Compose
Multiplatform for Android and iOS. The app is offline by design: there are no networking
dependencies, and none should be added.

## Commands

- `./gradlew check` runs the lint and build checks, `./gradlew allTests` runs the tests. CI runs
  both on every push and pull request.
- iOS targets only build on macOS. Elsewhere Gradle skips them with a warning.

## Layout

Two Gradle modules. `kasio` is the protocol library, package `xyz.d1n0.kasio`, with no UI, no
database and no display text. `composeApp` is the app, UI included, and depends on `kasio`.

- `kasio/src/commonMain/.../kasio/constant`: protocol constants (opcodes, bitmasks, lookup tables)
- `kasio/src/commonMain/.../kasio/model`: packet models and the watch model definitions
- `kasio/src/androidMain`, `kasio/src/iosMain`: platform entry points that create a watch, e.g.
  `watchBluetoothDevice` and `WatchPeripheral(identifier)`
- `kasio/src/commonTest`: protocol tests, including the packet tests with captured bytes
- `composeApp`, all paths below:
- `commonMain/.../connection`, `commonMain/.../sync`: the app's connection handling and background sync
- `commonMain/.../data`: Room database, DAOs, migrations and repositories
- `commonMain/.../ui`: shared Compose UI
- `androidMain`, `iosMain`: platform actuals only. Android background sync (Companion Device
  Manager) lives in `androidMain/.../sync`
- `composeApp/schemas`: Room schema exports, generated, never edited by hand
- `research/`: notes from reading BLE captures of the official app
- `data/`: Go scripts and CSVs that generate kasio's timezone lookup tables (`constant/*Data.kt`)
  and the app's city name resources

## The protocol is reverse-engineered

- Opcodes, byte offsets, bitmasks and packet layouts come from captures of the official app and
  from GShockAPI. They are facts about the watch, not style choices. Don't rename, reorder,
  "simplify" or deduplicate raw bytes unless a capture or a test supports the change.
- Unknown bytes are kept as they were captured and commented as unknown. Don't guess a meaning.
- The watch model is decided only by the advertised BLE name (`WatchModel.fromAdvertisedName`).
  The name from opcode `0x23` is set by the user and can be anything.
- Round and analog watches (GA-B2100 and its siblings) are supported, not only squares.
- A change to a packet model needs a test in `kasio/src/commonTest` using bytes from a real capture, and a
  note in `research/` when it records a new finding.

## Kotlin Multiplatform conventions

- Put code in `commonMain` unless it needs a platform API. Keep actuals thin.
- Prefer an interface implemented per platform, wired through Koin, over `expect class`.
  `-Xexpect-actual-classes` is enabled only because Room generates the actual for
  `SkuareDatabaseConstructor`.
- UI is shared with Compose Multiplatform. Don't write a separate native UI per platform.
- Libraries in use: Kable for BLE, Room with the bundled SQLite driver, Koin for injection, Kermit
  for logging, moko-permissions, kotlinx-datetime, coroutines and Flow. Compose Multiplatform resources hold
  the UI text. Don't suggest swapping
  them (for example Room for SQLDelight).
- Check the standard library before adding a dependency or an expect declaration: `kotlin.time`
  has `Clock` and `Instant`, and kotlinx-datetime 0.8 no longer ships them.
- Tests go in `commonTest` with `kotlin.test` and `kotlinx-coroutines-test`, so they run without a
  device. The two exceptions are in `androidUnitTest`: `KoinModulesVerifyTest`, because Koin's
  `verify()` reads constructors by reflection, which is JVM only, and `RightToLeftLayoutTest`,
  because Compose UI tests need Robolectric on the JVM.
- `kasio` uses AGP 9's KMP library plugin (`com.android.kotlin.multiplatform.library`) and
  targets Android, `iosArm64`, `iosSimulatorArm64`, `iosX64` and `macosArm64`. Kable is an
  `implementation` dependency of `kasio`: keep Kable types out of its public API.
- `composeApp` still uses `androidTarget()` and the Android application plugin. Moving the app to
  the AGP 9 module split is a known, deliberately postponed task, not a bug to flag.
- The app can't see `kasio`'s `internal` declarations. Make a declaration public only when the
  app needs it, and mark APIs that can make kasio assume the wrong watch with `@DelicateKasioApi`.
  Don't use `-Xfriend-paths`.

## Database

- Every schema change needs a version bump, a migration next to the existing ones in
  `data/database`, the new exported schema JSON in `composeApp/schemas`, and a migration test.

## Translation

- UI text comes from string resources, never from code: `composeResources/values/strings.xml` in
  `commonMain`, read with `stringResource`, `pluralStringResource`, or `getString` outside
  composition. Translations go in `values-<lang>/`. `./gradlew check` runs `checkUiStrings` (literal
  text in `ui/`, previews exempt, a line ending in `// i18n-ignore` for text that must stay) and
  `checkTranslations` (keys, placeholders and declared languages), see
  `gradle/i18n-checks.gradle.kts`.
- Positional placeholders only (`%1$s`, `%1$d`), plurals for counts, no concatenation or
  `joinToString` in shown text (`joinLocalized` for lists). Write an apostrophe as a plain `'` in
  `composeResources`. Android's own `res/values/strings.xml` (app name, notification texts) uses
  Android escaping (`\'`).
- `kasio` holds no display text. Enum labels, error messages and city names live in `ui/text`.
  Validation errors are typed (`ValidationException`) and shown through `userMessage`, `require()`
  messages stay English for logs.
- Dates go through `LocaleFormatter` (`LocalLocaleFormatter` in the UI), never a hand-built English
  format.
- Not translated: what the watch shows or is sent (`Timezone.cityName` and `cityCode`, reminder
  titles, the `0x23` name), watch model and advertised names, logs, and `DateFormat`'s `MM.DD`
  patterns. The city names the app shows are translated, the bytes sent to the watch never are.
- `home_timezones.xml` and `world_timezones.xml` are generated by the scripts in `data/` from the CSVs
  there, never edited by hand. Translate them in `values-<lang>/`.
- A new language needs `composeResources/values-<lang>/`, Android's `res/values-<lang>/strings.xml`,
  `res/xml/locales_config.xml`, `CFBundleLocalizations` in `iosApp/iosApp/Info.plist` and
  `knownRegions` in `iosApp/iosApp.xcodeproj/project.pbxproj`. The contributor guide,
  TRANSLATING.md, walks through it, keep it in step with these rules.
- City names seeded from Unicode CLDR need the notice in THIRD_PARTY_NOTICES.md.

## Style

- Tabs for indentation, official Kotlin code style.
- Conventional commit subjects (`feat:`, `fix:`, `refactor:`, `docs:`, `test:`, `build:`,
  `chore:`). `scripts/store-changelog.sh` lists `feat` subjects in the F-Droid and Play changelog
  (any `fix` commits become one "Bug fixes" line), and `scripts/github-release-notes.sh` groups
  `feat`, `fix` and `refactor` subjects for the GitHub release, so those must read as user-facing
  notes.
- Commits that change `kasio` use the `kasio` scope (`feat(kasio):`, `fix(kasio):`,
  `refactor(kasio):`), with `!` if they break kasio's API (`refactor(kasio)!:`). Keep app and
  kasio changes in separate commits where possible. kasio's GitHub release notes are generated
  from these commits, there is no changelog file. The app's notes leave out `feat(kasio):` and
  `refactor(kasio):` subjects, the store changelog skips `feat(kasio):`, and `fix(kasio):` counts
  in both.
