package xyz.d1n0.lib.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import xyz.d1n0.lib.constant.WorldTimezoneData
import xyz.d1n0.lib.helper.MoonPhase
import xyz.d1n0.lib.helper.SunTimes
import xyz.d1n0.lib.helper.toCasioText
import xyz.d1n0.lib.helper.toHHMMString
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

object WorldTimeText {
	const val MAX_LENGTH = Timezone.CITY_NAME_SIZE

	/** A GW-BX5600 shows a name on two lines of 9 characters and cuts there, also in a word. */
	private const val LINE_LENGTH = 9

	const val MAX_CODE_LENGTH = 3

	const val MAX_COUNTER_TITLE_LENGTH = 8

	private const val TODAY = "TDY"

	const val MAX_CONTACT_DIGITS = 10

	const val MAX_CONTACT_NAME_LENGTH = MAX_LENGTH - 1 - MAX_CONTACT_DIGITS

	val sunTimesCities: List<WorldTimezone> = WorldTimezoneData.values.filter(::hasSunTimes)

	fun hasSunTimes(timeZone: Timezone): Boolean = timeZone.coordinates() != null

	fun sunTimes(city: WorldTimezone, now: Instant): ClockNameOverride? =
		sunTimes(WorldClock(city, DstSettings(enable = false, auto = true)), now)

	fun sunTimes(clock: Clock, now: Instant): ClockNameOverride? {
		val place = clock.timeZone.coordinates() ?: return null
		val sun = SunTimes.of(
			date = clock.getCurrentDateTime(now = now).date,
			offsetMinutes = clock.currentOffsetMinutes(now),
			latitude = place.latitude,
			longitude = place.longitude,
		) ?: return null
		fun shown(time: Instant) = clock.getCurrentDateTime(now = time + 30.seconds).time.toHHMMString().replace(":", "")
		return ClockNameOverride(twoLines("RISE ${shown(sun.sunrise)}", "SET ${shown(sun.sunset)}"))
	}

	fun moonPhase(now: Instant): ClockNameOverride {
		val moon = MoonPhase.at(now)
		val name = when (moon.litPercent) {
			0 -> "NEW MOON"
			100 -> "FULL MOON"
			else -> twoLines(if (moon.isWaxing) "WAXING" else "WANING", "${moon.litPercent}%")
		}
		return ClockNameOverride(name, shortened(moon.litPercent, "%"))
	}

	fun dayCounter(title: String, date: LocalDate?, today: LocalDate): ClockNameOverride? {
		val days = today.daysUntil(date ?: return null)
		val count = when (days) {
			0 -> TODAY
			1, -1 -> "$days DAY"
			else -> "$days DAYS"
		}
		val shownTitle = title.toCasioText(minOf(MAX_COUNTER_TITLE_LENGTH, MAX_LENGTH - count.length - 1))
		return ClockNameOverride(twoLines(shownTitle, count), daysCode(days))
	}

	fun nextReminder(reminders: List<Reminder>, today: LocalDate): ClockNameOverride? {
		val (title, date) = reminders
			.mapNotNull { reminder -> reminder.config.nextOccurrence(today)?.let { reminder.title to it } }
			.minByOrNull { (_, date) -> date } ?: return null
		val day = "${date.day} ${date.month.name.take(3)}"
		return ClockNameOverride(
			name = twoLines(day, title.value.toCasioText(MAX_LENGTH - day.length - 1)),
			shortName = daysCode(today.daysUntil(date)),
		)
	}

	fun contact(name: String, number: String): ClockNameOverride? {
		val shownName = name.toCasioText(MAX_CONTACT_NAME_LENGTH)
		val shownNumber = contactDigits(number).takeIf { it.length <= MAX_CONTACT_DIGITS }.orEmpty()
		val text = twoLines(shownName, shownNumber).ifEmpty { return null }
		return ClockNameOverride(text, name.toCasioText(MAX_CODE_LENGTH).ifEmpty { null })
	}

	fun contactDigits(number: String): String = number.filter { it in '0'..'9' }

	fun ownText(text: String): ClockNameOverride? {
		val shown = text.toCasioText(MAX_LENGTH).ifEmpty { return null }
		val space = if (shown.length > LINE_LENGTH) shown.lastIndexOf(' ', startIndex = LINE_LENGTH) else -1
		val arranged = if (space < 0) shown else twoLines(shown.take(space), shown.drop(space + 1))
		return ClockNameOverride(arranged, shown.takeIf { it.length <= MAX_CODE_LENGTH })
	}

	private fun twoLines(first: String, second: String): String =
		if (first.isEmpty() || second.isEmpty() || maxOf(first.length, second.length) > LINE_LENGTH) {
			"$first $second".trim()
		} else {
			first.padEnd(LINE_LENGTH) + second
		}

	private fun daysCode(days: Int): String? = if (days == 0) TODAY else shortened(days, "D")

	private fun shortened(number: Int, unit: String): String? =
		listOf("$number$unit", "$number").firstOrNull { it.length <= MAX_CODE_LENGTH }

	private fun Timezone.coordinates(): WorldTimezone? {
		val place = this as? WorldTimezone ?: WorldTimezoneData.values.filter { it.cityName == cityName }.let { named ->
			named.firstOrNull { it.timeZone == timeZone } ?: named.singleOrNull { it.offset == offset }
		}
		return place?.takeUnless { it.latitude == 0.0 && it.longitude == 0.0 }
	}
}
