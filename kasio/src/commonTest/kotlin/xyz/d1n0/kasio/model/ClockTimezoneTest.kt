package xyz.d1n0.kasio.model

import kotlinx.datetime.LocalDateTime
import xyz.d1n0.kasio.constant.HomeTimezoneData
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.constant.WorldTimezoneData
import xyz.d1n0.kasio.helper.toByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class ClockTimezoneTest {
	private val utc = WorldTimezoneData.getValue(0)
	private val adelaideHome = HomeTimezoneData.getValue(30335)
	private val hongKong = WorldTimezoneData.getValue(122)

	@Test
	fun timezoneBuildsProtocolFields() {
		assertContentEquals(byteArrayOf(0, 0), utc.identifierBytes)
		assertContentEquals(byteArrayOf(0, 0, 0, 0, 0), utc.bytes)
		assertEquals(18, utc.cityNameBytes.size)
		assertContentEquals(ByteArray(18), utc.cityCodeBytes)
	}

	@Test
	fun timezoneScalesQuarterHourOffsets() {
		val timezone = WorldTimezone(
			timeZone = "America/St_Johns",
			country = "Canada",
			city = "St. John's",
			longitude = -52.7126,
			latitude = 47.5615,
			cityName = "ST. JOHN'S",
			cityCode = "YYT",
			identifier = 42,
			offset = -3.5,
			dstDiff = 1.0,
			dstRules = 7,
		)

		assertEquals((-14).toByte(), timezone.offsetByte)
		assertEquals(4.toByte(), timezone.dstOffsetByte)
		assertContentEquals(byteArrayOf(42, 0, -14, 4, 7), timezone.bytes)
		assertContentEquals(
			byteArrayOf(*timezone.latitude.toByteArray(), *timezone.longitude.toByteArray()),
			timezone.coordinatesBytes,
		)
	}

	@Test
	fun reportsIanaOffsetAndDstAtFixedInstants() {
		val summer = Instant.parse("2026-01-15T00:00:00Z")
		val winter = Instant.parse("2026-07-15T00:00:00Z")

		assertEquals(630, adelaideHome.currentOffsetMinutes(summer))
		assertTrue(adelaideHome.isExpectedDst(summer))
		assertEquals(570, adelaideHome.currentOffsetMinutes(winter))
		assertFalse(adelaideHome.isExpectedDst(winter))
	}

	@Test
	fun dstIsOffWhereTheTableOffsetDoesNotMatchTheIanaRules() {
		val january = Instant.parse("2026-01-15T00:00:00Z")
		val july = Instant.parse("2026-07-15T00:00:00Z")

		listOf("Africa/Juba", "Asia/Kashgar", "Asia/Urumqi", "Antarctica/Vostok", "Pacific/Samoa").forEach {
			assertFalse(homeTimezone(it).isExpectedDst(january), "$it in January")
			assertFalse(homeTimezone(it).isExpectedDst(july), "$it in July")
		}
	}

	@Test
	fun dstIsOnOnlyWhileTheTableOffsetPlusDstMatchesTheIanaRules() {
		val january = Instant.parse("2026-01-15T00:00:00Z")
		val july = Instant.parse("2026-07-15T00:00:00Z")

		// -1 in the table, -2 in winter and -1 in summer
		val scoresbysund = homeTimezone("America/Scoresbysund")
		assertFalse(scoresbysund.isExpectedDst(january))
		assertFalse(scoresbysund.isExpectedDst(july))

		// +11 in the table, +11 in summer and +10 in winter
		val macquarie = homeTimezone("Antarctica/Macquarie")
		assertFalse(macquarie.isExpectedDst(january))
		assertFalse(macquarie.isExpectedDst(july))

		// The DST difference is 30 minutes
		val lordHowe = homeTimezone("Australia/Lord_Howe")
		assertTrue(lordHowe.isExpectedDst(january))
		assertFalse(lordHowe.isExpectedDst(july))
	}

	private fun homeTimezone(timeZone: String) =
		HomeTimezoneData.values.first { it.timeZone == timeZone }

	@Test
	fun homeTimezoneUsesEquivalentWorldCoordinates() {
		val worldAdelaide = WorldTimezoneData.values.first { it.cityName == adelaideHome.cityName }

		assertContentEquals(worldAdelaide.coordinatesBytes, adelaideHome.coordinatesBytes)
	}

	@Test
	fun clockFactorySelectsTableFromIdentifier() {
		val dst = DstSettings(enable = false, auto = true)

		assertIs<WorldClock>(Clock.fromTimeZoneId(hongKong.identifier, dst))
		assertIs<HomeClock>(Clock.fromTimeZoneId(adelaideHome.identifier, dst))
		assertFailsWith<IllegalArgumentException> { Clock.fromTimeZoneId(12345, dst) }
	}

	@Test
	fun replacingUnknownDstBitsKeepsClockTypeAndTimezone() {
		val original = WorldClock(hongKong, DstSettings(enable = true, auto = false, unknownBits = 0x04))
		val changed = assertIs<WorldClock>(original.withUnknownDstBits(0x20))

		assertEquals(hongKong, changed.timeZone)
		assertTrue(changed.dstSettings.enable)
		assertFalse(changed.dstSettings.auto)
		assertEquals(0x20, changed.dstSettings.unknownBits)
	}

	@Test
	fun currentTimePacketHasProtocolEnvelope() {
		val clock = WorldClock(utc, DstSettings(enable = false, auto = false))
		val packet = clock.getCurrentDateTimePacket()

		assertEquals(11, packet.size)
		assertEquals(OpCode.CURRENT_TIME.byte, packet.first())
		assertEquals(0x01, packet.last().toInt())
	}

	// Adelaide is in DST (+10:30) in January, standard time is +9:30
	private val adelaideSummer = Instant.parse("2026-01-15T00:00:00Z")

	@Test
	fun autoDstTimeFollowsIanaRules() {
		val clock = HomeClock(adelaideHome, DstSettings(enable = false, auto = true))

		assertEquals(LocalDateTime(2026, 1, 15, 10, 30), clock.getCurrentDateTime(now = adelaideSummer))
	}

	@Test
	fun manualDstTimeFollowsTheClocksOffset() {
		val off = HomeClock(adelaideHome, DstSettings(enable = false, auto = false))
		val tokyoOn = WorldClock(WorldTimezoneData.getValue(281), DstSettings(enable = true, auto = false))

		assertEquals(LocalDateTime(2026, 1, 15, 9, 30), off.getCurrentDateTime(now = adelaideSummer))
		assertEquals(LocalDateTime(2026, 1, 15, 10, 0), tokyoOn.getCurrentDateTime(now = adelaideSummer))
	}

	@Test
	fun offsetStringFollowsTheDstSettings() {
		assertEquals("+10:30", HomeClock(adelaideHome, DstSettings(enable = false, auto = true)).offsetString(adelaideSummer))
		assertEquals("+9:30", HomeClock(adelaideHome, DstSettings(enable = false, auto = false)).offsetString(adelaideSummer))
		assertEquals("+10:00", WorldClock(WorldTimezoneData.getValue(281), DstSettings(enable = true, auto = false)).offsetString(adelaideSummer))
	}
}
