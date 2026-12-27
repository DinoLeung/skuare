package xyz.d1n0.ui.screen.timer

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
import xyz.d1n0.lib.constant.TimerStatus
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.DurationTooLongException
import xyz.d1n0.lib.model.Timer
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.requestTimer
import xyz.d1n0.lib.model.writeTimer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Runs on the demo watch, which reads back what was last written. */
@OptIn(ExperimentalCoroutinesApi::class)
class TimerScreenViewModelTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: TimerScreenViewModel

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

	/** The view model with the timer read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): TimerScreenViewModel {
		watch.connect()
		viewModel = TimerScreenViewModel(watch)
		watch.requestTimer()
		return viewModel
	}

	@Test
	fun showsTheTimerReadFromTheWatch() = runTest {
		val viewModel = loadedViewModel()
		val state = viewModel.uiState.value

		assertTrue(state.isInitialized)
		// 18 17 0F 1E …, see TimerTest
		assertEquals(23.hours + 15.minutes + 30.seconds, state.savedTimer.duration)
		assertEquals(state.savedTimer, state.pendingTimer)
		assertFalse(viewModel.saveState.value.hasUpdates)
	}

	@Test
	fun aTimerOf24HoursCantBeSaved() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(TimerUiEvent.TimerInputChange(24.hours))

		assertIs<DurationTooLongException>(viewModel.uiState.value.pendingTimerError)
		assertTrue(viewModel.saveState.value.hasErrors)

		// a valid duration clears the error
		viewModel.onEvent(TimerUiEvent.TimerInputChange(10.minutes))
		assertNull(viewModel.uiState.value.pendingTimerError)
		assertFalse(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun aSavedTimerIsReadBack() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(TimerUiEvent.TimerInputChange(3.minutes))
		assertTrue(viewModel.saveState.value.hasUpdates)
		assertTrue(viewModel.save())

		assertEquals(3.minutes, watch.timer.value.timer?.duration)
		assertEquals(3.minutes, viewModel.uiState.value.savedTimer.duration)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aTimerChangedOnTheWatchReplacesTheUnsavedChange() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(TimerUiEvent.TimerInputChange(3.minutes))
		watch.writeTimer(Timer(5.minutes, TimerStatus.NOT_STARTED))

		// the watch's value wins
		assertEquals(5.minutes, viewModel.uiState.value.savedTimer.duration)
		assertEquals(5.minutes, viewModel.uiState.value.pendingTimer.duration)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aRejectedWriteShowsWhatTheWatchHas() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.TIMER) })
		val viewModel = loadedViewModel()
		val saved = viewModel.uiState.value.savedTimer

		viewModel.onEvent(TimerUiEvent.TimerInputChange(3.minutes))
		assertFalse(viewModel.save())

		// the read-back equals what the watch had, so the timer never changed and only save can end it
		val state = viewModel.uiState.value
		assertEquals(saved, state.pendingTimer)
		assertFalse(state.isLoading)
		assertFalse(state.hasUpdates)
	}
}
