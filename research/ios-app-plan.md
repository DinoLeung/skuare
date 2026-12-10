# iOS app plan

What iOS needs to reach the Android app's features. Started 2026-10-17 as notes on background time
adjustment only. Since 2026-12-10 the scope is a complete iOS app: background time adjustment,
recording the phone's location on a lower-right short press, and find phone on a lower-right long
press, plus whatever else is missing to ship it.

Nothing iOS-specific has run on a device yet. There's no Mac, so iOS code is only type-checked
(`compileIosMainKotlinMetadata` on Linux). Each part below needs a Mac and an iPhone before it can
be called done.

## Where iOS stands (2026-12-10)

| Feature | Android | iOS |
| --- | --- | --- |
| Connect from the app, pair, watch screens | done | shared code, never run on a device |
| Choosing a watch when pairing | CDM picker (`rememberWatchPicker`) | none, connects to the first watch that advertises |
| Background time adjustment | done, CDM + `WatchSyncService` | `UnsupportedWatchPresenceMonitor` |
| Lower-left long press opens the app | done, the connection notification | nothing, needs background sync, no notification on iOS (decided) |
| Location recording (lower-right short press) | done | `IosLocationProvider` written, hidden until background sync |
| Find phone (lower-right long press) | done, `AndroidPhoneRinger` + notification with Stop | `UnsupportedPhoneRinger`, card shows "not available" |
| Custom find phone sound | done | `UnsupportedCustomSoundStore`, no picker |
| Recorded locations, map link | done, `geo:` | `AppleMapsLinks` with `maps://`, see below |
| Dates and numbers | `AndroidLocaleFormatter` | `IosLocaleFormatter`, never run |
| Languages | done | `CFBundleLocalizations` lists all 13, permission texts English only |

App settings only shows location recording and find phone where `WatchPresenceMonitor.isSupported`
is true too (`AppSettingsScreenViewModel`), both run in background sessions only. So background
sync comes first, the other two are unreachable without it.

## Platform seams, checked against the code 2026-12-10

The common interfaces cover all three features. No new common interface or `expect` is needed,
what's missing is the iOS implementations, an iOS app entry point and Info.plist entries.

| Seam | Android | iOS today | Fits iOS? |
| --- | --- | --- | --- |
| `WatchPresenceMonitor` | `CompanionWatchPresenceMonitor` | `UnsupportedWatchPresenceMonitor` | Yes. `register` starts a pending connect to `PairedWatch.peripheralId`, `unregister` cancels it. iOS also has to arm every paired watch again at each launch, CDM keeps its own list. That's an iOS-only start function, not an interface change |
| `WatchConnectionNotifier` | `AndroidWatchConnectionNotifier`, foreground service notification | `None` | Yes, `None` stays. iOS has no ongoing notification. The ringing notification is driven by `PhoneFinder.ringing`, as on Android. No open-app notification on iOS, see the lower-left long press |
| `LocationProvider` | `AndroidLocationProvider` | `IosLocationProvider`, bound | Yes |
| `PhoneRinger` | `AndroidPhoneRinger` | `UnsupportedPhoneRinger` | Yes. `canForceMaxVolume = false` is already handled by App settings. `isSupported` is a constant, so it's decided by the spike below, not at runtime |
| `CustomSoundStore` | `AndroidCustomSoundStore` | `UnsupportedCustomSoundStore` | Yes |
| `MapLinkBuilder` | `GeoUriMapLinks` | `AppleMapsLinks` | Yes, the link format needs changing (below) |
| `LocaleFormatter` | `AndroidLocaleFormatter` | `IosLocaleFormatter` | Yes, untested |
| `expect rememberWatchPicker` | CDM dialog | returns null | Yes, returns null or an in-app scan list (below) |
| `expect rememberAudioFilePicker` | SAF picker | returns null | Yes |
| `expect appVersion`, `dynamicColorScheme`, `SkuareDatabaseConstructor`, `platformModule` | done | done | Yes |

Data the seams rely on, already in place:

- `PairedWatch.peripheralId` (schema 10) holds `Watch.idOf(peripheral)`, the CoreBluetooth UUID
  on iOS. `pair` stores it before calling `register`, `runBackground` updates it if iOS hands out a
  new one, and `findByPeripheralId` finds the row before connecting. The old note that a UUID needs
  a new column is done, no schema change is needed for iOS.
- `platformAssociationId` stays Android-only.
- moko's `REMOTE_NOTIFICATION` on iOS only calls `requestAuthorizationWithOptions` (sound, alert,
  badge, CarPlay), it doesn't register for push. Fine for an offline app. The pairing screen asks
  for it once `isSupported` is true.

Koin: `WatchSessionHandler` takes `WatchPresenceMonitor`, so the iOS monitor can't take the session
handler in its constructor. Keep them apart, as Android does with CDM and `WatchSyncService`: the
monitor only arms and cancels pending connects and reports a connected watch, a separate iOS class
(the `WatchSyncService` equivalent) runs `runBackground` on it.

## App lifecycle

- iOS relaunches a terminated app into the background for Bluetooth events without showing a
  scene. Today Koin only starts in `MainViewController` (`ComposeUIViewController`'s `configure`),
  which a background launch never reaches. Add a `UIApplicationDelegate` to `iOSApp.swift`
  (`@UIApplicationDelegateAdaptor`) and call one iosMain entry function from
  `application(_:didFinishLaunchingWithOptions:)`: start Koin, then arm the paired watches.
  `initKoin` already does nothing when Koin is running, so `MainViewController` can keep calling
  it.
- `CentralManager.configure { stateRestoration = true }` must run before Kable creates its central
  manager, i.e. first thing in that entry function. Kable throws if it's already initialised.
- Each background wake gives the app about 10 s. `runBackground` allows 60 s for the session plus
  10 s for the location read. Wrap each session in `UIApplication.beginBackgroundTask` /
  `endBackgroundTask` to get more time (around 30 s, not guaranteed), and check what the 60 s
  timeout does when iOS suspends the app partway.
- The database is in the documents directory (`SkuareDatabase.ios.kt`) with the default file
  protection, readable after the first unlock since boot. Test a watch connecting after a reboot
  before the phone is unlocked. The session should fail cleanly, not lose the install token.

## Background time adjustment

Approach, unchanged from the first notes:

- `bluetooth-central` in `UIBackgroundModes`.
- A central manager with a restore identifier, so iOS keeps the pending connects and relaunches
  the app for them after it was terminated.
- A pending connect to each paired watch, by `peripheralId`. CoreBluetooth connect requests don't
  time out, iOS connects when the watch advertises (button press or its own auto sync) and wakes
  the app.
- On connect, run `WatchSessionHandler.runBackground` with that peripheral.
- After every session, background or foreground, arm the pending connect again, it's used up by
  the connection.

Things to sort out:

- Kable 0.46 (checked in its sources 2026-12-10, also true for 0.45) has the `stateRestoration`
  flag, but `CentralManagerDelegate.willRestoreState` does nothing, and its `CBCentralManager` is
  internal. Two ways to try, spike both first:
  1. Kable only: the pending connect is a `Peripheral(uuid).connect()` coroutine that's left
     waiting. On a relaunch, create the peripherals again and call `connect()` again. Risk: the
     restored manager reports `didConnect` before anyone is waiting, and two `Peripheral` objects
     for the same CBPeripheral (pending connect and session) step on each other.
  2. Our own `CBCentralManager` with its own restore identifier for the pending connects, handing
     the UUID to Kable for the session. The link stays up while either manager holds it, so ours
     has to cancel its connection after the session too.
- Re-arming right after a disconnect may reconnect at once if the watch still advertises for a
  moment. Android's CDM has a similar quirk (about 10 s before a watch counts as gone). Check how
  long the watch advertises after a disconnect and delay re-arming if needed.
- A watch connecting while the app is connected to another one gets `BackgroundSessionResult.Busy`
  and is disconnected. Re-arm it, and check whether the watch retries.
- If iOS gives a watch a new UUID (phone restored, Bluetooth reset), the pending connect never
  fires. Connecting from the app stores the new one, the user has to do that once.
- Whether a pending connect survives the user force quitting the app is up to iOS, test it.
- Lower-left long press: no notification on iOS (decided 2026-12-10). Android's ongoing
  connection notification is there because Google Play requires one for a connected-device
  foreground service, the App Store has no such rule. `runBackground` adjusts the time and holds the
  watch in `pendingForegroundWatch`, the pairing screen takes it when the user opens the app, as on
  Android. Test how long the watch stays connected while the app is suspended.

## Location recording

`IosLocationProvider` is written (CoreLocation, `requestLocation`, "Always" authorization through
moko's `LOCATION` then `BACKGROUND_LOCATION`), and the location usage texts are in Info.plist. Left:

- Run it once background sync works: does `requestLocation` from a Bluetooth-woken app give a fix
  within the time left, and does the `lastKnownLocation` fallback have anything?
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
App settings. The iOS plan from the TODOs in `PlatformModule.ios.kt`:

- `IosPhoneRinger`: `AVAudioSession` category `.playback` (plays with the silent switch on),
  `AVAudioPlayer(data:)` with `numberOfLoops = -1` and `volume = 1`, until the coroutine is
  cancelled, then deactivate the session. `canForceMaxVolume = false`, iOS has no public API to
  raise the system volume. `forceMaxVolume = false` (Play sound) plays the same way.
  `canPlay` = whether `AVAudioPlayer(data:)` initialises. Vibrate with
  `AudioServicesPlaySystemSound(kSystemSoundID_Vibrate)` on a timer while ringing.
- Spike first: can a Bluetooth-woken app start playback in the background? It needs `audio` in
  `UIBackgroundModes`, and iOS refuses to start a non-mixable session from the background, so it
  may need `.mixWithOthers` (plays over music instead of pausing it). If playback starts, the
  `audio` mode also keeps the app alive while it rings. If it can't start, the fallback is a
  time-sensitive local notification with the sound: at most 30 s, follows the ringer volume and
  the silent switch, so "until stopped" and long ring lengths don't work then. Whether to ship
  that is deferred, see the end. `isSupported` and the App settings card follow from the spike.
- App Review may question `audio` in a watch app. Ringing the phone on request is a user-visible
  audio feature, note it in the review notes.
- The notification with Stop: a time-sensitive `UNNotificationRequest` while `PhoneFinder.ringing`,
  a `UNNotificationCategory` with a Stop action and `customDismissAction`, both calling
  `PhoneFinder.stop()`. Time-sensitive needs the Time Sensitive Notifications capability.
  Collected from `PhoneFinder.ringing` and `ringEndsAt` like `WatchSyncService.onCreate` does,
  removed when ringing stops.
- `IosCustomSoundStore`: the copy in `Application Support/find_phone/custom.<ext>`, written to a
  temporary file then moved over the old one, marked `NSURLIsExcludedFromBackupKey`, like
  `AndroidCustomSoundStore`. Pass the extension as `AVAudioPlayer`'s `fileTypeHint`.
- `rememberAudioFilePicker`: `UIDocumentPickerViewController(forOpeningContentTypes = [UTTypeAudio],
  asCopy = true)` presented from the Compose view controller. A copy needs no security-scoped
  access. `PickedAudio`: `displayName` = `lastPathComponent`, `sizeBytes` from `NSURLFileSizeKey`,
  `read` = at most `maxBytes` through `NSFileHandle.readDataUpToLength` on `Dispatchers.IO`, not
  `NSData(contentsOfURL)`, which reads the whole file. Not `MPMediaPickerController`, songs that
  are DRM protected or only in iCloud have no readable file.
- Issue #45 asks whether compile-only code for the ringer, sound store and picker can go in before
  anyone has a device.

## Pairing and the rest

- Choosing a watch: the + FAB connects to the first watch that advertises. With several watches
  nearby that's a guess. An in-app scan list (shared Compose, from `Watch.scanner`) behind
  `rememberWatchPicker` on iOS would fix it. iOS gives an advertised name to a watch it has seen,
  the session code already falls back to the stored one when it doesn't. Issue #36.
- Run the whole app on a device once: pairing, every watch screen, the date fields, date picker,
  last sync time and reminder weekdays in a 12 and a 24 hour setting (`IosLocaleFormatter`), and
  the language setting.
- `UIRequiredDeviceCapabilities` lists `armv7`, from the project template. Change it to `arm64`
  or drop it.
- `CFBundleShortVersionString` and `CFBundleVersion` are fixed at 1.0 and 1, Android takes its
  version from Gradle. Tie them together before a release.

## Info.plist and project changes, all together

- `UIBackgroundModes`: `bluetooth-central`, and `audio` if the find phone spike works.
- Time Sensitive Notifications capability (entitlement) for the ringing notification.
- An app delegate in `iOSApp.swift` (see App lifecycle).
- `InfoPlist.xcstrings` to translate the Bluetooth and location usage texts (below).

## Order of work

One branch each, every step needs the Mac and the phone:

1. Spike: Kable-only vs own central manager, state restoration, re-arm timing. Write the results
   here before building on them.
2. App delegate, Koin and Kable start-up, `IosWatchPresenceMonitor`, the iOS background session
   runner, `bluetooth-central`. Background time adjustment and the lower-left long press work, the
   pairing screen asks for notifications.
3. Location recording: try `IosLocationProvider` and fix what the device shows, switch the map
   link.
4. Spike: background audio. Then `IosPhoneRinger`, the ringing notification with Stop.
5. `IosCustomSoundStore` and the audio file picker.
6. Watch picker scan list, the device pass over the rest, Info.plist clean-up, translated usage
   texts.

## Deferred

- Find phone falling back to a 30 s notification sound if background playback can't start: ship
  that with "until stopped" hidden, or keep find phone hidden on iOS? Deferred until the
  background audio spike shows what iOS allows (2026-12-10).
- An Apple developer account (paid) for the Time Sensitive Notifications capability and
  TestFlight. Later (2026-12-10).

## Bluetooth permission and languages

Found while making the UI translatable, 2026-11-18, updated 2026-12-10.

- `Info.plist` has `NSBluetoothAlwaysUsageDescription` (added 2026-12-06), iOS terminates an app
  that uses CoreBluetooth without it, in the foreground too. Its text is English only, like the
  location ones. Moving them to an `InfoPlist.xcstrings` string catalog would let them be
  translated like the rest of the UI.
- `CFBundleLocalizations` in `Info.plist` lists all 13 languages, the same as
  `composeApp/src/androidMain/res/xml/locales_config.xml` and the `composeResources/values-<lang>`
  folders. Keep them in step (CLAUDE.md, TRANSLATING.md):
  - `NSLocale.currentLocale` only takes a language the bundle declares, and `IosLocaleFormatter`
    formats dates with it, so a language missing there shows its dates in English.
  - iOS offers the app's language setting once the bundle declares more than one language.
- Compose resources pick the strings from `NSLocale.preferredLanguages`, which follows that
  setting, so the strings need nothing iOS specific.
