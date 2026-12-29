package xyz.d1n0.ui.navigation

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The save button, the custom watch notice and the watch error of the watch screens. */
@OptIn(ExperimentalCoroutinesApi::class) // setMain, UnconfinedTestDispatcher, runCurrent
class NavBarWatchViewTest {
	private val viewModelStore = ViewModelStore()
	private val managerScope = CoroutineScope(SupervisorJob())
	private val manager = WatchConnectionManager(scope = managerScope)
	private val repository = PairedWatchRepository(FakePairedWatchDao())
	private val demo = DemoWatch()
	private val watch = Watch.demo(demo)

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin {
			modules(
				module {
					single { Log }
					single { repository }
					single { manager }
					single { LostChangesNotice() }
				}
			)
		}
	}

	@AfterTest
	fun tearDown() {
		viewModelStore.clear()
		managerScope.cancel()
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	/** The view model of the watch screens, another [key] for screens opened again. */
	private fun viewModel(key: String = "first"): NavBarViewModel =
		ViewModelProvider.create(
			viewModelStore,
			viewModelFactory { initializer { NavBarViewModel(watch) } },
		)[key, NavBarViewModel::class]

	private class FakeScreen(state: SaveState) : SaveableScreen {
		override val saveState = MutableStateFlow(state)
		var saved = false

		override suspend fun save(): Boolean {
			saved = true
			return true
		}
	}

	@Test
	fun saveAllSavesOnlyTheScreensThatCanBeSaved() = runTest {
		watch.connect()
		val viewModel = viewModel()
		val unchanged = FakeScreen(SaveState())
		val loading = FakeScreen(SaveState(hasUpdates = true, isLoading = true))
		val invalid = FakeScreen(SaveState(hasUpdates = true, hasErrors = true))
		val changed = FakeScreen(SaveState(hasUpdates = true))

		viewModel.saveAll(listOf(unchanged, loading, invalid, changed))
		viewModel.isSaving.first { !it }

		assertFalse(unchanged.saved)
		assertFalse(loading.saved)
		assertFalse(invalid.saved)
		assertTrue(changed.saved)
		assertFalse(viewModel.saveFailed.value)
	}

	@Test
	fun theCustomWatchNoticeStaysClosed() = runTest {
		watch.connect()
		// GMW-B5000 3539 capture, see WatchInfoTest: the watch says its address
		watch.write("1040a2d5afa1ed7f01030fffffffff27000000".hexToByteArray())
		watch.request(OpCode.CONNECT_REASON)
		repository.upsert(
			PairedWatch(
				address = "ED:A1:AF:D5:A2:40",
				advertisedName = "ED:A1:AF:D5:A2:40",
				displayName = "Watch",
				pairedAt = Instant.fromEpochSeconds(0),
				customModel = DemoWatch.model,
			)
		)
		val viewModel = viewModel()
		assertTrue(viewModel.showCustomModelIntro.value)

		viewModel.dismissCustomModelIntro()
		runCurrent()

		assertFalse(viewModel.showCustomModelIntro.value)
		assertFalse(viewModel("again").showCustomModelIntro.value)
	}

	@Test
	fun theFirstWatchErrorStaysUntilDismissed() = runTest {
		demo.erroredRequests = setOf(OpCode.ALARM_A, OpCode.ALARM_B)
		watch.connect()
		val viewModel = viewModel()

		watch.request(OpCode.ALARM_A)
		watch.request(OpCode.ALARM_B)
		runCurrent()
		assertEquals(OpCode.ALARM_A, viewModel.watchError.value?.failedOpCode)

		viewModel.dismissWatchError()
		assertNull(viewModel.watchError.value)

		watch.request(OpCode.ALARM_B)
		runCurrent()
		assertEquals(OpCode.ALARM_B, viewModel.watchError.value?.failedOpCode)
	}
}
