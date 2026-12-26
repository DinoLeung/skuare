package xyz.d1n0.ui.screen.pairing

import androidx.compose.runtime.Composable
import xyz.d1n0.kasio.connection.WatchPeripheral

@Composable
actual fun rememberWatchPicker(onPicked: (WatchPeripheral) -> Unit, onNoWatchFound: () -> Unit): (() -> Unit)? = null
