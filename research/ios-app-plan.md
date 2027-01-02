# iOS app plan

What iOS needs to reach the Android app's features. Started 2026-10-17 as notes on background time
adjustment only. Since 2026-12-10 the scope is a complete iOS app: background time adjustment,
recording the phone's location on a lower-right short press, and find phone on a lower-right long
press, plus whatever else is missing to ship it.

Nothing iOS-specific in skuare has run on a device yet. There's no Mac, so iOS code is only
type-checked (`compileIosMainKotlinMetadata` on Linux). Each part below needs a Mac and an iPhone
before it can be called done. Device tests reported on 2026-12-10 answer several of the open
questions, see [Device findings](#device-findings-2026-12-10). They were made with CoreBluetooth
directly, not with skuare's code or Kable, so they still have to be repeated here.

## Where iOS stands (2026-12-10)

| Feature | Android | iOS |
| --- | --- | --- |
| Connect from the app, pair, watch screens | done | shared code, never run on a device |
| Choosing a watch when pairing | CDM picker (`rememberWatchPicker`) | AccessorySetupKit picker, compile-only, never run on a device |
| Background time adjustment | done, CDM + `WatchSyncService` | `AccessoryWatchPresenceMonitor` + `IosWatchSyncRunner`, compile-only, never run on a device |
| Lower-left long press opens the app | done, the connection notification | the watch is kept connected, compile-only, no notification on iOS (decided) |
| Location recording (lower-right short press) | done | `IosLocationProvider` written, shown in App settings now, never run on a device |
| Find phone (lower-right long press) | done, `AndroidPhoneRinger` + notification with Stop | `IosPhoneRinger` and `IosRingingNotification` written (compile-only, #45), `isSupported` false, card shows "not available" |
| Custom find phone sound | done | `IosCustomSoundStore` and the document picker written (compile-only, #45), hidden with the card |
| Recorded locations, map link | done, `geo:` | `AppleMapsLinks` with `maps://`, see below |
| Dates and numbers | `AndroidLocaleFormatter` | `IosLocaleFormatter`, never run |
| Languages | done | `CFBundleLocalizations` lists all 13, permission texts English only |

App settings only shows location recording and find phone where `WatchPresenceMonitor.isSupported`
is true too (`AppSettingsScreenViewModel`), both run in background sessions only. So background
sync comes first, the other two are unreachable without it.

## Device findings (2026-12-10)

Reported from device tests with a GMW-BZ5000 (module 3575, firmware 01.02) on iOS 27, using
CoreBluetooth directly with one central manager. Not yet repeated with skuare.

Background connection:

- A central manager with a restore identifier and a pending `connect()` to the watch's saved UUID
  works as planned: iOS wakes the app when the watch connects, with the phone locked and unlocked,
  for a button press and for the watch's own auto sync (reason `0x03`). The time write completes in
  the background and RCVD stays on the watch after the disconnect.
- Re-arming the pending connect straight after each disconnect caused no immediate reconnect. No
  delay was needed.
- After the user force quits the app from the app switcher, a watch button press still woke it and
  the time sync completed. This was seen with the watch set up through AccessorySetupKit (below).
  Not tested: the watch's own auto sync after a force quit, and reliability over weeks.

AccessorySetupKit:

- Activate `ASAccessorySession` before any `CBCentralManager` exists, on background launches too.
  Create the central manager only once the saved watch's UUID is among the session's authorized
  accessories, then create it promptly with its restore identifier.
- The picker uses an `ASDiscoveryDescriptor` with service `1804` and a name substring, shown with
  `ASPickerDisplayItem`. Info.plist needs `NSAccessorySetupKitSupports` (`Bluetooth`),
  `NSAccessorySetupBluetoothServices` (`1804`) and `NSAccessorySetupBluetoothNames` matching the
  descriptor, and the picker can't be shown without them.
- An authorized accessory's `bluetoothIdentifier` is the `CBPeripheral` UUID.
- Watch pairing windows are short: authorizing a watch in the picker can use up the window, and the
  user then presses the watch button again to connect.

Find phone audio:

- Playback starts in a Bluetooth-woken app in the background, with the phone locked, with the
  silent switch on, and after a force quit, set up like this:
  - `audio` in `UIBackgroundModes`
  - `AVAudioSession` category `.playAndRecord`, options `.defaultToSpeaker` and `.duckOthers`.
    `.duckOthers` makes the session mixable, which is what lets it start in the background
  - `setAllowHapticsAndSystemSoundsDuringRecording(true)`, so vibration still plays with that
    category
  - `overrideOutputAudioPort(.speaker)`, again on a route change, so it rings on the phone and not
    on connected headphones
  - `AVAudioEngine` with a player node that loops the sound
  - No input node is used, and no `NSMicrophoneUsageDescription` was needed
- The ringing follows the phone's media volume.
- In those tests the ringing stopped when the watch disconnected. Ringing on after the app lets the
  watch go, which skuare does, wasn't tested.

## Platform seams, checked against the code 2026-12-10

The common interfaces cover all three features. No new common interface or `expect` is needed,
what's missing is the iOS implementations, an iOS app entry point and Info.plist entries.

| Seam | Android | iOS today | Fits iOS? |
| --- | --- | --- | --- |
| `WatchPresenceMonitor` | `CompanionWatchPresenceMonitor` | `AccessoryWatchPresenceMonitor`, compile-only | Yes. `register` starts a pending connect to `PairedWatch.peripheralId`, `unregister` cancels it and removes the AccessorySetupKit accessory, as Android disassociates from CDM. iOS also has to arm every paired watch again at each launch, CDM keeps its own list. That's an iOS-only start function, not an interface change |
| `WatchConnectionNotifier` | `AndroidWatchConnectionNotifier`, foreground service notification | `None` | Yes, `None` stays. iOS has no ongoing notification. The ringing notification is driven by `PhoneFinder.ringing`, as on Android. No open-app notification on iOS, see the lower-left long press |
| `LocationProvider` | `AndroidLocationProvider` | `IosLocationProvider`, bound | Yes |
| `PhoneRinger` | `AndroidPhoneRinger` | `IosPhoneRinger`, compile-only, `isSupported` false | Yes. `canForceMaxVolume = false` is already handled by App settings. `isSupported` is a constant, background playback is shown to work (see Device findings) |
| `CustomSoundStore` | `AndroidCustomSoundStore` | `IosCustomSoundStore`, compile-only | Yes |
| `MapLinkBuilder` | `GeoUriMapLinks` | `AppleMapsLinks` | Yes, the link format needs changing (below) |
| `LocaleFormatter` | `AndroidLocaleFormatter` | `IosLocaleFormatter` | Yes, untested |
| `expect rememberWatchPicker` | CDM dialog | AccessorySetupKit picker, compile-only | Yes (below) |
| `expect rememberAudioFilePicker` | SAF picker | document picker, compile-only | Yes |
| `expect appVersion`, `dynamicColorScheme`, `SkuareDatabaseConstructor`, `platformModule` | done | done | Yes |

Kotlin/Native 2.4.21 ships an `AccessorySetupKit` platform library next to `CoreBluetooth`, so all
of this stays in iosMain, no Swift needed beyond the app delegate.

Data the seams rely on, already in place:

- `PairedWatch.peripheralId` (schema 10) holds `Watch.idOf(peripheral)`, the CoreBluetooth UUID
  on iOS. `pair` stores it before calling `register`, `runBackground` updates it if iOS hands out a
  new one, and `findByPeripheralId` finds the row before connecting. The old note that a UUID needs
  a new column is done, no schema change is needed for iOS. With AccessorySetupKit it's the
  accessory's `bluetoothIdentifier`.
- `platformAssociationId` stays Android-only.
- moko's `REMOTE_NOTIFICATION` on iOS only calls `requestAuthorizationWithOptions` (sound, alert,
  badge, CarPlay), it doesn't register for push. Fine for an offline app. The pairing screen asks
  for it once `isSupported` is true.

Koin: `WatchSessionHandler` takes `WatchPresenceMonitor`, so the iOS monitor can't take the session
handler in its constructor. Keep them apart, as Android does with CDM and `WatchSyncService`: the
monitor only arms and cancels pending connects and reports a connected watch, a separate iOS class
(the `WatchSyncService` equivalent) runs `runBackground` on it.

## AccessorySetupKit

Apple's counterpart to the Companion Device Manager: a system picker for choosing a watch, and the
app only sees watches the user authorized there. It replaces the in-app scan list planned for issue
#36, and it's what the force quit finding above was seen with.

- `rememberWatchPicker` on iOS shows the picker and returns the authorized accessory's UUID, the way
  the CDM dialog does on Android.
- Descriptor: service `1804` and a name substring that covers every model skuare knows, `CASIO`
  probably does. Check that a watch skuare doesn't know (`CustomWatchModel`) still shows up.
- Several paired watches: each is authorized in the picker on its own, the session lists them all.
- Forget: `unregister` removes the accessory (`removeAccessory`), after cancelling the pending
  connect.
- Start-up order: the session must be active before Kable creates its central manager, see App
  lifecycle.
- No iOS user exists yet, so no migration from plain CoreBluetooth (`ASMigrationDisplayItem`) is
  needed.
- Minimum iOS 18, which AccessorySetupKit needs (decided 2026-12-10, `iosApp` raised from 15.3).
  There were no iOS users to lose, and supporting older versions would have meant two pairing paths.
- Check whether `NSBluetoothAlwaysUsageDescription` and the Bluetooth permission prompt are still
  needed once every watch comes through AccessorySetupKit.

## App lifecycle

- iOS relaunches a terminated app into the background for Bluetooth events without showing a
  scene. Today Koin only starts in `MainViewController` (`ComposeUIViewController`'s `configure`),
  which a background launch never reaches. Add a `UIApplicationDelegate` to `iOSApp.swift`
  (`@UIApplicationDelegateAdaptor`) and call one iosMain entry function from
  `application(_:didFinishLaunchingWithOptions:)`. `initKoin` already does nothing when Koin is
  running, so `MainViewController` can keep calling it.
- Order inside that entry function:
  1. `CentralManager.configure { stateRestoration = true }`, before Kable creates its central
     manager. Kable throws if it's already initialised. This goes in together with
     `bluetooth-central` in `UIBackgroundModes` (branch 3): CoreBluetooth ends an app that passes a
     restore identifier without that background mode.
  2. Activate the `ASAccessorySession`. Until it reports `activated`, nothing may touch Kable or
     CoreBluetooth.
  3. Start Koin, then arm the paired watches that the session lists as authorized.
- Each background wake gives the app about 10 s. `runBackground` allows 60 s for the session plus
  10 s for the location read. Wrap each session in `UIApplication.beginBackgroundTask` /
  `endBackgroundTask` to get more time (around 30 s, not guaranteed), and check what the 60 s
  timeout does when iOS suspends the app partway. A full time sync did complete within a background
  wake in the device tests.
- The database is in the documents directory (`SkuareDatabase.ios.kt`) with the default file
  protection, readable after the first unlock since boot. Test a watch connecting after a reboot
  before the phone is unlocked. The session should fail cleanly, not lose the install token.

## Background time adjustment

Approach, unchanged from the first notes and confirmed on a device (see Device findings):

- `bluetooth-central` in `UIBackgroundModes`.
- A central manager with a restore identifier, so iOS keeps the pending connects and relaunches
  the app for them after it was terminated.
- A pending connect to each paired watch, by `peripheralId`. CoreBluetooth connect requests don't
  time out, iOS connects when the watch advertises (button press or its own auto sync) and wakes
  the app.
- On connect, run `WatchSessionHandler.runBackground` with that peripheral.
- After every session, background or foreground, arm the pending connect again, it's used up by
  the connection. Re-arming at once is fine, no delay needed.

Things to sort out:

- Kable 0.46 (checked in its sources 2026-12-10, also true for 0.45) has the `stateRestoration`
  flag, but `CentralManagerDelegate.willRestoreState` does nothing, and its `CBCentralManager` is
  internal. The device findings show an app-owned central manager with pending connects works on
  iOS. What's left to try is the hand-off to Kable, spike both first:
  1. Kable only: the pending connect is a `Peripheral(uuid).connect()` coroutine that's left
     waiting. On a relaunch, create the peripherals again and call `connect()` again. Risk: the
     restored manager reports `didConnect` before anyone is waiting, and two `Peripheral` objects
     for the same CBPeripheral (pending connect and session) step on each other.
  2. Our own `CBCentralManager` with its own restore identifier for the pending connects, handing
     the UUID to Kable for the session. The link stays up while either manager holds it, so ours
     has to cancel its connection after the session too. This is the closer match to what was
     tested.
- A watch connecting while the app is connected to another one gets `BackgroundSessionResult.Busy`
  and is disconnected. Re-arm it, and check whether the watch retries.
- If iOS gives a watch a new UUID (phone restored, Bluetooth reset), the pending connect never
  fires. With AccessorySetupKit the user sets the watch up again in the picker.
- Force quit: a pending connect still woke the app after a force quit when the watch was set up
  through AccessorySetupKit. Repeat this with skuare, and try the watch's own auto sync after a
  force quit, which nobody has tested.
- Lower-left long press: no notification on iOS (decided 2026-12-10). Android's ongoing
  connection notification is there because Google Play requires one for a connected-device
  foreground service, the App Store has no such rule. `runBackground` adjusts the time and keeps the
  watch connected, it shows as `Ready` on the paired watch list and the user opens it there, as on
  Android. Test how long the watch stays connected while the app is suspended.

## Location recording

`IosLocationProvider` is written (CoreLocation, `requestLocation`, "Always" authorization through
moko's `LOCATION` then `BACKGROUND_LOCATION`), and the location usage texts are in Info.plist. Left:

- Run it once background sync works: does `requestLocation` from a Bluetooth-woken app give a fix
  within the time left, and does the `lastKnownLocation` fallback have anything? Not covered by the
  device findings.
- "Always" is granted in two steps on iOS, the second one may come later as a system prompt
  ("keep allowing?"). Check moko's state after each step and that the switch reflects it.
- Approximate location: the user can turn off precise location, the fix then has an accuracy of
  kilometres. It's stored as is with its `accuracyMeters`, decide whether to show it differently.
- Whether `location` in `UIBackgroundModes` is needed. It shouldn't be for one fix inside a
  Bluetooth background task, add it only if the fix never arrives without it.
- Map links: switch `AppleMapsLinks` from `maps://?ll=…&q=…` to
  `https://maps.apple.com/?ll=…&q=…`, Compose's iOS `UriHandler` fails silently on `maps://`
  (deferred until there's a device, 2026-11-22). Update its test with it.

## Find phone

The Android behaviour to match: the ringing outlives the session in `PhoneFinder`, the watch is let
go at once, another long press restarts the timer, a notification shows Stop, ring length is set in
App settings. The iOS plan from the TODOs in `PlatformModule.ios.kt`, updated with the device
findings:

- `IosPhoneRinger`: the audio session as in Device findings (`.playAndRecord`, `.defaultToSpeaker`,
  `.duckOthers`, haptics allowed while recording, speaker override), `audio` in
  `UIBackgroundModes`. Play through `AVAudioEngine` with a looping player node, or
  `AVAudioPlayer(data:)` with `numberOfLoops = -1`, until the coroutine is cancelled, then deactivate
  the session with `.notifyOthersOnDeactivation`. Keep the tested session setup even if the player
  changes. `canForceMaxVolume = false`, iOS has no public API to raise the system volume, the ring
  follows the media volume. `forceMaxVolume = false` (Play sound) plays the same way. `canPlay` =
  whether the file opens as audio. Vibrate with `AudioServicesPlaySystemSound(kSystemSoundID_Vibrate)`
  on a timer while ringing.
- Left to test: the ringing carrying on after skuare lets the watch go. The `audio` mode should keep
  the app running while it plays.
- App Review may question `audio` in a watch app. Ringing the phone on request is a user-visible
  audio feature, note it in the review notes.
- The notification with Stop: a local `UNNotificationRequest` while `PhoneFinder.ringing`, a
  `UNNotificationCategory` with a Stop action and `customDismissAction`, both calling
  `PhoneFinder.stop()`. Use `interruptionLevel = .active`. Time-sensitive only matters for breaking
  through Focus and needs the Time Sensitive Notifications capability (paid account), so leave it
  out for now. Collected from `PhoneFinder.ringing` and `ringEndsAt` like
  `WatchSyncService.onCreate` does, removed when ringing stops.
- `IosCustomSoundStore`: the copy in `Application Support/find_phone/custom.<ext>`, written to a
  temporary file then moved over the old one, marked `NSURLIsExcludedFromBackupKey`, like
  `AndroidCustomSoundStore`. Pass the extension as the file type hint when opening it.
- `rememberAudioFilePicker`: `UIDocumentPickerViewController(forOpeningContentTypes = [UTTypeAudio],
  asCopy = true)` presented from the Compose view controller. A copy needs no security-scoped
  access. `PickedAudio`: `displayName` = `lastPathComponent`, `sizeBytes` from `NSURLFileSizeKey`,
  `read` = at most `maxBytes` through `NSFileHandle.readDataUpToLength` on `Dispatchers.IO`, not
  `NSData(contentsOfURL)`, which reads the whole file. Not `MPMediaPickerController`, songs that
  are DRM protected or only in iCloud have no readable file.
- Compile-only code for the ringer, sound store and picker can go in before anyone has a device,
  with `PhoneRinger.isSupported` left false until it has run on a phone (decided 2026-12-10, issue
  #45).
- Written compile-only (#45): `IosPhoneRinger` plays with `AVAudioPlayer(data:)`, the simpler of the
  two players, with the tested session setup. `onAppLaunch` starts `IosRingingNotification`,
  as it sets the notification center delegate. Not checked on a device yet: all of it.

## Pairing and the rest

- Choosing a watch: the AccessorySetupKit picker behind `rememberWatchPicker` (see
  AccessorySetupKit), replacing the in-app scan list planned for issue #36. iOS gives an advertised
  name to a watch it has seen, the session code already falls back to the stored one when it
  doesn't.
- Run the whole app on a device once: pairing, every watch screen, the date fields, date picker,
  last sync time and reminder weekdays in a 12 and a 24 hour setting (`IosLocaleFormatter`), and
  the language setting.
- `UIRequiredDeviceCapabilities` lists `armv7`, from the project template. Change it to `arm64`
  or drop it.
- `CFBundleShortVersionString` and `CFBundleVersion` are fixed at 1.0 and 1, Android takes its
  version from Gradle. Tie them together before a release.

## Info.plist and project changes, all together

- `UIBackgroundModes`: `bluetooth-central` and `audio`.
- AccessorySetupKit: `NSAccessorySetupKitSupports`, `NSAccessorySetupBluetoothServices`,
  `NSAccessorySetupBluetoothNames`.
- An app delegate in `iOSApp.swift` (see App lifecycle).
- `InfoPlist.xcstrings` to translate the Bluetooth and location usage texts (below).

## To do

One branch each, milestone "iOS app" on GitHub. Every branch needs a Mac, an iPhone on iOS 18 or
later and a watch, except where a step says it's compile-only. Branches 4 and 5 both follow
branch 3 and don't depend on each other.

These branches come after the kasio library plan (`research/library-module-plan.md`), which lands
first. Where a step below hands the watch to skuare as a Kable `Peripheral` built from the
accessory's UUID, it uses kasio's iOS entry point from a peripheral identifier instead. The app
keeps its own Kable dependency for `CentralManager.configure`. See "Order against other plans"
there.

### Branch 1: spike, `spike/ios-background-connection`, #92

Answers what the device findings leave open for skuare's stack. The code may be thrown away, the
result is a write-up in Device findings.

- [ ] Activate an `ASAccessorySession` before Kable creates its central manager, show the picker
  with service `1804` and a `CASIO` name substring. Check that every model in `WatchModel` shows
  up, and a Casio watch skuare doesn't know
- [ ] Hand-off to Kable: try option 1 (Kable only) and option 2 (own central manager), see
  Background time adjustment, and pick one
- [ ] State restoration: the app terminated by the system (not force quit), a watch button press
  relaunches it and the session runs
- [ ] Force quit: a button press, then the watch's own auto sync, each after a force quit
- [ ] Re-arm straight after a disconnect with Kable in the loop, no immediate reconnect
- [ ] Whether `NSBluetoothAlwaysUsageDescription` and the Bluetooth prompt are still needed when
  every watch comes through AccessorySetupKit
- [ ] Write the results in this plan, and correct branches 2 and 3 if they change the approach

### Branch 2: watch picker, `feat/ios-watch-picker`, #95

Written compile-only, before the spike. The boxes stay open until it has run on a phone. It takes for
granted that the picker works without the app asking for the Bluetooth permission. Kable's
`stateRestoration` moved to branch 3. Until branch 3 a paired watch can only connect again if the
picker still lists it.

- [ ] App delegate in `iOSApp.swift` (`@UIApplicationDelegateAdaptor`), calling one iosMain entry
  function in the order from App lifecycle, without Kable's `stateRestoration` (branch 3)
- [ ] `rememberWatchPicker` on iOS shows the AccessorySetupKit picker and calls `onPicked` with a
  Kable `Peripheral` for the accessory's UUID. Fixes issue #36
- [ ] Info.plist: `NSAccessorySetupKitSupports`, `NSAccessorySetupBluetoothServices`,
  `NSAccessorySetupBluetoothNames`
- [ ] Device check: two watches advertising, the picker lists both and pairs the one chosen. A
  second watch is paired through the picker as well

### Branch 3: background time adjustment, `feat/ios-background-sync`, #93

Written compile-only, before the spike. The boxes stay open until it has run on a phone. How it works
and what it takes for granted:

- Hand-off option 2: `CoreBluetoothWatchLinks` has its own `CBCentralManager` with its own restore
  identifier for the pending connects, the session connects to the same UUID through Kable. Our
  connection is dropped once the session let the watch go, not before.
- Taken for granted: two central managers in one app can hold the same watch, and the link stays up
  until both let it go.
- `PendingWatchConnects` (commonMain, with tests) holds the order: wait, session, let go, wait again.
  It waits again before the background task ends. A watch that is connected, e.g. kept after a
  lower-left long press, is waited for once it disconnects.
- Kable's `stateRestoration` is only there for such a kept watch: iOS should relaunch an app it
  ended when that watch disconnects, and the launch then waits for it again.
- Kable finds no peripheral by its UUID until its own manager reports Bluetooth on, and doesn't tell
  when. `IosWatchSyncRunner` tries for 5 s, and once at launch so a session needn't wait.
- When the background time runs out the session is cancelled, so the watch is let go, rather than
  suspended halfway.
- After a restart, before the first unlock, the paired watches can't be read. It waits for every
  picked watch then.

- [ ] `AccessoryWatchPresenceMonitor`: `register` arms a pending connect to `PairedWatch.peripheralId`,
  `unregister` cancels it and removes the accessory (`removeAccessory`), `isSupported = true`
- [ ] The entry function arms every paired watch the session lists as authorized, at each launch
- [ ] The iOS session runner (the `WatchSyncService` counterpart): runs `runBackground` on a
  connected watch inside `beginBackgroundTask` / `endBackgroundTask`, and re-arms after every
  session, background or foreground
- [ ] `bluetooth-central` in `UIBackgroundModes`, and Kable's `stateRestoration` with it
- [ ] A watch connecting while another is connected (`Busy`) is re-armed
- [ ] Device check: lower-left short press and the watch's auto sync with the app in the background,
  suspended, terminated by the system and force quit; lower-left long press with the app closed,
  then opening the app takes the held watch; a watch connecting after a reboot, before the first
  unlock, fails cleanly and keeps the install token; forget a watch, it no longer wakes the app

### Branch 4: location recording, `feat/ios-location-recording`, #96

- [ ] Run `IosLocationProvider` from a Bluetooth wake and fix what the device shows: a fix within
  the time left, the `lastKnownLocation` fallback
- [ ] "Always" granted in two steps, the switch follows each step
- [ ] Decide how a fix from approximate location is shown
- [ ] `AppleMapsLinks`: `https://maps.apple.com/?ll=…&q=…` instead of `maps://`, with its test
- [ ] `location` in `UIBackgroundModes` only if the fix never arrives without it
- [ ] Device check: lower-right short press with the app in the background and terminated, precise
  and approximate location, the map link opens Maps

### Branch 5: find phone, `feat/ios-find-phone`, #97

Written compile-only, except `isSupported = true`, which waits for a run on a phone (#45). The boxes
stay open until then. Until it is true, a long press doesn't ring and the Find phone card says
"not available". Taken for granted: the audio starts before the background task of the session that woke the
app ends, from then on the `audio` mode keeps the app running.

Draft note for App Review: "Skuare rings the phone when the user holds a button on their paired
watch, to help them find it. The sound starts while the app is in the background, so the app needs
the audio background mode. It plays only until the user stops it or the ring time they set ends."

- [ ] `IosPhoneRinger` with the audio session from Device findings, vibration on a timer,
  `canForceMaxVolume = false`, `isSupported = true`
- [ ] `audio` in `UIBackgroundModes`
- [ ] The ringing notification: `interruptionLevel = .active`, a category with Stop and
  `customDismissAction`, both calling `PhoneFinder.stop()`, removed when ringing stops
- [ ] Note for App Review on why the app uses `audio`
- [ ] Device check: lower-right long press with the app in the background, terminated and force
  quit, locked, silent switch on; ringing carries on after the watch is let go and lasts the set
  ring length; another long press restarts the timer; Stop from the notification; Play sound in App
  settings

The ringer, the notification, the sound store and the picker may land compile-only first, with
`isSupported` still false (issue #45). This branch and branch 6 then test them on a device and set
`isSupported = true`.

### Branch 6: custom find phone sound, `feat/ios-custom-sound`, #94

- [ ] `IosCustomSoundStore`: the copy in `Application Support/find_phone/custom.<ext>`, written to a
  temporary file and moved over the old one, excluded from backup
- [ ] `rememberAudioFilePicker`: `UIDocumentPickerViewController` for `UTTypeAudio` with
  `asCopy = true`, `PickedAudio` read up to `maxBytes`
- [ ] Device check: pick a sound from Files, it rings with it, delete the original and it still
  rings, an oversized or unreadable file is refused

### Branch 7: device pass and release prep, `chore/ios-release-prep`, #98

- [ ] Run the whole app once: pairing, every watch screen, date fields and picker, last sync time
  and reminder weekdays in a 12 and a 24 hour setting, the language setting
- [ ] `UIRequiredDeviceCapabilities`: `arm64` instead of `armv7`, or drop it
- [ ] `CFBundleShortVersionString` and `CFBundleVersion` taken from the Gradle version
- [ ] `InfoPlist.xcstrings` with the Bluetooth and location usage texts translated into all 13
  languages

## Deferred

- An Apple developer account (paid) for TestFlight, and for time-sensitive notifications if they're
  wanted later. Later (2026-12-10).
- The 30 s notification-sound fallback for find phone is no longer expected to be needed, background
  playback starts (Device findings). Revisit only if it fails with skuare.

## Bluetooth permission and languages

Found while making the UI translatable, 2026-11-18, updated 2026-12-10.

- `Info.plist` has `NSBluetoothAlwaysUsageDescription` (added 2026-12-06), iOS terminates an app
  that uses CoreBluetooth without it, in the foreground too. Its text is English only, like the
  location ones. Moving them to an `InfoPlist.xcstrings` string catalog would let them be
  translated like the rest of the UI. See AccessorySetupKit for whether it's still needed.
- `CFBundleLocalizations` in `Info.plist` lists all 13 languages, the same as
  `composeApp/src/androidMain/res/xml/locales_config.xml` and the `composeResources/values-<lang>`
  folders. Keep them in step (CLAUDE.md, TRANSLATING.md):
  - `NSLocale.currentLocale` only takes a language the bundle declares, and `IosLocaleFormatter`
    formats dates with it, so a language missing there shows its dates in English.
  - iOS offers the app's language setting once the bundle declares more than one language.
- Compose resources pick the strings from `NSLocale.preferredLanguages`, which follows that
  setting, so the strings need nothing iOS specific.
