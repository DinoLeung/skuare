# The iPhone app with a pretend watch, on Linux

Optional. Nothing in the normal build, the checks or a release uses this folder.

## Read this first: Apple's licence

**Apple's licence allows its iOS simulator only on Apple computers.** The scripts here run that
simulator on Linux, with [x86sim](https://github.com/x86sim/x86sim). That is outside the licence, on
your own computer and on a GitHub Linux machine. Decide for yourself if you accept this. If you have
a Mac, use Xcode.

Each user gets iOS from Apple. Do not put Apple's files in this repository, in an artifact, in a
cache or in a release.

## What it shows, and what it does not

The scripts install the app on a simulated iPhone. A pretend GW-B5600 is near it. The app searches
for the watch, connects, reads the watch, sets the time, and opens each screen. This finds crashes
at launch, faults on the screens and faults in the order of the requests.

**A pretend watch does not replace a real watch.** It repeats captures from kasio's tests and keeps
what the app writes. It does not know if a real watch accepts a packet, and it has no radio, no
timing and no buttons. A simulator does not replace an iPhone either. These parts do not work with
x86sim 0.25.0:

- AccessorySetupKit, Apple's picker for accessories. iOS ends the session at once.
- Bluetooth state restoration, which iOS uses to start an app in the background. x86sim lists it as
  not done.
- The Bluetooth permission. It always reads as not decided, so the app can show "Grant permissions
  from app settings".

## Run it on GitHub

In the Actions tab, select "iPhone Simulator (optional)", then "Run workflow". It starts only by
hand. A Mac builds the app, then a Linux machine runs it. The pictures are in the artifact
`screens`.

## Run it on your computer

You need:

- Linux on x86_64, with `curl` and `python3`
- 16 GB of memory and 40 GB of free disk space. The download from Apple is 8 GB.
- the app, built for the simulator on a Mac. The workflow above has it in the artifact
  `skuare-simulator`. Or build it:

  ```sh
  xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
    -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGN_IDENTITY=- build
  ```

Then:

```sh
scripts/x86sim/run.sh install
scripts/x86sim/run.sh start
scripts/x86sim/run.sh check path/to/Skuare.app
```

Ubuntu 24.04 and later stop x86sim's use of namespaces. `sudo sysctl -w
kernel.apparmor_restrict_unprivileged_userns=0` permits it until the next restart, for all programs.

Everything is in `~/.cache/skuare-x86sim`, the pictures are in its folder `screens`. Delete the
folder to remove it all.

## The pretend watch

`pretend_watch.py` holds the records of the watch. Each one is a capture from kasio's tests, and a
comment names the test. Add a record only from a capture. `watch_status.hex` is the capture
`fourBars` from `WatchStatusTest`.
