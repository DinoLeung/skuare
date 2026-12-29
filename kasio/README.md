# kasio

kasio is a Kotlin library that connects to Casio G-Shock watches over Bluetooth Low Energy and
reads or writes their settings, such as the clock, alarms, timer, reminders and watch
settings. It has no user interface and no network code. It runs on Android 13 (API 33) or later,
and on iOS and macOS (arm64). It also runs in the iOS simulator on Intel Macs (x64).

kasio is the protocol library behind [Skuare](../README.md), a companion app for G-Shock watches.
Skuare is the first user of kasio, and kasio is developed in the same repository.

## Supported watches

kasio works with the watches listed in the
[Compatibility](../README.md#compatibility) table of the Skuare README. A watch marked Untested
is not confirmed to work.

## Changes

Each version has notes on the [releases page](https://github.com/DinoLeung/skuare/releases), under
its `kasio-x.y.z` tag.

## License

kasio is licensed under GPL-3.0-only, see [LICENSE](../LICENSE).

## Use kasio

kasio is on Maven Central:

```kotlin
implementation("xyz.d1n0:kasio:0.1.0")
```

### From source

To try changes that are not released yet, include this repository in your build as a Gradle
composite build. You can keep a copy of it anywhere, for example as a git submodule of your
project.

Your build must use the same Android Gradle plugin version as this repository, see `agp` in
[`gradle/libs.versions.toml`](../gradle/libs.versions.toml). Gradle refuses to mix two versions.

In your `settings.gradle.kts`:

```kotlin
includeBuild("path/to/skuare") {
	dependencySubstitution {
		substitute(module("xyz.d1n0:kasio")).using(project(":kasio"))
	}
}
```

Then depend on it in your module:

```kotlin
implementation("xyz.d1n0:kasio")
```

## Permissions

kasio does not declare or ask for any permission, your app does.

On Android, declare the Bluetooth permissions in your manifest, and ask the user to grant them
before you scan or connect. Without the `neverForLocation` flag, scanning also needs the location
permission.

```xml
<uses-permission
	android:name="android.permission.BLUETOOTH_SCAN"
	android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
```

On iOS, add `NSBluetoothAlwaysUsageDescription` to your `Info.plist`.

## Connect and read

Find a watch with `Watch.scanner`, then connect to it with a `Watch`:

```kotlin
import kotlinx.coroutines.flow.first
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.readName
import xyz.d1n0.kasio.model.readTimer

Watch.scanner.advertisements.first().let { advertisement ->
	val watch = Watch(advertisement.peripheral(), advertisedName = advertisement.name)
	try {
		watch.connect()
		val name = watch.readName().getOrThrow()
		val timer = watch.readTimer().getOrThrow()
	} finally {
		watch.disconnect()
		watch.close()
	}
}
```

On Android, `WatchPeripheral(bluetoothDevice)` creates the peripheral from a `BluetoothDevice`,
for example one from the Companion Device Manager. On iOS, `WatchPeripheral(identifier)` creates
it from a stored peripheral identifier.

kasio decides the watch model from the name the watch advertises. Do not change that name unless
you know what you are doing, see `@DelicateKasioApi` below.

## Logging

kasio logs through [Kermit](https://github.com/touchlab/Kermit), tagged `kasio`. By default it
writes to the platform log at every severity. To change where the lines go, assign your own
logger, or change the writers and the minimum severity of the current one:

```kotlin
KasioLog.logger = Logger(
	config = loggerConfigInit(platformLogWriter(), minSeverity = Severity.Warn),
	tag = "kasio",
)
```

## Demo watch

To try an app or to run tests without a watch, use the demo watch. It uses no Bluetooth. Writes
are kept in memory and requests are answered from them:

```kotlin
val watch = Watch.demo()
watch.connect()
```

## `@DelicateKasioApi`

Some APIs can make kasio assume the wrong watch, without any error. They are marked with
`@DelicateKasioApi`, and you must opt in to use them. Read the documentation of the API before you
opt in. Most users do not need them.

## Development

Run the library tests with `./gradlew :kasio:allTests` from the repository root. Apple targets
build on macOS only.
