package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch

/**
 * What the ongoing connection notification shows when a paired watch comes in range, see
 * [backgroundSyncNotice].
 */
sealed interface BackgroundSyncNotice {
	/** Stays as it is, e.g. Syncing or Saving location. */
	data object KeepCurrent : BackgroundSyncNotice

	/**
	 * Connected, with this watch's name, null if it isn't known, and its [Watch.id] for the
	 * notification to open, null if there is none.
	 */
	data class Connected(val name: String?, val watchId: String?) : BackgroundSyncNotice
}

/**
 * Decides the notification for a background sync that is about to start, see
 * [BackgroundSyncNotice]. The service shows one every time, but a watch coming in range is ignored
 * or answered Busy while another one is being served, and mustn't relabel its notification:
 * - A session is running, and find phone isn't ringing: the notification stays as the session left
 *   it. Ringing has its own notification, which [Connected] keeps.
 * - A session is running while find phone rings, or a watch is connecting or connected, e.g. Ready
 *   on the paired watch list: [Connected] with the name it had.
 * - Only the demo watch is connected: [Connected] without a name. It has no notification of its own,
 *   but background sync leaves it alone like any connected watch, and the watch coming in range
 *   isn't connected then.
 * - Otherwise the watch coming in range is the one connected next, with its own name.
 *
 * @param connectedIds [Watch.id]s of the connected watches.
 * @param connecting [Watch.id]s of the watches connecting.
 * @param incomingName The advertised name of the watch coming in range.
 * @param incomingId The [Watch.id] of the watch coming in range.
 * @param lastName The name the connection notification last showed.
 * @param lastId The [Watch.id] the connection notification last showed.
 */
fun backgroundSyncNotice(
	sessionRunning: Boolean,
	ringing: Boolean,
	connectedIds: Set<String>,
	connecting: Set<String>,
	incomingName: String?,
	incomingId: String?,
	lastName: String?,
	lastId: String?,
): BackgroundSyncNotice {
	val otherConnected = connectedIds.any { it != Watch.DEMO_ID }
	val busy = sessionRunning || otherConnected || connecting.isNotEmpty()
	return when {
		sessionRunning && !ringing -> BackgroundSyncNotice.KeepCurrent
		busy -> BackgroundSyncNotice.Connected(lastName, lastId)
		// only the demo watch: it holds the watch coming in range off like any connected one, but has
		// no name to show, and the last name may be a watch that was let go for it
		connectedIds.isNotEmpty() -> BackgroundSyncNotice.Connected(null, null)
		else -> BackgroundSyncNotice.Connected(incomingName, incomingId)
	}
}
