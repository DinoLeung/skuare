package xyz.d1n0.connection

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PairedWatchDao
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.sync.WatchConnectionNotifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class WatchConnectionManagerTest {
	private companion object {
		// the ids the platform gives, an iOS UUID and an Android address
		const val UUID_A = "6f1c2a4e-3b7d-4f0a-9c5e-2d8b1a7e4c90"
		const val UUID_B = "ED:A1:AF:D5:A2:40"
	}

	private class RecordingNotifier : WatchConnectionNotifier {
		val events = mutableListOf<String>()

		// the connection of every start and of every end, in order
		val started = mutableListOf<Any>()
		val ended = mutableListOf<Any>()

		override fun connectionStarted(watchId: String, name: String?, connection: Any) {
			started += connection
			events += "started:$watchId"
		}

		override fun connectionNameUpdated(watchId: String, name: String?, connection: Any) = Unit
		override fun timeSyncStarted(watchId: String, connection: Any) = Unit
		override fun timeSyncFinished(watchId: String, name: String?, connection: Any) = Unit
		override fun connectionEnded(watchId: String, connection: Any) {
			ended += connection
			events += "ended:$watchId"
		}

		override fun savingLocation(watchId: String, connection: Any) {
			events += "saving location:$watchId"
		}
	}

	@Test
	fun demoReplacingDemoReportsNoEnd() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectDemo()
		// the first watch is awaited until it disconnects, as when the demo replaces a real watch
		runCurrent()

		val second = manager.connectDemo()
		// not advanceUntilIdle, it leaves the background scope's tasks, the resumed wait among them
		runCurrent()

		// the registry's connect releases the first watch before its wait resumes, and a demo
		// starts no connection to end. Only the watches let go would be reported, none here
		assertEquals(emptyList(), notifier.events)
		assertTrue(second.isDemo)
		assertEquals(mapOf(Watch.DEMO_ID to second), manager.watches.value)
		assertTrue(first != second)
	}

	// stands in for a real peripheral, with the id its platform gives, never the watch's address
	private fun stand(id: String, configure: DemoWatch.() -> Unit = {}): (PairedWatch?) -> Watch =
		{ Watch.demo(DemoWatch().apply { this.id = id; configure() }) }

	@Test
	fun connectStartsTheConnectionWithTheWatchId() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)

		val watch = manager.connectWatch(UUID_A, "CASIO GMW-B5000#", stand(UUID_A))
		runCurrent()

		assertEquals(UUID_A, watch.id)
		assertEquals(listOf("started:$UUID_A"), notifier.events)
		assertEquals(setOf(UUID_A), manager.watches.value.keys)
	}

	@Test
	fun theConnectionsEndAndStartAreTheWatchesThemselves() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)

		val first = manager.connectWatch(UUID_A, null, stand(UUID_A))
		val second = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()
		manager.disconnect(second)
		runCurrent()

		// the first one was replaced, the second one's end is its own: a late end of the first
		// one can't be taken for it
		assertEquals(listOf<Any>(first, second), notifier.started)
		assertEquals(1, notifier.ended.size)
		assertTrue(notifier.ended.single() === second)
	}

	@Test
	fun aWatchThatCannotBeMadeEndsTheConnectionItLetGo() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val held = manager.connectWatch(UUID_A, null, stand(UUID_A))

		assertFailsWith<IllegalStateException> {
			manager.connectWatch(UUID_A, null) { _ -> throw IllegalStateException("no watch") }
		}

		// it was let go before the new one failed, nothing else ends its notice
		assertEquals(1, notifier.started.size)
		assertTrue(notifier.ended.single() === held)
	}

	@Test
	fun failedConnectEndsTheWatchItTried() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		lateinit var tried: Watch

		assertFailsWith<IllegalStateException> {
			manager.connectWatch(UUID_A, null) { _ ->
				stand(UUID_A) { connectFailure = IllegalStateException("no") }(null).also { tried = it }
			}
		}

		assertTrue(notifier.started.single() === tried)
		assertTrue(notifier.ended.single() === tried)
	}

	@Test
	fun failedConnectEndsTheConnectionItLetGo() = runTest {
		val notifier = RecordingNotifier()
		val repository = FailingOnceRepository()
		val manager = WatchConnectionManager(
			connectionNotifier = notifier,
			pairedWatchRepository = repository.repository,
			scope = backgroundScope,
		)
		val held = manager.connectWatch(UUID_A, null, stand(UUID_A))
		repository.fail = true

		assertFailsWith<IllegalStateException> { manager.connectWatch(UUID_A, null, stand(UUID_A)) }

		// the one that was let go, not the connect that never started
		assertTrue(notifier.ended.single() === held)
	}

	@Test
	fun failedConnectEndsTheConnectionWithTheWatchId() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)

		assertFailsWith<IllegalStateException> {
			manager.connectWatch(UUID_A, null, stand(UUID_A) { connectFailure = IllegalStateException("no") })
		}
		runCurrent()

		assertEquals(listOf("started:$UUID_A", "ended:$UUID_A"), notifier.events)
		assertEquals(emptyMap(), manager.watches.value)
	}

	@Test
	fun cancellingAConnectThatHangsLetsTheNextOneConnect() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val hanging = launch { manager.connectWatch(UUID_A, null, stand(UUID_A) { hangsConnect = true }) }
		runCurrent()
		// e.g. a background sync of the same watch
		val next = async { manager.connectIfIdleWatch(UUID_A, null, null, onPresent = {}, newWatch = stand(UUID_A)) }
		runCurrent()
		assertEquals(setOf(UUID_A), manager.connecting.value)
		assertEquals(listOf("started:$UUID_A"), notifier.events)

		hanging.cancelAndJoin()
		runCurrent()

		// the cancelled one's notification ended before the next one's started
		assertEquals(listOf("started:$UUID_A", "ended:$UUID_A", "started:$UUID_A"), notifier.events)
		assertEquals(emptySet(), manager.connecting.value)
		assertTrue(manager.watches.value[UUID_A] === next.await())
	}

	@Test
	fun connectingAnotherWatchLeavesTheFirstConnected() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		val second = manager.connectWatch(UUID_B, null, stand(UUID_B))
		runCurrent()

		// no connection is ended, both watches keep their own
		assertEquals(listOf("started:$UUID_A", "started:$UUID_B"), notifier.events)
		assertEquals(mapOf(UUID_A to first, UUID_B to second), manager.watches.value)
		assertTrue(first.state.value is ConnectionState.Connected)
	}

	@Test
	fun failedConnectOfAnotherWatchLeavesTheFirstConnected() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		assertFailsWith<IllegalStateException> {
			manager.connectWatch(UUID_B, null, stand(UUID_B) { connectFailure = IllegalStateException("no") })
		}
		runCurrent()

		assertEquals(listOf("started:$UUID_A", "started:$UUID_B", "ended:$UUID_B"), notifier.events)
		assertEquals(mapOf(UUID_A to first), manager.watches.value)
		assertEquals(emptySet(), manager.connecting.value)
	}

	@Test
	fun connectingTheSameWatchAgainReplacesItAndLeavesTheOtherConnected() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectWatch(UUID_A, null, stand(UUID_A))
		val other = manager.connectWatch(UUID_B, null, stand(UUID_B))
		runCurrent()

		val again = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		assertEquals(mapOf(UUID_A to again, UUID_B to other), manager.watches.value)
		// the watch it replaces isn't reported as ended, the new connection took its notification
		assertEquals(listOf("started:$UUID_A", "started:$UUID_B", "started:$UUID_A"), notifier.events)
		assertTrue(first !== again)
		assertTrue(other.state.value is ConnectionState.Connected)
	}

	@Test
	fun disconnectingOneWatchLeavesTheOtherConnected() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectWatch(UUID_A, null, stand(UUID_A))
		val second = manager.connectWatch(UUID_B, null, stand(UUID_B))
		runCurrent()

		manager.disconnect(first)
		runCurrent()

		assertEquals(mapOf(UUID_B to second), manager.watches.value)
		assertTrue(second.state.value is ConnectionState.Connected)
		assertEquals(listOf("started:$UUID_A", "started:$UUID_B", "ended:$UUID_A"), notifier.events)
	}

	@Test
	fun aConnectingWatchStaysHeldUntilItIsConnected() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val held = mutableListOf<Boolean>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
			manager.held.collect { held += UUID_A in it }
		}

		manager.connectWatch(UUID_A, "CASIO GMW-B5000#", stand(UUID_A))
		runCurrent()

		// not held, then held without a gap
		assertEquals(listOf(false, true), held.filterIndexed { i, isHeld -> i == 0 || isHeld != held[i - 1] })
	}

	@Test
	fun demoWatchLeavesAConnectedWatchAlone() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val real = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		val demo = manager.connectDemo()
		runCurrent()

		assertEquals(mapOf(UUID_A to real, Watch.DEMO_ID to demo), manager.watches.value)
	}

	// a repository whose lookup for [UUID_A] waits for [gate], to hold that watch's connect
	private fun gatedRepository(gate: CompletableDeferred<Unit>) = PairedWatchRepository(
		object : PairedWatchDao by FakePairedWatchDao() {
			override suspend fun findByPeripheralId(peripheralId: String): PairedWatch? {
				if (peripheralId == UUID_A) gate.await()
				return null
			}
		},
	)

	// a repository whose lookup fails once [fail] is set
	private class FailingOnceRepository {
		var fail = false
		val repository = PairedWatchRepository(
			object : PairedWatchDao by FakePairedWatchDao() {
				override suspend fun findByPeripheralId(peripheralId: String): PairedWatch? {
					if (fail) throw IllegalStateException("no database")
					return null
				}
			},
		)
	}

	@Test
	fun aFailedLookupEndsNothingWhenNoConnectionWasLetGo() = runTest {
		val notifier = RecordingNotifier()
		val repository = FailingOnceRepository().apply { fail = true }
		val manager = WatchConnectionManager(
			connectionNotifier = notifier,
			pairedWatchRepository = repository.repository,
			scope = backgroundScope,
		)

		// a notice of the id is another connect's, e.g. a background sync's: neither a search nor a
		// connect that replaces nothing has a connection of its own to end
		assertFailsWith<IllegalStateException> { manager.connectWatchUnlessHeld(UUID_A, null, stand(UUID_A)) }
		assertFailsWith<IllegalStateException> { manager.connectWatch(UUID_A, null, stand(UUID_A)) }

		assertEquals(emptyList(), notifier.events)
	}

	@Test
	fun connectsOfDifferentWatchesOverlap() = runTest {
		val gate = CompletableDeferred<Unit>()
		val manager = WatchConnectionManager(pairedWatchRepository = gatedRepository(gate), scope = backgroundScope)
		val first = launch { manager.connectWatch(UUID_A, null, stand(UUID_A)) }
		runCurrent()
		assertEquals(setOf(UUID_A), manager.connecting.value)

		// not held up by the first watch's connect
		manager.connectWatch(UUID_B, null, stand(UUID_B))
		runCurrent()

		assertEquals(setOf(UUID_B), manager.watches.value.keys)
		assertEquals(setOf(UUID_A), manager.connecting.value)
		gate.complete(Unit)
		first.join()
		assertEquals(setOf(UUID_A, UUID_B), manager.watches.value.keys)
		assertEquals(emptySet(), manager.connecting.value)
	}

	@Test
	fun connectsOfTheSameWatchWaitForEachOther() = runTest {
		val gate = CompletableDeferred<Unit>()
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(
			connectionNotifier = notifier,
			pairedWatchRepository = gatedRepository(gate),
			scope = backgroundScope,
		)
		val first = launch { manager.connectWatch(UUID_A, null, stand(UUID_A)) }
		runCurrent()
		var presentCalls = 0

		// the background connect for the same watch waits behind the app's, then finds it connected
		val background = async { manager.connectIfIdleWatch(UUID_A, null, null, { presentCalls++ }, stand(UUID_A)) }
		runCurrent()
		assertTrue(background.isActive)
		assertEquals(setOf(UUID_A), manager.connecting.value)
		gate.complete(Unit)
		first.join()

		assertNull(background.await())
		assertEquals(1, presentCalls)
		assertEquals(listOf("started:$UUID_A"), notifier.events)
		assertEquals(emptySet(), manager.connecting.value)
	}

	@Test
	fun connectIfIdleIsBusyOnlyForTheSameWatch() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val held = manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()
		var presentCalls = 0

		val same = manager.connectIfIdleWatch(UUID_A, null, null, { presentCalls++ }, stand(UUID_A))
		val other = manager.connectIfIdleWatch(UUID_B, null, null, { presentCalls++ }, stand(UUID_B))
		runCurrent()

		assertNull(same)
		assertEquals(1, presentCalls)
		assertEquals(mapOf(UUID_A to held, UUID_B to other), manager.watches.value)
		// the busy one never showed as connecting, nor started a connection of its own
		assertEquals(listOf("started:$UUID_A", "started:$UUID_B"), notifier.events)
		assertEquals(emptySet(), manager.connecting.value)
	}

	@Test
	fun connectIfIdleWaitsForAWatchBeingLetGoAndThenConnectsIt() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val old = manager.connectWatch(UUID_A, null, stand(UUID_A) { ignoresDisconnect = true })
		runCurrent()
		val disconnect = launch { manager.disconnect(old) }
		runCurrent()
		assertTrue(manager.isDisconnecting(UUID_A))
		var presentCalls = 0

		// a button press on the watch while the user's disconnect still runs
		val wake = async { manager.connectIfIdleWatch(UUID_A, null, null, { presentCalls++ }, stand(UUID_A)) }
		runCurrent()
		assertTrue(wake.isActive)
		assertEquals(emptySet(), manager.connecting.value)

		val new = wake.await()
		disconnect.join()

		assertNotNull(new)
		assertTrue(new !== old)
		assertEquals(0, presentCalls)
		// the old one's disconnect left the new connection alone
		assertTrue(manager.find(UUID_A) === new)
	}

	@Test
	fun connectIfIdleDoesNotWaitForAnotherWatchBeingLetGo() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val leaving = manager.connectWatch(UUID_A, null, stand(UUID_A) { ignoresDisconnect = true })
		runCurrent()
		val disconnect = launch { manager.disconnect(leaving) }
		runCurrent()

		val other = manager.connectIfIdleWatch(UUID_B, null, null, {}, stand(UUID_B))

		assertNotNull(other)
		assertTrue(manager.find(UUID_B) === other)
		assertTrue(disconnect.isActive)
		disconnect.join()
	}

	@Test
	fun findsConnectedWatchById() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		assertNull(manager.find(Watch.DEMO_ID))

		val demo = manager.connectDemo()

		assertTrue(manager.find(Watch.DEMO_ID) === demo)
		assertNull(manager.find("ED:A1:AF:D5:A2:40"))
	}

	@Test
	fun findByAddressIgnoresWatchThatHasNotReportedIt() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		manager.connectDemo()

		// the demo watch hasn't answered a connect reason query, so its address is unknown
		assertNull(manager.findByAddress("ED:A1:AF:D5:A2:40"))
	}

	@Test
	fun disconnectDropsWatchAndEndsItsConnection() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val demo = manager.connectDemo()
		runCurrent()

		manager.disconnect(demo)
		runCurrent()

		assertEquals(emptyMap(), manager.watches.value)
		assertNull(manager.find(demo.id))
		// only the observed disconnect, by the demo watch's id
		assertEquals(listOf("ended:${Watch.DEMO_ID}"), notifier.events)
	}

	@Test
	fun disconnectReturnsOnceTheWatchIsDropped() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val demo = manager.connectDemo()
		runCurrent()

		manager.disconnect(demo)

		// no runCurrent: it is no longer to be opened by the time disconnect returns
		assertEquals(emptyMap(), manager.watches.value)
		assertFalse(manager.isDisconnecting(demo.id))
	}

	@Test
	fun disconnectDropsAWatchWhoseDisconnectNeverGetsThere() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val demo = manager.connectDemo(DemoWatch().apply { ignoresDisconnect = true })
		runCurrent()

		manager.disconnect(demo)

		assertTrue(demo.state.value is ConnectionState.Connected)
		assertEquals(emptyMap(), manager.watches.value)
		assertFalse(manager.isDisconnecting(demo.id))
	}

	@Test
	fun disconnectDropsAWatchWhoseDisconnectCallNeverReturns() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val demo = manager.connectDemo(DemoWatch().apply { hangsDisconnect = true })
		runCurrent()

		// returns once the timeout passes, virtual time here, rather than hanging
		manager.disconnect(demo)

		assertEquals(emptyMap(), manager.watches.value)
		assertFalse(manager.isDisconnecting(demo.id))
	}

	@Test
	fun aWatchConnectedAgainIsNotBeingLetGoWhileItsOldConnectionIs() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val old = manager.connectDemo(DemoWatch().apply { ignoresDisconnect = true })
		runCurrent()
		val disconnect = launch { manager.disconnect(old) }
		runCurrent()
		assertTrue(manager.isDisconnecting(Watch.DEMO_ID))

		val new = manager.connectDemo()

		// the old one's disconnect hasn't seen it go yet
		assertTrue(disconnect.isActive)
		assertFalse(manager.isDisconnecting(Watch.DEMO_ID))
		assertEquals(emptySet(), manager.disconnecting.first())
		disconnect.join()
		assertTrue(manager.find(Watch.DEMO_ID) === new)
	}

	@Test
	fun disconnectLeavesAnotherWatchWithTheSameIdConnected() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val first = manager.connectDemo()
		runCurrent()
		// connected again with the same id, as after the first one dropped
		val second = manager.connectDemo()
		runCurrent()

		// e.g. the screens built for the first watch disconnecting it late
		manager.disconnect(first)
		runCurrent()

		assertEquals(mapOf(Watch.DEMO_ID to second), manager.watches.value)
		assertTrue(second.state.value is ConnectionState.Connected)
	}

	@Test
	fun connectUnlessHeldLeavesAWatchConnectedMeanwhile() = runTest {
		// the search found the watch before a connect for the same watch started: it waits for the lock
		// behind it, and must find the watch connected then rather than replace it
		val gate = CompletableDeferred<Unit>()
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(
			connectionNotifier = notifier,
			pairedWatchRepository = gatedRepository(gate),
			scope = backgroundScope,
		)
		val ahead = launch { manager.connectWatch(UUID_A, null, stand(UUID_A)) }
		runCurrent()
		val search = async { manager.connectWatchUnlessHeld(UUID_A, null, stand(UUID_A)) }
		runCurrent()
		assertTrue(search.isActive)

		gate.complete(Unit)
		ahead.join()
		val held = manager.watches.value.getValue(UUID_A)

		assertNull(search.await())
		assertTrue(manager.watches.value.getValue(UUID_A) === held)
		assertTrue(held.state.value is ConnectionState.Connected)
		assertEquals(listOf("started:$UUID_A"), notifier.events)
		assertEquals(emptySet(), manager.connecting.value)
	}

	@Test
	fun connectUnlessHeldConnectsAWatchThatIsNotHeld() = runTest {
		val manager = WatchConnectionManager(scope = backgroundScope)
		val held = manager.connectWatch(UUID_A, null, stand(UUID_A))

		val new = manager.connectWatchUnlessHeld(UUID_B, null, stand(UUID_B))
		runCurrent()

		assertEquals(mapOf(UUID_A to held, UUID_B to new), manager.watches.value)
	}

	private fun stored(displayName: String) = PairedWatch(
		address = "ED:A1:AF:D5:A2:40",
		advertisedName = "CASIO GMW-B5000#",
		displayName = displayName,
		pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
	)

	@Test
	fun initialNotificationUsesStoredDisplayName() {
		assertEquals("Stored watch", initialNotificationName(stored("Stored watch"), advertisedName = "CASIO GMW-B5000#"))
	}

	@Test
	fun initialNotificationFallsBackToAdvertisedName() {
		// a watch not paired yet, the name from the scan that found it
		assertEquals("CASIO GW-B5600", initialNotificationName(stored = null, advertisedName = "CASIO GW-B5600"))
		assertEquals("CASIO GW-B5600", initialNotificationName(stored(""), advertisedName = "CASIO GW-B5600"))
	}

	@Test
	fun initialNotificationHasNoNameWhenNoneIsKnown() {
		assertNull(initialNotificationName(stored = null, advertisedName = null))
	}
}
