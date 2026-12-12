package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.constant.BacklightDuration
import xyz.d1n0.kasio.constant.DateFormat
import xyz.d1n0.kasio.constant.FontStyle
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.constant.WeekdayLanguage
import xyz.d1n0.kasio.helper.requireOpCode

data class WatchSettings(
	val preferences: WatchPreferences,
	val backlightDuration: BacklightDuration,
	val dateFormat: DateFormat,
	val weekdayLanguage: WeekdayLanguage,
	val fontStyle: FontStyle = FontStyle.STANDARD,
) {
	companion object {
		fun fromPacket(packet: ByteArray): WatchSettings {
			packet.requireOpCode(OpCode.WATCH_SETTINGS, "Settings")
			require(packet.size == 12) {
				"Settings packet must be exactly 12 bytes long, e.g. 13 07 00 00 01 00 00 00 00 00 00 00"
			}
			return WatchSettings(
				preferences = WatchPreferences.fromByte(packet[1]),
				backlightDuration = BacklightDuration.fromByte(packet[2]),
				dateFormat = DateFormat.fromByte(packet[4]),
				weekdayLanguage = WeekdayLanguage.fromByte(packet[5]),
				fontStyle = FontStyle.fromByte(packet[8]),
			)
		}
	}

	val packet: ByteArray
		get() = ByteArray(12) {
			when (it) {
				0 -> OpCode.WATCH_SETTINGS.byte
				1 -> preferences.byte
				2 -> backlightDuration.byte
				4 -> dateFormat.byte
				5 -> weekdayLanguage.byte
				8 -> fontStyle.byte
				else -> 0x00
			}
		}
}