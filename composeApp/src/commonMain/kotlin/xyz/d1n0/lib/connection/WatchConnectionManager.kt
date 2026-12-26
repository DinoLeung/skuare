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
import kotlinx.coroutines.flow.updateAndGet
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
 * Several watches can be connected at once. Connects are serialized per id: two connects for the
 * same watch run one after the other, connects for different watches run at the same time. A
 * connect from the app replaces its own watch's connection, background sync leaves it alone, see
 * [connectIfIdle].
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

	// one lock per id, kept once created: the map grows with every watch id connected in this
	// process, paired or not, each a small Mutex, so it stays small in practice. Held around every
	// connect of that watch, so two connects of one watch never overlap and different watches
	// connect at the same time
	private val connectLocks = MutableStateFlow<Map<String, Mutex>>(emptyMap())

	private val registry = ConnectionRegistry<String, Watch>(
		scope = scope,
		disconnect = Watch::disconnect,
		awaitDisconnected = { watch -> watch.state.first { it is State.Disconnected } },
		close = Watch::close,
		evictTimeout = RELEASE_TIMEOUT,
		onDisconnected = { id, watch ->
			connectionNotifier.connectionEnded(id, watch)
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
	 * the watch is in [watches] or connecting failed. [connect]'s watch is in it before the
	 * connection it replaces, if any, is let go. Not while waiting for another connect of the same
	 * watch, nor for [connectDemo], which opens its screens straight away.
	 */
	val connecting: StateFlow<Set<String>> = _connecting.asStateFlow()

	/**
	 * Ids of the watches in [watches] or [connecting]. A watch going from one to the other is never
	 * missing, which the two collected apart can't promise: it is added to [watches] before it leaves
	 * [connecting], so [connecting] is read first.
	 */
	val held: Flow<Set<String>> = combine(watches, connecting) { _, _ ->
		val connectingNow = connecting.value
		connectingNow + watches.value.keys
	}

	// the watches being let go, by instance rather than id: a watch connected again with the same
	// id, e.g. a new demo watch, isn't being let go while the old one still is. Once per disconnect,
	// two of one watch can overlap, e.g. a double tap
	private val _disconnecting = MutableStateFlow<List<Watch>>(emptyList())

	/**
	 * Ids of the connected watches being let go, by [disconnect] until the watch is dropped from
	 * [watches]. Still in [watches] meanwhile, but no longer to be opened.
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
	 * 1. Disconnects and closes the connected watch with [peripheral]'s id, if any. Other
	 *    connected watches are left alone.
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
	suspend fun connect(peripheral: Peripheral, advertisedName: String? = null): Watch =
		checkNotNull(connectOrNull(peripheral, advertisedName, replaceHeld = true))

	/**
	 * Like [connect], but leaves a connected watch with [peripheral]'s id alone, checked once it is
	 * this call's turn to connect: another connect of the watch, e.g. a background sync's, may have
	 * held it by then. For the search for a new watch, which must not drop a watch it didn't see
	 * connect.
	 *
	 * @param peripheral Closed if its watch is connected, or if connecting fails or is cancelled.
	 * @param advertisedName See [connect].
	 * @return The connected watch, or null if the watch was connected already.
	 */
	suspend fun connectUnlessHeld(peripheral: Peripheral, advertisedName: String? = null): Watch? =
		connectOrNull(peripheral, advertisedName, replaceHeld = false)

	@OptIn(ExperimentalKableApi::class)
	private suspend fun connectOrNull(
		peripheral: Peripheral,
		advertisedName: String?,
		replaceHeld: Boolean,
	): Watch? = try {
		connectWatch(Watch.idOf(peripheral), advertisedName ?: peripheral.name, replaceHeld) { stored ->
			Watch(
				peripheral = peripheral,
				advertisedName = advertisedName ?: peripheral.name,
				customModel = stored?.customModel,
				storedAdvertisedName = stored?.knownAdvertisedName,
			)
		}.also { if (it == null) peripheral.close() }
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
	): Watch = checkNotNull(connectWatch(id, advertisedName, replaceHeld = true, newWatch))

	/**
	 * [connectUnlessHeld] for the watch [id], like [connectWatch]: only tests call it, so they can
	 * connect without a [Peripheral].
	 *
	 * @return The connected watch, or null if the watch was connected already.
	 */
	internal suspend fun connectWatchUnlessHeld(
		id: String,
		advertisedName: String?,
		newWatch: (stored: PairedWatch?) -> Watch,
	): Watch? = connectWatch(id, advertisedName, replaceHeld = false, newWatch)

	private suspend fun connectWatch(
		id: String,
		advertisedName: String?,
		replaceHeld: Boolean,
		newWatch: (stored: PairedWatch?) -> Watch,
	): Watch? = lockFor(id).withLock {
		// checked under the lock: a connect of this watch ahead of this one, e.g. a background
		// sync's, may have connected it since the caller looked
		if (!replaceHeld && id in watches.value) return@withLock null
		// connecting before the connection with this id is let go, so nothing waiting for it to
		// disconnect, e.g. a kept watch's background session, finds no watch at all meanwhile
		markConnecting(id) {
			// the connection registry.connect lets go, if any. Read under the lock, so it is the one
			// this call replaces
			val replaced = if (replaceHeld) watches.value[id] else null
			val connect: suspend () -> Watch = {
				val stored: PairedWatch?
				val watch: Watch
				try {
					stored = pairedWatchRepository?.findByPeripheralId(id)
					watch = newWatch(stored)
				} catch (e: Throwable) {
					// no new connection started, so the notification would still show the one
					// registry.connect let go, if any, and ends with it. Only that connection's end
					// counts: a notification that is another connection's by now, e.g. a background
					// sync's, stays. Without replaceHeld nothing was let go, and connectPeripheral
					// ends its own notification if connecting fails
					replaced?.let { runCatching { connectionNotifier.connectionEnded(id, it) }.onFailure(e::addSuppressed) }
					throw e
				}
				connectPeripheral(advertisedName, stored, watch)
			}
			if (replaceHeld) {
				// the same id is let go by registry.connect
				registry.connect(id, connect)
			} else {
				// held meanwhile by a connect that doesn't wait for this lock, none today
				registry.connectIfAbsent(id, onPresent = {}, connect = connect)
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
	internal suspend fun connectDemo(demo: DemoWatch): Watch = lockFor(demo.id).withLock {
		// the demo watch starts no connection, so a demo it replaces has none to end. Keyed by its
		// id, [Watch.DEMO_ID] but for tests
		registry.connect(demo.id) { Watch.demo(demo).also { it.connect() } }
	}

	/**
	 * Like [connect], but leaves a connected watch with [peripheral]'s id alone. Used by background
	 * sync, so it never takes over a watch the UI is connected to. One being let go, see
	 * [disconnecting], is waited for and then connected. Other connected watches don't matter.
	 *
	 * @param peripheral The peripheral to connect to, closed if its watch is connected, or if
	 *        connecting fails or is cancelled.
	 * @param stored The watch's stored row, null if it isn't paired. Its advertised name is used
	 *        when the platform doesn't know the peripheral's name, which can happen when the
	 *        peripheral is made from an address, see [Watch.useStoredAdvertisedName], and its
	 *        [PairedWatch.customModel] is used for an unrecognised watch, so the watch gets the
	 *        right model either way.
	 * @return The connected watch, or null if the watch is already connected.
	 */
	@OptIn(ExperimentalKableApi::class)
	suspend fun connectIfIdle(peripheral: Peripheral, stored: PairedWatch? = null): Watch? = try {
		connectIfIdleWatch(
			id = Watch.idOf(peripheral),
			advertisedName = peripheral.name,
			stored = stored,
			onPresent = peripheral::close,
		) {
			Watch(
				peripheral = peripheral,
				advertisedName = peripheral.name,
				customModel = stored?.customModel,
				storedAdvertisedName = stored?.knownAdvertisedName,
			)
		}
	} catch (e: Throwable) {
		// failed or cancelled before connectPeripheral closed it, e.g. a background session timing
		// out while the app's connect holds the lock. Closing it again does nothing
		peripheral.close()
		throw e
	}

	/**
	 * [connectIfIdle] for the watch [id], with [newWatch] making the watch from [stored], so tests
	 * can connect without a [Peripheral].
	 *
	 * @param advertisedName The name the connecting notification shows if [stored] has none.
	 * @param onPresent Called if the watch is connected, it isn't connected again.
	 */
	internal suspend fun connectIfIdleWatch(
		id: String,
		advertisedName: String?,
		stored: PairedWatch?,
		onPresent: () -> Unit,
		newWatch: (stored: PairedWatch?) -> Watch,
	): Watch? = lockFor(id).withLock {
		awaitLetGo(id)
		// checked before marking it connecting: a connected watch isn't connecting again, it
		// would show as such for a moment. The registry checks again as the connection is held
		if (id in watches.value) {
			onPresent()
			return@withLock null
		}
		markConnecting(id) {
			registry.connectIfAbsent(
				id = id,
				onPresent = onPresent,
				connect = { connectPeripheral(advertisedName, stored, newWatch(stored)) },
			)
		}
	}

	/**
	 * Waits until the watch [id] is dropped if it is being let go, so a wake that arrives meanwhile, e.g.
	 * a button press just after Disconnect, connects it again rather than finding it held. Returns at
	 * once otherwise. [disconnect] drops it after [RELEASE_TIMEOUT] at the latest.
	 */
	private suspend fun awaitLetGo(id: String) {
		val held = watches.value[id] ?: return
		// by instance and not by isDisconnecting: one dropped since the line above isn't in it either
		if (_disconnecting.value.any { it === held }) watches.first { it[id] !== held }
	}

	private fun lockFor(id: String): Mutex =
		connectLocks.updateAndGet { if (id in it) it else it + (id to Mutex()) }.getValue(id)

	private suspend fun connectPeripheral(
		advertisedName: String?,
		stored: PairedWatch?,
		watch: Watch,
	): Watch {
		connectionNotifier.connectionStarted(watch.id, initialNotificationName(stored, advertisedName), watch)
		runCatching { watch.connect() }
			.onFailure {
				connectionNotifier.connectionEnded(watch.id, watch)
				watch.close()
			}
			.getOrThrow()
		return watch
	}

	/**
	 * Runs [connect] with [id] in [connecting]. Only called while holding the lock of [id], see
	 * [lockFor], so no two calls mark the same id.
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
