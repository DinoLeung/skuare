package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.constant.BacklightDuration
import xyz.d1n0.kasio.constant.DateFormat
import xyz.d1n0.kasio.constant.FontStyle
import xyz.d1n0.kasio.constant.WeekdayLanguage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class WatchSettingsTest {
	// GW-BX5600 reply from the official app capture (disaply font_bx.pcapng), font Standard
	private val bxStandard = byteArrayOf(0x13, 0x17, 0, 0, 0, 0, 0, 0, 0x00, 0, 0, 0)

	// Same reply after the official app set the font to Classic
	private val bxClassic = byteArrayOf(0x13, 0x17, 0, 0, 0, 0, 0, 0, 0x20, 0, 0, 0)

	@Test
	fun readsFontStyle() {
		assertEquals(FontStyle.STANDARD, WatchSettings.fromPacket(bxStandard).fontStyle)
		assertEquals(FontStyle.CLASSIC, WatchSettings.fromPacket(bxClassic).fontStyle)
	}

	@Test
	fun writesFontStyleToByteEight() {
		val settings = WatchSettings.fromPacket(bxStandard).copy(fontStyle = FontStyle.CLASSIC)
		assertContentEquals(bxClassic, settings.packet)
	}

	@Test
	fun roundTripKeepsFontStyle() {
		assertContentEquals(bxClassic, WatchSettings.fromPacket(bxClassic).packet)
	}

	// GA-B2100 after going flat, settings_2100.pcapng, see research/casioak-research.md
	private val casioak = "130300000100000000000000".hexToByteArray()

	@Test
	fun readsCasioakFactorySettings() {
		val settings = WatchSettings.fromPacket(casioak)

		assertEquals(BacklightDuration.SHORT, settings.backlightDuration)
		assertEquals(DateFormat.DDMM, settings.dateFormat)
		assertEquals(WeekdayLanguage.EN, settings.weekdayLanguage)
	}

	@Test
	fun unknownValuesFallBackToFactorySettings() {
		val corrupted = casioak.copyOf().also {
			it[2] = 0x02
			it[4] = 0x7F
			it[5] = 0xFF.toByte()
		}
		val settings = WatchSettings.fromPacket(corrupted)

		assertEquals(WatchSettings.fromPacket(casioak), settings)
		assertEquals(BacklightDuration.FALLBACK, settings.backlightDuration)
		assertEquals(DateFormat.FALLBACK, settings.dateFormat)
		assertEquals(WeekdayLanguage.FALLBACK, settings.weekdayLanguage)
	}
}
