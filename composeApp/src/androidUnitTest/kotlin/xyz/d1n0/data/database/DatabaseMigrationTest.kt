package xyz.d1n0.data.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.d1n0.kasio.model.CustomWatchModel
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * Stored databases of older versions, built from the exported schemas, opened by the app's database.
 * Room runs the migrations on open and fails if the result doesn't match the current schema.
 */
class DatabaseMigrationTest {
	private val directory = createTempDirectory("skuare").toFile()

	@AfterTest
	fun deleteDatabases() {
		directory.deleteRecursively()
	}

	@Test
	fun aVersion1DatabaseKeepsItsRowsAndGetsTheNewValues() = runTest {
		val file = createDatabase(version = 1) {
			execSQL(
				"INSERT INTO paired_watch (address, advertisedName, displayName, pairedAt, lastSyncAt, lastSyncError) " +
					"VALUES ('AA', 'CASIO GW-B5600', 'Known', 1000, 2000, 'timed out')"
			)
			execSQL(
				"INSERT INTO paired_watch (address, advertisedName, displayName, pairedAt) " +
					"VALUES ('BB', 'CASIO UNKNOWN', 'Unknown', 3000)"
			)
			execSQL("INSERT INTO app_config (id, installationId) VALUES (0, x'010203')")
		}

		val database = sqliteTestDatabase(file)
		try {
			assertEquals(
				listOf(
					PairedWatch(
						address = "AA",
						advertisedName = "CASIO GW-B5600",
						displayName = "Known",
						pairedAt = Instant.fromEpochMilliseconds(1000),
						lastSyncAt = Instant.fromEpochMilliseconds(2000),
						lastSyncFailure = SyncFailure.OTHER,
						lastSyncErrorDetail = "timed out",
					),
					PairedWatch(
						address = "BB",
						advertisedName = "CASIO UNKNOWN",
						displayName = "Unknown",
						pairedAt = Instant.fromEpochMilliseconds(3000),
						customModel = CustomWatchModel(),
					),
				),
				database.pairedWatchDao().observeAll().first(),
			)
			assertContentEquals(byteArrayOf(1, 2, 3), database.appConfigDao().get()?.installationId)
			assertNull(database.appSettingsDao().get())
		} finally {
			database.close()
		}
	}

	@Test
	fun everyOlderVersionOpensWithItsWatch() = runTest {
		for (version in 1..9) {
			val file = createDatabase(version) {
				execSQL(
					"INSERT INTO paired_watch (address, advertisedName, displayName, pairedAt) " +
						"VALUES ('AA', 'CASIO GW-B5600', 'Known', 1000)"
				)
			}
			val database = sqliteTestDatabase(file)
			try {
				assertEquals("Known", database.pairedWatchDao().find("AA")?.displayName, "from version $version")
			} finally {
				database.close()
			}
		}
	}

	/** A database as version [version] of the app left it, with the rows [insertRows] adds. */
	private fun createDatabase(version: Int, insertRows: SQLiteConnection.() -> Unit): File {
		assumeSqliteAvailable()
		// unit tests run in the module directory
		val schema = File("schemas/xyz.d1n0.data.database.SkuareDatabase/$version.json").readText()
		val file = File(directory, "version$version.db")
		val connection = BundledSQLiteDriver().open(file.absolutePath)
		try {
			// each table's createSql is followed by the indices that belong to it
			var table = ""
			Regex("\"(tableName|createSql)\": \"(.*?)\"").findAll(schema).forEach { match ->
				val (key, value) = match.destructured
				if (key == "tableName") table = value
				else connection.execSQL(value.replace("\${TABLE_NAME}", table))
			}
			val setupQueries = schema.substringAfter("\"setupQueries\": [")
			Regex("\"(.*)\"").findAll(setupQueries).forEach { connection.execSQL(it.groupValues[1]) }
			connection.execSQL("PRAGMA user_version = $version")
			connection.insertRows()
		} finally {
			connection.close()
		}
		return file
	}
}
