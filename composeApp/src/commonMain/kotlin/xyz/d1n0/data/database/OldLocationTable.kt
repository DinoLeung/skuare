package xyz.d1n0.data.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.useWriterConnection
import xyz.d1n0.Log

/**
 * The app database's pressed_location table, where locations were recorded before
 * [LocationDatabase]. Only read to move them out, the table itself stays, empty.
 */
interface OldLocationTable {
	suspend fun all(): List<PressedLocation>

	/** Deletes every row, without leaving a copy in the database's files. */
	suspend fun erase()
}

@Dao
interface OldLocationDao {
	@Query("SELECT * FROM pressed_location")
	suspend fun all(): List<PressedLocation>

	@Query("DELETE FROM pressed_location")
	suspend fun deleteAll()
}

class AppDatabaseLocations(private val database: SkuareDatabase) : OldLocationTable {
	override suspend fun all(): List<PressedLocation> = database.oldLocationDao().all()

	override suspend fun erase() {
		database.oldLocationDao().deleteAll()
		// A deleted row's bytes stay in the file until it is rebuilt, and in the write-ahead log
		// until that is truncated. The rows are gone either way, so a failure only gets logged
		runCatching {
			database.useWriterConnection { connection ->
				connection.usePrepared("VACUUM") { it.step() }
				connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
			}
		}.onFailure { Log.w { "Couldn't compact the app database: ${it.message}" } }
	}
}
