package xyz.d1n0.kasio.constant

import xyz.d1n0.kasio.helper.toLittleEndianByteArray
import xyz.d1n0.kasio.model.Timezone
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class TimezoneDataTest {
	// aliases and short ids, e.g. Asia/Hanoi or EST, are missing from some time zone databases
	@Test
	fun everyTimeZoneIsAKnownIanaId() {
		val ids = WorldTimezoneData.values.map { it.timeZone } + HomeTimezoneData.values.map { it.timeZone }

		assertEquals(emptyList(), ids.distinct().filter { runCatching { TimeZone.of(it) }.isFailure })
	}

	// Offsets in quarter hours of the places that stopped changing their clocks, see the IANA time
	// zone database 2026f. Casio's own table still had their old rules.
	private val homeWithoutClockChanges = mapOf(
		30014 to 0, // Casablanca
		30021 to 0, // El Aaiun
		30073 to -12, // Asuncion
		30102 to -28, // Dawson
		30107 to -24, // Edmonton
		30134 to -24, // Inuvik
		30184 to -20, // Rainy River
		30212 to -28, // Vancouver
		30214 to -28, // Whitehorse
		30215 to -20, // Winnipeg
		30217 to -24, // Yellowknife
		30364 to -20, // Canada/Central
		30367 to -24, // Canada/Mountain
		30369 to -28, // Canada/Pacific
		30371 to -28, // Canada/Yukon
		30520 to 48, // Fiji
	)

	private val worldWithoutClockChanges = mapOf(
		18 to -12, // Asuncion
		53 to -24, // Calgary
		58 to 0, // Casablanca
		96 to -24, // Edmonton
		236 to 0, // Rabat
		270 to 48, // Suva
		290 to -28, // Vancouver
		300 to -20, // Winnipeg
	)

	@Test
	fun placesThatStoppedChangingClocksSendTheirOffsetWithoutDstRules() {
		assertSendsOffsetWithoutDstRules(homeWithoutClockChanges, HomeTimezoneData)
		assertSendsOffsetWithoutDstRules(worldWithoutClockChanges, WorldTimezoneData)
	}

	// Canada only: these stay off on a phone with an older time zone database too
	@Test
	fun dstIsNotExpectedInTheCanadianCitiesThatStoppedChangingClocks() {
		val cities = listOf(30107, 30212, 30215).map(HomeTimezoneData::getValue) +
			listOf(53, 96, 290, 300).map(WorldTimezoneData::getValue)

		cities.forEach {
			assertFalse(it.isExpectedDst(Instant.parse("2027-01-15T00:00:00Z")), "${it.cityName} in January")
			assertFalse(it.isExpectedDst(Instant.parse("2027-07-15T00:00:00Z")), "${it.cityName} in July")
		}
	}

	// identifier, offset, DST difference of one hour, then the rule other places with the same
	// switch dates use: 1 as Chicago, 2 as Athens
	@Test
	fun placesThatChangeClocksSendTheirDstRule() {
		assertContentEquals(byteArrayOf(0xDE.toByte(), 0x75, -24, 4, 1), HomeTimezoneData.getValue(30174).bytes, "Ojinaga")
		assertContentEquals(byteArrayOf(0xA7.toByte(), 0x76, 8, 4, 2), HomeTimezoneData.getValue(30375).bytes, "EET")
	}

	private fun assertSendsOffsetWithoutDstRules(
		quarterHoursById: Map<Int, Int>,
		table: Map<Int, Timezone>,
	) = quarterHoursById.forEach { (id, quarterHours) ->
		val timeZone = table.getValue(id)
		// identifier, offset, DST difference of one hour, no DST rules
		val expected = byteArrayOf(*id.toShort().toLittleEndianByteArray(), quarterHours.toByte(), 4, 0)

		assertContentEquals(expected, timeZone.bytes, "${timeZone.cityName} $id")
	}
}
