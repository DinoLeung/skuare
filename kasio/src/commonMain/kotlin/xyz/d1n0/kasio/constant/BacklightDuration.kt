package xyz.d1n0.kasio.constant

import xyz.d1n0.kasio.KasioLog

enum class BacklightDuration(val byte: Byte) {
	SHORT(0),
	LONG(1);

	companion object {
		/**
		 * Read for a byte the watch isn't known to send, e.g. a corrupted reply. The factory
		 * value, what a GA-B2100 reported after going flat, see research/casioak-research.md.
		 */
		val FALLBACK = SHORT

		fun fromByte(byte: Byte) = BacklightDuration.entries.firstOrNull { it.byte == byte }
			?: FALLBACK.also { KasioLog.w { "Unknown backlight duration value: ${byte.toHexString(HexFormat.UpperCase)}, read as $it" } }
	}
}