package xyz.d1n0

import com.juul.kable.CentralManager
import org.koin.mp.KoinPlatform
import xyz.d1n0.sync.AccessoryWatchPresenceMonitor
import xyz.d1n0.sync.WatchAccessorySession

/**
 * Called by the app delegate on every launch, also one iOS makes in the background, which never
 * reaches [MainViewController].
 *
 * Nothing here or in Koin's modules creates a CBCentralManager: AccessorySetupKit has to be active
 * before the first one exists. Kable creates its own on first use, and
 * [AccessoryWatchPresenceMonitor.start] waits for the session.
 */
fun onAppLaunch() {
	// before Kable creates its manager, it can't be turned on after. iOS then relaunches the app when
	// a watch kept connected disconnects, so it is waited for again. Needs bluetooth-central in
	// UIBackgroundModes, iOS ends the app without it
	CentralManager.configure { stateRestoration = true }
	initKoin()
	val koin = KoinPlatform.getKoin()
	koin.get<WatchAccessorySession>().activate()
	koin.get<AccessoryWatchPresenceMonitor>().start()
}
