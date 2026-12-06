package xyz.d1n0.lib.helper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Like [runCatching], but for suspend code: if the calling coroutine is cancelled, the cancellation
 * is thrown instead of returned as a failure, so the coroutine stops as it should. This includes the
 * case where [block] sees the cancellation and then throws another exception, e.g. from `finally`.
 *
 * A [kotlin.coroutines.cancellation.CancellationException] that doesn't come from cancelling the
 * caller, e.g. the [kotlinx.coroutines.TimeoutCancellationException] of a `withTimeout` inside
 * [block], is returned as a failure, the same as [runCatching].
 */
suspend inline fun <R> runSuspendCatching(block: () -> R): Result<R> =
	try {
		Result.success(block())
	} catch (e: Throwable) {
		currentCoroutineContext().ensureActive()
		Result.failure(e)
	}
