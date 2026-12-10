# Network time research

Research for an opt-in network time source, so the time written to the watch with `0x09` comes
from a better clock than the phone's. Written 2026-12-10, nothing is implemented yet.

The app is offline by design. Network time would be the first feature to reach the internet, so
it is off by default and only runs once the user turns it on. Option A below is the exception:
it reads the time Android already fetched and opens no connection of its own.

## Summary

- The phone clock is the largest error that can be fixed. Android checks the network time
  every 18 hours by default, and only moves the system clock when the new time is far enough
  from the current one. The official app writes a time that differs from the phone clock by a
  different amount each day, so it probably uses its own source (see
  [What the official app writes](#what-the-official-app-writes)).
- **Option A, Android only, no network access:** `SystemClock.currentNetworkTimeClock()`
  (API 33, the app's `minSdk`) returns the time from Android's own SNTP query, whether or not
  automatic time is on. It needs no permission and the app opens no socket. How accurate it is
  between refreshes still needs measuring.
- **Option B, our own SNTP query:** one 48-byte UDP exchange with an NTP server. The packet,
  its checks, the offset maths and the `kotlin.time.Clock` implementation all fit in
  `commonMain` with the standard library alone. Only the UDP send and receive needs a platform
  API: `java.net.DatagramSocket` on Android, Network.framework (or POSIX sockets) on iOS. Both
  ship with the OS, so no new library is needed.
- Android needs `android.permission.INTERNET` for option B. It is granted at install and can't
  be turned off at runtime, so the "opt-in" lives in an app setting, while the permission shows
  in the store listing for every user. Whether to put it in a separate build flavour is a
  decision still to make.
- NTP doesn't fix the BLE delay. The time leaves the phone 5–123 ms before it reaches the
  watch, and NTP doesn't change that.

## Why the phone clock isn't good enough

### What Android does

From [AOSP network time detection](https://source.android.com/docs/core/connect/time/network-time-detection):

- `network_time_update_service` queries `time.android.com` (Google Public NTP) with SNTP.
  It refreshes every 18 h (`config_ntpPollingInterval` = 64800000 ms) and retries a failure
  after 1 min (`config_ntpPollingIntervalShorter`). The timeout is 5 s (`config_ntpTimeout`).
- It suggests the time to `time_detector`, which only sets the system clock when the suggestion
  differs from the clock by more than a threshold. The docs don't give the value. It is in
  `ServiceConfigAccessorImpl.java` (not read yet). Below the threshold the phone clock stays
  wrong, and between refreshes it drifts with the crystal.
- A single SNTP query is accurate to half the round trip, so the docs give the worst case for
  a 5 s timeout as about 2.5 s.
- Telephony time (NITZ) is a lower-priority source with a resolution of whole seconds.

### iOS

iOS has no public network time API. With "Set Automatically" on, iOS keeps the system clock in
sync with Apple's time servers itself. This should be better than Android's large threshold,
but it hasn't been measured, so option B is mainly for Android. It works on iOS too.

### What the official app writes

From the 13 official-app captures analysed on 2026-11-27 (phone time zone +10:30):

- `0x09` byte 9 is the sub-second in 1/256 s. The watch answers the write about 100 ms after
  the next whole second of its new clock (write response delay + byte 9 / 256 = 1.07–1.16 s in
  all 13), so the watch uses the byte.
- No latency compensation. Within a day, the time in the packet minus the phone clock at HCI
  send is constant (6 captures on 2026-11-12 at −748 ±4 ms, different watches). Meanwhile
  HCI-to-air time (Number of Completed Packets) varies from 5 to 123 ms. The difference is
  mostly negative, so the time isn't pushed forward.
- The difference changes from day to day (−748, −165 to −233, +219, −398, −306, −281 ms), so
  the app probably uses a network time source and not `System.currentTimeMillis()`.
  Unconfirmed. The deciding test is a capture with the phone's automatic time off and its clock
  set 30 s wrong.

skuare scales the sub-second as `ms * 255 / 999` (`LocalDateTime.toByteArray` in
`BytesConverter.kt`), which is within about 4 ms of 1/256 s. That is small next to the errors
above and is a separate change if done.

## Error budget

| Source | Size | Fixed by NTP |
|---|---|---|
| Phone clock offset | unknown, up to seconds on Android (threshold and drift) | yes |
| SNTP query | ≤ round trip / 2, typically 5–50 ms on a good network | (new error) |
| BLE HCI → air | 5–123 ms seen, varies per write | no |
| Watch sub-second byte | 1/256 s ≈ 3.9 ms | no |

## Option A: `SystemClock.currentNetworkTimeClock()`

[Reference](https://developer.android.com/reference/android/os/SystemClock#currentNetworkTimeClock()):

- Added in API 33. skuare's `minSdk` is 33, so every supported phone has it.
- Returns a `java.time.Clock` "synchronized using a remote network source outside the device".
  It is "based on a recent successful synchronization event", so it is presumably the last
  SNTP result moved forward by the elapsed realtime. Its age is up to 18 h.
- Throws `DateTimeException` when no network time is available (no query has succeeded yet),
  so the app falls back to the system clock.
- Still works when the user has turned automatic time off.
- Consecutive calls can go backwards when the platform resyncs. That doesn't matter for one
  read per time write.
- The docs make no accuracy promise. It inherits the single-query error of Android's SNTP
  query plus drift since then.

Why it fits: no permission, no socket, no server choice, no privacy change. The app stays
offline. It is a thin `androidMain` actual behind the same interface as option B. It could even
be on by default and need no opt-in, but measure it first.

Measurement to do: log `currentNetworkTimeClock().instant()`, `Clock.System.now()` and an SNTP
sample (option B, from a debug build) together, a few times over a day or two, on one or two
phones.

## Option B: own SNTP query

### Shared and platform code

```
commonMain                                  platform (Koin)
─────────────────────────────────────────   ─────────────────────────────
SntpPacket   build request, parse reply     UdpExchange
SntpClient   checks, offset, round trip       android: DatagramSocket
OffsetClock  kotlin.time.Clock + offset       ios: Network.framework / posix
NetworkTimeSource  setting, fallback, logs
```

Only `UdpExchange` is per platform: send one datagram to `host:port`, return the first reply
or time out. Following the project's convention, it's an interface wired through Koin and not
an `expect class`.

```kotlin
interface UdpExchange {
	/** Sends [payload] to [host]:[port] and returns the first datagram back, or throws on timeout. */
	suspend fun exchange(host: String, port: Int, payload: ByteArray, timeout: Duration): ByteArray
}
```

### The `Clock`

`kotlin.time.Clock` is an interface with one function, `now(): Instant`, so the network clock
is the system clock plus a measured offset:

```kotlin
class OffsetClock(private val base: Clock, val offset: Duration) : Clock {
	override fun now(): Instant = base.now() + offset
}

fun Clock.offsetBy(offset: Duration): Clock = OffsetClock(this, offset)
```

The obvious alternative stores the server's instant together with a `TimeSource.Monotonic`
mark and returns `instant + mark.elapsedNow()`. Changing the wall clock doesn't affect it, but
on Android `TimeSource.Monotonic` is `System.nanoTime()`, which stops in deep sleep, so an
anchor kept across sleep falls behind. Keeping an offset to the system clock avoids that.
Either way, the plan below measures the offset right before each time write and drops it after,
so the window is a few seconds and neither problem comes up. Don't cache an offset across syncs.

### SNTP v4 packet (RFC 4330 / RFC 5905)

48 bytes, big-endian. Timestamps are 64-bit: seconds since 1900-01-01 UTC, then a 32-bit binary
fraction.

| Offset | Field | Request | Reply check |
|---|---|---|---|
| 0 | LI (2 bits), VN (3), Mode (3) | `0x23` (LI 0, v4, client) | mode 4 (server), LI ≠ 3 (unsynchronised) |
| 1 | Stratum | 0 | 1–15. 0 is a kiss-o'-death (refid `RATE`, `DENY`, `RSTR`): stop and back off |
| 2 | Poll | 0 | |
| 3 | Precision | 0 | |
| 4–7 | Root delay | 0 | |
| 8–11 | Root dispersion | 0 | could reject a large value |
| 12–15 | Reference ID | 0 | ASCII kiss code when stratum is 0 |
| 16–23 | Reference timestamp | 0 | |
| 24–31 | Origin timestamp | 0 | must equal our transmit timestamp |
| 32–39 | Receive timestamp (t2) | 0 | |
| 40–47 | Transmit timestamp (t3) | random nonce | non-zero |

The request's transmit timestamp is only echoed back as the origin timestamp. We measure our
send time locally, so the field can hold 8 random bytes instead of the phone's time. This hides
the phone clock from the server and makes the origin check work as anti-spoofing (this is what
the NTP data minimisation draft suggests for clients).

Converting to an `Instant`, including the 2036 era rollover:

```kotlin
private const val NTP_TO_UNIX_SECONDS = 2_208_988_800L

fun ntpTimestampToInstant(seconds: UInt, fraction: UInt): Instant {
	// era 0 ends 2036-02-07; a value with the top bit clear is read as era 1, valid 1968–2104
	val ntpSeconds = seconds.toLong() + if (seconds < 0x8000_0000u) 1L shl 32 else 0L
	val nanos = (fraction.toLong() * 1_000_000_000L) ushr 32
	return Instant.fromEpochSeconds(ntpSeconds - NTP_TO_UNIX_SECONDS, nanos)
}
```

### Offset and round trip

t1 = send time and t4 = receive time come from our clock. t2 and t3 come from the server.

```
offset     = ((t2 − t1) + (t3 − t4)) / 2
round trip = (t4 − t1) − (t3 − t2)
```

Take t1 from `Clock.System.now()` and t4 as t1 plus a `TimeSource.Monotonic` mark's elapsed
time, so a wall clock change during the query doesn't corrupt the round trip:

```kotlin
val t1 = base.now()
val mark = monotonic.markNow()
val reply = udp.exchange(host, 123, request, timeout)
val t4 = t1 + mark.elapsedNow()
```

Inject the `Clock` and `TimeSource` into `SntpClient`, so `commonTest` can drive it with a fixed
clock and the standard library's `TestTimeSource`.

Error is at most round trip / 2, and only when the route is asymmetric. Reject a sample whose
round trip is over a limit (for example 500 ms) and fall back to the system clock. One query per
sync is enough. Taking the lowest-round-trip of several queries (what chrony's `iburst` does,
2 s apart) costs seconds a background sync doesn't need. If a single sample proves noisy in
the measurements, revisit this.

### Android transport

`java.net.DatagramSocket` is part of the Android SDK. Set `soTimeout`, run it on
`Dispatchers.IO` and resolve the host with `InetAddress.getByName` (IPv4 and IPv6).

- Needs `<uses-permission android:name="android.permission.INTERNET" />`. It's a normal
  permission: granted at install, not shown as a runtime prompt and not revocable by the user.
  Play and F-Droid list it. The app setting is what makes the feature opt-in.
- Android's own `android.net.SntpClient` is `@hide`, so the app can't call it. Its AOSP source
  is a useful reference for the reply checks.

### iOS transport

Kotlin/Native reaches both through cinterop, with no extra library:

- **Network.framework** (`platform.Network`: `nw_connection_create` with a UDP
  `nw_parameters_t`, `nw_connection_send` and `nw_connection_receive`). Apple's
  [TN3151](https://developer.apple.com/tutorials/data/documentation/technotes/tn3151-choosing-the-right-networking-api.md)
  makes it the default. It connects by name, follows network changes and works with VPN On
  Demand. More interop work (blocks, `dispatch_data_t`, a dispatch queue).
- **POSIX sockets** (`platform.posix`: `getaddrinfo`, `socket`, `sendto`, `recvfrom` with
  `SO_RCVTIMEO`). Simple and synchronous, run on `Dispatchers.IO`. Apple only accepts it for
  compatibility. It has no connect-by-name, so VPN On Demand doesn't work, and
  [a forum thread](https://developer.apple.com/forums/thread/48996) reports that it doesn't
  wake the cellular radio.

Network.framework is the better choice. iOS needs no permission for an internet server. A
server on the local network (a user-entered LAN address) would trigger the Local Network prompt
and need `NSLocalNetworkUsageDescription`. iOS only builds on macOS, so this part is checked
there.

### Not used: ktor-network

ktor-network would make the UDP part common too, but it's a dependency, and CLAUDE.md rules out
networking dependencies.

## Server

- **NTP Pool:** software that ships it as a default must
  [ask for a vendor zone](https://ntppool.org/vendors) (`0.skuare.pool.ntp.org` …). Open
  source projects are welcome but still register. Shipping the plain `pool.ntp.org` names as a
  default is not allowed.
- **`time.android.com` / `time.google.com`:** Google Public NTP, the same source as option A.
  It smears leap seconds over 24 h, while most other servers step. This only matters within a
  day of a leap second.
- **`time.apple.com`, `time.cloudflare.com`:** large anycast services that don't need
  registering.
- The user can enter their own host (a home server or a GPS-disciplined source), see
  [Settings](#settings).

Open: the default. A Pool vendor zone is the neutral choice but needs an application.
`time.cloudflare.com` works today without one.

## Security and privacy

- SNTP is unauthenticated. Someone on the network path can shift the time we write. NTS
  (RFC 8915) fixes that but needs TLS 1.3 and AEAD, which is out of scope without libraries.
  Mitigations: the random origin nonce (stops blind off-path spoofing), and a limit on the
  offset that is applied without asking. For example, above 10 minutes, log it and use the
  system clock, since a correct phone is never that far off.
- The server sees the phone's IP address and when it syncs. The nonce means it doesn't see the
  phone clock. Say this in the setting's description and in the privacy text.
- Any failure (no network, timeout, checks fail, kiss-o'-death) falls back to the system clock
  silently, so a sync never fails because of NTP. Log which source was used.

## Wiring into the time write

Today `Watch.writeTime` builds the packet with `Clock.getCurrentDateTimePacket`, which calls
`getCurrentDateTime(now = KotlinClock.System.now())`. Changes:

1. `getCurrentDateTimePacket(delay, now: Instant)` and `Watch.writeTime(clock: Clock)`,
   reading `clock.now()` right before `writeOrThrow`, as it does now.
2. `Watch.adjustTime(clock: Clock = Clock.System)` and `ConnectedWatch.adjustTime(clock)`.
3. A `NetworkTimeSource` in `commonMain`, `suspend fun clock(): Clock`, that returns
   `Clock.System` when the setting is off, or `Clock.System.offsetBy(offset)` after a
   successful query. It reads the setting and the server (see [Settings](#settings)) at each
   sync and passes the host to `SntpClient`, which hands it to `UdpExchange.exchange(host, 123,
   …)`. Nothing below `NetworkTimeSource` stores a server.
4. In `WatchSessionHandler.adjustTimeAndRecord`, start the query with `async` when the sync
   starts, so it runs alongside the clock request and the time zone writes. Await it with a
   timeout just before `writeTime`, so the sync gets no slower.

The offset is measured against the system clock and applied a second or two later. That's
fine, because the offset doesn't change in that time.

### Settings

The server is configurable with option B only. `UdpExchange` takes the host on every call, so
any server works: a public one, a home server, or a GPS-disciplined one. Option A always uses
the server Android is configured with (`config_ntpServers`, usually `time.android.com`), and
apps can't change it.

The settings go in `AppSettings` (Room) next to location recording and find phone, through
`AppSettingsRepository`, which reads a missing row as the defaults:

| Column | Type | Default | Meaning |
|---|---|---|---|
| `networkTimeEnabled` | `Boolean` | `false` | the opt-in, off means no query and no socket |
| `networkTimeServer` | `String?` | `null` | `null` = the built-in default server (see [Server](#server)) |

- `null` rather than the default host stored in the row, so changing the built-in default in a
  later release reaches everyone who never typed their own.
- Read at each sync (`networkTimeSettings()`), like `findPhoneSettings()`, so a change applies
  at the next sync without a restart.
- Validation on save: trim it, and accept a hostname, an IPv4 address or an IPv6 address
  (bracketed or bare) with no scheme and no port. Port 123 is fixed. Typed validation errors go
  through `ValidationException`/`userMessage`, see CLAUDE.md. Whether the host resolves is only
  known at sync time. A failure there is logged and falls back to the system clock like any
  other network time failure.
- The screen shows the default server as the field's placeholder, with a reset action that
  stores `null`. Text comes from string resources.
- A schema change: version bump, a migration next to the existing ones in `data/database`
  (both columns with their defaults), the exported schema JSON and a migration test.
- iOS: a server on the local network brings up the Local Network prompt at the first query,
  so `NSLocalNetworkUsageDescription` goes into `Info.plist` together with the feature.

## Tests (`commonTest`)

- `SntpPacket`: request bytes; parse a real reply. Capture one with
  `tshark -i any -f "udp port 123"` while running `sntp` or `chronyd -q` against the chosen
  server, and keep the bytes in the test like the BLE captures.
- `ntpTimestampToInstant`: a known date, the fraction rounding, both sides of the 2036
  rollover.
- `SntpClient` with a fake `UdpExchange` and `TestTimeSource`: offset and round trip maths;
  rejects a wrong origin, mode ≠ 4, LI 3, stratum 0 (`RATE`), a zero transmit timestamp, a
  round trip over the limit, an offset over the limit.
- `NetworkTimeSource`: setting off → system clock without a query; failure → system clock;
  `null` server → the default host reaches `UdpExchange`; a set server → that host does.
- Server validation: hostnames, IPv4, bare and bracketed IPv6 accepted; a scheme, a port,
  spaces and an empty string rejected.
- Migration test for the two new `AppSettings` columns.

## Opt-in and the offline rule

- Setting off by default, with a description that says it contacts a time server. Text comes
  from string resources.
- Update CLAUDE.md ("no networking dependencies" still holds, "offline by design" gets an
  exception), the README, store descriptions and any privacy statement.
- If option A is good enough, it could ship first with no permission. Option B is then only
  for users who want a fresher or self-chosen source.

## Open questions

- How accurate `currentNetworkTimeClock()` is in practice, and how quickly it ages (measure
  as described in option A).
- The `time_detector` threshold value (`ServiceConfigAccessorImpl.java`), and how far real
  phones drift between refreshes.
- Does the official app use network time? Capture with automatic time off and the clock set
  wrong. A PCAPdroid capture of the official app would also show whether it uses UDP 123 or an
  HTTPS time endpoint.
- INTERNET permission in every build, or in a separate build flavour (for example a variant
  without it for F-Droid).
- Default server: apply for a Pool vendor zone, or start with `time.cloudflare.com`.
- Push the time forward to cover BLE latency (the existing `delay` parameter)? The official app
  doesn't, and HCI-to-air time varies from 5 to 123 ms, so a fixed shift only takes off the
  average.
