package xyz.d1n0.ui.screen.alarms

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalTime
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.HourlySignal
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.requestAlarms
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Runs on the demo watch, which reads back what was last written. */
@OptIn(ExperimentalCoroutinesApi::class)
class AlarmsScreenViewModelTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: AlarmsScreenViewModel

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

	/** The view model with the alarms read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): AlarmsScreenViewModel {
		watch.connect()
		viewModel = AlarmsScreenViewModel(watch)
		watch.requestAlarms()
		return viewModel
	}

	@Test
	fun showsTheAlarmsReadFromTheWatch() = runTest {
		val viewModel = loadedViewModel()
		val state = viewModel.uiState.value

		assertTrue(state.isInitialized)
		assertTrue(state.hasSnoozeAlarm)
		assertEquals(watch.alarms.value.alarms, state.savedAlarms)
		assertEquals(state.savedAlarms, state.pendingAlarms)
		assertFalse(viewModel.saveState.value.hasUpdates)
	}

	@Test
	fun undoingAChangeLeavesNothingToSave() = runTest {
		val viewModel = loadedViewModel()
		val enable = viewModel.uiState.value.savedAlarms[0].enable

		viewModel.onEvent(AlarmsUiEvent.AlarmToggle(index = 0, enable = !enable))
		assertTrue(viewModel.uiState.value.isAlarmsUpdated)
		assertTrue(viewModel.saveState.value.hasUpdates)

		viewModel.onEvent(AlarmsUiEvent.AlarmToggle(index = 0, enable = enable))
		assertFalse(viewModel.saveState.value.hasUpdates)
	}

	@Test
	fun savedAlarmsAreReadBack() = runTest {
		val viewModel = loadedViewModel()
		val hourlySignal = viewModel.uiState.value.savedHourlySignal.enable

		viewModel.onEvent(AlarmsUiEvent.HourlySignalToggle(enable = !hourlySignal))
		viewModel.onEvent(AlarmsUiEvent.AlarmToggle(index = 1, enable = true))
		viewModel.onEvent(AlarmsUiEvent.AlarmTimeChange(index = 1, time = LocalTime(7, 30)))
		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmTimeChange(time = LocalTime(6, 45)))
		assertTrue(viewModel.save())

		val alarms = watch.alarms.value
		assertEquals(!hourlySignal, alarms.hourlySignal?.enable)
		assertEquals(true, alarms.alarms[1]?.enable)
		assertEquals(LocalTime(7, 30), alarms.alarms[1]?.time)
		assertEquals(LocalTime(6, 45), alarms.snoozeAlarm?.time)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savingBothAlarmPacketsNeverShowsTheOldValues() = runTest {
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value
		viewModel.onEvent(AlarmsUiEvent.HourlySignalToggle(enable = !saved.savedHourlySignal.enable))
		viewModel.onEvent(AlarmsUiEvent.AlarmToggle(index = 2, enable = !saved.savedAlarms[2].enable))
		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmToggle(enable = !saved.savedSnoozeAlarm.enable))
		val edited = viewModel.uiState.value
		val states = mutableListOf<AlarmsUiState>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }

		viewModel.save()

		// alarm A's reply used to reset the edits in alarm B, and end their loading, until B's reply came
		states.forEach { state ->
			assertEquals(edited.pendingHourlySignal, state.pendingHourlySignal)
			assertEquals(edited.pendingAlarms, state.pendingAlarms)
			assertEquals(edited.pendingSnoozeAlarm, state.pendingSnoozeAlarm)
			assertTrue(state.isLoading || !state.hasUpdates || state == states.first())
		}
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aRejectedWriteShowsWhatTheWatchHas() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.ALARM_A, OpCode.ALARM_B) })
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value

		viewModel.onEvent(AlarmsUiEvent.HourlySignalToggle(enable = !saved.savedHourlySignal.enable))
		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmToggle(enable = !saved.savedSnoozeAlarm.enable))
		assertFalse(viewModel.save())

		// the read-back equals what the watch had, so the alarms never changed and only save can end it
		val state = viewModel.uiState.value
		assertEquals(saved.savedHourlySignal, state.pendingHourlySignal)
		assertEquals(saved.savedSnoozeAlarm, state.pendingSnoozeAlarm)
		assertFalse(state.isLoading)
		assertFalse(state.hasUpdates)
	}

	@Test
	fun savingTheHourlySignalKeepsAlarmsThatWereNotRead() = runTest {
		val demo = DemoWatch().apply { erroredRequests = setOf(OpCode.ALARM_B) }
		watch.close()
		watch = Watch.demo(demo)
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value
		assertFalse(saved.isAlarmsInitialized)
		demo.erroredRequests = emptySet()
		val before = demo.reply(OpCode.ALARM_B, position = null, clockCount = 6)

		viewModel.onEvent(AlarmsUiEvent.HourlySignalToggle(enable = !saved.savedHourlySignal.enable))
		viewModel.save()

		assertContentEquals(before, demo.reply(OpCode.ALARM_B, position = null, clockCount = 6))
		assertEquals(!saved.savedHourlySignal.enable, watch.alarms.value.hourlySignal?.enable)
	}

	@Test
	fun savingTheSnoozeAlarmKeepsTheFirstAlarmThatWasNotRead() = runTest {
		val demo = DemoWatch().apply { erroredRequests = setOf(OpCode.ALARM_A) }
		watch.close()
		watch = Watch.demo(demo)
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value
		assertFalse(saved.isHourlySignalInitialized)
		demo.erroredRequests = emptySet()
		val before = demo.reply(OpCode.ALARM_A, position = null, clockCount = 6)

		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmToggle(enable = !saved.savedSnoozeAlarm.enable))
		viewModel.save()

		assertContentEquals(before, demo.reply(OpCode.ALARM_A, position = null, clockCount = 6))
		assertEquals(!saved.savedSnoozeAlarm.enable, watch.alarms.value.snoozeAlarm?.enable)
	}

	@Test
	fun aSavedSnoozeAlarmIsNotLeftUnsavedWhenTheFirstAlarmCannotBeRead() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { erroredRequests = setOf(OpCode.ALARM_A) })
		val viewModel = loadedViewModel()
		val enable = !viewModel.uiState.value.savedSnoozeAlarm.enable

		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmToggle(enable = enable))
		viewModel.save()

		// the watch has it, nothing is left to save
		val state = viewModel.uiState.value
		assertEquals(enable, state.savedSnoozeAlarm.enable)
		assertFalse(state.hasUpdates)
	}

	@Test
	fun aReplyToAlarmAKeepsAnUnsavedEditInAlarmB() = runTest {
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value

		viewModel.onEvent(AlarmsUiEvent.SnoozeAlarmToggle(enable = !saved.savedSnoozeAlarm.enable))
		// toggle the hourly signal on the watch, then read it
		val hourlySignal = HourlySignal(enable = !saved.savedHourlySignal.enable)
		watch.write(watch.alarms.value.copy(hourlySignal = hourlySignal).alarmAPacket)
		watch.requestAlarms()

		val state = viewModel.uiState.value
		assertEquals(hourlySignal, state.pendingHourlySignal)
		assertEquals(!saved.savedSnoozeAlarm.enable, state.pendingSnoozeAlarm.enable)
		assertTrue(state.hasUpdates)
	}

	@Test
	fun oneAlarmErrorBlocksSaving() {
		val state = AlarmsUiState(pendingAlarmsErrors = listOf(IllegalArgumentException(), null, null, null))

		assertTrue(state.hasErrors)
	}
}
