package xyz.d1n0.data.database

import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

fun databaseBuilder(): RoomDatabase.Builder<SkuareDatabase> =
	Room.databaseBuilder<SkuareDatabase>(name = "${documentDirectory()}/$DATABASE_NAME")

fun locationDatabaseBuilder(): RoomDatabase.Builder<LocationDatabase> =
	Room.databaseBuilder<LocationDatabase>(name = "${documentDirectory()}/$LOCATION_DATABASE_NAME")

@OptIn(ExperimentalForeignApi::class)
private fun documentDirectory(): String {
	val documentDirectory = NSFileManager.defaultManager.URLForDirectory(
		directory = NSDocumentDirectory,
		inDomain = NSUserDomainMask,
		appropriateForURL = null,
		create = false,
		error = null,
	)
	return requireNotNull(documentDirectory?.path) { "Document directory not found" }
}
