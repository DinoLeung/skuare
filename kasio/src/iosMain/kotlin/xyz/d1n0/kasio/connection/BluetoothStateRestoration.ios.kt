package xyz.d1n0.kasio.connection

import com.juul.kable.CentralManager

/**
 * Asks iOS to relaunch the app when a watch kept connected disconnects. Call it on every launch,
 * before the first watch or scan: it can't be turned on once Bluetooth is in use. The app needs
 * bluetooth-central in UIBackgroundModes, iOS ends it without.
 */
fun enableBluetoothStateRestoration() {
	CentralManager.configure { stateRestoration = true }
}
