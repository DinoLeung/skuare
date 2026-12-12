package xyz.d1n0.sync

import xyz.d1n0.data.database.PairedWatch

/**
 * Where a watch connection stands, as the paired watch list shows it.
 */
enum class ConnectionStatus {
	/** Connecting, nothing has been read from the watch yet. */
	Connecting,

	/**
	 * A session runs on the watch: pairing and adjusting the time after a connect from the app, or
	 * a background sync. The watch screens can't open yet, and a background session disconnects
	 * the watch when it is done.
	 */
	Syncing,

	/** Connected, nothing runs on it, the watch screens can open. */
	Ready,
}

/**
 * A watch that is connecting or connected.
 *
 * @property id See [xyz.d1n0.lib.model.Watch.id], known before connecting.
 * @property address The address the watch reported, null until it does, partway through its
 *           session.
 */
data class WatchConnection(
	val id: String,
	val address: String?,
	val status: ConnectionStatus,
)

/**
 * The connections from what [WatchSessionHandler] and
 * [xyz.d1n0.lib.connection.WatchConnectionManager] know.
 *
 * A watch connecting is [ConnectionStatus.Connecting], also while an older connection of it is let
 * go. A connected watch is [ConnectionStatus.Syncing] while a session runs for its id, until it is
 * disconnected, else [ConnectionStatus.Ready]. A connected watch being let go shows nothing, it
 * can't be opened anymore. A session for a watch that isn't connected, e.g. a background sync
 * about to find another watch connected, shows nothing either.
 *
 * @param connecting Ids of the watches connecting.
 * @param connected The address each connected watch reported by id, null if it hasn't yet.
 * @param disconnecting Ids of the connected watches being let go.
 * @param sessions Ids with a session running.
 */
internal fun watchConnections(
	connecting: Set<String>,
	connected: Map<String, String?>,
	disconnecting: Set<String> = emptySet(),
	sessions: Set<String>,
): List<WatchConnection> =
	connecting.map { WatchConnection(it, connected[it], ConnectionStatus.Connecting) } +
		connected.filterKeys { it !in connecting && it !in disconnecting }.map { (id, address) ->
			WatchConnection(
				id = id,
				address = address,
				status = if (id in sessions) ConnectionStatus.Syncing else ConnectionStatus.Ready,
			)
		}

/**
 * This watch's connection in [connections], null if it isn't connecting or connected.
 *
 * Found by [PairedWatch.peripheralId] first, known before connecting, unless the watch reported
 * another address: a stale row's peripheral id may be another watch's by now, e.g. on iOS. A row
 * stored before it had one matches by address, which is the peripheral id on Android. Once the
 * watch reported its address it matches by that too, e.g. on iOS for a row without a peripheral
 * id. A UUID never equals an address, so no watch takes another's connection. Addresses match
 * ignoring case, like in [xyz.d1n0.data.repository.PairedWatchRepository.findByPeripheralId].
 */
fun PairedWatch.connectionIn(connections: List<WatchConnection>): WatchConnection? =
	connections.firstOrNull {
		it.id == peripheralId && (it.address == null || it.address.equals(address, ignoreCase = true))
	} ?: connections.firstOrNull {
		it.id.equals(address, ignoreCase = true) || it.address.equals(address, ignoreCase = true)
	}
