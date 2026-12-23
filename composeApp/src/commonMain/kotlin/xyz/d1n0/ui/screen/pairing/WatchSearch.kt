package xyz.d1n0.ui.screen.pairing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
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
 * @param connect Connects and pairs the watch found, returns once that is done.
 * @param onSearching Called with true when the search starts, false once it is stopped or done.
 */
internal class WatchSearch<A>(
	private val scope: CoroutineScope,
	private val advertisements: () -> Flow<A>,
	private val isHeld: (A) -> Boolean,
	private val connect: suspend (A) -> Unit,
	private val onSearching: (Boolean) -> Unit,
) {
	private var job: Job? = null

	// whether [job] is still scanning, not yet connecting the watch it found
	private var isScanning = false

	fun start() {
		isScanning = true
		job = scope.launch {
			onSearching(true)
			// TODO: what if there are more than 1 peripheral found
			val found = advertisements().filter { !isHeld(it) }.firstOrNull()
			isScanning = false
			found?.let {
				connect(it)
				stop()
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
	 * another watch is opened meanwhile: cancelling it would drop a watch the user is pairing.
	 */
	fun stopScanning() {
		if (isScanning) stop()
	}
}
