package xyz.d1n0.kasio.connection

import com.juul.kable.Peripheral
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The watch to connect to for the peripheral identifier iOS gave it, e.g. a stored
 * [WatchPeripheral.id] or an accessory's Bluetooth identifier.
 *
 * @throws NoSuchElementException if iOS doesn't know a peripheral with [identifier].
 */
@OptIn(ExperimentalUuidApi::class)
fun WatchPeripheral(identifier: Uuid): WatchPeripheral =
	WatchPeripheral(Peripheral(identifier) { logging { useKasioLog() } })
