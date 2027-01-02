package xyz.d1n0.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionNone
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionCustomDismissAction
import platform.UserNotifications.UNNotificationDismissActionIdentifier
import platform.UserNotifications.UNNotificationInterruptionLevel
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import xyz.d1n0.resources.Res
import xyz.d1n0.resources.find_phone_ringing_text
import xyz.d1n0.resources.find_phone_ringing_title
import xyz.d1n0.resources.find_phone_stop

/**
 * The notification with Stop while [PhoneFinder.ringing], the iOS side of Android's
 * WatchSyncService ringing notification. Stop and swiping it away both stop the ringing. Interruption
 * level active: time sensitive would break through Focus, but needs a capability of a paid account,
 * see research/ios-app-plan.md.
 *
 * Only type-checked so far (no device). [start] belongs at app launch with iOS background sync, it
 * sets the app's notification center delegate, which iOS needs before launch ends to deliver a Stop
 * tapped while the app wasn't running.
 */
class IosRingingNotification(private val phoneFinder: PhoneFinder) {
	private val center = UNUserNotificationCenter.currentNotificationCenter()

	// the center holds its delegate weakly
	private var delegate: Delegate? = null

	fun start(scope: CoroutineScope) {
		val delegate = Delegate(scope, phoneFinder)
		this.delegate = delegate
		center.delegate = delegate
		scope.launch {
			center.setNotificationCategories(setOf(category()))
			phoneFinder.ringing.collect { ringing -> if (ringing) show() else remove() }
		}
	}

	// the texts are read before the calls: arguments already converted for Objective-C may be freed
	// while getString suspends
	private suspend fun category(): UNNotificationCategory {
		val stop = getString(Res.string.find_phone_stop)
		return UNNotificationCategory.categoryWithIdentifier(
			CATEGORY,
			actions = listOf(
				UNNotificationAction.actionWithIdentifier(STOP_ACTION, stop, UNNotificationActionOptionNone),
			),
			intentIdentifiers = emptyList<String>(),
			options = UNNotificationCategoryOptionCustomDismissAction,
		)
	}

	private suspend fun show() {
		val title = getString(Res.string.find_phone_ringing_title)
		val text = getString(Res.string.find_phone_ringing_text)
		val content = UNMutableNotificationContent().apply {
			setTitle(title)
			setBody(text)
			setCategoryIdentifier(CATEGORY)
			setInterruptionLevel(UNNotificationInterruptionLevel.UNNotificationInterruptionLevelActive)
		}
		center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(ID, content, null), null)
	}

	private fun remove() {
		center.removePendingNotificationRequestsWithIdentifiers(listOf(ID))
		center.removeDeliveredNotificationsWithIdentifiers(listOf(ID))
	}

	private class Delegate(
		private val scope: CoroutineScope,
		private val phoneFinder: PhoneFinder,
	) : NSObject(), UNUserNotificationCenterDelegateProtocol {
		override fun userNotificationCenter(
			center: UNUserNotificationCenter,
			didReceiveNotificationResponse: UNNotificationResponse,
			withCompletionHandler: () -> Unit,
		) {
			val action = didReceiveNotificationResponse.actionIdentifier
			if (action != STOP_ACTION && action != UNNotificationDismissActionIdentifier) {
				withCompletionHandler()
				return
			}
			scope.launch {
				try {
					phoneFinder.stop()
				} finally {
					// UIKit wants it on the main thread, whatever dispatcher the scope has
					withContext(NonCancellable + Dispatchers.Main) { withCompletionHandler() }
				}
			}
		}

		// shown with the app open too, the in-app Stop is on another screen
		override fun userNotificationCenter(
			center: UNUserNotificationCenter,
			willPresentNotification: UNNotification,
			withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
		) {
			withCompletionHandler(UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList)
		}
	}

	private companion object {
		const val ID = "find_phone_ringing"
		const val CATEGORY = "find_phone"
		const val STOP_ACTION = "stop"
	}
}
