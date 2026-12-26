package xyz.d1n0.sync

import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch

/**
 * Removes a forgotten watch from the ones picked with AccessorySetupKit. Background sync isn't
 * there yet, see "Background time adjustment" in research/ios-app-plan.md.
 */
internal class AccessoryWatchPresenceMonitor(
	private val accessorySession: WatchAccessorySession,
	private val log: Log,
) : WatchPresenceMonitor {
	override val isSupported = false

	override suspend fun register(watch: PairedWatch) = watch

	override suspend fun unregister(watch: PairedWatch) {
		val id = watch.peripheralId ?: return log.w { "${watch.address} has no peripheral id to remove" }
		accessorySession.remove(id)
	}
}
