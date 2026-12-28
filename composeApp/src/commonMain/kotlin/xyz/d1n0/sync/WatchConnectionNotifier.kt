package xyz.d1n0.sync

/**
 * Reports the parts of a watch connection that need to be visible to the user.
 *
 * Android implements this with an ongoing foreground-service notification. Other platforms use
 * [None] until they have an equivalent implementation.
 *
 * Every call says which watch it is about by [xyz.d1n0.kasio.model.Watch.id], an opaque key: the
 * address on Android, a UUID on iOS. Never use it as an address, iOS only learns that after
 * connecting.
 */
interface WatchConnectionNotifier {
	/**
	 * Called immediately before the BLE connection attempt starts with its best known name.
	 *
	 * @param connection Stands for this connection, compared by identity: the
	 *        [xyz.d1n0.kasio.model.Watch] being connected. Only its [connectionEnded] ends this
	 *        notification, so a late end of an earlier connection of the same watch changes nothing.
	 *        [savingLocation] also ends it, for the connection it is asked for, when the session let the
	 *        watch go.
	 */
	fun connectionStarted(watchId: String, name: String?, connection: Any)

	/**
	 * Updates the connected message after the user-defined watch name has been read.
	 *
	 * @param connection See [connectionStarted]. This and the other updates of a connection, [timeSyncStarted]
	 *        and [timeSyncFinished], are ignored if the watch's notification belongs to another connection
	 *        by now.
	 */
	fun connectionNameUpdated(watchId: String, name: String?, connection: Any)

	/** Called immediately before the watch time is adjusted. */
	fun timeSyncStarted(watchId: String, connection: Any)

	/** Restores the connected state after the time adjustment finishes. */
	fun timeSyncFinished(watchId: String, name: String?, connection: Any)

	/**
	 * Called after the BLE connection ends or its connection attempt fails.
	 *
	 * @param connection What [connectionStarted] was given. Ignored if the watch's notification
	 *        belongs to another connection by now.
	 */
	fun connectionEnded(watchId: String, connection: Any)

	/**
	 * Called after a background session let the watch go while the phone's location is still
	 * being read, until the session ends.
	 *
	 * @param connection The connection the session ran on, what [connectionStarted] was given. Ignored if
	 *        the watch's notification belongs to another connection by now, a late call of a session
	 *        that ended mustn't change what a later connection shows. Null for a session that failed to
	 *        connect while an earlier one still saves its location: ignored if the watch is connected.
	 */
	fun savingLocation(watchId: String, connection: Any?)

	object None : WatchConnectionNotifier {
		override fun connectionStarted(watchId: String, name: String?, connection: Any) = Unit
		override fun connectionNameUpdated(watchId: String, name: String?, connection: Any) = Unit
		override fun timeSyncStarted(watchId: String, connection: Any) = Unit
		override fun timeSyncFinished(watchId: String, name: String?, connection: Any) = Unit
		override fun connectionEnded(watchId: String, connection: Any) = Unit
		override fun savingLocation(watchId: String, connection: Any?) = Unit
	}
}
