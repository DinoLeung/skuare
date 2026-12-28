package xyz.d1n0.ui.screen.pairing

import androidx.compose.runtime.Composable
import xyz.d1n0.kasio.connection.WatchPeripheral

/**
 * Lets the user pick a watch from a system dialog. Android uses the Companion Device Manager, so
 * the picked watch can wake the app later for background sync.
 *
 * @param onPicked Called with the watch the user picked, not connected yet.
 * @param onNoWatchFound Called when the dialog closed by itself because it found no watch.
 * @return A function that opens the dialog, or null if the platform has none and should search
 *         instead.
 */
@Composable
expect fun rememberWatchPicker(onPicked: (WatchPeripheral) -> Unit, onNoWatchFound: () -> Unit): (() -> Unit)?
