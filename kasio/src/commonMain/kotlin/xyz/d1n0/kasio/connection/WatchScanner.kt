package xyz.d1n0.kasio.connection

import com.juul.kable.Advertisement
import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Scanner
import com.juul.kable.logs.Logging
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import xyz.d1n0.kasio.constant.BleUuid

/**
 * Finds watches that advertise the Casio service. Nothing is created in Kable until the first
 * scanner, so a platform can configure Bluetooth first.
 */
class WatchScanner internal constructor() {
	private val scanner = Scanner {
		logging { useKasioLog(Logging.Level.Events) }
		filters {
			match {
				services = listOf(BleUuid.CASIO_SERVICE_UUID)
			}
		}
	}

	/** The advertisements of watches nearby, while collected. */
	val advertisements: Flow<WatchAdvertisement> = scanner.advertisements.map(::WatchAdvertisement)
}

/**
 * A watch found by [WatchScanner].
 */
class WatchAdvertisement internal constructor(private val advertisement: Advertisement) {
	/** How the platform identifies the watch, the same as [WatchPeripheral.id] of its [peripheral]. */
	@OptIn(ExperimentalKableApi::class)
	@Suppress("REDUNDANT_CALL_OF_CONVERSION_METHOD") // Android Identifier is a String; other targets are not.
	val id: String get() = advertisement.identifier.toString()

	/** Name the watch advertises, e.g. CASIO GMW-B5000, null if the advertisement has none. */
	val name: String? get() = advertisement.name

	/** Signal strength in dBm. */
	val rssi: Int get() = advertisement.rssi

	/** The watch to connect to, see [WatchPeripheral]. Each call makes a new one. */
	fun peripheral(): WatchPeripheral = kasioPeripheral(advertisement)
}
