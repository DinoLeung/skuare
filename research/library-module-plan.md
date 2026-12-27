# Library module plan

Plan to split `composeApp/src/commonMain/kotlin/xyz/d1n0/lib` into its own Gradle module,
**kasio**, that the app depends on, so developers who don't want the app can use the protocol code
in their own projects. Written 2026-12-10, decisions taken the same day, nothing is implemented
yet.

## Summary

- `lib` is already close to standalone: 74 files, about 14.2k lines, no Compose, no Room, no
  resources and no moko. It holds no display text, which is the hard part of most splits and is
  already done.
- It reaches into the app in three places: the app's `Log`, a Koin `inject()` in `Watch`, and
  `WatchConnectionManager`, which uses the database, the repository and the sync notifier.
- `internal` is module-scoped in Kotlin, so a few internal symbols the app and its tests use
  must become public, see [`internal` across modules](#internal-across-modules).
- One repository with several Gradle modules. Protocol and app changes usually land together.

## Decisions

| Topic            | Decision |
|------------------|----------|
| Name             | kasio, Maven coordinates `xyz.d1n0:kasio`, package `xyz.d1n0.kasio` (renamed from `xyz.d1n0.lib`). The name's closeness to Casio is not a concern, GShockAPI has used Casio's names for years. |
| License          | GPL-3.0-only for now. Revisit before Skuare's first iOS release, see [License](#license). |
| Demo watch       | `DemoWatch` and `Watch.demo` stay in kasio and become public. Moving them to the app would need a transport interface under `Watch`, which isn't worth the work. |
| Custom models    | `useStoredAdvertisedName` becomes public behind `@DelicateKasioApi`: it overrides the advertised name the model comes from, and a wrong name fails silently. `useCustomModel` becomes plain public, describing an unknown watch is its normal use and misuse throws. `shouldSwitchToCustomModel` stays internal. |
| Kable            | Not exposed in kasio's public API, see [Wrapping Kable](#wrapping-kable). |
| Logging          | A singleton like today's `object Log`, holding `var logger: Logger` (Kermit, tag `kasio`). Users assign their own `Logger`, or change its writers and severity. Kable's own logs are routed into it. |
| Platforms        | `android`, `iosArm64`, `iosSimulatorArm64`, `iosX64`, `macosArm64`. `iosX64` added 2026-12-27, see [Platforms](#platforms). JVM, JS and wasmJs once someone asks. |
| API checks       | No explicit API mode. Kotlin's ABI validation from `kasio-0.1.0` on, with the API dump committed, so every API change shows in the pull request diff. |
| Distribution     | Maven Central, decided 2026-12-27, replacing source only. A composite build still works. No JitPack, it builds on Linux only, so it has no Apple targets. |
| Release notes    | GitHub releases, generated from `kasio` scoped commits, decided 2026-12-27. No changelog file. |
| Versions, tags   | kasio has its own semantic version, tagged `kasio-x.y.z`. App tags stay as they are (`x.y.z`, `x.y.z-rcN`). |
| Commit subjects  | Library commits use the `kasio` scope: `feat(kasio):`, `fix(kasio):`, `refactor(kasio):`. The store changelog skips `feat(kasio):`, see [Tags and changelogs](#tags-and-changelogs). |
| Docs             | A kasio README, and `CLAUDE.md` and `CONTRIBUTING.md` updated for the two modules. |
| App release      | 0.2.1 doesn't ship before kasio. The app's next release is probably 0.3.0, as the project structure changes. |
| Who does what    | Kit Yeung's agent takes every branch, with a Mac for the iOS and macOS builds and tests. Dino Leung runs the device check in branch 5: the minified release APK with the demo watch and a real watch. |

## What `lib` depends on

Libraries, by import count in `lib`:

| Library                             | Use                                               |
|-------------------------------------|---------------------------------------------------|
| kotlinx-coroutines (incl. Flow)     | everywhere                                        |
| kotlinx-datetime                    | dates and time zones                              |
| Kable                               | BLE                                               |
| Kermit                              | through the app's `xyz.d1n0.Log`                  |
| Koin                                | only `Watch : KoinComponent`                      |
| kotlinx-io                          | only `IOException` in `Watch.kt`                  |

App code imported by `lib`:

| Import                                        | Where                                           |
|-----------------------------------------------|-------------------------------------------------|
| `xyz.d1n0.Log`                                | 11 files in `constant/`, `helper/`, `model/`, `connection/` |
| `xyz.d1n0.data.database.PairedWatch`          | `connection/WatchConnectionManager.kt`          |
| `xyz.d1n0.data.database.knownAdvertisedName`  | `connection/WatchConnectionManager.kt`          |
| `xyz.d1n0.data.repository.PairedWatchRepository` | `connection/WatchConnectionManager.kt`       |
| `xyz.d1n0.sync.WatchConnectionNotifier`       | `connection/WatchConnectionManager.kt`          |

Platform code: `androidMain/kotlin/xyz/d1n0/lib/connection/WatchBluetoothDevice.kt` is the only
platform file in `lib`. It is useful to library users and goes to kasio's `androidMain`.

## Untangling

1. **Logger.** kasio gets its own Kermit `Logger` (its own tag) instead of `xyz.d1n0.Log`, and
   users configure it.
2. **Koin.** `Watch` is a `KoinComponent` only for `val log: Log by inject()`. A library user
   who doesn't start Koin would crash on the first log call, and `Log` is an `object` anyway.
   Use the logger directly and drop Koin from kasio.
3. **`WatchConnectionManager`.** It is app policy: one connection shared by the UI and background
   sync, the stored paired watch lookup, the connection notification. Move it to the app with
   `ConnectionRegistry` and `initialNotificationName`, and move `WatchConnectionManagerTest`
   with it.

## `internal` across modules

After the split the app can't see kasio's `internal` declarations. These are used from outside
`lib` today:

| Symbol                                         | Used from                                    | Change |
|------------------------------------------------|----------------------------------------------|--------|
| `Watch.useCustomModel`                         | `ui/navigation/NavBarViewModel`, `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public |
| `Watch.useStoredAdvertisedName`                | `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public, `@DelicateKasioApi` |
| `shouldSwitchToCustomModel`                    | `sync/WatchSessionHandlerTest`               | Stays internal, the test's fake repeats the check |
| `DemoWatch`, `Watch.demo(DemoWatch)`           | the alarms, reminders, settings, timer and nav bar view model tests | Public. A fake watch for testing without hardware is useful to library users too. |

`initialNotificationName` moves to the app with the manager. The other internals (`_info`,
`_clocks`, `_alarms`, `_timer`, `_reminders`, `_clocksError`, `timeWriteFailure`,
`throwIfCallerCancelled`, `formatOffsetMinutes`, `HandAdjust.isReply`) are only used inside kasio
and stay internal.

Avoid `-Xfriend-paths` to keep the old visibility, it hides the API boundary the split is for.

## Wrapping Kable

kasio keeps Kable as an `implementation` dependency, so Kable updates (still 0.x) don't break
kasio users. The Kable types in kasio's public API today:

- `Watch(peripheral: Peripheral, ...)` and `Watch.idOf(peripheral)`
- `Watch.scanner`, a Kable `Scanner` whose advertisements the pairing screen reads
- `Watch.state`, a `StateFlow` of Kable's `State`
- Kable's `NotConnectedException`, which callers catch

The app imports Kable in 13 files today (pairing, nav bar, sync, error messages, and two sync
tests), mostly for `Peripheral`, `State` and `NotConnectedException`. They move to kasio's types.
The app can still use Kable directly for platform parts, e.g. turning the Companion Device
Manager's `BluetoothDevice` into a peripheral on Android, as long as kasio offers a way in that
doesn't need Kable types.

## Layout

```
skuare/
├── settings.gradle.kts   include(":composeApp", ":kasio")
├── kasio/                KMP library: lib/**, its tests, WatchBluetoothDevice
│   └── build.gradle.kts  kotlinMultiplatform + com.android.kotlin.multiplatform.library
├── composeApp/           the app, implementation(projects.kasio)
├── research/             stays at the root, it documents the protocol
└── data/                 its scripts generate kasio's constant/*Data.kt tables and the app's XML
```

- kasio uses AGP 9's KMP library plugin from the start; `com.android.library` with KMP is
  deprecated on AGP 9. `composeApp` keeps `androidTarget()` and the application plugin, so the
  postponed AGP 9 split of the app stays a separate task.
- Set `group = "xyz.d1n0"` on kasio, so a composite build substitutes `xyz.d1n0:kasio` with the
  project.
- `./gradlew check` and `allTests` already run across modules, so CI needs no change. The i18n
  checks stay applied to `composeApp`.
- Move files with `git mv` in a commit of their own that leaves their contents unchanged, so
  `git log --follow` keeps their history, see branch 5.
- The iOS framework only needs `export(project(":kasio"))` if Swift code uses kasio types.
  `iosApp` only hosts the Compose view today.

## Platforms

Most of kasio (packets, constants, models) is plain Kotlin. Kable decides which platforms can
talk to a watch. Kable 0.46 publishes Android, iOS (arm64, simulator arm64, x64), macOS arm64,
watchOS, JVM, JS and wasmJs.

- **macOS arm64:** the same Bluetooth framework as iOS, expected to work. Like iOS, it only builds
  on macOS, so Linux CI skips it.
- **JVM:** Kable publishes a JVM artifact, not checked whether it has a working Bluetooth backend.
- **JS, wasmJs:** Web Bluetooth, Chromium browsers only, and the user picks the device in a
  browser dialog. kotlinx-datetime also needs its time zone database artifact there, because
  `Timezone.kt` calls `TimeZone.of`.
- **iosX64:** added 2026-12-27 (#154, #156), reversing the first decision to leave it out. On an
  Intel Mac the iOS simulator is x86_64, so without the target kasio's tests can't run there, only
  compile and link. Kotlin is phasing out Intel Apple targets, so remove it once Kotlin drops it,
  it is one line in `kasio/build.gradle.kts`.
- **watchOS:** left out, it is niche.

## Tags and changelogs

- `scripts/release-range.sh` finds the previous app release with `git describe --tags`, which
  would pick up a `kasio-x.y.z` tag. Add `--match '[0-9]*'`.
- `release.yml` only runs on `x.y.z` and `x.y.z-rcN` tags, so kasio tags don't start an app
  release.
- Keeping the app's tags unprefixed was chosen over renaming them to `skuare-x.y.z`. A rename would
  touch `release.yml` (tag filter and versionName check), `release-range.sh`,
  `github-release-notes.sh` and probably F-Droid's metadata for the app in its own repository,
  and the 16 existing tags would stay unprefixed anyway. Revisit if a third released thing comes.
- `store-changelog.sh` skips `feat(kasio):` subjects. App users don't care about library API
  changes, and a change they can see lands with its own app commit. `fix(kasio):` subjects still
  count towards the "Bug fixes" line, since a protocol fix usually fixes the app too.
  `github-release-notes.sh` keeps both, it already shows the scope (`**kasio:** ...`).
- kasio's release notes come from `scripts/github-release-notes.sh kasio`.

## License

Deferred until Skuare has an iOS release ready to ship. Notes for that time:

- GPL-3.0 section 10 forbids extra restrictions on what recipients may do. The App Store's terms
  restrict devices and passing the app on, and apps ship with FairPlay. The Free Software
  Foundation considers them incompatible. VLC was removed from the App Store in 2011 after one of
  its contributors complained, and returned in 2013 once its iOS code was relicensed (MPL-2.0 and
  GPL). The legal side is unsettled, GPL apps exist on the App Store. The practical risk is a
  complaint and a takedown.
- Only code someone else owns is a risk to the publisher. Kit Yeung has contributed code (18
  commits in the app, 5 of them in `lib`) and translations (10 commits). This affects Skuare's iOS
  release whether or not kasio exists.
- For kasio users the problem is larger: they own none of kasio, and a non-GPL app can't use it at
  all.
- Options then:

| Option                                   | App Store | Needs Kit Yeung's consent |
|------------------------------------------|-----------|---------------------------|
| A. Keep GPL-3.0-only                     | at risk   | no |
| B. GPL-3.0-only with an App Store exception (GPL-3.0 section 7 additional permission) | yes | yes, for existing code |
| C. MPL-2.0 for kasio, GPL-3.0 for the app (MPL-2.0 is GPL-compatible) | yes | yes, for `lib` |
| D. LGPL-3.0                              | at risk, and its relinking requirement is awkward with static iOS frameworks | yes |

  C fits "other developers use it in their own projects" best and keeps protocol fixes open. B
  covers Skuare's own iOS release if GPL stays. Any change needs Kit Yeung's agreement, so ask
  once for both kasio and the app.

## To do

One branch each, milestone "kasio library" on GitHub. Each branch below gives the issue title, the
labels, and what it waits for.

- Branch 0 doesn't depend on anything and can go in at any time.
- Branches 1–4 are refactors inside `composeApp`, no build changes, each proven by the existing
  tests. They don't depend on each other, but all of them touch `Watch.kt`, so one at a time.
  While `lib` is still in the app module, `internal` and Kable leaks don't fail the build, so
  their checks are greps. Branch 5 is where the compiler proves them.
- Branch 5 waits for 1–4, branch 6 for 5.
- Every branch is for Kit Yeung's agent, which has a Mac for the iOS and macOS builds and tests.
  Dino Leung runs the release APK device check in branch 5.

### Order against other plans

All of kasio lands on main before anything else (decided 2026-12-11), including the multiple
connected watches plan (#89–#91), the iOS app plan (#92–#98), and issues #39, #40 and #41. Work
on kasio is expected to start 2026-12-14 or 2026-12-15. The later work is written against kasio.

One exception, the user's call on 2026-12-12: the multiple connected watches branch 2 (#89) goes
in first. It replaces `SingleConnectionSlot` with `ConnectionRegistry` in `lib/connection`, so
branch 2 here moves `ConnectionRegistry.kt` and `ConnectionRegistryTest` instead, and branch 1
finds `single { Log }` in `UiModuleTest`'s setup too.

| Later work | What it finds once kasio is in |
|------------|--------------------------------|
| Multiple connected watches, branch 3 (#90) | The `Connecting` / `Syncing` / `Ready` status is built from kasio's connection state (branch 4), not Kable's `State` |
| Multiple connected watches, branch 4 (#91) | The `WatchConnectionNotifier` calls and the busy rule are app code |
| iOS app, branch 1 (#92, the spike) | The app still depends on Kable itself for `CentralManager.configure { stateRestoration = true }`, and kasio creates nothing in Kable before the first scan or watch, so the start-up order holds. Both hand-off options create the watch through kasio's iOS entry point from a peripheral identifier. If the spike needs something that entry point can't do, it changes in a kasio 0.x release |
| iOS app, branches 2 and 3 (#95, #93) | The picker and the pending connect create the watch from the accessory's UUID through kasio's iOS entry point, not as a Kable `Peripheral` |
| #39, #41 | Changes to `ReminderConfig`'s public API go into kasio's changelog. Fine while kasio is 0.x |
| #40 | `ConnectReason` is in `kasio/`, so the commit uses the `kasio` scope |

Branches 1–6 here make these changes inside kasio, so the later issues need their wording
updated only where they name a moved file or a Kable type.

### Branch 0: release scripts, `build/release-scripts-kasio`

"Keep kasio tags and features out of the app's release notes". Labels: `area: build`. Waits for
nothing.

- [ ] `scripts/release-range.sh`: `git describe --tags --match '[0-9]*'`, so a `kasio-x.y.z` tag
  is never the previous app release
- [ ] `scripts/store-changelog.sh`: skip `feat(kasio):` subjects. `fix(kasio):` still counts
  towards the "Bug fixes" line
- [ ] Check: with a throwaway `kasio-0.0.0` tag on a recent commit and a `feat(kasio):` commit on
  a scratch branch, both scripts print what they print without them

### Branch 1: logger, `refactor/kasio-logger`

"Give the protocol library its own logger and drop Koin from Watch". Labels: `area: protocol`.
Waits for nothing.

- [ ] A public singleton in `lib`, shaped like today's `object Log`, holding
  `var logger: Logger`: Kermit, tag `kasio`, the platform log writer by default. Library users
  assign their own `Logger`, or change its writers and minimum severity
- [ ] The 11 `lib` files that use `xyz.d1n0.Log` use it instead
- [ ] `Watch` is no longer a `KoinComponent`; `Watch.log` is the `lib` logger
- [ ] The app configures the `lib` logger at startup, so its lines still reach the same writers.
  `single { Log }` in `KoinApp.kt` stays only if app code still injects `Log`
- [ ] Tests: `DemoWatchTest`, `WatchConnectionManagerTest` and the view model tests start Koin
  with `single { Log }` only for `Watch`. Drop it where nothing else needs it, and Koin entirely
  where it was only there for that
- [ ] Grep: no `org.koin` and no `xyz.d1n0.Log` left under `lib/`

### Branch 2: connection manager, `refactor/move-watch-connection-manager`

"Move WatchConnectionManager out of the protocol library". Labels: `area: connection`. Waits for
nothing.

- [ ] `git mv` `WatchConnectionManager.kt` (with `initialNotificationName`) and
  `ConnectionRegistry.kt` to an app package, e.g. `xyz.d1n0.connection`. In the move commit
  only their `package` and `import` lines change, so git still sees them as renames
- [ ] `WatchConnectionManagerTest` and `ConnectionRegistryTest` move with them
- [ ] Grep: no `xyz.d1n0.data`, `xyz.d1n0.sync` or `xyz.d1n0.ui` import under `lib/` or its
  tests

### Branch 3: public API, `refactor/kasio-public-api`

"Make the library API the app needs public". Labels: `area: protocol`. Waits for nothing.

- [ ] A `@RequiresOptIn` annotation in `lib`, `@DelicateKasioApi`, with KDoc on when library users
  need it: APIs that can leave kasio assuming the wrong watch without anything failing
- [ ] `useStoredAdvertisedName` is public and carries it. Its KDoc says that it overrides the
  advertised name the model is decided by, and that another watch's name gives the wrong model
  without an error
- [ ] `useCustomModel` is public, no opt-in. Its KDoc covers the `IllegalStateException` on a
  known model, and that clocks and reminders added by a resize must be requested again
- [ ] `shouldSwitchToCustomModel` stays internal. The fake in `WatchSessionHandlerTest` repeats
  its check instead of importing it
- [ ] `DemoWatch`, `Watch.demo(DemoWatch)` and `DemoWatch.ignoredWrites` are public, with KDoc
  written for library users
- [ ] The app opts in once, in `composeApp/build.gradle.kts` (`languageSettings.optIn`), not at
  each call
- [ ] Grep: nothing outside `lib/` uses a symbol `lib` declares `internal`, see
  [`internal` across modules](#internal-across-modules)

### Branch 4: Kable, `refactor/kasio-wrap-kable`

"Keep Kable types out of the protocol library's API". Labels: `area: connection`. Waits for
nothing. Can be split into state and errors first, then scanning and entry points, if the diff
gets large. The iOS parts only compile on a Mac, and nothing calls the iOS entry point until #95
and #93, see [Order against other plans](#order-against-other-plans).

- [ ] A `lib` type for the connection state behind `Watch.state`, instead of Kable's `State`
- [ ] A `lib` exception for a watch that isn't connected, instead of Kable's
  `NotConnectedException` (imported by 8 app files and tests)
- [ ] Scanning: `Watch.scanner` gives `lib` advertisements, with the advertised name and a way
  to connect
- [ ] Kable's own logs go to kasio's logger from branch 1: a Kable log engine
  (`logging { engine = … }`) on the scanner and on every peripheral kasio creates, so library
  users configure one logger
- [ ] Entry points that create a `Watch` without Kable types: from a scan result (common), from a
  `BluetoothDevice` (androidMain, for `WatchSyncService` and the Companion Device Manager picker),
  from a peripheral identifier (iosMain, for #95 and #93)
- [ ] `Watch.idOf` takes the `lib` type
- [ ] Nothing in `lib` creates anything in Kable before the first scan or the first `Watch`, so
  the iOS start-up can configure Kable's central manager first (iOS app plan, App lifecycle).
  `Watch.scanner` is already lazy, keep it that way
- [ ] The 13 app files that import Kable use the `lib` types. List in the PR what still needs
  Kable directly, e.g. Bluetooth availability (`com.juul.kable.Bluetooth`)
- [ ] Grep: no Kable type in a public or protected signature under `lib/`

### Branch 5: module, `build/kasio-module`

"Move the protocol library into its own kasio module". Labels: `area: build`. Waits for branches
1–4. Kit Yeung's agent, except the release APK device check, which is Dino Leung's.

Git doesn't record a move, not even with `git mv`. It finds renames afterwards by comparing
contents, so the history follows a file only through a commit in which it moved unchanged. The
first two commits are kept apart for that. If commit 2 doesn't build because of something
branches 1–4 missed, the fix goes in a later commit, never in commit 2.

- [ ] Commit 1, the package rename: only the `package` and `import` lines change, from
  `xyz.d1n0.lib` to `xyz.d1n0.kasio`, in `lib/`, its tests and every app file that imports it.
  The files stay where they are, Kotlin allows the directory not to match the package for one
  commit
- [ ] Commit 2, the move: `git mv` the sources and tests to
  `kasio/src/{commonMain,androidMain,commonTest}/kotlin/xyz/d1n0/kasio/`, with no change to the
  moved files. The new build files go in the same commit, so the commit has a working build;
  new files don't affect how git matches renames:
  - `kasio/build.gradle.kts`: `kotlinMultiplatform` and
    `com.android.kotlin.multiplatform.library` (a new alias in `libs.versions.toml`,
    `apply false` in the root build), targets `android`, `iosArm64`, `iosSimulatorArm64`,
    `macosArm64`, `group = "xyz.d1n0"`. `api` for the libraries in kasio's public API
    (coroutines, kotlinx-datetime, Kermit), `implementation` for Kable
  - `settings.gradle.kts` includes `:kasio`, `composeApp` has `implementation(projects.kasio)`
- [ ] Later commits: whatever the compiler finds now that kasio is its own module (an `internal`
  or Kable leak the greps in branches 1–4 missed), and `composeApp` drops the libraries it no
  longer uses itself. It keeps Kable for what branch 4 listed, and for the iOS start-up's
  `CentralManager.configure`
- [ ] History check: `git show -M --name-status` on commit 2 lists every moved file as `R100`
  (renamed, unchanged), and `git log --follow --oneline` on `kasio/.../model/Watch.kt` lists as
  many commits as it did on `lib/model/Watch.kt` before the move
- [ ] Merged with a merge commit, never squashed. A squash folds the rename, the move and the
  fixes into one commit, and the history no longer follows the files
- [ ] `data/generateWorldCitymap.go` and `data/generateHomeCityMap.go` write to the new paths
- [ ] `CLAUDE.md`: layout, and the protocol and translation rules point at kasio.
  `CONTRIBUTING.md` likewise
- [ ] Check: `./gradlew check allTests` on Linux; iOS and macOS compile and tests on a Mac; the
  iOS app still builds
- [ ] Device check (Dino Leung): the minified release APK connects to the demo watch and a real
  watch

### Branch 6: first release, `docs/kasio-0.1.0`

"First kasio release, 0.1.0". Labels: `area: build`. Waits for branch 5.

- [ ] `kasio/README.md`: what it is, supported watches (link to the app's compatibility list),
  GPL-3.0-only, using it as a composite build or git submodule, a short connect-and-read example,
  logger setup, the demo watch for tests, `@DelicateKasioApi`
- [ ] `kasio/CHANGELOG.md`
- [ ] Kotlin ABI validation on kasio, API dump committed, run by `./gradlew check`
- [ ] The root README links to kasio
- [ ] After merging: tag `kasio-0.1.0` on main

## Later

Not in the milestone:

- License, before Skuare's first iOS release, see [License](#license)
- JVM, JS and wasmJs targets, see [Platforms](#platforms)
- `skuare-x.y.z` app tags, if a third released thing comes
