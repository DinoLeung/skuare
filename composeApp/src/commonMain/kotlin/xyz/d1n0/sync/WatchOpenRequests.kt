package xyz.d1n0.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What a request to open a watch came to, see [WatchOpenRequests.handle].
 */
sealed interface WatchOpenOutcome {
	/** The watch is [ConnectionStatus.Ready], open its screens. */
	data class Open(val watchId: String) : WatchOpenOutcome

	/**
	 * The watch is gone, e.g. it disconnected since the notification was shown. Show the list,
	 * unless the screens of another watch are open.
	 */
	data class ShowList(val watchId: String) : WatchOpenOutcome

	/**
	 * An [Open] the UI could not act on: the watch was no longer ready by the time it looked, see
	 * [WatchOpenRequests.declined]. Only seen on [WatchOpenRequests.outcomes], after the [Open] it
	 * answers, never handed to [WatchOpenRequests.handle]'s callback.
	 */
	data class Declined(val watchId: String) : WatchOpenOutcome
}

/**
 * The last request to open a watch's screens, e.g. a tap on its notification. Held until the UI
 * takes it and consumed once, so it survives the app starting cold with the request and doesn't
 * repeat when the activity or the screen is recreated. A newer request replaces an older one.
 *
 * Platforms feed it with [request], Android from a notification tap. The UI handles it with
 * [handle].
 */
class WatchOpenRequests {
	private val pending = MutableStateFlow<String?>(null)
	private val _outcomes = MutableSharedFlow<WatchOpenOutcome>(extraBufferCapacity = 16)

	/**
	 * Each outcome as it is handled, for whoever has to react to it at once, e.g. a search that
	 * must stop once a watch opens. A request that waits shows nothing until then.
	 */
	val outcomes: Flow<WatchOpenOutcome> = _outcomes.asSharedFlow()

	/**
	 * The watch id of the request not handled yet, null if none. A newer request shows here at
	 * once, also while it waits for its watch, for whoever has to drop what an older one started,
	 * e.g. a question asked about it.
	 */
	val pendingId: StateFlow<String?> = pending.asStateFlow()

	/**
	 * Reports that the UI declined the [WatchOpenOutcome.Open] of [watchId], or a tap on its card:
	 * it is not ready any more, and nothing opens. For whoever marked the list as opening for it.
	 */
	fun declined(watchId: String) {
		_outcomes.tryEmit(WatchOpenOutcome.Declined(watchId))
	}

	/** Asks to open the watch with [watchId], see [xyz.d1n0.kasio.model.Watch.id]. */
	fun request(watchId: String) {
		pending.value = watchId
	}

	/**
	 * Drops the pending request, also one still waiting, e.g. once the user opened a watch
	 * themselves: it mustn't open another over it later.
	 */
	fun cancel() {
		pending.value = null
	}

	/**
	 * Takes the pending request, waits for the watch's status to allow acting on it and hands
	 * [onOutcome] what to do, once. Never returns, collect it for as long as the UI can act.
	 *
	 * Only a [ConnectionStatus.Ready] watch opens. One [ConnectionStatus.Connecting] or
	 * [ConnectionStatus.Syncing] is waited for, a tap during a connect finds it so. One not in
	 * [connections] is gone, once it has stayed away for [goneAfter]: a notification is shown a
	 * moment before its connection starts, and a tap in between mustn't show the list. A request
	 * that arrives while another waits replaces it, [cancel] drops it, and one still waiting after
	 * [giveUpAfter] is dropped without an outcome: the user has moved on by then.
	 */
	@OptIn(ExperimentalCoroutinesApi::class) // transformLatest
	suspend fun handle(
		connections: Flow<List<WatchConnection>>,
		goneAfter: Duration = GONE_AFTER,
		giveUpAfter: Duration = GIVE_UP_AFTER,
		onOutcome: (WatchOpenOutcome) -> Unit,
	): Nothing {
		// a null cancels the request being waited for
		pending.collectLatest { id ->
			if (id == null) return@collectLatest
			val outcome = withTimeoutOrNull(giveUpAfter) {
				connections
					.map { list -> list.firstOrNull { it.id == id }?.status }
					// another watch changing mustn't restart the wait of one that is missing
					.distinctUntilChanged()
					.transformLatest { status ->
						when (status) {
							ConnectionStatus.Ready -> emit(WatchOpenOutcome.Open(id))
							null -> {
								delay(goneAfter)
								emit(WatchOpenOutcome.ShowList(id))
							}
							ConnectionStatus.Connecting, ConnectionStatus.Syncing -> Unit
						}
					}
					.first()
			}
			// consumed only if it is still this request, a newer one is handled on its own
			if (pending.compareAndSet(id, null)) {
				if (outcome != null) {
					_outcomes.tryEmit(outcome)
					onOutcome(outcome)
				}
			}
		}
		error("A StateFlow never completes")
	}

	companion object {
		/** How long a watch not connecting or connected may be missing before it counts as gone. */
		val GONE_AFTER = 3.seconds

		/** How long a request may wait for its watch to be Ready, e.g. a long session on it. */
		val GIVE_UP_AFTER = 60.seconds
	}
}
