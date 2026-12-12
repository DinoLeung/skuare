# Changelog

All notable changes to kasio are listed here. kasio follows [Semantic Versioning](https://semver.org/).

## 0.1.0

First release. kasio is source only: include this repository as a Gradle composite build or as a
git submodule.

- Scan for nearby watches with `Watch.scanner`, and connect with `Watch`.
- Read and write the watch settings: clock, home and world time zones, alarms, timer, reminders
  and watch settings.
- Demo watch (`Watch.demo()`) for apps and tests, without a watch.
- Logging through `KasioLog`, which takes any Kermit `Logger`.
- `@DelicateKasioApi` marks the APIs that can make kasio assume the wrong watch.
- Targets: Android, iOS (arm64, simulator arm64 and x64) and macOS (arm64).
