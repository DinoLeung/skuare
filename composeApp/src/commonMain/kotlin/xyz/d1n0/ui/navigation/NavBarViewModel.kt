package xyz.d1n0.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.helper.runSuspendCatching
import xyz.d1n0.kasio.model.CustomWatchModel
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchErrorPacket

/**
 * @property watch The connection these screens are built for, kept for as long as they live: the
 *           same id may connect again as another [Watch] meanwhile.
 */
class NavBarViewModel(val watch: Watch) : ViewModel(), KoinComponent {
	private val pairedWatchRepository: PairedWatchRepository by inject()
	private val connectionManager: WatchConnectionManager by inject()
	private val log: Log by inject()
	private val lostChangesNotice: LostChangesNotice by inject()

	val watchState: StateFlow<ConnectionState> get() = watch.state

	// the model these screens are built for, a different one rebuilds them, see reloadEvents
	private val builtForModel = watch.model

	/**
	 * Tabs for the connected watch, without the ones for features it doesn't have. Fixed for these
	 * screens, a change of model rebuilds them, see [reloadEvents].
	 */
	val navBarItems: List<NavBarItem> = navBarItemsFor(builtForModel)

	/**
	 * Name to show for the watch's model, e.g. CASIO GA-B2100, null if it didn't advertise one. It
	 * can change while the watch is connected, see [Watch.useStoredAdvertisedName], without
	 * changing the model, which rebuilds the screens instead.
	 */
	val watchName: StateFlow<String?> = watch.identity
		.map { it.advertisedName }
		.stateIn(viewModelScope, SharingStarted.Eagerly, watch.advertisedName)

	/** Whether this is the demo watch, see [Watch.demo]. */
	val isDemo: Boolean = watch.isDemo

	private val _disconnectEvents = MutableSharedFlow<Unit>()
	val disconnectEvents: SharedFlow<Unit> = _disconnectEvents.asSharedFlow()

	private val _isSaving = MutableStateFlow(false)
	val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

	private val _saveFailed = MutableStateFlow(false)

	/** Whether the watch didn't take all of the last save's changes, until [dismissSaveFailure]. */
	val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

	// a save that was cancelled before it ended, e.g. as the watch's scope closed
	private var saveCutOff = false

	// the user chose to disconnect, and was asked about unsaved changes
	private var isDisconnectRequested = false

	// known by now, the watch screens only open after the session read it
	private val address: String? = watch.info.value.address

	// a known watch's features are fixed, it never has a custom model to show
	private val pairedWatch: StateFlow<PairedWatch?> =
		(address?.takeIf { builtForModel is CustomWatchModel }?.let(pairedWatchRepository::observe) ?: flowOf(null))
			.stateIn(viewModelScope, SharingStarted.Eagerly, null)

	/**
	 * The custom model of an unrecognised watch, null for a known watch, which can't be adjusted.
	 * The demo watch isn't stored, its custom model is the one it uses.
	 */
	val customModel: StateFlow<CustomWatchModel?> =
		if (isDemo) MutableStateFlow(builtForModel as? CustomWatchModel).asStateFlow()
		else pairedWatch
			.map { it?.customModel }
			.stateIn(viewModelScope, SharingStarted.Eagerly, null)

	/**
	 * Whether to explain [customModel], until the user dismisses it once.
	 */
	val showCustomModelIntro: StateFlow<Boolean> = pairedWatch
		.map { it?.customModel != null && !it.customModelIntroShown }
		.stateIn(viewModelScope, SharingStarted.Eagerly, false)

	// a channel, not a SharedFlow, which drops an event nobody collects: App settings may cover the
	// watch screens while a custom model is saved. Conflated, two quick saves need one rebuild.
	private val _reloadEvents = Channel<Unit>(Channel.CONFLATED)

	/**
	 * Emitted when the watch's model changes, e.g. after a custom model was saved, or a stored
	 * advertised name decided it, see [Watch.identity]: the watch screens must be rebuilt for its
	 * features. Kept until collected, e.g. once the watch screens are shown again, and delivered
	 * once.
	 */
	val reloadEvents: Flow<Unit> = _reloadEvents.receiveAsFlow()

	private val _watchError = MutableStateFlow<WatchErrorPacket?>(null)

	/**
	 * First error the watch replied with, until the user dismisses it. Later ones are dropped
	 * meanwhile, one failed read often errors on every request, e.g. FF 81 1D for each 1D.
	 */
	val watchError: StateFlow<WatchErrorPacket?> = _watchError.asStateFlow()

	/**
	 * Whether these screens can't use the watch anymore: it disconnected, or
	 * [WatchConnectionManager] let it go without it showing as disconnected, e.g. closed it after a
	 * disconnect that never got there.
	 */
	val isGone: Boolean
		get() = watchState.value is ConnectionState.Disconnected || connectionManager.find(watch.id) !== watch

	init {
		merge(
			watchState.filterIsInstance<ConnectionState.Disconnected>(),
			// held when these screens opened, see NavBarScaffold
			connectionManager.watches
				.map { it[watch.id] === watch }
				.dropWhile { !it }
				.filter { !it },
		)
			// gone for good, a watch let go is closed
			.take(1)
			.onEach { _disconnectEvents.emit(Unit) }
			.launchIn(viewModelScope)

		watch.errors
			.onEach { error -> _watchError.update { it ?: error } }
			.launchIn(viewModelScope)

		watch.identity
			.map { it.model }
			.distinctUntilChanged()
			.filter { it != builtForModel }
			.onEach { _reloadEvents.send(Unit) }
			.launchIn(viewModelScope)
	}

	fun dismissWatchError() {
		_watchError.value = null
	}

	/** Disconnects the watch, [disconnectEvents] follows once it is disconnected. */
	fun disconnect() {
		isDisconnectRequested = true
		viewModelScope.launch { disconnectWatch() }
	}

	/**
	 * Raises [LostChangesNotice] if the watch [isGone] without having all the changes: a save was
	 * cut off or failed, or edits were pending, unless the user chose to disconnect.
	 *
	 * @param hasUnsavedChanges Whether a screen has edits that aren't saved.
	 */
	fun onWatchLost(hasUnsavedChanges: Boolean) {
		val isSaveLost = _isSaving.value || saveCutOff || _saveFailed.value
		if (isSaveLost || (hasUnsavedChanges && !isDisconnectRequested)) lostChangesNotice.raise()
	}

	/** Disconnects the watch, a failure is logged rather than thrown into [viewModelScope]. */
	private suspend fun disconnectWatch() {
		runSuspendCatching { connectionManager.disconnect(watch) }
			.onFailure { log.e { "Failed to disconnect: ${it.message}" } }
	}

	/**
	 * Saves every screen with pending changes one after another, so write sessions
	 * (e.g. the 0x21 clock update session) never interleave with other writes.
	 */
	fun saveAll(screens: Collection<SaveableScreen>) {
		if (_isSaving.value) return
		_isSaving.value = true
		_saveFailed.value = false
		saveCutOff = false

		watch.scope.launch {
			var isFinished = false
			try {
				// map, not all, so a failed screen doesn't keep the next ones from saving
				val taken = screens
					.filter { it.saveState.value.canSave }
					.map { it.save() }
				_saveFailed.value = taken.any { !it }
				isFinished = true
			} finally {
				saveCutOff = !isFinished
				_isSaving.value = false
			}
		}
	}

	fun dismissSaveFailure() {
		_saveFailed.value = false
	}

	fun dismissCustomModelIntro() {
		val address = address ?: return
		viewModelScope.launch { pairedWatchRepository.markCustomModelIntroShown(address) }
	}

	/**
	 * Stores [model] and switches the watch to it, which rebuilds the watch screens, see
	 * [reloadEvents], discarding their unsaved changes. Does nothing while the screens are saving.
	 *
	 * @param disconnect Disconnect instead of rebuilding the screens, [model] is then used once
	 *        the watch reconnects. For when the user came from a [watchError], the watch can
	 *        keep refusing on this connection.
	 *
	 * The demo watch has nothing stored, it only switches to [model].
	 */
	fun saveCustomModel(model: CustomWatchModel, disconnect: Boolean = false) {
		if (_isSaving.value) return
		if (isDemo) {
			// the change of model rebuilds the screens
			watch.useCustomModel(model)
			return
		}
		val address = address ?: return
		viewModelScope.launch {
			if (!pairedWatchRepository.updateCustomModel(address, model)) {
				log.w { "Custom model not stored, $address isn't paired as custom" }
				return@launch
			}
			if (disconnect) {
				log.i { "Disconnecting to recover from a watch error, $model is used on reconnect" }
				isDisconnectRequested = true
				disconnectWatch()
				return@launch
			}
			// last, the change of model rebuilds the screens, which clears this view model
			watch.useCustomModel(model)
		}
	}
}
