package xyz.d1n0.ui.screen.reminders

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.model.ReminderTitle
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.requestReminderConfigs
import xyz.d1n0.lib.model.requestReminderTitles
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs on the demo watch, which keeps the last packet written for each reminder. A reminder
 * changed on the watch behind the view model's back shows whether save wrote over it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemindersScreenViewModelTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: RemindersScreenViewModel

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin { modules(module { single { Log }; single { watch } }) }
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
		viewModel = RemindersScreenViewModel()
		watch.requestReminderTitles()
		watch.requestReminderConfigs()
		assertTrue(viewModel.uiState.value.isInitialized)
		return viewModel
	}

	/** Sets reminder 2's title on the watch without the view model reading it. */
	private suspend fun retitleSecondReminderOnWatch() =
		watch.write(byteArrayOf(OpCode.REMINDER_TITLE.byte, 2) + ReminderTitle("LUNCH").bytes)

	@Test
	fun savingOneTitleLeavesTheOtherTitlesOnTheWatch() = runTest {
		val viewModel = loadedViewModel()
		retitleSecondReminderOnWatch()

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		assertEquals(listOf(0), viewModel.uiState.value.updatedTitleIndexes)
		viewModel.save()

		val titles = watch.reminders.value.reminderTitles
		assertEquals(ReminderTitle("STANDUP"), titles[0])
		assertEquals(ReminderTitle("LUNCH"), titles[1])
		assertEquals(titles, viewModel.uiState.value.pendingTitles)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savingOneConfigWritesNoTitles() = runTest {
		val viewModel = loadedViewModel()
		retitleSecondReminderOnWatch()

		val enable = !viewModel.uiState.value.savedConfigs[0].enable
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = enable))
		assertEquals(emptyList(), viewModel.uiState.value.updatedTitleIndexes)
		assertEquals(listOf(0), viewModel.uiState.value.updatedConfigIndexes)
		viewModel.save()

		assertEquals(enable, watch.reminders.value.reminderConfigs[0]?.enable)
		// the titles weren't read back, the one changed on the watch is still there
		watch.requestReminderTitles()
		assertEquals(ReminderTitle("LUNCH"), watch.reminders.value.reminderTitles[1])
		assertFalse(viewModel.uiState.value.isLoading)
	}

	@Test
	fun savingOneConfigLeavesTheOtherConfigsOnTheWatch() = runTest {
		val viewModel = loadedViewModel()
		// toggle reminder 2 on the watch without the view model reading it
		val second = viewModel.uiState.value.savedConfigs[1].let { it.copy(enable = !it.enable) }
		watch.write(byteArrayOf(OpCode.REMINDER_CONFIG.byte, 2) + second.bytes)

		val enable = !viewModel.uiState.value.savedConfigs[0].enable
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = enable))
		viewModel.save()

		val configs = watch.reminders.value.reminderConfigs
		assertEquals(enable, configs[0]?.enable)
		assertEquals(second, configs[1])
	}

	/** Reading the titles back resets the pending configs, save must still write the config. */
	@Test
	fun savingATitleAndAConfigWritesBoth() = runTest {
		val viewModel = loadedViewModel()

		val enable = !viewModel.uiState.value.savedConfigs[0].enable
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = enable))
		viewModel.save()

		assertEquals(ReminderTitle("STANDUP"), watch.reminders.value.reminderTitles[0])
		assertEquals(enable, watch.reminders.value.reminderConfigs[0]?.enable)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savingNothingWritesNothing() = runTest {
		val viewModel = loadedViewModel()
		retitleSecondReminderOnWatch()

		viewModel.save()
		watch.requestReminderTitles()

		assertEquals(ReminderTitle("LUNCH"), watch.reminders.value.reminderTitles[1])
		assertFalse(viewModel.uiState.value.isLoading)
	}
}
