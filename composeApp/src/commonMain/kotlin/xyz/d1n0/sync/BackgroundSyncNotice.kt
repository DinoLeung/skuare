package xyz.d1n0.sync

import xyz.d1n0.kasio.model.Watch

/**
 * What the foreground service shows when a paired watch comes in range, see
 * [backgroundSyncNotice].
 */
sealed interface BackgroundSyncNotice {
	/** The notifications of the watches stay as they are, e.g. Syncing or Saving location. */
	data object KeepCurrent : BackgroundSyncNotice

	/**
	 * A notification of the service's own until the watch has its: Connected, with this watch's
	 * name, null if it isn't known, and its [Watch.id] to open, null if there is none.
	 */
	data class Connected(val name: String?, val watchId: String?) : BackgroundSyncNotice
}

/**
 * Decides the notification for a background sync that is about to start, see
 * [BackgroundSyncNotice]. The service shows one every time, and a watch coming in range is only
 * answered Busy while that watch itself is connected or connecting, so it mustn't relabel anyone's
 * notification then. Other watches, connected or in a session, don't hold it off:
 * - A watch has a notification already: [KeepCurrent].
 * - Otherwise the watch coming in range is connected or connecting already: [Connected] without a
 *   name, it isn't the one connected next. Without its id, any session, connected or connecting
 *   watch counts, the cautious rule: nothing says whether the watch coming in range is one of
 *   them, e.g. only the demo watch, which has no notification of its own. Android always has the
 *   id, its address, so only a platform that doesn't would reach it.
 * - Otherwise the watch coming in range is the one connected next, with its own name. Also when
 *   its own session runs already, a second presence event for it mustn't take the name away.
 *
 * @param hasNotice A watch has a notification.
 * @param sessionIds [Watch.id]s of the watches with a background session running.
 * @param connectedIds [Watch.id]s of the connected watches.
 * @param connecting [Watch.id]s of the watches connecting.
 * @param incomingName The advertised name of the watch coming in range.
 * @param incomingId The [Watch.id] of the watch coming in range.
 */
fun backgroundSyncNotice(
	hasNotice: Boolean,
	sessionIds: Set<String>,
	connectedIds: Set<String>,
	connecting: Set<String>,
	incomingName: String?,
	incomingId: String?,
): BackgroundSyncNotice {
	val busy = if (incomingId == null) {
		sessionIds.isNotEmpty() || connectedIds.isNotEmpty() || connecting.isNotEmpty()
	} else {
		incomingId in connectedIds || incomingId in connecting
	}
	return when {
		hasNotice -> BackgroundSyncNotice.KeepCurrent
		busy -> BackgroundSyncNotice.Connected(null, null)
		else -> BackgroundSyncNotice.Connected(incomingName, incomingId)
	}
}
