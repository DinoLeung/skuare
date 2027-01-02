package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.helper.runSuspendCatching

/**
 * Wakes the app with a pending connect to each paired watch, see [PendingWatchConnects]. A watch
 * must have been picked with AccessorySetupKit before, iOS lets the app see no others.
 *
 * Only compiled so far, never run on an iPhone, see "Background time adjustment" in
 * research/ios-app-plan.md.
 *
 * @param syncRunner Lazy, its [WatchSessionHandler] needs this monitor.
 */
internal class AccessoryWatchPresenceMonitor(
	private val accessorySession: WatchAccessorySession,
	private val pairedWatchRepository: PairedWatchRepository,
	private val links: CoreBluetoothWatchLinks,
	private val pendingConnects: PendingWatchConnects,
	private val syncRunner: Lazy<IosWatchSyncRunner>,
	private val scope: CoroutineScope,
	private val log: Log,
) : WatchPresenceMonitor {
	override val isSupported = true

	/**
	 * Waits for every paired watch again, on every launch: unlike Android's Companion Device Manager,
	 * iOS keeps no list. Uses no Bluetooth until the accessory session is active and has a watch.
	 */
	fun start() {
		scope.launch {
			runSuspendCatching { armPairedWatches() }
				.onFailure { log.e { "Failed to start background sync: ${it.message}" } }
		}
	}

	private suspend fun armPairedWatches() {
		accessorySession.awaitActivated()
		val picked = accessorySession.watchIds().toSet()
		if (picked.isEmpty()) return
		// first, iOS hands over what it relaunched the app for once the manager exists
		links.open()
		val ids = runSuspendCatching {
			val paired = pairedWatchRepository.observeAll().first().mapNotNull { it.peripheralId?.lowercase() }.toSet()
			(paired - picked).forEach { log.w { "Watch $it isn't picked on this phone, no background sync" } }
			paired intersect picked
		}.getOrElse {
			// unreadable from a restart until the phone is unlocked once. A session fails then, and
			// skips a watch that isn't paired after
			log.w { "Paired watches unknown, waiting for every picked one: ${it.message}" }
			picked
		}
		// apart, it waits for Bluetooth
		scope.launch { links.releaseOthers(ids) }
		ids.forEach { pendingConnects.start(it) }
		ids.firstOrNull()?.let { syncRunner.value.prepare(it) }
	}

	override suspend fun register(watch: PairedWatch): PairedWatch {
		val id = watch.peripheralId?.lowercase()
		if (id == null) log.w { "${watch.address} has no peripheral id, no background sync" }
		else pendingConnects.start(id)
		return watch
	}

	override suspend fun unregister(watch: PairedWatch) {
		val id = watch.peripheralId?.lowercase()
			?: return log.w { "${watch.address} has no peripheral id to remove" }
		pendingConnects.stop(id)
		accessorySession.remove(id)
	}
}
