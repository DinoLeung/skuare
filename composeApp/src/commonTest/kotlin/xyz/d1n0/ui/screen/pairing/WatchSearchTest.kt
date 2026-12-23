package xyz.d1n0.ui.screen.pairing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
		connect: suspend (String) -> Unit = {},
	) {
		val connected = mutableListOf<String>()
		var searching = false
		val search = WatchSearch(
			scope = scope.backgroundScope,
			advertisements = { advertisements },
			isHeld = { it in held() },
			connect = { connected += it; connect(it) },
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
	fun stopScanningLeavesThePairingOfTheWatchFoundRunning() = runTest {
		// e.g. another watch is opened while this one pairs, it must not be dropped
		val pairing = CompletableDeferred<Unit>()
		var finished = false
		val fixture = Fixture(this, flowOf("b"), connect = { pairing.await(); finished = true })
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
		val fixture = Fixture(this, flowOf("b"), connect = { pairing.await(); finished = true })
		fixture.search.start()
		runCurrent()
		assertTrue(fixture.searching)

		fixture.search.stop()
		pairing.complete(Unit)
		runCurrent()

		assertFalse(finished)
		assertFalse(fixture.searching)
	}
}
