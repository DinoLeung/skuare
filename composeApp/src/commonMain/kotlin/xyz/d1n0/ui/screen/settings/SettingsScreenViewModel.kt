package xyz.d1n0.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.kasio.constant.AutoSyncDelay
import xyz.d1n0.kasio.constant.BacklightDuration
import xyz.d1n0.kasio.constant.ConnectionTimeout
import xyz.d1n0.kasio.constant.DateFormat
import xyz.d1n0.Log
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.constant.FontStyle
import xyz.d1n0.kasio.constant.HandGroup
import xyz.d1n0.kasio.constant.WeekdayLanguage
import xyz.d1n0.kasio.model.ConnectionSettings
import xyz.d1n0.kasio.model.handAdjuster
import xyz.d1n0.ui.component.HandAdjustUiState
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchInfo
import xyz.d1n0.kasio.model.WatchName
import xyz.d1n0.kasio.model.WatchPreferences
import xyz.d1n0.kasio.model.WatchSettings
import xyz.d1n0.kasio.model.requestConnectionSettings
import xyz.d1n0.kasio.model.requestName
import xyz.d1n0.kasio.model.requestWatchSettings
import xyz.d1n0.kasio.model.writeConnectionSettings
import xyz.d1n0.kasio.model.writeName
import xyz.d1n0.kasio.model.writeWatchSettings
import xyz.d1n0.ui.boilerplate.followWatch
import xyz.d1n0.ui.boilerplate.updateCatching
import xyz.d1n0.ui.boilerplate.wasTaken
import xyz.d1n0.ui.boilerplate.writeAndReadBack
import xyz.d1n0.ui.navigation.SaveState
import xyz.d1n0.ui.navigation.SaveableScreen

data class SettingsUiState(
	val isNameInitialized: Boolean = false,
	val isNameLoading: Boolean = false,
	val savedName: WatchName = defaultWatchName,
	val pendingName: WatchName = defaultWatchName,
	val pendingNameError: Throwable? = null,
	/** A refused name as typed, so its field shows what to delete, see [nameText]. */
	val rejectedName: String? = null,

	val isWatchSettingsInitialized: Boolean = false,
	val isWatchSettingsLoading: Boolean = false,
	val savedWatchSettings: WatchSettings = defaultWatchSettings,
	val pendingWatchSettings: WatchSettings = defaultWatchSettings,
	val pendingWatchSettingsError: Throwable? = null,
	// Only watches with a font style setting, see [xyz.d1n0.kasio.model.WatchFeatures.hasFontStyle]
	val hasFontStyle: Boolean = false,
	// Only watches that can change it, see [xyz.d1n0.kasio.model.WatchFeatures.hasWeekdayLanguage]
	val hasWeekdayLanguage: Boolean = true,
	// Only analog watches, see [xyz.d1n0.kasio.model.WatchFeatures.canAdjustHands]
	val canAdjustHands: Boolean = false,
	// The hand adjust session, null when none is running
	val handAdjust: HandAdjustUiState? = null,

	val isConnectionSettingsInitialized: Boolean = false,
	val isConnectionSettingsLoading: Boolean = false,
	/** Whether the save is running, editing is locked meanwhile, see [isLoading]. */
	val isSaving: Boolean = false,
	val savedConnectionSettings: ConnectionSettings = defaultConnectionSettings,
	val pendingConnectionSettings: ConnectionSettings = defaultConnectionSettings,
	val pendingConnectionSettingsError: Throwable? = null,
) {
	/** What the name field shows. */
	val nameText: String
		get() = rejectedName ?: pendingName.value

	val isInitialized: Boolean
		get() = isNameInitialized && isWatchSettingsInitialized && isConnectionSettingsInitialized

	/** Locks editing. A watch error ends the sections' loading, a save stays locked until it ends. */
	val isLoading: Boolean
		get() = isNameLoading || isWatchSettingsLoading || isConnectionSettingsLoading || isSaving

	val hasUpdates: Boolean
		get() = isNameUpdated || isWatchSettingsUpdated || isConnectionSettingsUpdated

	val hasErrors: Boolean
		get() = pendingNameError != null || pendingWatchSettingsError != null || pendingConnectionSettingsError != null

	val isNameUpdated: Boolean
		get() = savedName != pendingName

	val isWatchSettingsUpdated: Boolean
		get() = savedWatchSettings != pendingWatchSettings

	val isConnectionSettingsUpdated: Boolean
		get() = savedConnectionSettings != pendingConnectionSettings
}

sealed interface SettingsUiEvent {
	object RequestName : SettingsUiEvent
	object RequestWatchSettings : SettingsUiEvent
	object RequestConnectionSettings : SettingsUiEvent
	data class NameInputChange(val name: String) : SettingsUiEvent
	data class Is24HourChange(val is24Hour: Boolean) : SettingsUiEvent
	data class IsMutedChange(val isMuted: Boolean) : SettingsUiEvent
	data class AutoBacklightChange(val enable: Boolean) : SettingsUiEvent
	data class PowerSavingChange(val enable: Boolean) : SettingsUiEvent
	data class BacklightDurationChange(val backlightDuration: BacklightDuration) : SettingsUiEvent
	data class DateFormatChange(val dateFormat: DateFormat) : SettingsUiEvent
	data class WeekdayLanguageChange(val weekdayLanguage: WeekdayLanguage) : SettingsUiEvent
	data class FontStyleChange(val fontStyle: FontStyle) : SettingsUiEvent
	data class AutoSyncChange(val enable: Boolean) : SettingsUiEvent
	data class AutoSyncDelayChange(val minutes: Int) : SettingsUiEvent
	data class ConnectionTimeoutChange(val connectionTimeout: ConnectionTimeout) : SettingsUiEvent
	data class HandGroupSelected(val group: HandGroup) : SettingsUiEvent
	data class HandAdjustStepsChange(val steps: Int) : SettingsUiEvent
	object HandAdjustStepAnticlockwise : SettingsUiEvent
	object HandAdjustStepClockwise : SettingsUiEvent
	object HandAdjustSet : SettingsUiEvent
	object HandAdjustFinish : SettingsUiEvent
}

class SettingsScreenViewModel(private val watch: Watch) : ViewModel(), KoinComponent, SaveableScreen {
	private val pairedWatchRepository: PairedWatchRepository by inject()
	private val log: Log by inject()
	private val watchInfo: StateFlow<WatchInfo> = watch.info

	private val _uiState = MutableStateFlow(
		SettingsUiState(
			hasFontStyle = watch.model.hasFontStyle,
			hasWeekdayLanguage = watch.model.hasWeekdayLanguage,
			canAdjustHands = watch.model.canAdjustHands,
		)
	)
	val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

	private var handAdjustSession: HandAdjustSession? = null
	private var handAdjustStateJob: Job? = null

	override val saveState: StateFlow<SaveState> = _uiState
		.map { SaveState(hasUpdates = it.hasUpdates, isLoading = it.isLoading, hasErrors = it.hasErrors) }
		.stateIn(viewModelScope, SharingStarted.Eagerly, SaveState())

	init {
		// a request the watch errors on gets no reply, stop waiting for it,
		// settings that weren't read stay uninitialized and disabled
		viewModelScope.launch {
			watch.errors.collect {
				_uiState.update {
					it.copy(
						isNameLoading = false,
						isWatchSettingsLoading = false,
						isConnectionSettingsLoading = false,
					)
				}
			}
		}
		viewModelScope.launch {
			// a section follows the watch when the watch's own value changes, so the reply to one section
			// doesn't reset another's edits, or end its loading, while several are being saved
			watchInfo.collect { info ->
				_uiState.updateCatching(
					transform = {
						val pendingName = followWatch(
							pending = it.pendingName,
							saved = it.savedName,
							reported = info.name,
						)
						// a refused name is an edit of the old one, drop it with its error
						val isNameReplaced = pendingName != it.pendingName
						it.copy(
							savedName = info.name ?: defaultWatchName,
							savedWatchSettings = info.watchSettings ?: defaultWatchSettings,
							savedConnectionSettings = info.connectionSettings
								?: defaultConnectionSettings,

							pendingName = pendingName,
							pendingNameError = if (isNameReplaced) null else it.pendingNameError,
							rejectedName = if (isNameReplaced) null else it.rejectedName,
							pendingWatchSettings = followWatch(
								pending = it.pendingWatchSettings,
								saved = it.savedWatchSettings,
								reported = info.watchSettings,
							),
							pendingConnectionSettings = followWatch(
								pending = it.pendingConnectionSettings,
								saved = it.savedConnectionSettings,
								reported = info.connectionSettings,
							),
						)
					},
					onSuccess = {
						it.copy(
							isNameInitialized = info.name != null,
							isWatchSettingsInitialized = info.watchSettings != null,
							isConnectionSettingsInitialized = info.connectionSettings != null,
							isNameLoading = it.isNameLoading && info.name != it.pendingName,
							isWatchSettingsLoading = it.isWatchSettingsLoading && info.watchSettings != it.pendingWatchSettings,
							isConnectionSettingsLoading = it.isConnectionSettingsLoading &&
								info.connectionSettings != it.pendingConnectionSettings,
						)
					},
					// It should not be any errors, data is coming from the watch
					onFailure = { copy() },
				)
			}
		}
	}

	fun onEvent(event: SettingsUiEvent) = when (event) {
		SettingsUiEvent.RequestName -> requestName()
		SettingsUiEvent.RequestWatchSettings -> requestWatchSettings()
		SettingsUiEvent.RequestConnectionSettings -> requestConnectionSettings()
		is SettingsUiEvent.NameInputChange -> onNameInputChange(name = event.name)
		is SettingsUiEvent.Is24HourChange -> onIs24HourChange(is24Hour = event.is24Hour)
		is SettingsUiEvent.IsMutedChange -> onIsMutedChange(isMuted = event.isMuted)
		is SettingsUiEvent.AutoBacklightChange -> onAutoBacklightChange(enable = event.enable)
		is SettingsUiEvent.PowerSavingChange -> onPowerSavingChange(enable = event.enable)
		is SettingsUiEvent.BacklightDurationChange -> onBacklightDurationChange(backlightDuration = event.backlightDuration)
		is SettingsUiEvent.DateFormatChange -> onDateFormatChange(dateFormat = event.dateFormat)
		is SettingsUiEvent.WeekdayLanguageChange -> onWeekdayLanguageChange(weekdayLanguage = event.weekdayLanguage)
		is SettingsUiEvent.FontStyleChange -> onFontStyleChange(fontStyle = event.fontStyle)
		is SettingsUiEvent.AutoSyncChange -> onAutoSyncChange(enable = event.enable)
		is SettingsUiEvent.AutoSyncDelayChange -> onAutoSyncDelayChange(minutes = event.minutes)
		is SettingsUiEvent.ConnectionTimeoutChange -> onConnectionTimeoutChange(connectionTimeout = event.connectionTimeout)
		is SettingsUiEvent.HandGroupSelected -> onHandGroupSelected(group = event.group)
		is SettingsUiEvent.HandAdjustStepsChange -> handAdjustSession?.setSteps(event.steps)
		SettingsUiEvent.HandAdjustStepAnticlockwise -> handAdjustSession?.stepAnticlockwise()
		SettingsUiEvent.HandAdjustStepClockwise -> handAdjustSession?.stepClockwise()
		SettingsUiEvent.HandAdjustSet -> handAdjustSession?.set()
		SettingsUiEvent.HandAdjustFinish -> finishHandAdjust()
	}

	/**
	 * Starts a [HandAdjustSession] for [group] on the watch's scope, so its commands aren't
	 * cancelled with this view model. Its state is mirrored in [SettingsUiState.handAdjust].
	 */
	private fun onHandGroupSelected(group: HandGroup) {
		if (handAdjustSession != null) return
		val adjuster = runCatching { watch.handAdjuster() }
			.getOrElse { log.e { "Can't adjust hands: ${it.message}" }; return }
		val session = HandAdjustSession(group = group, adjuster = adjuster, scope = watch.scope, log = log)
		handAdjustSession = session
		handAdjustStateJob = viewModelScope.launch {
			session.state.collect { state -> _uiState.update { it.copy(handAdjust = state) } }
		}
		session.start()
	}

	/** Closes the dialog straight away, the watch is told the session has finished in the background. */
	private fun finishHandAdjust() {
		handAdjustStateJob?.cancel()
		handAdjustStateJob = null
		handAdjustSession?.finish()
		handAdjustSession = null
		_uiState.update { it.copy(handAdjust = null) }
	}

	override fun onCleared() {
		// e.g. the watch screens were rebuilt mid-session, don't leave the watch in adjust mode
		handAdjustSession?.finish()
		super.onCleared()
	}

	private fun requestName() = watch.scope.launch {
		_uiState.update { it.copy(isNameLoading = true) }
		watch.requestName()
	}

	private fun requestWatchSettings() = watch.scope.launch {
		_uiState.update { it.copy(isWatchSettingsLoading = true) }
		watch.requestWatchSettings()
	}


	private fun requestConnectionSettings() = watch.scope.launch {
		_uiState.update { it.copy(isConnectionSettingsLoading = true) }
		watch.requestConnectionSettings()
	}

	override suspend fun save(): Boolean {
		// what to write is taken before the first write, editing is locked until the save ends
		val state = _uiState.value
		val isNameUpdated = state.isNameUpdated
		val isWatchSettingsUpdated = state.isWatchSettingsUpdated
		val isConnectionSettingsUpdated = state.isConnectionSettingsUpdated

		_uiState.update {
			it.copy(
				isSaving = true,
				isNameLoading = isNameUpdated,
				isWatchSettingsLoading = isWatchSettingsUpdated,
				isConnectionSettingsLoading = isConnectionSettingsUpdated,
			)
		}

		var nameTaken = true
		var watchSettingsTaken = true
		var connectionSettingsTaken = true
		// editing stays locked until every section ends, a watch error ends the loading of all of them
		try {
			if (isNameUpdated) {
				val name = _uiState.writeAndReadBack(write = { watch.writeName(state.pendingName) }) { reported ->
					copy(isNameLoading = false, pendingName = reported ?: pendingName)
				}
				nameTaken = wasTaken(state.savedName, state.pendingName, name)
				updateDisplayName()
			}
			if (isWatchSettingsUpdated) {
				val watchSettings = _uiState.writeAndReadBack(
					write = { watch.writeWatchSettings(state.pendingWatchSettings) },
				) { reported ->
					copy(isWatchSettingsLoading = false, pendingWatchSettings = reported ?: pendingWatchSettings)
				}
				watchSettingsTaken = wasTaken(state.savedWatchSettings, state.pendingWatchSettings, watchSettings)
			}
			if (isConnectionSettingsUpdated) {
				val connectionSettings = _uiState.writeAndReadBack(
					write = { watch.writeConnectionSettings(state.pendingConnectionSettings) },
				) { reported ->
					copy(
						isConnectionSettingsLoading = false,
						pendingConnectionSettings = reported ?: pendingConnectionSettings,
					)
				}
				connectionSettingsTaken =
					wasTaken(state.savedConnectionSettings, state.pendingConnectionSettings, connectionSettings)
			}
		} finally {
			_uiState.update { it.copy(isSaving = false) }
		}
		return nameTaken && watchSettingsTaken && connectionSettingsTaken
	}

	/**
	 * Stores the name the watch reports as its [PairedWatch.displayName], so the pairing screen shows
	 * it. Writes can fail silently, so the stored name is what the watch confirms.
	 */
	private suspend fun updateDisplayName() {
		val address = watch.info.value.address ?: return
		val displayName = watch.info.value.name?.value?.takeIf { it.isNotBlank() }
			?: watch.advertisedName ?: address
		pairedWatchRepository.updateDisplayName(address, displayName)
	}

	private fun onNameInputChange(name: String) = _uiState.updateCatching(
		transform = { it.pendingName.copy(value = name) },
		onSuccess = { copy(pendingName = it, pendingNameError = null, rejectedName = null) },
		onFailure = { copy(pendingNameError = it, rejectedName = name) },
	)

	private fun onIs24HourChange(is24Hour: Boolean) = _uiState.updateCatching(
		transform = {
			it.pendingWatchSettings.copy(
				preferences = it.pendingWatchSettings.preferences.copy(
					is24HourTime = is24Hour
				)
			)
		},
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onIsMutedChange(isMuted: Boolean) = _uiState.updateCatching(
		transform = {
			it.pendingWatchSettings.copy(
				preferences = it.pendingWatchSettings.preferences.copy(
					isToneMuted = isMuted
				)
			)
		},
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onAutoBacklightChange(enable: Boolean) = _uiState.updateCatching(
		transform = {
			it.pendingWatchSettings.copy(
				preferences = it.pendingWatchSettings.preferences.copy(
					autoBacklight = enable
				)
			)
		},
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onPowerSavingChange(enable: Boolean) = _uiState.updateCatching(
		transform = {
			it.pendingWatchSettings.copy(
				preferences = it.pendingWatchSettings.preferences.copy(
					powerSaving = enable
				)
			)
		},
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onBacklightDurationChange(backlightDuration: BacklightDuration) =
		_uiState.updateCatching(
			transform = { it.pendingWatchSettings.copy(backlightDuration = backlightDuration) },
			onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
			onFailure = { copy(pendingWatchSettingsError = it) },
		)

	private fun onDateFormatChange(dateFormat: DateFormat) = _uiState.updateCatching(
		transform = { it.pendingWatchSettings.copy(dateFormat = dateFormat) },
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onFontStyleChange(fontStyle: FontStyle) = _uiState.updateCatching(
		transform = { it.pendingWatchSettings.copy(fontStyle = fontStyle) },
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onWeekdayLanguageChange(weekdayLanguage: WeekdayLanguage) = _uiState.updateCatching(
		transform = { it.pendingWatchSettings.copy(weekdayLanguage = weekdayLanguage) },
		onSuccess = { copy(pendingWatchSettings = it, pendingWatchSettingsError = null) },
		onFailure = { copy(pendingWatchSettingsError = it) },
	)

	private fun onAutoSyncChange(enable: Boolean) = _uiState.updateCatching(
		transform = { it.pendingConnectionSettings.copy(autoSyncEnable = enable) },
		onSuccess = { copy(pendingConnectionSettings = it, pendingConnectionSettingsError = null) },
		onFailure = { copy(pendingConnectionSettingsError = it) },
	)

	private fun onAutoSyncDelayChange(minutes: Int) = _uiState.updateCatching(
		transform = { it.pendingConnectionSettings.copy(autoSyncDelay = AutoSyncDelay(minutes)) },
		onSuccess = { copy(pendingConnectionSettings = it, pendingConnectionSettingsError = null) },
		onFailure = { copy(pendingConnectionSettingsError = it) },
	)

	private fun onConnectionTimeoutChange(connectionTimeout: ConnectionTimeout) =
		_uiState.updateCatching(
			transform = { it.pendingConnectionSettings.copy(connectionTimeout = connectionTimeout) },
			onSuccess = {
				copy(pendingConnectionSettings = it, pendingConnectionSettingsError = null)
			},
			onFailure = { copy(pendingConnectionSettingsError = it) },
		)
}

private val defaultWatchName = WatchName("")
private val defaultWatchSettings = WatchSettings(
	preferences = WatchPreferences(
		is24HourTime = false,
		isToneMuted = false,
		autoBacklight = false,
		powerSaving = false
	),
	backlightDuration = BacklightDuration.SHORT,
	dateFormat = DateFormat.MMDD,
	weekdayLanguage = WeekdayLanguage.EN
)
private val defaultConnectionSettings = ConnectionSettings(
	autoSyncEnable = false,
	autoSyncDelay = AutoSyncDelay(minutes = 30),
	connectionTimeout = ConnectionTimeout.MINUTES_5
)