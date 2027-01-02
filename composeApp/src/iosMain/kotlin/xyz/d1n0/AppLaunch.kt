package xyz.d1n0

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.mp.KoinPlatform
import xyz.d1n0.kasio.connection.enableBluetoothStateRestoration
import xyz.d1n0.phone.IosRingingNotification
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
	// so iOS relaunches the app when a watch kept connected disconnects, and it is waited for again
	enableBluetoothStateRestoration()
	initKoin()
	val koin = KoinPlatform.getKoin()
	// before launch ends, iOS only delivers a Stop that started the app if the delegate is set by then
	koin.get<IosRingingNotification>().start(CoroutineScope(SupervisorJob() + Dispatchers.Default))
	koin.get<WatchAccessorySession>().activate()
	koin.get<AccessoryWatchPresenceMonitor>().start()
}
