package xyz.d1n0.data.database

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** The [PairedWatchDao] queries on real SQLite, the other tests use [FakePairedWatchDao]. */
class PairedWatchDaoTest {
	@Test
	fun watchesAreListedByPairingTimeAlsoAfterAnUpdate() = withDao {
		upsert(watch("BB", pairedAt = 2))
		upsert(watch("AA", pairedAt = 1))
		upsert(watch("BB", pairedAt = 2).copy(displayName = "Renamed"))

		assertEquals(listOf("AA", "BB"), observeAll().first().map { it.address })
	}

	@Test
	fun aPeripheralIdMatchWinsOverAnAddressMatch() = withDao {
		upsert(watch("AA:BB"))
		assertEquals("AA:BB", findByPeripheralId("aa:bb")?.address)

		upsert(watch("CC:DD", peripheralId = "aa:bb"))
		assertEquals("CC:DD", findByPeripheralId("aa:bb")?.address)
		assertNull(findByPeripheralId("other"))
	}

	@Test
	fun updatingAPeripheralIdTakesItFromTheOtherWatch() = withDao {
		upsert(watch("AA", peripheralId = "id"))
		upsert(watch("BB"))

		// forgotten meanwhile: nothing changes
		updatePeripheralId("CC", "id")
		assertEquals("id", find("AA")?.peripheralId)

		updatePeripheralId("BB", "id")
		assertNull(find("AA")?.peripheralId)
		assertEquals("id", find("BB")?.peripheralId)
	}

	@Test
	fun clearingAPeripheralIdLeavesTheNamedWatch() = withDao {
		upsert(watch("AA", peripheralId = "id"))
		upsert(watch("BB", peripheralId = "id"))
		upsert(watch("CC", peripheralId = "other"))

		clearPeripheralIdOfOtherWatches("BB", "id")

		assertNull(find("AA")?.peripheralId)
		assertEquals("id", find("BB")?.peripheralId)
		assertEquals("other", find("CC")?.peripheralId)
	}

	@Test
	fun onlyACustomWatchGetsItsModelUpdated() = withDao {
		upsert(watch("AA"))
		upsert(watch("BB").copy(customModel = CustomWatchModel()))

		assertEquals(0, updateCustomModel("AA", CHANGED_MODEL))
		assertNull(find("AA")?.customModel)
		assertEquals(1, updateCustomModel("BB", CHANGED_MODEL))
		assertEquals(CHANGED_MODEL, find("BB")?.customModel)
	}

	@Test
	fun aCustomModelIsStoredOnceAndCanBeCleared() = withDao {
		upsert(watch("AA").copy(customModelIntroShown = true))

		assertEquals(1, storeCustomModelIfMissing("AA", CHANGED_MODEL))
		assertEquals(0, storeCustomModelIfMissing("AA", CustomWatchModel()))
		assertEquals(0, storeCustomModelIfMissing("BB", CHANGED_MODEL))
		assertEquals(watch("AA").copy(customModel = CHANGED_MODEL), find("AA"))
		assertNull(find("BB"))

		markCustomModelIntroShown("AA")
		clearCustomModel("AA")
		assertEquals(watch("AA"), find("AA"))
	}

	private fun withDao(test: suspend PairedWatchDao.() -> Unit): TestResult = runTest {
		val database = sqliteTestDatabase()
		try {
			database.pairedWatchDao().test()
		} finally {
			database.close()
		}
	}

	private fun watch(address: String, pairedAt: Long = 1, peripheralId: String? = null) = PairedWatch(
		address = address,
		advertisedName = "CASIO GW-B5600",
		displayName = "CASIO GW-B5600",
		pairedAt = Instant.fromEpochSeconds(pairedAt),
		peripheralId = peripheralId,
	)

	private suspend fun PairedWatchDao.updateCustomModel(address: String, model: CustomWatchModel) = with(model) {
		updateCustomModel(
			address, clockCount, reminderCount, hasFontStyle, hasShortCityNames,
			hasWeekdayLanguage, hasSnoozeAlarm, hasTimeZoneLocation, canAdjustHands,
		)
	}

	private suspend fun PairedWatchDao.storeCustomModelIfMissing(address: String, model: CustomWatchModel) = with(model) {
		storeCustomModelIfMissing(
			address, clockCount, reminderCount, hasFontStyle, hasShortCityNames,
			hasWeekdayLanguage, hasSnoozeAlarm, hasTimeZoneLocation, canAdjustHands,
		)
	}

	private companion object {
		val CHANGED_MODEL = CustomWatchModel().run {
			copy(clockCount = clockCount + 1, reminderCount = reminderCount + 2, hasSnoozeAlarm = !hasSnoozeAlarm, canAdjustHands = !canAdjustHands)
		}
	}
}
