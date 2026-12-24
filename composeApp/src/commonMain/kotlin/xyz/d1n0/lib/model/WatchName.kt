package xyz.d1n0.lib.model

import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.helper.fromCasioByteArray
import xyz.d1n0.lib.helper.requireOpCode
import xyz.d1n0.lib.helper.toCasioByte
import xyz.d1n0.lib.helper.unsupportedCasioCharacters

data class WatchName(val value: String) {
	init {
		if (value.length > MAX_LENGTH) {
			throw TextTooLongException(MAX_LENGTH, "Watch name must not exceed $MAX_LENGTH characters")
		}
		val unsupported = value.unsupportedCasioCharacters()
		if (unsupported.isNotEmpty()) {
			throw UnsupportedCharactersException(
				unsupported,
				"Watch name has characters outside the Casio character set: $unsupported",
			)
		}
	}

	companion object {
		const val MAX_LENGTH = 19

		fun fromPacket(packet: ByteArray): WatchName {
			packet.requireOpCode(OpCode.WATCH_NAME, "Watch name")
			require(packet.size == 20) {
				"Watch name packet must be exactly 20 bytes long, e.g. 23 43 41 53 49 4F 20 47 57 2D 42 35 36 30 30 23 00 00 00 00"
			}
			return WatchName(
				String.fromCasioByteArray(
					packet.drop(1).takeWhile { it != 0x00.toByte() }.toByteArray()
				)
			)
		}
	}

	val packet: ByteArray
		get() = ByteArray(20) { index ->
			when (index) {
				0 -> OpCode.WATCH_NAME.byte
				in 1..value.length -> value[index - 1].toCasioByte()
				else -> 0x00.toByte()
			}
		}
}