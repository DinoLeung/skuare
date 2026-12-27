package xyz.d1n0

import androidx.compose.ui.window.ComposeUIViewController
import xyz.d1n0.donation.StoreKitBridge
import xyz.d1n0.donation.storeKitBridge

fun MainViewController(storeKit: StoreKitBridge) = run {
	storeKitBridge = storeKit
	ComposeUIViewController(configure = { initKoin() }) { App() }
}
