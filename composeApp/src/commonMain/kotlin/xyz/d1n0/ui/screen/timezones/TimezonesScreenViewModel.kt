package xyz.d1n0.ui.screen.timezones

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
import xyz.d1n0.Log
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.lib.helper.replaceAt
import xyz.d1n0.lib.helper.runSuspendCatching
import xyz.d1n0.lib.model.Clock
import xyz.d1n0.lib.model.ClockNameOverride
import xyz.d1n0.lib.model.ClocksSettings
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.readReminders
import xyz.d1n0.lib.model.requestClocks
import xyz.d1n0.lib.model.writeClocksTimezones
import xyz.d1n0.sync.WorldTimeTextSync
import xyz.d1n0.ui.boilerplate.followWatch
import xyz.d1n0.ui.boilerplate.updateCatching
import xyz.d1n0.ui.boilerplate.writeAndReadBack
import xyz.d1n0.ui.navigation.SaveState
import xyz.d1n0.ui.navigation.SaveableScreen

data class TimezonesUiState(
	val isClocksLoading: Boolean = false,
	/**
	 * Whether [TimezonesScreenViewModel.save] is running. Editing is locked meanwhile, see
	 * [isLoading], and the clocks don't follow the watch.
	 */
	val isSaving: Boolean = false,
	val savedClocks: ClocksSettings = ClocksSettings(),
	val pendingClocks: ClocksSettings = ClocksSettings(),
	val pendingPinnedClockError: Throwable? = null,
	val pendingClockErrors: List<Throwable?> = List(5) { null },
) {
	/** Locks editing. A watch error ends the clocks' loading, a save stays locked until it ends. */
	val isLoading: Boolean
		get() = isClocksLoading || isSaving

	val isInitialized: Boolean
		get() = savedClocks.isInitialized

	val hasUpdates: Boolean
		get() = savedClocks != pendingClocks

	val hasErrors: Boolean
		get() = pendingPinnedClockError != null || pendingClockErrors.any { it != null }
}

sealed interface TimezonesUiEvent {
	object RequestClocks : TimezonesUiEvent
	data class PinnedClockChange(val clock: Clock) : TimezonesUiEvent
	data class ClockChange(val index: Int, val clock: Clock) : TimezonesUiEvent
	data class PinClock(val index: Int) : TimezonesUiEvent
}

class TimezonesScreenViewModel(
	private val watch: Watch,
	private val appSettingsRepository: AppSettingsRepository,
) : ViewModel(), SaveableScreen {
	private val log = Log
	private val clocks: StateFlow<ClocksSettings> = watch.clocks

	private val _uiState = MutableStateFlow(
		TimezonesUiState(
			savedClocks = clocks.value,
			pendingClocks = clocks.value,
			pendingClockErrors = List(watch.model.clockCount - 1) { null },
		)
	)
	val uiState: StateFlow<TimezonesUiState> = _uiState.asStateFlow()

	override val saveState: StateFlow<SaveState> = _uiState
		.map { SaveState(hasUpdates = it.hasUpdates, isLoading = it.isLoading, hasErrors = it.hasErrors) }
		.stateIn(viewModelScope, SharingStarted.Eagerly, SaveState())

	init {
		// a request the watch errors on gets no reply, stop waiting for it,
		// clocks that weren't read stay uninitialized and disabled
		viewModelScope.launch {
			watch.errors.collect { _uiState.update { it.copy(isClocksLoading = false) } }
		}
		viewModelScope.launch {
			// the clocks follow the watch when the watch's clocks change, all of them, as pinning a clock
			// swaps two. Not while saving: the clocks are read back a pair at a time, so the first
			// pair's reply would reset the edits in the others, save shows what was read back.
			clocks.collect { fetchedClocks ->
				_uiState.updateCatching(
					transform = {
						it.copy(
							savedClocks = fetchedClocks,
							pendingClocks =
								if (it.isSaving) it.pendingClocks
								else followWatch(
									pending = it.pendingClocks,
									saved = it.savedClocks,
									reported = fetchedClocks,
								),
						)
					},
					onSuccess = {
						it.copy(
							isClocksLoading = it.isClocksLoading && (
								fetchedClocks.isInitialized == false ||
									fetchedClocks != it.pendingClocks
							),
						)
					},
					onFailure = { copy() },
				)
			}
		}
	}

	fun onEvent(event: TimezonesUiEvent) = when (event) {
		TimezonesUiEvent.RequestClocks -> requestClocks()
		is TimezonesUiEvent.PinnedClockChange -> onPinnedClockChange(event.clock)
		is TimezonesUiEvent.ClockChange -> onClockChange(
			index = event.index,
			clock = event.clock,
		)
		is TimezonesUiEvent.PinClock -> onPinClock(event.index)
	}

	private fun requestClocks() = watch.scope.launch {
		_uiState.update { it.copy(isClocksLoading = true) }
		watch.requestClocks()
	}

	override suspend fun save() {
		val clocks = _uiState.value.pendingClocks
		_uiState.update { it.copy(isClocksLoading = true, isSaving = true) }
		// show what the watch kept, it ignores clocks it doesn't have, e.g. a 4th clock on a watch
		// with 3, so waiting for the read back to match the pending clocks never ends
		_uiState.writeAndReadBack(write = { watch.writeClocksTimezones(clocks, worldTimeTexts(clocks)) }) { reported ->
			copy(
				isClocksLoading = false,
				isSaving = false,
				savedClocks = reported ?: savedClocks,
				pendingClocks = reported ?: pendingClocks,
			)
		}
	}

	private suspend fun worldTimeTexts(clocks: ClocksSettings): Map<Int, ClockNameOverride> =
		runSuspendCatching {
			WorldTimeTextSync.displayNameOverrides(
				settings = appSettingsRepository.worldTimeTextSettings(),
				clockCount = watch.model.clockCount,
				readHomeClock = { requireNotNull(clocks.pinnedClock) },
				readReminders = watch::readReminders,
			)
		}
			.onFailure { log.e { "Failed to read the world time text setting: ${it.message}" } }
			.getOrNull()
			.orEmpty()

	private fun onPinnedClockChange(clock: Clock) = _uiState.updateCatching(
		transform = {
			requireNotNull(it.pendingClocks.pinnedClock) { "Pinned clock is not initialized" }
			clock
		},
		onSuccess = {
			copy(
				pendingClocks = pendingClocks.copy(pinnedClock = it),
				pendingPinnedClockError = null,
			)
		},
		onFailure = { copy(pendingPinnedClockError = it) },
	)

	private fun onPinClock(index: Int) = _uiState.updateCatching(
		transform = { it.pendingClocks.pin(index) },
		onSuccess = {
			copy(
				pendingClocks = it,
				pendingPinnedClockError = pendingClockErrors[index],
				pendingClockErrors = pendingClockErrors.replaceAt(index, pendingPinnedClockError),
			)
		},
		onFailure = {
			copy(pendingClockErrors = pendingClockErrors.replaceAt(index, it))
		},
	)

	private fun onClockChange(index: Int, clock: Clock) =
		_uiState.updateCatching(
			transform = {
				requireNotNull(it.pendingClocks.clocks[index]) {
					"Clock at index $index is not initialized"
				}
				clock
			},
			onSuccess = {
				copy(
					pendingClocks = pendingClocks.copy(
						clocks = pendingClocks.clocks.replaceAt(
							index = index,
							with = it,
						),
					),
					pendingClockErrors = pendingClockErrors.replaceAt(index, null),
				)
			},
			onFailure = {
				copy(
					pendingClockErrors = pendingClockErrors.replaceAt(index, it),
				)
			},
		)
}
