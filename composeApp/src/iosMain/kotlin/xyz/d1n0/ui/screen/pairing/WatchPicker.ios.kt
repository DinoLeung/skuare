package xyz.d1n0.ui.screen.pairing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import xyz.d1n0.Log
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.helper.runSuspendCatching
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.resources.Res
import xyz.d1n0.resources.pairing_picker_watch
import xyz.d1n0.sync.WatchAccessorySession
import xyz.d1n0.sync.WatchAccessorySession.PickResult
import xyz.d1n0.sync.WatchSessionHandler
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** How long to look for the picked watch's advertisement, see [pickedPeripheral]. */
private val SCAN_TIMEOUT = 2.seconds

actual val watchPickerGrantsBluetooth = true

@Composable
actual fun rememberWatchPicker(onPicked: (WatchPeripheral) -> Unit, onNoWatchFound: () -> Unit): (() -> Unit)? {
	val accessorySession = koinInject<WatchAccessorySession>()
	val pairedWatches = koinInject<PairedWatchRepository>()
	val sessionHandler = koinInject<WatchSessionHandler>()
	val scope = rememberCoroutineScope()
	val currentOnPicked by rememberUpdatedState(onPicked)
	val currentOnNoWatchFound by rememberUpdatedState(onNoWatchFound)

	return remember(accessorySession, pairedWatches, sessionHandler, scope) {
		var picking: Job? = null
		{
			if (picking?.isActive != true) picking = scope.launch {
				runSuspendCatching {
					// picked before but never paired, e.g. the app was closed first. It has no card to
					// forget it from, and the picker may leave out a watch the app has access to
					accessorySession.watchIds()
						.filter { pairedWatches.findByPeripheralId(it) == null && !sessionHandler.isHeld(it) }
						.forEach { accessorySession.remove(it) }

					when (val result = accessorySession.pickWatch(getString(Res.string.pairing_picker_watch))) {
						is PickResult.Picked -> currentOnPicked(pickedPeripheral(result.id))
						PickResult.NoWatchFound, PickResult.Failed -> currentOnNoWatchFound()
						PickResult.Cancelled -> Unit
					}
				}.onFailure {
					Log.e { "Watch pairing failed: ${it.message}" }
					currentOnNoWatchFound()
				}
			}
		}
	}
}

/**
 * The picked watch to connect to. The first use of Bluetooth creates a CBCentralManager, which finds
 * no watch by its UUID until Bluetooth is reported on. Only a scan waits for that, so this scans
 * first, and goes by the UUID if the watch stopped advertising meanwhile.
 *
 * @throws NoSuchElementException If iOS doesn't know the watch.
 */
@OptIn(ExperimentalUuidApi::class)
private suspend fun pickedPeripheral(id: String): WatchPeripheral =
	withTimeoutOrNull(SCAN_TIMEOUT) { Watch.scanner.advertisements.first { Watch.idOf(it) == id } }
		?.peripheral()
		?: WatchPeripheral(Uuid.parse(id))
