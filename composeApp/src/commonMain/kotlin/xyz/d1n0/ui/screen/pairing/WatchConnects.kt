package xyz.d1n0.ui.screen.pairing

/**
 * The connects started from the pairing list, by [xyz.d1n0.lib.model.Watch.id], so the user can
 * cancel one that hangs. Not a background sync's, which times out by itself.
 *
 * Only used from the main thread, like the view model that owns it.
 *
 * @param onChanged Called with the ids of the watches with a connect to cancel, each time they change.
 */
internal class WatchConnects(private val onChanged: (Set<String>) -> Unit) {
	private class Connect(val id: String, val cancel: () -> Unit)

	// a list, a watch picked again while its connect hangs has two: the second waits for the first
	private val running = mutableListOf<Connect>()

	/**
	 * Runs [connect] for the watch [id], which [cancel] with that id ends through [onCancel].
	 *
	 * @param onCancel Cancels the coroutine [connect] runs in.
	 */
	suspend fun <T> run(id: String, onCancel: () -> Unit, connect: suspend () -> T): T {
		val entry = Connect(id, onCancel)
		running += entry
		publish()
		try {
			return connect()
		} finally {
			// gone already if it was cancelled
			if (running.remove(entry)) publish()
		}
	}

	/**
	 * Cancels every connect of the watch [id], if any. They can't be cancelled again: the watch
	 * may still be disconnecting, which isn't cut short.
	 */
	fun cancel(id: String) {
		val cancelled = running.filter { it.id == id }
		if (cancelled.isEmpty()) return
		running.removeAll(cancelled)
		publish()
		cancelled.forEach { it.cancel() }
	}

	private fun publish() = onChanged(running.map { it.id }.toSet())
}
