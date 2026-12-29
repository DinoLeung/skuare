package xyz.d1n0.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PairedWatchRepositoryTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val IOS_PERIPHERAL_ID = "6f1c2a4e-3b7d-4f0a-9c5e-2d8b1a7e4c90"
	}

	private val repository = PairedWatchRepository(FakePairedWatchDao())

	private fun pairedWatch(customModel: CustomWatchModel?, peripheralId: String? = null) = PairedWatch(
		address = ADDRESS,
		advertisedName = "CASIO GBD-H2000",
		displayName = "My watch",
		pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
		customModel = customModel,
		peripheralId = peripheralId,
	)

	@Test
	fun updatesCustomModelOfCustomWatch() = runTest {
		repository.upsert(pairedWatch(customModel = CustomWatchModel()))
		val adjusted = CustomWatchModel(
			clockCount = 4,
			reminderCount = 5,
			hasWeekdayLanguage = true,
			hasSnoozeAlarm = false,
			hasTimeZoneLocation = true,
			canAdjustHands = true,
		)

		assertTrue(repository.updateCustomModel(ADDRESS, adjusted))
		assertEquals(adjusted, repository.find(ADDRESS)?.customModel)
	}

	@Test
	fun doesNotGiveKnownWatchCustomModel() = runTest {
		repository.upsert(pairedWatch(customModel = null))

		assertFalse(repository.updateCustomModel(ADDRESS, CustomWatchModel()))
		assertNull(repository.find(ADDRESS)?.customModel)
	}

	@Test
	fun doesNotUpdateUnpairedWatch() = runTest {
		assertFalse(repository.updateCustomModel(ADDRESS, CustomWatchModel()))
		assertNull(repository.find(ADDRESS))
	}

	@Test
	fun storesCustomModelOfWatchStoredWithoutOne() = runTest {
		repository.upsert(pairedWatch(customModel = null).copy(customModelIntroShown = true))

		assertTrue(repository.storeCustomModelIfMissing(ADDRESS, CustomWatchModel()))
		val stored = assertNotNull(repository.find(ADDRESS))
		assertEquals(CustomWatchModel(), stored.customModel)
		assertFalse(stored.customModelIntroShown)
	}

	@Test
	fun doesNotReplaceStoredCustomModel() = runTest {
		val adjusted = CustomWatchModel(clockCount = 4)
		repository.upsert(pairedWatch(customModel = adjusted))

		assertFalse(repository.storeCustomModelIfMissing(ADDRESS, CustomWatchModel()))
		assertEquals(adjusted, repository.find(ADDRESS)?.customModel)
	}

	@Test
	fun storingCustomModelOfForgottenWatchStoresNothing() = runTest {
		assertFalse(repository.storeCustomModelIfMissing(ADDRESS, CustomWatchModel()))
		assertNull(repository.find(ADDRESS))
	}

	@Test
	fun marksCustomModelIntroShown() = runTest {
		repository.upsert(pairedWatch(customModel = CustomWatchModel()))
		assertFalse(repository.observe(ADDRESS).first()!!.customModelIntroShown)

		repository.markCustomModelIntroShown(ADDRESS)

		assertTrue(repository.observe(ADDRESS).first()!!.customModelIntroShown)
	}

	@Test
	fun findsWatchByPeripheralId() = runTest {
		repository.upsert(pairedWatch(customModel = null, peripheralId = IOS_PERIPHERAL_ID))

		assertEquals(ADDRESS, repository.findByPeripheralId(IOS_PERIPHERAL_ID)?.address)
		assertNull(repository.findByPeripheralId("0a1b2c3d-0000-4000-8000-000000000000"))
	}

	@Test
	fun findsWatchStoredWithoutPeripheralIdByAddress() = runTest {
		// stored before the peripheral id was recorded, on Android the address is the peripheral id
		repository.upsert(pairedWatch(customModel = null))

		assertEquals(ADDRESS, repository.findByPeripheralId(ADDRESS)?.address)
		assertEquals(ADDRESS, repository.findByPeripheralId(ADDRESS.lowercase())?.address)
		assertNull(repository.findByPeripheralId(IOS_PERIPHERAL_ID))
	}

	@Test
	fun updatesPeripheralId() = runTest {
		repository.upsert(pairedWatch(customModel = null))

		repository.updatePeripheralId(ADDRESS, IOS_PERIPHERAL_ID)

		assertEquals(IOS_PERIPHERAL_ID, repository.find(ADDRESS)?.peripheralId)
	}

	@Test
	fun updatingPeripheralIdClearsItFromAnotherWatch() = runTest {
		val other = pairedWatch(customModel = null, peripheralId = IOS_PERIPHERAL_ID).copy(address = "C0:FF:EE:00:00:01")
		repository.upsert(other)
		repository.upsert(pairedWatch(customModel = null))

		repository.updatePeripheralId(ADDRESS, IOS_PERIPHERAL_ID)

		assertNull(repository.find(other.address)?.peripheralId)
		assertEquals(ADDRESS, repository.findByPeripheralId(IOS_PERIPHERAL_ID)?.address)
	}

	@Test
	fun updatingPeripheralIdOfForgottenWatchLeavesAnotherWatchItsId() = runTest {
		val other = pairedWatch(customModel = null, peripheralId = IOS_PERIPHERAL_ID).copy(address = "C0:FF:EE:00:00:01")
		repository.upsert(other)

		repository.updatePeripheralId(ADDRESS, IOS_PERIPHERAL_ID)

		assertNull(repository.find(ADDRESS))
		assertEquals(IOS_PERIPHERAL_ID, repository.find(other.address)?.peripheralId)
	}

	@Test
	fun updatingPeripheralIdOfForgottenWatchStoresNothing() = runTest {
		repository.updatePeripheralId(ADDRESS, IOS_PERIPHERAL_ID)

		assertNull(repository.find(ADDRESS))
	}

	@Test
	fun prefersWatchMatchedByPeripheralIdOverAddress() = runTest {
		repository.upsert(pairedWatch(customModel = null))
		val other = pairedWatch(customModel = null, peripheralId = ADDRESS).copy(address = "C0:FF:EE:00:00:01")
		repository.upsert(other)

		assertEquals(other.address, repository.findByPeripheralId(ADDRESS)?.address)
	}
}
