package xyz.d1n0.lib.connection

import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Peripheral
import com.juul.kable.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.knownAdvertisedName
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.sync.WatchConnectionNotifier

/**
 * Owns the connection to the watch. It is the only place that creates or drops a [Watch], so the
 * UI and background sync never connect to a watch at the same time.
 *
 * @param scope Where each watch is awaited until it disconnects, a test scope in tests.
 */
class WatchConnectionManager(
	private val connectionNotifier: WatchConnectionNotifier = WatchConnectionNotifier.None,
	private val pairedWatchRepository: PairedWatchRepository? = null,
	scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
	private val log = Log

	private val slot = SingleConnectionSlot(
		scope = scope,
		disconnect = Watch::disconnect,
		awaitDisconnected = { watch -> watch.state.first { it is State.Disconnected } },
		close = Watch::close,
		onDisconnected = {
			connectionNotifier.connectionEnded()
			log.d { "Watch disconnected" }
		},
	)

	/**
	 * The connected watch, or null when no watch is connected.
	 */
	val watch: StateFlow<Watch?> = slot.value

	/**
	 * @return The connected watch.
	 * @throws IllegalStateException if no watch is connected.
	 */
	fun requireWatch(): Watch = slot.requireValue()

	/**
	 * Connects to [peripheral] and makes it the current watch.
	 *
	 * This function:
	 * 1. Disconnects and closes the current watch, if there is one.
	 * 2. Looks up the stored row of a paired watch by [Watch.idOf], for its name in case it isn't
	 *    known, and its custom model, like [connectIfIdle].
	 * 3. Connects to [peripheral]. It is closed if anything here fails or is cancelled.
	 * 4. Stores the watch in [watch].
	 * 5. Drops the watch from [watch] and closes it once it disconnects.
	 *
	 * @param peripheral The peripheral to connect to.
	 * @param advertisedName The name the watch advertised, e.g. in the scan that found it, null if
	 *        not known. The platform's name for the peripheral is used without it, then the stored
	 *        one, see [Watch.useStoredAdvertisedName].
	 * @return The connected watch.
	 */
	@OptIn(ExperimentalKableApi::class)
	suspend fun connect(peripheral: Peripheral, advertisedName: String? = null): Watch = try {
		slot.replace {
			val stored = try {
				pairedWatchRepository?.findByPeripheralId(Watch.idOf(peripheral))
			} catch (e: Throwable) {
				// replace doesn't report the end of the watch it let go, like in connectDemo, and no
				// new connection started, so the notification would still show it. Ended here, while
				// this call holds the slot: once it is let go, the notification may be another
				// connection's, e.g. a background sync's. connectPeripheral ends it itself if
				// connecting fails
				connectionNotifier.connectionEnded()
				throw e
			}
			connectPeripheral(
				peripheral = peripheral,
				advertisedName = advertisedName ?: peripheral.name,
				stored = stored,
			)
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. while waiting for the slot
		// or looking up the stored row. Closing it again does nothing. The notification is left
		// alone, the slot may already be another connection's
		peripheral.close()
		throw e
	}

	/**
	 * Like [connect], but with [Watch.demo], to try the app without a watch. It uses no Bluetooth
	 * and shows no connection notification. Background sync leaves it alone, like any connected
	 * watch, see [connectIfIdle].
	 *
	 * @return The connected demo watch.
	 */
	suspend fun connectDemo(): Watch = slot.replace {
		// the watch it replaced is released by replace, which doesn't report its end, and the demo
		// watch starts no connection to update the notification, so end it here
		connectionNotifier.connectionEnded()
		Watch.demo().also { it.connect() }
	}

	/**
	 * Like [connect], but leaves the current watch alone. Used by background sync, so it never
	 * takes over a watch the UI is connected to.
	 *
	 * @param peripheral The peripheral to connect to, closed if another watch is connected, or if
	 *        connecting fails or is cancelled.
	 * @param stored The watch's stored row, null if it isn't paired. Its advertised name is used
	 *        when the platform doesn't know the peripheral's name, which can happen when the
	 *        peripheral is made from an address, see [Watch.useStoredAdvertisedName], and its
	 *        [PairedWatch.customModel] is used for an unrecognised watch, so the watch gets the
	 *        right model either way.
	 * @return The connected watch, or null if another watch is already connected.
	 */
	@OptIn(ExperimentalKableApi::class)
	suspend fun connectIfIdle(peripheral: Peripheral, stored: PairedWatch? = null): Watch? = try {
		slot.connectIfIdle(
			onBusy = peripheral::close,
			connect = {
				connectPeripheral(
					peripheral = peripheral,
					advertisedName = peripheral.name,
					stored = stored,
				)
			},
		)
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. a background session timing
		// out while the app's connection holds the slot. Closing it again does nothing
		peripheral.close()
		throw e
	}

	@OptIn(ExperimentalKableApi::class)
	private suspend fun connectPeripheral(
		peripheral: Peripheral,
		advertisedName: String? = peripheral.name,
		stored: PairedWatch? = null,
	): Watch {
		val watch = Watch(
			peripheral = peripheral,
			advertisedName = advertisedName,
			customModel = stored?.customModel,
			storedAdvertisedName = stored?.knownAdvertisedName,
		)
		connectionNotifier.connectionStarted(initialNotificationName(stored, advertisedName))
		runCatching { watch.connect() }
			.onFailure {
				connectionNotifier.connectionEnded()
				watch.close()
			}
			.getOrThrow()
		return watch
	}

	/**
	 * Disconnects the current watch, if there is one. It is dropped from [watch] once disconnected.
	 */
	suspend fun disconnect() {
		slot.disconnect()
	}
}

/**
 * The name the connecting notification shows for a watch about to connect: the display name of
 * its stored row, found by [Watch.id] before connecting, else [advertisedName], the one the
 * platform or a scan gave. Null if neither is known.
 */
internal fun initialNotificationName(stored: PairedWatch?, advertisedName: String?): String? =
	stored?.displayName?.takeIf { it.isNotBlank() } ?: advertisedName
