package xyz.d1n0.ui.component

import xyz.d1n0.kasio.helper.fromHHMMSS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DurationTextInputTest {

	@Test
	fun typedDigitsStayWhenSecondsPass59() {
		var text = durationDigits("")
		"600".forEach { digit ->
			text = durationDigits(text + digit)
			// the duration comes back to the field after each digit
			text = durationFieldText(text, Duration.fromHHMMSS(text))
		}

		assertEquals("000600", text)
		assertEquals(6.minutes, Duration.fromHHMMSS(text))
	}

	@Test
	fun anotherDurationReplacesTheText() {
		assertEquals("001000", durationFieldText("000060", 10.minutes))
	}

	@Test
	fun focusLossShowsSecondsPast59AsMinutes() {
		assertEquals("000090", durationFieldText("000090", 90.seconds))
		assertEquals("000130", normalizedDurationText("000090"))
	}

	@Test
	fun focusLossKeepsATooLongValue() {
		// the screen refuses 25 hours, so its error stays next to the value that caused it
		assertEquals("250000", normalizedDurationText("250000"))
	}
}
