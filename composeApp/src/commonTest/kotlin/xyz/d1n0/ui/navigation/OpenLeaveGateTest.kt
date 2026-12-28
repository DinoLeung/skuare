package xyz.d1n0.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpenLeaveGateTest {
	private val opened = mutableListOf<String>()
	private var pendingId: String? = null
	private val readyIds = mutableSetOf("b", "c")
	private val gate = OpenLeaveGate(
		pendingId = { pendingId },
		isReady = { it in readyIds },
		open = { opened += it },
	)

	private val unsaved = listOf("Alarms", "Timer")

	private fun openAnother(id: String = "b", unsavedTabs: List<String> = unsaved) =
		gate.onOpen(id, replacesScreens = true, unsavedTabs = unsavedTabs, screensOpen = true)

	@Test
	fun anotherWatchWithUnsavedChangesAsksFirst() {
		openAnother()

		assertEquals("b", gate.confirmId)
		assertEquals(emptyList(), opened)
	}

	@Test
	fun leavingOpensTheOtherWatch() {
		openAnother()
		gate.onLeave("b")

		assertEquals(listOf("b"), opened)
		assertNull(gate.confirmId)
	}

	@Test
	fun stayingDropsTheRequest() {
		openAnother()
		gate.onStay()

		assertEquals(emptyList(), opened)
		assertNull(gate.confirmId)
	}

	@Test
	fun theSameWatchChangesNothingAndAsksNothing() {
		// a watch's own screens as they are never count as replaced
		gate.onOpen("a", replacesScreens = false, unsavedTabs = unsaved, screensOpen = true)

		assertNull(gate.confirmId)
		// handed on to open, which leaves the screens as they are
		assertEquals(listOf("a"), opened)
	}

	@Test
	fun noUnsavedChangesOpensWithoutAsking() {
		openAnother(unsavedTabs = emptyList())

		assertNull(gate.confirmId)
		assertEquals(listOf("b"), opened)
	}

	@Test
	fun unsavedChangesOfScreensNotOpenAnymoreAreNotAskedAbout() {
		gate.onOpen("b", replacesScreens = true, unsavedTabs = unsaved, screensOpen = false)

		assertNull(gate.confirmId)
		assertEquals(listOf("b"), opened)
	}

	@Test
	fun aNewerRequestDropsTheQuestion() {
		openAnother()
		gate.drop()

		assertNull(gate.confirmId)
		assertEquals(emptyList(), opened)
	}

	@Test
	fun aLeaveAnswerForAQuestionANewerRequestReplacedOpensNothing() {
		openAnother()
		// the newer request is still waiting for its watch, the dialog not gone yet
		pendingId = "c"
		gate.onLeave("b")

		assertEquals(emptyList(), opened)
		assertNull(gate.confirmId)
	}

	@Test
	fun aLeaveAnswerForAnotherWatchThanAskedAboutOpensNothing() {
		openAnother("b")
		gate.onLeave("c")

		assertEquals(emptyList(), opened)
	}

	@Test
	fun aWatchThatDisconnectedDuringTheQuestionStaysWhereTheUserIs() {
		openAnother()
		readyIds -= "b"
		gate.onLeave("b")

		assertEquals(emptyList(), opened)
		assertNull(gate.confirmId)
	}

	@Test
	fun aNewQuestionReplacesTheOldOne() {
		openAnother("b")
		openAnother("c")

		assertEquals("c", gate.confirmId)
		gate.onLeave("c")
		assertEquals(listOf("c"), opened)
	}
}
