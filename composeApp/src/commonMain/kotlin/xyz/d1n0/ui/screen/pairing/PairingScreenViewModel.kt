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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.helper.runSuspendCatching
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.sync.WatchSessionHandler

/**
 * @property locationCounts Recorded locations per watch address, for the forget dialog.
 */
data class PairingUiState(
	val isSearching: Boolean = false,
	val pairedWatches: List<PairedWatch> = emptyList(),
	val locationCounts: Map<String, Int> = emptyMap(),
	val scanPermissionState: PermissionState = PermissionState.NotDetermined,
	val connectPermissionState: PermissionState = PermissionState.NotDetermined,
) {
	val isPermissionGranted: Boolean
		get() = scanPermissionState == PermissionState.Granted && connectPermissionState == PermissionState.Granted
}

sealed interface PairingUiEvent {
	object Search : PairingUiEvent
	object StopSearching : PairingUiEvent
	object RequestPermissions : PairingUiEvent
	object StartDemo : PairingUiEvent
	data class Connect(val peripheral: WatchPeripheral) : PairingUiEvent
	data class Forget(val address: String, val deleteLocations: Boolean) : PairingUiEvent
}

class PairingScreenViewModel(
	/** Opens the watch screens for the connected watch with this [Watch.id]. */
	val onConnect: (watchId: String) -> Unit,
	val permissionsController: PermissionsController,
) : ViewModel(), KoinComponent {
	val log: Log by inject()
	private val watchConnectionManager: WatchConnectionManager by inject()
	private val watchSessionHandler: WatchSessionHandler by inject()
	private val pairedWatchRepository: PairedWatchRepository by inject()
	private val pressedLocationRepository: PressedLocationRepository by inject()
	private val presenceMonitor: WatchPresenceMonitor by inject()

	private val _state = MutableStateFlow(PairingUiState())
	val state: StateFlow<PairingUiState> = _state.asStateFlow()

	private var searchJob: Job? = null
	private var hasRequestedNotificationPermission = false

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

		// a watch connected in background after a lower-left long press, the app was opened for it.
		// The background session already checked pairing and adjusted the time, and the watch is in
		// WatchConnectionManager, so the watch screens can use it straight away
		viewModelScope.launch {
			watchSessionHandler.pendingForegroundWatch.filterNotNull().collect {
				watchSessionHandler.takePendingForegroundWatch()?.let { watch ->
					stopSearching()
					onConnect(watch.id)
				}
			}
		}
	}

	fun onEvent(event: PairingUiEvent) = when (event) {
		PairingUiEvent.RequestPermissions -> checkPermissions()
		PairingUiEvent.Search -> startSearching()
		PairingUiEvent.StopSearching -> stopSearching()
		PairingUiEvent.StartDemo -> viewModelScope.launch { startDemo() }
		is PairingUiEvent.Connect -> viewModelScope.launch { connect(event.peripheral) }
		is PairingUiEvent.Forget -> viewModelScope.launch {
			watchSessionHandler.forget(event.address, deleteLocations = event.deleteLocations)
		}
	}

	private fun startSearching() {
		searchJob = viewModelScope.launch {
			_state.update { it.copy(isSearching = true) }
			// TODO: what if there are more than 1 peripheral found
			Watch.scanner.advertisements.firstOrNull()?.let {
				connect(it.peripheral(), advertisedName = it.name)
				stopSearching()
			}
		}
	}

	/** @param advertisedName See [WatchConnectionManager.connect]. */
	private suspend fun connect(peripheral: WatchPeripheral, advertisedName: String? = null) {
		val watch = watchConnectionManager.connect(peripheral, advertisedName)
		watchSessionHandler.runForeground(watch)
		onConnect(watch.id)
	}

	/**
	 * Opens the watch screens with the demo watch, see [Watch.demo]. Skips the session a real
	 * watch gets, so nothing is paired or stored.
	 */
	private suspend fun startDemo() {
		stopSearching()
		val demo = watchConnectionManager.connectDemo()
		onConnect(demo.id)
	}

	private fun stopSearching() {
		searchJob?.cancel().also {
			_state.update { it.copy(isSearching = false) }
		}
	}

//    permissionsController.providePermission(Permission.BLUETOOTH_LE)
//    permissionsController.providePermission(Permission.BACKGROUND_LOCATION)

	private fun checkPermissions() = viewModelScope.launch {
		_state.update {
			it.copy(
				scanPermissionState = permissionsController.getPermissionState(Permission.BLUETOOTH_SCAN),
				connectPermissionState = permissionsController.getPermissionState(Permission.BLUETOOTH_CONNECT)
			)
		}
		if (_state.value.scanPermissionState != PermissionState.Granted) requestScanPermission()
		if (_state.value.connectPermissionState != PermissionState.Granted) requestConnectionPermission()
		// Required for Android to show the ongoing connection notification in the notification shade.
		if (presenceMonitor.isSupported && !hasRequestedNotificationPermission) requestNotificationPermission()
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

	/**
	 * Asks once per visit of this screen, so denying it doesn't bring the dialog back on every resume.
	 */
	private suspend fun requestNotificationPermission() {
		hasRequestedNotificationPermission = true
		val permissionState = permissionsController.getPermissionState(Permission.REMOTE_NOTIFICATION)
		if (permissionState == PermissionState.Granted || permissionState == PermissionState.DeniedAlways) return
		runSuspendCatching { permissionsController.providePermission(Permission.REMOTE_NOTIFICATION) }
			.onFailure { log.i { "Notification permission not granted: ${it.message}" } }
	}
}
