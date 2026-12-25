package xyz.d1n0.data.repository

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.d1n0.data.database.OldLocationTable
import xyz.d1n0.data.database.PairedWatchDao
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.data.database.PressedLocationDao
import xyz.d1n0.data.database.PressedLocationWithWatch
import xyz.d1n0.phone.GeoPoint
import kotlin.time.Instant

class PressedLocationRepository(
	private val dao: PressedLocationDao,
	private val pairedWatchDao: PairedWatchDao,
	private val oldTable: OldLocationTable,
) {
	private val moveLock = Mutex()
	private var moved = false

	/**
	 * Moves the locations an earlier version recorded in the app database. Everything here does
	 * it first, so a new location can't take the id of one still waiting.
	 */
	suspend fun moveFromAppDatabase() = moveLock.withLock {
		if (moved) return@withLock
		val old = oldTable.all()
		if (old.isNotEmpty()) {
			// a screen closing mid-move mustn't leave the rows deleted but still in the file
			withContext(NonCancellable) {
				dao.insertMissing(old)
				oldTable.erase()
			}
		}
		moved = true
	}

	private suspend fun locations(): PressedLocationDao {
		moveFromAppDatabase()
		return dao
	}

	/** Newest first, with the current name of each location's watch while it is paired. */
	fun observeAll(): Flow<List<PressedLocationWithWatch>> = flow {
		emitAll(
			combine(locations().observeAll(), pairedWatchDao.observeAll()) { locations, watches ->
				val names = watches.associate { it.address to it.displayName }
				locations.map { PressedLocationWithWatch(it, pairedDisplayName = names[it.watchAddress]) }
			}
		)
	}

	/** Number of locations per watch address, watches without any are missing. */
	fun observeCounts(): Flow<Map<String, Int>> = flow {
		emitAll(
			locations().observeCounts()
				.map { counts -> counts.associate { it.watchAddress to it.count } }
		)
	}

	suspend fun record(watchAddress: String, watchName: String, pressedAt: Instant, point: GeoPoint) =
		locations().insert(
			PressedLocation(
				watchAddress = watchAddress,
				watchName = watchName,
				pressedAt = pressedAt,
				latitude = point.latitude,
				longitude = point.longitude,
				accuracyMeters = point.accuracyMeters,
			)
		)

	/** Names [location], a blank [name] clears it, so the watch's name shows again. */
	suspend fun rename(location: PressedLocation, name: String) =
		locations().rename(location.id, name.trim().takeIf { it.isNotEmpty() })

	suspend fun deleteFor(watchAddress: String) = locations().deleteFor(watchAddress)

	suspend fun delete(location: PressedLocation) = locations().delete(location.id)

	/** Puts back a [delete]d location, with its id, so the list shows it where it was. */
	suspend fun restore(location: PressedLocation) = locations().insert(location)

	/** Deletes the locations recorded before [before], @return how many. */
	suspend fun deleteBefore(before: Instant): Int = locations().deleteBefore(before)

	suspend fun deleteAll() = locations().deleteAll()
}
