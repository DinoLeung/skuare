package xyz.d1n0

import org.koin.mp.KoinPlatform
import xyz.d1n0.sync.WatchAccessorySession

/**
 * Called by the app delegate on every launch, also one iOS makes in the background, which never
 * reaches [MainViewController].
 *
 * Nothing here or in Koin's modules touches Kable: AccessorySetupKit has to be active before the
 * first CBCentralManager exists, and Kable creates its own on first use.
 */
fun onAppLaunch() {
	initKoin()
	KoinPlatform.getKoin().get<WatchAccessorySession>().activate()
}
