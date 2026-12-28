package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid
import xyz.d1n0.Log
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a session in a UIKit background task: a Bluetooth wake alone gives the app about 10 s, the
 * task around 30 s, neither guaranteed.
 *
 * Only compiled so far, never run on an iPhone.
 */
internal class BackgroundTaskRunner(private val log: Log) : AwakeRunner {
	private companion object {
		/** How long disconnecting may take once iOS wants the task to end, it ends the app if that takes too long. */
		val EXPIRED_TIMEOUT = 3.seconds
	}

	override suspend fun run(session: suspend () -> Unit, after: suspend () -> Unit) = coroutineScope {
		val work = launch(start = CoroutineStart.LAZY) { session() }
		val scope = this
		withContext(Dispatchers.Main) {
			val application = UIApplication.sharedApplication
			var task = UIBackgroundTaskInvalid
			fun end() {
				if (task == UIBackgroundTaskInvalid) return
				application.endBackgroundTask(task)
				task = UIBackgroundTaskInvalid
			}

			var expiry: Job? = null
			task = application.beginBackgroundTaskWithName("watch session") {
				log.w { "Background time is up, ending the session" }
				work.cancel()
				expiry = scope.launch(Dispatchers.Main) {
					delay(EXPIRED_TIMEOUT)
					end()
				}
			}
			try {
				work.join()
				after()
			} finally {
				// the scope waits for the work and the expiry, a cancelled one has to disconnect the watch first
				withContext(NonCancellable) {
					work.cancel()
					work.join()
					expiry?.cancel()
					end()
				}
			}
		}
	}
}
