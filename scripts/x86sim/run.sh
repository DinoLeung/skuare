#!/usr/bin/env bash
# Runs the iPhone app in Apple's iOS simulator on Linux, next to a pretend watch. Read README.md
# first: Apple's licence allows the simulator only on Apple computers.
#
#   run.sh install      x86sim, a pinned release
#   run.sh start        a simulated iPhone with the pretend watch nearby, gets iOS from Apple once
#   run.sh check APP    installs the app, pairs the watch and opens each screen
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)

VERSION=0.25.0
SHA256=2e7c344c3da4cd364fa86817b38115d1d2eed3a158544199129643d529ef98f3
RUNTIME=24B8117 # iOS 27.2
MODEL="iPhone 17 Pro"
PHONE=skuare
BUNDLE=xyz.d1n0.skuare

export X86SIM_HOME=${X86SIM_HOME:-$HOME/.cache/skuare-x86sim}
export X86SIM_DATA=$X86SIM_HOME/data X86SIM_CACHE=$X86SIM_HOME/cache X86SIM_NO_AUTO_AOT=1
export PATH=$X86SIM_HOME/bin:$PATH
OUT=${OUT:-$X86SIM_HOME/screens}
mkdir -p "$X86SIM_HOME" "$OUT"

phone() { timeout "${LIMIT:-120}" x86sim --phone "$PHONE" "$@"; }
fail() { echo "$*" >&2; exit 1; }

# a screenshot, and the texts and buttons on it
screen() {
	echo "== $1"
	phone screenshot "$OUT/$1.png"
	phone snapshot | tee "$OUT/$1.txt"
}

install() {
	local image=$X86SIM_HOME/x86sim.AppImage app=$X86SIM_HOME/squashfs-root
	curl -fsSL --retry 3 -o "$image" "https://github.com/x86sim/x86sim/releases/download/v$VERSION/x86sim-$VERSION-x86_64.AppImage" &&
		echo "$SHA256  $image" | sha256sum -c || fail "x86sim is not the expected release"
	chmod +x "$image"
	# unpacked, so it runs without FUSE
	rm -rf "$app"
	(cd "$X86SIM_HOME" && ./x86sim.AppImage --appimage-extract >/dev/null) || fail "can't unpack x86sim"
	rm "$image"
	mkdir -p "$X86SIM_HOME/bin"
	printf '#!/bin/sh\nexec "%s/AppRun" x86sim "$@"\n' "$app" >"$X86SIM_HOME/bin/x86sim"
	chmod +x "$X86SIM_HOME/bin/x86sim"
	# Kable searches for the service 1804 in its long form. iOS treats both forms as one, but this x86sim
	# compares bytes and always shortens the watch's, so no search finds it. This stops the shortening.
	python3 - "$app/usr/share/x86sim/payload/host/bluetoothsim/arm64/bluetoothsim" <<-'EOF' || fail "can't change x86sim"
		import sys
		path, suffix = sys.argv[1], b"-0000-1000-8000-00805F9B34FB"
		data = open(path, "rb").read()
		assert data.count(suffix) == 1
		open(path, "wb").write(data.replace(suffix, suffix.lower()))
	EOF
	x86sim version
}

start() {
	if [ -z "$(find "$X86SIM_DATA/runtimes" -maxdepth 1 -name "*-$RUNTIME-arm64" 2>/dev/null)" ]; then
		timeout 5400 x86sim runtime fetch "$RUNTIME" || fail "can't get iOS"
		# optional, without it the phone starts more slowly
		x86sim aot update || echo "iOS isn't prepared, carrying on"
	fi
	[ -d "$X86SIM_DATA/var/device-a64-$PHONE" ] || x86sim device create --model "$MODEL" "$PHONE" || fail "can't create the phone"
	x86sim fidelity "$PHONE" fast
	python3 "$here/pretend_watch.py" describe >"$OUT/watch.json"
	# also turns the phone's Bluetooth on, from its next start
	phone bluetooth add "$OUT/watch.json"
	x86sim start "$PHONE" --wait 300
	LIMIT=1000 phone wait home 900 || fail "the phone didn't start"
	screen home
}

# The simulator has no Bluetooth permission: it always reads as not decided. The app offers pairing
# once its request went through, but not if it reads the permission again. So start it until it does.
open_pairing() {
	local found
	for _ in 1 2 3 4 5 6; do
		phone terminate "$BUNDLE" >/dev/null 2>&1
		LIMIT=300 phone launch "$BUNDLE"
		for _ in $(seq 12); do
			found=$(phone snapshot 2>/dev/null)
			# a question from iOS takes the taps, so it goes first
			if grep -q '"Allow"' <<<"$found"; then phone tap Allow --after none
			elif grep -q '"OK"' <<<"$found"; then phone tap OK --after none
			elif grep -q '"Pair a new watch"' <<<"$found"; then return 0
			fi
			sleep 2
		done
	done
	return 1
}

check() {
	[ -d "${1:-}" ] || fail "usage: run.sh check path/to/Skuare.app"
	local log=$OUT/watch.log tab missing=0
	phone uninstall "$BUNDLE" >/dev/null 2>&1
	LIMIT=600 phone install "$1" || fail "can't install the app"
	python3 -u "$here/pretend_watch.py" run "$PHONE" >"$log" 2>&1 &
	watch=$! # global, the trap runs after this function
	trap 'kill $watch 2>/dev/null' EXIT

	open_pairing || { screen no-pairing; fail "the app doesn't offer pairing"; }
	phone tap "Pair a new watch"
	sleep 20
	screen paired
	phone tap Open
	sleep 5
	screen Timezones
	for tab in Alarms Timer Reminders Settings; do
		phone tap "$tab" --after none
		sleep 5
		screen "$tab"
	done

	echo "== the watch"
	cat "$log"
	phone app-state "$BUNDLE"
	echo "== result"
	expect() {
		if grep -qE "$2" "$3"; then echo "ok      $1"; else echo "MISSING $1"; missing=1; fi
	}
	expect "the app connected" ' connect ' "$log"
	expect "it read the watch's status" 'answer 26EB0024' "$log"
	expect "it read the clocks" 'answer 26EB002D 1d' "$log"
	expect "it set the time" ' write 26EB002D 09' "$log"
	# what the watch's records say
	expect "it shows the alarms" 'Alarm 1" value="12:30"' "$OUT/Alarms.txt"
	expect "it shows the timer" '23h 15m 30s' "$OUT/Timer.txt"
	expect "it shows the reminders" 'MEETING' "$OUT/Reminders.txt"
	return $missing
}

case ${1:-} in
	install | start | check) "$@" ;;
	*) sed -n '2,8s/^# \{0,1\}//p' "$0"; exit 2 ;;
esac
