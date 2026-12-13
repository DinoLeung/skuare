package xyz.d1n0.sync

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
 * Owns the ongoing notification for every watch connection. It also runs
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
	@Volatile
	private var connectionActive = false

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
					if (ringing) showRinging(endsAt)
					else if (wasRinging) ringingStopped()
					wasRinging = ringing
				}
		}
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		latestStartId = startId
		when (intent?.action) {
			ACTION_RUN_BACKGROUND_SYNC -> {
				// started in the foreground every time, so the notification is shown again, see
				// backgroundSyncNotice for what it shows
				when (val notice = backgroundSyncNotice(
					sessionRunning = session?.isActive == true,
					ringing = phoneFinder.ringing.value,
					connectedIds = watchConnectionManager.watches.value.keys,
					connecting = watchConnectionManager.connecting.value,
					incomingName = intent.getStringExtra(EXTRA_ADVERTISED_NAME),
					// the id on Android is the address
					incomingId = intent.getStringExtra(EXTRA_ADDRESS),
					lastName = WatchNotifications.lastConnectedName,
					lastId = WatchNotifications.lastConnectedWatchId,
				)) {
					BackgroundSyncNotice.KeepCurrent -> showCurrent()
					is BackgroundSyncNotice.Connected -> showConnected(notice.watchId, notice.name)
				}
				startBackgroundSession(intent.getStringExtra(EXTRA_ADDRESS))
			}
			ACTION_SHOW_CONNECTED -> showConnected(
				intent.getStringExtra(EXTRA_WATCH_ID),
				intent.getStringExtra(EXTRA_ADVERTISED_NAME),
			)
			ACTION_CONNECTION_ENDED -> {
				connectionActive = false
				// A failed connect ends its connection before the manager clears its id from
				// connecting, so this may come while it still counts, see stopWhenIdle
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

	private fun showConnected(watchId: String?, advertisedName: String?) {
		connectionActive = true
		// Every startForegroundService call is answered immediately, including updates while the
		// activity is visible. While find phone rings, its notification stays, a watch connecting
		// meanwhile, e.g. for another long press, doesn't replace it.
		val notification =
			if (phoneFinder.ringing.value) {
				WatchNotifications.rememberConnected(watchId, advertisedName)
				WatchNotifications.ringing(this, phoneFinder.ringEndsAt.value)
			} else {
				WatchNotifications.connected(this, watchId, advertisedName)
			}
		startForeground(WatchNotifications.CONNECTION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
	}

	/**
	 * Answers a start in the foreground with the notification as it is, so another watch coming in
	 * range doesn't replace Syncing or Saving location with Connected.
	 */
	private fun showCurrent() {
		connectionActive = true
		val notification = WatchNotifications.current()
			?: WatchNotifications.connected(this, WatchNotifications.lastConnectedWatchId, WatchNotifications.lastConnectedName)
		startForeground(WatchNotifications.CONNECTION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
	}

	private fun showRinging(endsAt: Instant?) {
		startForeground(
			WatchNotifications.CONNECTION_ID,
			WatchNotifications.ringing(this, endsAt),
			ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
		)
	}

	/** Back to the connection notification while a watch is still connected, else done. */
	private fun ringingStopped() {
		if (!stopIfIdle()) showConnected(WatchNotifications.lastConnectedWatchId, WatchNotifications.lastConnectedName)
	}

	/** See [isServiceIdle]. */
	private fun isIdle() = isServiceIdle(
		sessionRunning = session?.isActive == true,
		ringing = phoneFinder.ringing.value,
		connectionActive = connectionActive,
		connectedIds = watchConnectionManager.watches.value.keys,
		connecting = watchConnectionManager.connecting.value,
	)

	/**
	 * Stops the service if it is idle. One only kept from stopping by a watch still connecting is
	 * checked again once none is, a connection that ends then sends no command if its notification
	 * isn't active, see AndroidWatchConnectionNotifier.connectionEnded. A watch that connected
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
			address == null -> {
				connectionActive = false
				stopIfNoLaterStart()
			}
			else -> session = scope.launch {
				try {
					runSession(address)
				} finally {
					session = null
					// A watch kept after a lower-left long press has disconnected by now, see
					// runSession. Another watch the app connected meanwhile keeps the service and its
					// notification. A long press leaves the phone ringing, the service stays for that too.
					stopWhenIdle()
				}
			}
		}
	}
}
