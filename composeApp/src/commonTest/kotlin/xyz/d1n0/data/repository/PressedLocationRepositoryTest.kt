package xyz.d1n0.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.d1n0.data.database.FakeOldLocationTable
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.FakePressedLocationDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.phone.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.time.Instant

class PressedLocationRepositoryTest {
	private companion object {
		const val PAIRED = "ED:A1:AF:D5:A2:40"
		const val FORGOTTEN = "00:11:22:33:44:55"
		val EARLIER = Instant.parse("2026-11-20T08:00:00Z")
		val LATER = Instant.parse("2026-11-21T08:00:00Z")
	}

	private suspend fun repositoryWithTwoWatches(): PressedLocationRepository {
		val watches = FakePairedWatchDao()
		watches.upsert(
			PairedWatch(
				address = PAIRED,
				advertisedName = "CASIO GW-B5600",
				displayName = "Renamed square",
				pairedAt = EARLIER,
			)
		)
		return PressedLocationRepository(FakePressedLocationDao(), watches, FakeOldLocationTable()).apply {
			record(PAIRED, watchName = "Old name", pressedAt = EARLIER, point = GeoPoint(1.0, 2.0))
			record(FORGOTTEN, watchName = "CASIO GA-B2100", pressedAt = LATER, point = GeoPoint(3.0, 4.0))
		}
	}

	@Test
	fun listsNewestFirstWithCurrentOrStoredWatchName() = runTest {
		val locations = repositoryWithTwoWatches().observeAll().first()

		assertEquals(listOf(LATER, EARLIER), locations.map { it.location.pressedAt })
		// a forgotten watch keeps the name it had at the press, a paired one shows its current name
		assertEquals(listOf("CASIO GA-B2100", "Renamed square"), locations.map { it.watchName })
	}

	@Test
	fun renamesTrimmedAndKeepsTheWatch() = runTest {
		val repository = repositoryWithTwoWatches()
		val unnamed = repository.observeAll().first().first()
		assertNull(unnamed.location.name)

		repository.rename(unnamed.location, "  Secret hideout ")

		val renamed = repository.observeAll().first().first()
		assertEquals("Secret hideout", renamed.location.name)
		assertEquals("CASIO GA-B2100", renamed.watchName)
	}

	@Test
	fun aBlankNameClearsIt() = runTest {
		val repository = repositoryWithTwoWatches()
		val location = repository.observeAll().first().first().location
		repository.rename(location, "Secret hideout")

		repository.rename(location, "   ")

		// never stored blank, the list shows the time again
		assertNull(repository.observeAll().first().first().location.name)
	}

	@Test
	fun countsLocationsPerWatch() = runTest {
		val repository = repositoryWithTwoWatches()
		repository.record(PAIRED, watchName = "Renamed square", pressedAt = LATER, point = GeoPoint(5.0, 6.0))

		assertEquals(mapOf(PAIRED to 2, FORGOTTEN to 1), repository.observeCounts().first())
	}

	private fun recorded(id: Long, pressedAt: Instant, name: String? = null) = PressedLocation(
		id = id,
		watchAddress = PAIRED,
		watchName = "CASIO GW-B5600",
		pressedAt = pressedAt,
		latitude = 1.0,
		longitude = 2.0,
		accuracyMeters = 5.0,
		name = name,
	)

	@Test
	fun movesTheLocationsRecordedInTheAppDatabaseAsTheyWere() = runTest {
		val rows = listOf(recorded(3, EARLIER, name = "Secret hideout"), recorded(7, LATER))
		val old = FakeOldLocationTable(rows)
		val dao = FakePressedLocationDao()
		val repository = PressedLocationRepository(dao, FakePairedWatchDao(), old)

		assertEquals(rows.reversed(), repository.observeAll().first().map { it.location })
		assertEquals(emptyList(), old.rows)
		assertEquals(1, old.erasures)
	}

	@Test
	fun movesBeforeRecordingSoTheNewLocationGetsAnIdOfItsOwn() = runTest {
		val old = FakeOldLocationTable(listOf(recorded(1, EARLIER)))
		val dao = FakePressedLocationDao()
		val repository = PressedLocationRepository(dao, FakePairedWatchDao(), old)

		repository.record(PAIRED, watchName = "CASIO GW-B5600", pressedAt = LATER, point = GeoPoint(3.0, 4.0))

		assertEquals(listOf(1L, 2L), dao.all.map { it.id })
		assertEquals(emptyList(), old.rows)
	}

	@Test
	fun anInterruptedMoveRunsAgainWithoutCopyingTwice() = runTest {
		val old = FakeOldLocationTable(listOf(recorded(1, EARLIER))).apply { failNextErase = true }
		val dao = FakePressedLocationDao()
		val repository = PressedLocationRepository(dao, FakePairedWatchDao(), old)

		assertFails { repository.moveFromAppDatabase() }
		repository.moveFromAppDatabase()

		assertEquals(listOf(recorded(1, EARLIER)), dao.all)
		assertEquals(emptyList(), old.rows)
	}

	@Test
	fun leavesAnEmptyAppDatabaseTableAlone() = runTest {
		val old = FakeOldLocationTable()

		PressedLocationRepository(FakePressedLocationDao(), FakePairedWatchDao(), old).moveFromAppDatabase()

		assertEquals(0, old.erasures)
	}
}
