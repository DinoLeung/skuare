package xyz.d1n0.kasio.helper

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RunSuspendCatchingTest {
	@Test
	fun returnsTheValue() = runTest {
		assertEquals(42, runSuspendCatching { 42 }.getOrThrow())
	}

	@Test
	fun returnsAFailureForAnException() = runTest {
		val result = runSuspendCatching { error("write failed") }
		assertIs<IllegalStateException>(result.exceptionOrNull())
	}

	@Test
	fun returnsAFailureForATimeoutInsideTheBlock() = runTest {
		val result = runSuspendCatching { withTimeout(1.seconds) { awaitCancellation() } }
		assertIs<TimeoutCancellationException>(result.exceptionOrNull())
	}

	@Test
	fun throwsTheCancellationOfTheCaller() = runTest {
		val started = CompletableDeferred<Unit>()
		var continuedAfterCancel = false
		val job = launch {
			runSuspendCatching {
				started.complete(Unit)
				awaitCancellation()
			}
			continuedAfterCancel = true
		}
		started.await()
		job.cancel()
		runCurrent()
		assertTrue(job.isCancelled)
		assertFalse(continuedAfterCancel)
	}

	@Test
	fun throwsTheCancellationOfTheCallerWhenTheBlockThrowsAnotherException() = runTest {
		val started = CompletableDeferred<Unit>()
		var continuedAfterCancel = false
		val job = launch {
			runSuspendCatching {
				try {
					started.complete(Unit)
					awaitCancellation()
				} finally {
					error("cleanup failed")
				}
			}
			continuedAfterCancel = true
		}
		started.await()
		job.cancel()
		runCurrent()
		assertTrue(job.isCancelled)
		assertFalse(continuedAfterCancel)
	}
}
