package xyz.d1n0.sync

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.juul.kable.Peripheral
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.Log
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.connection.watchBluetoothDevice
import xyz.d1n0.phone.PhoneFinder
import kotlin.time.Instant

/**
 * Owns the ongoing notification of every watch connection, see [WatchNotifications.notices], and is
 * foreground with one of them while any watch is connected. It also runs
 * [WatchSessionHandler.runBackground] when [WatchCompanionService] starts a background sync.
 *
 * Keeping the connection in a foreground service makes the notification and BLE work independent
 * of whether the activity is visible, backgrounded, or removed from Recents. Background work does
 * not run directly in [WatchCompanionService] because a connected watch stops advertising, so the
 * system may report it gone and unbind that service in the middle of a sync.
 */
class WatchSyncService : Service(), KoinComponent {
	companion object {
		private const val ACTION_RUN_BACKGROUND_SYNC = "xyz.d1n0.action.RUN_BACKGROUND_SYNC"
		private const val ACTION_SHOW_CONNECTED = "xyz.d1n0.action.SHOW_CONNECTED"
		private const val ACTION_CONNECTION_ENDED = "xyz.d1n0.action.CONNECTION_ENDED"
		private const val ACTION_STOP_RINGING = "xyz.d1n0.action.STOP_RINGING"
		private const val EXTRA_ADDRESS = "address"
		private const val EXTRA_WATCH_ID = "watch_id"
		private const val EXTRA_ADVERTISED_NAME = "advertised_name"

		/**
		 * Whether the service is created and not destroyed yet. Set on the main thread, so an update
		 * posted there reads it after the service's own stop, and can skip a notification that
		 * would outlive the service, ongoing and without anything to remove it.
		 */
		@Volatile
		var isRunning = false
			private set

		/**
		 * @param address BLE address of the watch, e.g. ED:A1:AF:D5:A2:40.
		 */
		fun start(context: Context, address: String, advertisedName: String?) {
			context.startForegroundService(
				Intent(context, WatchSyncService::class.java)
					.setAction(ACTION_RUN_BACKGROUND_SYNC)
					.putExtra(EXTRA_ADDRESS, address)
					.putExtra(EXTRA_ADVERTISED_NAME, advertisedName)
			)
		}

		fun showConnected(context: Context, watchId: String, advertisedName: String?) {
			context.startForegroundService(
				Intent(context, WatchSyncService::class.java)
					.setAction(ACTION_SHOW_CONNECTED)
					.putExtra(EXTRA_WATCH_ID, watchId)
					.putExtra(EXTRA_ADVERTISED_NAME, advertisedName)
			)
		}

		fun connectionEnded(context: Context) {
			// The service is already running in the foreground, so updating it from the background is
			// allowed. It waits for any background session to unwind before stopping itself.
			context.startService(
				Intent(context, WatchSyncService::class.java).setAction(ACTION_CONNECTION_ENDED)
			)
		}

		/** Stop on the find phone notification, and swiping it away. */
		fun stopRingingIntent(context: Context): Intent =
			Intent(context, WatchSyncService::class.java).setAction(ACTION_STOP_RINGING)
	}

	private val log: Log by inject()
	private val watchSessionHandler: WatchSessionHandler by inject()
	private val watchConnectionManager: WatchConnectionManager by inject()
	private val phoneFinder: PhoneFinder by inject()

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	@Volatile
	private var session: Job? = null

	private val notices = WatchNotifications.notices

	/**
	 * The [ConnectionNotice.watchId] whose notification the service is foreground with, null while
	 * it shows its own, see [WatchNotifications.SERVICE_ID]. Main thread only.
	 */
	private var foregroundWatchId: String? = null

	/** The id the service is foreground with. Main thread only. */
	private var foregroundNotificationId: Int? = null

	/**
	 * The id of the latest start command this service handled. Every stop goes through
	 * [stopIfNoLaterStart], so a start the system has issued but not delivered yet keeps the service.
	 */
	@Volatile
	private var latestStartId = 0

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onCreate() {
		super.onCreate()
		isRunning = true
		// Find phone rings outside any session, see PhoneFinder. While it rings, this service's
		// notification is the ringing one and the service stays up, a long press session started it.
		scope.launch(Dispatchers.Main) {
			var wasRinging = false
			combine(phoneFinder.ringing, phoneFinder.ringEndsAt) { ringing, endsAt -> ringing to endsAt }
				.collect { (ringing, endsAt) ->
					if (ringing) applyNotifications(endsAt)
					else if (wasRinging) ringingStopped()
					wasRinging = ringing
				}
		}
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		latestStartId = startId
		when (intent?.action) {
			ACTION_RUN_BACKGROUND_SYNC -> {
				// started in the foreground every time, so the notifications are shown again, see
				// backgroundSyncNotice for what the service shows before the watch has one
				when (val notice = backgroundSyncNotice(
					hasNotice = notices.all.isNotEmpty(),
					sessionRunning = session?.isActive == true,
					connectedIds = watchConnectionManager.watches.value.keys,
					connecting = watchConnectionManager.connecting.value,
					incomingName = intent.getStringExtra(EXTRA_ADVERTISED_NAME),
					// the id on Android is the address
					incomingId = intent.getStringExtra(EXTRA_ADDRESS),
				)) {
					BackgroundSyncNotice.KeepCurrent -> showNotifications()
					is BackgroundSyncNotice.Connected -> showNotifications(notice)
				}
				startBackgroundSession(intent.getStringExtra(EXTRA_ADDRESS))
			}
			ACTION_SHOW_CONNECTED -> showNotifications(
				BackgroundSyncNotice.Connected(
					intent.getStringExtra(EXTRA_ADVERTISED_NAME),
					intent.getStringExtra(EXTRA_WATCH_ID),
				)
			)
			ACTION_CONNECTION_ENDED -> {
				// A failed connect ends its connection before the manager clears its id from
				// connecting, so this may come while it still counts, see stopWhenIdle
				releaseEndedNotices()
				stopWhenIdle()
			}
			ACTION_STOP_RINGING -> scope.launch {
				phoneFinder.stop()
				// started by the notification after the ringing ended on its own, nothing else to do
				withContext(Dispatchers.Main) { stopIfIdle() }
			}
			else -> stopIfNoLaterStart()
		}
		return START_NOT_STICKY
	}

	override fun onDestroy() {
		isRunning = false
		scope.cancel()
		// Every notification is taken down, not only the foreground one. A connected watch stays in the
		// notices, the next start shows it again, see AndroidWatchConnectionNotifier.
		WatchNotifications.cancel(this, notices.all)
		notices.dropEnded()
		super.onDestroy()
	}

	private suspend fun runSession(address: String) {
		val result = watchSessionHandler.runBackground(Peripheral(watchBluetoothDevice(address)))
		if (result is BackgroundSessionResult.OpenAppRequested) {
			// The watch stays connected, Ready on the paired watch list, until it disconnects or the
			// app lets it go for another watch, which may only close it. There is no timeout of our
			// own (research/multi-watch-plan.md, Decisions): a watch nobody opens is let go once
			// Kable reports its link lost, and if it never does, this waits and the session stays
			// active, so no other watch is synced meanwhile. The ongoing connection notification
			// remains and opens the app on this watch once it is Ready; no separate open-app prompt is posted.
			watchSessionHandler.awaitReleased(result.watch)
		}
	}

	/**
	 * Answers a start in the foreground, and shows every watch's notification as it is, so another
	 * watch coming in range doesn't replace Syncing or Saving location with Connected. Every
	 * startForegroundService call is answered immediately, including updates while the activity is
	 * visible.
	 *
	 * @param beforeWatch What to show when no watch has a notification yet, the watch that is about to
	 *        connect. Replaced by its own notification once it has one.
	 */
	private fun showNotifications(beforeWatch: BackgroundSyncNotice.Connected? = null) {
		applyNotifications(beforeWatch = beforeWatch)
	}

	/**
	 * Shows the notifications: one per watch, the foreground one as the service's own, so the
	 * service stays foreground while any is connected. Find phone's takes the service's place while it
	 * rings, and the watches' are taken down meanwhile, they return when it stops. Main thread only.
	 */
	private fun applyNotifications(
		ringEndsAt: Instant? = phoneFinder.ringEndsAt.value,
		beforeWatch: BackgroundSyncNotice.Connected? = null,
	) {
		val manager = getSystemService(NotificationManager::class.java)
		if (phoneFinder.ringing.value) {
			startForegroundAs(WatchNotifications.SERVICE_ID, WatchNotifications.ringing(this, ringEndsAt))
			foregroundWatchId = null
			WatchNotifications.cancel(this, notices.all)
			return
		}
		val foreground = notices.foreground(foregroundWatchId)
		foregroundWatchId = foreground?.watchId
		if (foreground == null) {
			startForegroundAs(
				WatchNotifications.SERVICE_ID,
				WatchNotifications.transient(this, beforeWatch?.watchId, beforeWatch?.name),
			)
			return
		}
		startForegroundAs(foreground.notificationId, WatchNotifications.notification(this, foreground))
		// Android removes the notification the service was foreground with when it is foreground with
		// another id, so every other one is posted again after it, never before, and not only when changed.
		notices.all.filter { it.watchId != foreground.watchId }
			.forEach { WatchNotifications.update(this, it) }
		// find phone's, or the service's own before the watch connected
		manager.cancel(WatchNotifications.SERVICE_ID)
	}

	private fun startForegroundAs(id: Int, notification: Notification) {
		startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
		foregroundNotificationId = id
	}

	/**
	 * Takes down the notifications of the watches that disconnected, see
	 * [ConnectionNotices.releaseEnded]. The foreground one moves first. Main thread only.
	 */
	private fun releaseEndedNotices() {
		val release = notices.releaseEnded(
			sessionRunning = session?.isActive == true,
			ringing = phoneFinder.ringing.value,
			foregroundNotificationId = foregroundNotificationId,
		)
		if (release.refresh) applyNotifications()
		WatchNotifications.cancel(this, release.cancel)
	}

	/** A background session ended, the notifications of the watches it let go go with it. */
	private fun sessionEnded() {
		scope.launch(Dispatchers.Main) { releaseEndedNotices() }
		stopWhenIdle()
	}

	/** Back to the watches' notifications while one is still connected, else done. */
	private fun ringingStopped() {
		if (!stopIfIdle()) applyNotifications()
	}

	/** See [isServiceIdle]. */
	private fun isIdle() = isServiceIdle(
		sessionRunning = session?.isActive == true,
		ringing = phoneFinder.ringing.value,
		connectionActive = notices.hasConnected(),
		connectedIds = watchConnectionManager.watches.value.keys,
		connecting = watchConnectionManager.connecting.value,
	)

	/**
	 * Stops the service if it is idle. One only kept from stopping by a watch still connecting is
	 * checked again once none is, a connection that ends then sends no command if its watch isn't
	 * connected, see AndroidWatchConnectionNotifier.connectionEnded. A watch that connected
	 * meanwhile keeps the service, and so does a later start, see [stopIfNoLaterStart].
	 *
	 * Any thread may call this, the checks run on the main thread, after the start commands queued
	 * meanwhile, see [stopIfIdle].
	 */
	private fun stopWhenIdle() {
		scope.launch(Dispatchers.Main) {
			if (stopIfIdle()) return@launch
			// not only while connecting isn't empty: it may clear between the check and a read of it,
			// and first returns at once when it is empty, to check the rest again
			watchConnectionManager.connecting.first { it.isEmpty() }
			stopIfIdle()
		}
	}

	/**
	 * Stops the service if it is idle, and returns whether it was. Main thread only: a start
	 * command sets [latestStartId] before it installs its session and connection state, so a check
	 * on another thread could read that id while the state is still missing, stop the service with
	 * it, and cancel the session the start is about to run. On the main thread it runs either
	 * before the start, whose id isn't known yet, so a stop is refused, see [stopIfNoLaterStart],
	 * or after it set everything up.
	 */
	private fun stopIfIdle(): Boolean {
		val startId = latestStartId
		val idle = isIdle()
		if (idle) stopSelfResult(startId)
		return idle
	}

	/**
	 * Stops the service unless the system has issued a start after the latest one handled, which
	 * `stopSelfResult` refuses. That start is on its way to [onStartCommand] and decides what the
	 * service does next. Called without an idle check, or from the main thread where no start is
	 * handled meanwhile, otherwise use [stopIfIdle].
	 */
	private fun stopIfNoLaterStart() {
		stopSelfResult(latestStartId)
	}

	private fun startBackgroundSession(address: String?) {
		when {
			// The presence callback can fire more than once for one connection.
			session?.isActive == true -> log.d { "Background session already running, ignoring $address" }
			address == null -> stopIfNoLaterStart()
			else -> session = scope.launch {
				try {
					runSession(address)
				} finally {
					session = null
					// A watch kept after a lower-left long press has disconnected by now, see
					// runSession. Another watch the app connected meanwhile keeps the service and its
					// notification, the ones of watches that are gone are taken down. A long press leaves the
					// phone ringing, the service stays for that too.
					sessionEnded()
				}
			}
		}
	}
}
