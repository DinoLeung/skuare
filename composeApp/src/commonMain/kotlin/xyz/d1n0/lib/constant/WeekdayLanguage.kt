package xyz.d1n0.kasio.constant

import xyz.d1n0.kasio.KasioLog

enum class WeekdayLanguage(val byte: Byte) {
	EN(0), ES(1), FR(2), DE(3), IT(4), RU(5);

	companion object {
		/**
		 * Read for a byte the watch isn't known to send, e.g. a corrupted reply. The factory
		 * value, what a GA-B2100 reported after going flat, see research/casioak-research.md.
		 */
		val FALLBACK = EN

		fun fromByte(byte: Byte) = WeekdayLanguage.entries.firstOrNull { it.byte == byte }
			?: FALLBACK.also { KasioLog.w { "Unknown weekday language value: ${byte.toHexString(HexFormat.UpperCase)}, read as $it" } }
	}
}