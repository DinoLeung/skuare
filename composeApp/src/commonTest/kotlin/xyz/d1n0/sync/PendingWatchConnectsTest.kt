package xyz.d1n0.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class PendingWatchConnectsTest {
	private companion object {
		const val ID = "a"
		const val OTHER_ID = "b"
	}

	private class FakeLinks : WatchLinks {
		/** Whether each armed watch is connected. */
		val links = MutableStateFlow<Map<String, Boolean>>(emptyMap())
		var armCount = 0
		var armError: Exception? = null

		fun connect(id: String) {
			check(id in links.value) { "$id isn't armed" }
			links.update { it + (id to true) }
		}

		fun isWaiting(id: String) = links.value[id] == false

		override suspend fun arm(id: String) {
			armError?.let { throw it }
			if (id in links.value) return
			armCount++
			links.update { it + (id to false) }
		}

		override suspend fun awaitConnected(id: String) = links.first { it[id] != false }[id] == true

		override suspend fun release(id: String) = links.update { it - id }
	}

	private class Fixture(scope: TestScope, awake: AwakeRunner? = null) {
		val links = FakeLinks()
		val held = MutableStateFlow<Set<String>>(emptySet())
		val sessions = mutableListOf<String>()
		var isAwake = false

		/** What a session does, a success that lets the watch go by default. */
		var session: suspend (String) -> Boolean = { id ->
			held.update { it + id }
			delay(1.seconds)
			held.update { it - id }
			true
		}

		val connects = PendingWatchConnects(
			links = links,
			held = held,
			awake = awake ?: AwakeRunner { session, after ->
				isAwake = true
				session()
				after()
				isAwake = false
			},
			scope = scope.backgroundScope,
			runSession = { id ->
				sessions += id
				session(id)
			},
		)
	}

	@Test
	fun runsASessionOnEveryConnectAndWaitsAgain() = runTest {
		val fixture = Fixture(this)
		fixture.connects.start(ID)
		runCurrent()
		repeat(3) {
			assertTrue(fixture.links.isWaiting(ID))
			fixture.links.connect(ID)
			advanceTimeBy(2.seconds)
		}
		assertEquals(listOf(ID, ID, ID), fixture.sessions)
		assertEquals(4, fixture.links.armCount)
	}

	@Test
	fun waitsAgainBeforeTheAppMayBeSuspended() = runTest {
		var waitingAtEnd = false
		lateinit var fixture: Fixture
		fixture = Fixture(this) { session, after ->
			session()
			after()
			waitingAtEnd = fixture.links.isWaiting(ID)
			awaitCancellation()
		}
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		advanceTimeBy(2.seconds)
		assertTrue(waitingAtEnd)
	}

	@Test
	fun aWatchKeptForTheAppIsWaitedForOnceItIsLetGo() = runTest {
		val fixture = Fixture(this)
		fixture.session = { id ->
			fixture.held.update { it + id }
			true
		}
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		advanceTimeBy(1.minutes)
		// our own connection is dropped, or the watch would stay connected after the app lets it go
		assertFalse(ID in fixture.links.links.value)
		assertFalse(fixture.isAwake)
		assertEquals(1, fixture.sessions.size)

		fixture.held.value = emptySet()
		runCurrent()
		assertTrue(fixture.links.isWaiting(ID))
	}

	@Test
	fun aWatchTheAppIsConnectedToIsNotWaitedFor() = runTest {
		val fixture = Fixture(this)
		fixture.held.value = setOf(ID)
		// e.g. just paired
		fixture.connects.start(ID)
		runCurrent()
		assertEquals(0, fixture.links.armCount)

		fixture.held.value = emptySet()
		runCurrent()
		assertTrue(fixture.links.isWaiting(ID))
	}

	@Test
	fun dropsTheConnectionOnceTheSessionLetTheWatchGo() = runTest {
		val fixture = Fixture(this)
		fixture.session = { id ->
			fixture.held.update { it + id }
			delay(1.seconds)
			fixture.held.update { it - id }
			// e.g. still waiting for the phone's location
			delay(10.seconds)
			true
		}
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		advanceTimeBy(0.5.seconds)
		assertEquals(true, fixture.links.links.value[ID])
		advanceTimeBy(1.seconds)
		assertFalse(ID in fixture.links.links.value)
	}

	@Test
	fun aCancelledSessionIsFollowedByAnotherWait() = runTest {
		// background time ran out
		val fixture = Fixture(this) { _, after -> after() }
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		advanceTimeBy(2.seconds)
		assertTrue(fixture.links.isWaiting(ID))
	}

	@Test
	fun aWatchThatKeepsFailingIsNotTriedNonstop() = runTest {
		val fixture = Fixture(this)
		fixture.session = { false }
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		runCurrent()
		// waited for again with no time passed
		assertTrue(fixture.links.isWaiting(ID))
		assertEquals(1, fixture.sessions.size)

		fixture.links.connect(ID)
		advanceTimeBy(0.9.seconds)
		assertEquals(1, fixture.sessions.size)
		advanceTimeBy(0.2.seconds)
		assertEquals(2, fixture.sessions.size)
	}

	@Test
	fun waitsAgainAfterBluetoothWentOff() = runTest {
		val fixture = Fixture(this)
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.links.value = emptyMap()
		advanceTimeBy(2.seconds)
		assertTrue(fixture.links.isWaiting(ID))
		assertEquals(emptyList(), fixture.sessions)
	}

	@Test
	fun aFailedArmIsTriedAgain() = runTest {
		val fixture = Fixture(this)
		fixture.links.armError = IllegalStateException("unknown watch")
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.armError = null
		advanceTimeBy(2.seconds)
		assertTrue(fixture.links.isWaiting(ID))
	}

	@Test
	fun aStoppedWatchNoLongerWakesTheAppAndItsSessionIsCancelled() = runTest {
		val fixture = Fixture(this)
		val cancelled = CompletableDeferred<Unit>()
		fixture.session = {
			try {
				awaitCancellation()
			} finally {
				cancelled.complete(Unit)
			}
		}
		fixture.connects.start(ID)
		fixture.connects.start(OTHER_ID)
		runCurrent()
		fixture.links.connect(ID)
		runCurrent()

		fixture.connects.stop(ID)
		advanceTimeBy(1.minutes)
		assertTrue(cancelled.isCompleted)
		assertFalse(ID in fixture.links.links.value)
		assertTrue(fixture.links.isWaiting(OTHER_ID))
	}

	@Test
	fun startingTwiceWaitsOnce() = runTest {
		val fixture = Fixture(this)
		fixture.connects.start(ID)
		fixture.connects.start(ID)
		runCurrent()
		fixture.links.connect(ID)
		advanceTimeBy(0.5.seconds)
		assertEquals(listOf(ID), fixture.sessions)
	}
}
