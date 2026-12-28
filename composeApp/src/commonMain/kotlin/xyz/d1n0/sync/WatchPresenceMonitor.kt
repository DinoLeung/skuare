package xyz.d1n0.sync

import xyz.d1n0.data.database.PairedWatch

/**
 * Asks the OS to wake the app when a paired watch wants to connect, so time can be adjusted while
 * the app is closed. Android uses the Companion Device Manager, iOS a pending Bluetooth connect to
 * each watch, see [PendingWatchConnects].
 */
interface WatchPresenceMonitor {
	val isSupported: Boolean

	/**
	 * Starts watching for [watch].
	 *
	 * @return [watch], updated with anything the platform needs stored, e.g. an association id.
	 */
	suspend fun register(watch: PairedWatch): PairedWatch

	suspend fun unregister(watch: PairedWatch)
}
