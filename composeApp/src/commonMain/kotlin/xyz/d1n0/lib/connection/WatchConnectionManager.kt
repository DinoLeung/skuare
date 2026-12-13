package xyz.d1n0.lib.connection

import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Peripheral
import com.juul.kable.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.knownAdvertisedName
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.model.DemoWatch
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
	private companion object {
		/** How long [disconnect] waits for the platform's disconnect and for the registry to drop the watch. */
		val RELEASE_TIMEOUT = 5.seconds
	}

	private val log = Log

	// held around both connects, so only one watch is connected at a time
	private val connectLock = Mutex()

	private val registry = ConnectionRegistry<String, Watch>(
		scope = scope,
		disconnect = Watch::disconnect,
		awaitDisconnected = { watch -> watch.state.first { it is State.Disconnected } },
		close = Watch::close,
		evictTimeout = RELEASE_TIMEOUT,
		onDisconnected = { id ->
			connectionNotifier.connectionEnded(id)
			log.d { "Watch $id disconnected" }
		},
	)

	/**
	 * The connected watches by [Watch.id]. Each one is dropped once it disconnects.
	 */
	val watches: StateFlow<Map<String, Watch>> = registry.values

	private val _connecting = MutableStateFlow<Set<String>>(emptySet())

	/**
	 * Ids of the watches connecting, from when [connect] or [connectIfIdle] starts connecting until
	 * the watch is in [watches] or connecting failed. [connect]'s watch is in it before the others
	 * are let go. Not while waiting for another connect, nor for [connectDemo], which opens its
	 * screens straight away.
	 */
	val connecting: StateFlow<Set<String>> = _connecting.asStateFlow()

	// the watches being let go, by instance rather than id: a watch connected again with the same
	// id, e.g. a new demo watch, isn't being let go while the old one still is. Once per disconnect,
	// two of one watch can overlap, e.g. a double tap
	private val _disconnecting = MutableStateFlow<List<Watch>>(emptyList())

	/**
	 * Ids of the connected watches being let go, by [disconnect] until the watch is dropped from
	 * [watches], or by another watch's [connect]. Still in [watches] meanwhile, but no longer to
	 * be opened.
	 */
	val disconnecting: Flow<Set<String>> = combine(watches, _disconnecting, ::disconnectingIds)

	/**
	 * [watches] and [disconnecting] from one snapshot: the ids being let go are all in the watches
	 * beside them. Two collected apart can disagree for a moment, e.g. a watch dropped from one
	 * before the other, see [xyz.d1n0.sync.WatchSessionHandler.connections].
	 */
	val watchesAndDisconnecting: Flow<Pair<Map<String, Watch>, Set<String>>> =
		combine(watches, _disconnecting) { watches, disconnecting -> watches to disconnectingIds(watches, disconnecting) }

	/** Whether [id] is in [disconnecting]. */
	fun isDisconnecting(id: String): Boolean = id in disconnectingIds(watches.value, _disconnecting.value)

	private fun disconnectingIds(watches: Map<String, Watch>, disconnecting: List<Watch>): Set<String> =
		watches.filterValues { watch -> disconnecting.any { it === watch } }.keys

	/**
	 * @return The connected watch with [Watch.id] [id], null if it isn't connected.
	 */
	fun find(id: String): Watch? = watches.value[id]

	/**
	 * @return The connected watch that reported [address], null if none did. A watch still
	 *         connecting hasn't reported its address yet.
	 */
	fun findByAddress(address: String): Watch? =
		watches.value.values.firstOrNull { it.info.value.address.equals(address, ignoreCase = true) }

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
		connectWatch(Watch.idOf(peripheral), advertisedName ?: peripheral.name) { stored ->
			Watch(
				peripheral = peripheral,
				advertisedName = advertisedName ?: peripheral.name,
				customModel = stored?.customModel,
				storedAdvertisedName = stored?.knownAdvertisedName,
			)
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. while waiting for the lock
		// or looking up the stored row. Closing it again does nothing. The notification is left
		// alone, it may already be another connection's
		peripheral.close()
		throw e
	}

	/**
	 * [connect] for the watch [id], with [newWatch] making the watch from the stored row, so tests
	 * can connect without a [Peripheral].
	 *
	 * @param advertisedName The name the connecting notification shows if the stored row has none.
	 */
	internal suspend fun connectWatch(
		id: String,
		advertisedName: String?,
		newWatch: (stored: PairedWatch?) -> Watch,
	): Watch = connectLock.withLock {
		// connecting before the others are let go, so nothing waiting for them to disconnect,
		// e.g. a kept watch's background session, finds no watch at all meanwhile
		markConnecting(id) {
			// the same id is let go by registry.connect
			replacingOthers(id) {
				registry.connect(id) {
					val stored = try {
						pairedWatchRepository?.findByPeripheralId(id)
					} catch (e: Throwable) {
						// no new connection started, so the notification would still show the
						// one with this id that registry.connect let go, if any. Ended here,
						// while this call holds the lock: once it is let go, the notification
						// may be another connection's, e.g. a background sync's.
						// connectPeripheral ends it itself if connecting fails
						connectionNotifier.connectionEnded(id)
						throw e
					}
					connectPeripheral(advertisedName, stored, newWatch)
				}
			}
		}
	}

	/**
	 * Like [connect], but with [Watch.demo], to try the app without a watch. It uses no Bluetooth
	 * and shows no connection notification. Background sync leaves it alone, like any connected
	 * watch, see [connectIfIdle].
	 *
	 * @return The connected demo watch.
	 */
	suspend fun connectDemo(): Watch = connectDemo(DemoWatch())

	/** [connectDemo] with [demo], for tests that set it up first, e.g. [DemoWatch.ignoresDisconnect]. */
	internal suspend fun connectDemo(demo: DemoWatch): Watch = connectLock.withLock {
		// the demo watch starts no connection, the watches let go are ended by replacingOthers.
		// Keyed by its id, [Watch.DEMO_ID] but for tests
		replacingOthers(demo.id) {
			registry.connect(demo.id) { Watch.demo(demo).also { it.connect() } }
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
		connectLock.withLock {
			if (watches.value.isNotEmpty()) {
				peripheral.close()
				return@withLock null
			}
			// the check above already returned for any connected watch, so onPresent can't run
			// yet. It does once background sync is busy only for the same watch, branch 4 of the
			// multi-watch plan
			val id = Watch.idOf(peripheral)
			markConnecting(id) {
				registry.connectIfAbsent(
					id = id,
					onPresent = peripheral::close,
					connect = {
						connectPeripheral(peripheral.name, stored) {
							Watch(
								peripheral = peripheral,
								advertisedName = peripheral.name,
								customModel = stored?.customModel,
								storedAdvertisedName = stored?.knownAdvertisedName,
							)
						}
					},
				)
			}
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. a background session timing
		// out while the app's connect holds the lock. Closing it again does nothing
		peripheral.close()
		throw e
	}

	private suspend fun connectPeripheral(
		advertisedName: String?,
		stored: PairedWatch?,
		newWatch: (stored: PairedWatch?) -> Watch,
	): Watch {
		val watch = newWatch(stored)
		connectionNotifier.connectionStarted(watch.id, initialNotificationName(stored, advertisedName))
		runCatching { watch.connect() }
			.onFailure {
				connectionNotifier.connectionEnded(watch.id)
				watch.close()
			}
			.getOrThrow()
		return watch
	}

	/**
	 * Runs [connect] with [id] in [connecting]. Only called while holding [connectLock], so
	 * no two calls mark the same id.
	 */
	private suspend fun <T> markConnecting(id: String, connect: suspend () -> T): T {
		_connecting.update { it + id }
		try {
			return connect()
		} finally {
			_connecting.update { it - id }
		}
	}

	/**
	 * Lets every connected watch but [id] go, then runs [connect]. The registry doesn't report
	 * them, the caller's connect takes their place, so their ends are reported here once [connect]
	 * is over, however it ends: the notifier keeps each watch's connection apart, and one never
	 * ended would keep it showing a connection. After [connect], so the notification is the new
	 * watch's by then, and not hidden between the two. Also reported when this is cancelled while
	 * letting them go, for the ones let go until then. Until several watches can be connected at
	 * once.
	 */
	private suspend fun <T> replacingOthers(id: String, connect: suspend () -> T): T {
		val released = mutableListOf<String>()
		try {
			evictAllExcept(id, released)
			return connect()
		} finally {
			released.forEach(connectionNotifier::connectionEnded)
		}
	}

	/** Adds the id of each watch but [id] to [released] as it is let go. */
	private suspend fun evictAllExcept(id: String, released: MutableList<String>) {
		// none is added meanwhile, every connect holds connectLock
		val others = watches.value.filterKeys { it != id }.values.toList()
		// evict releases each one before it returns
		markDisconnecting(others) {
			others.forEach {
				try {
					registry.evict(it.id)
				} finally {
					// a failed or cancelled evict released it too, a cancelled one is also reported by the
					// registry, ending it twice does nothing
					released += it.id
				}
			}
		}
	}

	/**
	 * Disconnects [watch] if it is still connected, and returns once it is dropped from [watches].
	 * One not dropped [RELEASE_TIMEOUT] later, or whose disconnect failed or was cancelled, is
	 * closed and dropped then, so it is never Ready again while still held.
	 * Another watch connected with the same [Watch.id] meanwhile, e.g. by background sync after
	 * [watch] dropped, is left alone.
	 *
	 * @throws Throwable What the failed disconnect threw, once the watch is dropped.
	 */
	suspend fun disconnect(watch: Watch) {
		if (watches.value[watch.id] !== watch) return
		markDisconnecting(listOf(watch)) {
			var dropped = false
			try {
				// the disconnect call too is bounded, the platform's may never return. The registry
				// drops it once it observes the disconnection, a moment later
				dropped = withTimeoutOrNull(RELEASE_TIMEOUT) {
					registry.disconnect(watch.id, expected = watch)
					watches.first { it[watch.id] !== watch }
				} != null
			} finally {
				// also when the caller was cancelled, e.g. the list's view model cleared: the user
				// asked for it to go, and a half done disconnect could leave it held for good. Most
				// often the registry dropped it by then
				if (!dropped && registry.releaseIfHeld(watch.id, watch)) {
					log.w { "Watch ${watch.id} not released after its disconnect, closed it" }
				}
			}
		}
	}

	/** Runs [block] with [leaving] counted in [disconnecting]. */
	private suspend fun <T> markDisconnecting(leaving: List<Watch>, block: suspend () -> T): T {
		if (leaving.isEmpty()) return block()
		_disconnecting.update { it + leaving }
		try {
			return block()
		} finally {
			_disconnecting.update { marked ->
				// one mark each, by instance: another disconnect of the same watch keeps its own
				leaving.fold(marked) { acc, watch ->
					val index = acc.indexOfFirst { it === watch }
					if (index < 0) acc else acc.filterIndexed { i, _ -> i != index }
				}
			}
		}
	}
}

/**
 * The name the connecting notification shows for a watch about to connect: the display name of
 * its stored row, found by [Watch.id] before connecting, else [advertisedName], the one the
 * platform or a scan gave. Null if neither is known.
 */
internal fun initialNotificationName(stored: PairedWatch?, advertisedName: String?): String? =
	stored?.displayName?.takeIf { it.isNotBlank() } ?: advertisedName
