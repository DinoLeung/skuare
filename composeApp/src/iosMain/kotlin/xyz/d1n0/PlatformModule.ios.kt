package xyz.d1n0

import org.koin.core.module.Module
import org.koin.dsl.module
import xyz.d1n0.data.database.databaseBuilder
import xyz.d1n0.phone.IosLocationProvider
import xyz.d1n0.phone.AppleMapsLinks
import xyz.d1n0.phone.CustomSoundStore
import xyz.d1n0.phone.IosCustomSoundStore
import xyz.d1n0.phone.IosPhoneRinger
import xyz.d1n0.phone.IosRingingNotification
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.MapLinkBuilder
import xyz.d1n0.phone.PhoneRinger
import xyz.d1n0.sync.UnsupportedWatchPresenceMonitor
import xyz.d1n0.sync.WatchConnectionNotifier
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.ui.text.IosLocaleFormatter
import xyz.d1n0.ui.text.LocaleFormatter

actual val platformModule: Module = module {
	single { databaseBuilder() }
	single<WatchPresenceMonitor> { UnsupportedWatchPresenceMonitor() }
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
