package xyz.d1n0.lib.connection

import android.bluetooth.BluetoothDevice
import com.juul.kable.Peripheral

/**
 * The watch to connect to for [bluetoothDevice], e.g. one the Companion Device Manager gave, or
 * one from [watchBluetoothDevice].
 */
fun WatchPeripheral(bluetoothDevice: BluetoothDevice): WatchPeripheral =
	WatchPeripheral(Peripheral(bluetoothDevice) { logging { useKasioLog() } })
