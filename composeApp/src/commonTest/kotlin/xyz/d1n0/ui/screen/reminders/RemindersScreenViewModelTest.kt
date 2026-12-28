package xyz.d1n0.ui.screen.reminders

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.ReminderTitle
import xyz.d1n0.kasio.model.UnsupportedCharactersException
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.requestReminderConfigs
import xyz.d1n0.kasio.model.requestReminderTitles
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
		watch = Watch.demo()
	}

	@AfterTest
	fun tearDown() {
		if (::viewModel.isInitialized) viewModel.viewModelScope.cancel()
		watch.close()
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

	/** The titles are read back before the configs are written. */
	@Test
	fun savingATitleAndAConfigWritesBoth() = runTest {
		val viewModel = loadedViewModel()

		val enable = !viewModel.uiState.value.savedConfigs[0].enable
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = enable))
		assertTrue(viewModel.save())

		assertEquals(ReminderTitle("STANDUP"), watch.reminders.value.reminderTitles[0])
		assertEquals(enable, watch.reminders.value.reminderConfigs[0]?.enable)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aTitleThatIsTooLongBlocksSaving() = runTest {
		val viewModel = loadedViewModel()
		val longest = "A".repeat(ReminderTitle.MAX_LENGTH)
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = longest))
		assertFalse(viewModel.saveState.value.hasErrors)

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = longest + "B"))
		assertTrue(viewModel.saveState.value.hasErrors)
		// the field keeps the text that was typed, so the user sees what to delete
		assertEquals(longest + "B", viewModel.uiState.value.titleTexts[0])

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = longest))
		assertFalse(viewModel.saveState.value.hasErrors)
		assertEquals(longest, viewModel.uiState.value.titleTexts[0])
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

	@Test
	fun savingSeveralRemindersNeverShowsTheOldValues() = runTest {
		val viewModel = loadedViewModel()
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 2, title = "LUNCH"))
		val enable = !viewModel.uiState.value.savedConfigs[1].enable
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 1, enable = enable))
		val edited = viewModel.uiState.value
		val states = mutableListOf<ReminderUiState>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }

		viewModel.save()

		// the first title's reply used to reset the other edits, and end their loading, until their own
		// replies came
		states.forEach { state ->
			assertEquals(edited.pendingTitles, state.pendingTitles)
			assertEquals(edited.pendingConfigs, state.pendingConfigs)
			assertTrue(state.isLoading || !state.hasUpdates || state == states.first())
		}
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aTitleTheWatchCannotShowBlocksSaving() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "Café"))
		assertTrue(viewModel.saveState.value.hasErrors)
		assertIs<UnsupportedCharactersException>(viewModel.uiState.value.pendingTitleErrors[0])
		assertEquals("Café", viewModel.uiState.value.titleTexts[0])

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "Caf■"))
		assertFalse(viewModel.saveState.value.hasErrors)
		viewModel.save()

		assertEquals(ReminderTitle("Caf■"), watch.reminders.value.reminderTitles[0])
	}

	@Test
	fun aRejectedWriteShowsWhatTheWatchHas() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.REMINDER_CONFIG) })
		val viewModel = loadedViewModel()
		val config = viewModel.uiState.value.savedConfigs[0]

		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = !config.enable))
		// the title is taken, the config isn't
		assertFalse(viewModel.save())

		val state = viewModel.uiState.value
		assertEquals(ReminderTitle("STANDUP"), state.savedTitles[0])
		assertEquals(config, state.pendingConfigs[0])
		assertFalse(state.isLoading)
		assertFalse(state.hasUpdates)
	}

	@Test
	fun editingStaysLockedWhenTheWatchErrorsDuringASave() = runTest {
		val demo = DemoWatch()
		watch.close()
		watch = Watch.demo(demo)
		val viewModel = loadedViewModel()
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = "STANDUP"))
		val enable = !viewModel.uiState.value.savedConfigs[0].enable
		viewModel.onEvent(RemindersUiEvent.ReminderToggle(index = 0, enable = enable))
		// the titles are written, then their read-back gets an error, which ends every section's loading
		demo.erroredRequests = setOf(OpCode.REMINDER_TITLE)
		val states = mutableListOf<ReminderUiState>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }

		viewModel.save()

		assertTrue(states.any { it.isSaving && !it.isTitlesLoading && !it.isConfigsLoading })
		// the fields are enabled only when nothing is loading, so the configs couldn't be edited before
		// their own stage wrote the values taken when the save started
		states.drop(1).dropLast(1).forEach { assertTrue(it.isLoading) }
		assertFalse(viewModel.uiState.value.isLoading)
		assertEquals(enable, watch.reminders.value.reminderConfigs[0]?.enable)
	}

	@Test
	fun aResetWaitsForSaveAndKeepsTheOtherEdits() = runTest {
		val viewModel = loadedViewModel()
		val onWatch = watch.reminders.value
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 1, title = "STANDUP"))

		viewModel.onEvent(RemindersUiEvent.ReminderReset(index = 0))

		// nothing is written yet
		watch.requestReminderTitles()
		watch.requestReminderConfigs()
		assertEquals(onWatch, watch.reminders.value)
		assertEquals("", viewModel.uiState.value.titleTexts[0])
		assertEquals("STANDUP", viewModel.uiState.value.titleTexts[1])
		assertTrue(viewModel.saveState.value.hasUpdates)

		viewModel.save()

		val saved = watch.reminders.value
		assertContentEquals(byteArrayOf(0x30, 1) + ByteArray(18), saved.reminderTitlePackets[0])
		assertContentEquals(byteArrayOf(0x31, 1, 0, 0, 1, 1, 0, 1, 1, 0, 0), saved.reminderConfigPackets[0])
		assertEquals(ReminderTitle("STANDUP"), saved.reminderTitles[1])
		assertEquals(onWatch.reminderConfigs.drop(1), saved.reminderConfigs.drop(1))
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aResetClearsATitleThatIsTooLong() = runTest {
		val viewModel = loadedViewModel()
		val tooLong = "A".repeat(ReminderTitle.MAX_LENGTH + 1)
		viewModel.onEvent(RemindersUiEvent.ReminderTitleChange(index = 0, title = tooLong))
		assertTrue(viewModel.saveState.value.hasErrors)

		viewModel.onEvent(RemindersUiEvent.ReminderReset(index = 0))

		assertFalse(viewModel.saveState.value.hasErrors)
		assertEquals("", viewModel.uiState.value.titleTexts[0])
	}
}
