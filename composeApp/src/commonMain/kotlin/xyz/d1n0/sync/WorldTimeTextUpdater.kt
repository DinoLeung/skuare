package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.d1n0.Log
import xyz.d1n0.lib.helper.runSuspendCatching
import kotlin.time.Duration.Companion.seconds

class WorldTimeTextUpdater(
	private val write: suspend () -> Unit,
	private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
	internal companion object {
		val SETTLE_TIME = 1.seconds
	}

	private val log = Log
	private val writing = Mutex()
	private var pending: Job? = null

	fun changed() {
		pending?.cancel()
		pending = scope.launch {
			delay(SETTLE_TIME)
			writing.withLock {
				withContext(NonCancellable) {
					runSuspendCatching { write() }
						.onFailure { log.e { "Failed to write the world time texts: ${it.message}" } }
				}
			}
		}
	}
}
