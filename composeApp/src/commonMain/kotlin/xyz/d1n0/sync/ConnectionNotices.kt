package xyz.d1n0.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/** What a watch's ongoing notification says. */
enum class NoticeStatus {
	Connected,
	Syncing,

	/** The watch is let go and the phone's location is still being read. */
	SavingLocation,
}

/**
 * One watch's ongoing notification.
 *
 * @param watchId The [xyz.d1n0.kasio.model.Watch.id] it opens when tapped, and its key here.
 * @param notificationId Its own notification id, the same for the watch every time it has one.
 * @param name The watch's name for [NoticeStatus.Connected], null if it isn't known.
 * @param connected Whether the watch is still connected. One that isn't keeps its notification
 *        until [ConnectionNotices.dropEnded], e.g. for a background session to finish with it.
 * @param connection The connection it was started for, or the session's that made it to show Saving
 *        location, see [WatchConnectionNotifier.connectionStarted]. Null only for one made by hand,
 *        which no connection can end or update.
 */
data class ConnectionNotice(
	val watchId: String,
	val notificationId: Int,
	val name: String?,
	val status: NoticeStatus,
	val connected: Boolean,
	val connection: Any? = null,
)

/**
 * The ongoing notifications of the watch connections, one per watch, and which of them the
 * foreground service shows as its own. Only the bookkeeping: the platform posts them.
 *
 * Safe to call from any thread: the notifier is called from the sessions' threads and the service
 * reads this on the main thread.
 *
 * @param firstNotificationId The id of the first watch seen, the next ones follow it. Ids are never
 *        shared by two watches, unlike ones made from the watch id, and a watch keeps its id.
 */
class ConnectionNotices(private val firstNotificationId: Int = 2) {
	private data class State(
		val notices: List<ConnectionNotice> = emptyList(),
		val ids: Map<String, Int> = emptyMap(),
	)

	private val state = MutableStateFlow(State())

	/** The notifications in the order the watches were first seen. */
	val all: List<ConnectionNotice> get() = state.value.notices

	operator fun get(watchId: String): ConnectionNotice? = all.firstOrNull { it.watchId == watchId }

	/** Whether [watchId] has a notification and its watch is connected. */
	fun isConnected(watchId: String): Boolean = this[watchId]?.connected == true

	/** Whether any watch with a notification is connected. */
	fun hasConnected(): Boolean = all.any { it.connected }

	/**
	 * A connection started, with its best known [name]. Replaces what the watch showed before, and
	 * belongs to [connection] from now on: only its end ends the notice, see [ended].
	 */
	fun started(watchId: String, name: String?, connection: Any): ConnectionNotice =
		change(watchId) { _, id ->
			ConnectionNotice(watchId, id, name, NoticeStatus.Connected, connected = true, connection = connection)
		}!!

	/**
	 * Back to Connected, with the [name] the watch has now.
	 *
	 * @param connection What [started] was given, compared by identity.
	 * @return The notice to show, null if the watch isn't connected, e.g. when an update queued
	 *         before it disconnected comes after, which mustn't post a notification nothing removes.
	 *         Null too if the notice belongs to another connection, a late update of an earlier one.
	 */
	fun connected(watchId: String, name: String?, connection: Any): ConnectionNotice? =
		change(watchId) { old, _ ->
			old?.takeIf { it.connected && it.connection === connection }?.copy(name = name, status = NoticeStatus.Connected)
		}

	/** Syncing. Null if the watch isn't connected or the notice is another connection's, see [connected]. */
	fun syncing(watchId: String, connection: Any): ConnectionNotice? =
		change(watchId) { old, _ ->
			old?.takeIf { it.connected && it.connection === connection }?.copy(status = NoticeStatus.Syncing)
		}

	/**
	 * Saving location of [connection], for a watch that disconnected already. Keeps its notification,
	 * or gives it one if it had none, until [dropEnded]. The notice is [connection]'s from then on, so
	 * its end still finds it, or finds it ended already if that came after this: the notice is ended here
	 * too, the watch is let go when this is asked.
	 *
	 * Only the notice's own connection may change it: the location work belongs to the session of
	 * [connection], and a late call after another connection of the watch started, or started and
	 * ended, leaves what that one shows.
	 *
	 * @param connection What [started] was given, compared by identity. Null if the session never
	 *        connected: only a notice that ended already changes then, e.g. its failed attempt's.
	 * @return The notice to show, null if it belongs to another connection.
	 */
	fun savingLocation(watchId: String, connection: Any?): ConnectionNotice? =
		change(watchId) { old, id ->
			when {
				connection == null -> old?.takeIf { !it.connected }?.copy(status = NoticeStatus.SavingLocation)
				old == null ->
					ConnectionNotice(watchId, id, null, NoticeStatus.SavingLocation, connected = false, connection = connection)
				old.connection !== connection -> null
				// not reported as ended yet: the session let the watch go, and the registry reports it a moment
				// after it dropped it. The end that comes then finds it ended already
				else -> old.copy(connected = false, status = NoticeStatus.SavingLocation)
			}
		}

	/**
	 * [connection] of the watch disconnected or its connection attempt failed. Its notification
	 * stays as it was until [dropEnded].
	 *
	 * Only the notice's own connection ends it. An end that comes late, after another connection of
	 * the same watch started, is for a connection that is gone and changes nothing.
	 *
	 * @param connection What [started] was given, compared by identity.
	 * @return Whether it ended a connected notice. False for a watch that isn't connected, which is
	 *         ended again, e.g. after the failure that ended it, and for a [connection] that isn't
	 *         the notice's current one.
	 */
	fun ended(watchId: String, connection: Any): Boolean {
		val before = state.getAndUpdate { current ->
			current.copy(notices = current.notices.map {
				if (it.watchId == watchId && it.connection === connection) it.copy(connected = false) else it
			})
		}
		return before.notices.any { it.watchId == watchId && it.connection === connection && it.connected }
	}

	/** Removes the notifications of watches that aren't connected. @return The ones removed. */
	fun dropEnded(): List<ConnectionNotice> {
		val before = state.getAndUpdate { current ->
			current.copy(notices = current.notices.filter { it.connected })
		}
		return before.notices.filter { !it.connected }
	}

	/**
	 * Removes [watchId]'s notification outright, for a connection that never got to show one, e.g.
	 * the platform refused to start the service. Unlike [ended] nothing is left for [dropEnded].
	 */
	fun discard(watchId: String) {
		state.update { current -> current.copy(notices = current.notices.filter { it.watchId != watchId }) }
	}

	/**
	 * Puts [notice] back as it was, for a connection that failed to start after [started] replaced it.
	 */
	fun restore(notice: ConnectionNotice) {
		state.update { current ->
			current.copy(notices = current.notices.map { if (it.watchId == notice.watchId) notice else it })
		}
	}

	/**
	 * A connection failed to start after [started] replaced the notice of [watchId], which was
	 * [previous]: the platform refused to show it. Takes it back to [previous], or removes it if there
	 * was none.
	 *
	 * A connect that replaces a watch lets its connection go before it starts, and reports no end for it,
	 * so a [previous] that is still connected is of a connection that is gone. It is ended here, nothing
	 * else would, and what shows it is told by the return value.
	 *
	 * @return Whether a connected notice was ended, as [ended] does.
	 */
	fun failedStart(watchId: String, previous: ConnectionNotice?): Boolean {
		if (previous == null) {
			discard(watchId)
			return false
		}
		restore(previous)
		return previous.connection?.let { ended(watchId, it) } == true
	}

	/**
	 * Decides what happens to the notifications of the watches that disconnected, after one did or a
	 * background session ended. Drops them unless a session is running: it may still need the one of
	 * its watch, e.g. for Saving location, until it ends. Asked again then, a session that replaced
	 * the one that ended keeps them too.
	 *
	 * @param sessionRunning A background session is running.
	 * @param ringing Find phone is ringing.
	 * @param foregroundNotificationId The id the service is foreground with, null if it isn't yet,
	 *        e.g. it was just created by a start that is not a foreground one. It is never refreshed
	 *        then: showing the notifications would make it foreground, which the app may not do from
	 *        the background. What is left to show waits for the next foreground start.
	 */
	fun releaseEnded(sessionRunning: Boolean, ringing: Boolean, foregroundNotificationId: Int?): NoticeRelease {
		val foreground = foregroundNotificationId != null
		if (sessionRunning) {
			// nothing dropped, but the foreground one still moves to a watch that is connected
			return NoticeRelease(refresh = foreground && hasConnected(), cancel = emptyList())
		}
		val dropped = dropEnded()
		val refresh = foreground && (all.isNotEmpty() || ringing)
		// With nothing left to show the one the service is foreground with stays until it stops, a
		// foreground notification can't be cancelled. Else it moves on, and every dropped one goes.
		return NoticeRelease(
			refresh = refresh,
			cancel = if (refresh) dropped else dropped.filter { it.notificationId != foregroundNotificationId },
		)
	}

	/**
	 * Which notification the foreground service shows as its own, null if there is none. It stays
	 * with [current] while that watch is connected, so it doesn't change when another one connects.
	 * It moves to a connected watch's when [current]'s ended, and only then to one that isn't,
	 * which a session still needs the service for.
	 */
	fun foreground(current: String?): ConnectionNotice? {
		val notices = all
		return notices.firstOrNull { it.watchId == current && it.connected }
			?: notices.firstOrNull { it.connected }
			?: notices.firstOrNull { it.watchId == current }
			?: notices.firstOrNull()
	}

	private fun change(
		watchId: String,
		transform: (old: ConnectionNotice?, id: Int) -> ConnectionNotice?,
	): ConnectionNotice? {
		var changed = false
		val after = state.updateAndGet { current ->
			val old = current.notices.firstOrNull { it.watchId == watchId }
			val id = current.ids[watchId] ?: (firstNotificationId + current.ids.size)
			val new = transform(old, id)
			changed = new != null
			when {
				new == null -> current
				old == null -> State(current.notices + new, current.ids + (watchId to id))
				else -> current.copy(notices = current.notices.map { if (it.watchId == watchId) new else it })
			}
		}
		return if (changed) after.notices.firstOrNull { it.watchId == watchId } else null
	}
}

/**
 * What the service does after [ConnectionNotices.releaseEnded].
 *
 * @param refresh Show the notifications again, the foreground one moves to another.
 * @param cancel The notifications to take down, after the refresh so the foreground one has moved
 *        first.
 */
data class NoticeRelease(val refresh: Boolean, val cancel: List<ConnectionNotice>)
