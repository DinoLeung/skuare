package xyz.d1n0.sync

import kotlinx.coroutines.TimeoutCancellationException
import xyz.d1n0.data.database.SyncFailure
import xyz.d1n0.kasio.connection.WatchNotConnectedException
import xyz.d1n0.kasio.model.ClocksWriteUnansweredException
import xyz.d1n0.kasio.model.TimeWriteUnansweredException
import xyz.d1n0.kasio.model.WatchErrorPacket
import xyz.d1n0.kasio.model.WatchTimeoutException

/** The [SyncFailure] to store for this error. */
internal val Throwable.syncFailure: SyncFailure
	get() = when (this) {
		is WatchErrorPacket -> SyncFailure.WATCH_ERROR
		is WatchTimeoutException, is TimeoutCancellationException -> SyncFailure.TIMEOUT
		is WatchNotConnectedException, is TimeWriteUnansweredException, is ClocksWriteUnansweredException ->
			SyncFailure.CONNECTION_LOST
		else -> SyncFailure.OTHER
	}

/** Technical detail to store with [syncFailure], see [xyz.d1n0.data.database.PairedWatch.lastSyncErrorDetail]. */
internal val Throwable.syncErrorDetail: String?
	get() = when (this) {
		is WatchErrorPacket -> hex
		else -> message ?: this::class.simpleName
	}
