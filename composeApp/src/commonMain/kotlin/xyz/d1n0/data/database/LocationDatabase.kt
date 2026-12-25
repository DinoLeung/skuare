package xyz.d1n0.data.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverters
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/** Named by the Android backup rules too, see data_extraction_rules.xml. */
const val LOCATION_DATABASE_NAME = "locations.db"

/**
 * Recorded locations, apart from [SkuareDatabase] so that Android's cloud backup can leave them
 * out: backup rules work on whole files.
 */
@Database(entities = [PressedLocation::class], version = 1)
@TypeConverters(Converters::class)
@ConstructedBy(LocationDatabaseConstructor::class)
abstract class LocationDatabase : RoomDatabase() {
	abstract fun pressedLocationDao(): PressedLocationDao
}

// Room generates the actual implementations
@Suppress("KotlinNoActualForExpect")
expect object LocationDatabaseConstructor : RoomDatabaseConstructor<LocationDatabase> {
	override fun initialize(): LocationDatabase
}

fun RoomDatabase.Builder<LocationDatabase>.buildLocationDatabase(): LocationDatabase =
	setDriver(BundledSQLiteDriver())
		.setQueryCoroutineContext(Dispatchers.IO)
		.build()
