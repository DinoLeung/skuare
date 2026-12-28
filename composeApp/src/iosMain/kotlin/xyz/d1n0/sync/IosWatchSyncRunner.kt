package xyz.d1n0.sync

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import xyz.d1n0.Log
import xyz.d1n0.kasio.connection.WatchPeripheral
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Runs [WatchSessionHandler.runBackground] on a watch that connected, the counterpart of Android's
 * WatchSyncService. The session connects through Kable, next to the connection that woke the app.
 *
 * Only compiled so far, never run on an iPhone.
 */
internal class IosWatchSyncRunner(
	private val watchSessionHandler: WatchSessionHandler,
	private val log: Log,
) {
	private companion object {
		val KABLE_TIMEOUT = 5.seconds
		val KABLE_POLL = 100.milliseconds
	}

	/** Creates Kable's CBCentralManager ahead of the first session, which then needn't wait for it. */
	suspend fun prepare(id: String) {
		peripheral(id)?.close()
	}

	/** @return false if the session failed. */
	suspend fun run(id: String): Boolean {
		val peripheral = peripheral(id)
		if (peripheral == null) {
			log.e { "Kable doesn't find watch $id, no background session" }
			return false
		}
		return watchSessionHandler.runBackground(peripheral) !is BackgroundSessionResult.Failed
	}

	/**
	 * The first use creates Kable's CBCentralManager, which finds no watch by its UUID until
	 * Bluetooth is reported on. Kable doesn't tell when that is, and a scan, which would wait for it,
	 * doesn't find a watch that is connected.
	 */
	@OptIn(ExperimentalUuidApi::class)
	private suspend fun peripheral(id: String): WatchPeripheral? = withTimeoutOrNull(KABLE_TIMEOUT) {
		var found: WatchPeripheral? = null
		while (found == null) {
			found = try {
				WatchPeripheral(Uuid.parse(id))
			} catch (_: NoSuchElementException) {
				delay(KABLE_POLL)
				null
			}
		}
		found
	}
}
