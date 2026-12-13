package xyz.d1n0.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the foreground-service notification aligned with the shared connection lifecycle.
 *
 * The updates are posted to the main thread, where [WatchSyncService] reacts to find phone's
 * ringing, so each one runs wholly before or after that reaction: checked and posted before it,
 * the ringing notification replaces the update, checked after it, the update waits. Checked on the
 * session's thread instead, an update could pass the check just before the ringing starts and
 * replace the ringing notification, the one with Stop.
 *
 * @param isRinging Whether find phone rings, its notification is shown then and these updates
 *        wait, see [WatchSyncService]. The name is still kept for when the ringing stops.
 */
class AndroidWatchConnectionNotifier(
	context: Context,
	private val isRinging: () -> Boolean = { false },
) : WatchConnectionNotifier {
	private val applicationContext = context.applicationContext
	private val mainThread = Handler(Looper.getMainLooper())

	// the ids of the watches whose connection is active, read on the main thread and the sessions' threads
	private val activeConnections: MutableSet<String> = ConcurrentHashMap.newKeySet()

	override fun connectionStarted(watchId: String, name: String?) {
		activeConnections += watchId
		WatchSyncService.showConnected(applicationContext, name)
	}

	override fun connectionNameUpdated(watchId: String, name: String?) = showConnected(watchId, name)

	override fun timeSyncStarted(watchId: String) {
		mainThread.post {
			if (watchId in activeConnections && !isRinging()) WatchNotifications.updateSyncing(applicationContext)
		}
	}

	override fun timeSyncFinished(watchId: String, name: String?) = showConnected(watchId, name)

	override fun connectionEnded(watchId: String) {
		if (!activeConnections.remove(watchId)) return
		// one notification and one service state for now, they end with the last connection
		if (activeConnections.isNotEmpty()) return
		WatchSyncService.connectionEnded(applicationContext)
	}

	// Not gated on activeConnections: the watch disconnected already. WatchSyncService keeps
	// running, with this notification, until the background session that calls this ends. Gated on
	// the service running instead: posted after it stopped, the ongoing notification would stay
	// with nothing to remove it. [watchId] is unused until each watch has its own notification.
	override fun savingLocation(watchId: String) {
		mainThread.post {
			if (WatchSyncService.isRunning && !isRinging()) WatchNotifications.updateSavingLocation(applicationContext)
		}
	}

	/**
	 * activeConnections is read on the main thread too, an update queued just before the watch
	 * disconnected mustn't post an ongoing notification after the service stopped.
	 */
	private fun showConnected(watchId: String, name: String?) {
		mainThread.post {
			if (watchId !in activeConnections) return@post
			if (isRinging()) WatchNotifications.lastConnectedName = name
			else WatchNotifications.updateConnected(applicationContext, name)
		}
	}
}
