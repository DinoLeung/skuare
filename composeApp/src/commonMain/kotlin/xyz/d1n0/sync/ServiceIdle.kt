package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch

/**
 * Whether the background sync service has nothing left to show or serve, and can stop: no
 * background session, no ringing, no watch connection and none connecting. A watch connecting
 * counts as a connection, e.g. one the app connects while it lets a kept watch go. The demo watch
 * isn't one, it has no notification.
 *
 * @param sessionRunning A background session is running.
 * @param ringing Find phone is ringing.
 * @param connectionActive Some watch's notification is connected, see [ConnectionNotices.hasConnected].
 * @param connectedIds [Watch.id]s of the connected watches.
 * @param connecting [Watch.id]s of the watches connecting.
 */
fun isServiceIdle(
	sessionRunning: Boolean,
	ringing: Boolean,
	connectionActive: Boolean,
	connectedIds: Set<String>,
	connecting: Set<String>,
): Boolean =
	!sessionRunning && !ringing &&
		(!connectionActive || connectedIds.all { it == Watch.DEMO_ID }) &&
		connecting.isEmpty()
