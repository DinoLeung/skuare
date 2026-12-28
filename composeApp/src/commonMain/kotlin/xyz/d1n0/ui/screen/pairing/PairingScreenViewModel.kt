package xyz.d1n0.ui.screen.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.permissions.DeniedAlwaysException
import dev.icerock.moko.permissions.DeniedException
import dev.icerock.moko.permissions.Permission
import dev.icerock.moko.permissions.PermissionState
import dev.icerock.moko.permissions.PermissionsController
import dev.icerock.moko.permissions.RequestCanceledException
import dev.icerock.moko.permissions.bluetooth.BLUETOOTH_CONNECT
import dev.icerock.moko.permissions.bluetooth.BLUETOOTH_SCAN
import dev.icerock.moko.permissions.notifications.REMOTE_NOTIFICATION
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.kasio.connection.WatchAdvertisement
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.helper.runSuspendCatching
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.sync.ConnectionStatus
import xyz.d1n0.sync.WatchConnection
import xyz.d1n0.sync.WatchOpenOutcome
import xyz.d1n0.sync.WatchOpenRequests
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.sync.WatchSessionHandler
import xyz.d1n0.sync.connectionIn
import kotlin.time.Duration.Companion.seconds

/**
 * @property locationCounts Recorded locations per watch address, for the forget dialog.
 * @property connections The watches connecting or connected, see [PairedWatch.connectionIn].
 * @property cancellableConnects Ids of the watches with a connect from the list the user can
 *           cancel, see [WatchConnects].
 * @property isOpening The screen took an open request and the watch screens are opening over the
 *           list, until it is shown again. The list connects, opens and disconnects nothing
 *           meanwhile, e.g. a tap while it fades out: a connect would let the watch being opened go.
 * @property isShown The list is the screen on top and takes open requests, see
 *           [PairingScreenViewModel.onListShown]. Not while it slides in or out.
 * @property connectError Why connecting or pairing a watch from the app failed, until the screen showed it,
 *           see [PairingUiEvent.ConnectErrorShown].
 */
data class PairingUiState(
	val isSearching: Boolean = false,
	val isOpening: Boolean = false,
	val isShown: Boolean = false,
	val connectError: Throwable? = null,
	val pairedWatches: List<PairedWatch> = emptyList(),
	val locationCounts: Map<String, Int> = emptyMap(),
	val connections: List<WatchConnection> = emptyList(),
	val cancellableConnects: Set<String> = emptySet(),
	val scanPermissionState: PermissionState = PermissionState.NotDetermined,
	val connectPermissionState: PermissionState = PermissionState.NotDetermined,
) {
	val isPermissionGranted: Boolean
		get() = scanPermissionState == PermissionState.Granted && connectPermissionState == PermissionState.Granted

	/**
	 * Whether a Ready watch can be opened now. An Open tap otherwise would find nothing to take its
	 * request, e.g. while the list slides back in from the watch screens.
	 */
	val canOpen: Boolean
		get() = isShown && !isOpening

	/**
	 * Whether a Ready watch can be disconnected now. Not while the watch screens open, the tap is
	 * ignored then, see [PairingScreenViewModel.onEvent]. Unlike [canOpen] it works while the list
	 * slides in.
	 */
	val canDisconnect: Boolean
		get() = !isOpening

	/** Whether [connection] is a connect from the list the user can cancel, not a background sync. */
	fun canCancel(connection: WatchConnection): Boolean =
		connection.status != ConnectionStatus.Ready && connection.id in cancellableConnects

	/**
	 * The [cancellableConnects] with no card to cancel them from: a new watch, or on iOS a paired
	 * one that hasn't reported its address yet, see [PairedWatch.connectionIn].
	 */
	val connectsWithoutCard: Set<String>
		get() = cancellableConnects.filterTo(mutableSetOf()) { id ->
			pairedWatches.none {
				// also by address, the card's connection shows a moment after its connect starts
				it.address.equals(id, ignoreCase = true) || it.connectionIn(connections)?.id == id
			}
		}
}

sealed interface PairingUiEvent {
	object Search : PairingUiEvent
	object StopSearching : PairingUiEvent
	object RequestPermissions : PairingUiEvent
	object StartDemo : PairingUiEvent
	data class Connect(val peripheral: WatchPeripheral) : PairingUiEvent
	data class Forget(val address: String, val deleteLocations: Boolean) : PairingUiEvent

	/** Opens the watch screens for the connection with this [WatchConnection.id], once it is Ready. */
	data class Open(val watchId: String) : PairingUiEvent

	/** Disconnects the connection with this [WatchConnection.id], once it is Ready. */
	data class Disconnect(val watchId: String) : PairingUiEvent

	/**
	 * Cancels the connects from the list of the watches with these [WatchConnection.id]s, also while
	 * they pair or sync. The watches are disconnected.
	 */
	data class CancelConnect(val watchIds: Set<String>) : PairingUiEvent

	/**
	 * The screen showed [error]. A later error that replaced it stays, for the screen to show.
	 */
	class ConnectErrorShown(val error: Throwable) : PairingUiEvent
}

class PairingScreenViewModel(
	val permissionsController: PermissionsController,
) : ViewModel(), KoinComponent {
	private companion object {
		/** How long the demo watch's open request waits for the screen to collect it. */
		val OPEN_REQUEST_TIMEOUT = 1.seconds
	}

	val log: Log by inject()
	private val watchConnectionManager: WatchConnectionManager by inject()
	private val watchSessionHandler: WatchSessionHandler by inject()
	private val pairedWatchRepository: PairedWatchRepository by inject()
	private val pressedLocationRepository: PressedLocationRepository by inject()
	private val presenceMonitor: WatchPresenceMonitor by inject()
	private val watchOpenRequests: WatchOpenRequests by inject()

	private val _state = MutableStateFlow(PairingUiState())
	val state: StateFlow<PairingUiState> = _state.asStateFlow()

	private val connects = WatchConnects { ids -> _state.update { it.copy(cancellableConnects = ids) } }

	private val search = WatchSearch<WatchAdvertisement>(
		scope = viewModelScope,
		advertisements = { Watch.scanner.advertisements },
		isHeld = { watchSessionHandler.isHeld(Watch.idOf(it)) },
		connect = {
			// cancelled with the whole search, which would find the watch again and connect it
			connects.run(Watch.idOf(it), onCancel = ::stopSearching) {
				connect(it.peripheral(), advertisedName = it.name, unlessHeld = true)
			}
		},
		onFailure = {
			log.e { "Failed to search: ${it.message}" }
			_state.update { state -> state.copy(connectError = it) }
		},
		onSearching = { searching -> _state.update { it.copy(isSearching = searching) } },
	)

	// no buffer: a request sent while the screen isn't collecting, e.g. a second tap after the watch
	// screens opened, is dropped rather than opening them again once the list is back
	private val _openRequests = Channel<Watch>(Channel.RENDEZVOUS, onUndeliveredElement = ::onOpenRequestLost)

	/**
	 * [Watch.id]s of watches to open the watch screens for, each one once, only while the screen
	 * collects them. The screen navigates, this view model outlives the navigation it was created
	 * with, e.g. when the activity is recreated.
	 */
	val openRequests: Flow<String> = _openRequests.receiveAsFlow().map { it.id }

	/**
	 * Called for a request not delivered: its send was cancelled, e.g. [startDemo]'s timed out, or
	 * the screen took it and stopped collecting before acting on it, e.g. the list paused right
	 * then. The list stays, and a demo watch is let go: it has no card to open or disconnect it
	 * from. Called synchronously wherever that happened.
	 *
	 * The disconnect starts atomically and isn't cancellable: the screen may have stopped collecting
	 * because this view model was cleared, e.g. back left the app, and a plain launch on its
	 * cancelled scope never runs. Nothing else would let the demo watch go then.
	 */
	@OptIn(DelicateCoroutinesApi::class) // CoroutineStart.ATOMIC
	private fun onOpenRequestLost(watch: Watch) {
		_state.update { it.copy(isOpening = false) }
		if (watch.isDemo) viewModelScope.launch(start = CoroutineStart.ATOMIC) {
			withContext(NonCancellable) { disconnect(watch) }
		}
	}

	/**
	 * The permissions are asked for once while this view model lives. A closed prompt resumes the
	 * screen, which would ask again at once, and coming back from the watch screens, which keep it
	 * on the back stack, would too.
	 */
	private var hasRequestedPermissions = false

	init {
		viewModelScope.launch {
			pairedWatchRepository.observeAll().collect { watches ->
				_state.update { it.copy(pairedWatches = watches) }
			}
		}

		viewModelScope.launch {
			pressedLocationRepository.observeCounts().collect { counts ->
				_state.update { it.copy(locationCounts = counts) }
			}
		}

		// a request from outside, e.g. a notification tap, opens a watch over the list. Like onOpening,
		// the list takes no more taps meanwhile and drops the error it showed, and a scan left running
		// would go on behind the watch screens. Only once the watch opens, not
		// for a request that shows the list. A watch the scan found already is being paired, which
		// isn't cancelled. isOpening ends when the list is shown again, as the watch opens over it, or
		// when the open is declined
		viewModelScope.launch {
			watchOpenRequests.outcomes.collect {
				if (it is WatchOpenOutcome.Open) {
					stopScanning()
					_state.update { state -> state.copy(isOpening = true, connectError = null) }
				}
				// the watch went before its screens could open: nothing is opening, the list takes taps again.
				// After the Open it answers, the outcomes are in order
				if (it is WatchOpenOutcome.Declined) _state.update { state -> state.copy(isOpening = false) }
			}
		}

		viewModelScope.launch {
			watchSessionHandler.connections.collect { connections ->
				_state.update { it.copy(connections = connections) }
			}
		}
	}

	fun onEvent(event: PairingUiEvent) {
		// the watch screens are opening, see PairingUiState.isOpening. A picked watch isn't connected,
		// nothing else would close it
		if (_state.value.isOpening) when (event) {
			PairingUiEvent.Search, PairingUiEvent.StartDemo, is PairingUiEvent.Open,
			is PairingUiEvent.Disconnect, is PairingUiEvent.CancelConnect -> return

			// the user's call, it may be the watch being opened: done once the list is shown again
			is PairingUiEvent.Forget -> return run { deferredForgets += event }

			is PairingUiEvent.Connect -> return event.peripheral.close()
			else -> Unit
		}
		when (event) {
			PairingUiEvent.RequestPermissions -> checkPermissions()
			PairingUiEvent.Search -> search.start()
			PairingUiEvent.StopSearching -> stopSearching()
			PairingUiEvent.StartDemo -> onStartDemo()
			is PairingUiEvent.ConnectErrorShown -> _state.update {
				if (it.connectError === event.error) it.copy(connectError = null) else it
			}
			is PairingUiEvent.Connect -> viewModelScope.launch {
				val job = coroutineContext.job
				connects.run(Watch.idOf(event.peripheral), onCancel = { job.cancel() }) {
					connect(event.peripheral)
				}
			}
			is PairingUiEvent.CancelConnect -> event.watchIds.forEach(connects::cancel)
			is PairingUiEvent.Forget -> forget(event)
			// checked again here, the status may have changed since the card was drawn. A search left
			// running behind the watch screens would keep scanning where the user can't see it
			is PairingUiEvent.Open -> watchSessionHandler.findReady(event.watchId)?.let {
				if (_openRequests.trySend(it).isSuccess) onOpening()
			}
			// a search still scanning would find the watch once it is let go, if it advertises again, and
			// pair it: the user has to search again for that
			is PairingUiEvent.Disconnect -> watchSessionHandler.findReady(event.watchId)?.let {
				stopScanning()
				viewModelScope.launch { disconnect(it) }
			}
		}
	}

	/** Forgets taken while the watch screens opened, see [onEvent]. */
	private val deferredForgets = mutableListOf<PairingUiEvent.Forget>()

	private fun forget(event: PairingUiEvent.Forget) {
		// like Disconnect, forgetting a connected watch lets it go. One with no connection on its card
		// is left out, forgetting it doesn't end the search
		val watch = _state.value.pairedWatches.firstOrNull { it.address == event.address }
		if (watch?.connectionIn(_state.value.connections) != null) stopScanning()
		viewModelScope.launch {
			watchSessionHandler.forget(event.address, deleteLocations = event.deleteLocations)
		}
	}

	/**
	 * Runs the [deferredForgets] still waiting: the list is never shown again once this view model
	 * is cleared, e.g. the activity finished from the watch screens, and the user's forget would be
	 * lost. Started atomically and not cancellable, [viewModelScope] is already cancelled here and a
	 * plain launch on it never runs.
	 */
	@OptIn(DelicateCoroutinesApi::class) // CoroutineStart.ATOMIC
	override fun onCleared() {
		deferredForgets.toList().also { deferredForgets.clear() }.forEach { event ->
			viewModelScope.launch(start = CoroutineStart.ATOMIC) {
				withContext(NonCancellable) {
					runSuspendCatching {
						watchSessionHandler.forget(event.address, deleteLocations = event.deleteLocations)
					}.onFailure { log.e { "Failed to forget ${event.address}: ${it.message}" } }
				}
			}
		}
		super.onCleared()
	}

	/**
	 * The screen took an open request, see [PairingUiState.isOpening]. An error the list showed
	 * isn't kept for when it is back.
	 */
	private fun onOpening() {
		stopScanning()
		_state.update { it.copy(isOpening = true, connectError = null) }
	}

	/**
	 * Connects and pairs the watch. It stays on the list, the user opens it once it is Ready.
	 *
	 * @param advertisedName See [WatchConnectionManager.connect].
	 * @param unlessHeld Leaves the watch alone if it is connected by now, see
	 *        [WatchSessionHandler.connectForegroundUnlessHeld].
	 * @return False if the watch was left alone.
	 */
	private suspend fun connect(
		peripheral: WatchPeripheral,
		advertisedName: String? = null,
		unlessHeld: Boolean = false,
	): Boolean {
		var skipped = false
		// a failed pairing is logged by the session, a watch without a card is disconnected there
		runSuspendCatching {
			if (unlessHeld) {
				watchSessionHandler.connectForegroundUnlessHeld(peripheral, advertisedName).also { skipped = it == null }
			} else {
				watchSessionHandler.connectForeground(peripheral, advertisedName)
			}
		}
			.onFailure {
				log.e { "Failed to connect: ${it.message}" }
				_state.update { state -> state.copy(connectError = it) }
			}
			// a pairing that failed: the watch may stay on the list, with a card to open it from
			.onSuccess { paired -> paired?.exceptionOrNull()?.let { error -> _state.update { it.copy(connectError = error) } } }
		return !skipped
	}

	/** The [startDemo] running, see [onStartDemo]. */
	private var demoJob: Job? = null

	/**
	 * Starts [startDemo], unless one is running or the demo watch is connected, e.g. a second tap
	 * while the list is leaving: its connect would let the demo watch being opened go, and that
	 * one's disconnect closes the watch screens again. This view model lives on below them. One
	 * being let go, e.g. right after back from its screens, is no longer shown and doesn't count.
	 */
	private fun onStartDemo() {
		val demoShown = watchConnectionManager.find(Watch.DEMO_ID) != null &&
			!watchConnectionManager.isDisconnecting(Watch.DEMO_ID)
		if (demoJob?.isActive == true || demoShown) return
		demoJob = viewModelScope.launch { startDemo() }
	}

	/**
	 * Opens the watch screens with the demo watch straight away, see [Watch.demo]: it has no card
	 * on the list to open it from. Skips the session a real watch gets, so nothing is paired or
	 * stored.
	 */
	private suspend fun startDemo() {
		stopScanning()
		// the demo watch is held before this resumes with it, onListShown must not take it for a
		// stray meanwhile. Set together with sendingDemo, nothing runs between
		startingDemo = true
		val demo = try {
			watchConnectionManager.connectDemo().also { sendingDemo = it }
		} finally {
			startingDemo = false
		}
		// waits a moment for the screen, which may still be opening another watch. Not collected by
		// then, e.g. App settings opened meanwhile: with no card to open it from, the demo watch
		// would stay connected with nothing to disconnect it from. A request the screen took but never
		// acted on is caught by onOpenRequestLost
		var sent = false
		try {
			sent = withTimeoutOrNull(OPEN_REQUEST_TIMEOUT) { _openRequests.send(demo) } != null
			if (sent) onOpening()
		} finally {
			// another tap's demo may have taken its place meanwhile
			if (sendingDemo === demo) sendingDemo = null
			// also when this view model was cleared meanwhile, e.g. back left the app: nothing would
			// let it go until the list is shown again. onOpenRequestLost lets a timed out send go too,
			// and one the screen took but never acted on. Both can run, disconnecting a watch already
			// let go does nothing
			if (!sent) withContext(NonCancellable) { disconnect(demo) }
		}
	}

	/** The demo watch whose open request [startDemo] is sending, see [onListShown]. */
	private var sendingDemo: Watch? = null

	/** [startDemo] is connecting the demo watch, which isn't [sendingDemo] yet, see [onListShown]. */
	private var startingDemo = false

	/**
	 * Called each time the list is the screen on top again, e.g. back from the watch screens or
	 * App settings, or the app coming back to the front. Ends [PairingUiState.isOpening].
	 * A demo watch still connected then isn't open, back from its screens disconnects it, so its
	 * open request was lost: it has no card to open or disconnect it from, so it would
	 * stay connected with nothing to end it. Not one whose request is still on its way, e.g. to a
	 * list shown again after the activity was recreated.
	 */
	fun onListShown() {
		_state.update { it.copy(isOpening = false, isShown = true) }
		deferredForgets.toList().also { deferredForgets.clear() }.forEach(::forget)
		watchConnectionManager.find(Watch.DEMO_ID)?.takeIf { it !== sendingDemo && !startingDemo }?.let { demo ->
			viewModelScope.launch { disconnect(demo) }
		}
	}

	/** Called each time the list stops being the screen on top, see [PairingUiState.isShown]. */
	fun onListHidden() {
		_state.update { it.copy(isShown = false) }
	}

	/** Disconnects [watch], a failure is logged rather than thrown into [viewModelScope]. */
	private suspend fun disconnect(watch: Watch) {
		runSuspendCatching { watchConnectionManager.disconnect(watch) }
			.onFailure { log.e { "Failed to disconnect: ${it.message}" } }
	}

	private fun stopSearching(): Unit = search.stop()

	private fun stopScanning() = search.stopScanning()

//    permissionsController.providePermission(Permission.BLUETOOTH_LE)
//    permissionsController.providePermission(Permission.BACKGROUND_LOCATION)

	private fun checkPermissions() = viewModelScope.launch {
		_state.update {
			// not asked for where the picker grants them: on iOS asking creates a CBCentralManager, too
			// early for AccessorySetupKit
			if (watchPickerGrantsBluetooth) it.copy(
				scanPermissionState = PermissionState.Granted,
				connectPermissionState = PermissionState.Granted,
			)
			else it.copy(
				scanPermissionState = permissionsController.getPermissionState(Permission.BLUETOOTH_SCAN),
				connectPermissionState = permissionsController.getPermissionState(Permission.BLUETOOTH_CONNECT)
			)
		}
		// later resumes only read the states, e.g. after the user allowed them in the settings
		if (hasRequestedPermissions) return@launch
		hasRequestedPermissions = true
		if (_state.value.scanPermissionState != PermissionState.Granted) requestScanPermission()
		// Android asks for both with the same Nearby devices prompt, so not right after a denial of it
		if (_state.value.scanPermissionState == PermissionState.Granted &&
			_state.value.connectPermissionState != PermissionState.Granted
		) requestConnectionPermission()
		// Required for Android to show the ongoing connection notification in the notification shade.
		if (presenceMonitor.isSupported) requestNotificationPermission()
	}

	private suspend fun requestScanPermission() = requestBluetoothPermission(
		permission = Permission.BLUETOOTH_SCAN,
		currentState = { scanPermissionState },
		updateState = { copy(scanPermissionState = it) },
	)

	private suspend fun requestConnectionPermission() = requestBluetoothPermission(
		permission = Permission.BLUETOOTH_CONNECT,
		currentState = { connectPermissionState },
		updateState = { copy(connectPermissionState = it) },
	)

	private suspend fun requestBluetoothPermission(
		permission: Permission,
		currentState: PairingUiState.() -> PermissionState,
		updateState: PairingUiState.(PermissionState) -> PairingUiState,
	) {
		// The system won't prompt again, so the permission stays denied until it's allowed in the
		// settings. Without a request there's no result to read it as granted from.
		if (state.value.currentState() == PermissionState.DeniedAlways) return
		runSuspendCatching {
			permissionsController.providePermission(permission)
		}.onSuccess {
			_state.value = _state.value.updateState(PermissionState.Granted)
		}.onFailure {
			val newPermissionState = when (it) {
				is DeniedAlwaysException -> PermissionState.DeniedAlways
				is DeniedException -> PermissionState.Denied
				is RequestCanceledException -> PermissionState.NotDetermined
				else -> PermissionState.NotDetermined
			}
			_state.value = _state.value.updateState(newPermissionState)
		}
	}

	private suspend fun requestNotificationPermission() {
		val permissionState = permissionsController.getPermissionState(Permission.REMOTE_NOTIFICATION)
		if (permissionState == PermissionState.Granted || permissionState == PermissionState.DeniedAlways) return
		runSuspendCatching { permissionsController.providePermission(Permission.REMOTE_NOTIFICATION) }
			.onFailure { log.i { "Notification permission not granted: ${it.message}" } }
	}
}
