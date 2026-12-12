package xyz.d1n0.kasio.constant

import xyz.d1n0.kasio.KasioLog

enum class TimerStatus(val byte: Byte) {
	NOT_STARTED(0), ACTIVE(1), SUSPENDED(2);

	companion object {
		/** Read for a byte the watch isn't known to send, e.g. a corrupted reply. */
		val FALLBACK = NOT_STARTED

		fun fromByte(byte: Byte) = TimerStatus.entries.firstOrNull { it.byte == byte }
			?: FALLBACK.also { KasioLog.w { "Unknown timer status value: ${byte.toHexString(HexFormat.UpperCase)}, read as $it" } }
	}
}
