package xyz.d1n0

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.tooling.preview.Preview
import org.koin.android.ext.android.inject
import xyz.d1n0.donation.PlayDonationStore
import xyz.d1n0.sync.WatchNotifications
import xyz.d1n0.sync.WatchOpenRequests

class MainActivity : ComponentActivity() {
	private val openRequests: WatchOpenRequests by inject()
	private val donations: PlayDonationStore by inject()

	/**
	 * Tokens of the notification intents taken, see [WatchNotifications.EXTRA_OPEN_TOKEN], kept
	 * across a recreation. The system hands a restored activity the intent it was started with
	 * again, which isn't asked for twice: [startToken] is that one, [lastToken] the last one taken
	 * in [onNewIntent], which doesn't replace it. A new tap is neither, and a tap while the app runs
	 * comes to [onNewIntent] anyway.
	 */
	private var startToken = 0L
	private var lastToken = 0L

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)

		startToken = savedInstanceState?.getLong(STATE_START_TOKEN) ?: 0L
		lastToken = savedInstanceState?.getLong(STATE_LAST_TOKEN) ?: 0L
		requestWatchFrom(intent, isStartIntent = true)

		setContent {
			// The activity handles uiMode changes itself rather than being recreated, so the system
			// bar icons follow the theme from here instead of once in onCreate
			val darkTheme = isSystemInDarkTheme()
			DisposableEffect(darkTheme) {
				enableEdgeToEdge(
					statusBarStyle = SystemBarStyle.auto(
						lightScrim = Color.TRANSPARENT,
						darkScrim = Color.TRANSPARENT,
					) { darkTheme },
					navigationBarStyle = SystemBarStyle.auto(
						lightScrim = Color.argb(0xe6, 0xFF, 0xFF, 0xFF),
						darkScrim = Color.argb(0x80, 0x1b, 0x1b, 0x1b),
					) { darkTheme },
				)
				onDispose {}
			}

			App()
		}
	}

	override fun onResume() {
		super.onResume()
		donations.onResume(this)
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putLong(STATE_START_TOKEN, startToken)
		outState.putLong(STATE_LAST_TOKEN, lastToken)
	}

	// singleTop: a tap on a notification while the app is running comes here, not to onCreate
	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		requestWatchFrom(intent, isStartIntent = false)
	}

	/**
	 * Asks to open the watch a notification tap carries, see [WatchNotifications.ACTION_OPEN_WATCH].
	 * The launcher's intent carries none and shows the list. Taken out of the intent, so it is
	 * asked for once.
	 *
	 * @param isStartIntent Whether this is the intent the activity was started with, which a restored
	 *        activity gets again. A tap delivered to [onNewIntent] is always new, also on a
	 *        notification tapped twice.
	 */
	private fun requestWatchFrom(intent: Intent, isStartIntent: Boolean) {
		val watchId = intent.getStringExtra(WatchNotifications.EXTRA_OPEN_WATCH_ID) ?: return
		val token = intent.getLongExtra(WatchNotifications.EXTRA_OPEN_TOKEN, 0L)
		intent.removeExtra(WatchNotifications.EXTRA_OPEN_WATCH_ID)
		// the intent a restored activity was started with, taken before
		if (isStartIntent && token != 0L && (token == startToken || token == lastToken)) return
		if (isStartIntent) startToken = token else lastToken = token
		// the app reopened from Recents is started with the intent of its first start, which was
		// taken already
		if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
		openRequests.request(watchId)
	}

	private companion object {
		const val STATE_START_TOKEN = "start_open_token"
		const val STATE_LAST_TOKEN = "last_open_token"
	}
}

@Preview
@Composable
fun AppAndroidPreview() {
	AppPreview()
}
