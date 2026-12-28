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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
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
	private val lostChanges = LostChangesNotice()

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin {
			modules(
				module {
					single { Log }
					single { PairedWatchRepository(FakePairedWatchDao()) }
					single { manager }
					single { lostChanges }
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

		assertTrue(watch.state.value is ConnectionState.Connected)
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

	/** A screen with a change to save, which the watch takes or not. */
	private class FakeScreen(private val taken: Boolean) : SaveableScreen {
		override val saveState = MutableStateFlow(SaveState(hasUpdates = true))
		var saved = false

		override suspend fun save(): Boolean {
			saved = true
			return taken
		}
	}

	@Test
	fun aChangeTheWatchDidntTakeIsShownUntilDismissed() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()
		val failing = FakeScreen(taken = false)
		val next = FakeScreen(taken = true)

		viewModel.saveAll(listOf(failing, next))
		testScheduler.advanceUntilIdle()
		viewModel.saveFailed.first { it }
		// a failed screen doesn't keep the next one from saving
		assertTrue(next.saved)

		viewModel.dismissSaveFailure()
		assertFalse(viewModel.saveFailed.value)
	}

	@Test
	fun aSaveTheWatchTookShowsNothing() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()
		val screen = FakeScreen(taken = true)

		viewModel.saveAll(listOf(screen))
		viewModel.isSaving.first { !it }

		assertTrue(screen.saved)
		assertFalse(viewModel.saveFailed.value)
	}

	/** A screen whose save lasts until [saving] completes. */
	private class SlowScreen : SaveableScreen {
		override val saveState = MutableStateFlow(SaveState(hasUpdates = true))
		val saving = CompletableDeferred<Unit>()

		override suspend fun save(): Boolean {
			saving.await()
			return true
		}
	}

	@Test
	fun losingTheWatchDuringASaveIsToldToTheList() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()
		viewModel.saveAll(listOf(SlowScreen()))
		viewModel.isSaving.first { it }

		viewModel.onWatchLost(hasUnsavedChanges = false)

		assertTrue(lostChanges.pending.value)
	}

	@Test
	fun aSaveCancelledBeforeTheScreensCloseIsToldToTheList() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()
		val screen = SlowScreen()
		viewModel.saveAll(listOf(screen))
		viewModel.isSaving.first { it }

		screen.saving.cancel()
		viewModel.isSaving.first { !it }
		viewModel.onWatchLost(hasUnsavedChanges = false)

		assertTrue(lostChanges.pending.value)
	}

	@Test
	fun losingTheWatchWithNothingToSaveTellsNothing() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()

		viewModel.onWatchLost(hasUnsavedChanges = false)

		assertFalse(lostChanges.pending.value)
	}

	@Test
	fun unsavedEditsAreToldUnlessTheUserChoseToDisconnect() = runTest {
		watch.connect()
		val (viewModel, _) = viewModel()

		viewModel.onWatchLost(hasUnsavedChanges = true)
		assertTrue(lostChanges.pending.value)
		lostChanges.dismiss()

		viewModel.disconnect()
		viewModel.onWatchLost(hasUnsavedChanges = true)
		assertFalse(lostChanges.pending.value)
	}
}
