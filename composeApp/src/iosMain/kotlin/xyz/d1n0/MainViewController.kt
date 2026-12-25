package xyz.d1n0

import androidx.compose.ui.window.ComposeUIViewController
import kotlin.experimental.ExperimentalNativeApi

@OptIn(ExperimentalNativeApi::class)
fun MainViewController() = ComposeUIViewController(configure = {
	if (Platform.isDebugBinary) Log.logEverything()
	initKoin()
}) { App() }
