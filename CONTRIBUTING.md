# Contributing to Skuare

Thanks for helping. Skuare is a small project with one maintainer, so this guide keeps to what you
need to get a change merged. The detailed rules already live in other files, and this guide links
to them rather than repeating them.

## Ways to help

- **Test a watch.** If you own a model marked Untested or Community tested in the
  [README](README.md#compatibility), or a G-Shock that isn't listed, open a
  [watch test report](https://github.com/DinoLeung/skuare/issues/new?template=watch_report.yml).
  A report that something doesn't work is just as useful.
- **Report a bug** with the [bug report](https://github.com/DinoLeung/skuare/issues/new?template=bug_report.yml)
  form.
- **Translate.** No Kotlin needed, see [TRANSLATING.md](TRANSLATING.md).
- **Pick up an open item.** The [open issues](https://github.com/DinoLeung/skuare/issues), the
  README's Roadmap and the notes in [`research/`](research) list known open work.
- **Suggest a feature** with the
  [feature request](https://github.com/DinoLeung/skuare/issues/new?template=feature_request.yml)
  form. Skuare is offline by design, so features that need a server or an account are out of scope.

## Before you start

For anything bigger than a typo or a one-line fix, open an issue first and say what you plan to
do, so the work doesn't clash with something already in progress. Then open a pull request that
says `Closes #<issue>`.

## Set up

- JDK 21 (what CI uses).
- The Android SDK with the platform set by `android-compileSdk` in
  [`gradle/libs.versions.toml`](gradle/libs.versions.toml). Android Studio installs it and writes
  `local.properties` for you. Without Android Studio, create `local.properties` with
  `sdk.dir=/path/to/Android/sdk`. The file is git-ignored.
- For iOS: macOS with Xcode. Open `iosApp/iosApp.xcodeproj`. To run on a device, put your own
  team in `TEAM_ID` in `iosApp/Configuration/Config.xcconfig` and don't commit that change. On other
  systems Gradle skips the iOS targets with a warning.
- Go, only if you change the time zone tables or city names in [`data/`](data). Each script says
  at its top how to run it.

The app talks to a real watch over Bluetooth, so an emulator can only show the UI. Test watch
features on a phone.

## Build and test

```
./gradlew check      # lint, translation checks and build checks
./gradlew allTests   # unit tests in commonTest, no device needed
```

Both run across the two Gradle modules: `kasio`, the protocol library, and `composeApp`, the app.
CI runs both on every push and pull request. If you fork the repo, enable Actions on your fork
to see the same result on your branch before you open a pull request.

### kasio's public API

The files in [`kasio/api/`](kasio/api) list everything public in kasio, for Android and for the
Apple targets. They are generated, and `./gradlew check` fails when the code no longer matches
them. If you meant to change the API, update them and commit the result with your change:

```
./gradlew :kasio:updateKotlinAbi
```

Read the diff before you commit it. A removed or changed line usually means the change breaks code
that uses kasio. If you didn't mean to change the API, fix the code instead, for example by making
a new declaration `internal`.

## Rules worth knowing

[CLAUDE.md](CLAUDE.md) holds the project's conventions. It is written for coding agents but reads
as a guide for people too: the source layout, the Kotlin Multiplatform conventions, the database
rules and the translation rules. The ones most often missed:

- **The protocol is reverse-engineered.** Opcodes, byte offsets and packet layouts come from
  captures of the official app. Don't change raw bytes without a capture or a test that supports
  it, and keep unknown bytes as they are. The protocol code is in `kasio`. A packet model change
  needs a test in `kasio/src/commonTest` with bytes from a real capture, and a note in [`research/`](research) when it records a new finding.
- **No networking dependencies.** The app is offline by design.
- **No text in code.** UI text comes from string resources, see the Translation section of
  CLAUDE.md. `./gradlew check` fails on hard-coded text in `ui/`.
- **Database changes** need a version bump, a migration, the exported schema in
  `composeApp/schemas` (generated, never edited by hand) and a migration test.
- **Style:** tabs for indentation, official Kotlin code style.

## Commits and pull requests

- Commit subjects follow [Conventional Commits](https://www.conventionalcommits.org/): `feat:`,
  `fix:`, `refactor:`, `docs:`, `test:`, `build:`, `chore:`.
- The store changelog lists each `feat` subject and adds one "Bug fixes" line for all `fix`
  commits. The GitHub release notes list `feat`, `fix` and `refactor` subjects. So write them as a
  user would read them, e.g. `feat: add German` or
  `fix: keep the alarm time when the watch disconnects`. Changes to the protocol library use the
  `kasio` scope, e.g. `fix(kasio): ...`, and kasio's release notes list only those. Mark a change
  that breaks kasio's API with `!`, e.g. `refactor(kasio)!: ...`, and keep app and kasio changes in
  separate commits where you can.
- One topic per pull request, small enough to review in one sitting.
- Fill in the pull request template: what changed, how you tested it, and on which watch.
- Pull requests are reviewed by the maintainer, with help from CodeRabbit. The maintainer may ask
  for changes or decline a change that doesn't fit the project.

If you use a coding agent, it should pick up CLAUDE.md and the skills in `.agents/`. Say in the
pull request what you checked yourself, for example that you tried it on a watch.

## License

Skuare is licensed under the [GNU GPL v3](LICENSE). By contributing you agree that your
contribution is licensed under the same terms.
