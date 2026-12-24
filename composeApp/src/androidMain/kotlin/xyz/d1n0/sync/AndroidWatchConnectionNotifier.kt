package xyz.d1n0.sync

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Keeps every watch's ongoing notification aligned with the shared connection lifecycle, see
 * [WatchNotifications.notices].
 *
 * The updates are posted to the main thread, where [WatchSyncService] reacts to find phone's
 * ringing, so each one runs wholly before or after that reaction: checked and posted before it,
 * the ringing notification replaces the update, checked after it, the update waits. Checked on the
 * session's thread instead, an update could pass the check just before the ringing starts and
 * replace the ringing notification, the one with Stop.
 *
 * @param isRinging Whether find phone rings, its notification is shown then and these updates
 *        wait, see [WatchSyncService]. What each notification should show is still kept for when
 *        the ringing stops.
 */
class AndroidWatchConnectionNotifier(
	context: Context,
	private val isRinging: () -> Boolean = { false },
) : WatchConnectionNotifier {
	private val applicationContext = context.applicationContext
	private val mainThread = Handler(Looper.getMainLooper())

	// read on the main thread too, see showConnected
	private val notices = WatchNotifications.notices

	override fun connectionStarted(watchId: String, name: String?, connection: Any) {
		val previous = notices[watchId]
		notices.started(watchId, name, connection)
		try {
			WatchSyncService.showConnected(applicationContext, watchId, name)
		} catch (e: Throwable) {
			// The platform refused to start the service, e.g. the app may not start one from the
			// background. The connect fails and never ends this connection, a later start of the
			// service would show a notification for a watch that never connected. One the watch had
			// before this start is still posted and still needs its notice.
			if (previous == null) {
				notices.discard(watchId)
			} else {
				notices.restore(previous)
				// A connect that replaces a watch let its connection go before this start, and reported no
				// end: the notice is of a connection that is gone, and nothing else would end it. It stays
				// as it was if that notice wasn't connected.
				previous.connection?.let { replaced ->
					runCatching { connectionEnded(watchId, replaced) }.onFailure(e::addSuppressed)
				}
			}
			throw e
		}
	}

	override fun connectionNameUpdated(watchId: String, name: String?, connection: Any) =
		showConnected(watchId, name, connection)

	override fun timeSyncStarted(watchId: String, connection: Any) {
		mainThread.post {
			val notice = notices.syncing(watchId, connection) ?: return@post
			if (WatchSyncService.isRunning && !isRinging()) WatchNotifications.update(applicationContext, notice)
		}
	}

	override fun timeSyncFinished(watchId: String, name: String?, connection: Any) =
		showConnected(watchId, name, connection)

	override fun connectionEnded(watchId: String, connection: Any) {
		// the service ends this watch's notification, and its own if it was the one. A connection
		// that isn't the notice's current one ends nothing
		if (notices.ended(watchId, connection)) WatchSyncService.connectionEnded(applicationContext)
	}

	// Not gated on the watch being connected: it disconnected already. WatchSyncService keeps
	// running, with this notification, until the background session that calls this ends. Gated on
	// the service running instead: posted after it stopped, the ongoing notification would stay
	// with nothing to remove it.
	override fun savingLocation(watchId: String, connection: Any) {
		mainThread.post {
			if (!WatchSyncService.isRunning) return@post
			val notice = notices.savingLocation(watchId, connection) ?: return@post
			if (!isRinging()) WatchNotifications.update(applicationContext, notice)
		}
	}

	/**
	 * Updates the notice whatever the service does, and posts only while it runs: the next start shows
	 * what the notices say. An update queued just before the watch
	 * disconnected, or after the service stopped, mustn't post an ongoing notification nothing removes.
	 */
	private fun showConnected(watchId: String, name: String?, connection: Any) {
		mainThread.post {
			val notice = notices.connected(watchId, name, connection) ?: return@post
			if (WatchSyncService.isRunning && !isRinging()) WatchNotifications.update(applicationContext, notice)
		}
	}
}
