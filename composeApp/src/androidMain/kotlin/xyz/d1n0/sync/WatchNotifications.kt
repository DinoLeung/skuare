package xyz.d1n0.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import xyz.d1n0.MainActivity
import xyz.d1n0.R
import kotlin.time.Instant

object WatchNotifications {
	private const val CHANNEL_ID = "watch_connection"
	private const val FIND_PHONE_CHANNEL_ID = "find_phone"
	const val CONNECTION_ID = 1

	/** The action of [openWatchIntent], and so of an intent that is not the launcher's. */
	const val ACTION_OPEN_WATCH = "xyz.d1n0.action.OPEN_WATCH"

	/** The [xyz.d1n0.lib.model.Watch.id] of the watch [openWatchIntent] opens. */
	const val EXTRA_OPEN_WATCH_ID = "open_watch_id"

	/**
	 * When [openWatchIntent] was built, so an activity restored with the intent it was started with
	 * tells it from a tap it hasn't handled yet. Never 0.
	 */
	const val EXTRA_OPEN_TOKEN = "open_token"

	/**
	 * The watch's name in the last connection notification, to show it again when find phone stops
	 * ringing while a watch is still connected.
	 */
	@Volatile
	var lastConnectedName: String? = null

	/**
	 * The id of the watch in the last connection notification, null if it had none, e.g. the demo
	 * watch. Kept with [lastConnectedName].
	 */
	@Volatile
	var lastConnectedWatchId: String? = null

	/** Sets [lastConnectedName] and [lastConnectedWatchId] together, they belong to one watch. */
	fun rememberConnected(watchId: String?, name: String?) {
		lastConnectedName = name
		lastConnectedWatchId = watchId
	}

	@Volatile
	private var lastConnection: Notification? = null

	/**
	 * Ongoing notification of [WatchSyncService]. Immediate foreground-service behavior prevents
	 * Android from deferring its display during a short connection.
	 */
	fun connected(context: Context, watchId: String?, name: String?): Notification {
		rememberConnected(watchId, name)
		return connectionNotification(
			context,
			watchId,
			name?.let { context.getString(R.string.notification_connected, it) }
				?: context.getString(R.string.notification_connected_unnamed),
		)
	}

	/**
	 * The connection notification built last, e.g. Syncing or Saving location, null if none was. To
	 * show it again as it is. Every one built is shown, by the service or by an update.
	 */
	fun current(): Notification? = lastConnection

	fun syncing(context: Context, watchId: String?): Notification =
		connectionNotification(context, watchId, context.getString(R.string.notification_syncing))

	fun updateConnected(context: Context, watchId: String?, name: String?) {
		context.getSystemService(NotificationManager::class.java)
			.notify(CONNECTION_ID, connected(context, watchId, name))
	}

	fun updateSyncing(context: Context, watchId: String?) {
		context.getSystemService(NotificationManager::class.java)
			.notify(CONNECTION_ID, syncing(context, watchId))
	}

	/**
	 * The watch disconnected and the phone's location is still being read. Replaces the
	 * foreground notification, so it goes away with [WatchSyncService].
	 */
	fun updateSavingLocation(context: Context, watchId: String?) {
		context.getSystemService(NotificationManager::class.java)
			.notify(CONNECTION_ID, connectionNotification(context, watchId, context.getString(R.string.notification_saving_location)))
	}

	/**
	 * [WatchSyncService]'s notification while find phone rings, in place of the connection one: shown
	 * heads-up and on the lock screen, with Stop. Swiping it away, which Android 14+ allows for
	 * foreground service notifications, stops the ringing too, so it never rings without one.
	 *
	 * @param endsAt When the ringing stops by itself, counted down, null while it rings until stopped.
	 */
	fun ringing(context: Context, endsAt: Instant?): Notification {
		createFindPhoneChannel(context)
		val stop = PendingIntent.getService(
			context,
			0,
			WatchSyncService.stopRingingIntent(context),
			PendingIntent.FLAG_IMMUTABLE,
		)
		return Notification.Builder(context, FIND_PHONE_CHANNEL_ID)
			.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
			.setContentTitle(context.getString(R.string.notification_find_phone_title))
			.setContentIntent(openApp(context))
			.setDeleteIntent(stop)
			.addAction(
				Notification.Action.Builder(null, context.getString(R.string.notification_find_phone_stop), stop).build()
			)
			.setCategory(Notification.CATEGORY_ALARM)
			.setVisibility(Notification.VISIBILITY_PUBLIC)
			.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
			.setOngoing(true)
			.apply {
				if (endsAt != null) {
					setWhen(endsAt.toEpochMilliseconds())
					setUsesChronometer(true)
					setChronometerCountDown(true)
				} else {
					setShowWhen(false)
				}
			}
			.build()
	}

	private fun connectionNotification(context: Context, watchId: String?, status: String): Notification {
		createChannel(context)
		return Notification.Builder(context, CHANNEL_ID)
			.setSmallIcon(android.R.drawable.stat_notify_sync)
			.setContentTitle(status)
			.setContentIntent(openWatch(context, watchId))
			.setCategory(Notification.CATEGORY_SERVICE)
			.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
			.setOnlyAlertOnce(true)
			.setOngoing(true)
			.build().also { lastConnection = it }
	}

	private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
		context,
		0,
		context.packageManager.getLaunchIntentForPackage(context.packageName),
		PendingIntent.FLAG_IMMUTABLE,
	)

	/**
	 * Opens the app on [watchId]'s screens once it is Ready, see [openWatchIntent]. The list for a
	 * notification without a watch, e.g. the demo watch's.
	 *
	 * Each watch's intent has its own data, a URI with the watch id: Android matches pending intents
	 * by their action, data and component, never their extras, so without it a second watch's
	 * notification would get the first one's intent and open the same watch. Unlike a request code
	 * made from the id, two ids never share one. Updated to the extras given, in case the system
	 * kept one.
	 */
	private fun openWatch(context: Context, watchId: String?): PendingIntent {
		if (watchId == null) return openApp(context)
		return PendingIntent.getActivity(
			context,
			0,
			openWatchIntent(context, watchId),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
	}

	/**
	 * Not the launcher's intent: that one matches the app's task and only brings it to the front,
	 * [MainActivity.onNewIntent] never gets it. Its own action keeps the two apart.
	 */
	private fun openWatchIntent(context: Context, watchId: String): Intent =
		Intent(context, MainActivity::class.java)
			.setAction(ACTION_OPEN_WATCH)
			.setData(Uri.Builder().scheme("skuare").authority("watch").appendPath(watchId).build())
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra(EXTRA_OPEN_WATCH_ID, watchId)
			.putExtra(EXTRA_OPEN_TOKEN, System.currentTimeMillis())

	private fun createChannel(context: Context) {
		context.getSystemService(NotificationManager::class.java).createNotificationChannel(
			NotificationChannel(
				CHANNEL_ID,
				context.getString(R.string.notification_channel_watch_connection),
				NotificationManager.IMPORTANCE_LOW,
			)
		)
	}

	/** High importance, so it shows heads-up. Silent: the ringer plays its own sound and vibrates. */
	private fun createFindPhoneChannel(context: Context) {
		context.getSystemService(NotificationManager::class.java).createNotificationChannel(
			NotificationChannel(
				FIND_PHONE_CHANNEL_ID,
				context.getString(R.string.notification_channel_find_phone),
				NotificationManager.IMPORTANCE_HIGH,
			).apply {
				setSound(null, null)
				enableVibration(false)
				lockscreenVisibility = Notification.VISIBILITY_PUBLIC
			}
		)
	}
}
