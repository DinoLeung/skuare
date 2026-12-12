package xyz.d1n0.lib.connection

import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Peripheral
import com.juul.kable.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.lib.KasioLog
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.knownAdvertisedName
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.sync.WatchConnectionNotifier

/**
 * Owns the connections to the watches, one per [Watch.id]. It is the only place that creates or
 * drops a [Watch], so the UI and background sync never connect to the same watch at the same
 * time.
 *
 * For now it connects one watch at a time: a connect from the app lets the others go, and
 * background sync leaves every connected watch alone, see [connectIfIdle].
 *
 * @param scope Where each watch is awaited until it disconnects, a test scope in tests.
 */
class WatchConnectionManager(
	private val connectionNotifier: WatchConnectionNotifier = WatchConnectionNotifier.None,
	private val pairedWatchRepository: PairedWatchRepository? = null,
	scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
	private val log = KasioLog

	// held around both connects, so only one watch is connected at a time
	private val connecting = Mutex()

	private val registry = ConnectionRegistry<String, Watch>(
		scope = scope,
		disconnect = Watch::disconnect,
		awaitDisconnected = { watch -> watch.state.first { it is State.Disconnected } },
		close = Watch::close,
		onDisconnected = { id ->
			connectionNotifier.connectionEnded()
			log.d { "Watch $id disconnected" }
		},
	)

	/**
	 * The connected watches by [Watch.id]. Each one is dropped once it disconnects.
	 */
	val watches: StateFlow<Map<String, Watch>> = registry.values

	/**
	 * @return The connected watch with [Watch.id] [id], null if it isn't connected.
	 */
	fun find(id: String): Watch? = watches.value[id]

	/**
	 * @return The connected watch that reported [address], null if none did. A watch still
	 *         connecting hasn't reported its address yet.
	 */
	fun findByAddress(address: String): Watch? =
		watches.value.values.firstOrNull { it.info.value.address == address }

	/**
	 * Connects to [peripheral].
	 *
	 * This function:
	 * 1. Disconnects and closes every connected watch, [peripheral]'s too if it is connected.
	 * 2. Looks up the stored row of a paired watch by [Watch.idOf], for its name in case it isn't
	 *    known, and its custom model, like [connectIfIdle].
	 * 3. Connects to [peripheral]. It is closed if anything here fails or is cancelled.
	 * 4. Stores the watch in [watches].
	 * 5. Drops the watch from [watches] and closes it once it disconnects.
	 *
	 * @param peripheral The peripheral to connect to.
	 * @param advertisedName The name the watch advertised, e.g. in the scan that found it, null if
	 *        not known. The platform's name for the peripheral is used without it, then the stored
	 *        one, see [Watch.useStoredAdvertisedName].
	 * @return The connected watch.
	 */
	@OptIn(ExperimentalKableApi::class)
	suspend fun connect(peripheral: Peripheral, advertisedName: String? = null): Watch = try {
		connecting.withLock {
			val id = Watch.idOf(peripheral)
			// the same id is let go by registry.connect
			evictAllExcept(id)
			registry.connect(id) {
				val stored = try {
					pairedWatchRepository?.findByPeripheralId(id)
				} catch (e: Throwable) {
					// the watches let go above aren't reported, like in connectDemo, and no new
					// connection started, so the notification would still show one. Ended here, while
					// this call holds the lock: once it is let go, the notification may be another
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
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. while waiting for the lock
		// or looking up the stored row. Closing it again does nothing. The notification is left
		// alone, it may already be another connection's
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
	suspend fun connectDemo(): Watch = connecting.withLock {
		evictAllExcept(Watch.DEMO_ID)
		registry.connect(Watch.DEMO_ID) {
			// the watches let go aren't reported, and the demo watch starts no connection to update
			// the notification, so end it here
			connectionNotifier.connectionEnded()
			Watch.demo().also { it.connect() }
		}
	}

	/**
	 * Like [connect], but leaves the connected watches alone. Used by background sync, so it never
	 * takes over a watch the UI is connected to.
	 *
	 * @param peripheral The peripheral to connect to, closed if a watch is connected, or if
	 *        connecting fails or is cancelled.
	 * @param stored The watch's stored row, null if it isn't paired. Its advertised name is used
	 *        when the platform doesn't know the peripheral's name, which can happen when the
	 *        peripheral is made from an address, see [Watch.useStoredAdvertisedName], and its
	 *        [PairedWatch.customModel] is used for an unrecognised watch, so the watch gets the
	 *        right model either way.
	 * @return The connected watch, or null if a watch is already connected.
	 */
	@OptIn(ExperimentalKableApi::class)
	suspend fun connectIfIdle(peripheral: Peripheral, stored: PairedWatch? = null): Watch? = try {
		connecting.withLock {
			if (watches.value.isNotEmpty()) {
				peripheral.close()
				return@withLock null
			}
			// the check above already returned for any connected watch, so onPresent can't run
			// yet. It does once background sync is busy only for the same watch, branch 4 of the
			// multi-watch plan
			registry.connectIfAbsent(
				id = Watch.idOf(peripheral),
				onPresent = peripheral::close,
				connect = {
					connectPeripheral(
						peripheral = peripheral,
						advertisedName = peripheral.name,
						stored = stored,
					)
				},
			)
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. a background session timing
		// out while the app's connect holds the lock. Closing it again does nothing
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
	 * Lets every connected watch but [id] go without reporting it, the caller's connect takes
	 * their place. Until several watches can be connected at once.
	 */
	private suspend fun evictAllExcept(id: String) {
		watches.value.keys.filter { it != id }.forEach { registry.evict(it) }
	}

	/**
	 * Disconnects [watch] if it is still connected. It is dropped from [watches] once disconnected.
	 * Another watch connected with the same [Watch.id] meanwhile, e.g. by background sync after
	 * [watch] dropped, is left alone.
	 */
	suspend fun disconnect(watch: Watch) {
		registry.disconnect(watch.id, expected = watch)
	}
}

/**
 * The name the connecting notification shows for a watch about to connect: the display name of
 * its stored row, found by [Watch.id] before connecting, else [advertisedName], the one the
 * platform or a scan gave. Null if neither is known.
 */
internal fun initialNotificationName(stored: PairedWatch?, advertisedName: String?): String? =
	stored?.displayName?.takeIf { it.isNotBlank() } ?: advertisedName
