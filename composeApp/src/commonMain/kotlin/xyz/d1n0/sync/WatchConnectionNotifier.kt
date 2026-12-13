package xyz.d1n0.sync

/**
 * Reports the parts of a watch connection that need to be visible to the user.
 *
 * Android implements this with an ongoing foreground-service notification. Other platforms use
 * [None] until they have an equivalent implementation.
 *
 * Every call says which watch it is about by [xyz.d1n0.lib.model.Watch.id], an opaque key: the
 * address on Android, a UUID on iOS. Never use it as an address, iOS only learns that after
 * connecting.
 */
interface WatchConnectionNotifier {
	/** Called immediately before the BLE connection attempt starts with its best known name. */
	fun connectionStarted(watchId: String, name: String?)

	/** Updates the connected message after the user-defined watch name has been read. */
	fun connectionNameUpdated(watchId: String, name: String?)

	/** Called immediately before the watch time is adjusted. */
	fun timeSyncStarted(watchId: String)

	/** Restores the connected state after the time adjustment finishes. */
	fun timeSyncFinished(watchId: String, name: String?)

	/** Called after the BLE connection ends or its connection attempt fails. */
	fun connectionEnded(watchId: String)

	/**
	 * Called after a background session let the watch go while the phone's location is still
	 * being read, until the session ends.
	 */
	fun savingLocation(watchId: String)

	object None : WatchConnectionNotifier {
		override fun connectionStarted(watchId: String, name: String?) = Unit
		override fun connectionNameUpdated(watchId: String, name: String?) = Unit
		override fun timeSyncStarted(watchId: String) = Unit
		override fun timeSyncFinished(watchId: String, name: String?) = Unit
		override fun connectionEnded(watchId: String) = Unit
		override fun savingLocation(watchId: String) = Unit
	}
}
