package xyz.d1n0.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import xyz.d1n0.data.database.PairedWatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ADDRESS = "ED:A1:AF:D5:A2:40"

@OptIn(ExperimentalCoroutinesApi::class)
class PairedWatchScannerTest {
	private val busy = MutableStateFlow(emptySet<String>())
	private val paired = MutableStateFlow(
		listOf(PairedWatch(ADDRESS, "CASIO GW-BX5600", "Watch", pairedAt = Instant.fromEpochSeconds(0))),
	)
	private val started = mutableListOf<String>()
	private var scans = 0

	private fun advertising(vararg addresses: String): Flow<String> = flow {
		addresses.forEach { emit(it) }
		awaitCancellation()
	}

	private fun TestScope.scan(advertisements: (scan: Int) -> Flow<String>) {
		val scanner = PairedWatchScanner(
			busyIds = busy,
			pairedWatches = paired,
			advertisingAddresses = { advertisements(++scans) },
			startSync = { address, _ -> started += address },
			returning = ReturningWatches(timeSource = testScheduler.timeSource),
		)
		backgroundScope.launch { scanner.run() }
		runCurrent()
	}

	@Test
	fun syncsAPairedWatchOnceAndIgnoresOthers() = runTest {
		scan { advertising("00:00:00:00:00:01", ADDRESS.lowercase(), ADDRESS) }

		assertEquals(listOf(ADDRESS), started)
	}

	@Test
	fun doesntScanWhileAWatchIsConnectedOrNoneIsPaired() = runTest {
		busy.value = setOf(ADDRESS)
		scan { advertising(ADDRESS) }
		assertEquals(0, scans)

		paired.value = emptyList()
		busy.value = emptySet()
		runCurrent()
		assertEquals(0, scans)
	}

	@Test
	fun aWatchJustLetGoIsNotConnectedAgain() = runTest {
		busy.value = setOf(ADDRESS)
		scan { advertising(ADDRESS) }

		busy.value = emptySet()
		runCurrent()

		assertEquals(1, scans)
		assertEquals(emptyList(), started)
	}

	@Test
	fun scansAgainAfterAFailureOrABluetoothChange() = runTest {
		scan { scan ->
			when (scan) {
				1 -> flow { throw IllegalStateException("Scan failed with error 3") }
				2 -> emptyFlow()
				else -> advertising(ADDRESS)
			}
		}
		assertEquals(1, scans)

		advanceTimeBy(PairedWatchScanner.RETRY_DELAY + 1.seconds)
		assertEquals(2, scans)
		advanceTimeBy(PairedWatchScanner.RETRY_DELAY)

		assertEquals(3, scans)
		assertEquals(listOf(ADDRESS), started)
	}
}
