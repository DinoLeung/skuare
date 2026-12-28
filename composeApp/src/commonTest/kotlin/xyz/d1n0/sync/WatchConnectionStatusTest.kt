package xyz.d1n0.sync

import xyz.d1n0.data.database.PairedWatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class WatchConnectionStatusTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val OTHER_ADDRESS = "D8:70:90:50:94:26"
		const val IOS_PERIPHERAL_ID = "5B3F2A10-7C4E-4D2B-9A61-0E8F3C2D1B47"
	}

	private fun paired(address: String = ADDRESS, peripheralId: String? = null) = PairedWatch(
		address = address,
		advertisedName = "CASIO GMW-B5000#",
		displayName = "CASIO GMW-B5000#",
		pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
		peripheralId = peripheralId,
	)

	@Test
	fun connectingWatchIsConnecting() {
		assertEquals(
			listOf(WatchConnection(ADDRESS, null, ConnectionStatus.Connecting)),
			watchConnections(connecting = setOf(ADDRESS), connected = emptyMap(), sessions = setOf(ADDRESS)),
		)
	}

	@Test
	fun watchConnectingAgainIsConnectingWhileItsOldConnectionIsLetGo() {
		assertEquals(
			listOf(WatchConnection(ADDRESS, ADDRESS, ConnectionStatus.Connecting)),
			watchConnections(connecting = setOf(ADDRESS), connected = mapOf(ADDRESS to ADDRESS), sessions = emptySet()),
		)
	}

	@Test
	fun connectedWatchWithSessionIsSyncing() {
		assertEquals(
			listOf(WatchConnection(ADDRESS, null, ConnectionStatus.Syncing)),
			watchConnections(connecting = emptySet(), connected = mapOf(ADDRESS to null), sessions = setOf(ADDRESS)),
		)
	}

	@Test
	fun connectedWatchWithoutSessionIsReady() {
		assertEquals(
			listOf(WatchConnection(ADDRESS, ADDRESS, ConnectionStatus.Ready)),
			watchConnections(connecting = emptySet(), connected = mapOf(ADDRESS to ADDRESS), sessions = emptySet()),
		)
	}

	@Test
	fun watchBeingLetGoShowsNothing() {
		// e.g. while another watch's connect from the app disconnects it
		assertEquals(
			listOf(WatchConnection(OTHER_ADDRESS, null, ConnectionStatus.Connecting)),
			watchConnections(
				connecting = setOf(OTHER_ADDRESS),
				connected = mapOf(ADDRESS to ADDRESS),
				disconnecting = setOf(ADDRESS),
				sessions = emptySet(),
			),
		)
	}

	@Test
	fun sessionForWatchThatIsNotConnectedShowsNothing() {
		// e.g. a background sync about to find another watch connected
		assertEquals(
			listOf(WatchConnection(OTHER_ADDRESS, OTHER_ADDRESS, ConnectionStatus.Ready)),
			watchConnections(
				connecting = emptySet(),
				connected = mapOf(OTHER_ADDRESS to OTHER_ADDRESS),
				sessions = setOf(ADDRESS),
			),
		)
	}

	@Test
	fun cardFindsConnectionByAddressAsIdBeforeTheWatchReportsItsAddress() {
		// Android, where the id and the peripheral id are the address
		val connection = WatchConnection(ADDRESS, null, ConnectionStatus.Connecting)

		assertEquals(connection, paired(peripheralId = ADDRESS).connectionIn(listOf(connection)))
	}

	@Test
	fun noCardTakesAPeripheralIdBeforeTheWatchReportsItsAddress() {
		// iOS, a stale row still holds the peripheral id that is now another watch's
		val connection = WatchConnection(IOS_PERIPHERAL_ID, null, ConnectionStatus.Connecting)
		val stale = paired(peripheralId = IOS_PERIPHERAL_ID)
		val other = paired(address = OTHER_ADDRESS)

		assertNull(stale.connectionIn(listOf(connection)))
		assertNull(other.connectionIn(listOf(connection)))
	}

	@Test
	fun cardStoredWithoutPeripheralIdFindsConnectionByAddressAsId() {
		// Android, a row from before the peripheral id column, where the id is the address
		val connection = WatchConnection(ADDRESS, null, ConnectionStatus.Connecting)

		assertEquals(connection, paired().connectionIn(listOf(connection)))
	}

	@Test
	fun cardMatchesAddressIgnoringCase() {
		// like PairedWatchDao.findByPeripheralId, which upper-cases the id to match the address
		val connection = WatchConnection(ADDRESS.lowercase(), null, ConnectionStatus.Connecting)

		assertEquals(connection, paired().connectionIn(listOf(connection)))
	}

	@Test
	fun cardFindsConnectionByReportedAddress() {
		// iOS, a row without the peripheral id, once the watch reported its address
		val connection = WatchConnection(IOS_PERIPHERAL_ID, ADDRESS, ConnectionStatus.Ready)

		assertEquals(connection, paired().connectionIn(listOf(connection)))
	}

	@Test
	fun staleCardDoesNotTakeAnotherWatchsConnectionByPeripheralId() {
		// iOS, this row still holds the peripheral id another watch now connected as
		val connection = WatchConnection(IOS_PERIPHERAL_ID, OTHER_ADDRESS, ConnectionStatus.Ready)

		assertNull(paired(peripheralId = IOS_PERIPHERAL_ID).connectionIn(listOf(connection)))
		assertEquals(connection, paired(address = OTHER_ADDRESS).connectionIn(listOf(connection)))
	}

	@Test
	fun cardOfAnotherWatchFindsNoConnection() {
		val connection = WatchConnection(OTHER_ADDRESS, OTHER_ADDRESS, ConnectionStatus.Ready)

		assertNull(paired().connectionIn(listOf(connection)))
	}
}
