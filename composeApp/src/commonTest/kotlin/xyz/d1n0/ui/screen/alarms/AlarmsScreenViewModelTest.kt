package xyz.d1n0.ui.screen.alarms

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalTime
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.requestAlarms
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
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

	/** The view model with the alarms read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): AlarmsScreenViewModel {
		watch.connect()
		viewModel = AlarmsScreenViewModel()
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
		viewModel.save()

		val alarms = watch.alarms.value
		assertEquals(!hourlySignal, alarms.hourlySignal?.enable)
		assertEquals(true, alarms.alarms[1]?.enable)
		assertEquals(LocalTime(7, 30), alarms.alarms[1]?.time)
		assertEquals(LocalTime(6, 45), alarms.snoozeAlarm?.time)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}
}
