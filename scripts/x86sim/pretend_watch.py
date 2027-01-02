#!/usr/bin/env python3
"""A pretend CASIO GW-B5600# for x86sim's Bluetooth.

    pretend_watch.py describe      the watch as JSON, for `x86sim bluetooth add`
    pretend_watch.py run PHONE     answers the app's requests until it is stopped

x86sim's peripherals hold fixed values, but a watch answers each request with a notification. So `run` follows
x86sim's Bluetooth log and sends the answers. What the app writes replaces the record it is answered with.

Every record is a capture from kasio's tests (kasio/src/commonTest), named beside it. Not all are from a GW-B5600, as
in DemoWatch. Only reminders 2 to 5 are made up, empty. Take new records from captures too.
"""
import json
import subprocess
import sys
import tempfile
import threading
import time

NAME = "CASIO GW-B5600#"
SUFFIX = "-B012-49A8-B1F8-394FB2032B0F"
ADVERTISED = "00001804-0000-1000-8000-00805F9B34FB"  # 1804 in its long form, see run.sh
SERVICE = "26EB000D" + SUFFIX
REQUEST = "26EB002C" + SUFFIX
IO = "26EB002D" + SUFFIX
DATA_REQUEST = "26EB0023" + SUFFIX
DATA_TRANSFER = "26EB0024" + SUFFIX

CLOCK = 0x1D
# these have one record per position, the packet's second byte
POSITIONED = {CLOCK, 0x1E, 0x1F, 0x24, 0x30, 0x31}

RECORDS = [
	"22ffffffffffffffffffff00",  # AppInfoTest, a reset watch
	"102694509070d87f01030fffffffff27000000",  # WatchInfoTest, GW-B5600 3540
	"23434153494f2047572d42353630302300000000",  # WatchNameTest
	# ClocksSettingsTest, pinSwapsWholeClocksWithThePinnedClock
	"1d000103027f760000ffffffffffff",
	"1d020302027a001901ffffffffffff",
	"1d040503035f003f00ffffffffffff",
	"15c0000c1e",  # AlarmsSettingsTest
	"160000011e40000e0f00000f2d4000173b",
	"18170f1e00000002",  # TimerTest
	"30014d454554494e470000000000000000000000",  # RemindersSettingsTest
	"3101052503252503252200",
	"131700000000000000000000",  # WatchSettingsTest
	"110f0f0f0600500004000100002003",  # ConnectionSettingsTest
] + [f"30{n:02x}" + "00" * 18 for n in range(2, 6)] + [f"31{n:02x}" + "00" * 9 for n in range(2, 6)]


def describe() -> dict:
	# the properties are only the ones the app uses, a real watch may have more
	def characteristic(uuid, *properties):
		return {"uuid": uuid, "properties": list(properties), "value": "00"}

	return {
		"name": NAME,
		"rssi": -50,
		"advertisement": {"localName": NAME, "serviceUUIDs": ["1804", ADVERTISED]},
		"services": [
			{"uuid": "1804", "primary": True, "characteristics": []},
			{"uuid": SERVICE, "primary": True, "characteristics": [
				characteristic(REQUEST, "writeWithoutResponse"),
				characteristic(IO, "write", "notify"),
				characteristic(DATA_REQUEST, "write", "notify"),
				characteristic(DATA_TRANSFER, "writeWithoutResponse", "notify"),
			]},
		],
	}


class Watch:
	def __init__(self, status: str):
		self.status = status
		self.next_clocks = 0
		self.records = {}
		for packet in RECORDS:
			self.store(bytes.fromhex(packet))

	def store(self, packet: bytes):
		self.records[packet[0], packet[1] if packet[0] in POSITIONED else None] = packet.hex()

	def answer(self, characteristic: str, value: bytes):
		"""The notification to send for a write: (characteristic, hex), or None."""
		if not value:
			return None
		if characteristic == IO:
			self.store(value)
			return None
		if characteristic == DATA_REQUEST:
			# 00 05 .. starts the watch status, 04 05 .. ends it
			return (DATA_TRANSFER, self.status) if value[:2] == b"\x00\x05" else None
		if characteristic != REQUEST:
			return None
		opcode, position = value[0], value[1] if len(value) > 1 else None
		if opcode == CLOCK:
			# the watch sends two clocks per request and walks the pairs itself
			position, self.next_clocks = self.next_clocks, (self.next_clocks + 2) % 6
		record = self.records.get((opcode, position if opcode in POSITIONED else None))
		return (IO, record) if record else None


def advertise(x86sim: list, searching: threading.Event):
	"""A watch advertises again and again, x86sim's peripheral only when a search starts or its file changes.

	Kable starts the search before it listens for results, so it can miss a single advertisement."""
	with tempfile.NamedTemporaryFile("w", suffix=".json") as file:
		json.dump(describe(), file)
		file.flush()
		while True:
			searching.wait()
			subprocess.run(x86sim + ["add", file.name], check=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
			time.sleep(1)


def run(phone: str, status: str):
	watch = Watch(status)
	x86sim = ["x86sim", "--phone", phone, "bluetooth"]
	searching = threading.Event()
	threading.Thread(target=advertise, args=(x86sim, searching), daemon=True).start()
	log = subprocess.Popen(x86sim + ["log", "--follow"], stdout=subprocess.PIPE, text=True)
	for line in log.stdout:
		try:
			event = json.loads(line)
		except ValueError:
			continue
		if event["event"] == "scan" and not event["app"].startswith("com.apple."):
			print(f"{time.strftime('%H:%M:%S')} search by {event['app']} for {event['services']}", flush=True)
			searching.set()
		if event["event"] in ("stop-scan", "connect-request", "connect"):
			searching.clear()
		if event.get("peripheral") != NAME or event["event"] == "peripheral-changed":
			continue
		kind, value = event["event"], event.get("value", "")
		characteristic = str(event.get("characteristic", "")).upper()
		print(f"{time.strftime('%H:%M:%S')} {kind} {characteristic[:8]} {value} {event.get('result', '')}", flush=True)
		if kind == "connect":
			watch.next_clocks = 0
		if kind not in ("write", "write-without-response") or event.get("result"):
			continue
		answer = watch.answer(characteristic, bytes.fromhex(value))
		if answer:
			print(f"{time.strftime('%H:%M:%S')} answer {answer[0][:8]} {answer[1]}", flush=True)
			subprocess.run(x86sim + ["notify", NAME, *answer], check=False)
		elif characteristic == REQUEST:
			print(f"no record for {value}", flush=True)


def main():
	from pathlib import Path
	status = (Path(__file__).parent / "watch_status.hex").read_text().strip()
	if sys.argv[1:] == ["describe"]:
		print(json.dumps(describe(), indent=2))
	elif len(sys.argv) == 3 and sys.argv[1] == "run":
		run(sys.argv[2], status)
	else:
		sys.exit(__doc__)


if __name__ == "__main__":
	main()
