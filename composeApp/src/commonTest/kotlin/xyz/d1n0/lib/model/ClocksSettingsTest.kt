package xyz.d1n0.lib.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClocksSettingsTest {
	// pinned holds Hong Kong as a world id (122 = 7A 00), clock 1 holds Adelaide as a home id (30335 = 7F 76)
	private val swappedPacket = "1D000103027A007F76FFFFFFFFFFFF".hexToByteArray()

	// pinned holds Adelaide as a home id, clock 1 holds UTC as a world id
	private val normalPacket = "1D000103027F760000FFFFFFFFFFFF".hexToByteArray()

	// pinned holds 0x1234, which is in neither table
	private val unknownIdPacket = "1D00010302341200 00FFFFFFFFFFFF".replace(" ", "").hexToByteArray()

	@Test
	fun parsesSwappedClocksByIdNotByPosition() {
		val clocks = ClocksSettings().parseClocksPacket(swappedPacket)

		val pinned = assertIs<WorldClock>(clocks.pinnedClock)
		assertEquals("Asia/Hong_Kong", pinned.timeZone.timeZone)
		assertEquals(122, pinned.timeZone.identifier.toInt())

		val first = assertIs<HomeClock>(clocks.clocks[0])
		assertEquals("Australia/Adelaide", first.timeZone.timeZone)
		assertEquals(30335, first.timeZone.identifier.toInt())
	}

	@Test
	fun keepsIdentifierBytesFromTheWatch() {
		val clocks = ClocksSettings().parseClocksPacket(swappedPacket)

		assertContentEquals(swappedPacket.sliceArray(5..6), clocks.pinnedClock?.timeZone?.identifierBytes)
		assertContentEquals(swappedPacket.sliceArray(7..8), clocks.clocks[0]?.timeZone?.identifierBytes)
	}

	@Test
	fun parsesNormalClocks() {
		val clocks = ClocksSettings().parseClocksPacket(normalPacket)

		assertEquals(30335, assertIs<HomeClock>(clocks.pinnedClock).timeZone.identifier.toInt())
		assertEquals(0, assertIs<WorldClock>(clocks.clocks[0]).timeZone.identifier.toInt())
	}

	// captured from a GW-B5600 swapped on the watch: pinned Hong Kong (world), clock 2 Adelaide (home)
	private val watchPackets = listOf(
		"1D000102027A000000FFFFFFFFFFFF",
		"1D020303027F761901FFFFFFFFFFFF",
		"1D040503035F003F00FFFFFFFFFFFF",
	).map { it.hexToByteArray() }

	private fun parseAll(packets: List<ByteArray>) =
		packets.fold(ClocksSettings()) { clocks, packet -> clocks.parseClocksPacket(packet) }

	@Test
	fun pinSwapsWholeClocksWithThePinnedClock() {
		val clocks = parseAll(watchPackets).pin(1)

		val pinned = assertIs<HomeClock>(clocks.pinnedClock)
		assertEquals("Australia/Adelaide", pinned.timeZone.timeZone)
		val swapped = assertIs<WorldClock>(clocks.clocks[1])
		assertEquals("Asia/Hong_Kong", swapped.timeZone.timeZone)

		// DST settings move with their clock: Adelaide keeps 03, Hong Kong keeps 02
		assertEquals(
			listOf(
				"1D000103027F760000FFFFFFFFFFFF",
				"1D020302027A001901FFFFFFFFFFFF",
				"1D040503035F003F00FFFFFFFFFFFF",
			),
			clocks.clocksPackets.map { it.toHexString(HexFormat.UpperCase) },
		)
	}

	@Test
	fun pinningBackRestoresTheOriginalClocks() {
		val clocks = parseAll(watchPackets)

		assertEquals(clocks, clocks.pin(1).pin(1))
	}

	@Test
	fun pinRequiresInitializedClocks() {
		assertFailsWith<IllegalArgumentException> { ClocksSettings().pin(0) }
	}

	// from a GW-BX5600 (logcat 2026-10-18): pinned Adelaide (home), Hong Kong, Tokyo, then the
	// unused slot 3 with time zone ID 0000
	private val threeClockPackets = listOf(
		"1D000107067F767A00FFFFFFFFFFFF",
		"1D0203020019010000FFFFFFFFFFFF",
	).map { it.hexToByteArray() }

	private fun parseThreeClocks() =
		threeClockPackets.fold(ClocksSettings.empty(3)) { clocks, packet -> clocks.parseClocksPacket(packet) }

	@Test
	fun emptyIsSizedByClockCount() {
		assertEquals(6, ClocksSettings.empty(6).clockCount)
		assertEquals(3, ClocksSettings.empty(3).clockCount)
		assertFalse(ClocksSettings.empty(3).isInitialized)
	}

	@Test
	fun parsesThreeClocksAndIgnoresTheUnusedSlot() {
		val clocks = parseThreeClocks()

		assertTrue(clocks.isInitialized)
		assertEquals(2, clocks.clocks.size)
		assertEquals("Australia/Adelaide", assertIs<HomeClock>(clocks.pinnedClock).timeZone.timeZone)
		assertEquals("Asia/Hong_Kong", assertIs<WorldClock>(clocks.clocks[0]).timeZone.timeZone)
		assertEquals("Asia/Tokyo", assertIs<WorldClock>(clocks.clocks[1]).timeZone.timeZone)
	}

	@Test
	fun threeClocksAreNotInitializedByTheFirstPairOnly() {
		assertFalse(ClocksSettings.empty(3).parseClocksPacket(threeClockPackets[0]).isInitialized)
	}

	@Test
	fun writesThreeClocksLikeTheOfficialApp() {
		// the official app's write in world_clock_write_bx: the 0x04 flag bit kept on clocks 0
		// and 1 (07 / 06), Tokyo with DST 02, then the unused slot as DST 00 and ID FF FF
		assertEquals(
			listOf(
				"1D000107067F767A00FFFFFFFFFFFF",
				"1D020302001901FFFFFFFFFFFFFFFF",
			),
			parseThreeClocks().clocksPackets.map { it.toHexString(HexFormat.UpperCase) },
		)
	}

	@Test
	fun writesTimeZoneConfigsLikeTheOfficialApp() {
		assertEquals(
			listOf("1E007F76260404", "1E017A00200400", "1E021901240400"),
			parseThreeClocks().timeZoneConfigPackets.map { it.toHexString(HexFormat.UpperCase) },
		)
	}

	private fun nameRecord(position: String, name: String) =
		("1F$position" + name.encodeToByteArray().toHexString(HexFormat.UpperCase) + "00".repeat(18)).take(40)

	@Test
	fun writesCityNamesAndShortNamesLikeTheOfficialApp() {
		val clocks = parseThreeClocks()

		assertEquals(
			listOf(nameRecord("00", "ADELAIDE"), nameRecord("01", "HONG KONG"), nameRecord("02", "TOKYO")),
			clocks.timeZoneNamePackets.map { it.toHexString(HexFormat.UpperCase) },
		)
		assertEquals(
			listOf(nameRecord("06", "ADL"), nameRecord("07", "HKG"), nameRecord("08", "TYO")),
			clocks.timeZoneShortNamePackets.map { it.toHexString(HexFormat.UpperCase) },
		)
	}

	@Test
	fun displayNameOverrideReplacesOnlyThatSlotsCityName() {
		val clocks = parseThreeClocks().withNameOverride(position = 2, ClockNameOverride("16D"))

		assertEquals(
			listOf(nameRecord("00", "ADELAIDE"), nameRecord("01", "HONG KONG"), nameRecord("02", "16D")),
			clocks.timeZoneNamePackets.map { it.toHexString(HexFormat.UpperCase) },
		)
		assertEquals(
			listOf(nameRecord("06", "ADL"), nameRecord("07", "HKG"), nameRecord("08", "TYO")),
			clocks.timeZoneShortNamePackets.map { it.toHexString(HexFormat.UpperCase) },
		)
		assertEquals(parseThreeClocks().clocksPackets.map { it.toList() }, clocks.clocksPackets.map { it.toList() })
		assertEquals(parseThreeClocks().timeZoneConfigPackets.map { it.toList() }, clocks.timeZoneConfigPackets.map { it.toList() })
	}

	@Test
	fun shortNameOverrideReplacesOnlyThatSlotsCode() {
		val clocks = parseThreeClocks().withNameOverride(position = 2, ClockNameOverride("16D", "16D"))

		assertEquals(
			listOf(nameRecord("06", "ADL"), nameRecord("07", "HKG"), nameRecord("08", "16D")),
			clocks.timeZoneShortNamePackets.map { it.toHexString(HexFormat.UpperCase) },
		)
	}

	@Test
	fun displayNameOverrideIsCutToTheCityNameSize() {
		val clocks = parseThreeClocks().withNameOverride(position = 1, ClockNameOverride("A".repeat(30)))

		assertContentEquals(ByteArray(18) { 'A'.code.toByte() }, clocks.timeZoneNamePackets[1].copyOfRange(2, 20))
	}

	@Test
	fun displayNameOverrideOnlyOnWorldTimeSlots() {
		val clocks = parseThreeClocks()

		assertFailsWith<IllegalArgumentException> { clocks.withNameOverride(position = 0, ClockNameOverride("16D")) }
		assertFailsWith<IllegalArgumentException> { clocks.withNameOverride(position = 3, ClockNameOverride("16D")) }
		assertFailsWith<IllegalArgumentException> { ClocksSettings.empty(3).withNameOverride(position = 1, ClockNameOverride("16D")) }
	}

	@Test
	fun writesCoordinatesAndRadioIdsLikeTheOfficialApp() {
		val packets = parseThreeClocks().coordinatesRadioIdPackets.map { it.toHexString(HexFormat.UpperCase) }

		// Tokyo, the city changed in world_clock_write_bx, is the same as the official app's write
		assertEquals("2402014041D841355475A3406176227D028A1E02", packets[2])
		// The other two differ from the official app, which wrote
		// 240001C04170DDF6C0BC1D4061561BA908A26600 and 240101403647C84B5DCC64405C8AD71F36262D05:
		// home cities get the coordinates of the world city with the same name (the app has other
		// ones for home Adelaide), and the radio ID comes from the UTC offset (03 for Hong Kong,
		// the app wrote 05). Same on the classic route.
		assertEquals("240001C04176DD052934AD40615332DF505D1000", packets[0])
		assertEquals("240101403647C84B5DCC64405C8AD71F36262D03", packets[1])
	}

	@Test
	fun pickedCityGetsAutoDstAndKeepsUnknownBits() {
		// Chatham Islands as read from position 0 with DST on and the 0x04 bit, then Tokyo picked,
		// which has no DST: the official app wrote Tokyo as 02, plus the position's 0x04 bit
		val tokyo = WorldClock.fromTimeZoneId(281, DstSettings(enable = false, auto = false)).timeZone
		val dstSettings = DstSettings.fromByte(0x05).autoFor(tokyo)

		assertEquals(DstSettings(enable = false, auto = true, unknownBits = 0x04), dstSettings)
		assertEquals(0x06, dstSettings.byte.toInt())
	}

	@Test
	fun unknownDstBitsStayInTheirPosition() {
		// Tokyo (02) pinned: it takes the 0x04 bit of position 0, Adelaide moves to position 2 without it
		val clocks = parseThreeClocks().pin(1)

		assertEquals(0x06, clocks.pinnedClock?.dstSettings?.byte?.toInt())
		assertEquals("Asia/Tokyo", clocks.pinnedClock?.timeZone?.timeZone)
		assertEquals(0x03, clocks.clocks[1]?.dstSettings?.byte?.toInt())
		assertEquals("Australia/Adelaide", clocks.clocks[1]?.timeZone?.timeZone)
	}

	@Test
	fun sixClocksStillNeedAllThreePairs() {
		assertFalse(parseAll(watchPackets.take(2)).isInitialized)
		assertTrue(parseAll(watchPackets).isInitialized)
		assertEquals(3, parseAll(watchPackets).clocksPackets.size)
	}

	@Test
	fun rejectsPositionsPastTheLastSlot() {
		assertFailsWith<IllegalArgumentException> {
			ClocksSettings().parseClocksPacket("1D060703027F760000FFFFFFFFFFFF".hexToByteArray())
		}
	}

	@Test
	fun pinnedIdInNeitherTableFallsBackToThePhonesTimeZone() {
		val clocks = ClocksSettings().parseClocksPacket(unknownIdPacket, fallbackTimeZone = "Asia/Hong_Kong")

		val pinned = assertIs<HomeClock>(clocks.pinnedClock)
		assertEquals("Asia/Hong_Kong", pinned.timeZone.timeZone)
		assertEquals(30261, pinned.timeZone.identifier.toInt())
		assertTrue(pinned.dstSettings.auto)
		// clock 1 was valid and is read as it was
		assertEquals(0, assertIs<WorldClock>(clocks.clocks[0]).timeZone.identifier.toInt())
	}

	@Test
	fun pinnedIdInNeitherTableFallsBackToUtcForAnUnknownPhoneTimeZone() {
		val clocks = ClocksSettings().parseClocksPacket(unknownIdPacket, fallbackTimeZone = "Nowhere/Unknown")

		val pinned = assertIs<HomeClock>(clocks.pinnedClock)
		assertEquals("Etc/UTC", pinned.timeZone.timeZone)
		assertEquals(30412, pinned.timeZone.identifier.toInt())
	}

	// world_time_nyc_2100.pcapng: GA-B2100 home clock Adelaide, world clock 1 New York (0x00CA)
	private val casioakPacket = "1D000103027F76CA00FFFFFFFFFFFF".hexToByteArray()

	@Test
	fun otherIdInNeitherTableFallsBackToUtc() {
		// world clock 1 corrupted to 0xFFFF
		val corrupted = casioakPacket.copyOf().also {
			it[7] = 0xFF.toByte()
			it[8] = 0xFF.toByte()
		}
		val clocks = ClocksSettings.empty(2).parseClocksPacket(corrupted, fallbackTimeZone = "Asia/Hong_Kong")

		assertEquals(30335, assertIs<HomeClock>(clocks.pinnedClock).timeZone.identifier.toInt())
		val world = assertIs<WorldClock>(clocks.clocks[0])
		assertEquals("Etc/UTC", world.timeZone.timeZone)
		assertEquals(0, world.timeZone.identifier.toInt())
		assertTrue(world.dstSettings.auto)
		assertTrue(clocks.isInitialized)
	}

	private val home = HomeClock.fromTimeZoneId(timeZoneId = 30335, dstSettings = DstSettings(enable = false, auto = true))
	private fun world(id: Int) = WorldClock.fromTimeZoneId(timeZoneId = id.toShort(),dstSettings = DstSettings(enable = false, auto = true))

	@Test
	fun resizingToFewerClocksKeepsTheFirstOnes() {
		val clocks = ClocksSettings(pinnedClock = home, clocks = listOf(world(122), world(281), world(310)))

		val resized = clocks.resizedTo(3)

		assertEquals(ClocksSettings(pinnedClock = home, clocks = listOf(world(122), world(281))), resized)
		assertTrue(resized.isInitialized)
	}

	@Test
	fun resizingToMoreClocksAddsUninitializedOnes() {
		val clocks = ClocksSettings(pinnedClock = home, clocks = listOf(world(122)))

		val resized = clocks.resizedTo(4)

		assertEquals(listOf(world(122), null, null), resized.clocks)
		assertEquals(home, resized.pinnedClock)
		assertFalse(resized.isInitialized)
	}

	@Test
	fun resizingEmptiesClocksWhenTheHomeClockWouldBeDropped() {
		val clocks = ClocksSettings(pinnedClock = world(122), clocks = listOf(world(281), home))

		assertEquals(ClocksSettings.empty(2), clocks.resizedTo(2))
	}
}
