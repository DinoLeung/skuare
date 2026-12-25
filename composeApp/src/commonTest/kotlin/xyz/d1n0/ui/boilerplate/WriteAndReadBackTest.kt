package xyz.d1n0.ui.boilerplate

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WriteAndReadBackTest {
	@Test
	fun aChangeIsTakenWhenTheWatchReportsAnythingButTheOldValue() {
		assertTrue(wasTaken(before = "OLD", requested = "NEW", reported = "NEW"))
		// e.g. a name the watch shows differently
		assertTrue(wasTaken(before = "OLD", requested = "NEW", reported = "NE?"))
	}

	@Test
	fun aChangeIsNotTakenWhenTheWatchKeepsTheOldValueOrCantBeRead() {
		assertFalse(wasTaken(before = "OLD", requested = "NEW", reported = "OLD"))
		assertFalse(wasTaken(before = "OLD", requested = "NEW", reported = null))
	}

	@Test
	fun nothingToChangeNeedsNoReply() {
		assertTrue(wasTaken(before = "OLD", requested = "OLD", reported = null))
	}

	@Test
	fun everyChangedEntryMustBeTaken() {
		val before = listOf(1, 2, 3)
		val requested = listOf(1, 20, 30)

		assertTrue(requested.wereTaken(before, listOf(1, 20, 30)))
		assertFalse(requested.wereTaken(before, listOf(1, 20, 3)))
		// the entry that wasn't changed doesn't matter
		assertTrue(requested.wereTaken(before, listOf(null, 20, 30)))
		assertFalse(requested.wereTaken(before, null))
	}
}
