package xyz.d1n0

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module
import xyz.d1n0.data.database.databaseBuilder
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.phone.IosLocationProvider
import xyz.d1n0.phone.AppleMapsLinks
import xyz.d1n0.phone.CustomSoundStore
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.MapLinkBuilder
import xyz.d1n0.phone.PhoneRinger
import xyz.d1n0.phone.UnsupportedCustomSoundStore
import xyz.d1n0.phone.UnsupportedPhoneRinger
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
	// Find phone, see "Find phone" in research/ios-app-plan.md, to do with a Mac and an iOS device.
	// Unsupported until then, the Find phone card says it isn't available yet. It only becomes
	// useful with iOS background sync (same file), a long press needs it.
	// TODO: IosPhoneRinger. AVAudioSession category .playback (plays in silent mode),
	//  AVAudioPlayer(data:) with numberOfLoops = -1 and volume = 1, until cancelled.
	//  canForceMaxVolume = false, iOS has no public API to raise the system volume. forceMaxVolume
	//  = false (Play sound) plays the same way. canPlay = whether AVAudioPlayer(data:) initialises.
	// TODO: spike: can a BLE-woken app start playback in the background? Needs `audio` in
	//  UIBackgroundModes in Info.plist. If not, fall back to a time-sensitive local notification
	//  with the sound (at most 30 s, follows the ringer volume and the silent switch).
	// TODO: the notification with Stop. A time-sensitive UNNotificationRequest while
	//  PhoneFinder.ringing, a UNNotificationCategory with a Stop action and customDismissAction, both
	//  calling PhoneFinder.stop(). The equivalent of Android's WatchSyncService notification.
	single<PhoneRinger> { UnsupportedPhoneRinger() }
	// TODO: IosCustomSoundStore. The copy in Application Support/find_phone/custom.<ext>, written to
	//  a temporary file then moved over the old one, marked NSURLIsExcludedFromBackupKey, like
	//  AndroidCustomSoundStore. Pass the extension as AVAudioPlayer's fileTypeHint when ringing.
	single<CustomSoundStore> { UnsupportedCustomSoundStore() }
	single<MapLinkBuilder> { AppleMapsLinks }
}
