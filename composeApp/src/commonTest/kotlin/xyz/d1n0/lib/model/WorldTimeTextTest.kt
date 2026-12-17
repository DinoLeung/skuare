package xyz.d1n0.lib.model

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import xyz.d1n0.lib.constant.HomeTimezoneData
import xyz.d1n0.lib.constant.ReminderDayOfWeek
import xyz.d1n0.lib.constant.ReminderRecurrence
import xyz.d1n0.lib.constant.WorldTimezoneData
import xyz.d1n0.lib.constant.fallbackByte
import xyz.d1n0.lib.helper.MoonPhase
import xyz.d1n0.lib.helper.SunTimes
import xyz.d1n0.lib.helper.toCasioByteArray
import xyz.d1n0.lib.helper.toCasioCharacters
import xyz.d1n0.lib.helper.toCasioText
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class WorldTimeTextTest {
	private val noonInKolkata = Instant.parse("2026-12-16T06:30:00Z")
	private val today = LocalDate(2026, 12, 16)
	private val auto = DstSettings(enable = false, auto = true)

	private fun home(city: String, timeZone: String? = null) = HomeClock(
		HomeTimezoneData.values.first { it.cityName == city && (timeZone == null || it.timeZone == timeZone) },
		auto,
	)

	private fun lines(first: String, second: String) = first.padEnd(9) + second

	@Test
	fun sunTimesOfTheHomeCity() {
		assertEquals(ClockNameOverride(lines("RISE 0609", "SET 1655")), WorldTimeText.sunTimes(home("KOLKATA"), noonInKolkata))
	}

	@Test
	fun sunTimesAreTheSameAllDay() {
		listOf("2026-12-15T19:00:00Z", "2026-12-16T18:00:00Z").forEach {
			assertEquals(lines("RISE 0609", "SET 1655"), WorldTimeText.sunTimes(home("KOLKATA"), Instant.parse(it))?.name)
		}
	}

	@Test
	fun sunTimesFollowTheClocksDstSettings() {
		val london = home("LONDON")
		val summer = Instant.parse("2026-06-21T12:00:00Z")
		val auto = assertNotNull(WorldTimeText.sunTimes(london, summer)).name
		val off = assertNotNull(
			WorldTimeText.sunTimes(london.copy(dstSettings = DstSettings(enable = false, auto = false)), summer)
		).name
		assertEquals(lines("RISE 0443", "SET 2122"), auto)
		assertEquals(lines("RISE 0343", "SET 2022"), off)
	}

	@Test
	fun sunTimesNeedTheHomeCitysOwnPlace() {
		val withoutPlace = HomeTimezoneData.values.first { home ->
			WorldTimezoneData.values.none { it.cityName == home.cityName }
		}
		assertNull(WorldTimeText.sunTimes(HomeClock(withoutPlace, auto), noonInKolkata))
		assertNull(WorldTimeText.sunTimes(home("VICTORIA", "Australia/Victoria"), noonInKolkata))
		assertNull(WorldTimeText.sunTimes(home("SAN JUAN", "America/Argentina/San_Juan"), noonInKolkata))
		assertNull(WorldTimeText.sunTimes(WorldClock.fallback(auto), noonInKolkata))
		assertNotNull(WorldTimeText.sunTimes(home("KYIV"), noonInKolkata))
	}

	private fun city(name: String) = WorldTimeText.sunTimesCities.single { it.cityName == name }

	private fun assertSunTimes(rise: LocalTime, set: LocalTime, shown: ClockNameOverride?) {
		val (shownRise, shownSet) = assertNotNull(Regex("RISE ([0-9]{4})SET ([0-9]{4})").matchEntire(assertNotNull(shown).name)).destructured
		fun minutes(time: String) = time.take(2).toInt() * 60 + time.drop(2).toInt()
		assertTrue(abs(minutes(shownRise) - rise.toSecondOfDay() / 60) <= 1, "rise was $shownRise")
		assertTrue(abs(minutes(shownSet) - set.toSecondOfDay() / 60) <= 1, "set was $shownSet")
	}

	@Test
	fun sunTimesOfAPickedCityAreInItsOwnTimeAndDate() {
		val now = Instant.parse("2026-12-16T20:00:00Z")
		assertSunTimes(LocalTime(6, 34), LocalTime(17, 57), WorldTimeText.sunTimes(city("BANGALORE"), now))
		assertSunTimes(LocalTime(6, 10), LocalTime(16, 55), WorldTimeText.sunTimes(city("KOLKATA"), now))
		assertSunTimes(LocalTime(6, 45), LocalTime(16, 30), WorldTimeText.sunTimes(city("TOKYO"), now))
	}

	@Test
	fun sunTimesOfAPickedCityFollowItsDst() {
		assertSunTimes(
			LocalTime(5, 39), LocalTime(20, 3),
			WorldTimeText.sunTimes(city("SYDNEY"), Instant.parse("2026-12-16T20:00:00Z")),
		)
		assertEquals(
			lines("RISE 0443", "SET 2122"),
			WorldTimeText.sunTimes(city("LONDON"), Instant.parse("2026-06-21T12:00:00Z"))?.name,
		)
	}

	@Test
	fun everyCityOfferedHasAPlace() {
		assertEquals(
			listOf("(UTC)"),
			WorldTimezoneData.values.filterNot { it in WorldTimeText.sunTimesCities }.map { it.cityName },
		)
		assertTrue(WorldTimeText.hasSunTimes(home("KOLKATA").timeZone))
		assertFalse(WorldTimeText.hasSunTimes(home("VICTORIA", "Australia/Victoria").timeZone))
	}

	@Test
	fun noSunTimesWithoutSunriseOrSunset() {
		listOf(LocalDate(2026, 12, 16), LocalDate(2026, 6, 21)).forEach {
			assertNull(SunTimes.of(it, offsetMinutes = 60, latitude = 78.22, longitude = 15.65))
		}
	}

	@Test
	fun sunTimesFallOnTheLocalDateFarFromTheLongitude() {
		val sun = assertNotNull(SunTimes.of(today, offsetMinutes = 14 * 60, latitude = 1.82, longitude = -157.36))
		val dayStart = Instant.parse("2026-12-15T10:00:00Z")
		assertTrue(sun.sunrise in dayStart..dayStart + 12.hours)
		assertTrue(sun.sunset in dayStart + 12.hours..dayStart + 24.hours)
	}

	@Test
	fun moonPhaseOnAKnownDay() {
		val moon = MoonPhase.at(noonInKolkata)
		assertTrue(moon.isWaxing)
		assertTrue(abs(moon.litPercent - 40) <= 1, "was ${moon.litPercent}")
		assertEquals(
			ClockNameOverride(lines("WAXING", "${moon.litPercent}%"), "${moon.litPercent}%"),
			WorldTimeText.moonPhase(noonInKolkata),
		)
	}

	@Test
	fun newAndFullMoon() {
		assertEquals(ClockNameOverride("NEW MOON", "0%"), WorldTimeText.moonPhase(Instant.parse("2026-08-12T17:37:00Z")))
		assertEquals(ClockNameOverride("FULL MOON", "100"), WorldTimeText.moonPhase(Instant.parse("2026-08-28T04:18:00Z")))
		assertEquals("WANING", WorldTimeText.moonPhase(Instant.parse("2026-09-04T00:00:00Z")).name.substringBefore(' '))
	}

	private fun counter(date: LocalDate?, title: String = "Trip") = WorldTimeText.dayCounter(title, date, today)

	@Test
	fun dayCounterCountsDownThenUp() {
		assertEquals(ClockNameOverride(lines("TRIP", "16 DAYS"), "16D"), counter(LocalDate(2027, 1, 1)))
		assertEquals(ClockNameOverride(lines("TRIP", "1 DAY"), "1D"), counter(LocalDate(2026, 12, 17)))
		assertEquals(ClockNameOverride(lines("TRIP", "TDY"), "TDY"), counter(today))
		assertEquals(ClockNameOverride(lines("TRIP", "-1 DAY"), "-1D"), counter(LocalDate(2026, 12, 15)))
		assertEquals(ClockNameOverride(lines("TRIP", "-3 DAYS"), "-3D"), counter(LocalDate(2026, 12, 13)))
		assertNull(counter(null))
	}

	@Test
	fun dayCounterCodeDropsTheUnitThenTheNumber() {
		assertEquals("100", counter(LocalDate(2027, 3, 26))?.shortName)
		assertEquals("-12", counter(LocalDate(2026, 12, 4))?.shortName)
		assertNull(counter(LocalDate(2036, 1, 1))?.shortName)
		assertNull(counter(LocalDate(2026, 1, 1))?.shortName)
	}

	@Test
	fun dayCounterFitsTheCityName() {
		assertEquals("16 DAYS", counter(LocalDate(2027, 1, 1), title = " ")?.name)
		assertEquals("BIRTHDAY 16 DAYS", counter(LocalDate(2027, 1, 1), title = "Birthday party")?.name)
		assertEquals("BIRTHDA 26678 DAYS", counter(LocalDate(2099, 12, 31), title = "Birthday")?.name)
	}

	private fun reminder(
		title: String,
		start: LocalDate,
		recurrence: ReminderRecurrence = ReminderRecurrence.ONCE,
		end: LocalDate = start,
		days: Set<ReminderDayOfWeek> = emptySet(),
		enable: Boolean = true,
	) = Reminder(ReminderTitle(title), ReminderConfig(enable, recurrence, start, end, days))

	private fun next(vararg reminders: Reminder) = WorldTimeText.nextReminder(reminders.toList(), today)

	@Test
	fun picksTheEnabledReminderDueNext() {
		assertEquals(
			ClockNameOverride(lines("18 DEC", "DENTIST"), "2D"),
			next(
				reminder("Past", LocalDate(2026, 12, 15)),
				reminder("Off", LocalDate(2026, 12, 17), enable = false),
				reminder("Later", LocalDate(2026, 12, 19)),
				reminder("Dentist", LocalDate(2026, 12, 18)),
				reminder("Same day", LocalDate(2026, 12, 18)),
			),
		)
		assertNull(next())
		assertNull(next(reminder("Past", LocalDate(2026, 12, 15))))
	}

	@Test
	fun reminderTodayCountsAndLongTitlesAreCut() {
		assertEquals(
			ClockNameOverride("16 DEC VERY LONG T", "TDY"),
			next(reminder("Very long title", today)),
		)
		assertEquals("16 DEC", next(reminder("", today))?.name)
	}

	@Test
	fun nextOccurrenceHonoursTheRecurrence() {
		fun next(recurrence: ReminderRecurrence, start: LocalDate, end: LocalDate = start, vararg days: ReminderDayOfWeek) =
			reminder("", start, recurrence, end, days.toSet()).config.nextOccurrence(today)

		val daily = ReminderRecurrence.REPEAT_DAILY
		assertEquals(today, next(daily, LocalDate(2026, 12, 1), LocalDate(2026, 12, 16)))
		assertEquals(LocalDate(2026, 12, 20), next(daily, LocalDate(2026, 12, 20), LocalDate(2026, 12, 22)))
		assertNull(next(daily, LocalDate(2026, 12, 1), LocalDate(2026, 12, 15)))

		val weekly = ReminderRecurrence.REPEAT_WEEKLY
		val unset = ReminderConfig.DEFAULT_DATE
		assertEquals(today, next(weekly, unset, unset, ReminderDayOfWeek.WEDNESDAY))
		assertEquals(LocalDate(2026, 12, 20), next(weekly, unset, unset, ReminderDayOfWeek.SUNDAY))
		assertEquals(LocalDate(2026, 12, 22), next(weekly, unset, unset, ReminderDayOfWeek.TUESDAY))
		assertNull(next(weekly, unset))

		val monthly = ReminderRecurrence.REPEAT_MONTHLY
		assertEquals(today, next(monthly, LocalDate(2025, 3, 16)))
		assertEquals(LocalDate(2027, 1, 5), next(monthly, LocalDate(2025, 3, 5)))
		assertEquals(LocalDate(2027, 5, 5), next(monthly, LocalDate(2027, 5, 5)))
		assertEquals(
			LocalDate(2027, 3, 31),
			reminder("", LocalDate(2025, 1, 31), monthly).config.nextOccurrence(LocalDate(2027, 2, 1)),
		)

		val yearly = ReminderRecurrence.REPEAT_YEARLY
		assertEquals(LocalDate(2026, 12, 25), next(yearly, LocalDate(2020, 12, 25)))
		assertEquals(LocalDate(2027, 2, 3), next(yearly, LocalDate(2020, 2, 3)))
		assertEquals(LocalDate(2028, 2, 29), next(yearly, LocalDate(2020, 2, 29)))
	}

	@Test
	fun contactFitsTheCityName() {
		assertEquals(ClockNameOverride(lines("SAM", "5550142"), "SAM"), WorldTimeText.contact("Sam", "555-0142"))
		val longest = assertNotNull(WorldTimeText.contact("Alexander", "9876543210"))
		assertEquals(ClockNameOverride("ALEXAND 9876543210", "ALE"), longest)
		assertEquals(WorldTimeText.MAX_LENGTH, longest.name.length)
		assertEquals(ClockNameOverride("5550142"), WorldTimeText.contact("", "555-0142"))
		assertEquals(ClockNameOverride("JO", "JO"), WorldTimeText.contact("Jo", " "))
		assertNull(WorldTimeText.contact("", "call"))
	}

	@Test
	fun contactNumberIsDigitsAndNeverCut() {
		assertEquals("5550142", WorldTimeText.contactDigits("(555) 01-42x"))
		assertEquals("", WorldTimeText.contactDigits("\u0967\u0968"))
		assertEquals(ClockNameOverride("SAM", "SAM"), WorldTimeText.contact("Sam", "+91 98765 43210"))
	}

	@Test
	fun typedTextKeepsItsSpacesInCapitals() {
		assertEquals("BUY ", "buy ".toCasioCharacters())
		assertEquals("CAFE", "caf\u00e9\u20ac".toCasioCharacters())
	}

	@Test
	fun ownTextIsAlsoTheCodeIfShort() {
		assertEquals(ClockNameOverride("BUY MILK"), WorldTimeText.ownText("Buy milk"))
		assertEquals(ClockNameOverride("GYM", "GYM"), WorldTimeText.ownText("gym"))
		assertEquals("A".repeat(18), WorldTimeText.ownText("a".repeat(30))?.name)
		assertNull(WorldTimeText.ownText(" 🙂 "))
	}

	@Test
	fun ownTextBreaksAtAWordIfBothPartsFitALine() {
		assertEquals("SOMETHINGPERSONAL", WorldTimeText.ownText("Something personal")?.name)
		assertEquals(lines("BUY SOME", "BREAD"), WorldTimeText.ownText("Buy some bread")?.name)
		assertEquals(lines("CALL", "PLUMBERS"), WorldTimeText.ownText("Call plumbers")?.name)
		assertEquals("CALL ELECTRICIAN", WorldTimeText.ownText("Call electrician")?.name)
		assertEquals("ELECTRICIANS", WorldTimeText.ownText("Electricians")?.name)
	}

	@Test
	fun noTextIsTooLongOrOutsideTheCharset() {
		val inputs = listOf("", " ", "Sam", "a".repeat(40), "\u00df".repeat(18), "\u0905\u0926\u093f", "\uD83D\uDE42 hi", "1\n2\t3")
		val days = listOf(-40000, -1000, -100, -1, 0, 1, 99, 100, 1000, 26678)
		val texts = inputs.flatMap { input ->
			listOf(WorldTimeText.ownText(input)) +
				listOf("", "5550142", "9876543210", "919876543210", "call me").map { WorldTimeText.contact(input, it) } +
				days.map { WorldTimeText.dayCounter(input, today + DatePeriod(days = it), today) } +
				next(reminder(input.take(ReminderTitle.MAX_LENGTH), today))
		} + (0..60).map { WorldTimeText.moonPhase(noonInKolkata + (it * 12).hours) } +
			WorldTimeText.sunTimes(home("KOLKATA"), noonInKolkata)

		texts.filterNotNull().forEach { text ->
			assertTrue(text.name.length in 1..WorldTimeText.MAX_LENGTH, "$text")
			assertTrue((text.shortName ?: "CCU").length in 1..WorldTimeText.MAX_CODE_LENGTH, "$text")
			assertTrue(fallbackByte !in (text.name + text.shortName.orEmpty()).toCasioByteArray(), "$text")
			assertEquals(text.name.uppercase(), text.name)
		}
	}

	@Test
	fun textKeepsOnlyWhatTheWatchCanShow() {
		assertEquals("CAFE DON'T - 5", "Café don’t — 5€🙂\u007F".toCasioText(18))
		assertEquals("STRASSE", "Straße".toCasioText(18))
		assertEquals("ｶｼｵ ¥5", "ｶｼｵ ¥5".toCasioText(18))
	}

	@Test
	fun overridesAreEncodedInTheCasioCharset() {
		val clock = home("KOLKATA").withNameOverride(ClockNameOverride("¥5", "ｶ"))
		assertEquals(listOf<Byte>(0x80.toByte(), 0x35) + List(16) { 0 }, clock.cityNameBytes.toList())
		assertEquals(listOf(0xB6.toByte()) + List(17) { 0 }, clock.cityCodeBytes.toList())
	}
}
