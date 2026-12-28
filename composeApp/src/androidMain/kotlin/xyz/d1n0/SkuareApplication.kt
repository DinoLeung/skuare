package xyz.d1n0

import android.app.Application
import android.content.pm.ApplicationInfo
import org.koin.android.ext.koin.androidContext
import xyz.d1n0.sync.WatchNotifications

/**
 * Starts Koin for the whole process, so background services can use it without the UI.
 */
class SkuareApplication : Application() {
	override fun onCreate() {
		super.onCreate()
		if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.logEverything()
		initKoin {
			androidContext(this@SkuareApplication)
		}
		// Before any service of this process can post one: what is posted now is an earlier process's
		runCatching { WatchNotifications.cancelLeftovers(this) }
			.onSuccess { if (it > 0) Log.i { "Took down $it watch notifications left by an earlier process" } }
			.onFailure { Log.w { "Couldn't take down notifications left by an earlier process: ${it.message}" } }
	}
}
