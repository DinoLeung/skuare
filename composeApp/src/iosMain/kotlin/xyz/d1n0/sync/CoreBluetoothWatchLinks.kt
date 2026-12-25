package xyz.d1n0.sync

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCentralManagerOptionRestoreIdentifierKey
import platform.CoreBluetooth.CBCentralManagerOptionShowPowerAlertKey
import platform.CoreBluetooth.CBCentralManagerRestoredStatePeripheralsKey
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralStateConnected
import platform.CoreBluetooth.CBPeripheralStateDisconnected
import platform.Foundation.NSError
import platform.Foundation.NSUUID
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import xyz.d1n0.Log
import kotlin.time.Duration.Companion.seconds

/**
 * The connects that wake the app, on a CBCentralManager of our own next to Kable's, see "Background
 * time adjustment" in research/ios-app-plan.md. iOS keeps them while the app is suspended, and
 * relaunches it for them after it ended the app, by the restore identifier.
 *
 * Only compiled so far, never run on an iPhone. Everything runs on the main thread, the manager
 * reports its events there.
 */
@OptIn(ExperimentalForeignApi::class)
internal class CoreBluetoothWatchLinks(private val log: Log) : WatchLinks {
	private companion object {
		// iOS finds the kept connects by it, so it has to stay the same between versions
		const val RESTORE_IDENTIFIER = "skuare-watch-links"

		/** How long a dropped connection may take to be reported. */
		val RELEASE_TIMEOUT = 2.seconds
	}

	private enum class Link { WAITING, CONNECTED }

	private val delegate = Delegate()
	private var central: CBCentralManager? = null
	private val isPoweredOn = MutableStateFlow(false)
	private val links = MutableStateFlow<Map<String, Link>>(emptyMap())

	/** CoreBluetooth drops the connect of a peripheral that nothing refers to. */
	private val peripherals = mutableMapOf<String, CBPeripheral>()

	/** Ids of the watches iOS handed over from the last launch. */
	private val restoredIds = mutableSetOf<String>()

	/**
	 * Creates the manager, once per launch, which also takes over what iOS kept from the last one.
	 * AccessorySetupKit needs its session active and a watch picked before that.
	 */
	suspend fun open() = withContext(Dispatchers.Main) { openCentral() }

	private fun openCentral(): CBCentralManager = central ?: CBCentralManager(
		delegate = delegate,
		queue = dispatch_get_main_queue(),
		options = mapOf(
			CBCentralManagerOptionRestoreIdentifierKey to RESTORE_IDENTIFIER,
			CBCentralManagerOptionShowPowerAlertKey to false,
		),
	).also { central = it }

	override suspend fun arm(id: String) = withContext(Dispatchers.Main) {
		val central = openCentral()
		// connects asked for before are ignored, and Bluetooth going off ends them
		isPoweredOn.first { it }
		if (id in links.value) return@withContext
		val peripheral = checkNotNull(
			central.retrievePeripheralsWithIdentifiers(listOf(NSUUID(uUIDString = id))).firstOrNull() as? CBPeripheral
		) { "iOS doesn't know watch $id" }
		peripherals[id] = peripheral
		if (peripheral.state == CBPeripheralStateConnected) {
			// iOS relaunched the app with the watch connected
			links.update { it + (id to Link.CONNECTED) }
		} else {
			links.update { it + (id to Link.WAITING) }
			central.connectPeripheral(peripheral, options = null)
			log.d { "Waiting for watch $id" }
		}
	}

	override suspend fun awaitConnected(id: String): Boolean =
		links.first { it[id] != Link.WAITING }[id] == Link.CONNECTED

	override suspend fun release(id: String) = withContext(Dispatchers.Main) {
		val peripheral = peripherals[id] ?: return@withContext
		// not only if connected: a connect iOS kept from the last launch is still waiting, and not in links
		if (id !in links.value && peripheral.state == CBPeripheralStateDisconnected) return@withContext
		central?.cancelPeripheralConnection(peripheral)
		// iOS may not report the end of a connect that was still waiting
		if (links.value[id] == Link.CONNECTED) {
			withTimeoutOrNull(RELEASE_TIMEOUT) { links.first { id !in it } }
				?: log.w { "The end of the connection to watch $id wasn't reported" }
		}
		links.update { it - id }
	}

	/**
	 * Releases what iOS kept from the last launch for watches other than [ids], e.g. one forgotten
	 * since. Waits for Bluetooth to be on, iOS has handed over everything by then.
	 */
	suspend fun releaseOthers(ids: Set<String>) = withContext(Dispatchers.Main) {
		isPoweredOn.first { it }
		(restoredIds - ids).forEach { release(it) }
	}

	private inner class Delegate : NSObject(), CBCentralManagerDelegateProtocol {
		override fun centralManager(central: CBCentralManager, willRestoreState: Map<Any?, *>) {
			val restored = (willRestoreState[CBCentralManagerRestoredStatePeripheralsKey] as? List<*>)
				.orEmpty().filterIsInstance<CBPeripheral>()
			log.d { "iOS restored ${restored.size} watches" }
			restored.forEach {
				peripherals[it.watchId] = it
				restoredIds += it.watchId
			}
		}

		override fun centralManagerDidUpdateState(central: CBCentralManager) {
			val on = central.state == CBManagerStatePoweredOn
			// iOS reports no disconnects then
			if (!on) links.value = emptyMap()
			isPoweredOn.value = on
		}

		override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
			val id = didConnectPeripheral.watchId
			log.d { "Watch $id connected" }
			peripherals[id] = didConnectPeripheral
			links.update { it + (id to Link.CONNECTED) }
		}

		@ObjCSignatureOverride
		override fun centralManager(
			central: CBCentralManager,
			didFailToConnectPeripheral: CBPeripheral,
			error: NSError?,
		) {
			log.w { "Watch ${didFailToConnectPeripheral.watchId} failed to connect: ${error?.localizedDescription}" }
			links.update { it - didFailToConnectPeripheral.watchId }
		}

		@ObjCSignatureOverride
		override fun centralManager(
			central: CBCentralManager,
			didDisconnectPeripheral: CBPeripheral,
			error: NSError?,
		) {
			links.update { it - didDisconnectPeripheral.watchId }
		}
	}
}

/** Lowercase, as Kable's identifiers and so `Watch.id` are. */
private val CBPeripheral.watchId: String get() = identifier.UUIDString.lowercase()
