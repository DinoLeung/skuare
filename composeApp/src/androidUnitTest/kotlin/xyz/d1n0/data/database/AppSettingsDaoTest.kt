package xyz.d1n0.data.database

import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The [AppSettingsDao] queries on real SQLite, the other tests use [FakeAppSettingsDao]. */
class AppSettingsDaoTest {
	@Test
	fun aSetterDoesNothingUntilTheRowExists() = withDao {
		setFindPhoneEnabled(true)

		assertNull(get())
	}

	@Test
	fun eachSetterChangesItsSettingAndInsertingAgainKeepsThem() = withDao {
		insertIfMissing(AppSettings())

		setLocationRecordingEnabled(true)
		setFindPhoneEnabled(true)
		setFindPhoneRingUntilStopped(true)
		setFindPhoneRingSeconds(5)
		setFindPhoneSoundName("Chime")
		setFindPhoneMaxVolume(false)
		insertIfMissing(AppSettings())

		assertEquals(
			AppSettings(
				locationRecordingEnabled = true,
				findPhoneEnabled = true,
				findPhoneRingUntilStopped = true,
				findPhoneRingSeconds = 5,
				findPhoneSoundName = "Chime",
				findPhoneMaxVolume = false,
			),
			get(),
		)
	}

	private fun withDao(test: suspend AppSettingsDao.() -> Unit): TestResult = runTest {
		val database = sqliteTestDatabase()
		try {
			database.appSettingsDao().test()
		} finally {
			database.close()
		}
	}
}
