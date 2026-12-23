package xyz.d1n0.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class WatchOpenRequestsTest {
	private val requests = WatchOpenRequests()
	private val connections = MutableStateFlow<List<WatchConnection>>(emptyList())
	private val outcomes = mutableListOf<WatchOpenOutcome>()

	private fun connection(id: String, status: ConnectionStatus) = WatchConnection(id, id, status)

	private fun assertOutcomes(vararg expected: WatchOpenOutcome) =
		assertEquals(expected.toList(), outcomes.toList())

	/** The UI handling requests, as long as the test runs. */
	private fun TestScope.startHandling() {
		backgroundScope.launch { requests.handle(connections) { outcomes += it } }
		runCurrent()
	}

	@Test
	fun aReadyWatchOpens() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		startHandling()
		requests.request("a")
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aRequestMadeBeforeTheUiHandlesRequestsIsHeld() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		requests.request("a")
		startHandling()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aRequestIsConsumedOnce() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		requests.request("a")
		startHandling()
		// the UI collects again, e.g. the activity was recreated
		startHandling()
		// the status changing doesn't bring it back either
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		runCurrent()
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun theSameWatchCanBeRequestedAgainOnceTheFirstRequestIsConsumed() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		startHandling()
		requests.request("a")
		runCurrent()
		requests.request("a")
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"), WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aSyncingWatchOpensOnceItIsReady() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		assertOutcomes()

		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aConnectingWatchOpensOnceItIsReady() = runTest {
		// the notification is shown as the connect starts, a tap then finds the watch connecting
		connections.value = listOf(connection("a", ConnectionStatus.Connecting))
		startHandling()
		requests.request("a")
		runCurrent()
		assertOutcomes()

		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		runCurrent()
		assertOutcomes()

		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aWatchThatIsGoneShowsTheList() = runTest {
		connections.value = listOf(connection("b", ConnectionStatus.Ready))
		startHandling()
		requests.request("a")
		runCurrent()
		// not at once, see aWatchAppearingJustAfterTheRequestIsWaitedFor
		assertOutcomes()
		advanceTimeBy(WatchOpenRequests.GONE_AFTER + 1.milliseconds)
		runCurrent()
		assertOutcomes(WatchOpenOutcome.ShowList("a"))
	}

	@Test
	fun aWatchThatDisconnectsWhileWaitingShowsTheList() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		connections.value = emptyList()
		runCurrent()
		advanceTimeBy(WatchOpenRequests.GONE_AFTER + 1.milliseconds)
		runCurrent()
		assertOutcomes(WatchOpenOutcome.ShowList("a"))
	}

	@Test
	fun aNewerRequestReplacesOneStillWaiting() = runTest {
		connections.value = listOf(
			connection("a", ConnectionStatus.Syncing),
			connection("b", ConnectionStatus.Ready),
		)
		startHandling()
		requests.request("a")
		runCurrent()
		requests.request("b")
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("b"))

		// the replaced request doesn't come back once its watch is Ready
		connections.value = listOf(
			connection("a", ConnectionStatus.Ready),
			connection("b", ConnectionStatus.Ready),
		)
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("b"))
	}

	@Test
	fun aWatchAppearingJustAfterTheRequestIsWaitedFor() = runTest {
		// the notification is shown a moment before its connection starts
		startHandling()
		requests.request("a")
		runCurrent()
		advanceTimeBy(WatchOpenRequests.GONE_AFTER / 2)
		connections.value = listOf(connection("a", ConnectionStatus.Connecting))
		advanceTimeBy(WatchOpenRequests.GONE_AFTER)
		runCurrent()
		assertOutcomes()

		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun anotherWatchChangingDoesNotRestartTheWaitForAMissingOne() = runTest {
		connections.value = listOf(connection("b", ConnectionStatus.Ready))
		startHandling()
		requests.request("a")
		runCurrent()
		advanceTimeBy(1.seconds)
		connections.value = listOf(connection("b", ConnectionStatus.Syncing))
		runCurrent()
		advanceTimeBy(WatchOpenRequests.GONE_AFTER - 1.seconds + 1.milliseconds)
		runCurrent()
		assertOutcomes(WatchOpenOutcome.ShowList("a"))
	}

	@Test
	fun aCancelledRequestStillWaitingNeverOpens() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		// the user opened another watch meanwhile
		requests.cancel()
		runCurrent()
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes()

		// the next request is taken as usual
		requests.request("a")
		runCurrent()
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aRequestWaitingForTooLongIsDropped() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		advanceTimeBy(WatchOpenRequests.GIVE_UP_AFTER + 1.milliseconds)
		runCurrent()
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertOutcomes()
	}

	@Test
	fun outcomesAreSeenByOthersAsTheyAreHandled() = runTest {
		val seen = mutableListOf<WatchOpenOutcome>()
		backgroundScope.launch { requests.outcomes.collect { seen += it } }
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		// a request that waits shows nothing yet
		assertEquals(emptyList<WatchOpenOutcome>(), seen)

		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertEquals(listOf<WatchOpenOutcome>(WatchOpenOutcome.Open("a")), seen)
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aDeclinedOpenIsSeenByOthersAfterTheOpenItAnswersAndNotByTheHandler() = runTest {
		val seen = mutableListOf<WatchOpenOutcome>()
		backgroundScope.launch { requests.outcomes.collect { seen += it } }
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		startHandling()
		requests.request("a")
		runCurrent()

		// the UI found the watch gone as it acted on the outcome
		requests.declined("a")
		runCurrent()

		assertEquals(listOf(WatchOpenOutcome.Open("a"), WatchOpenOutcome.Declined("a")), seen)
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}

	@Test
	fun aRequestShowsAsPendingWhileItWaitsAndNotOnceHandled() = runTest {
		connections.value = listOf(connection("a", ConnectionStatus.Syncing))
		startHandling()
		requests.request("a")
		runCurrent()
		assertEquals("a", requests.pendingId.value)
		connections.value = listOf(connection("a", ConnectionStatus.Ready))
		runCurrent()
		assertEquals(null, requests.pendingId.value)
		assertOutcomes(WatchOpenOutcome.Open("a"))
	}
}
