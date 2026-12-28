package xyz.d1n0.ui.screen.pairing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The search for a new watch on the pairing list: scans for the first advertisement of a watch
 * that isn't held, then connects it.
 *
 * @param A What the scan finds, an advertisement.
 * @param advertisements The scan, started when the search starts.
 * @param isHeld Whether the watch behind an advertisement is connected, connecting or being let
 *        go already. It is skipped: connecting it again would replace its live connection. Asked
 *        for each advertisement, so a watch connected during the scan is skipped too.
 * @param connect Connects and pairs the watch found, returns once that is done. It must not
 *        throw: report what goes wrong another way, as the caller does. False if the watch
 *        turned out to be held, it isn't connected again and the search keeps scanning. [isHeld]
 *        only knows what is held when the advertisement arrives, another connect may hold the watch
 *        by the time it is this one's turn.
 * @param onFailure Called with what the scan threw, e.g. Bluetooth turned off. The search is over then.
 * @param onSearching Called with true when the search starts, false once it is stopped or done.
 */
internal class WatchSearch<A>(
	private val scope: CoroutineScope,
	private val advertisements: () -> Flow<A>,
	private val isHeld: (A) -> Boolean,
	private val connect: suspend (A) -> Boolean,
	private val onFailure: (Throwable) -> Unit,
	private val onSearching: (Boolean) -> Unit,
) {
	private var job: Job? = null

	// whether [job] is still scanning, not yet connecting the watch it found
	private var isScanning = false

	// [stopScanning] came while the watch found was connecting: no new scan once that is over
	private var scanStopRequested = false

	/** Starts the search, unless one is running: two scans would leave one that [stop] never cancels. */
	fun start() {
		if (job?.isActive == true) return
		scanStopRequested = false
		isScanning = true
		job = scope.launch {
			onSearching(true)
			while (true) {
				// TODO: what if there are more than 1 peripheral found
				val found = try {
					advertisements().filter { !isHeld(it) }.firstOrNull()
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					onFailure(e)
					null
				}
				isScanning = false
				// the scan failed or ended without a watch, there is nothing to stop but the state
				if (found == null) return@launch onSearching(false)
				val connected = connect(found)
				// stopped meanwhile, e.g. the connect ended its pairing in NonCancellable: [job] may be
				// a new search by now, which stop() would cancel
				if (!isActive) return@launch
				if (connected) return@launch stop()
				// held after all: scan on, unless the scan was stopped meanwhile, e.g. for another
				// watch opened over the list
				if (scanStopRequested) return@launch onSearching(false)
				isScanning = true
			}
		}
	}

	/** Stops the search, also while it connects the watch it found. */
	fun stop() {
		isScanning = false
		job?.cancel()
		onSearching(false)
	}

	/**
	 * Stops the search while it scans. A connect of the watch it found carries on, e.g. when
	 * another watch is opened meanwhile: cancelling it would drop a watch the user is pairing. The
	 * search doesn't scan again after it, should that watch be held after all.
	 */
	fun stopScanning() {
		if (isScanning) stop() else if (job?.isActive == true) scanStopRequested = true
	}
}
