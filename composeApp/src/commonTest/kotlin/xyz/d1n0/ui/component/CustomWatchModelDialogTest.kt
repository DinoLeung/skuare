package xyz.d1n0.ui.component

import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CustomWatchModelDialogTest {
	@Test
	fun numberInRangeHasNoError() {
		for (range in listOf(CustomWatchModel.CLOCK_COUNT_RANGE, CustomWatchModel.REMINDER_COUNT_RANGE)) {
			assertNull(rangeError(range.first, range))
			assertNull(rangeError(range.last, range))
		}
	}

	@Test
	fun numberOutOfRangeIsRefused() {
		for (range in listOf(CustomWatchModel.CLOCK_COUNT_RANGE, CustomWatchModel.REMINDER_COUNT_RANGE)) {
			assertEquals(range, rangeError(range.first - 1, range)?.range)
			assertEquals(range, rangeError(range.last + 1, range)?.range)
			assertEquals(range, rangeError(69, range)?.range)
		}
	}
}
