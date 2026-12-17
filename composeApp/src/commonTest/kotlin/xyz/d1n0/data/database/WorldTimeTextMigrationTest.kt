package xyz.d1n0.data.database

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldTimeTextMigrationTest {
	private val sql = autoMigrationSql(from = 10, to = 11)

	@Test
	fun version11AddsTheTextsOffWithNothingToRestore() {
		assertEquals(
			listOf(
				"ALTER TABLE `app_settings` ADD COLUMN `worldTimeTextEnabled` INTEGER NOT NULL DEFAULT 0",
				"ALTER TABLE `app_settings` ADD COLUMN `worldTimeTextRestorePending` INTEGER NOT NULL DEFAULT 0",
			),
			sql.filter { "app_settings" in it },
		)
		assertFalse(AppSettings().worldTimeTextEnabled)
		assertFalse(AppSettings().worldTimeTextRestorePending)
	}

	@Test
	fun version11StartsTheSlotsAtTheirDefaults() {
		assertEquals(1, sql.count { "world_time_slot" in it })
		assertEquals(1, sql.count { it.startsWith("CREATE TABLE IF NOT EXISTS `world_time_slot`") })
		assertEquals(WorldTimeTextOption.SUN_TIMES, WorldTimeSlot.default(1).option)
		assertEquals(WorldTimeTextOption.CITY_NAME, WorldTimeSlot.default(2).option)
	}

	@Test
	fun version11StoresTheSunTimesCityAndCanLeaveItOut() {
		val columns = sql.single { "world_time_slot" in it }.substringAfter('(').split(", ")
		assertTrue("`sunTimesCityId` INTEGER" in columns, "was $columns")
		assertNull(WorldTimeSlot.default(1).sunTimesCityId)
	}

	@Test
	fun datesAreStoredAsIsoText() {
		val date = LocalDate(2026, 12, 6)
		assertEquals("2026-12-06", Converters().fromLocalDate(date))
		assertEquals(date, Converters().toLocalDate("2026-12-06"))
		assertNull(Converters().toLocalDate(null))
	}
}
