package xyz.d1n0.data.database

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import org.junit.Assume.assumeFalse
import java.io.File

/**
 * Skips the test on an Intel Mac, `sqlite-bundled-jvm` has no native library for it.
 */
internal fun assumeSqliteAvailable() {
	val intelMac = System.getProperty("os.name").startsWith("Mac") && System.getProperty("os.arch") == "x86_64"
	assumeFalse("No bundled SQLite for Intel Macs", intelMac)
}

/** The app's database on real SQLite, stored in [file], or in memory if it is null. */
internal fun sqliteTestDatabase(file: File? = null): SkuareDatabase {
	assumeSqliteAvailable()
	// unit tests have no Android, Room only needs these two from the context
	val context: Context = object : ContextWrapper(null) {
		override fun getApplicationContext(): Context = this
		override fun getDatabasePath(name: String) = File(name)
	}
	val builder = if (file == null) {
		Room.inMemoryDatabaseBuilder<SkuareDatabase>(context)
	} else {
		Room.databaseBuilder<SkuareDatabase>(context, file.absolutePath)
	}
	// the default journal mode asks Android's ActivityManager which one to use
	return builder.setJournalMode(RoomDatabase.JournalMode.TRUNCATE).buildSkuareDatabase()
}
