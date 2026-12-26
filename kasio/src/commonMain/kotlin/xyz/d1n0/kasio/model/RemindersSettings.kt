package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.helper.requireIn
import xyz.d1n0.kasio.helper.requireOpCode

/**
 * The reminders on the watch, sized by the lists: [empty] makes one for a
 * [WatchFeatures.reminderCount]. Reminder positions start at 1.
 */
data class RemindersSettings(
	val reminderTitles: List<ReminderTitle?> = List(5) { null },
	val reminderConfigs: List<ReminderConfig?> = List(5) { null },
) {
	companion object {
		/**
		 * Uninitialized reminders for a watch with [reminderCount] reminders, empty if it has none.
		 */
		fun empty(reminderCount: Int) = RemindersSettings(
			reminderTitles = List(reminderCount) { null },
			reminderConfigs = List(reminderCount) { null },
		)
	}

	/**
	 * These reminders for a watch with [reminderCount] reminders. Fewer reminders keep the first
	 * ones, more add uninitialized ones, which must be requested.
	 */
	fun resizedTo(reminderCount: Int) = RemindersSettings(
		reminderTitles = List(reminderCount) { reminderTitles.getOrNull(it) },
		reminderConfigs = List(reminderCount) { reminderConfigs.getOrNull(it) },
	)

	fun parseReminderTitlePacket(packet: ByteArray): RemindersSettings {
		packet.requireOpCode(OpCode.REMINDER_TITLE, "Reminder title")
		require(packet.size == 20) {
			"Reminder title packet must be exactly 20 bytes long, e.g. 30 01 8D 8C 90 91 92 93 80 87 82 8B 2D 2C 00 00 00 00 00 00"
		}
		val index =
			packet[1].toInt().requireIn(1..reminderTitles.size) { "Reminder position must be in 1..${reminderTitles.size}" }.minus(1)
		return this.copy(
			reminderTitles = reminderTitles.toMutableList()
				.also {
					it[index] = ReminderTitle.fromBytes(packet.sliceArray(2..packet.lastIndex))
				})
	}

	fun parseReminderConfigPacket(packet: ByteArray): RemindersSettings {
		packet.requireOpCode(OpCode.REMINDER_CONFIG, "Reminder config")
		require(packet.size == 11) {
			"Reminder config packet must be exactly 11 bytes long, e.g. 31 01 11 25 03 25 25 03 25 12 00"
		}
		val index =
			packet[1].toInt().requireIn(1..reminderConfigs.size) { "Reminder position must be in 1..${reminderConfigs.size}" }.minus(1)
		val config = ReminderConfig.fromBytes(packet.sliceArray(2..packet.lastIndex))
		return this.copy(
			reminderConfigs = reminderConfigs.toMutableList()
				.also {
					it[index] = config
				})
	}

	val reminderTitlePackets: List<ByteArray>
		get() = reminderTitles.mapIndexed { index, title ->
			val value = requireNotNull(title) { "Reminder title at position $index must be initialized" }
			byteArrayOf(OpCode.REMINDER_TITLE.byte, index.plus(1).toByte()) + value.bytes
		}

	val reminderConfigPackets: List<ByteArray>
		get() = reminderConfigs.mapIndexed { index, config ->
			val value = requireNotNull(config) { "Reminder config at position $index must be initialized" }
			byteArrayOf(OpCode.REMINDER_CONFIG.byte, index.plus(1).toByte()) + value.bytes
		}
}
