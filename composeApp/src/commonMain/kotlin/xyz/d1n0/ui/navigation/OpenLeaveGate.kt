package xyz.d1n0.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Asks before a request from outside, e.g. a tap on a watch's notification, replaces watch
 * screens that have unsaved changes, the same question as back. [confirmId] is the watch to open
 * once the user leaves, null while nothing is asked.
 *
 * @param pendingId the watch id of the open request not handled yet, see
 * [xyz.d1n0.sync.WatchOpenRequests.pendingId]
 * @param isReady whether the watch with the given id is connected and ready to open
 * @param open opens the watch's screens, leaving the ones that are open
 */
class OpenLeaveGate(
	private val pendingId: () -> String?,
	private val isReady: (String) -> Boolean,
	private val open: (String) -> Unit,
) {
	var confirmId by mutableStateOf<String?>(null)
		private set

	/**
	 * Handles a watch that is ready to open. It opens at once unless it [replacesScreens] that are
	 * open and hold [unsavedTabs], then it asks and waits for the answer. The same watch's
	 * screens, as they are, are never replaced, so never asked about.
	 */
	fun onOpen(watchId: String, replacesScreens: Boolean, unsavedTabs: List<String>, screensOpen: Boolean) {
		confirmId = null
		if (replacesScreens && unsavedTabs.isNotEmpty() && screensOpen) confirmId = watchId else open(watchId)
	}

	/** The user chose to leave the screens for the watch [watchId] that was asked about. */
	fun onLeave(watchId: String) {
		// an answer to a question a newer request replaced may arrive before the dialog is gone,
		// it must not open the older watch over the newer request
		val current = confirmId == watchId && pendingId() == null
		confirmId = null
		// the watch may have disconnected while the question was open: stay where the user is
		// rather than leave their screens for ones that close at once. Not closed for good: it may
		// still go between this check and its screens binding, which then close to the list with
		// the edits already left. Only possible once more than one watch can be Ready, keeping the
		// screens until the new ones are bound belongs to that work
		if (current && isReady(watchId)) open(watchId)
	}

	/** The user chose to stay: the request is dropped. */
	fun onStay() {
		confirmId = null
	}

	/**
	 * The question is no longer about anything, e.g. a newer request replaced the one it was
	 * asked about, or the screens were closed.
	 */
	fun drop() {
		confirmId = null
	}
}
