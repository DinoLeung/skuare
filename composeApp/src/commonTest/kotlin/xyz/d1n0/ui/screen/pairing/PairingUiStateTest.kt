package xyz.d1n0.ui.screen.pairing

import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.sync.ConnectionStatus
import xyz.d1n0.sync.WatchConnection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class PairingUiStateTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val IOS_ID = "6f1c2a4e-3b7d-4f0a-9c5e-2d8b1a7e4c90"
	}

	private val paired = PairedWatch(
		address = ADDRESS,
		advertisedName = "CASIO GW-B5600#",
		displayName = "CASIO GW-B5600#",
		pairedAt = Instant.fromEpochMilliseconds(1792220000000),
	)

	@Test
	fun cancelsOnlyAConnectFromTheListThatIsNotDone() {
		val state = PairingUiState(cancellableConnects = setOf(ADDRESS))

		assertTrue(state.canCancel(WatchConnection(ADDRESS, null, ConnectionStatus.Connecting)))
		assertTrue(state.canCancel(WatchConnection(ADDRESS, ADDRESS, ConnectionStatus.Syncing)))
		assertFalse(state.canCancel(WatchConnection(ADDRESS, ADDRESS, ConnectionStatus.Ready)))
		// a background sync
		assertFalse(PairingUiState().canCancel(WatchConnection(ADDRESS, null, ConnectionStatus.Syncing)))
	}

	@Test
	fun aNewWatchHasNoCardToCancelFromUntilItIsPaired() {
		val connecting = PairingUiState(cancellableConnects = setOf(ADDRESS))
		assertEquals(setOf(ADDRESS), connecting.connectsWithoutCard)
		assertEquals(emptySet(), connecting.copy(pairedWatches = listOf(paired)).connectsWithoutCard)
	}

	@Test
	fun aPairedWatchOnIosHasNoCardToCancelFromUntilItReportsItsAddress() {
		val connecting = PairingUiState(
			pairedWatches = listOf(paired),
			connections = listOf(WatchConnection(IOS_ID, null, ConnectionStatus.Connecting)),
			cancellableConnects = setOf(IOS_ID),
		)
		assertEquals(setOf(IOS_ID), connecting.connectsWithoutCard)

		val syncing = connecting.copy(
			connections = listOf(WatchConnection(IOS_ID, ADDRESS, ConnectionStatus.Syncing)),
		)
		assertEquals(emptySet(), syncing.connectsWithoutCard)
	}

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
