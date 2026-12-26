package xyz.d1n0.kasio.connection

import com.juul.kable.Advertisement
import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Peripheral

/**
 * A watch to connect to, not connected yet: from a scan, see [WatchAdvertisement.peripheral], or
 * from the platform, e.g. a `BluetoothDevice` on Android or a peripheral identifier on iOS. Give it
 * to [xyz.d1n0.kasio.model.Watch] to talk to the watch, or [close] it if it isn't used.
 */
class WatchPeripheral internal constructor(internal val peripheral: Peripheral) {

	/**
	 * How the platform identifies the watch, known before connecting: the BLE address on Android,
	 * a UUID iOS assigns per phone, see [xyz.d1n0.kasio.model.Watch.id].
	 */
	@OptIn(ExperimentalKableApi::class)
	@Suppress("REDUNDANT_CALL_OF_CONVERSION_METHOD") // Android Identifier is a String; other targets are not.
	val id: String = peripheral.identifier.toString()

	/**
	 * The name the platform knows for the watch, e.g. CASIO GMW-B5000, null if unknown, e.g. for a
	 * watch made from an address the phone hasn't seen yet.
	 */
	@OptIn(ExperimentalKableApi::class)
	val name: String? get() = peripheral.name

	/** Closes the peripheral. Use it when it won't be given to a watch, or after the watch is done. */
	fun close() {
		peripheral.close()
	}
}

/**
 * Makes a Kable [Peripheral] for kasio, with Kable's logs sent to kasio's logger.
 */
internal fun kasioPeripheral(advertisement: Advertisement): WatchPeripheral =
	WatchPeripheral(Peripheral(advertisement) { logging { useKasioLog() } })
