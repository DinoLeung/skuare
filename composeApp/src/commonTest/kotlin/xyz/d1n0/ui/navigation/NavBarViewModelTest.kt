package xyz.d1n0.ui.navigation

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.Watch
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class) // setMain, UnconfinedTestDispatcher, runCurrent
class NavBarViewModelTest {
	// holds the view model like a screen does, clearing it cancels its scope
	private val viewModelStore = ViewModelStore()
	private lateinit var watch: Watch

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		val koin = startKoin {
			modules(
				module {
					single { Log }
					single { Watch.demo() }
					single { PairedWatchRepository(FakePairedWatchDao()) }
					single { WatchConnectionManager() }
				}
			)
		}.koin
		watch = koin.get()
	}

	@AfterTest
	fun tearDown() {
		viewModelStore.clear()
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	/** The view model, with its reload events collected like the watch screens do. */
	private fun TestScope.viewModel(): Pair<NavBarViewModel, List<Unit>> {
		val viewModel = ViewModelProvider.create(
			viewModelStore,
			viewModelFactory { initializer { NavBarViewModel() } },
		)[NavBarViewModel::class]
		val reloads = mutableListOf<Unit>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.reloadEvents.collect { reloads += it } }
		return viewModel to reloads
	}

	@Test
	fun switchingToAnotherCustomModelRebuildsTheScreensOnce() = runTest {
		watch.connect()
		val (viewModel, reloads) = viewModel()

		viewModel.saveCustomModel(DemoWatch.model.copy(clockCount = 3))
		runCurrent()

		assertEquals(3, watch.model.clockCount)
		assertEquals(1, reloads.size)
	}

	@Test
	fun savingTheModelInUseKeepsTheScreens() = runTest {
		watch.connect()
		val (viewModel, reloads) = viewModel()

		viewModel.saveCustomModel(DemoWatch.model)
		runCurrent()

		assertEquals(DemoWatch.model, watch.model)
		assertTrue(reloads.isEmpty())
	}
}
