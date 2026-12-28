package xyz.d1n0.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetAsideScreensTest {
	private var discarded = 0
	private val setAside = SetAsideScreens<String>(discard = { discarded++ })

	private val unsaved = listOf("Alarms")

	private fun replace(screens: String, shown: Boolean = true, unsavedTabs: List<String> = unsaved) =
		setAside.onReplace(shown, unsavedTabs) { screens }

	@Test
	fun screensComeBackWhenTheNewOnesCloseBeforeTheyHaveTheirWatch() {
		assertTrue(replace("a"))

		assertEquals("a", setAside.takeBack())
		// only once, and their saved state is restored rather than thrown away
		assertNull(setAside.takeBack())
		assertEquals(0, discarded)
	}

	@Test
	fun screensAreDroppedOnceTheNewOnesHaveTheirWatch() {
		replace("a")
		setAside.drop()

		assertNull(setAside.takeBack())
		assertEquals(1, discarded)
	}

	@Test
	fun screensWithoutUnsavedChangesAreNotHeld() {
		assertFalse(replace("a", unsavedTabs = emptyList()))

		assertNull(setAside.takeBack())
		setAside.drop()
		assertEquals(0, discarded)
	}

	@Test
	fun openingFromTheListDropsWhatBackLeftBehind() {
		replace("a")

		// the unsaved tabs last reported may still be there, the screens aren't
		assertFalse(replace("b", shown = false))

		assertNull(setAside.takeBack())
		assertEquals(1, discarded)
	}

	@Test
	fun switchingAgainBeforeTheNewScreensHaveTheirWatchKeepsTheFirst() {
		replace("a")
		// the ones in between have reported nothing unsaved
		assertFalse(replace("b", unsavedTabs = emptyList()))

		assertEquals("a", setAside.takeBack())
	}
}
