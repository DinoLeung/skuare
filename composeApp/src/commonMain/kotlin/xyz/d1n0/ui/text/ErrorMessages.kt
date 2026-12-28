package xyz.d1n0.ui.text

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.SyncFailure
import xyz.d1n0.kasio.connection.WatchNotConnectedException
import xyz.d1n0.kasio.model.DurationTooLongException
import xyz.d1n0.kasio.model.TextTooLongException
import xyz.d1n0.kasio.model.UnsupportedCharactersException
import xyz.d1n0.kasio.model.ValueOutOfRangeException
import xyz.d1n0.kasio.model.WatchErrorPacket
import xyz.d1n0.kasio.model.WatchTimeoutException
import xyz.d1n0.resources.*

/**
 * What to show the user for an error, in their language. Validation errors say what is wrong, the
 * watch's error packets show their bytes, and anything unexpected keeps its English message as a
 * detail for bug reports.
 */
val Throwable.userMessage: String
	@Composable get() = when (this) {
		is TextTooLongException ->
			pluralStringResource(Res.plurals.error_text_too_long, maxLength, maxLength)

		// a space the watch doesn't have, e.g. the full-width one, would be invisible in the list
		is UnsupportedCharactersException -> stringResource(
			Res.string.error_unsupported_characters,
			characters.map { if (it.isBlank()) "␣" else it }.distinct().joinLocalized(),
		)

		is DurationTooLongException -> limit.inWholeHours.toInt().let { hours ->
			pluralStringResource(Res.plurals.error_duration_too_long_hours, hours, hours)
		}

		is ValueOutOfRangeException ->
			stringResource(Res.string.error_value_out_of_range, range.first, range.last)

		is WatchErrorPacket -> stringResource(Res.string.error_watch_replied, hex)
		is WatchTimeoutException -> stringResource(Res.string.error_watch_timeout)
		is WatchNotConnectedException -> stringResource(Res.string.error_connection_lost)
		else -> unexpectedErrorMessage(message)
	}

/** Why the last time sync failed, like [userMessage], null if it didn't. */
val PairedWatch.lastSyncFailureMessage: String?
	@Composable get() = when (lastSyncFailure) {
		null -> null
		SyncFailure.WATCH_ERROR -> lastSyncErrorDetail?.let { stringResource(Res.string.error_watch_replied, it) }
			?: unexpectedErrorMessage(null)

		SyncFailure.TIMEOUT -> stringResource(Res.string.error_watch_timeout)
		SyncFailure.CONNECTION_LOST -> stringResource(Res.string.error_connection_lost)
		SyncFailure.OTHER -> unexpectedErrorMessage(lastSyncErrorDetail)
	}

@Composable
private fun unexpectedErrorMessage(detail: String?): String =
	detail?.let { stringResource(Res.string.error_unexpected, it) }
		?: stringResource(Res.string.common_unknown_error)
