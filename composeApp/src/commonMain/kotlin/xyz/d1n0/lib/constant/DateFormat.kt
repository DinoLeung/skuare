package xyz.d1n0.lib.constant

enum class DateFormat(val byte: Byte) {
	MMDD(0),
	DDMM(1);

	companion object {
		/**
		 * Read for a byte the watch isn't known to send, e.g. a corrupted reply. The factory
		 * value, what a GA-B2100 reported after going flat, see research/casioak-research.md.
		 */
		val FALLBACK = DDMM

		fun fromByte(byte: Byte) = DateFormat.entries.firstOrNull { it.byte == byte } ?: FALLBACK
	}
}