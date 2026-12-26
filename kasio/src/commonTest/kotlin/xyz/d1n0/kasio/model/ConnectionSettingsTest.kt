package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.constant.AutoSyncDelay
import xyz.d1n0.kasio.constant.ConnectionTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionSettingsTest {
	private val enabledPacket = "110F0F0F0600500004000100002003".hexToByteArray()

	@Test
	fun parsesEnabledSettings() {
		val settings = ConnectionSettings.fromPacket(enabledPacket)

		assertTrue(settings.autoSyncEnable)
		assertEquals(AutoSyncDelay(32), settings.autoSyncDelay)
		assertEquals(ConnectionTimeout.MINUTES_3, settings.connectionTimeout)
	}

	@Test
	fun roundTripsCapturedPacket() {
		assertContentEquals(enabledPacket, ConnectionSettings.fromPacket(enabledPacket).packet)
	}

	@Test
	fun writesDisabledSettings() {
		val settings = ConnectionSettings(
			autoSyncEnable = false,
			autoSyncDelay = AutoSyncDelay(59),
			connectionTimeout = ConnectionTimeout.MINUTES_10,
		)
		val packet = settings.packet

		assertEquals(0x80.toByte(), packet[12])
		assertEquals(59.toByte(), packet[13])
		assertEquals(10.toByte(), packet[14])
		assertFalse(ConnectionSettings.fromPacket(packet).autoSyncEnable)
	}

	@Test
	fun validatesDelayRange() {
		assertEquals(0.toByte(), AutoSyncDelay(0).byte)
		assertEquals(59.toByte(), AutoSyncDelay.fromByte(59).byte)
		assertFailsWith<IllegalArgumentException> { AutoSyncDelay(-1) }
		assertFailsWith<IllegalArgumentException> { AutoSyncDelay(60) }
	}

	@Test
	fun rejectsMalformedPackets() {
		assertFailsWith<IllegalArgumentException> {
			ConnectionSettings.fromPacket(enabledPacket.copyOf().also { it[0] = 0 })
		}
		assertFailsWith<IllegalArgumentException> {
			ConnectionSettings.fromPacket(enabledPacket.copyOf(14))
		}
	}

	// GA-B2100 after going flat, settings_2100.pcapng, see research/casioak-research.md
	private val casioakPacket = "110F0F0F0600000000000100002603".hexToByteArray()

	@Test
	fun delayOutOfRangeFallsBack() {
		listOf(60, 0x80, 0xFF).forEach { delay ->
			val settings = ConnectionSettings.fromPacket(casioakPacket.copyOf().also { it[13] = delay.toByte() })

			assertEquals(AutoSyncDelay.FALLBACK, settings.autoSyncDelay)
			assertEquals(ConnectionTimeout.MINUTES_3, settings.connectionTimeout)
			assertTrue(settings.autoSyncEnable)
		}
	}

	@Test
	fun unknownTimeoutFallsBackToThreeMinutes() {
		val settings = ConnectionSettings.fromPacket(casioakPacket.copyOf().also { it[14] = 4 })

		assertEquals(ConnectionTimeout.MINUTES_3, settings.connectionTimeout)
		assertEquals(AutoSyncDelay(38), settings.autoSyncDelay)
	}
}
