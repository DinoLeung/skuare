package xyz.d1n0.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.d1n0.data.database.AppSettings
import kotlinx.datetime.LocalDate
import xyz.d1n0.data.database.FakeAppSettingsDao
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AppSettingsRepositoryTest {
	@Test
	fun noRowReadsAsTheDefaults() = runTest {
		val dao = FakeAppSettingsDao()
		val repository = AppSettingsRepository(dao)

		// a fresh install, or one upgraded from before app_settings existed
		assertFalse(repository.isLocationRecordingEnabled())
		assertFalse(repository.observeLocationRecordingEnabled().first())
		assertNull(dao.get())
	}

	@Test
	fun firstChangeCreatesTheRow() = runTest {
		val dao = FakeAppSettingsDao()
		val repository = AppSettingsRepository(dao)

		repository.setLocationRecordingEnabled(true)

		assertTrue(repository.isLocationRecordingEnabled())
		assertTrue(repository.observeLocationRecordingEnabled().first())
		assertEquals(AppSettings(locationRecordingEnabled = true), dao.get())
	}

	@Test
	fun worldTimeTextIsOffWithTheSunTimesOnSlotOneByDefault() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		val settings = repository.worldTimeTextSettings()

		assertFalse(settings.enabled)
		assertFalse(settings.restorePending)
		assertEquals(
			listOf(1 to WorldTimeTextOption.SUN_TIMES) + (2..5).map { it to WorldTimeTextOption.CITY_NAME },
			settings.slots.map { it.slot to it.option },
		)
		assertEquals(settings, repository.observeWorldTimeTextSettings().first())
	}

	@Test
	fun turningTheTextsOffMarksTheCityNamesForRestoring() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		repository.setWorldTimeTextEnabled(true)
		assertFalse(repository.worldTimeTextSettings().restorePending)
		repository.setWorldTimeTextEnabled(false)
		assertTrue(repository.worldTimeTextSettings().restorePending)

		repository.setWorldTimeTextEnabled(true)
		assertTrue(repository.worldTimeTextSettings().restorePending)

		repository.clearWorldTimeTextRestorePending()
		assertFalse(repository.worldTimeTextSettings().restorePending)
	}

	@Test
	fun onlyGoingBackToTheCityNameMarksItForRestoring() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())
		suspend fun choose(slot: Int, option: WorldTimeTextOption) =
			repository.changeWorldTimeSlot(slot) { it.copy(option = option) }

		choose(1, WorldTimeTextOption.CITY_NAME)
		assertFalse(repository.worldTimeTextSettings().restorePending)

		repository.setWorldTimeTextEnabled(true)
		choose(1, WorldTimeTextOption.MOON_PHASE)
		choose(1, WorldTimeTextOption.OWN_TEXT)
		choose(2, WorldTimeTextOption.CITY_NAME)
		assertFalse(repository.worldTimeTextSettings().restorePending)

		choose(1, WorldTimeTextOption.CITY_NAME)
		assertTrue(repository.worldTimeTextSettings().restorePending)
	}

	@Test
	fun eachWorldTimeSlotKeepsItsOwnFields() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		repository.changeWorldTimeSlot(1) { it.copy(option = WorldTimeTextOption.DAY_COUNTER, counterTitle = "Trip") }
		repository.changeWorldTimeSlot(2) { it.copy(option = WorldTimeTextOption.DAY_COUNTER, counterTitle = "Exam") }
		repository.changeWorldTimeSlot(1) { it.copy(counterDate = LocalDate(2027, 1, 1)) }

		assertEquals(
			listOf(
				WorldTimeSlot(1, WorldTimeTextOption.DAY_COUNTER, counterTitle = "Trip", counterDate = LocalDate(2027, 1, 1)),
				WorldTimeSlot(2, WorldTimeTextOption.DAY_COUNTER, counterTitle = "Exam"),
			),
			repository.worldTimeTextSettings().slots.take(2),
		)
	}

	@Test
	fun theSunTimesCityIsKeptUntilReset() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())
		suspend fun slot() = repository.worldTimeTextSettings().slots.first()
		assertNull(slot().sunTimesCity)

		repository.changeWorldTimeSlot(1) { it.copy(sunTimesCityId = 27) }
		repository.changeWorldTimeSlot(1) { it.copy(option = WorldTimeTextOption.MOON_PHASE) }
		repository.changeWorldTimeSlot(1) { it.copy(option = WorldTimeTextOption.SUN_TIMES) }
		assertEquals("BANGALORE", slot().sunTimesCity?.cityName)

		repository.changeWorldTimeSlot(1) { it.copy(sunTimesCityId = null) }
		assertNull(slot().sunTimesCity)
	}

	@Test
	fun onlyTheFiveWorldTimeSlotsCanShowAText() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		(1..5).forEach { slot ->
			assertTrue(repository.changeWorldTimeSlot(slot) { it.copy(option = WorldTimeTextOption.MOON_PHASE) })
		}
		listOf(0, 6).forEach { slot ->
			assertFailsWith<IllegalArgumentException> { repository.changeWorldTimeSlot(slot) { it } }
		}
	}

	@Test
	fun findPhoneIsOffForAMinuteWithTheBuiltInToneByDefault() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		val settings = repository.findPhoneSettings()

		assertEquals(FindPhoneSettings(), settings)
		assertFalse(settings.enabled)
		assertEquals(60.seconds, settings.ringDuration)
		assertNull(settings.soundName)
		assertEquals(settings, repository.observeFindPhoneSettings().first())
	}

	@Test
	fun eachFindPhoneSettingIsStored() = runTest {
		val dao = FakeAppSettingsDao()
		val repository = AppSettingsRepository(dao)

		repository.setFindPhoneEnabled(true)
		repository.setFindPhoneRingLength(2.minutes + 30.seconds)
		repository.setFindPhoneSoundName("Ringtone.mp3")

		assertEquals(
			FindPhoneSettings(enabled = true, ringLength = 150.seconds, soundName = "Ringtone.mp3"),
			repository.findPhoneSettings(),
		)
		assertEquals(150, dao.get()?.findPhoneRingSeconds)
		// location recording is untouched
		assertFalse(repository.isLocationRecordingEnabled())

		repository.setFindPhoneSoundName(null)
		assertNull(repository.findPhoneSettings().soundName)
	}

	@Test
	fun untilStoppedRingsWithoutALengthAndKeepsTheTypedOne() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())
		repository.setFindPhoneRingLength(5.minutes)

		repository.setFindPhoneRingUntilStopped(true)
		assertNull(repository.findPhoneSettings().ringDuration)

		repository.setFindPhoneRingUntilStopped(false)
		assertEquals(5.minutes, repository.findPhoneSettings().ringDuration)
	}

	@Test
	fun ringLengthIsStoredInWholeSecondsAndAtLeastOne() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())

		repository.setFindPhoneRingLength(90.seconds + 999.milliseconds)
		assertEquals(90.seconds, repository.findPhoneSettings().ringLength)

		assertFailsWith<IllegalArgumentException> { repository.setFindPhoneRingLength(Duration.ZERO) }
		assertFailsWith<IllegalArgumentException> { repository.setFindPhoneRingLength(999.milliseconds) }
		assertEquals(90.seconds, repository.findPhoneSettings().ringLength)
	}

	@Test
	fun aStoredLengthThatIsntPositiveRingsForAMinute() = runTest {
		val dao = FakeAppSettingsDao().apply { store(AppSettings(findPhoneEnabled = true, findPhoneRingSeconds = 0)) }

		assertEquals(60.seconds, AppSettingsRepository(dao).findPhoneSettings().ringDuration)
	}

	@Test
	fun fullVolumeIsOnByDefaultAndCanBeTurnedOff() = runTest {
		val repository = AppSettingsRepository(FakeAppSettingsDao())
		assertTrue(repository.findPhoneSettings().maxVolume)

		repository.setFindPhoneMaxVolume(false)

		assertFalse(repository.findPhoneSettings().maxVolume)
		assertFalse(repository.observeFindPhoneSettings().first().maxVolume)
	}

	@Test
	fun turningItOffAgainKeepsTheRow() = runTest {
		val dao = FakeAppSettingsDao()
		val repository = AppSettingsRepository(dao)

		repository.setLocationRecordingEnabled(true)
		repository.setLocationRecordingEnabled(false)

		assertFalse(repository.isLocationRecordingEnabled())
		assertEquals(AppSettings(locationRecordingEnabled = false), dao.get())
	}
}
