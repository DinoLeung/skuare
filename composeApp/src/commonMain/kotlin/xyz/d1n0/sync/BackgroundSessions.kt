package xyz.d1n0.sync

import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The background sessions the platform started, see [WatchSessionHandler.runBackground], at most one
 * per watch that has the watch. One that let its watch go may still save the phone's location: the
 * next press of the watch gets its own session beside it.
 *
 * @param scope Where the sessions run.
 * @param onEnded Called after a session ended and is no longer in [ids].
 * @param run Runs a session for a watch id. It calls `onLettingGo` before it disconnects the watch,
 *        and `onWatchReleased` once it let the watch go, a session that ends without calling that let
 *        it go too.
 */
internal class BackgroundSessions(
	private val scope: CoroutineScope,
	private val onEnded: () -> Unit,
	private val run: suspend (id: String, onLettingGo: () -> Unit, onWatchReleased: () -> Unit) -> Unit,
) {
	/**
	 * @property previous Completed once the session before it let the watch go, null if there was none
	 *           to wait for.
	 * @property lettingGo Completed once this session starts to disconnect the watch.
	 * @property released Completed once this session let the watch go.
	 */
	private class Session(
		val id: String,
		val previous: Job?,
		val lettingGo: CompletableJob = Job(),
		val released: CompletableJob = Job(),
	)

	// in the order they were started
	private val sessions = MutableStateFlow<List<Session>>(emptyList())

	/** The ids of the watches with a session running, also one that let its watch go. Any thread. */
	val ids: Set<String> get() = sessions.value.mapTo(mutableSetOf()) { it.id }

	/**
	 * Starts a session for a watch that wants to connect. Not reentrant: call it from one thread, the
	 * main thread on Android.
	 *
	 * The platform can report a watch more than once for one connection, so it is ignored while a
	 * session has the watch. Not once that session disconnects the watch: it is a new press then, its
	 * session waits until the watch is let go.
	 *
	 * @return Whether a session was started.
	 */
	fun start(id: String): Boolean {
		val latest = sessions.value.lastOrNull { it.id == id }
		val hasWatch = latest?.released?.isActive == true
		// also one that still waits for the session before it, it handles this press already
		if (hasWatch && latest.lettingGo.isActive) return false
		val session = Session(id, previous = latest?.released?.takeIf { hasWatch })
		// added before it starts: a session that ends at once removes itself
		sessions.update { it + session }
		scope.launch {
			try {
				session.previous?.join()
				run(id, { session.lettingGo.complete() }, { session.released.complete() })
			} finally {
				session.released.complete()
				sessions.update { it - session }
				onEnded()
			}
		}
		return true
	}
}
