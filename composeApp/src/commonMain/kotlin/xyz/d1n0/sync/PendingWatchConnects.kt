package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import xyz.d1n0.Log
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/**
 * The connections that wake the app, apart from the ones the sessions use: connect requests that
 * wait, without a time limit, until the watch advertises. Ids are [xyz.d1n0.lib.model.Watch.id]s.
 */
internal interface WatchLinks {
	/**
	 * Starts waiting for the watch, once Bluetooth is on. Does nothing if it waits already, or if
	 * the watch is connected here.
	 *
	 * @throws IllegalStateException If the platform doesn't know the watch.
	 */
	suspend fun arm(id: String)

	/** Waits until the armed watch connects. False if the wait ended without it, e.g. Bluetooth went off. */
	suspend fun awaitConnected(id: String): Boolean

	/** Stops waiting for the watch, or drops its connection here, and returns once it is dropped. */
	suspend fun release(id: String)
}

/** Keeps the app running for a session the watch woke it for. */
internal fun interface AwakeRunner {
	/**
	 * @param session Cancelled if the platform wants the app to stop before it is done.
	 * @param after Runs after [session], also after a cancelled one. Has to be quick.
	 */
	suspend fun run(session: suspend () -> Unit, after: suspend () -> Unit)
}

/**
 * Waits for each paired watch to connect, runs a background session on it, then waits for it
 * again, for a platform where the app itself has to ask for every wake (iOS).
 *
 * @param held Ids of the watches connecting or connected for a session or the app, see
 *        [xyz.d1n0.lib.connection.WatchConnectionManager]. A watch isn't waited for meanwhile: it
 *        is connected already, so the wait would end at once, over and over.
 * @param runSession Runs the background session on a watch, false if it failed.
 */
internal class PendingWatchConnects(
	private val links: WatchLinks,
	private val held: Flow<Set<String>>,
	private val awake: AwakeRunner,
	private val scope: CoroutineScope,
	private val runSession: suspend (id: String) -> Boolean,
) {
	private companion object {
		/** Between a failed attempt and the next one, or its session, so a watch that keeps failing isn't tried nonstop. */
		val RETRY_DELAY = 1.seconds

		/** How long after a session may take, e.g. Bluetooth went off and [WatchLinks.arm] waits for it. */
		val REARM_TIMEOUT = 4.seconds
	}

	private val log = Log
	private val lock = Mutex()
	private val waits = mutableMapOf<String, Job>()

	/** Starts waiting for the watch [id]. Does nothing if it is waited for already. */
	suspend fun start(id: String) = lock.withLock {
		if (waits[id]?.isActive != true) waits[id] = scope.launch { waitFor(id) }
	}

	/** Stops waiting for the watch [id], so it no longer wakes the app. A session running on it is cancelled. */
	suspend fun stop(id: String) = lock.withLock {
		waits.remove(id)?.cancel()
		links.release(id)
	}

	private suspend fun waitFor(id: String) {
		var failed = false
		while (currentCoroutineContext().isActive) {
			try {
				held.first { id !in it }
				links.arm(id)
				if (!links.awaitConnected(id)) {
					delay(RETRY_DELAY)
					continue
				}
				runAndRearm(id) {
					// here and not before waiting again: a session that ran out of time has none left to wait
					if (failed) delay(RETRY_DELAY)
					failed = true
					failed = !runAndLetGo(id)
				}
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				log.e { "Failed to wait for watch $id: ${e.message}" }
				delay(RETRY_DELAY)
			}
		}
	}

	private suspend fun runAndRearm(id: String, session: suspend () -> Unit) {
		awake.run(
			session = session,
			// still kept awake: suspended before the watch is waited for again, the app would miss it
			after = {
				withTimeoutOrNull(REARM_TIMEOUT) {
					links.release(id)
					// one kept for the app, or connected by it, is waited for once it is let go
					if (id !in held.first()) links.arm(id)
				}
			},
		)
	}

	/**
	 * Runs the session, and drops our own connection as soon as the session let the watch go. The
	 * watch stays connected as long as one of the two holds it, and a session can go on without the
	 * watch, e.g. for the phone's location. Not before: nothing shows yet that the session's
	 * connection survives dropping ours.
	 */
	private suspend fun runAndLetGo(id: String): Boolean = coroutineScope {
		val letGo = launch {
			held.first { id in it }
			held.first { id !in it }
			links.release(id)
		}
		try {
			runSession(id)
		} finally {
			letGo.cancel()
		}
	}
}
