package xyz.d1n0.kasio.constant

import xyz.d1n0.kasio.KasioLog

enum class ConnectionTimeout(val byte: Byte) {
	MINUTES_3(3),
	MINUTES_5(5),
	MINUTES_10(10);

	companion object {
		/**
		 * Read for a byte the watch isn't known to send, e.g. a corrupted reply. The factory
		 * value, what a GA-B2100 reported after going flat, see research/casioak-research.md.
		 */
		val FALLBACK = MINUTES_3

		fun fromByte(byte: Byte) = ConnectionTimeout.entries.firstOrNull { it.byte == byte }
			?: FALLBACK.also { KasioLog.w { "Unknown connection timeout value: ${byte.toHexString(HexFormat.UpperCase)}, read as $it" } }
	}
}