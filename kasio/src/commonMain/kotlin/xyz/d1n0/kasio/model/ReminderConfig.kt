package xyz.d1n0.kasio.model

import kotlinx.datetime.LocalDate
import xyz.d1n0.kasio.constant.ReminderBitmask
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.helper.fromBcdByteArray
import xyz.d1n0.kasio.helper.toBcdByteArray

data class ReminderConfig(
	val enable: Boolean,
	val recurrence: ReminderRecurrence,
	var startDate: LocalDate,
	var endDate: LocalDate,
	val daysOfWeek: Set<ReminderDayOfWeek>,
) {
	companion object {
		// the date the watch shows for a reminder that was never set, also the earliest it supports
		val DEFAULT_DATE = LocalDate(year = 2000, month = 1, day = 1)

		fun fromBytes(bytes: ByteArray): ReminderConfig {
			require(bytes.size == 9) { "Reminder Config bytes must be exactly 9 bytes long, e.g. 11 25 03 25 25 03 25 12 00" }

			val startDate = runCatching {
				LocalDate.fromBcdByteArray(bytes.sliceArray(1..3))
			}.getOrElse { DEFAULT_DATE }

			val endDate = runCatching {
				LocalDate.fromBcdByteArray(bytes.sliceArray(4..6))
			}.getOrElse { DEFAULT_DATE }

			return ReminderConfig(
				enable = bytes[0].toInt() and ReminderBitmask.ENABLE != 0,
				recurrence = ReminderRecurrence.fromByte(bytes[0]),
				startDate = startDate,
				endDate = endDate,
				daysOfWeek = ReminderDayOfWeek.daysFromByte(bytes[7]),
			)
		}
	}

	// Dates before the current date are kept as they are, what the watch does with them is not tested
	init {
		if (endDate < startDate) endDate = startDate
	}

	val bytes: ByteArray
		get() = byteArrayOf(
			(recurrence.byte.toInt() or (if (enable) 1 else 0)).toByte(),
			*startDate.toBcdByteArray(),
			*endDate.toBcdByteArray(),
			ReminderDayOfWeek.byteFromDays(daysOfWeek),
		).copyOf(9)
}
