package xyz.d1n0.kasio.model

import kotlinx.coroutines.withTimeoutOrNull
import xyz.d1n0.kasio.connection.WatchNotConnectedException
import kotlin.time.Duration.Companion.seconds

/**
 * The time packet was written, and the watch disconnected without answering it.
 *
 * An older GMW-B5000 module (3459) does this after a lower-right short press: it takes the time,
 * then its radio goes silent until the link times out, which Android reports as a failed write
 * (`GATT_ERROR(133)`). The official app sees the same in a capture of that watch.
 */
class TimeWriteUnansweredException(cause: Throwable) :
	IllegalStateException("The watch disconnected without answering the time write", cause)

/**
 * A clocks or time zone write of a time sync failed, and the watch disconnected right after: the
 * watch ended the connection while the write waited for its answer. Android fails the pending
 * write with a Bluetooth error such as `GATT_ERROR(133)`. Unlike [TimeWriteUnansweredException],
 * the time was never written.
 */
class ClocksWriteUnansweredException(cause: Throwable) :
	IllegalStateException("The watch disconnected without answering a clocks write", cause)

/** How long after a failed time write the watch has to be disconnected for it to count as unanswered. */
private val UNANSWERED_DISCONNECT_WAIT = 1.seconds

/**
 * What a failed time write throws: [TimeWriteUnansweredException] if the watch is disconnected
 * within a second, [error] otherwise. Android fails the pending write and reports the disconnect
 * at the same moment, so the disconnect may only arrive just after the failure.
 *
 * A [WatchNotConnectedException] is always [error]: it is thrown when the link was already gone, so
 * the time packet was never sent.
 *
 * @param awaitDisconnected Returns once the watch is disconnected.
 */
internal suspend fun timeWriteFailure(error: Exception, awaitDisconnected: suspend () -> Unit): Exception =
	unansweredWriteFailure(error, awaitDisconnected, ::TimeWriteUnansweredException)

/** Like [timeWriteFailure], for a clocks or time zone write: [ClocksWriteUnansweredException]. */
internal suspend fun clocksWriteFailure(error: Exception, awaitDisconnected: suspend () -> Unit): Exception =
	unansweredWriteFailure(error, awaitDisconnected, ::ClocksWriteUnansweredException)

private suspend fun unansweredWriteFailure(
	error: Exception,
	awaitDisconnected: suspend () -> Unit,
	unanswered: (Throwable) -> Exception,
): Exception =
	if (error !is WatchNotConnectedException &&
		withTimeoutOrNull(UNANSWERED_DISCONNECT_WAIT) { awaitDisconnected() } != null
	) {
		unanswered(error)
	} else {
		error
	}
