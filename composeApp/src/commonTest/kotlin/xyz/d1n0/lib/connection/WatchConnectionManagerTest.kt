package xyz.d1n0.lib.connection

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.sync.WatchConnectionNotifier
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WatchConnectionManagerTest {
	private class RecordingNotifier : WatchConnectionNotifier {
		val events = mutableListOf<String>()
		override fun connectionStarted(name: String?) {
			events += "started"
		}
		override fun connectionNameUpdated(name: String?) = Unit
		override fun timeSyncStarted() = Unit
		override fun timeSyncFinished(name: String?) = Unit
		override fun connectionEnded() {
			events += "ended"
		}

		override fun savingLocation() {
			events += "saving location"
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
	fun demoEndsTheConnectionItReplaces() = runTest {
		val notifier = RecordingNotifier()
		val manager = WatchConnectionManager(connectionNotifier = notifier, scope = backgroundScope)
		val first = manager.connectDemo()
		// the first watch is awaited until it disconnects, as when the demo replaces a real watch
		runCurrent()

		val second = manager.connectDemo()
		// not advanceUntilIdle, it leaves the background scope's tasks, the resumed wait among them
		runCurrent()

		// replace releases the first watch before its wait resumes, so only connectDemo reports its end
		assertEquals(listOf("ended", "ended"), notifier.events)
		assertTrue(second.isDemo)
		assertEquals(second, manager.watch.value)
		assertTrue(first != second)
	}

	private fun stored(advertisedName: String) = PairedWatch(
		address = ADDRESS,
		advertisedName = advertisedName,
		displayName = "Stored watch",
		pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
	)

	@Test
	fun connectsWithThePlatformsAdvertisedName() {
		assertEquals("CASIO GW-BX5600", advertisedNameToConnectWith("CASIO GW-BX5600", stored("CASIO GBD-H2000")))
	}

	@Test
	fun connectsWithTheStoredAdvertisedNameWhenThePlatformHasNone() {
		// e.g. iOS connected without the name, or a scan whose advertisement had none
		assertEquals("CASIO GW-BX5600", advertisedNameToConnectWith(null, stored("CASIO GW-BX5600")))
	}

	@Test
	fun connectsWithoutAdvertisedNameWhenNoneIsKnown() {
		assertNull(advertisedNameToConnectWith(null, null))
		// paired without a name, its address was stored in its place
		assertNull(advertisedNameToConnectWith(null, stored(ADDRESS)))
	}

	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
	}
}
