package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.constant.AutoSyncBitmask
import xyz.d1n0.kasio.constant.AutoSyncDelay
import xyz.d1n0.kasio.constant.ConnectionTimeout
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.helper.requireOpCode

data class ConnectionSettings(
	val autoSyncEnable: Boolean,
	val autoSyncDelay: AutoSyncDelay,
	val connectionTimeout: ConnectionTimeout,
) {
	companion object {
		// TODO: don't know what do these bytes mean yet
		val packetPrefix =
			byteArrayOf(0x0F, 0x0F, 0x0F, 0x06, 0x00, 0x50, 0x00, 0x04, 0x00, 0x01, 0x00)

		fun fromPacket(packet: ByteArray): ConnectionSettings {
			packet.requireOpCode(OpCode.CONNECTION_SETTINGS, "Auto Sync Settings")
			require(packet.size == 15) {
				"Auto Sync Settings packet must be exactly 15 bytes long, e.g. 11 0F 0F 0F 06 00 50 00 04 00 01 00 00 20 03"
			}
			return ConnectionSettings(
				autoSyncEnable = packet[12].toInt() and AutoSyncBitmask.DISABLE == 0,
				autoSyncDelay = AutoSyncDelay.fromByte(packet[13]),
				connectionTimeout = ConnectionTimeout.fromByte(packet[14]),
			)
		}
	}

	val packet: ByteArray
		get() = byteArrayOf(
			OpCode.CONNECTION_SETTINGS.byte,
			*packetPrefix,
			(if (autoSyncEnable) 0 else AutoSyncBitmask.DISABLE).toByte(),
			autoSyncDelay.byte,
			connectionTimeout.byte,
		)
}