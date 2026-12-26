package xyz.d1n0.ui.screen.timezones

import androidx.lifecycle.viewModelScope
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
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
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.requestClocks

/** Choosing another city for a clock changes that clock on the watch. Runs on the demo watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClockEditsTest {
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
	fun aChangedClockIsWrittenToItsOwnPosition() = runTest {
		val viewModel = loadedViewModel()
		val read = viewModel.uiState.value.savedClocks
		val changed = assertNotNull(read.clocks[1])
		assertNotEquals(read.clocks[3], changed)

		viewModel.onEvent(TimezonesUiEvent.ClockChange(index = 3, clock = changed))
		viewModel.save()

		assertEquals(read.copy(clocks = read.clocks.mapIndexed { i, clock -> if (i == 3) changed else clock }), watch.clocks.value)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aChangedPinnedClockLeavesTheOthers() = runTest {
		val viewModel = loadedViewModel()
		val read = viewModel.uiState.value.savedClocks
		val changed = assertNotNull(read.clocks[1])
		assertNotEquals(read.pinnedClock, changed)

		viewModel.onEvent(TimezonesUiEvent.PinnedClockChange(changed))
		viewModel.save()

		assertEquals(read.copy(pinnedClock = changed), watch.clocks.value)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aClockThatWasNotReadCantBeChanged() = runTest {
		watch.connect()
		watch.requestClocks()
		val clock = assertNotNull(watch.clocks.value.pinnedClock)
		watch.close()
		watch = Watch.demo()
		val viewModel = connectedViewModel()

		viewModel.onEvent(TimezonesUiEvent.ClockChange(index = 0, clock = clock))
		viewModel.onEvent(TimezonesUiEvent.PinnedClockChange(clock))

		assertNotNull(viewModel.uiState.value.pendingClockErrors[0])
		assertNotNull(viewModel.uiState.value.pendingPinnedClockError)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}
}
