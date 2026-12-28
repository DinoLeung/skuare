package xyz.d1n0.ui.screen.reminders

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
import kotlinx.datetime.LocalDate
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.helper.replaceAt
import xyz.d1n0.kasio.model.*
import xyz.d1n0.ui.boilerplate.followWatch
import xyz.d1n0.ui.boilerplate.updateCatching
import xyz.d1n0.ui.boilerplate.wereTaken
import xyz.d1n0.ui.boilerplate.writeAndReadBack
import xyz.d1n0.ui.navigation.SaveState
import xyz.d1n0.ui.navigation.SaveableScreen

data class ReminderUiState(
	val isTitlesInitialized: Boolean = false,
	val isTitlesLoading: Boolean = false,
	val savedTitles: List<ReminderTitle> = defaultReminderTitles,
	val pendingTitles: List<ReminderTitle> = defaultReminderTitles,
	val pendingTitleErrors: List<Throwable?> = List(5) { null },
	/** A refused title as typed, so its field shows what to delete, see [titleTexts]. */
	val rejectedTitles: List<String?> = List(5) { null },

	val isConfigsInitialized: Boolean = false,
	val isConfigsLoading: Boolean = false,
	/** Whether the save is running, editing is locked meanwhile, see [isLoading]. */
	val isSaving: Boolean = false,
	val savedConfigs: List<ReminderConfig> = defaultReminderConfigs,
	val pendingConfigs: List<ReminderConfig> = defaultReminderConfigs,
	val pendingConfigErrors: List<Throwable?> = List(5) { null },
) {
	val reminders: List<Reminder>
		get() = pendingTitles.zip(pendingConfigs).map { (title, config) ->
			Reminder(title = title, config = config)
		}

	/** What the title fields show. */
	val titleTexts: List<String>
		get() = pendingTitles.mapIndexed { index, title -> rejectedTitles[index] ?: title.value }

	val hasUpdates: Boolean
		get() = isReminderTitlesUpdated || isReminderConfigsUpdated

	val isInitialized: Boolean
		get() = isTitlesInitialized && isConfigsInitialized

	/** Locks editing. A watch error ends the sections' loading, a save stays locked until it ends. */
	val isLoading: Boolean
		get() = isTitlesLoading || isConfigsLoading || isSaving

	val hasErrors: Boolean
		get() = pendingTitleErrors.any { it != null } || pendingConfigErrors.any { it != null }

	val isReminderTitlesUpdated: Boolean
		get() = savedTitles != pendingTitles

	val isReminderConfigsUpdated: Boolean
		get() = savedConfigs != pendingConfigs

	/** Indexes of the titles that differ from the ones read from the watch. */
	val updatedTitleIndexes: List<Int>
		get() = pendingTitles.indices.filter { pendingTitles[it] != savedTitles.getOrNull(it) }

	/** Indexes of the configs that differ from the ones read from the watch. */
	val updatedConfigIndexes: List<Int>
		get() = pendingConfigs.indices.filter { pendingConfigs[it] != savedConfigs.getOrNull(it) }
}

sealed interface RemindersUiEvent {
	object RequestReminders : RemindersUiEvent

	data class ReminderToggle(val index: Int, val enable: Boolean) : RemindersUiEvent
	data class ReminderTitleChange(val index: Int, val title: String) : RemindersUiEvent
	data class ReminderStartDateChange(val index: Int, val date: LocalDate) : RemindersUiEvent
	data class ReminderEndDateChange(val index: Int, val date: LocalDate) : RemindersUiEvent
	data class ReminderRecurrenceChange(val index: Int, val recurrence: ReminderRecurrence) :
		RemindersUiEvent

	data class ReminderDaysChange(val index: Int, val days: Set<ReminderDayOfWeek>) :
		RemindersUiEvent

	data class ReminderReset(val index: Int) : RemindersUiEvent
}

class RemindersScreenViewModel(private val watch: Watch) : ViewModel(), SaveableScreen {
	private val remindersSettings: StateFlow<RemindersSettings> = watch.reminders

	private val _uiState = MutableStateFlow(ReminderUiState())
	val uiState: StateFlow<ReminderUiState> = _uiState.asStateFlow()

	override val saveState: StateFlow<SaveState> = _uiState
		.map { SaveState(hasUpdates = it.hasUpdates, isLoading = it.isLoading, hasErrors = it.hasErrors) }
		.stateIn(viewModelScope, SharingStarted.Eagerly, SaveState())

	init {
		// a request the watch errors on gets no reply, stop waiting for it,
		// reminders that weren't read stay uninitialized and disabled
		viewModelScope.launch {
			watch.errors.collect {
				_uiState.update { it.copy(isTitlesLoading = false, isConfigsLoading = false) }
			}
		}
		viewModelScope.launch {
			// a title or config follows the watch when the watch's own value changes, so the reply to one
			// reminder doesn't reset the others' edits, or end their loading, while several are being saved
			remindersSettings.collect { settings ->
				_uiState.updateCatching(
					transform = {
						it.copy(
							savedTitles = settings.reminderTitles.zip(
								defaultReminderTitles
							) { new, old -> new ?: old },
							savedConfigs = settings.reminderConfigs.zip(
								defaultReminderConfigs
							) { new, old -> new ?: old },
							pendingTitles = it.pendingTitles.followWatch(
								saved = it.savedTitles,
								reported = settings.reminderTitles,
							),
							pendingConfigs = it.pendingConfigs.followWatch(
								saved = it.savedConfigs,
								reported = settings.reminderConfigs,
							),
						)
					},
					onSuccess = {
						it.copy(
							isTitlesInitialized = settings.reminderTitles.all { it != null },
							isConfigsInitialized = settings.reminderConfigs.all { it != null },
							isTitlesLoading = it.isTitlesLoading && settings.reminderTitles != it.pendingTitles,
							isConfigsLoading = it.isConfigsLoading && settings.reminderConfigs != it.pendingConfigs,
						)
					},
					onFailure = { copy() },
				)
			}
		}
	}

	fun onEvent(event: RemindersUiEvent) = when (event) {
		RemindersUiEvent.RequestReminders -> requestReminders()
		is RemindersUiEvent.ReminderToggle -> onReminderToggle(
			index = event.index,
			enable = event.enable
		)

		is RemindersUiEvent.ReminderTitleChange -> onReminderTitleChange(
			index = event.index,
			title = event.title
		)

		is RemindersUiEvent.ReminderDaysChange -> onReminderDatsChange(
			index = event.index,
			days = event.days
		)

		is RemindersUiEvent.ReminderRecurrenceChange -> onReminderRecurrenceChange(
			index = event.index,
			recurrence = event.recurrence
		)

		is RemindersUiEvent.ReminderStartDateChange -> onReminderStartDateChange(
			index = event.index,
			date = event.date
		)

		is RemindersUiEvent.ReminderEndDateChange -> onReminderEndDateChange(
			index = event.index,
			date = event.date
		)

		is RemindersUiEvent.ReminderReset -> onReminderReset(index = event.index)
	}

	private fun requestReminders() = watch.scope.launch {
		_uiState.update {
			it.copy(
				isTitlesLoading = true,
				isConfigsLoading = true,
			)
		}
		watch.requestReminderTitles()
		watch.requestReminderConfigs()
	}

	/**
	 * Writes only the reminders that changed, each one is a packet of its own, then reads every
	 * title, or every config, back.
	 */
	override suspend fun save(): Boolean {
		val state = _uiState.value
		val titleIndexes = state.updatedTitleIndexes
		val configIndexes = state.updatedConfigIndexes
		_uiState.update {
			it.copy(
				isSaving = true,
				isTitlesLoading = titleIndexes.isNotEmpty(),
				isConfigsLoading = configIndexes.isNotEmpty(),
			)
		}
		val settings = RemindersSettings(
			reminderTitles = state.pendingTitles,
			reminderConfigs = state.pendingConfigs,
		)
		var titlesTaken = true
		var configsTaken = true
		// editing stays locked until both stages end, a watch error ends the loading of both
		try {
			if (titleIndexes.isNotEmpty()) {
				val titles = _uiState.writeAndReadBack(write = { watch.writeReminderTitles(settings, titleIndexes) }) { reported ->
					copy(
						isTitlesLoading = false,
						pendingTitles = reported?.zip(pendingTitles) { new, old -> new ?: old } ?: pendingTitles,
					)
				}
				titlesTaken = state.pendingTitles.wereTaken(state.savedTitles, titles)
			}
			if (configIndexes.isNotEmpty()) {
				val configs = _uiState.writeAndReadBack(write = { watch.writeReminderConfigs(settings, configIndexes) }) { reported ->
					copy(
						isConfigsLoading = false,
						pendingConfigs = reported?.zip(pendingConfigs) { new, old -> new ?: old } ?: pendingConfigs,
					)
				}
				configsTaken = state.pendingConfigs.wereTaken(state.savedConfigs, configs)
			}
		} finally {
			_uiState.update { it.copy(isSaving = false) }
		}
		return titlesTaken && configsTaken
	}

	private fun onReminderToggle(index: Int, enable: Boolean) = _uiState.updateCatching(
		transform = { it.pendingConfigs[index].copy(enable = enable) },
		onSuccess = {
			copy(
				pendingConfigs = pendingConfigs.replaceAt(index, it),
				pendingConfigErrors = pendingConfigErrors.replaceAt(index, null),
			)
		},
		onFailure = {
			copy(pendingConfigErrors = pendingConfigErrors.replaceAt(index, it))
		}
	)

	private fun onReminderTitleChange(index: Int, title: String) = _uiState.updateCatching(
		transform = { it.pendingTitles[index].copy(value = title) },
		onSuccess = {
			copy(
				pendingTitles = pendingTitles.replaceAt(index, it),
				pendingTitleErrors = pendingTitleErrors.replaceAt(index, null),
				rejectedTitles = rejectedTitles.replaceAt(index, null),
			)
		},
		onFailure = {
			copy(
				pendingTitleErrors = pendingTitleErrors.replaceAt(index, it),
				rejectedTitles = rejectedTitles.replaceAt(index, title),
			)
		}
	)

	private fun onReminderDatsChange(index: Int, days: Set<ReminderDayOfWeek>) =
		_uiState.updateCatching(
			transform = { it.pendingConfigs[index].copy(daysOfWeek = days) },
			onSuccess = {
				copy(
					pendingConfigs = pendingConfigs.replaceAt(index, it),
					pendingConfigErrors = pendingConfigErrors.replaceAt(index, null)
				)
			},
			onFailure = {
				copy(pendingConfigErrors = pendingConfigErrors.replaceAt(index, it))
			}
		)

	private fun onReminderRecurrenceChange(index: Int, recurrence: ReminderRecurrence) =
		_uiState.updateCatching(
			transform = { it.pendingConfigs[index].copy(recurrence = recurrence) },
			onSuccess = {
				copy(
					pendingConfigs = pendingConfigs.replaceAt(index, it),
					pendingConfigErrors = pendingConfigErrors.replaceAt(index, null)
				)
			},
			onFailure = {
				copy(pendingConfigErrors = pendingConfigErrors.replaceAt(index, it))
			}
		)

	private fun onReminderStartDateChange(index: Int, date: LocalDate) = _uiState.updateCatching(
		transform = { it.pendingConfigs[index].copy(startDate = date) },
		onSuccess = {
			copy(
				pendingConfigs = pendingConfigs.replaceAt(index, it),
				pendingConfigErrors = pendingConfigErrors.replaceAt(index, null)
			)
		},
		onFailure = {
			copy(pendingConfigErrors = pendingConfigErrors.replaceAt(index, it))
		}
	)

	private fun onReminderEndDateChange(index: Int, date: LocalDate) = _uiState.updateCatching(
		transform = { it.pendingConfigs[index].copy(endDate = date) },
		onSuccess = {
			copy(
				pendingConfigs = pendingConfigs.replaceAt(index, it),
				pendingConfigErrors = pendingConfigErrors.replaceAt(index, null)
			)
		},
		onFailure = {
			copy(pendingConfigErrors = pendingConfigErrors.replaceAt(index, it))
		}
	)

	/** Empties the reminder as an unsaved edit, [save] writes it to the watch. */
	private fun onReminderReset(index: Int) = _uiState.update {
		it.copy(
			pendingTitles = it.pendingTitles.replaceAt(index, defaultReminderTitle),
			pendingTitleErrors = it.pendingTitleErrors.replaceAt(index, null),
			rejectedTitles = it.rejectedTitles.replaceAt(index, null),
			pendingConfigs = it.pendingConfigs.replaceAt(index, defaultReminderConfig),
			pendingConfigErrors = it.pendingConfigErrors.replaceAt(index, null),
		)
	}
}

// A reminder that was never set reads back as these. The config writes its dates as 00 01 01, the
// watch's own are 00 00 00, see research/reminder-reset.md.
private val defaultReminderTitle = ReminderTitle("")
private val defaultReminderConfig = ReminderConfig(
	enable = false,
	recurrence = ReminderRecurrence.ONCE,
	startDate = ReminderConfig.DEFAULT_DATE,
	endDate = ReminderConfig.DEFAULT_DATE,
	daysOfWeek = setOf()
)
private val defaultReminderTitles = List(5) { defaultReminderTitle }
private val defaultReminderConfigs = List(5) { defaultReminderConfig }
