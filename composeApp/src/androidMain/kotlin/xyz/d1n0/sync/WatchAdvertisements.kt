package xyz.d1n0.sync

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import xyz.d1n0.lib.constant.BleUuid
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.toJavaUuid

class WatchAdvertisements(private val context: Context) {
	@OptIn(ExperimentalUuidApi::class)
	@SuppressLint("MissingPermission")
	fun addresses(): Flow<String> = callbackFlow {
		val bluetoothStateReceiver = object : BroadcastReceiver() {
			override fun onReceive(context: Context, intent: Intent) {
				val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
				if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) close()
			}
		}
		val scanCallback = object : ScanCallback() {
			override fun onScanResult(callbackType: Int, result: ScanResult) {
				trySend(result.device.address)
			}

			override fun onScanFailed(errorCode: Int) {
				close(IllegalStateException("Scan failed with error $errorCode"))
			}
		}
		context.registerReceiver(
			bluetoothStateReceiver,
			IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
			Context.RECEIVER_NOT_EXPORTED,
		)
		val scanner = context.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
			?.takeIf { context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED }
		runCatching {
			scanner?.startScan(
				listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUuid.CASIO_SERVICE_UUID.toJavaUuid())).build()),
				ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
				scanCallback,
			)
		}.onFailure { close(it) }
		awaitClose {
			context.unregisterReceiver(bluetoothStateReceiver)
			runCatching { scanner?.stopScan(scanCallback) }
		}
	}
}
