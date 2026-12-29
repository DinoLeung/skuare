package xyz.d1n0.ui.screen.reminders

import androidx.lifecycle.viewModelScope
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.model.ReminderConfig
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.requestReminderConfigs
import xyz.d1n0.kasio.model.requestReminderTitles

/** Each edit on a reminder card changes that part of that reminder on the watch. Runs on the demo watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReminderEditsTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: RemindersScreenViewModel

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin { modules(module { single { Log } }) }
		watch = Watch.demo()
	}

	@AfterTest
	fun tearDown() {
		if (::viewModel.isInitialized) viewModel.viewModelScope.cancel()
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	/** The view model with every reminder read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): RemindersScreenViewModel {
		watch.connect()
		viewModel = RemindersScreenViewModel(watch)
		watch.requestReminderTitles()
		watch.requestReminderConfigs()
		assertTrue(viewModel.uiState.value.isInitialized)
		return viewModel
	}

	/** The configs on the watch, as they were last read back. */
	private fun configs(): List<ReminderConfig> = watch.reminders.value.reminderConfigs.map { assertNotNull(it) }

	@Test
	fun eachEditIsWrittenToItsOwnReminder() = runTest {
		val viewModel = loadedViewModel()
		val read = configs()
		val start = LocalDate(2026, 5, 7)
		val end = LocalDate(2026, 5, 9)
		val days = setOf(ReminderDayOfWeek.TUESDAY, ReminderDayOfWeek.SUNDAY)

		viewModel.onEvent(RemindersUiEvent.ReminderRecurrenceChange(index = 1, recurrence = ReminderRecurrence.REPEAT_WEEKLY))
		viewModel.onEvent(RemindersUiEvent.ReminderDaysChange(index = 1, days = days))
		viewModel.onEvent(RemindersUiEvent.ReminderEndDateChange(index = 1, date = end))
		viewModel.onEvent(RemindersUiEvent.ReminderStartDateChange(index = 1, date = start))
		viewModel.save()

		val written = configs()[1]
		assertEquals(ReminderRecurrence.REPEAT_WEEKLY, written.recurrence)
		assertEquals(days, written.daysOfWeek)
		assertEquals(start, written.startDate)
		assertEquals(end, written.endDate)
		assertEquals(read[1].enable, written.enable)
		assertEquals(read.filterIndexed { index, _ -> index != 1 }, configs().filterIndexed { index, _ -> index != 1 })
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aStartDateAfterTheEndDateMovesTheEndDate() = runTest {
		val viewModel = loadedViewModel()
		val end = viewModel.uiState.value.savedConfigs[0].endDate
		val later = LocalDate(end.year + 1, 6, 1)

		viewModel.onEvent(RemindersUiEvent.ReminderStartDateChange(index = 0, date = later))
		assertEquals(later, viewModel.uiState.value.pendingConfigs[0].endDate)
		viewModel.save()

		assertEquals(later, configs()[0].startDate)
		assertEquals(later, configs()[0].endDate)
	}
}
