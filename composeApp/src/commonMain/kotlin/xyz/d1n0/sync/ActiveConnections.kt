package xyz.d1n0.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/**
 * The [xyz.d1n0.lib.model.Watch.id]s of the connections a [WatchConnectionNotifier] shows, so it
 * tells when the last one ended. Safe to call from any thread: the notifier is called from the
 * sessions' threads and reads this on the main thread.
 */
class ActiveConnections {
	private val ids = MutableStateFlow<Set<String>>(emptySet())

	/** Whether any connection is active. */
	val isEmpty: Boolean get() = ids.value.isEmpty()

	/** Adds [watchId], nothing changes if it is already active. */
	fun started(watchId: String) = ids.update { it + watchId }

	/** Whether [watchId] is active. */
	operator fun contains(watchId: String): Boolean = watchId in ids.value

	/**
	 * Removes [watchId].
	 *
	 * @return Whether it was active and the last one, so no connection is left. False for an id
	 *         that wasn't active, which is ended again, e.g. after the failure that ended it.
	 */
	fun ended(watchId: String): Boolean {
		val before = ids.getAndUpdate { it - watchId }
		return watchId in before && before.size == 1
	}
}
