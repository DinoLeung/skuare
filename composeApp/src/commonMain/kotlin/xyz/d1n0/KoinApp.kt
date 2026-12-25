package xyz.d1n0

import androidx.room.RoomDatabase
import co.touchlab.kermit.Logger
import co.touchlab.kermit.koin.KermitKoinLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.KoinAppDeclaration
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import xyz.d1n0.data.database.SkuareDatabase
import xyz.d1n0.data.database.buildSkuareDatabase
import xyz.d1n0.data.database.AppDatabaseLocations
import xyz.d1n0.data.database.LocationDatabase
import xyz.d1n0.data.database.OldLocationTable
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.InstallationRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.phone.FindPhoneSounds
import xyz.d1n0.phone.PhoneFinder
import xyz.d1n0.phone.builtInFindPhoneSound
import xyz.d1n0.sync.WatchOpenRequests
import xyz.d1n0.sync.WatchSessionHandler
import xyz.d1n0.ui.navigation.NavBarViewModel
import xyz.d1n0.ui.screen.alarms.AlarmsScreenViewModel
import xyz.d1n0.ui.screen.appsettings.AppSettingsScreenViewModel
import xyz.d1n0.ui.screen.locations.LocationsScreenViewModel
import xyz.d1n0.ui.screen.timezones.TimezonesScreenViewModel
import xyz.d1n0.ui.screen.pairing.PairingScreenViewModel
import xyz.d1n0.ui.screen.reminders.RemindersScreenViewModel
import xyz.d1n0.ui.screen.settings.SettingsScreenViewModel
import xyz.d1n0.ui.screen.timer.TimerScreenViewModel

/**
 * Dependencies that work without UI, so background sync can use them too.
 * Needs [platformModule] for the database builder and presence monitor.
 */
val coreModule = module {
	single { Log }

	single { get<RoomDatabase.Builder<SkuareDatabase>>().buildSkuareDatabase() }
	single { get<SkuareDatabase>().pairedWatchDao() }
	single { get<SkuareDatabase>().appConfigDao() }
	single { get<SkuareDatabase>().appSettingsDao() }
	single { get<LocationDatabase>().pressedLocationDao() }
	single<OldLocationTable> { AppDatabaseLocations(get()) }
	singleOf(::PairedWatchRepository)
	singleOf(::InstallationRepository)
	singleOf(::AppSettingsRepository)
	singleOf(::PressedLocationRepository)

	// not singleOf, it would ask Koin for the scope too
	single { WatchConnectionManager(connectionNotifier = get(), pairedWatchRepository = get()) }
	singleOf(::WatchSessionHandler)
	singleOf(::WatchOpenRequests)
	single { FindPhoneSounds(store = get(), appSettingsRepository = get(), ringer = get()) }
	// rings outside any screen or session, for as long as the process lives
	single {
		val sounds = get<FindPhoneSounds>()
		PhoneFinder(
			ringer = get(),
			loadSound = ::builtInFindPhoneSound,
			loadCustomSound = sounds::customSound,
			scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
		)
	}
}

val uiModule = module {
	viewModel { params -> PairingScreenViewModel(permissionsController = params[0]) }
	viewModel { params ->
		AppSettingsScreenViewModel(
			permissions = params[0],
			appSettingsRepository = get(),
			locationProvider = get(),
			phoneFinder = get(),
			sounds = get(),
			presenceMonitor = get(),
		)
	}
	// not viewModelOf, it would ask Koin for the clock and time zone too
	viewModel { LocationsScreenViewModel(pressedLocationRepository = get(), appSettingsRepository = get()) }

	// the watch screens, for the watch they were opened for, see NavBarScaffold
	viewModel { params -> NavBarViewModel(watch = params.get()) }
	viewModel { params -> TimezonesScreenViewModel(watch = params.get()) }
	viewModel { params -> AlarmsScreenViewModel(watch = params.get()) }
	viewModel { params -> TimerScreenViewModel(watch = params.get()) }
	viewModel { params -> RemindersScreenViewModel(watch = params.get()) }
	viewModel { params -> SettingsScreenViewModel(watch = params.get()) }
}

/**
 * Starts Koin once per process, does nothing if it is already started.
 *
 * @param appDeclaration Platform specific setup, e.g. the Android context.
 */
fun initKoin(appDeclaration: KoinAppDeclaration = {}) {
	if (KoinPlatform.getKoinOrNull() != null) return
	val koin = startKoin {
		logger(KermitKoinLogger(Logger.withTag("koin")))
		appDeclaration()
		modules(platformModule, coreModule, uiModule)
	}.koin
	// Not left to the first use: until they are moved, locations are still in what Android backs up
	CoroutineScope(Dispatchers.Default).launch {
		runCatching { koin.get<PressedLocationRepository>().moveFromAppDatabase() }
			.onFailure { Log.w { "Couldn't move the recorded locations: ${it.message}" } }
	}
}
