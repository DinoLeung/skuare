package xyz.d1n0.ui.screen.timer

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
import xyz.d1n0.kasio.constant.TimerStatus
import xyz.d1n0.kasio.model.Timer
import xyz.d1n0.kasio.model.TimerSettings
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.requestTimer
import xyz.d1n0.kasio.model.writeTimer
import xyz.d1n0.ui.boilerplate.followWatch
import xyz.d1n0.ui.boilerplate.updateCatching
import xyz.d1n0.ui.boilerplate.wasTaken
import xyz.d1n0.ui.boilerplate.writeAndReadBack
import xyz.d1n0.ui.navigation.SaveState
import xyz.d1n0.ui.navigation.SaveableScreen
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class TimerUiState(
	val isInitialized: Boolean = false,
	val isTimerLoading: Boolean = false,
	/** Whether [TimerScreenViewModel.save] is running, editing is locked meanwhile, see [isLoading]. */
	val isSaving: Boolean = false,
	val savedTimer: Timer = defaultTimer,
	val pendingTimer: Timer = defaultTimer,
	val pendingTimerError: Throwable? = null,
) {
	/** Locks editing. A watch error ends the timer's loading, a save stays locked until it ends. */
	val isLoading: Boolean
		get() = isTimerLoading || isSaving

	val hasUpdates: Boolean
		get() = pendingTimer != savedTimer

	val hasErrors: Boolean
		get() = pendingTimerError != null
}

sealed interface TimerUiEvent {
	data class TimerInputChange(val duration: Duration) : TimerUiEvent
	object RequestTimer : TimerUiEvent
}

class TimerScreenViewModel(private val watch: Watch) : ViewModel(), SaveableScreen {
	private val timerSettings: StateFlow<TimerSettings> = watch.timer

	private val _uiState = MutableStateFlow(TimerUiState())
	val uiState: StateFlow<TimerUiState> = _uiState.asStateFlow()

	override val saveState: StateFlow<SaveState> = _uiState
		.map { SaveState(hasUpdates = it.hasUpdates, isLoading = it.isLoading, hasErrors = it.hasErrors) }
		.stateIn(viewModelScope, SharingStarted.Eagerly, SaveState())

	init {
		// a request the watch errors on gets no reply, stop waiting for it,
		// a timer that wasn't read stays uninitialized and disabled
		viewModelScope.launch {
			watch.errors.collect { _uiState.update { it.copy(isTimerLoading = false) } }
		}
		viewModelScope.launch {
			timerSettings.collect { settings ->
				_uiState.updateCatching(
					transform = {
						it.copy(
							savedTimer = settings.timer ?: defaultTimer,
							pendingTimer = followWatch(
								pending = it.pendingTimer,
								saved = it.savedTimer,
								reported = settings.timer,
							),
						)
					},
					onSuccess = {
						it.copy(
							isInitialized = settings.timer != null,
							isTimerLoading = it.isTimerLoading && settings.timer != it.pendingTimer,
						)
					},
					onFailure = { copy() }
				)
			}
		}
	}

	fun onEvent(event: TimerUiEvent) = when (event) {
		TimerUiEvent.RequestTimer -> requestTimer()
		is TimerUiEvent.TimerInputChange -> onTimerInputChange(duration = event.duration)
	}

	private fun requestTimer() = watch.scope.launch {
		_uiState.update { it.copy(isTimerLoading = true) }
		watch.requestTimer()
	}

	override suspend fun save(): Boolean {
		val state = _uiState.value
		val timer = state.pendingTimer
		_uiState.update { it.copy(isTimerLoading = true, isSaving = true) }
		val reported = _uiState.writeAndReadBack(write = { watch.writeTimer(timer) }) { reported ->
			copy(isTimerLoading = false, isSaving = false, pendingTimer = reported ?: pendingTimer)
		}
		// only the duration is set, writing it resets the status
		return wasTaken(state.savedTimer.duration, timer.duration, reported?.duration)
	}

	private fun onTimerInputChange(duration: Duration) = _uiState.updateCatching(
		transform = { it.pendingTimer.copy(duration = duration) },
		onSuccess = { copy(pendingTimer = it, pendingTimerError = null) },
		onFailure = { copy(pendingTimerError = it) },
	)
}

private val defaultTimer = Timer(duration = 0.seconds, status = TimerStatus.NOT_STARTED)
