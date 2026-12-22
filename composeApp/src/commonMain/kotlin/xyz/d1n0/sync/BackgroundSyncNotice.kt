package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch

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
 * [BackgroundSyncNotice]. The service shows one every time, but a watch coming in range is ignored
 * or answered Busy while another one is being served, and mustn't relabel anyone's notification:
 * - A watch has a notification already: [KeepCurrent].
 * - Otherwise another watch has a session running, or any watch is connecting or connected, e.g.
 *   only the demo watch, which has no notification of its own: [Connected] without a name, the
 *   watch coming in range isn't the one connected then.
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
	val busy = sessionIds.any { it != incomingId } || connectedIds.isNotEmpty() || connecting.isNotEmpty()
	return when {
		hasNotice -> BackgroundSyncNotice.KeepCurrent
		busy -> BackgroundSyncNotice.Connected(null, null)
		else -> BackgroundSyncNotice.Connected(incomingName, incomingId)
	}
}
