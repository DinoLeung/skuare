package xyz.d1n0

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.koin.core.Koin
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import xyz.d1n0.data.database.FakeAppSettingsDao
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.ui.navigation.NavBarViewModel
import xyz.d1n0.ui.screen.alarms.AlarmsScreenViewModel
import xyz.d1n0.ui.screen.reminders.RemindersScreenViewModel
import xyz.d1n0.ui.screen.settings.SettingsScreenViewModel
import xyz.d1n0.ui.screen.timer.TimerScreenViewModel
import xyz.d1n0.ui.screen.timezones.TimezonesScreenViewModel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFails
import kotlin.test.assertSame

/**
 * Builds the watch screens' view models through [uiModule], the way NavBarScaffold does. The
 * Android unit tests also verify every module's constructor parameters, see
 * `KoinModulesVerifyTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UiModuleTest {
	private lateinit var koin: Koin
	private lateinit var watch: Watch
	private val viewModels = mutableListOf<ViewModel>()

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		koin = startKoin {
			modules(
				uiModule,
				// what the view models look up themselves, coreModule's need a platform database
				module {
					single { Log }
					single { PairedWatchRepository(FakePairedWatchDao()) }
					single { WatchConnectionManager() }
					single { AppSettingsRepository(FakeAppSettingsDao()) }
				},
			)
		}.koin
		watch = Watch.demo()
	}

	@AfterTest
	fun tearDown() {
		viewModels.forEach { it.viewModelScope.cancel() }
		watch.close()
		stopKoin()
		Dispatchers.resetMain()
	}

	private inline fun <reified T : ViewModel> build(): T =
		koin.get<T> { parametersOf(watch) }.also { viewModels += it }

	@Test
	fun watchScreenViewModelsAreBuiltForTheGivenWatch() {
		val navBar = build<NavBarViewModel>()
		build<TimezonesScreenViewModel>()
		build<AlarmsScreenViewModel>()
		build<TimerScreenViewModel>()
		build<RemindersScreenViewModel>()
		build<SettingsScreenViewModel>()

		assertSame(watch.state, navBar.watchState)
	}

	@Test
	fun watchScreenViewModelsNeedTheirWatch() {
		// no watch to fall back on, the one connected watch isn't in Koin
		assertFails { koin.get<NavBarViewModel>() }
		assertFails { koin.get<TimezonesScreenViewModel>() }
		assertFails { koin.get<AlarmsScreenViewModel>() }
		assertFails { koin.get<TimerScreenViewModel>() }
		assertFails { koin.get<RemindersScreenViewModel>() }
		assertFails { koin.get<SettingsScreenViewModel>() }
	}
}
