package xyz.d1n0.lib.model

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import xyz.d1n0.lib.constant.ReminderRecurrence
import xyz.d1n0.lib.constant.dayOfWeek

fun ReminderConfig.nextOccurrence(today: LocalDate): LocalDate? {
	if (!enable) return null
	val from = maxOf(today, startDate)
	return when (recurrence) {
		ReminderRecurrence.ONCE -> startDate.takeIf { it >= today }
		ReminderRecurrence.REPEAT_DAILY -> from.takeIf { it <= endDate }
		ReminderRecurrence.REPEAT_WEEKLY -> (0..6).map { today + DatePeriod(days = it) }
			.firstOrNull { date -> daysOfWeek.any { it.dayOfWeek == date.dayOfWeek } }

		ReminderRecurrence.REPEAT_MONTHLY -> {
			val month = LocalDate(from.year, from.month, 1)
			(0..2).firstNotNullOfOrNull { onDay(month + DatePeriod(months = it), startDate.day, from) }
		}

		ReminderRecurrence.REPEAT_YEARLY -> {
			val month = LocalDate(from.year, startDate.month, 1)
			(0..8).firstNotNullOfOrNull { onDay(month + DatePeriod(years = it), startDate.day, from) }
		}
	}
}

private fun onDay(month: LocalDate, day: Int, from: LocalDate): LocalDate? =
	(month + DatePeriod(days = day - 1)).takeIf { it.month == month.month && it >= from }
