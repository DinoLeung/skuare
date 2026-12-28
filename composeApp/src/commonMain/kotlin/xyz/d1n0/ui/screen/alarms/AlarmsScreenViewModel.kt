package xyz.d1n0.ui.screen.alarms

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
import kotlinx.datetime.LocalTime
import xyz.d1n0.kasio.helper.replaceAt
import xyz.d1n0.kasio.model.Alarm
import xyz.d1n0.kasio.model.AlarmsSettings
import xyz.d1n0.kasio.model.HourlySignal
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.requestAlarms
import xyz.d1n0.kasio.model.writeAlarms
import xyz.d1n0.ui.boilerplate.followWatch
import xyz.d1n0.ui.boilerplate.updateCatching
import xyz.d1n0.ui.boilerplate.wasTaken
import xyz.d1n0.ui.boilerplate.wereTaken
import xyz.d1n0.ui.boilerplate.writeAndReadBack
import xyz.d1n0.ui.navigation.SaveState
import xyz.d1n0.ui.navigation.SaveableScreen

data class AlarmsUiState(
	// Without it the fifth alarm is shown with the others, see [xyz.d1n0.kasio.model.WatchFeatures.hasSnoozeAlarm]
	val hasSnoozeAlarm: Boolean = true,

	val isHourlySignalInitialized: Boolean = false,
	val isHourlySignalLoading: Boolean = false,
	val savedHourlySignal: HourlySignal = defaultHourlySignal,
	val pendingHourlySignal: HourlySignal = defaultHourlySignal,
	val pendingHourlySignalError: Throwable? = null,

	val isAlarmsInitialized: Boolean = false,
	val isAlarmsLoading: Boolean = false,
	val savedAlarms: List<Alarm> = defaultAlarms,
	val pendingAlarms: List<Alarm> = defaultAlarms,
	val pendingAlarmsErrors: List<Throwable?> = List(4) { null },

	val isSnoozeAlarmInitialized: Boolean = false,
	val savedSnoozeAlarm: Alarm = defaultSnoozeAlarm,
	val isSnoozeAlarmLoading: Boolean = false,
	/** Whether the save is running, editing is locked meanwhile, see [isLoading]. */
	val isSaving: Boolean = false,
	val pendingSnoozeAlarm: Alarm = defaultSnoozeAlarm,
	val pendingSnoozeAlarmError: Throwable? = null,
) {
	val isInitialized: Boolean
		get() = isHourlySignalInitialized && isAlarmsInitialized && isSnoozeAlarmInitialized

	/** Locks editing. A watch error ends the sections' loading, a save stays locked until it ends. */
	val isLoading: Boolean
		get() = isHourlySignalLoading || isAlarmsLoading || isSnoozeAlarmLoading || isSaving

	val hasUpdates: Boolean
		get() = isHourlySignalUpdated || isAlarmsUpdated || isSnoozeAlarmUpdated

	val hasErrors: Boolean
		get() = pendingHourlySignalError != null ||
				pendingSnoozeAlarmError != null ||
				pendingAlarmsErrors.any { it != null }

	val isHourlySignalUpdated: Boolean
		get() = savedHourlySignal != pendingHourlySignal

	val isAlarmsUpdated: Boolean
		get() = savedAlarms != pendingAlarms

	val isSnoozeAlarmUpdated: Boolean
		get() = savedSnoozeAlarm != pendingSnoozeAlarm
}

sealed interface AlarmsUiEvent {
	object RequestAlarms : AlarmsUiEvent

	data class HourlySignalToggle(val enable: Boolean) : AlarmsUiEvent
	data class AlarmToggle(val index: Int, val enable: Boolean) : AlarmsUiEvent
	data class AlarmTimeChange(val index: Int, val time: LocalTime) : AlarmsUiEvent
	data class SnoozeAlarmToggle(val enable: Boolean) : AlarmsUiEvent
	data class SnoozeAlarmTimeChange(val time: LocalTime) : AlarmsUiEvent
}

class AlarmsScreenViewModel(private val watch: Watch) : ViewModel(), SaveableScreen {
	private val alarmsSettings: StateFlow<AlarmsSettings> = watch.alarms

	private val _uiState = MutableStateFlow(AlarmsUiState(hasSnoozeAlarm = watch.model.hasSnoozeAlarm))
	val uiState: StateFlow<AlarmsUiState> = _uiState.asStateFlow()

	override val saveState: StateFlow<SaveState> = _uiState
		.map { SaveState(hasUpdates = it.hasUpdates, isLoading = it.isLoading, hasErrors = it.hasErrors) }
		.stateIn(viewModelScope, SharingStarted.Eagerly, SaveState())

	init {
		// a request the watch errors on gets no reply, stop waiting for it,
		// alarms that weren't read stay uninitialized and disabled
		viewModelScope.launch {
			watch.errors.collect {
				_uiState.update {
					it.copy(
						isHourlySignalLoading = false,
						isAlarmsLoading = false,
						isSnoozeAlarmLoading = false,
					)
				}
			}
		}
		viewModelScope.launch {
			// a value follows the watch when the watch's own value changes, so alarm A's reply doesn't
			// reset the edits in alarm B, or end their loading, while both are being saved
			alarmsSettings.collect { settings ->
				_uiState.updateCatching(
					transform = {
						it.copy(
							savedHourlySignal = settings.hourlySignal ?: defaultHourlySignal,
							savedAlarms = settings.alarms.zip(defaultAlarms) { new, default ->
								new ?: default
							},
							savedSnoozeAlarm = settings.snoozeAlarm ?: defaultSnoozeAlarm,
							pendingHourlySignal = followWatch(
								pending = it.pendingHourlySignal,
								saved = it.savedHourlySignal,
								reported = settings.hourlySignal,
							),
							pendingAlarms = it.pendingAlarms.followWatch(
								saved = it.savedAlarms,
								reported = settings.alarms,
							),
							pendingSnoozeAlarm = followWatch(
								pending = it.pendingSnoozeAlarm,
								saved = it.savedSnoozeAlarm,
								reported = settings.snoozeAlarm,
							),
						)
					},
					onSuccess = {
						it.copy(
							isHourlySignalInitialized = settings.hourlySignal != null,
							isAlarmsInitialized = settings.alarms.all { it != null },
							isSnoozeAlarmInitialized = settings.snoozeAlarm != null,
							isHourlySignalLoading = it.isHourlySignalLoading && settings.hourlySignal != it.pendingHourlySignal,
							isAlarmsLoading = it.isAlarmsLoading && settings.alarms != it.pendingAlarms,
							isSnoozeAlarmLoading = it.isSnoozeAlarmLoading && settings.snoozeAlarm != it.pendingSnoozeAlarm,
						)
					},
					onFailure = { copy() },
				)
			}
		}
	}

	fun onEvent(event: AlarmsUiEvent) = when (event) {
		AlarmsUiEvent.RequestAlarms -> requestAlarms()
		is AlarmsUiEvent.HourlySignalToggle -> onHourlySignalToggle(enable = event.enable)
		is AlarmsUiEvent.AlarmToggle -> onAlarmToggle(index = event.index, enable = event.enable)
		is AlarmsUiEvent.AlarmTimeChange -> onAlarmTimeChange(
			index = event.index,
			time = event.time
		)

		is AlarmsUiEvent.SnoozeAlarmToggle -> onSnoozeAlarmToggle(enable = event.enable)
		is AlarmsUiEvent.SnoozeAlarmTimeChange -> onSnoozeAlarmChange(time = event.time)
	}

	private fun requestAlarms() = watch.scope.launch {
		_uiState.update {
			it.copy(
				isHourlySignalLoading = true,
				isAlarmsLoading = true,
				isSnoozeAlarmLoading = true,
			)
		}
		watch.requestAlarms()
	}

	override suspend fun save(): Boolean {
		val state = _uiState.value
		_uiState.update {
			it.copy(
				isSaving = true,
				isHourlySignalLoading = state.isHourlySignalUpdated,
				isAlarmsLoading = state.isAlarmsUpdated,
				isSnoozeAlarmLoading = state.isSnoozeAlarmUpdated,
			)
		}
		val settings = AlarmsSettings(
			hourlySignal = state.pendingHourlySignal,
			alarms = state.pendingAlarms,
			snoozeAlarm = state.pendingSnoozeAlarm,
		)
		val reported = _uiState.writeAndReadBack(write = { watch.writeAlarms(settings) }) { reported ->
			copy(
				isSaving = false,
				isHourlySignalLoading = false,
				isAlarmsLoading = false,
				isSnoozeAlarmLoading = false,
				pendingHourlySignal = reported?.hourlySignal ?: pendingHourlySignal,
				pendingAlarms = reported?.alarms?.zip(pendingAlarms) { new, old -> new ?: old } ?: pendingAlarms,
				pendingSnoozeAlarm = reported?.snoozeAlarm ?: pendingSnoozeAlarm,
			)
		}
		return wasTaken(state.savedHourlySignal, state.pendingHourlySignal, reported?.hourlySignal) &&
			state.pendingAlarms.wereTaken(state.savedAlarms, reported?.alarms) &&
			wasTaken(state.savedSnoozeAlarm, state.pendingSnoozeAlarm, reported?.snoozeAlarm)
	}

	private fun onHourlySignalToggle(enable: Boolean) = _uiState.updateCatching(
		transform = { it.pendingHourlySignal.copy(enable = enable) },
		onSuccess = { copy(pendingHourlySignal = it, pendingHourlySignalError = null) },
		onFailure = { copy(pendingHourlySignalError = it) },
	)

	private fun onAlarmToggle(index: Int, enable: Boolean) = _uiState.updateCatching(
		transform = { it.pendingAlarms[index].copy(enable = enable) },
		onSuccess = {
			copy(
				pendingAlarms = pendingAlarms.replaceAt(index, it),
				pendingAlarmsErrors = pendingAlarmsErrors.replaceAt(index, null),
			)
		},
		onFailure = {
			copy(pendingAlarmsErrors = pendingAlarmsErrors.replaceAt(index, it))
		}
	)

	private fun onAlarmTimeChange(index: Int, time: LocalTime) = _uiState.updateCatching(
		transform = { it.pendingAlarms[index].copy(time = time) },
		onSuccess = {
			copy(
				pendingAlarms = pendingAlarms.replaceAt(index, it),
				pendingAlarmsErrors = pendingAlarmsErrors.replaceAt(index, null),
			)
		},
		onFailure = {
			copy(pendingAlarmsErrors = pendingAlarmsErrors.replaceAt(index, it))
		}
	)

	private fun onSnoozeAlarmToggle(enable: Boolean) = _uiState.updateCatching(
		transform = { it.pendingSnoozeAlarm.copy(enable = enable) },
		onSuccess = { copy(pendingSnoozeAlarm = it, pendingSnoozeAlarmError = null) },
		onFailure = { copy(pendingSnoozeAlarmError = it) },
	)

	private fun onSnoozeAlarmChange(time: LocalTime) = _uiState.updateCatching(
		transform = { it.pendingSnoozeAlarm.copy(time = time) },
		onSuccess = { copy(pendingSnoozeAlarm = it, pendingSnoozeAlarmError = null) },
		onFailure = { copy(pendingSnoozeAlarmError = it) },
	)
}

private val defaultHourlySignal = HourlySignal(enable = false)
private val defaultAlarms = List(4) { Alarm(enable = false, time = LocalTime.fromSecondOfDay(0)) }
private val defaultSnoozeAlarm = Alarm(enable = false, time = LocalTime.fromSecondOfDay(0))