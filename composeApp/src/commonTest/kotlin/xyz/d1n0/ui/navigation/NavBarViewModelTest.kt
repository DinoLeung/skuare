package xyz.d1n0.ui.navigation

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.juul.kable.State
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import xyz.d1n0.sync.KableConnectedWatch
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class) // setMain, UnconfinedTestDispatcher, runCurrent
class NavBarViewModelTest {
	// holds the view model like a screen does, clearing it cancels its scope
	private val viewModelStore = ViewModelStore()
	// its own scope, cancelled with the test: a demo watch kept connected holds a coroutine in it
	private val managerScope = CoroutineScope(SupervisorJob())
	private val manager = WatchConnectionManager(scope = managerScope)
	private lateinit var watch: Watch

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin {
			modules(
				module {
					single { Log }
					single { PairedWatchRepository(FakePairedWatchDao()) }
					single { manager }
				}
			)
		}
		watch = Watch.demo()
	}

	@AfterTest
	fun tearDown() {
		viewModelStore.clear()
		managerScope.cancel()
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	/** The view model, with its reload events collected like the watch screens do. */
	private fun TestScope.viewModel(): Pair<NavBarViewModel, List<Unit>> {
		val viewModel = ViewModelProvider.create(
			viewModelStore,
			viewModelFactory { initializer { NavBarViewModel(watch) } },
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
	fun aWatchClosedWithoutShowingAsDisconnectedClosesTheScreens() = runTest {
		watch.close()
		watch = manager.connectDemo(DemoWatch().apply { ignoresDisconnect = true })
		val (viewModel, _) = viewModel()
		val closes = mutableListOf<Unit>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.disconnectEvents.collect { closes += it } }

		viewModel.disconnect()
		advanceTimeBy(6.seconds)

		assertTrue(watch.state.value is State.Connected)
		assertTrue(viewModel.isGone)
		assertEquals(1, closes.size)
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

	@Test
	fun aTimeSyncWaitsForASaveToFinish() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()
		val saveStarted = CompletableDeferred<Unit>()
		val finishSave = CompletableDeferred<Unit>()
		viewModel.saveAll(listOf(object : SaveableScreen {
			override val saveState = MutableStateFlow(SaveState(hasUpdates = true))
			override suspend fun save() {
				saveStarted.complete(Unit)
				finishSave.await()
			}
		}))
		saveStarted.await()

		val sync = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
			KableConnectedWatch(watch).adjustTime()
		}
		advanceTimeBy(1.seconds)
		assertTrue(sync.isActive)

		finishSave.complete(Unit)
		sync.join()
		assertFalse(watch.writeSession.isLocked)
	}
}
