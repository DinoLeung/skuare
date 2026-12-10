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
| Custom models    | `useCustomModel` and `useStoredAdvertisedName` become public behind an opt-in annotation. |
| Kable            | Not exposed in kasio's public API, see [Wrapping Kable](#wrapping-kable). |
| Logging          | kasio has its own Kermit `Logger`, users configure its writers and severity. |
| Platforms        | `android`, `iosArm64`, `iosSimulatorArm64`, `macosArm64`. JVM, JS and wasmJs once someone asks, see [Platforms](#platforms). |
| API checks       | No explicit API mode. Kotlin's ABI validation from `kasio-0.1.0` on, with the API dump committed, so every API change shows in the pull request diff. |
| Distribution     | Source only for now: users include the repository as a Gradle composite build or a git submodule. No Maven Central or JitPack yet. |
| Versions, tags   | kasio has its own semantic version, tagged `kasio-x.y.z`. App tags stay as they are (`x.y.z`, `x.y.z-rcN`). |
| Commit subjects  | Library commits use the `kasio` scope: `feat(kasio):`, `fix(kasio):`, `refactor(kasio):`. The store changelog skips `feat(kasio):`, see [Tags and changelogs](#tags-and-changelogs). |
| Docs             | A kasio README, and `CLAUDE.md` and `CONTRIBUTING.md` updated for the two modules. |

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
   `SingleConnectionSlot` and `initialNotificationName`, and move `WatchConnectionManagerTest`
   with it.

## `internal` across modules

After the split the app can't see kasio's `internal` declarations. These are used from outside
`lib` today:

| Symbol                                         | Used from                                    | Change |
|------------------------------------------------|----------------------------------------------|--------|
| `Watch.useCustomModel`                         | `ui/navigation/NavBarViewModel`, `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public, opt-in annotation |
| `Watch.useStoredAdvertisedName`                | `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public, opt-in annotation |
| `shouldSwitchToCustomModel`                    | `sync/WatchSessionHandlerTest`               | Public, same opt-in annotation |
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
- Move files with `git mv` in a commit of their own, so `git log --follow` keeps their history.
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
- **iosX64, watchOS:** left out. Kotlin is phasing out Intel Apple targets, and watchOS is niche.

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
- kasio needs its own changelog.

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

## Order

1. **Untangle inside `composeApp`, no build changes:** the kasio logger, Koin out of `Watch`,
   `WatchConnectionManager` to the app, the internals above made public, the opt-in annotation,
   Kable wrapped. Small `refactor:` PRs, each proven by the existing tests.
2. **Create the module:** rename the package to `xyz.d1n0.kasio`, `git mv` to `kasio/`, split
   the tests, the `release-range.sh` and `store-changelog.sh` changes, update the docs.
3. **First release:** kasio README and changelog, ABI validation dump, tag `kasio-0.1.0`.
