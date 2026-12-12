package xyz.d1n0.ui.text

import androidx.compose.runtime.Composable
import kotlinx.datetime.DayOfWeek
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import xyz.d1n0.kasio.constant.BacklightDuration
import xyz.d1n0.kasio.constant.ConnectionTimeout
import xyz.d1n0.kasio.constant.DateFormat
import xyz.d1n0.kasio.constant.FontStyle
import xyz.d1n0.kasio.constant.HandGroup
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.constant.TimerStatus
import xyz.d1n0.kasio.constant.WeekdayLanguage
import xyz.d1n0.sync.ConnectionStatus
import xyz.d1n0.resources.*

// Display names of the protocol enums and the connection status, so lib/constant and sync hold
// no UI text. The `when`s are exhaustive, a new enum value without a label doesn't compile.

val ConnectionStatus.label: StringResource
	get() = when (this) {
		ConnectionStatus.Connecting -> Res.string.paired_watch_connecting
		ConnectionStatus.Syncing -> Res.string.paired_watch_syncing
		ConnectionStatus.Ready -> Res.string.paired_watch_connected
	}

val TimerStatus.label: StringResource
	get() = when (this) {
		TimerStatus.NOT_STARTED -> Res.string.timer_status_not_started
		TimerStatus.ACTIVE -> Res.string.timer_status_active
		TimerStatus.SUSPENDED -> Res.string.timer_status_suspended
	}

val HandGroup.label: StringResource
	get() = when (this) {
		HandGroup.CLOCK -> Res.string.hand_group_clock
		HandGroup.MODE -> Res.string.hand_group_mode
	}

val FontStyle.label: StringResource
	get() = when (this) {
		FontStyle.STANDARD -> Res.string.font_style_standard
		FontStyle.CLASSIC -> Res.string.font_style_classic
	}

val BacklightDuration.label: StringResource
	get() = when (this) {
		BacklightDuration.SHORT -> Res.string.backlight_duration_short
		BacklightDuration.LONG -> Res.string.backlight_duration_long
	}

val ReminderRecurrence.label: StringResource
	get() = when (this) {
		ReminderRecurrence.ONCE -> Res.string.reminder_recurrence_once
		ReminderRecurrence.REPEAT_DAILY -> Res.string.reminder_recurrence_daily
		ReminderRecurrence.REPEAT_WEEKLY -> Res.string.reminder_recurrence_weekly
		ReminderRecurrence.REPEAT_MONTHLY -> Res.string.reminder_recurrence_monthly
		ReminderRecurrence.REPEAT_YEARLY -> Res.string.reminder_recurrence_yearly
	}

val WeekdayLanguage.label: StringResource
	get() = when (this) {
		WeekdayLanguage.EN -> Res.string.weekday_language_english
		WeekdayLanguage.ES -> Res.string.weekday_language_spanish
		WeekdayLanguage.FR -> Res.string.weekday_language_french
		WeekdayLanguage.DE -> Res.string.weekday_language_german
		WeekdayLanguage.IT -> Res.string.weekday_language_italian
		WeekdayLanguage.RU -> Res.string.weekday_language_russian
	}

/** Abbreviated name in the user's language, e.g. Mon, from the platform's locale data. */
val ReminderDayOfWeek.label: String
	@Composable get() = LocalLocaleFormatter.current.shortWeekdayName(dayOfWeek)

internal val ReminderDayOfWeek.dayOfWeek: DayOfWeek
	get() = when (this) {
		ReminderDayOfWeek.SUNDAY -> DayOfWeek.SUNDAY
		ReminderDayOfWeek.MONDAY -> DayOfWeek.MONDAY
		ReminderDayOfWeek.TUESDAY -> DayOfWeek.TUESDAY
		ReminderDayOfWeek.WEDNESDAY -> DayOfWeek.WEDNESDAY
		ReminderDayOfWeek.THURSDAY -> DayOfWeek.THURSDAY
		ReminderDayOfWeek.FRIDAY -> DayOfWeek.FRIDAY
		ReminderDayOfWeek.SATURDAY -> DayOfWeek.SATURDAY
	}

/** The watch's own date patterns, not translated. */
val DateFormat.label: String
	get() = when (this) {
		DateFormat.MMDD -> "MM.DD"
		DateFormat.DDMM -> "DD.MM"
	}

/** e.g. 3 minutes. The byte is the timeout in minutes. */
val ConnectionTimeout.label: String
	@Composable get() = byte.toInt().let { minutes ->
		pluralStringResource(Res.plurals.settings_connection_timeout_minutes, minutes, minutes)
	}
