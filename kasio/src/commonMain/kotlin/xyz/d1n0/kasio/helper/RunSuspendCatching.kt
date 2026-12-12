package xyz.d1n0.kasio.helper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.d1n0.kasio.KasioLog
import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching], but for suspend code: if the calling coroutine is cancelled, the cancellation
 * is thrown instead of returned as a failure, so the coroutine stops as it should. This includes the
 * case where [block] sees the cancellation and then throws another exception, e.g. from `finally`.
 * That exception is logged, since the caller's `onFailure` never sees it.
 *
 * A [kotlin.coroutines.cancellation.CancellationException] that doesn't come from cancelling the
 * caller, e.g. the [kotlinx.coroutines.TimeoutCancellationException] of a `withTimeout` inside
 * [block], is returned as a failure, the same as [runCatching].
 */
suspend inline fun <R> runSuspendCatching(block: () -> R): Result<R> =
	try {
		Result.success(block())
	} catch (e: Throwable) {
		throwIfCallerCancelled(e)
		Result.failure(e)
	}

/**
 * Throws the cancellation of the calling coroutine if it was cancelled, after logging [error]
 * unless it's a cancellation itself.
 */
@PublishedApi
internal suspend fun throwIfCallerCancelled(error: Throwable) {
	try {
		currentCoroutineContext().ensureActive()
	} catch (cancellation: CancellationException) {
		if (error !is CancellationException) KasioLog.w(error) { "Failed after the caller was cancelled: ${error.message}" }
		throw cancellation
	}
}
