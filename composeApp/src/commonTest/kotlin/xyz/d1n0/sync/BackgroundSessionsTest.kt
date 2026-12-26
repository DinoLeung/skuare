package xyz.d1n0.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class BackgroundSessionsTest {
	private companion object {
		const val A = "a"
		const val B = "b"
	}

	/** A running session, [letGo] starts to disconnect its watch, [release] lets it go and [end] ends it. */
	private class Run(val id: String, private val onLettingGo: () -> Unit, private val onWatchReleased: () -> Unit) {
		val ended = CompletableDeferred<Unit>()

		fun letGo() = onLettingGo()

		fun release() = onWatchReleased()

		fun end() = ended.complete(Unit)
	}

	private class Fixture(scope: TestScope) {
		val runs = mutableListOf<Run>()

		/** [BackgroundSessions.ids] at the end of each session. */
		val idsAtEnd = mutableListOf<Set<String>>()

		val sessions: BackgroundSessions = BackgroundSessions(
			scope = scope.backgroundScope,
			onEnded = ::ended,
		) { id, onLettingGo, onWatchReleased ->
			Run(id, onLettingGo, onWatchReleased).also { runs += it }.ended.await()
		}

		private fun ended() {
			idsAtEnd += sessions.ids
		}
	}

	@Test
	fun aRepeatedEventForOneConnectionIsIgnored() = runTest {
		val fixture = Fixture(this)

		assertTrue(fixture.sessions.start(A))
		assertFalse(fixture.sessions.start(A))
		runCurrent()
		assertFalse(fixture.sessions.start(A))
		runCurrent()

		assertEquals(listOf(A), fixture.runs.map { it.id })
	}

	@Test
	fun anotherWatchGetsItsOwnSession() = runTest {
		val fixture = Fixture(this)

		assertTrue(fixture.sessions.start(A))
		assertTrue(fixture.sessions.start(B))
		runCurrent()

		assertEquals(listOf(A, B), fixture.runs.map { it.id })
		assertEquals(setOf(A, B), fixture.sessions.ids)
	}

	@Test
	fun aPressAfterTheWatchWasLetGoStartsASessionBesideTheOneSavingTheLocation() = runTest {
		val fixture = Fixture(this)
		fixture.sessions.start(A)
		runCurrent()
		fixture.runs[0].release()

		assertTrue(fixture.sessions.start(A))
		runCurrent()
		assertEquals(2, fixture.runs.size)
		// the new session has the watch, a repeated event is ignored again
		assertFalse(fixture.sessions.start(A))

		// the watch counts until both are done, the service stays for them
		fixture.runs[1].end()
		runCurrent()
		fixture.runs[0].end()
		runCurrent()
		assertEquals(listOf(setOf(A), emptySet()), fixture.idsAtEnd)
	}

	@Test
	fun aPressDuringTheDisconnectWaitsUntilTheWatchIsLetGo() = runTest {
		val fixture = Fixture(this)
		fixture.sessions.start(A)
		runCurrent()
		fixture.runs[0].letGo()

		assertTrue(fixture.sessions.start(A))
		// that one is waiting, a repeated event adds no third
		assertFalse(fixture.sessions.start(A))
		runCurrent()
		assertFalse(fixture.sessions.start(A))
		assertEquals(1, fixture.runs.size)

		fixture.runs[0].release()
		runCurrent()
		assertEquals(2, fixture.runs.size)
	}

	@Test
	fun aSessionThatEndsWithoutLettingTheWatchGoFirstLetsTheWaitingOneRun() = runTest {
		val fixture = Fixture(this)
		fixture.sessions.start(A)
		runCurrent()
		fixture.runs[0].letGo()
		fixture.sessions.start(A)

		fixture.runs[0].end()
		runCurrent()

		assertEquals(2, fixture.runs.size)
	}
}
