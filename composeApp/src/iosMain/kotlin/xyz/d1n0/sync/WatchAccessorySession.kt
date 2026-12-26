package xyz.d1n0.sync

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AccessorySetupKit.ASAccessory
import platform.AccessorySetupKit.ASAccessoryEvent
import platform.AccessorySetupKit.ASAccessoryEventTypeAccessoryAdded
import platform.AccessorySetupKit.ASAccessoryEventTypeActivated
import platform.AccessorySetupKit.ASAccessoryEventTypeInvalidated
import platform.AccessorySetupKit.ASAccessoryEventTypePickerDidDismiss
import platform.AccessorySetupKit.ASAccessorySession
import platform.AccessorySetupKit.ASDiscoveryDescriptor
import platform.AccessorySetupKit.ASErrorCodeDiscoveryTimeout
import platform.AccessorySetupKit.ASErrorCodeUserCancelled
import platform.AccessorySetupKit.ASPickerDisplayItem
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSError
import platform.UIKit.UIImage
import platform.darwin.dispatch_get_main_queue
import xyz.d1n0.Log
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

/**
 * The app's AccessorySetupKit session: the system picker for choosing a watch, and the watches the
 * user picked there. iOS lets the app see no others.
 *
 * Only compiled so far, never run on an iPhone, see "AccessorySetupKit" in research/ios-app-plan.md.
 * Everything runs on the main thread, the session reports its events there.
 */
@OptIn(ExperimentalForeignApi::class)
internal class WatchAccessorySession(private val log: Log) {
	private companion object {
		// both have to be listed in Info.plist, iOS ends the app when the picker opens otherwise
		const val SERVICE = "1804"
		const val NAME_SUBSTRING = "CASIO"

		val ACTIVATION_TIMEOUT = 5.seconds

		/** How long the picker's error may come after the picker closed. */
		val ERROR_TIMEOUT = 1.seconds
	}

	sealed interface PickResult {
		/** @property id The watch's CoreBluetooth UUID, the same as `Watch.id`. */
		data class Picked(val id: String) : PickResult
		data object NoWatchFound : PickResult
		/** The user closed the picker. */
		data object Cancelled : PickResult

		/** The picker couldn't be shown, or gave no usable watch. */
		data object Failed : PickResult
	}

	private val session = ASAccessorySession()
	private val activated = CompletableDeferred<Unit>()
	private var isActivating = false
	private var pick: Pick? = null

	/** A picker being shown. */
	private class Pick {
		val picked = CompletableDeferred<ASAccessory?>()
		val error = CompletableDeferred<NSError?>()
	}

	/** Activates the session, once per launch and before anything uses Bluetooth. */
	fun activate() {
		if (isActivating) return
		isActivating = true
		session.activateWithQueue(dispatch_get_main_queue()) { event -> event?.let(::onEvent) }
	}

	/** Waits until iOS reports the session active, for good if it never does. */
	suspend fun awaitActivated() = activated.await()

	private fun onEvent(event: ASAccessoryEvent) {
		when (event.eventType) {
			ASAccessoryEventTypeActivated -> {
				log.d { "Accessory session active with ${session.accessories.size} watches" }
				activated.complete(Unit)
			}
			ASAccessoryEventTypeInvalidated ->
				log.e { "Accessory session ended: ${event.error?.localizedDescription}" }
			// without waiting for the picker to close, a watch only takes a connection for a short time
			ASAccessoryEventTypeAccessoryAdded -> pick?.picked?.complete(event.accessory)
			ASAccessoryEventTypePickerDidDismiss -> pick?.picked?.complete(null)
			else -> log.d { "Accessory session event ${event.eventType}" }
		}
	}

	/**
	 * Shows the picker until the user picked a watch or closed it.
	 *
	 * @param name Shown under each watch found.
	 */
	suspend fun pickWatch(name: String): PickResult = withContext(Dispatchers.Main) {
		if (withTimeoutOrNull(ACTIVATION_TIMEOUT) { activated.await() } == null) {
			log.e { "Accessory session not active, can't show the watch picker" }
			return@withContext PickResult.Failed
		}
		val current = Pick().also { pick = it }
		try {
			session.showPickerForDisplayItems(listOf(displayItem(name))) { error ->
				current.error.complete(error)
				// the picker may never have opened, then nothing reports it closed
				if (error != null) current.picked.complete(null)
			}
			val accessory = current.picked.await()
			if (accessory != null) {
				val id = accessory.watchId
				if (id == null) log.e { "Picked watch has no Bluetooth identifier" }
				return@withContext id?.let(PickResult::Picked) ?: PickResult.Failed
			}
			val error = withTimeoutOrNull(ERROR_TIMEOUT) { current.error.await() }
			when (error?.code) {
				ASErrorCodeDiscoveryTimeout -> PickResult.NoWatchFound
				null, ASErrorCodeUserCancelled -> PickResult.Cancelled
				else -> {
					log.e { "Watch picker failed: ${error.localizedDescription}" }
					PickResult.Failed
				}
			}
		} finally {
			if (pick === current) pick = null
		}
	}

	/** The [PickResult.Picked.id]s of the watches the user picked, now or on an earlier launch. */
	suspend fun watchIds(): List<String> = withContext(Dispatchers.Main) {
		accessories().mapNotNull { it.watchId }
	}

	/** Takes the app's access to the watch back, so the picker offers it again. */
	suspend fun remove(id: String) = withContext(Dispatchers.Main) {
		val accessory = accessories().firstOrNull { it.watchId.equals(id, ignoreCase = true) } ?: return@withContext
		val error = suspendCancellableCoroutine<NSError?> { continuation ->
			session.removeAccessory(accessory) { if (continuation.isActive) continuation.resume(it) }
		}
		if (error != null) log.e { "Failed to remove watch $id: ${error.localizedDescription}" }
	}

	private fun accessories(): List<ASAccessory> = session.accessories.filterIsInstance<ASAccessory>()

	private fun displayItem(name: String) = ASPickerDisplayItem(
		name = name,
		productImage = UIImage.systemImageNamed("clock") ?: UIImage(),
		descriptor = ASDiscoveryDescriptor().apply {
			// AccessorySetupKit's binding only forward declares CBUUID, it is the same class
			@Suppress("CAST_NEVER_SUCCEEDS")
			bluetoothServiceUUID = CBUUID.UUIDWithString(SERVICE) as objcnames.classes.CBUUID
			bluetoothNameSubstring = NAME_SUBSTRING
		},
	)
}

/** Lowercase, as Kable's identifiers and so `Watch.id` are. */
private val ASAccessory.watchId: String?
	get() = bluetoothIdentifier?.UUIDString?.lowercase()
