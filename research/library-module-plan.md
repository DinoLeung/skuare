# Library module plan

Exploration of splitting `composeApp/src/commonMain/kotlin/xyz/d1n0/lib` into its own Gradle
module that the app depends on, so developers who don't want the app can use the protocol code in
their own projects. Written 2026-12-10, nothing is implemented yet.

## Summary

- `lib` is already close to standalone: 74 files, about 14.2k lines, no Compose, no Room, no
  resources and no moko. It holds no display text, which is the hard part of most splits and is
  already done.
- It reaches into the app in three places: the app's `Log`, a Koin `inject()` in `Watch`, and
  `WatchConnectionManager`, which uses the database, the repository and the sync notifier.
- `internal` is module-scoped in Kotlin, so a few internal symbols the app and its tests use
  must become public, see [`internal` across modules](#internal-across-modules).
- Keep one repository with several Gradle modules. Protocol and app changes usually land
  together.
- The decision that blocks publishing is the license: GPL-3.0 makes every project that uses the
  library GPL too, which works against the reason for splitting it out.

## What `lib` depends on

Libraries, by import count in `lib`:

| Library                             | Use                                               |
|-------------------------------------|---------------------------------------------------|
| kotlinx-coroutines (incl. Flow)     | everywhere                                        |
| kotlinx-datetime                    | dates and time zones                              |
| Kable                               | BLE, also part of the public API (see below)      |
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
platform file in `lib`. It is useful to library users and goes to the library's `androidMain`.

## Untangling

1. **Logger.** Give `lib` its own Kermit `Logger` (its own tag) instead of `xyz.d1n0.Log`.
   Kermit is a reasonable dependency for a KMP library, and users can configure its writers.
2. **Koin.** `Watch` is a `KoinComponent` only for `val log: Log by inject()`. A library user
   who doesn't start Koin would crash on the first log call, and `Log` is an `object` anyway.
   Use the logger directly and drop Koin from `lib`.
3. **`WatchConnectionManager`.** It is app policy: one connection shared by the UI and background
   sync, the stored paired watch lookup, the connection notification. Move it to the app with
   `SingleConnectionSlot` and `initialNotificationName`, and move `WatchConnectionManagerTest`
   with it. Keeping it in `lib` behind new interfaces would add API nobody outside the app needs.

## `internal` across modules

After the split the app can't see `lib`'s `internal` declarations. These are used from outside
`lib` today:

| Symbol                                         | Used from                                    | Proposal |
|------------------------------------------------|----------------------------------------------|----------|
| `Watch.useCustomModel`                         | `ui/navigation/NavBarViewModel`, `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public. Anyone storing a custom model needs it. |
| `Watch.useStoredAdvertisedName`                | `sync/ConnectedWatch`, `sync/WatchSessionHandler` | Public, same reason. |
| `DemoWatch`, `Watch.demo(DemoWatch)`           | the alarms, reminders, settings, timer and nav bar view model tests | Public. A fake watch for testing without hardware is a feature for library users too. |
| `shouldSwitchToCustomModel`                    | `sync/WatchSessionHandlerTest`               | Public, or change the test. |

`initialNotificationName` moves to the app with the manager. The other internals (`_info`,
`_clocks`, `_alarms`, `_timer`, `_reminders`, `_clocksError`, `timeWriteFailure`,
`throwIfCallerCancelled`, `formatOffsetMinutes`, `HandAdjust.isReply`) are only used inside `lib`
and stay internal.

Avoid `-Xfriend-paths` to keep the old visibility, it hides the API boundary the split is for.

## Layout

```
skuare/
├── settings.gradle.kts   include(":composeApp", ":<library>")
├── <library>/            KMP library: lib/**, its tests, WatchBluetoothDevice
│   └── build.gradle.kts  kotlinMultiplatform + com.android.kotlin.multiplatform.library
├── composeApp/           the app, implementation(projects.<library>)
├── research/             stays at the root, it documents the protocol
└── data/                 its scripts generate the lib/constant/*Data.kt tables and the app's XML
```

- The library uses AGP 9's KMP library plugin from the start; `com.android.library` with KMP is
  deprecated on AGP 9. `composeApp` keeps `androidTarget()` and the application plugin, so the
  postponed AGP 9 split of the app stays a separate task.
- Targets: `android`, `iosArm64`, `iosSimulatorArm64`, as the app. Kable also supports other Apple
  targets, so macOS could be added for the library alone (the app's build file has a commented-out
  macOS block). Not tried.
- `./gradlew check` and `allTests` already run across modules, so CI needs no change. The i18n
  checks stay applied to `composeApp`.
- Move files with `git mv` in a commit of their own, so `git log --follow` keeps their history.
- The iOS framework only needs `export(project(":<library>"))` if Swift code uses library types.
  `iosApp` only hosts the Compose view today.

## Before publishing

1. **License.** The repository is GPL-3.0. A project that uses a GPL library must be
   GPL-compatible, which rules out many of the projects the split is meant for. LGPL-3.0 or
   Apache-2.0 for the library module alone would avoid that, the app can stay GPL. Relicensing
   needs the agreement of everyone who wrote code in `lib`: git lists Kit Yeung (5 commits, under
   two author names) besides Dino Leung.
2. **Package and artifact name.** `xyz.d1n0.lib` says nothing to a library user. Rename once,
   before the first release, because a rename after it breaks every user. It is mechanical: 45 app
   files import `lib`.
3. **Kable in the public API.** `Watch(peripheral: Peripheral)` and `Watch.scanner` expose Kable
   types, so Kable is an `api` dependency and its updates (still 0.x) can be breaking changes for
   library users.
4. **API checks.** Kotlin's ABI validation catches accidental public API changes. Explicit API
   mode makes the public surface explicit, at 14k lines start it as warnings.
5. **Distribution and versioning.** Maven Central needs a Sonatype namespace verified through
   d1n0.xyz and GPG signing in CI. JitPack needs almost no setup but is awkward for KMP and iOS.
   The library gets its own semantic version, separate from the app's `versionName`. Publishing
   is build-time only, so it doesn't conflict with the app being offline.
6. **Docs.** A README for the library, and updates to `CLAUDE.md` (layout, the protocol rules
   now apply to the library module) and `CONTRIBUTING.md`.

## One repository or two

One. Protocol and app changes usually land together: returning the read-back from the write
functions changed `lib` and the view models in the same branch. A second repository would turn
each of those into a library release followed by an app update, and `research/` documents both
halves.

## Order

1. **Untangle inside `composeApp`, no build changes:** the `lib` logger, Koin out of `Watch`,
   `WatchConnectionManager` to the app, the internals above made public. Small `refactor:` PRs,
   each proven by the existing tests. Worth doing even if the library is never published.
2. **Create the module:** `git mv`, split the tests, update the docs.
3. **Publish:** license, name, API checks, Maven setup, library README.

Steps 2 and 3 mostly wait on the license decision.
