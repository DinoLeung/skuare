package xyz.d1n0.ui.screen.settings

import androidx.lifecycle.viewModelScope
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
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
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.constant.BacklightDuration
import xyz.d1n0.kasio.constant.ConnectionTimeout
import xyz.d1n0.kasio.constant.DateFormat
import xyz.d1n0.kasio.constant.FontStyle
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.constant.WeekdayLanguage
import xyz.d1n0.kasio.model.ConnectionSettings
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchPreferences
import xyz.d1n0.kasio.model.WatchSettings
import xyz.d1n0.kasio.model.requestConnectionSettings
import xyz.d1n0.kasio.model.requestName
import xyz.d1n0.kasio.model.requestWatchSettings

/** Each edit on the Settings screen changes that setting on the watch and no other. Runs on the demo watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsEditsTest {
	private val pairedWatchRepository = PairedWatchRepository(FakePairedWatchDao())
	private lateinit var watch: Watch
	private lateinit var viewModel: SettingsScreenViewModel

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		startKoin {
			modules(
				module {
					single { Log }
					single { pairedWatchRepository }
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

	/** Saves [event] and checks the watch then holds what [expected] makes of the settings before it. */
	private suspend fun assertSaves(event: SettingsUiEvent, expected: WatchSettings.() -> WatchSettings) {
		val before = assertNotNull(watch.info.value.watchSettings)
		assertNotEquals(before, before.expected(), "$event must change something")

		viewModel.onEvent(event)
		viewModel.save()

		assertEquals(before.expected(), watch.info.value.watchSettings)
	}

	private suspend fun assertSavesPreference(event: SettingsUiEvent, expected: WatchPreferences.() -> WatchPreferences) =
		assertSaves(event) { copy(preferences = preferences.expected()) }

	private suspend fun assertSavesConnection(
		event: SettingsUiEvent,
		expected: ConnectionSettings.() -> ConnectionSettings,
	) {
		val before = assertNotNull(watch.info.value.connectionSettings)
		assertNotEquals(before, before.expected(), "$event must change something")

		viewModel.onEvent(event)
		viewModel.save()

		assertEquals(before.expected(), watch.info.value.connectionSettings)
	}

	@Test
	fun eachSwitchChangesItsOwnPreference() = runTest {
		loadedViewModel()
		val read = assertNotNull(watch.info.value.watchSettings).preferences

		// on and off again, or off and on again
		for (flip in listOf(true, false)) {
			assertSavesPreference(SettingsUiEvent.Is24HourChange(read.is24HourTime != flip)) {
				copy(is24HourTime = read.is24HourTime != flip)
			}
			assertSavesPreference(SettingsUiEvent.IsMutedChange(read.isToneMuted != flip)) {
				copy(isToneMuted = read.isToneMuted != flip)
			}
			assertSavesPreference(SettingsUiEvent.AutoBacklightChange(read.autoBacklight != flip)) {
				copy(autoBacklight = read.autoBacklight != flip)
			}
			assertSavesPreference(SettingsUiEvent.PowerSavingChange(read.powerSaving != flip)) {
				copy(powerSaving = read.powerSaving != flip)
			}
		}
	}

	@Test
	fun eachMenuChangesItsOwnSetting() = runTest {
		loadedViewModel()

		assertSaves(SettingsUiEvent.BacklightDurationChange(BacklightDuration.LONG)) {
			copy(backlightDuration = BacklightDuration.LONG)
		}
		assertSaves(SettingsUiEvent.DateFormatChange(DateFormat.DDMM)) { copy(dateFormat = DateFormat.DDMM) }
		assertSaves(SettingsUiEvent.WeekdayLanguageChange(WeekdayLanguage.IT)) { copy(weekdayLanguage = WeekdayLanguage.IT) }
		assertSaves(SettingsUiEvent.FontStyleChange(FontStyle.CLASSIC)) { copy(fontStyle = FontStyle.CLASSIC) }
	}

	@Test
	fun eachConnectionSettingChangesOnlyItself() = runTest {
		loadedViewModel()
		val autoSync = assertNotNull(watch.info.value.connectionSettings).autoSyncEnable

		assertSavesConnection(SettingsUiEvent.AutoSyncChange(!autoSync)) { copy(autoSyncEnable = !autoSync) }
		assertSavesConnection(SettingsUiEvent.AutoSyncChange(autoSync)) { copy(autoSyncEnable = autoSync) }
		assertSavesConnection(SettingsUiEvent.ConnectionTimeoutChange(ConnectionTimeout.MINUTES_10)) {
			copy(connectionTimeout = ConnectionTimeout.MINUTES_10)
		}
	}

	/** Stores the demo watch as paired, and has it report its address like a watch does on connect. */
	private suspend fun pairWatch() {
		pairedWatchRepository.upsert(
			PairedWatch(
				address = ADDRESS,
				advertisedName = "CASIO GW-B5600",
				displayName = "OLD NAME",
				pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
			)
		)
		watch.write(CONNECT_REASON_PACKET.hexToByteArray())
		watch.query(OpCode.CONNECT_REASON)
	}

	@Test
	fun aSavedNameIsShownInTheWatchList() = runTest {
		val viewModel = loadedViewModel()
		pairWatch()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.save()

		assertEquals("MY WATCH", pairedWatchRepository.find(ADDRESS)?.displayName)
	}

	@Test
	fun aNameTheWatchRejectsIsNotShownInTheWatchList() = runTest {
		watch.close()
		watch = Watch.demo(DemoWatch().apply { ignoredWrites = setOf(OpCode.WATCH_NAME) })
		val viewModel = loadedViewModel()
		pairWatch()

		viewModel.onEvent(SettingsUiEvent.NameInputChange("MY WATCH"))
		viewModel.save()

		assertEquals("CASIO GW-B5600#", pairedWatchRepository.find(ADDRESS)?.displayName)
	}

	private companion object {
		/** GW-B5600 (3540) capture, see WatchInfoTest. */
		const val CONNECT_REASON_PACKET = "102694509070d87f01030fffffffff27000000"
		const val ADDRESS = "D8:70:90:50:94:26"
	}
}
