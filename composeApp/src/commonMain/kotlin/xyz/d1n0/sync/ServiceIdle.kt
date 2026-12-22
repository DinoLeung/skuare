package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch

/**
 * Whether the background sync service has nothing left to show or serve, and can stop: no
 * background session, no ringing, no watch connection and none connecting. A watch connecting
 * counts as a connection, e.g. one the app connects while it lets a kept watch go. The demo watch
 * isn't one, it has no notification.
 *
 * @param sessionIds [Watch.id]s of the watches with a background session running. A kept watch has
 *        none, its session ends when the watch is left connected.
 * @param ringing Find phone is ringing.
 * @param connectionActive Some watch's notification is connected, see [ConnectionNotices.hasConnected].
 * @param connectedIds [Watch.id]s of the connected watches.
 * @param connecting [Watch.id]s of the watches connecting.
 */
fun isServiceIdle(
	sessionIds: Set<String>,
	ringing: Boolean,
	connectionActive: Boolean,
	connectedIds: Set<String>,
	connecting: Set<String>,
): Boolean =
	sessionIds.isEmpty() && !ringing &&
		(!connectionActive || connectedIds.all { it == Watch.DEMO_ID }) &&
		connecting.isEmpty()
