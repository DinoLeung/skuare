package xyz.d1n0.sync

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.connection.watchBluetoothDevice
import xyz.d1n0.phone.PhoneFinder
import java.util.concurrent.ConcurrentHashMap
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

		/**
		 * A watch's connection ended. Runs on the main thread, where the service posts its notifications
		 * and sets [isRunning]: the check and the removal of the ended notices are one step there. Apart,
		 * a delayed cancel by notification id could take down the notification of the same watch
		 * connected again, which keeps its id.
		 */
		fun connectionEnded(context: Context) {
			if (Looper.myLooper() == Looper.getMainLooper()) endConnection(context)
			else Handler(Looper.getMainLooper()).post { endConnection(context) }
		}

		private fun endConnection(context: Context) {
			// Posted, so a refusal can't be thrown at the caller: the connection ended either way
			runCatching { endConnectionOnMain(context) }
				.onFailure { Log.w { "Couldn't tell the sync service a connection ended: ${it.message}" } }
		}

		private fun endConnectionOnMain(context: Context) {
			// A service that isn't running can't be started from the background in the foreground, and
			// one started without it mustn't be asked to show notifications. It was destroyed while a
			// watch was connected, e.g. by the system, and has nothing to stop or to show: the ended
			// notices go, the notifications it had went with it, see onDestroy. One that stops right after
			// this check is started by the call below, not in the foreground, see onStartCommand.
			if (!isRunning) {
				WatchNotifications.cancel(context, WatchNotifications.notices.dropEnded())
				return
			}
			// The service is running, so updating it from the background is allowed. It waits for any
			// background session to unwind before stopping itself.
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

	/**
	 * The background session job of each watch, by address (the watch id on Android). Started on the
	 * main thread, one per watch, so another watch coming in range gets its own while one runs. A job
	 * removes itself when it ends, and ends when its watch is done with, a kept one included, see
	 * [runSession]. Read from any thread.
	 */
	private val sessions = ConcurrentHashMap<String, Job>()

	/** The addresses with a session job running. */
	private fun sessionIds(): Set<String> = sessions.filterValues { it.isActive }.keys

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
	 * [stopIfIdle], so a start the system has issued but not delivered yet keeps the service.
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
					sessionIds = sessionIds(),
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
			ACTION_SHOW_CONNECTED -> {
				showNotifications(
					BackgroundSyncNotice.Connected(
						intent.getStringExtra(EXTRA_ADVERTISED_NAME),
						intent.getStringExtra(EXTRA_WATCH_ID),
					)
				)
				// The connection may have ended before this start came, with the service not running yet, see
				// connectionEnded, which sends it nothing then. Nothing else would stop it
				stopWhenIdle()
			}
			ACTION_CONNECTION_ENDED -> {
				// A failed connect ends its connection before the manager clears its id from
				// connecting, so this may come while it still counts, see stopWhenIdle
				releaseEndedNotices()
				// Not foreground yet: this start created the service from the background, see connectionEnded,
				// and it can't become one. It has no session and nothing to show, a connected watch's notice
				// waits for the next foreground start, so it stops, unless a later start is on its way
				// Without checking isIdle: a watch that is connected keeps no service either way, a service that
				// isn't foreground doesn't keep the process, so this is a gap the next foreground start closes
				if (foregroundNotificationId == null) stopSelfResult(startId) else stopWhenIdle()
			}
			ACTION_STOP_RINGING -> scope.launch {
				phoneFinder.stop()
				// started by the notification after the ringing ended on its own, nothing else to do
				withContext(Dispatchers.Main) { stopIfIdle() }
			}
			// nothing to do, stops only if nothing else keeps the service, a session or a connection may
			else -> stopWhenIdle()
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
		// A watch left connected after a lower-left long press (OpenAppRequested) ends its session
		// here too: it is Ready on the paired watch list until it disconnects, and the job doesn't wait for
		// that, so another watch coming in range gets its own job. The watch's ongoing notification
		// remains through the connection, see WatchConnectionNotifier, and opens the app on it once it
		// is Ready. The service stays while it is connected, see isServiceIdle, and
		// ACTION_CONNECTION_ENDED stops it after.
		watchSessionHandler.runBackground(WatchPeripheral(watchBluetoothDevice(address)))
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
			sessionRunning = sessionIds().isNotEmpty(),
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
		sessionIds = sessionIds(),
		ringing = phoneFinder.ringing.value,
		connectionActive = notices.hasConnected(),
		connectedIds = watchConnectionManager.watches.value.keys,
		connecting = watchConnectionManager.connecting.value,
	)

	/**
	 * Stops the service if it is idle. One only kept from stopping by a watch still connecting is
	 * checked again once none is, a connection that ends then sends no command if its watch isn't
	 * connected, see AndroidWatchConnectionNotifier.connectionEnded. A watch that connected
	 * meanwhile keeps the service, and so does a later start, see [stopIfIdle].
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
	 * before the start, whose id isn't known yet, so `stopSelfResult` refuses the stop (it refuses
	 * whenever the system has issued a start after [latestStartId], that start is on its way to
	 * [onStartCommand] and decides what the service does next), or after it set everything up.
	 */
	private fun stopIfIdle(): Boolean {
		val startId = latestStartId
		val idle = isIdle()
		if (idle) stopSelfResult(startId)
		return idle
	}

	private fun startBackgroundSession(address: String?) {
		when {
			// Nothing to run. Stops only if nothing else keeps the service, another watch's session or
			// connection may.
			address == null -> stopWhenIdle()
			// The presence callback can fire more than once for one connection.
			sessions[address]?.isActive == true -> log.d { "Background session already running, ignoring $address" }
			else -> {
				// Started lazily, after it is in the map: a session that ends at once removes itself
				// from the map, which must come after it was put there. Only the main thread starts
				// jobs, so the check above and the put can't interleave with another start.
				val job = scope.launch(start = CoroutineStart.LAZY) {
					try {
						runSession(address)
					} finally {
						sessions.remove(address, coroutineContext.job)
						// The watch is Ready or gone by now, see runSession. Other watches' sessions, and any
						// the app connected meanwhile, keep the service and their notifications, the ones of
						// watches that are gone are taken down. A long press leaves the phone ringing, the
						// service stays for that too.
						sessionEnded()
					}
				}
				sessions[address] = job
				job.start()
			}
		}
	}
}
