package xyz.d1n0.ui.screen.pairing

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class WatchConnectsTest {
	private var ids = emptySet<String>()
	private val connects = WatchConnects { ids = it }

	private fun TestScope.launchHanging(id: String) = backgroundScope.launch {
		val job = coroutineContext.job
		connects.run(id, onCancel = { job.cancel() }) { awaitCancellation() }
	}

	@Test
	fun cancelsOnlyTheConnectOfThatWatch() = runTest {
		val a = launchHanging("a")
		val b = launchHanging("b")
		runCurrent()
		assertEquals(setOf("a", "b"), ids)

		connects.cancel("a")
		assertEquals(setOf("b"), ids)
		runCurrent()

		assertTrue(a.isCancelled)
		assertTrue(b.isActive)
	}

	@Test
	fun cancelsEveryConnectOfTheSameWatch() = runTest {
		// picked again while the first connect hangs, the second one waits behind it
		val jobs = listOf(launchHanging("a"), launchHanging("a"))
		runCurrent()

		connects.cancel("a")
		runCurrent()

		assertTrue(jobs.all { it.isCancelled })
		assertEquals(emptySet(), ids)
	}

	@Test
	fun aConnectThatIsDoneCannotBeCancelled() = runTest {
		var cancelled = false

		assertEquals("done", connects.run("a", onCancel = { cancelled = true }) { "done" })
		assertFailsWith<IllegalStateException> {
			connects.run("a", onCancel = { cancelled = true }) { error("failed") }
		}
		assertEquals(emptySet(), ids)
		connects.cancel("a")

		assertFalse(cancelled)
	}
}
