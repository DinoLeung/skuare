package xyz.d1n0.ui.screen.settings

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
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.constant.HandGroup
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.TextTooLongException
import xyz.d1n0.kasio.model.UnsupportedCharactersException
import xyz.d1n0.kasio.model.ValueOutOfRangeException
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchName
import xyz.d1n0.kasio.model.requestConnectionSettings
import xyz.d1n0.kasio.model.requestName
import xyz.d1n0.kasio.model.requestWatchSettings
import xyz.d1n0.kasio.model.writeName
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs on the demo watch, which reads back what was last written. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsScreenViewModelTest {
	private lateinit var watch: Watch
	private lateinit var viewModel: SettingsScreenViewModel

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin {
			modules(
				module {
					single { Log }
					single { PairedWatchRepository(FakePairedWatchDao()) }
				}
			)
		}
		watch = Watch.demo()
	}

	@AfterTest
	fun tearDown() {
		if (::viewModel.isInitialized) viewModel.viewModelScope.cancel()
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	/** The view model with the name and settings read from the watch, like the screen on open. */
	private suspend fun loadedViewModel(): SettingsScreenViewModel {
		watch.connect()
		viewModel = SettingsScreenViewModel(watch)
		watch.requestName()
		watch.requestWatchSettings()
		watch.requestConnectionSettings()
		return viewModel
	}

	@Test
	fun showsWhatWasReadFromTheWatch() = runTest {
		val viewModel = loadedViewModel()
		val state = viewModel.uiState.value

		assertTrue(state.isInitialized)
		assertEquals("CASIO GW-B5600#", state.savedName.value)
		assertEquals(watch.info.value.watchSettings, state.savedWatchSettings)
		assertEquals(watch.info.value.connectionSettings, state.savedConnectionSettings)
		// the demo watch has every feature
		assertTrue(state.hasFontStyle)
		assertTrue(state.hasWeekdayLanguage)
		assertTrue(state.canAdjustHands)
		assertFalse(viewModel.saveState.value.hasUpdates)
	}

	@Test
	fun aNameTooLongCantBeSaved() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("A".repeat(20)))

		assertIs<TextTooLongException>(viewModel.uiState.value.pendingNameError)
		assertEquals("CASIO GW-B5600#", viewModel.uiState.value.pendingName.value)
		assertTrue(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun aRefusedNameStaysInTheFieldUntilItIsValid() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("A".repeat(20)))
		assertEquals("A".repeat(20), viewModel.uiState.value.nameText)

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		assertEquals("MY WATCH", viewModel.uiState.value.nameText)
		assertFalse(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun aNewNameFromTheWatchReplacesARefusedName() = runTest {
		val viewModel = loadedViewModel()
		viewModel.onEvent(SettingsUiEvent.NameInputChange("A".repeat(20)))

		watch.writeName(WatchName("OTHER WATCH"))

		assertEquals("OTHER WATCH", viewModel.uiState.value.nameText)
		assertNull(viewModel.uiState.value.pendingNameError)
		assertFalse(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun anAutoSyncDelayOutOfRangeCantBeSaved() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.AutoSyncDelayChange(minutes = 60))

		assertIs<ValueOutOfRangeException>(viewModel.uiState.value.pendingConnectionSettingsError)
		assertTrue(viewModel.saveState.value.hasErrors)
	}

	@Test
	fun aSavedNameIsReadBack() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.save()

		assertEquals("MY WATCH", watch.info.value.name?.value)
		assertEquals("MY WATCH", viewModel.uiState.value.savedName.value)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savedWatchSettingsAreReadBack() = runTest {
		val viewModel = loadedViewModel()
		val is24Hour = viewModel.uiState.value.savedWatchSettings.preferences.is24HourTime

		viewModel.onEvent(SettingsUiEvent.Is24HourChange(!is24Hour))
		viewModel.save()

		assertEquals(!is24Hour, watch.info.value.watchSettings?.preferences?.is24HourTime)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun savedConnectionSettingsAreReadBack() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.AutoSyncDelayChange(minutes = 15))
		viewModel.save()

		assertEquals(15, watch.info.value.connectionSettings?.autoSyncDelay?.minutes)
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun handAdjustShowsUntilFinished() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.HandGroupSelected(HandGroup.CLOCK))
		assertEquals(HandGroup.CLOCK, viewModel.uiState.value.handAdjust?.group)

		viewModel.onEvent(SettingsUiEvent.HandAdjustFinish)
		assertNull(viewModel.uiState.value.handAdjust)
	}

	@Test
	fun savingTwoSectionsAtOnceKeepsBoth() = runTest {
		val viewModel = loadedViewModel()
		val is24Hour = viewModel.uiState.value.savedWatchSettings.preferences.is24HourTime

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.onEvent(SettingsUiEvent.Is24HourChange(!is24Hour))
		viewModel.onEvent(SettingsUiEvent.AutoSyncDelayChange(minutes = 15))
		assertTrue(viewModel.save())

		assertEquals("MY WATCH", watch.info.value.name?.value)
		assertEquals(!is24Hour, watch.info.value.watchSettings?.preferences?.is24HourTime)
		assertEquals(15, watch.info.value.connectionSettings?.autoSyncDelay?.minutes)
	}

	@Test
	fun savingTwoSectionsNeverShowsTheOldValues() = runTest {
		val viewModel = loadedViewModel()
		val is24Hour = viewModel.uiState.value.savedWatchSettings.preferences.is24HourTime
		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.onEvent(SettingsUiEvent.Is24HourChange(!is24Hour))
		val states = mutableListOf<SettingsUiState>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect { states += it } }

		viewModel.save()

		// the name's reply used to reset the 24h toggle and end its loading until its own reply came
		states.forEach { state ->
			assertEquals(!is24Hour, state.pendingWatchSettings.preferences.is24HourTime)
			assertEquals("MY WATCH", state.pendingName.value)
			assertTrue(state.isLoading || !state.hasUpdates || state == states.first())
		}
		assertFalse(viewModel.uiState.value.isLoading)
		assertFalse(viewModel.uiState.value.hasUpdates)
	}

	@Test
	fun aRejectedWriteShowsWhatTheWatchHas() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.WATCH_SETTINGS) })
		val viewModel = loadedViewModel()
		val is24Hour = viewModel.uiState.value.savedWatchSettings.preferences.is24HourTime

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.onEvent(SettingsUiEvent.Is24HourChange(!is24Hour))
		assertFalse(viewModel.save())

		val state = viewModel.uiState.value
		assertEquals(is24Hour, watch.info.value.watchSettings?.preferences?.is24HourTime)
		assertEquals(is24Hour, state.pendingWatchSettings.preferences.is24HourTime)
		assertEquals("MY WATCH", state.savedName.value)
		assertFalse(state.isLoading)
		assertFalse(state.hasUpdates)
	}

	@Test
	fun aNameTheWatchCannotShowBlocksSaving() = runTest {
		val viewModel = loadedViewModel()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("Zoë"))
		assertIs<UnsupportedCharactersException>(viewModel.uiState.value.pendingNameError)
		assertTrue(viewModel.uiState.value.hasErrors)

		viewModel.onEvent(SettingsUiEvent.NameInputChange("Zoe"))
		assertFalse(viewModel.uiState.value.hasErrors)
	}

	@Test
	fun anotherSectionsReplyKeepsAnUnsavedEdit() = runTest {
		val viewModel = loadedViewModel()
		val is24Hour = viewModel.uiState.value.savedWatchSettings.preferences.is24HourTime

		viewModel.onEvent(SettingsUiEvent.Is24HourChange(!is24Hour))
		watch.writeName(WatchName("OTHER WATCH"))

		val state = viewModel.uiState.value
		assertEquals("OTHER WATCH", state.pendingName.value)
		assertEquals(!is24Hour, state.pendingWatchSettings.preferences.is24HourTime)
		assertTrue(state.hasUpdates)
	}
}
