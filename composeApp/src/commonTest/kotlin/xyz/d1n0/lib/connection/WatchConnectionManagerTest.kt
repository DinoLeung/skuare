package xyz.d1n0.lib.connection

import com.juul.kable.State
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.sync.WatchConnectionNotifier
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
		override fun connectionStarted(watchId: String, name: String?) {
			events += "started:$watchId"
		}
		override fun connectionNameUpdated(watchId: String, name: String?) = Unit
		override fun timeSyncStarted(watchId: String) = Unit
		override fun timeSyncFinished(watchId: String, name: String?) = Unit
		override fun connectionEnded(watchId: String) {
			events += "ended:$watchId"
		}

		override fun savingLocation(watchId: String) {
			events += "saving location:$watchId"
		}
	}

	@BeforeTest
	fun startLog() {
		startKoin { modules(module { single { Log } }) }
	}

	@AfterTest
	fun stopLog() {
		stopKoin()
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
	fun connectingAnotherWatchEndsTheOneLetGoAfterTheNewOneStarted() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		manager.connectWatch(UUID_B, null, stand(UUID_B))
		runCurrent()

		// the watch let go isn't reported by the registry, after the start so the notification is
		// never left without a connection in between
		assertEquals(listOf("started:$UUID_A", "started:$UUID_B", "ended:$UUID_A"), notifier.events)
		assertEquals(setOf(UUID_B), manager.watches.value.keys)
	}

	@Test
	fun failedConnectOfAnotherWatchEndsBothConnections() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		manager.connectWatch(UUID_A, null, stand(UUID_A))
		runCurrent()

		assertFailsWith<IllegalStateException> {
			manager.connectWatch(UUID_B, null, stand(UUID_B) { connectFailure = IllegalStateException("no") })
		}
		runCurrent()

		assertEquals(
			listOf("started:$UUID_A", "started:$UUID_B", "ended:$UUID_B", "ended:$UUID_A"),
			notifier.events,
		)
		assertEquals(emptyMap(), manager.watches.value)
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

		assertTrue(demo.state.value is State.Connected)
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
		assertTrue(second.state.value is State.Connected)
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
