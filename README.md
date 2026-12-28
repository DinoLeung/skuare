# Skuare

[<img src="skuare.svg" alt="Skuare logo" style="width:250px;"/>](https://www.figma.com/design/d3FSprHwpx7VGzW2kGQ22f/skuare-logo?node-id=0-1&t=pECI8TgSyTc6zGij-1)

An alternative companion app that connects G-Shock watches via BLE.

<p>
  <a href="https://play.google.com/store/apps/details?id=xyz.d1n0"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="54" align="middle"/></a>
  <a href="https://ko-fi.com/J3J1WRFA"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="ko-fi" height="36" align="middle"/></a>
</p>

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Time zones" width="160"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="Alarms" width="160"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="Timer" width="160"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" alt="Reminders" width="160"/>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" alt="Watch settings" width="160"/>
</p>

## At a glance

- Skuare has no account and no network permission. All data stays on the phone.
- Skuare sets the time, home and world time zones, alarms, timer, reminders and watch settings.
  For the full list, see [Supported watch features](#supported-watch-features).
- On Android, Skuare adjusts the watch time in the background when the watch connects.
- Several watches can be connected at the same time (from version 0.2.1, now a pre-release).
- Skuare works with square and round watches. See [Compatibility](#compatibility).

## Library

The Bluetooth protocol code is in [kasio](kasio/README.md), a separate Kotlin library in this
repository. Other projects can use it to talk to G-Shock watches.

## Install

Skuare needs Android 13 or later.

Download `composeApp-release.apk` from the
[latest GitHub release](https://github.com/DinoLeung/skuare/releases/latest).

There is no iOS release at this time.

### Pair your watch

1. Open Skuare. Give the Bluetooth permission.
2. On the watch, push and hold the MODE button (lower-left) until the watch starts to connect.
3. In Skuare, tap **+**. Select the watch.

From version 0.2.1, Skuare stays on the list of paired watches. When the card of the watch shows
**Connected**, tap **Open** to see the watch screens.

If you do not have a watch, open the title bar menu and select **Connect to a demo watch**.

### Test a release candidate

Release candidates (`-rc` tags) are available as
[GitHub pre-releases](https://github.com/DinoLeung/skuare/releases) and on the Google Play open
testing track. If you find a problem, or if
your watch is not in the [Compatibility](#compatibility) table, please
[open an issue](https://github.com/DinoLeung/skuare/issues).

## Background

In October 2024, a significant [data breach](https://world.casio.com/news/2025/0107-incident)
occurred, compromising the personal information of thousands of individuals, including employees,
business partners, and customers.
This incident raised concerns about how user data is handled, especially considering that the
official app stores geolocation data online.

As a long-time enthusiast of Casio watches and a proponent of user privacy, I was motivated to
develop Skuare—a minimal app that speaks the G-Shock Bluetooth protocol.
G-Shock watches are renowned for their robustness, and Skuare aims to be just as tough on privacy:
no personal data is ever sent over the internet.

The Bluetooth protocol was worked out mainly by capturing and analysing traffic between the official
Casio app and my own watches.
[GShockAPI](https://github.com/izivkov/GShockAPI) was a valuable starting point for this research and
helped identify several packet opcodes.
Skuare's code is written from scratch.

## Compatibility

Skuare supports the following watch models and Casio modules:

| Model      | Module         | Status           |
|------------|----------------|------------------|
| GMW-B5000  | [3459], [3539] | Tested           |
| GW-B5600   | [3461], [3540] | Tested           |
| MRG-B5000  | [3501]         | Community tested |
| GCW-B5000  | [3543]         | Community tested |
| GW-BX5600  | [3578]         | Tested           |
| GMW-BZ5000 | [3575]         | Community tested |
| DW-B5600   | [3509]         | Untested         |
| GA-B2100   | [5689]         | Tested           |
| GM-B2100   | [5691]         | Community tested |
| GBM-2100   | [5729]         | Untested         |

[3459]: https://shockbase.org/watches/modules_dyn.php?module=3459
[3539]: https://shockbase.org/watches/modules_dyn.php?module=3539
[3461]: https://shockbase.org/watches/modules_dyn.php?module=3461
[3540]: https://shockbase.org/watches/modules_dyn.php?module=3540
[3501]: https://shockbase.org/watches/modules_dyn.php?module=3501
[3543]: https://shockbase.org/watches/modules_dyn.php?module=3543
[3578]: https://shockbase.org/watches/modules_dyn.php?module=3578
[3575]: https://shockbase.org/watches/modules_dyn.php?module=3575
[3509]: https://shockbase.org/watches/modules_dyn.php?module=3509
[5689]: https://shockbase.org/watches/modules_dyn.php?module=5689
[5691]: https://shockbase.org/watches/modules_dyn.php?module=5691
[5729]: https://shockbase.org/watches/modules_dyn.php?module=5729

- **Tested**: tested on my own watches.
- **Community tested**: reported working by users.
- **Untested**: should work, as it shares its protocol with a tested model, but no one has
  confirmed it yet. If you own one, please
  [open a watch test report](https://github.com/DinoLeung/skuare/issues/new?template=watch_report.yml)
  to say how it went.

Other watches can be paired too. They start with only a home clock and one world clock; adjust
the watch features from Adjust watch features in the title bar's menu to match the watch.

## Why rebuild everything when [GShockAPI](https://github.com/izivkov/GShockAPI/tree/main) already exists?

[GShockAPI](https://github.com/izivkov/GShockAPI/tree/main) offers broader support for multiple
Casio watch models.
However, I wanted a structure tailored more closely to my own preferences and found rebuilding from
scratch to be an
excellent opportunity to learn JetBrains Compose Multiplatform and core BLE communication concepts.

## Supported watch features

- [x] Watch settings
    - [x] Watch name
    - [ ] Battery level
    - [x] BLE connection timeout
    - [x] Time adjustment settings
    - [x] Date time display preference
    - [x] Power saving mode
    - [x] Backlight duration
    - [x] Auto backlight
    - [x] Button tone
- [x] Time adjustment procedure
- [x] Home timezone and world timezone
    - [x] Timezone names, info and DST settings
        - Currently ignores outputs from the watch, it always uses values from timezones lookup
          tables.
    - [x] Timezone gps coordinates and radio signal ID
        - For home time timezones, it tries to get coordinates from the equivalent world timezone.
- [x] Alarms
    - [x] Hourly Signal
- [x] Timer
- [x] Reminders title and config
- [x] Hand adjustment (home position correction) on analog watches
    - [x] Clock hands and mode hand
- [x] Lower-right button, both optional and off until turned on in App settings
    - [x] Short press: record the phone's location, kept only on the phone, listed in Recorded
      locations
    - [x] Long press: find the phone, it rings like an alarm, also in silent mode, at full volume
      unless turned off, with its own tone or your ringtone (Android only for now)

## Roadmap

- [x] Map out the data models
- [x] Implement BLE communication protocol
- [x] Simple UI to pair and interact with the watch
- [x] Local sqlite or shared preference to keep track of paired watches
- [ ] Support auto time adjustment procedure when app is not in foreground
    - [x] Android companion device manager
    - [ ] iOS bluetooth central
- [ ] Figure out unknown packets

## Translations

From version 0.2.1 (now a pre-release), Skuare is available in 30 languages: Cantonese, Czech,
Danish, Dutch, English, Finnish, French, German, Greek, Hungarian, Indonesian, Italian, Japanese,
Korean, Kriol (partial), Malay, Norwegian Bokmål, Polish, Portuguese (Brazil), Romanian, Russian,
Simplified Chinese, Spanish, Swedish, Thai, Traditional Chinese (Hong Kong), Traditional Chinese
(Taiwan), Turkish, Ukrainian and Vietnamese. Version 0.2.0 has English and Traditional Chinese
(Hong Kong and Taiwan). To add a language or improve one, see [TRANSLATING.md](TRANSLATING.md).

## Contributing

Bug reports, watch test reports, translations and pull requests are welcome. See
[CONTRIBUTING.md](CONTRIBUTING.md) for how to set up, test and send a change.

## License and reuse

Copyright (C) 2024-2026 Dino Leung and contributors

Skuare is licensed under the [GNU General Public License v3](LICENSE). If you distribute software
that includes Skuare's code, modified or not, you must follow that license, including keeping the
copyright notices and making its source code available under the GPLv3.

The protocol notes in [`research/`](research) come mainly from Skuare's own captures and testing,
with other sources credited where used. If they help your project, a credit and a link back to
Skuare would be appreciated.

Some translated city names come from Unicode CLDR, under its own license. See
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Disclaimer

This project is an independent, open-source implementation for communicating with Casio watches over
Bluetooth. It is not affiliated with, endorsed by, or sponsored by Casio Computer Co., Ltd.
All brand names and trademarks are the property of their respective owners.
Google Play and the Google Play logo are trademarks of Google LLC.

The Bluetooth communication protocol and data formats used by Casio watches were independently
reverse-engineered through behavioral observation and traffic analysis.
No proprietary source code or copyrighted assets from Casio or its applications are included in this
project.
