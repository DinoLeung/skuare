package xyz.d1n0.ui.screen.pairing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class WatchSearchTest {
	private class Fixture(
		scope: TestScope,
		advertisements: Flow<String>,
		held: () -> Set<String> = { emptySet() },
		connect: suspend (String) -> Boolean = { true },
	) {
		val connected = mutableListOf<String>()
		var searching = false
		val failures = mutableListOf<Throwable>()
		var scans = 0
		val search = WatchSearch(
			scope = scope.backgroundScope,
			advertisements = { scans++; advertisements },
			isHeld = { it in held() },
			connect = { connected += it; connect(it) },
			onFailure = { failures += it },
			onSearching = { searching = it },
		)
	}

	@Test
	fun connectsTheFirstWatchFoundAndStops() = runTest {
		val fixture = Fixture(this, flowOf("a", "b"))

		fixture.search.start()
		runCurrent()

		assertEquals(listOf("a"), fixture.connected)
		assertFalse(fixture.searching)
	}

	@Test
	fun skipsAWatchThatIsHeld() = runTest {
		// the kept watch is still advertising: connecting it again would replace its live connection
		val fixture = Fixture(this, flowOf("kept", "new"), held = { setOf("kept") })

		fixture.search.start()
		runCurrent()

		assertEquals(listOf("new"), fixture.connected)
	}

	@Test
	fun skipsAWatchHeldWhileScanning() = runTest {
		val advertisements = MutableSharedFlow<String>()
		var held = emptySet<String>()
		val fixture = Fixture(this, advertisements, held = { held })
		fixture.search.start()
		runCurrent()

		// a lower-left long press kept it after the scan started
		held = setOf("a")
		advertisements.emit("a")
		advertisements.emit("b")
		runCurrent()

		assertEquals(listOf("b"), fixture.connected)
	}

	@Test
	fun keepsScanningWhenOnlyHeldWatchesAreFound() = runTest {
		val advertisements = MutableSharedFlow<String>()
		val fixture = Fixture(this, advertisements, held = { setOf("kept") })
		fixture.search.start()
		runCurrent()

		advertisements.emit("kept")
		runCurrent()

		assertEquals(emptyList(), fixture.connected)
		assertTrue(fixture.searching)
	}

	@Test
	fun stopScanningCancelsTheScan() = runTest {
		val fixture = Fixture(this, MutableSharedFlow())
		fixture.search.start()
		runCurrent()
		assertTrue(fixture.searching)

		fixture.search.stopScanning()

		assertFalse(fixture.searching)
	}

	@Test
	fun aWatchLetGoAfterScanningStoppedIsNotConnectedAgain() = runTest {
		// the user disconnects a Ready watch during a search: the scan stops, then the watch is let go
		// and advertises again
		val advertisements = MutableSharedFlow<String>()
		var held = setOf("a")
		val fixture = Fixture(this, advertisements, held = { held })
		fixture.search.start()
		runCurrent()

		fixture.search.stopScanning()
		held = emptySet()
		runCurrent()
		advertisements.emit("a")
		runCurrent()

		assertEquals(emptyList(), fixture.connected)
		assertFalse(fixture.searching)
	}

	@Test
	fun stopScanningLeavesThePairingOfTheWatchFoundRunning() = runTest {
		// e.g. another watch is opened while this one pairs, it must not be dropped
		val pairing = CompletableDeferred<Unit>()
		var finished = false
		val fixture = Fixture(this, flowOf("b"), connect = { pairing.await(); finished = true; true })
		fixture.search.start()
		runCurrent()

		fixture.search.stopScanning()
		pairing.complete(Unit)
		runCurrent()

		assertTrue(finished)
		// done, so no longer searching
		assertFalse(fixture.searching)
	}

	@Test
	fun stopCancelsThePairingOfTheWatchFound() = runTest {
		val pairing = CompletableDeferred<Unit>()
		var finished = false
		val fixture = Fixture(this, flowOf("b"), connect = { pairing.await(); finished = true; true })
		fixture.search.start()
		runCurrent()
		assertTrue(fixture.searching)

		fixture.search.stop()
		pairing.complete(Unit)
		runCurrent()

		assertFalse(finished)
		assertFalse(fixture.searching)
	}

	@Test
	fun startingAgainWhileSearchingScansOnce() = runTest {
		val fixture = Fixture(this, MutableSharedFlow())

		fixture.search.start()
		fixture.search.start()
		runCurrent()
		fixture.search.stop()

		// one scan, so one stop ends it: a second would go on scanning and connect a watch
		assertEquals(1, fixture.scans)
		assertFalse(fixture.searching)
	}

	@Test
	fun startsAgainAfterStop() = runTest {
		val fixture = Fixture(this, MutableSharedFlow())
		fixture.search.start()
		runCurrent()
		fixture.search.stop()
		runCurrent()

		fixture.search.start()
		runCurrent()

		assertEquals(2, fixture.scans)
		assertTrue(fixture.searching)
	}

	@Test
	fun scanEndingWithoutAWatchEndsTheSearch() = runTest {
		val fixture = Fixture(this, emptyFlow())

		fixture.search.start()
		runCurrent()

		assertEquals(emptyList(), fixture.connected)
		assertFalse(fixture.searching)
	}

	@Test
	fun failedScanIsReportedAndEndsTheSearch() = runTest {
		val failure = IllegalStateException("Bluetooth is off")
		val fixture = Fixture(this, flow { throw failure })

		fixture.search.start()
		runCurrent()

		assertEquals(listOf<Throwable>(failure), fixture.failures)
		assertEquals(emptyList(), fixture.connected)
		assertFalse(fixture.searching)
	}

	@Test
	fun stoppedScanIsNotAFailure() = runTest {
		val fixture = Fixture(this, MutableSharedFlow())
		fixture.search.start()
		runCurrent()

		fixture.search.stop()
		runCurrent()

		assertEquals(emptyList(), fixture.failures)
	}

	@Test
	fun keepsScanningWhenTheWatchFoundIsHeldByTheTimeItConnects() = runTest {
		// not held when it was found, a background sync connected it before this connect's turn
		val advertisements = MutableSharedFlow<String>()
		val fixture = Fixture(this, advertisements, connect = { it != "a" })
		fixture.search.start()
		runCurrent()

		advertisements.emit("a")
		runCurrent()

		assertEquals(listOf("a"), fixture.connected)
		assertTrue(fixture.searching)

		advertisements.emit("b")
		runCurrent()

		assertEquals(listOf("a", "b"), fixture.connected)
		assertFalse(fixture.searching)
	}

	@Test
	fun doesNotScanAgainWhenScanningWasStoppedWhileConnecting() = runTest {
		// another watch was opened while the watch found waited to connect, then it turned out held
		val pairing = CompletableDeferred<Boolean>()
		val fixture = Fixture(this, flowOf("a"), connect = { pairing.await() })
		fixture.search.start()
		runCurrent()
		fixture.search.stopScanning()

		pairing.complete(false)
		runCurrent()

		assertEquals(1, fixture.scans)
		assertFalse(fixture.searching)
	}

	@Test
	fun scansAgainWhenTheWatchFoundIsHeldAfterAll() = runTest {
		val held = mutableSetOf<String>()
		// held by the time it connects, so the connect leaves it alone
		val fixture = Fixture(this, flowOf("a", "b"), held = { held }, connect = { held += it; it == "b" })

		fixture.search.start()
		runCurrent()

		// scanned a second time, which skips the watch now held and finds b
		assertEquals(listOf("a", "b"), fixture.connected)
		assertEquals(2, fixture.scans)
	}

	@Test
	fun aStoppedSearchLeavesTheNewOneRunningWhenItsConnectEndsLate() = runTest {
		// the watch found failed to pair and is disconnected in NonCancellable: Stop and Search again
		// before that returns
		val disconnect = CompletableDeferred<Unit>()
		val advertisements = MutableSharedFlow<String>()
		val fixture = Fixture(
			this,
			advertisements,
			connect = {
				withContext(NonCancellable) { disconnect.await() }
				true
			},
		)
		fixture.search.start()
		runCurrent()
		advertisements.emit("x")
		runCurrent()
		fixture.search.stop()
		fixture.search.start()
		runCurrent()
		assertTrue(fixture.searching)

		disconnect.complete(Unit)
		runCurrent()

		// the old search ending late didn't stop the new one
		assertTrue(fixture.searching)
		assertEquals(2, fixture.scans)
	}
}
