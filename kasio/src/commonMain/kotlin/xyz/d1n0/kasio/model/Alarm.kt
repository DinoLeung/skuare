package xyz.d1n0.kasio.model

import kotlinx.datetime.LocalTime
import xyz.d1n0.kasio.KasioLog
import xyz.d1n0.kasio.constant.AlarmBitMask
import xyz.d1n0.kasio.helper.fromByteArray
import xyz.d1n0.kasio.helper.toByteArray

data class Alarm(
	val enable: Boolean,
	val time: LocalTime,
) {
	companion object {
		/**
		 * Read for an hour or minute out of range, e.g. a corrupted reply. The time of an alarm
		 * that was never set, a GA-B2100 sent 15 00 00 00 00 after going flat. The alarm reads as
		 * disabled, so writing the alarms back doesn't set it to ring at midnight.
		 */
		val FALLBACK_TIME = LocalTime(hour = 0, minute = 0)

		private val HOURS = 0..23
		private val MINUTES = 0..59

		fun fromBytes(bytes: ByteArray): Alarm {
			require(bytes.size == 4) {
				"Alarm bytes must be exactly 4 bytes long, e.g. 40 00 17 3B"
			}
			if (bytes[2].toInt() !in HOURS || bytes[3].toInt() !in MINUTES) {
				KasioLog.w {
					"Alarm time out of range: ${bytes.toHexString(HexFormat.UpperCase)}, read as disabled at $FALLBACK_TIME"
				}
				return Alarm(enable = false, time = FALLBACK_TIME)
			}
			return Alarm(
				enable = bytes[0].toInt() and AlarmBitMask.ENABLE != 0,
				time = LocalTime.fromByteArray(bytes.sliceArray(2..3)),
			)
		}
	}

	val bytes: ByteArray
		get() {
			val timeBytes = time.toByteArray()
			return ByteArray(4) {
				when (it) {
					0 -> (if (enable) AlarmBitMask.ENABLE else 0).toByte()
					2 -> timeBytes[0]
					3 -> timeBytes[1]
					else -> 0x00
				}
			}
		}
}
