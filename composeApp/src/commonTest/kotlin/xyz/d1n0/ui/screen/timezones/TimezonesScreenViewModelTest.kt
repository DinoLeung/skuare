package xyz.d1n0.ui.screen.timezones

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.requestClocks
import xyz.d1n0.lib.model.writeClocks
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Runs on the demo watch, which reads back what was last written. */
@OptIn(ExperimentalCoroutinesApi::class)
class TimezonesScreenViewModelTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: TimezonesScreenViewModel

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

	/** The view model, connected but with no clocks read yet. */
	private suspend fun connectedViewModel(): TimezonesScreenViewModel {
		watch.connect()
		viewModel = TimezonesScreenViewModel(watch)
		return viewModel
	}

	/** The view model with the clocks read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): TimezonesScreenViewModel =
		connectedViewModel().also { watch.requestClocks() }

	@Test
	fun showsTheClocksReadFromTheWatch() = runTest {
		val viewModel = loadedViewModel()
		val state = viewModel.uiState.value

		assertTrue(state.isInitialized)
		assertEquals(watch.clocks.value, state.savedClocks)
		assertEquals(state.savedClocks, state.pendingClocks)
		assertEquals(watch.model.clockCount - 1, state.pendingClockErrors.size)
		assertFalse(viewModel.saveState.value.hasUpdates)
	}

	@Test
	fun pinningBeforeTheClocksAreReadShowsAnError() = runTest {
		val viewModel = connectedViewModel()

		viewModel.onEvent(TimezonesUiEvent.PinClock(index = 0))

		assertNotNull(viewModel.uiState.value.pendingClockErrors[0])
		assertTrue(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun clocksChangedOnTheWatchReplaceTheUnsavedChange() = runTest {
		val viewModel = loadedViewModel()
		val read = viewModel.uiState.value.savedClocks

		viewModel.onEvent(TimezonesUiEvent.PinClock(index = 1))
		watch.writeClocks(read.pin(2))
		watch.requestClocks()

		// the watch's clocks win, all of them, so no clock is in two places
		assertEquals(read.pin(2), viewModel.uiState.value.savedClocks)
		assertEquals(read.pin(2), viewModel.uiState.value.pendingClocks)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savingClocksInSeveralPairsNeverShowsTheOldValues() = runTest {
		val viewModel = loadedViewModel()
		// swaps the pinned clock, in the first pair, with clock 3, in the second
		viewModel.onEvent(TimezonesUiEvent.PinClock(index = 2))
		val edited = viewModel.uiState.value.pendingClocks
		val states = mutableListOf<TimezonesUiState>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }

		viewModel.save()

		states.forEach { assertEquals(edited, it.pendingClocks) }
		assertEquals(edited, viewModel.uiState.value.savedClocks)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savedClocksAreReadBack() = runTest {
		val viewModel = loadedViewModel()
		val pinned = viewModel.uiState.value.savedClocks.pin(1)

		viewModel.onEvent(TimezonesUiEvent.PinClock(index = 1))
		assertTrue(viewModel.save())

		assertEquals(pinned, watch.clocks.value)
		assertEquals(pinned, viewModel.uiState.value.savedClocks)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aRejectedWriteIsReported() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.CLOCK) })
		val viewModel = loadedViewModel()
		val read = viewModel.uiState.value.savedClocks

		viewModel.onEvent(TimezonesUiEvent.PinClock(index = 1))

		assertFalse(viewModel.save())
		assertEquals(read, viewModel.uiState.value.pendingClocks)
	}
}
