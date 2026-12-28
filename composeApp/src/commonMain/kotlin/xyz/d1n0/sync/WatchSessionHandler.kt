package xyz.d1n0.sync

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.knownAdvertisedName
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.InstallationRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.constant.ConnectReason
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.helper.runSuspendCatching
import xyz.d1n0.kasio.model.AppInfo
import xyz.d1n0.kasio.model.CustomWatchModel
import xyz.d1n0.kasio.model.TimeWriteUnansweredException
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.LocationResult
import xyz.d1n0.phone.PhoneFinder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What a background session did, so the platform service knows what to do next.
 */
sealed interface BackgroundSessionResult {
	/**
	 * This watch is already connected, e.g. the app is open, nothing was done. Other watches don't
	 * matter.
	 */
	data object Busy : BackgroundSessionResult

	/**
	 * Not paired with this install, disconnected without writing anything.
	 */
	data class Skipped(val reason: String) : BackgroundSessionResult

	/**
	 * Time adjusted, or failed with [error], then disconnected.
	 *
	 * @property location What reading the phone's location gave after a lower-right short press,
	 *           null if it wasn't asked for, see [AppSettingsRepository.isLocationRecordingEnabled].
	 */
	data class Synced(val error: Throwable?, val location: LocationResult? = null) : BackgroundSessionResult

	/**
	 * Lower-left long press. Time adjusted, or failed with [syncError], and still connected: the
	 * watch is [ConnectionStatus.Ready] on the paired watch list until it disconnects.
	 */
	data class OpenAppRequested(val watch: ConnectedWatch, val syncError: Throwable?) : BackgroundSessionResult

	/**
	 * Find phone (lower-right long press), disconnected without adjusting the time.
	 *
	 * @property rang Whether the phone started ringing, false if find phone is off or the platform
	 *           can't ring. The ringing goes on after the session, see [PhoneFinder].
	 */
	data class FoundPhone(val rang: Boolean) : BackgroundSessionResult

	/**
	 * Connecting or reading from the watch failed or timed out, disconnected.
	 */
	data class Failed(val error: Throwable) : BackgroundSessionResult
}

/**
 * What happens after a watch connects, shared by the UI and background sync.
 */
class WatchSessionHandler(
	private val connectionManager: WatchConnectionManager,
	private val pairedWatchRepository: PairedWatchRepository,
	private val installationRepository: InstallationRepository,
	private val presenceMonitor: WatchPresenceMonitor,
	private val appSettingsRepository: AppSettingsRepository,
	private val pressedLocationRepository: PressedLocationRepository,
	private val locationProvider: LocationProvider,
	private val phoneFinder: PhoneFinder,
	private val connectionNotifier: WatchConnectionNotifier = WatchConnectionNotifier.None,
) {
	private companion object {
		/**
		 * How long a background session waits for a location fix after the watch disconnected. The
		 * read starts at the press, so it also has the whole watch session before that.
		 */
		val LOCATION_TIMEOUT = 10.seconds

		/** The oldest last known location that still counts as where the phone was at the press. */
		val LOCATION_MAX_AGE = 2.minutes

		/** A BLE address, e.g. ED:A1:AF:D5:A2:40, what [ConnectedWatch.id] is on Android. */
		val BLE_ADDRESS = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")

		/**
		 * How long a session waits for its disconnected watch to be released before it stops
		 * counting, for a watch [WatchConnectionManager] doesn't hold, which bounds its own wait.
		 */
		val RELEASE_TIMEOUT = 5.seconds
	}

	private val log = Log

	/**
	 * Held while a location or a paired watch is stored and while a watch is forgotten, so a read or
	 * a pairing still finishing can't store anything for a watch the user just forgot, see
	 * [finishLocationRead] and [pair].
	 */
	private val locationStore = Mutex()

	/**
	 * How many times each address had its locations deleted by forgetting the watch, changed under
	 * [locationStore]. A read that started before a deletion mustn't store its location after it,
	 * not even for a watch paired again since, see [finishLocationRead].
	 */
	private val locationDeletions = MutableStateFlow<Map<String, Int>>(emptyMap())

	/**
	 * The address of every watch forgotten since the app started, oldest first. A session from the
	 * app notes its size before connecting, so [pair] can tell a watch forgotten since, whose row
	 * must not come back, from a new one, see [isForgottenSince].
	 */
	private val forgotten = MutableStateFlow<List<String>>(emptyList())

	/** Whether the watch with [address] was forgotten after [forgotten] had [count] addresses. */
	private fun isForgottenSince(count: Int, address: String?): Boolean =
		forgotten.value.drop(count).any { it.equals(address, ignoreCase = true) }

	/** Why [pair] stored nothing: the user forgot the watch while it was connecting or syncing. */
	private class ForgottenWhilePairingException(address: String) :
		IllegalStateException("$address was forgotten while pairing")

	/**
	 * How many sessions run per watch id, see [inSession]. Counted, so a session ending doesn't
	 * end another one's for the same id.
	 */
	private val sessions = MutableStateFlow<Map<String, Int>>(emptyMap())

	/**
	 * The peripheral id of every background session that still saves the phone's location, once per
	 * session, see [runBackground].
	 */
	private val savingLocations = MutableStateFlow<List<String>>(emptyList())

	/**
	 * Ids of the watches with a session running, from before connecting until the watch is
	 * disconnected and released, see [disconnectAndAwaitRelease], or until the session is done with
	 * a watch it leaves connected.
	 */
	internal val sessionIds: Set<String> get() = sessions.value.keys

	/**
	 * The address each connected watch has reported by id, null until it does, with the ids being
	 * let go. Follows each watch, which reports its address partway through its session: a card
	 * matched by address, e.g. on iOS for a row without a peripheral id, shows the status once it
	 * is known.
	 *
	 * Both come from one snapshot of the manager's watches. Collected as separate flows they can
	 * disagree for a moment: a watch dropped from the ids being let go before it is dropped from
	 * the addresses would be Ready again, and could be opened.
	 */
	@OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest
	private val connectedAddresses: Flow<Pair<Map<String, String?>, Set<String>>> =
		connectionManager.watchesAndDisconnecting.flatMapLatest { (watches, disconnecting) ->
			if (watches.isEmpty()) flowOf(emptyMap<String, String?>() to disconnecting)
			else combine(watches.map { (id, watch) -> watch.info.map { id to it.address }.distinctUntilChanged() }) {
				it.toMap() to disconnecting
			}
		}

	/**
	 * The watches connecting or connected, with their status, see [watchConnections].
	 */
	val connections: Flow<List<WatchConnection>> = combine(
		connectionManager.connecting,
		connectedAddresses,
		sessions,
	) { connecting, (connected, disconnecting), sessions ->
		watchConnections(
			connecting = connecting,
			connected = connected,
			disconnecting = disconnecting,
			sessions = sessions.keys,
		)
	}

	/**
	 * Whether the watch with [Watch.id] [id] is connected, connecting, being let go (still connected
	 * until it is dropped) or has a session running, even one that still waits to connect: a connect
	 * of it now would replace or race that one. Not a watch the user can open, see [findReady].
	 */
	fun isHeld(id: String): Boolean =
		id in connectionManager.watches.value || id in connectionManager.connecting.value || id in sessionIds

	/**
	 * The connected watch with [Watch.id] [id] if it is [ConnectionStatus.Ready], null if it isn't
	 * connected, or still connecting, syncing or being let go.
	 */
	fun findReady(id: String): Watch? =
		connectionManager.find(id)?.takeIf {
			id !in connectionManager.connecting.value && id !in sessionIds && !connectionManager.isDisconnecting(id)
		}

	/**
	 * Runs [block] counted in [sessions] for [id].
	 */
	private suspend fun <T> inSession(id: String, block: suspend () -> T): T {
		sessions.update { it + (id to (it[id] ?: 0) + 1) }
		try {
			return block()
		} finally {
			sessions.update {
				val count = (it[id] ?: 1) - 1
				if (count > 0) it + (id to count) else it - id
			}
		}
	}

	/**
	 * Disconnects [watch] and waits for its release, so its card goes from Syncing to nothing
	 * rather than Ready while the manager still holds it. The manager drops one it holds even if
	 * the release never comes, see [WatchConnectionManager.disconnect]. Another, e.g. a test's, is
	 * waited for at most [RELEASE_TIMEOUT].
	 */
	private suspend fun disconnectAndAwaitRelease(watch: ConnectedWatch) {
		val held = (watch as? KableConnectedWatch)?.watch
		runSuspendCatching { held?.let { connectionManager.disconnect(it) } ?: watch.disconnect() }
			.onFailure { log.e { "Failed to disconnect: ${it.message}" } }
		if (held == null) withTimeoutOrNull(RELEASE_TIMEOUT) { watch.awaitDisconnected() }
	}

	/**
	 * Connects to [peripheral] from the app and runs [runForeground] on it. The watch is
	 * [ConnectionStatus.Syncing] until that is done, so the watch screens can't open before it
	 * is paired.
	 *
	 * The watch is disconnected unless the session went through: if it was cancelled, e.g. the
	 * search stopped or the app closed, and if pairing failed, unless a paired watch card matches
	 * it and it reported its address, which the watch screens need.
	 *
	 * A watch the user forgets meanwhile isn't paired again, it is disconnected. That is no error to
	 * show, the result succeeds.
	 *
	 * @param advertisedName See [WatchConnectionManager.connect].
	 * @return See [runForeground]. A failed connect throws.
	 */
	suspend fun connectForeground(peripheral: WatchPeripheral, advertisedName: String? = null): Result<Unit> =
		connectForeground(Watch.idOf(peripheral)) {
			KableConnectedWatch(connectionManager.connect(peripheral, advertisedName))
		}

	/**
	 * Like [connectForeground], but leaves a connected watch alone: for the search for a new watch,
	 * which mustn't replace one a background sync connected meanwhile. Checked once it is this
	 * call's turn to connect, see [WatchConnectionManager.connectUnlessHeld].
	 *
	 * @return See [connectForeground], null if the watch was connected already, nothing ran then.
	 */
	suspend fun connectForegroundUnlessHeld(peripheral: WatchPeripheral, advertisedName: String? = null): Result<Unit>? {
		val id = Watch.idOf(peripheral)
		// before a session is counted, which would show a connected watch as Syncing until the
		// connect finds it held. connectUnlessHeld checks again, under the lock
		if (id in connectionManager.watches.value) {
			peripheral.close()
			return null
		}
		return foregroundSession(id) {
			connectionManager.connectUnlessHeld(peripheral, advertisedName)?.let(::KableConnectedWatch)
		}
	}

	/**
	 * @param connect Connects the watch, e.g. [WatchConnectionManager.connect].
	 */
	internal suspend fun connectForeground(
		peripheralId: String,
		connect: suspend () -> ConnectedWatch,
	): Result<Unit> = checkNotNull(foregroundSession(peripheralId, connect))

	/**
	 * [connectForeground] where [connect] may find the watch connected already and return null.
	 */
	internal suspend fun foregroundSession(
		peripheralId: String,
		connect: suspend () -> ConnectedWatch?,
	): Result<Unit>? = inSession(peripheralId) {
		val forgottenBefore = forgotten.value.size
		val watch = connect() ?: return@inSession null
		var result: Result<Unit>? = null
		try {
			runForeground(watch, forgottenBefore).also { result = it }
		} finally {
			withContext(NonCancellable) {
				// a watch with no card has nothing to open or disconnect it from, it would stay
				// connected with nothing to end it. One cut short didn't get its time adjusted, nor
				// maybe its address, name or model
				val keep = result?.let { it.isSuccess || hasPairedRow(watch) } ?: false
				if (!keep) disconnectAndAwaitRelease(watch)
			}
		}.let {
			// also one that failed because forget disconnected the watch. Not one that reported another
			// device's address, it fails like any other time
			if (isForgottenSince(forgottenBefore, ownAddress(watch))) Result.success(Unit) else it
		}
	}

	/**
	 * Whether [watch] has a paired watch card: a row for the address it reported. Not a row found
	 * by its peripheral id, which may be another watch's, see [runForeground]. False if it hasn't
	 * reported its address, which the watch screens need, if it reported another device's address
	 * (see [ownAddress]), or if the lookup fails, no card is known to match then.
	 */
	private suspend fun hasPairedRow(watch: ConnectedWatch): Boolean {
		val address = ownAddress(watch) ?: return false
		return runSuspendCatching { pairedWatchRepository.find(address) != null }
			.onFailure { log.e { "Failed to look up the stored watch: ${it.message}" } }
			.getOrDefault(false)
	}

	/**
	 * Runs when the user connected from the app, see [connectForeground].
	 *
	 * This function:
	 * 1. Reads the app info, the connect reason (for the watch address) and the watch name.
	 * 2. Pairs the watch, see [pair].
	 * 3. Gives a watch that connected without its advertised name the name and model of the row
	 *    for the address it reported, also when pairing failed, see
	 *    [ConnectedWatch.useStoredAdvertisedName].
	 * 4. Switches an unrecognised watch to the custom model of that row, also when pairing failed,
	 *    so the time is adjusted with the right clock count. It keeps its model if the address is
	 *    unknown or the row has no custom model.
	 *    If looking up that row fails, steps 3 and 4 are skipped and the watch keeps the name and
	 *    model it connected with.
	 * 5. Requests the watch status and adjusts the time.
	 *
	 * Only pairing errors fail the result, a failed watch name, row lookup, watch status or time
	 * adjustment is logged. Every time adjustment is stored in [PairedWatch], like a background sync.
	 * A watch forgotten meanwhile stops at step 2.
	 *
	 * A device that reports another address than the one the phone connected to isn't paired, and
	 * the row for the address it reported isn't read or changed, it may be another watch's, see
	 * [ownAddress].
	 *
	 * @param watch A connected watch.
	 * @param forgottenBefore The size of [forgotten] before the watch connected.
	 * @return A [Result] that fails if the watch could not be paired.
	 */
	internal suspend fun runForeground(
		watch: ConnectedWatch,
		forgottenBefore: Int = forgotten.value.size,
	): Result<Unit> {
		val result = runSuspendCatching<Unit> {
			val appInfo = AppInfo.fromPacket(watch.query(OpCode.APP_INFO))
			watch.query(OpCode.CONNECT_REASON)
			watch.queryName()
			val reported = checkNotNull(watch.info.value.address) { "Watch address unknown" }
			val address = checkNotNull(ownAddress(watch)) { "${watch.id} reported the address $reported, not its own" }
			pair(watch, address, appInfo, forgottenBefore)
		}.onFailure { error ->
			log.e { "Failed to pair watch: ${error.message}" }
		}
		if (result.exceptionOrNull() is ForgottenWhilePairingException) return result
		// the row found before connecting may be another watch's, and only pair replaces its name
		// and model. Also when pairing failed, the time is adjusted with the model of the row for
		// the address the watch reported, the default one if the address is unknown. Nothing
		// changes after pair succeeded. If the lookup failed, nothing tells whether the name and
		// model the watch connected with are right, it keeps them rather than the default model
		findReportedRow(watch).onSuccess { confirmed ->
			watch.useStoredAdvertisedName(confirmed?.knownAdvertisedName, confirmed?.customModel)
			// a watch the platform gave its name keeps the custom model it connected with, which may
			// be another watch's too, so it takes the row's, the one pair stored if it succeeded. A
			// known watch has no custom model, its features are fixed
			confirmed?.customModel?.let { if (watch.model is CustomWatchModel) watch.useCustomModel(it) }
		}
		watch.requestWatchStatus()
		adjustTimeAndRecord(watch, ownAddress(watch))
		return result
	}

	/**
	 * The stored row for the address the watch reported, null if the address is unknown, another
	 * device's, see [ownAddress], or has no row. Never throws, except for cancellation: a failed
	 * lookup is logged and returned, so [runForeground] still adjusts the time.
	 */
	private suspend fun findReportedRow(watch: ConnectedWatch): Result<PairedWatch?> =
		try {
			Result.success(ownAddress(watch)?.let { pairedWatchRepository.find(it) })
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			log.e { "Failed to look up the stored watch: ${e.message}" }
			Result.failure(e)
		}

	/**
	 * The address [watch] reported, null if it hasn't reported one, or if the phone knows the BLE
	 * address it connected to and the watch reported another one.
	 *
	 * On Android [ConnectedWatch.id] is that BLE address, and a watch reports the same one in its
	 * connect reason, see [WatchInfo.parseConnectReasonPacket]. A device that reports another
	 * address isn't that watch: the row for the reported address may be another paired watch's,
	 * which pairing would overwrite. iOS gives a UUID instead of the BLE address, so there the
	 * reported address is all there is to go by.
	 *
	 * On Android it is [ConnectedWatch.id] itself, in the case the phone uses, so a row is never
	 * stored under another spelling of the same address.
	 */
	private fun ownAddress(watch: ConnectedWatch): String? {
		val reported = watch.info.value.address ?: return null
		if (!BLE_ADDRESS.matches(watch.id)) return reported
		return watch.id.takeIf { reported.equals(it, ignoreCase = true) }
	}

	/**
	 * Runs when the OS woke the app because a paired watch wants to connect.
	 *
	 * This function:
	 * 1. Returns [BackgroundSessionResult.Busy] if this watch is already connected. One the user is
	 *    disconnecting is waited for first, then connected again.
	 * 2. Connects and reads the app info and the connect reason.
	 * 3. Skips watches that aren't paired with this install. Whether the watch connects on its own
	 *    is up to its auto sync setting, a button press is always handled.
	 *    Stores the peripheral id of a paired watch stored without it or with an older one. A watch
	 *    that connected without its advertised name gets the stored one, see
	 *    [ConnectedWatch.useStoredAdvertisedName].
	 * 4. Acts on the connect reason:
	 *    - auto sync: adjusts the time and stores the result in [PairedWatch].
	 *    - manual sync (lower-right short press): the same, and if the user turned on location
	 *      recording, also reads the phone's location and stores it as a
	 *      [xyz.d1n0.data.database.PressedLocation]. The read starts before the time adjustment.
	 *      A watch that disconnects without answering the time write counts as synced, see
	 *      [TimeWriteUnansweredException].
	 *    - setup or default (lower-left long press): adjusts the time like a sync, then keeps the
	 *      connection. The watch is [ConnectionStatus.Ready] once the session is done, the user
	 *      opens it from the paired watch list.
	 *    - find (lower-right long press): if the user turned on find phone, rings the phone for the
	 *      length they set, or until stopped. The ringing goes on after the session, in
	 *      [PhoneFinder], a long press while it rings restarts the timer. The time isn't adjusted.
	 * 5. Disconnects, unless the watch is kept for the app.
	 * 6. Waits for the location read, if one started, so the watch isn't kept connected for it: up to
	 *    10 s from the disconnect, then a recent last known location, see [finishLocationRead].
	 *    Another call for the same watch may run meanwhile, for its next button press.
	 *
	 * The watch is [ConnectionStatus.Syncing] from step 2 until step 5 is done.
	 *
	 * @param peripheral The watch that wants to connect. Its identifier is used to look up its
	 *        stored row before connecting, for its name in case the platform doesn't know the
	 *        peripheral's name, and its custom model, see [PairedWatchRepository.findByPeripheralId].
	 * @param timeout How long the session with the watch may take, the location read after it has
	 *        its own limit.
	 * @param onLettingGo Called before step 5 disconnects the watch, not for a watch that is kept or
	 *        never connected.
	 * @param onWatchReleased Called after step 5, before the location read is waited for. Also when
	 *        the watch is kept for the app or never connected. Not if this throws before, or returns
	 *        [BackgroundSessionResult.Busy] for step 1.
	 */
	suspend fun runBackground(
		peripheral: WatchPeripheral,
		timeout: Duration = 60.seconds,
		onLettingGo: () -> Unit = {},
		onWatchReleased: () -> Unit = {},
	): BackgroundSessionResult {
		var handedOver = false
		try {
			// connectIfIdle decides, this only answers before a session is counted: one for a watch the
			// app holds, e.g. after a repeated presence callback, would show it syncing meanwhile. Not
			// while it connects, which may fail: the session waits for connectIfIdle's lock instead. Nor
			// while it is being let go, connectIfIdle waits for that, asked first: a watch dropped between
			// the two is neither. Other watches don't matter
			val id = Watch.idOf(peripheral)
			if (!connectionManager.isDisconnecting(id) && id in connectionManager.watches.value) {
				return BackgroundSessionResult.Busy.also { log.i { "Background session: $it" } }
			}
			return runBackground(id, timeout, onLettingGo, onWatchReleased) { stored ->
				handedOver = true
				connectionManager.connectIfIdle(peripheral, stored)?.let(::KableConnectedWatch)
			}
		} finally {
			// connectIfIdle closes it from there on. Before, e.g. the session timed out or was
			// cancelled while its row was looked up, nothing else would
			if (!handedOver) peripheral.close()
		}
	}

	/**
	 * @param peripheralId See [Watch.id], the watch's stored row is looked up by it.
	 */
	internal suspend fun runBackground(
		peripheralId: String,
		timeout: Duration = 60.seconds,
		onLettingGo: () -> Unit = {},
		onWatchReleased: () -> Unit = {},
		connectIfIdle: suspend (stored: PairedWatch?) -> ConnectedWatch?,
	): BackgroundSessionResult = coroutineScope {
		// started in this scope rather than inside the timeout, so it outlives the watch session
		var locationRead: LocationRead? = null
		// the connection the notification belongs to, see [WatchConnectionNotifier.savingLocation]
		var connection: Any? = null
		// before the watch connects: forgetting it meanwhile, with its locations deleted, must be seen
		val deletionsAtStart = locationDeletions.value
		// the watch is syncing until it is disconnected, the location read after that isn't counted
		val result = inSession(peripheralId) {
			runWatchSession(
				peripheralId = peripheralId,
				timeout = timeout,
				connectIfIdle = { stored -> connectIfIdle(stored)?.also { connection = it.connection } },
				onLettingGo = onLettingGo,
			) { request ->
				locationRead = LocationRead(request, async { readCurrentLocation() }, deletionsAtStart)
			}
		}
		val read = locationRead
		// the session of an earlier press may still save its location, and keeps the notification up
		val earlierSaving = peripheralId in savingLocations.value
		// before the watch is released: the next press's session may ask for it right after
		if (read != null) savingLocations.update { it + peripheralId }
		val location = try {
			onWatchReleased()
			// the watch is gone, the notification shouldn't say it's still connected meanwhile
			if (read?.fix?.isActive == true || earlierSaving && result !is BackgroundSessionResult.OpenAppRequested) {
				connectionNotifier.savingLocation(peripheralId, connection)
			}
			finishLocationRead(read ?: return@coroutineScope result)
		} finally {
			if (read != null) savingLocations.update { it - peripheralId }
		}
		// the kind only, a Fix holds the phone's position, which doesn't belong in the system log
		log.i { "Location after the button press: ${location::class.simpleName}" }
		if (result is BackgroundSessionResult.Synced) result.copy(location = location) else result
	}

	/**
	 * The part of [runBackground] with the watch connected, disconnects it before returning unless
	 * it waits for the app.
	 *
	 * @param onLettingGo Called before it disconnects the watch.
	 * @param startLocationRead Starts reading the phone's location without waiting for it.
	 */
	private suspend fun runWatchSession(
		peripheralId: String,
		timeout: Duration,
		connectIfIdle: suspend (stored: PairedWatch?) -> ConnectedWatch?,
		onLettingGo: () -> Unit,
		startLocationRead: (LocationRequest) -> Unit,
	): BackgroundSessionResult {
		var watch: ConnectedWatch? = null
		var keepConnected = false
		try {
			val result = withTimeoutOrNull(timeout) {
				val connected = connectIfIdle(pairedWatchRepository.findByPeripheralId(peripheralId))
					?: return@withTimeoutOrNull BackgroundSessionResult.Busy
				watch = connected
				backgroundSession(connected, startLocationRead)
			} ?: BackgroundSessionResult.Failed(IllegalStateException("Timed out after $timeout"))
			keepConnected = result is BackgroundSessionResult.OpenAppRequested
			return result.also { log.i { "Background session: $it" } }
		} catch (e: TimeoutCancellationException) {
			return BackgroundSessionResult.Failed(e).also { log.e { "Background session timed out: ${e.message}" } }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			return BackgroundSessionResult.Failed(e).also { log.e { "Background session failed: ${e.message}" } }
		} finally {
			// still counted as a session until released, so the card doesn't show it Ready meanwhile
			if (!keepConnected) watch?.let {
				onLettingGo()
				withContext(NonCancellable) { disconnectAndAwaitRelease(it) }
			}
		}
	}

	/**
	 * Forgets a paired watch.
	 *
	 * This function:
	 * 1. Unregisters it from [WatchPresenceMonitor], so it no longer wakes the app.
	 * 2. Deletes its [PairedWatch] row.
	 * 3. Disconnects the watch if it is connected, found by address, and waits for its release, see
	 *    [disconnectAndAwaitRelease]: with its card gone, nothing else could let it go. A failed
	 *    disconnect is logged. One still connecting from the app hasn't reported its address yet, its
	 *    session disconnects it once it does, see [connectForeground].
	 *
	 * The watch keeps our app info, connecting to it from the app pairs it again.
	 *
	 * @param address BLE address of the watch.
	 * @param deleteLocations Also deletes the locations recorded with this watch, the user chose
	 *        it in the forget dialog. Kept otherwise, pairing the watch again finds them by address.
	 */
	suspend fun forget(address: String, deleteLocations: Boolean) {
		forget(
			address = address,
			deleteLocations = deleteLocations,
			findConnectedWatch = { connectionManager.findByAddress(address)?.let(::KableConnectedWatch) },
		)
	}

	/**
	 * @param findConnectedWatch The connected watch, if any. Looked up last, a watch still connecting
	 *        may report its address only while the rest runs.
	 */
	internal suspend fun forget(
		address: String,
		deleteLocations: Boolean,
		findConnectedWatch: suspend () -> ConnectedWatch?,
	) {
		pairedWatchRepository.find(address)?.let { presenceMonitor.unregister(it) }
		locationStore.withLock {
			// not cancellable once the lock is held: cancelled after the delete but before the count, a
			// read for the watch paired again would still store its location, see [locationDeletions]
			withContext(NonCancellable) {
				forgotten.update { it + address }
				pairedWatchRepository.remove(address)
				if (deleteLocations) {
					pressedLocationRepository.deleteFor(address)
					locationDeletions.update { it + (address to (it[address] ?: 0) + 1) }
				}
			}
		}
		log.i { "Forgot $address${if (deleteLocations) " and its locations" else ""}" }
		findConnectedWatch()
			?.takeIf { it.info.value.address.equals(address, ignoreCase = true) }
			?.let { disconnectAndAwaitRelease(it) }
	}

	private suspend fun backgroundSession(
		watch: ConnectedWatch,
		startLocationRead: (LocationRequest) -> Unit,
	): BackgroundSessionResult {
		val appInfo = AppInfo.fromPacket(watch.query(OpCode.APP_INFO))
		watch.query(OpCode.CONNECT_REASON)
		// the watch connects right after the button press
		val pressedAt = Clock.System.now()
		val address = checkNotNull(watch.info.value.address) { "Watch address unknown" }
		val connectReason = checkNotNull(watch.info.value.connectReason) { "Connect reason unknown" }

		if (appInfo != installationRepository.appInfo())
			return BackgroundSessionResult.Skipped("$address is paired with another app")
		val stored = pairedWatchRepository.find(address)
			?.let { storePeripheralIdIfChanged(watch, it) }
			?: return BackgroundSessionResult.Skipped("$address is not paired")

		// the row for the address the watch reported decides, the one found before connecting may
		// be missing, e.g. without a peripheral id on iOS, or another watch's: a watch the platform
		// gave no name has its model from this row's name, so a known watch isn't taken for an
		// unrecognised one below
		watch.useStoredAdvertisedName(stored.knownAdvertisedName, stored.customModel)

		// the watch may have become known or unrecognised since it was stored, e.g. after an update
		if (watch.model is CustomWatchModel) {
			storeDefaultCustomModelIfMissing(stored)
			// the time is adjusted with this row's custom model, not one it connected with
			watch.useCustomModel(stored.customModel ?: CustomWatchModel())
		} else clearStoredCustomModel(watch, stored)

		// the user may have renamed the watch since it was paired
		watch.queryName()
		watchDisplayName(watch)?.let { pairedWatchRepository.updateDisplayName(address, it) }

		return when (connectReason) {
			ConnectReason.AUTO_SYNC -> BackgroundSessionResult.Synced(adjustTimeAndRecord(watch, address))

			ConnectReason.MANUAL_SYNC -> {
				if (locationProvider.isSupported && appSettingsRepository.isLocationRecordingEnabled()) {
					val watchName = watchConnectionName(watch, address) ?: address
					startLocationRead(LocationRequest(address, watchName, pressedAt))
				}
				BackgroundSessionResult.Synced(adjustTimeAndRecord(watch, address, acceptUnansweredTimeWrite = true))
			}

			// the watch turns Ready once this session is done, the app can't open it while the time is
			// still being written
			ConnectReason.SETUP, ConnectReason.DEFAULT ->
				BackgroundSessionResult.OpenAppRequested(watch, adjustTimeAndRecord(watch, address))

			ConnectReason.FIND -> BackgroundSessionResult.FoundPhone(rang = ringIfEnabled())
		}
	}

	/** Starts find phone if the user turned it on, the watch is let go right after. */
	private suspend fun ringIfEnabled(): Boolean {
		if (!phoneFinder.isSupported) return false
		val settings = appSettingsRepository.findPhoneSettings()
		if (!settings.enabled) return false
		phoneFinder.ring(settings.ringDuration, forceMaxVolume = settings.maxVolume)
		return true
	}

	/** A fresh fix, waited for until [finishLocationRead] gives up. Never throws, except for cancellation. */
	private suspend fun readCurrentLocation(): LocationResult =
		try {
			locationProvider.currentLocation()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			LocationResult.Failed(e)
		}

	/**
	 * Waits up to [LOCATION_TIMEOUT] from now, after the watch session, for the fix started at the
	 * press. Without one, it stops the read and takes a last known location up to
	 * [LOCATION_MAX_AGE] old. Stores what it got for the press, unless the watch was forgotten
	 * meanwhile, or its locations were deleted with it even if it was paired again since: the user
	 * asked for them gone, a late one mustn't come back.
	 * Never throws, except for cancellation: a failure is returned and logged, the time sync
	 * doesn't depend on it.
	 */
	private suspend fun finishLocationRead(read: LocationRead): LocationResult {
		val fresh = withTimeoutOrNull(LOCATION_TIMEOUT) { read.fix.await() }
		if (fresh == null) read.fix.cancel()
		val result = when (fresh) {
			null, LocationResult.TimedOut -> lastKnownLocation() ?: LocationResult.TimedOut
			else -> fresh
		}
		val request = read.request
		if (result !is LocationResult.Fix) {
			log.w { "No location recorded for ${request.address}: $result" }
			return result
		}
		return try {
			locationStore.withLock {
				// forgotten, or its locations deleted since the press even if it was paired again: the
				// user asked for them gone, a late one mustn't come back. Kept if only forgotten and paired
				// again, the user chose to keep its locations
				val deletedMeanwhile =
					(locationDeletions.value[request.address] ?: 0) != (read.deletionsAtStart[request.address] ?: 0)
				if (deletedMeanwhile || pairedWatchRepository.find(request.address) == null) {
					log.i { "No location recorded for ${request.address}, it was forgotten meanwhile" }
				} else {
					pressedLocationRepository.record(
						watchAddress = request.address,
						watchName = request.watchName,
						pressedAt = request.pressedAt,
						point = result.point,
					)
				}
			}
			result
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			log.e { "Failed to store location for ${request.address}: ${e.message}" }
			LocationResult.Failed(e)
		}
	}

	private suspend fun lastKnownLocation(): LocationResult.Fix? =
		try {
			locationProvider.lastKnownLocation(LOCATION_MAX_AGE)?.let { LocationResult.Fix(it) }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			log.w { "Failed to read the last known location: ${e.message}" }
			null
		}

	/**
	 * Adjusts the time and stores the result in [PairedWatch].
	 *
	 * @param address BLE address of the watch, nothing is stored if it is unknown.
	 * @param acceptUnansweredTimeWrite Counts a [TimeWriteUnansweredException] as a successful
	 *        sync. Only for a lower-right short press: the older GMW-B5000 module takes the time,
	 *        then goes silent instead of answering, with the official app too. A lower-left long
	 *        press gets an answer, and other connect reasons haven't been seen doing it, so they
	 *        still count it as a lost connection.
	 * @return Why the time adjustment failed, null if it succeeded.
	 */
	private suspend fun adjustTimeAndRecord(
		watch: ConnectedWatch,
		address: String?,
		acceptUnansweredTimeWrite: Boolean = false,
	): Throwable? {
		val connectionName = watchConnectionName(watch, address)
		connectionNotifier.timeSyncStarted(watch.id, watch.connection)
		val adjustError = try {
			watch.adjustTime().exceptionOrNull()
		} finally {
			connectionNotifier.timeSyncFinished(watch.id, connectionName, watch.connection)
		}
		val error = if (acceptUnansweredTimeWrite && adjustError is TimeWriteUnansweredException) {
			log.w { "$address disconnected without answering the time write, counted as synced" }
			null
		} else {
			adjustError
		}
		address?.let {
			pairedWatchRepository.recordSync(
				address = it,
				failure = error?.syncFailure,
				errorDetail = error?.syncErrorDetail,
			)
		}
		return error
	}

	/**
	 * Pairs the watch with this install:
	 * 1. Writes our app info if the watch holds another one, then checks the watch stored it.
	 * 2. Stores the watch with its display name and [ConnectedWatch.id], keeping the settings of an
	 *    existing entry, its custom model and intro flag included. A watch that connected without
	 *    its advertised name gets the stored one, see [ConnectedWatch.useStoredAdvertisedName], a
	 *    watch whose name was never known is stored with its address instead. An unrecognised
	 *    watch without a custom model gets the default [CustomWatchModel]. A known watch has none,
	 *    one stored while it wasn't recognised, e.g. before skuare supported it, is cleared with
	 *    its intro flag.
	 * 3. Registers the watch with [WatchPresenceMonitor] for background sync.
	 *
	 * @param forgottenBefore See [runForeground].
	 * @return The stored watch.
	 * @throws ForgottenWhilePairingException If the user forgot the watch meanwhile, it isn't stored.
	 */
	private suspend fun pair(
		watch: ConnectedWatch,
		address: String,
		appInfo: AppInfo,
		forgottenBefore: Int,
	): PairedWatch {
		val ourAppInfo = installationRepository.appInfo()
		if (appInfo != ourAppInfo) {
			log.i { "Pairing $address, it held $appInfo" }
			watch.writeAppInfo(ourAppInfo)
			check(AppInfo.fromPacket(watch.query(OpCode.APP_INFO)) == ourAppInfo) {
				"Watch did not store our app info"
			}
		}

		val existing = pairedWatchRepository.find(address)
		// a watch the platform gave no name, e.g. on iOS, has its model from this row's name, so a
		// known watch paired again isn't stored as an unrecognised one. It replaces a name taken
		// from a row found before connecting, which may be another watch's, a new watch has none
		watch.useStoredAdvertisedName(existing?.knownAdvertisedName, existing?.customModel)
		// the address only stands in for a watch whose name was never known
		val advertisedName = watch.advertisedName ?: address
		val displayName = watchDisplayName(watch) ?: existing?.displayName ?: advertisedName
		val customModel = if (watch.model is CustomWatchModel) {
			existing?.customModel ?: CustomWatchModel()
		} else {
			existing?.customModel?.also { logClearingCustomModel(address, watch) }
			null
		}
		val pairedWatch = existing?.copy(
			advertisedName = advertisedName,
			displayName = displayName,
			peripheralId = watch.id,
			customModel = customModel,
			// the intro is about the custom model, a known watch never shows it
			customModelIntroShown = customModel != null && existing.customModelIntroShown,
		) ?: PairedWatch(
			address = address,
			advertisedName = advertisedName,
			displayName = displayName,
			pairedAt = Clock.System.now(),
			customModel = customModel,
			peripheralId = watch.id,
		)
		return presenceMonitor.register(pairedWatch).also {
			locationStore.withLock {
				if (isForgottenSince(forgottenBefore, address)) throw ForgottenWhilePairingException(address)
				// first, so no two rows hold the id even if storing the watch fails
				pairedWatchRepository.clearPeripheralIdOfOtherWatches(address, watch.id)
				pairedWatchRepository.upsert(it)
			}
		}
	}

	/**
	 * Stores the watch's [PairedWatch.peripheralId] if it differs, e.g. a watch paired before the
	 * column was added, or one iOS gave a new UUID, so it can be found before connecting next time.
	 * Only that column is written, an upsert of [stored] would bring back a row forgotten meanwhile.
	 * [pair] stores it when connecting from the app.
	 *
	 * @return [stored] with the watch's peripheral id, so a later upsert of it keeps the id.
	 */
	private suspend fun storePeripheralIdIfChanged(watch: ConnectedWatch, stored: PairedWatch): PairedWatch {
		if (stored.peripheralId == watch.id) return stored
		log.i { "Storing the peripheral id of ${stored.address}" }
		pairedWatchRepository.updatePeripheralId(stored.address, watch.id)
		return stored.copy(peripheralId = watch.id)
	}

	/**
	 * Stores the default [CustomWatchModel] for an unrecognised watch stored without one, e.g. one
	 * paired while its model was known. The watch already uses it, see [xyz.d1n0.kasio.model.resolveWatchModel], and
	 * the Adjust button and intro only show once it is stored. Only the custom model columns are
	 * written, an upsert of [stored] would bring back a row forgotten meanwhile. [pair] does the
	 * same when connecting from the app.
	 */
	private suspend fun storeDefaultCustomModelIfMissing(stored: PairedWatch) {
		if (stored.customModel != null) return
		log.i { "Storing the default custom model of ${stored.address}, it isn't recognised now" }
		pairedWatchRepository.storeCustomModelIfMissing(stored.address, CustomWatchModel())
	}

	/**
	 * Clears the custom model stored while the watch wasn't recognised, and its intro flag, for a
	 * watch that is a known [xyz.d1n0.kasio.model.WatchModel] now, e.g. after an update added it.
	 * Nothing can edit it then, the Adjust button only shows for custom watches. [pair] does the
	 * same when connecting from the app.
	 */
	private suspend fun clearStoredCustomModel(watch: ConnectedWatch, stored: PairedWatch) {
		if (stored.customModel == null) return
		logClearingCustomModel(stored.address, watch)
		pairedWatchRepository.clearCustomModel(stored.address)
	}

	private fun logClearingCustomModel(address: String, watch: ConnectedWatch) =
		log.i { "Clearing custom model of $address, it is ${watch.model}" }

	/**
	 * Reads the watch name into [Watch.info], a failed read is logged and leaves the name unknown.
	 */
	private suspend fun ConnectedWatch.queryName() {
		runSuspendCatching { query(OpCode.WATCH_NAME) }
			.onFailure { log.w { "Failed to read watch name: ${it.message}" } }
		connectionNotifier.connectionNameUpdated(id, watchConnectionName(this, ownAddress(this)), connection)
	}

	/**
	 * The name the user set on the watch, null if it is unknown or blank.
	 */
	private fun watchDisplayName(watch: ConnectedWatch): String? =
		watch.info.value.name?.value?.takeIf { it.isNotBlank() }

	/** Live watch name, falling back to its stored display name and then advertised model name. */
	private suspend fun watchConnectionName(watch: ConnectedWatch, address: String?): String? =
		watchDisplayName(watch)
			?: address?.let { pairedWatchRepository.find(it)?.displayName?.takeIf { name -> name.isNotBlank() } }
			?: watch.advertisedName

	/** A lower-right short press whose location is to be recorded. */
	private class LocationRequest(val address: String, val watchName: String, val pressedAt: Instant)

	/**
	 * The fresh fix for [request], started at the press.
	 *
	 * @property deletionsAtStart [locationDeletions] when the session began, before the watch connected
	 *           and its address was known, see [finishLocationRead].
	 */
	private class LocationRead(
		val request: LocationRequest,
		val fix: Deferred<LocationResult>,
		val deletionsAtStart: Map<String, Int>,
	)
}
