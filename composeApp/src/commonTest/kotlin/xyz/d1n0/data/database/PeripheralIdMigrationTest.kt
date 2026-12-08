package xyz.d1n0.data.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** Room's generated 9 to 10 auto migration, see [autoMigrationSql]. */
class PeripheralIdMigrationTest {
	@Test
	fun version10AddsAnEmptyPeripheralIdFilledInOnTheNextConnect() {
		assertEquals(
			listOf("ALTER TABLE `paired_watch` ADD COLUMN `peripheralId` TEXT DEFAULT NULL"),
			autoMigrationSql(from = 9, to = 10),
		)
		// a watch upgraded from version 9 and one stored without a peripheral id must read the same
		assertNull(
			PairedWatch(
				address = "ED:A1:AF:D5:A2:40",
				advertisedName = "CASIO GW-B5600",
				displayName = "CASIO GW-B5600",
				pairedAt = Instant.parse("2026-11-20T08:00:00Z"),
			).peripheralId
		)
	}
}
