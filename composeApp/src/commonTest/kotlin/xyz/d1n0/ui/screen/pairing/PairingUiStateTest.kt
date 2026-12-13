package xyz.d1n0.ui.screen.pairing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PairingUiStateTest {
	@Test
	fun opensOnlyWhileTheListIsShownAndNotOpeningAnotherWatch() {
		assertTrue(PairingUiState(isShown = true).canOpen)
		// sliding in, nothing takes the request yet
		assertFalse(PairingUiState(isShown = false).canOpen)
		assertFalse(PairingUiState(isShown = true, isOpening = true).canOpen)
	}

	@Test
	fun disconnectsExceptWhileTheWatchScreensOpen() {
		assertTrue(PairingUiState(isShown = true).canDisconnect)
		// still works while the list slides in
		assertTrue(PairingUiState(isShown = false).canDisconnect)
		assertFalse(PairingUiState(isShown = true, isOpening = true).canDisconnect)
	}
}
