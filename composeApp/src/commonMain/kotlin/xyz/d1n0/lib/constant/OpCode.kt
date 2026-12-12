package xyz.d1n0.kasio.constant

enum class OpCode(val byte: Byte) {
	CONNECT_REASON(0x10),
	CONNECTION_SETTINGS(0x11),
	WATCH_SETTINGS(0x13),
	WATCH_NAME(0x23), // user-set name, not the advertised name, see WatchModel
	APP_INFO(0x22),
	WATCH_CONDITION(0x28),
//	CLASS_WATCH_FEATURE_SERVICE_MODULE_ID(0x26),
//	CLASS_WATCH_FEATURE_SERVICE_VERSION_INFORMATION(0x20),

	CLOCK(0x1D),
	CURRENT_TIME(0x09),

	TIMEZONE_NAME(0x1F),
	TIMEZONE_CONFIG(0x1E),
	TIMEZONE_LOCATION_RADIO_ID(0x24),
	// Official app wraps user-initiated timezone writes with 21 00 01 (begin) and 21 01 01 (finish),
	// not used on connect time sync or reminder writes. Real name unknown.
	CLOCKS_UPDATE_SESSION(0x21),

	ALARM_A(0x15),
	ALARM_B(0x16),

	TIMER(0x18),

	REMINDER_TITLE(0x30),
	REMINDER_CONFIG(0x31),

	// Hand adjustment (home position correction) on analog watches, see HandAdjust
	HAND_ADJUST(0x1A),

	ERROR(0xFF.toByte());
//    currentTimeManager(0x39),????

	// ECB-30
//    cmdSetTimeMode(0x47),
//    findPhone(0x0A);

	companion object {
		fun fromByte(byte: Byte) = entries.firstOrNull { it.byte == byte }
	}
}

/**
 * CLASS_WATCH_FEATURE_SERVICE_MODULE_ID
 * 264CBB5847886A0E79B7F400001539FFFF
 *
 * CLASS_WATCH_FEATURE_SERVICE_VERSION_INFORMATION
 * 2022070101000000000000000101000000000000
 *
 * CLASS_WATCH_FEATURE_SERVICE_WATCH_CONDITION
 * 28131A01
 * 280F1D00
 * [1] maybe battery related, but does not match the bars in the official app (0x0F shown as 2/5 and
 *     3/5), the official app reads the battery level from the watch status instead, see WatchStatus
 * [2] temperature in °C
 * [3] flash status(probably not used on squares)
 */
