package xyz.d1n0.kasio.constant

import kotlinx.datetime.LocalDate
import xyz.d1n0.kasio.model.ReminderConfig
import xyz.d1n0.kasio.model.RemindersSettings
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The config packets come from reminders_2100.pcapng, see research/casioak-research.md. */
class ReminderRecurrenceTest {
	@Test
	fun capturedDailyReminderIsReadAndWrittenBack() = assertCapturedPacket(
		"31050b2611142611210000",
		ReminderRecurrence.REPEAT_DAILY,
		startDate = LocalDate(2026, 11, 14),
		endDate = LocalDate(2026, 11, 21),
	)

	@Test
	fun capturedMonthlyReminderIsReadAndWrittenBack() = assertCapturedPacket(
		"3103112611182611180000",
		ReminderRecurrence.REPEAT_MONTHLY,
		startDate = LocalDate(2026, 11, 18),
	)

	@Test
	fun capturedYearlyReminderIsReadAndWrittenBack() = assertCapturedPacket(
		"3104092711112711110000",
		ReminderRecurrence.REPEAT_YEARLY,
		startDate = LocalDate(2027, 11, 11),
	)

	/** All the captured reminders are enabled and have no days of the week. */
	private fun assertCapturedPacket(
		hex: String,
		recurrence: ReminderRecurrence,
		startDate: LocalDate,
		endDate: LocalDate = startDate,
	) {
		val packet = hex.hexToByteArray()
		val position = packet[1].toInt()
		val expected = ReminderConfig(
			enable = true,
			recurrence = recurrence,
			startDate = startDate,
			endDate = endDate,
			daysOfWeek = emptySet(),
		)

		val read = RemindersSettings.empty(position).parseReminderConfigPacket(packet)
		val written = RemindersSettings(reminderConfigs = List(position) { expected }).reminderConfigPackets

		assertEquals(expected, read.reminderConfigs[position - 1])
		assertContentEquals(packet, written[position - 1])
	}
}
