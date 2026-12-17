package xyz.d1n0.ui.screen.appsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.permissions.Permission
import dev.icerock.moko.permissions.notifications.REMOTE_NOTIFICATION
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.Log
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import xyz.d1n0.data.database.knownAdvertisedName
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.FindPhoneSettings
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.WorldTimeTextSettings
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.WatchFeatures
import xyz.d1n0.lib.model.WorldTimeText
import xyz.d1n0.lib.model.resolveWatchModel
import xyz.d1n0.phone.FindPhoneSounds
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.PhoneFinder
import xyz.d1n0.phone.PickedAudio
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.sync.WorldTimeTextUpdater
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * @property isLocationSupported Whether location recording can work here. It runs in background
 *           sessions, so it needs background sync too.
 * @property isLocationPermissionGranted Whether a background session may read the location now.
 * @property locationPermissionDenied Turning location recording on failed, the user didn't allow it.
 * @property isLocationDisclosureShown Turning location recording on first says what the location is
 *           used for, the permissions are asked for only once the user accepts. Google Play requires
 *           this disclosure for background location.
 * @property isFindPhoneSupported Whether find phone can work here, background sessions again.
 * @property canForceMaxVolume False on iOS, the sound follows the phone's volume there.
 * @property isNotificationPermissionGranted The Stop button of the ringing lives in a notification.
 * @property notificationPermissionDenied Turning find phone on failed, notifications weren't allowed.
 * @property isRequestingPermission A permission prompt is open, the switches wait for it.
 * @property isCustomSoundMissing A ringtone is set but its copy is gone, the built-in tone rings.
 * @property soundRejection Why the last picked file wasn't taken, until the next pick or reset.
 * @property isTakingSound A picked file is being read and checked.
 * @property isPlayingSound The sound plays until stopped, see [AppSettingsScreenViewModel.toggleSoundPlayback].
 */
data class AppSettingsUiState(
	val isLocationSupported: Boolean = false,
	val isLocationRecordingEnabled: Boolean = false,
	val isLocationPermissionGranted: Boolean = false,
	val locationPermissionDenied: Boolean = false,
	val isLocationDisclosureShown: Boolean = false,
	val isFindPhoneSupported: Boolean = false,
	val canForceMaxVolume: Boolean = true,
	val findPhone: FindPhoneSettings = FindPhoneSettings(),
	val isNotificationPermissionGranted: Boolean = false,
	val notificationPermissionDenied: Boolean = false,
	val isRequestingPermission: Boolean = false,
	val isCustomSoundMissing: Boolean = false,
	val soundRejection: FindPhoneSounds.Rejection? = null,
	val isTakingSound: Boolean = false,
	val isPlayingSound: Boolean = false,
	val worldTimeText: WorldTimeTextSettings = WorldTimeTextSettings(),
	val pairedModels: List<WatchFeatures> = emptyList(),
	val homeCity: Timezone? = null,
) {
	val worldTimeSlots: List<WorldTimeSlot>
		get() {
			val slotCount = pairedModels.maxOfOrNull { it.clockCount - 1 } ?: DEFAULT_WORLD_TIME_SLOT_COUNT
			return worldTimeText.slots.filter { it.slot <= slotCount }
		}

	fun needsSunTimesCity(slot: WorldTimeSlot): Boolean =
		slot.sunTimesCity == null && homeCity?.let(WorldTimeText::hasSunTimes) == false

	fun worldTimeOptions(slot: WorldTimeSlot): Set<WorldTimeTextOption> {
		val hasReminders = pairedModels.any { it.reminderCount > 0 }
		return WorldTimeTextOption.entries
			.filter { it != WorldTimeTextOption.NEXT_REMINDER || hasReminders || it == slot.option }
			.toSet()
	}

	/** On, but the permission was taken away in the system settings since. */
	val isLocationPermissionMissing: Boolean
		get() = isLocationRecordingEnabled && !isLocationPermissionGranted

	/** On, but notifications were turned off in the system settings since, it rings without Stop. */
	val isNotificationPermissionMissing: Boolean
		get() = findPhone.enabled && !isNotificationPermissionGranted

	private companion object {
		const val DEFAULT_WORLD_TIME_SLOT_COUNT = 2
	}
}

/**
 * @param permissions Requests through the screen's moko controller, see [asRequester].
 */
class AppSettingsScreenViewModel(
	private val permissions: PermissionRequester,
	private val appSettingsRepository: AppSettingsRepository,
	private val locationProvider: LocationProvider,
	phoneFinder: PhoneFinder,
	private val sounds: FindPhoneSounds,
	presenceMonitor: WatchPresenceMonitor,
	private val worldTimeTextUpdater: WorldTimeTextUpdater,
	pairedWatchRepository: PairedWatchRepository,
	homeCity: Flow<Timezone?>,
) : ViewModel() {
	private val log = Log

	private var playback: Job? = null

	/**
	 * Takes turns between choosing and resetting the sound, Reset stays enabled while a picked file is
	 * taken. Interleaved, a reset could delete the new copy before its name is stored, or be undone by
	 * a pick still looking up its file.
	 */
	private val soundChange = Mutex()

	private val _state = MutableStateFlow(
		AppSettingsUiState(
			isLocationSupported = locationProvider.isSupported && presenceMonitor.isSupported,
			isFindPhoneSupported = phoneFinder.isSupported && presenceMonitor.isSupported,
			canForceMaxVolume = phoneFinder.canForceMaxVolume,
		)
	)
	val state: StateFlow<AppSettingsUiState> = _state.asStateFlow()

	init {
		viewModelScope.launch {
			appSettingsRepository.observeLocationRecordingEnabled().collect { enabled ->
				_state.update { it.copy(isLocationRecordingEnabled = enabled) }
			}
		}
		viewModelScope.launch {
			appSettingsRepository.observeWorldTimeTextSettings().collect { settings ->
				_state.update { it.copy(worldTimeText = settings) }
			}
		}
		viewModelScope.launch {
			pairedWatchRepository.observeAll().collect { watches ->
				val models = watches.map { resolveWatchModel(it.knownAdvertisedName, it.customModel) }
				_state.update { it.copy(pairedModels = models) }
			}
		}
		viewModelScope.launch {
			homeCity.collect { city -> _state.update { it.copy(homeCity = city) } }
		}
		viewModelScope.launch {
			appSettingsRepository.observeFindPhoneSettings().collect { settings ->
				_state.update { it.copy(findPhone = settings) }
				checkCustomSound()
			}
		}
		refreshPermissions()
	}

	/**
	 * Reads the permissions again, e.g. on resume, the user may have changed them in the system
	 * settings. Checks the ringtone's copy too.
	 */
	fun refreshPermissions() {
		_state.update { it.copy(isLocationPermissionGranted = locationProvider.isPermissionGranted()) }
		viewModelScope.launch {
			val granted = permissions.isGranted(Permission.REMOTE_NOTIFICATION)
			_state.update { it.copy(isNotificationPermissionGranted = granted) }
			checkCustomSound()
		}
	}

	/**
	 * Takes the picked file as the ringtone, or says why not and keeps the previous one, see
	 * [FindPhoneSounds.choose].
	 *
	 * @param load Looks up the file's name and size. Run here in turn with Reset, so a reset tapped
	 *        while it's still looking isn't undone by the pick once it's done.
	 */
	fun chooseSound(load: suspend () -> PickedAudio) {
		if (_state.value.isTakingSound) return
		viewModelScope.launch {
			_state.update { it.copy(isTakingSound = true, soundRejection = null) }
			try {
				val rejection = soundChange.withLock { loadAndChoose(load) }
				_state.update { it.copy(soundRejection = rejection) }
			} finally {
				_state.update { it.copy(isTakingSound = false) }
				checkCustomSound()
			}
		}
	}

	private suspend fun loadAndChoose(load: suspend () -> PickedAudio): FindPhoneSounds.Rejection? {
		val picked = try {
			load()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			log.w { "Couldn't look up the picked sound: ${e.message}" }
			return FindPhoneSounds.Rejection.Failed(e)
		}
		return sounds.choose(picked)
	}

	/** Back to the built-in tone. */
	fun resetSound() {
		viewModelScope.launch {
			_state.update { it.copy(soundRejection = null) }
			soundChange.withLock { sounds.reset() }
			checkCustomSound()
		}
	}

	/**
	 * Plays the sound at the phone's current volume until called again, or stops it if it plays. A
	 * whole track can be heard this way, not only its start. See [stopSoundPlayback] for leaving.
	 */
	fun toggleSoundPlayback() {
		if (playback?.isActive == true) {
			stopSoundPlayback()
			return
		}
		// started once it's playback, the immediate dispatcher could otherwise run it to its end first
		val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
			_state.update { it.copy(isPlayingSound = true) }
			try {
				sounds.playAtCurrentVolume()
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				log.w { "Playing the sound failed: ${e.message}" }
			} finally {
				// a stopped one can end after Play sound was tapped again, the new one still plays then
				if (playback === coroutineContext.job) _state.update { it.copy(isPlayingSound = false) }
			}
		}
		playback = job
		job.start()
	}

	/**
	 * Stops Play sound, also when the screen goes to the background, so it doesn't keep playing
	 * where the user can't see Stop. Leaving the screen stops it too, with the view model.
	 */
	fun stopSoundPlayback() {
		playback?.cancel()
	}

	private suspend fun checkCustomSound() {
		val missing = sounds.isCustomSoundMissing()
		_state.update { it.copy(isCustomSoundMissing = missing) }
	}

	fun openSystemSettings() = permissions.openAppSettings()

	/**
	 * Turning it on shows the disclosure first, see [AppSettingsUiState.isLocationDisclosureShown],
	 * every time, as it starts collecting the location even when the permissions are still granted.
	 * Turning it off asks for nothing, the system settings take a permission away.
	 */
	fun setLocationRecording(enabled: Boolean) {
		if (_state.value.isRequestingPermission) return
		if (!enabled) {
			_state.update { it.copy(locationPermissionDenied = false) }
			viewModelScope.launch { appSettingsRepository.setLocationRecordingEnabled(false) }
			return
		}
		_state.update { it.copy(isLocationDisclosureShown = true) }
	}

	/** Leaves location recording off, nothing is asked for. */
	fun dismissLocationDisclosure() {
		_state.update { it.copy(isLocationDisclosureShown = false) }
	}

	/**
	 * Asks for the permissions location recording needs, and turns it on if all are granted. It stays
	 * off if any is refused.
	 */
	fun acceptLocationDisclosure() {
		if (!_state.value.isLocationDisclosureShown || _state.value.isRequestingPermission) return
		_state.update { it.copy(isLocationDisclosureShown = false) }
		requestingPermissions {
			val granted = requestAll(locationProvider.requiredPermissions) && locationProvider.isPermissionGranted()
			if (granted) appSettingsRepository.setLocationRecordingEnabled(true)
			_state.update { it.copy(locationPermissionDenied = !granted) }
		}
	}

	/**
	 * Turning it on asks for notifications first, the ringing's Stop button is in one, and stays off
	 * if they're refused. Turning it off asks for nothing.
	 */
	fun setFindPhone(enabled: Boolean) {
		if (_state.value.isRequestingPermission) return
		if (!enabled) {
			_state.update { it.copy(notificationPermissionDenied = false) }
			viewModelScope.launch { appSettingsRepository.setFindPhoneEnabled(false) }
			return
		}
		requestingPermissions {
			val granted = requestAll(listOf(Permission.REMOTE_NOTIFICATION))
			if (granted) appSettingsRepository.setFindPhoneEnabled(true)
			_state.update { it.copy(notificationPermissionDenied = !granted) }
		}
	}

	fun setRingUntilStopped(untilStopped: Boolean) {
		viewModelScope.launch { appSettingsRepository.setFindPhoneRingUntilStopped(untilStopped) }
	}

	/** See [FindPhoneSettings.maxVolume]. */
	fun setMaxVolume(maxVolume: Boolean) {
		viewModelScope.launch { appSettingsRepository.setFindPhoneMaxVolume(maxVolume) }
	}

	/**
	 * Stores [length] if it's at least a second, see [isValidRingLength]. The screen shows anything
	 * shorter as an error and the stored length stays.
	 */
	fun setRingLength(length: Duration) {
		if (!isValidRingLength(length) || length == _state.value.findPhone.ringLength) return
		viewModelScope.launch { appSettingsRepository.setFindPhoneRingLength(length) }
	}

	fun setWorldTimeText(enabled: Boolean) {
		viewModelScope.launch {
			appSettingsRepository.setWorldTimeTextEnabled(enabled)
			worldTimeTextUpdater.changed()
		}
	}

	fun changeWorldTimeSlot(slot: Int, change: (WorldTimeSlot) -> WorldTimeSlot) {
		viewModelScope.launch {
			if (appSettingsRepository.changeWorldTimeSlot(slot, change)) worldTimeTextUpdater.changed()
		}
	}

	/** Marks the switches as waiting for [block], which asks for permissions, and reads them after. */
	private fun requestingPermissions(block: suspend () -> Unit) {
		viewModelScope.launch {
			_state.update { it.copy(isRequestingPermission = true) }
			try {
				block()
			} finally {
				_state.update { it.copy(isRequestingPermission = false) }
				refreshPermissions()
			}
		}
	}

	/** Asks for each of [required] that isn't granted, in turn, stops at the first refused. */
	private suspend fun requestAll(required: List<Permission>): Boolean {
		for (permission in required) {
			if (permissions.isGranted(permission)) continue
			try {
				permissions.request(permission)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				log.i { "Permission not granted: ${e.message}" }
				return false
			}
		}
		return true
	}

	companion object {
		/** A ring length the user can store, at least a second. */
		fun isValidRingLength(length: Duration) = length >= 1.seconds
	}
}
