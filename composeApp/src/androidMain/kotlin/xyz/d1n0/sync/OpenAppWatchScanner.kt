package xyz.d1n0.sync

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import xyz.d1n0.Log
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.constant.BleUuid
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.toJavaUuid

class OpenAppWatchScanner(
	private val context: Context,
	private val connectionManager: WatchConnectionManager,
	private val pairedWatchRepository: PairedWatchRepository,
) {
	private val log = Log
	private val returning = ReturningWatches()

	suspend fun run() {
		combine(
			connectionManager.watches,
			connectionManager.connecting,
			pairedWatchRepository.observeAll(),
		) { watches, connecting, paired ->
			(watches.keys + connecting) to paired.associate { it.address.uppercase() to it.advertisedName }
		}.distinctUntilChanged().collectLatest { (busy, paired) ->
			(busy + lastBusy).forEach { returning.connected(it.uppercase()) }
			lastBusy = busy
			if (busy.isNotEmpty() || paired.isEmpty()) return@collectLatest
			advertisingAddresses().collect { address ->
				if (address in paired && returning.advertised(address)) {
					log.d { "Watch is back: $address" }
					WatchSyncService.start(context, address, paired[address])
				}
			}
		}
	}

	private var lastBusy = emptySet<String>()

	@OptIn(ExperimentalUuidApi::class)
	@SuppressLint("MissingPermission") // checked first
	private fun advertisingAddresses(): Flow<String> = callbackFlow {
		val scanner = context.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
			?.takeIf { context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED }
		val callback = object : ScanCallback() {
			override fun onScanResult(callbackType: Int, result: ScanResult) {
				trySend(result.device.address.uppercase())
			}

			override fun onScanFailed(errorCode: Int) {
				log.w { "Looking for paired watches failed: $errorCode" }
			}
		}
		scanner?.startScan(
			listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUuid.CASIO_SERVICE_UUID.toJavaUuid())).build()),
			ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
			callback,
		)
		awaitClose {
			runCatching { scanner?.stopScan(callback) }
		}
	}
}
