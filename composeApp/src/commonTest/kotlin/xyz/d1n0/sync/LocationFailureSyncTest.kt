package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.FakeAppConfigDao
import xyz.d1n0.data.database.FakeAppSettingsDao
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.FakePressedLocationDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.data.database.PressedLocationDao
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.InstallationRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.kasio.constant.ConnectReason
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.AppInfo
import xyz.d1n0.kasio.model.CustomWatchModel
import xyz.d1n0.kasio.model.WatchFeatures
import xyz.d1n0.kasio.model.WatchInfo
import xyz.d1n0.kasio.model.resolveWatchModel
import xyz.d1n0.phone.FakeLocationProvider
import xyz.d1n0.phone.FakePhoneRinger
import xyz.d1n0.phone.GeoPoint
import xyz.d1n0.phone.LocationProvider
import xyz.d1n0.phone.LocationResult
import xyz.d1n0.phone.PhoneFinder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A lower-right short press syncs the time and records where the phone was. A location that can't be
 * read or stored mustn't fail the sync. See also [WatchSessionHandlerTest], where the platform
 * reports such a failure as a [LocationResult]. Here the calls throw.
 */
class LocationFailureSyncTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val NAME = "CASIO GMW-B5000#"
		val APP_INFO = AppInfo(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
	}

	/** A paired watch whose lower-right button was pressed. The time write takes a second. */
	private class PressedWatch : ConnectedWatch {
		override val id = ADDRESS
		override val advertisedName = NAME
		override val info: StateFlow<WatchInfo> =
			MutableStateFlow(WatchInfo(address = ADDRESS, connectReason = ConnectReason.MANUAL_SYNC))
		override val model: WatchFeatures = resolveWatchModel(NAME, null)

		var timeWritten = false
		var disconnected = false

		override fun useCustomModel(customModel: CustomWatchModel) = Unit
		override fun useStoredAdvertisedName(advertisedName: String?, customModel: CustomWatchModel?) = Unit

		override suspend fun query(opCode: OpCode): ByteArray =
			if (opCode == OpCode.APP_INFO) APP_INFO.packet else byteArrayOf(opCode.byte)

		override suspend fun writeAppInfo(appInfo: AppInfo) = Unit
		override suspend fun requestWatchStatus() = Unit

		override suspend fun adjustTime(): Result<Unit> {
			delay(1.seconds)
			timeWritten = true
			return Result.success(Unit)
		}

		override suspend fun disconnect() {
			disconnected = true
		}

		override suspend fun awaitDisconnected() = Unit
	}

	/** Location recording turned on, with the watch paired. */
	private class Press {
		val watchDao = FakePairedWatchDao()
		val watches = PairedWatchRepository(watchDao)
		val locations = FakePressedLocationDao(watchDao)
		val watch = PressedWatch()

		suspend fun sync(
			provider: LocationProvider = FakeLocationProvider(),
			locationDao: PressedLocationDao = locations,
		): BackgroundSessionResult {
			watches.upsert(
				PairedWatch(
					address = ADDRESS,
					advertisedName = NAME,
					displayName = NAME,
					pairedAt = Instant.parse("2026-01-01T00:00:00Z"),
				),
			)
			val settings = AppSettingsRepository(FakeAppSettingsDao())
			settings.setLocationRecordingEnabled(true)
			val handler = WatchSessionHandler(
				connectionManager = WatchConnectionManager(),
				pairedWatchRepository = watches,
				installationRepository = InstallationRepository(FakeAppConfigDao(APP_INFO.id)),
				presenceMonitor = UnsupportedWatchPresenceMonitor(),
				appSettingsRepository = settings,
				pressedLocationRepository = PressedLocationRepository(locationDao),
				locationProvider = provider,
				phoneFinder = PhoneFinder(
					FakePhoneRinger(),
					loadSound = { byteArrayOf() },
					scope = CoroutineScope(SupervisorJob()),
				),
			)
			return handler.runBackground(ADDRESS) { watch }
		}

		/** The sync went through as if no location was asked for. @return The location result. */
		suspend fun assertSynced(result: BackgroundSessionResult): LocationResult? {
			val synced = assertIs<BackgroundSessionResult.Synced>(result)
			assertNull(synced.error)
			assertTrue(watch.timeWritten)
			assertTrue(watch.disconnected)
			val stored = assertNotNull(watches.find(ADDRESS))
			assertNotNull(stored.lastSyncAt)
			assertNull(stored.lastSyncFailure)
			assertEquals(emptyList(), locations.all)
			return synced.location
		}
	}

	@Test
	fun locationReadThatThrowsDoesNotStopTheTimeSync() = runTest {
		val press = Press()
		// throws while the time is still being written
		val provider = object : LocationProvider by FakeLocationProvider() {
			override suspend fun currentLocation(): LocationResult = throw IllegalStateException("No provider")
		}

		val location = press.assertSynced(press.sync(provider))

		assertEquals("No provider", assertIs<LocationResult.Failed>(location).error.message)
	}

	@Test
	fun lastKnownLocationReadThatThrowsDoesNotFailTheSync() = runTest {
		val press = Press()
		// no fresh fix, so the last known location is asked for
		val provider = object : LocationProvider by FakeLocationProvider(result = LocationResult.TimedOut) {
			override suspend fun lastKnownLocation(maxAge: Duration): GeoPoint? =
				throw IllegalStateException("No provider")
		}

		val location = press.assertSynced(press.sync(provider))

		assertEquals(LocationResult.TimedOut, location)
	}

	@Test
	fun locationThatCannotBeStoredDoesNotFailTheSync() = runTest {
		val press = Press()
		val full = object : PressedLocationDao by press.locations {
			override suspend fun insert(location: PressedLocation) = throw IllegalStateException("Disk full")
		}

		val location = press.assertSynced(press.sync(locationDao = full))

		assertEquals("Disk full", assertIs<LocationResult.Failed>(location).error.message)
	}
}
