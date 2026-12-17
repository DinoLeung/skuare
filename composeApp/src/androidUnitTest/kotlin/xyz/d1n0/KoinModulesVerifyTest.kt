package xyz.d1n0

import android.content.Context
import dev.icerock.moko.permissions.PermissionsController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.module
import org.koin.test.verify.definition
import org.koin.test.verify.injectedParameters
import org.koin.test.verify.verify
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.phone.PhoneFinder
import xyz.d1n0.sync.PairedWatchScanner
import xyz.d1n0.sync.ReturningWatches
import xyz.d1n0.sync.WorldTimeTextUpdater
import xyz.d1n0.ui.navigation.NavBarViewModel
import xyz.d1n0.ui.screen.alarms.AlarmsScreenViewModel
import xyz.d1n0.ui.screen.appsettings.AppSettingsScreenViewModel
import xyz.d1n0.ui.screen.appsettings.PermissionRequester
import xyz.d1n0.ui.screen.pairing.PairingScreenViewModel
import xyz.d1n0.ui.screen.reminders.RemindersScreenViewModel
import xyz.d1n0.ui.screen.settings.SettingsScreenViewModel
import xyz.d1n0.ui.screen.timer.TimerScreenViewModel
import xyz.d1n0.ui.screen.timezones.TimezonesScreenViewModel
import kotlin.test.Test

/**
 * Checks that every constructor parameter of a Koin definition is declared, so a wiring mistake
 * fails here rather than on a device. JVM only, [verify] reads constructors by reflection. It
 * doesn't see `by inject()` fields, and the watch screens' view models are also built in
 * commonTest, see `UiModuleTest`.
 */
@OptIn(KoinExperimentalAPI::class)
class KoinModulesVerifyTest {
	@Test
	fun modulesAreComplete() {
		module { includes(platformModule, coreModule, uiModule) }.verify(
			extraTypes = listOf(
				// given by startKoin's androidContext
				Context::class,
			),
			injections = injectedParameters(
				// the watch screens are opened for one watch, see NavBarScaffold
				definition<NavBarViewModel>(Watch::class),
				definition<TimezonesScreenViewModel>(Watch::class),
				definition<AlarmsScreenViewModel>(Watch::class),
				definition<TimerScreenViewModel>(Watch::class),
				definition<RemindersScreenViewModel>(Watch::class),
				definition<SettingsScreenViewModel>(Watch::class),
				definition<PairingScreenViewModel>(PermissionsController::class),
				definition<AppSettingsScreenViewModel>(PermissionRequester::class, Flow::class),
				// passed by their definitions rather than looked up: the sound loaders and the scopes
				definition<PhoneFinder>(Function1::class, CoroutineScope::class),
				definition<WatchConnectionManager>(CoroutineScope::class),
				definition<WorldTimeTextUpdater>(Function1::class, CoroutineScope::class),
				definition<PairedWatchScanner>(Flow::class, Function0::class, Function2::class, ReturningWatches::class),
			),
		)
	}
}
