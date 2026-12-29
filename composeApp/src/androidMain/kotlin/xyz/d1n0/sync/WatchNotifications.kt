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

	/**
	 * The id of the service's own notification: find phone's while it rings, else one shown only
	 * while no watch has one, e.g. before the watch that came in range has connected. The watches'
	 * notifications have ids of their own, see [notices].
	 */
	const val SERVICE_ID = 1

	/** The action of [openWatchIntent], and so of an intent that is not the launcher's. */
	const val ACTION_OPEN_WATCH = "xyz.d1n0.action.OPEN_WATCH"

	/** The [xyz.d1n0.kasio.model.Watch.id] of the watch [openWatchIntent] opens. */
	const val EXTRA_OPEN_WATCH_ID = "open_watch_id"

	/**
	 * When [openWatchIntent] was built, so an activity restored with the intent it was started with
	 * tells it from a tap it hasn't handled yet. Never 0.
	 */
	const val EXTRA_OPEN_TOKEN = "open_token"

	/** Every watch's ongoing notification, with what each one shows. */
	val notices = ConnectionNotices()

	/**
	 * [notice]'s ongoing notification. Immediate foreground-service behavior prevents Android from
	 * deferring its display during a short connection.
	 */
	fun notification(context: Context, notice: ConnectionNotice): Notification =
		connectionNotification(
			context,
			notice.watchId,
			when (notice.status) {
				NoticeStatus.Connected -> connectedText(context, notice.name)
				NoticeStatus.Syncing -> context.getString(R.string.notification_syncing)
				NoticeStatus.SavingLocation -> context.getString(R.string.notification_saving_location)
			},
			// Connected says whose it is already. The watch's own name, not translated.
			name = notice.name.takeIf { notice.status != NoticeStatus.Connected },
		)

	/**
	 * The service's own Connected notification, for a watch that has none yet. It opens [watchId]'s
	 * screens, the list for null, e.g. the demo watch.
	 */
	fun transient(context: Context, watchId: String?, name: String?): Notification =
		connectionNotification(context, watchId, connectedText(context, name))

	/**
	 * Posts [notice]'s notification, or updates it. A notification the service is foreground with is
	 * updated in place.
	 */
	fun update(context: Context, notice: ConnectionNotice) {
		context.getSystemService(NotificationManager::class.java)
			.notify(notice.notificationId, notification(context, notice))
	}

	fun cancel(context: Context, toCancel: List<ConnectionNotice>) {
		val manager = context.getSystemService(NotificationManager::class.java)
		toCancel.forEach { manager.cancel(it.notificationId) }
	}

	/**
	 * Takes down the watch connection notifications an earlier process left, for the start of a
	 * process: nothing of this one has posted yet. The system removes the foreground service's own
	 * notification when its process dies, but not the others, and their ids can't be told from this
	 * process's: they are made in the order the watches are seen, see [ConnectionNotices]. Their
	 * connections died with the process, so every one on the channel is stale.
	 *
	 * @return How many were taken down.
	 */
	fun cancelLeftovers(context: Context): Int {
		val manager = context.getSystemService(NotificationManager::class.java)
		val leftovers = manager.activeNotifications.filter { it.notification.channelId == CHANNEL_ID }
		leftovers.forEach { manager.cancel(it.tag, it.id) }
		return leftovers.size
	}

	private fun connectedText(context: Context, name: String?): String =
		name?.let { context.getString(R.string.notification_connected, it) }
			?: context.getString(R.string.notification_connected_unnamed)

	/**
	 * [WatchSyncService]'s notification while find phone rings, in place of the watches' connection ones: shown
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

	private fun connectionNotification(
		context: Context,
		watchId: String?,
		status: String,
		name: String? = null,
	): Notification {
		createChannel(context)
		return Notification.Builder(context, CHANNEL_ID)
			.setSmallIcon(android.R.drawable.stat_notify_sync)
			.setContentTitle(status)
			.setContentText(name)
			.setContentIntent(openWatch(context, watchId))
			.setCategory(Notification.CATEGORY_SERVICE)
			.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
			.setOnlyAlertOnce(true)
			.setOngoing(true)
			.build()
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
