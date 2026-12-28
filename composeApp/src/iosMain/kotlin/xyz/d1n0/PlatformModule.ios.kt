package xyz.d1n0

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module
import xyz.d1n0.data.database.databaseBuilder
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.phone.IosLocationProvider
import xyz.d1n0.phone.AppleMapsLinks
import xyz.d1n0.phone.CustomSoundStore
import xyz.d1n0.phone.IosCustomSoundStore
import xyz.d1n0.phone.IosPhoneRinger
import xyz.d1n0.phone.IosRingingNotification
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.MapLinkBuilder
import xyz.d1n0.phone.PhoneRinger
import xyz.d1n0.sync.AccessoryWatchPresenceMonitor
import xyz.d1n0.sync.BackgroundTaskRunner
import xyz.d1n0.sync.CoreBluetoothWatchLinks
import xyz.d1n0.sync.IosWatchSyncRunner
import xyz.d1n0.sync.PendingWatchConnects
import xyz.d1n0.sync.WatchAccessorySession
import xyz.d1n0.sync.WatchConnectionNotifier
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.ui.text.IosLocaleFormatter
import xyz.d1n0.ui.text.LocaleFormatter

actual val platformModule: Module = module {
	single { databaseBuilder() }
	single { WatchAccessorySession(log = get()) }
	single { CoreBluetoothWatchLinks(log = get()) }
	single { IosWatchSyncRunner(watchSessionHandler = get(), log = get()) }
	single {
		val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
		val connectionManager = get<WatchConnectionManager>()
		val links = get<CoreBluetoothWatchLinks>()
		// lazy, the runner's WatchSessionHandler needs this monitor
		val syncRunner = inject<IosWatchSyncRunner>()
		AccessoryWatchPresenceMonitor(
			accessorySession = get(),
			pairedWatchRepository = get(),
			links = links,
			pendingConnects = PendingWatchConnects(
				links = links,
				held = connectionManager.held,
				awake = BackgroundTaskRunner(log = get()),
				scope = scope,
				runSession = { id -> syncRunner.value.run(id) },
			),
			syncRunner = syncRunner,
			scope = scope,
			log = get(),
		)
	} bind WatchPresenceMonitor::class
	single<WatchConnectionNotifier> { WatchConnectionNotifier.None }
	single<LocaleFormatter> { IosLocaleFormatter() }
	single<LocationProvider> { IosLocationProvider() }
	// Find phone, see "Find phone" in research/ios-app-plan.md. Compile-only until it has run on a
	// phone, IosPhoneRinger.isSupported stays false and the Find phone card says it isn't available
	// yet. It only becomes useful with iOS background sync (same file), a long press needs it.
	single<PhoneRinger> { IosPhoneRinger() }
	single<CustomSoundStore> { IosCustomSoundStore() }
	// started at launch by iOS background sync once there is one
	single { IosRingingNotification(phoneFinder = get()) }
	single<MapLinkBuilder> { AppleMapsLinks }
}
