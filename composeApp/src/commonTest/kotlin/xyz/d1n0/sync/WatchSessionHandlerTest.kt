package xyz.d1n0.sync

import com.juul.kable.NotConnectedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import xyz.d1n0.data.database.AppSettings
import xyz.d1n0.data.database.FakeAppConfigDao
import xyz.d1n0.data.database.FakeAppSettingsDao
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.FakePressedLocationDao
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.data.database.SyncFailure
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.InstallationRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.phone.FakeLocationProvider
import xyz.d1n0.phone.FakePhoneRinger
import xyz.d1n0.phone.GeoPoint
import xyz.d1n0.phone.LocationResult
import xyz.d1n0.phone.PhoneFinder
import xyz.d1n0.lib.connection.WatchConnectionManager
import xyz.d1n0.lib.constant.ConnectReason
import xyz.d1n0.lib.constant.HomeTimezoneData
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.constant.ReminderRecurrence
import xyz.d1n0.lib.model.AppInfo
import xyz.d1n0.lib.model.ClockNameOverride
import xyz.d1n0.lib.model.CustomWatchModel
import xyz.d1n0.lib.model.DemoWatch
import xyz.d1n0.lib.model.DstSettings
import xyz.d1n0.lib.model.HomeClock
import xyz.d1n0.lib.model.Reminder
import xyz.d1n0.lib.model.ReminderConfig
import xyz.d1n0.lib.model.ReminderTitle
import xyz.d1n0.lib.model.TimeWriteUnansweredException
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.WatchErrorPacket
import xyz.d1n0.lib.model.WatchFeatures
import xyz.d1n0.lib.model.WatchInfo
import xyz.d1n0.lib.model.WatchModel
import xyz.d1n0.lib.model.WatchName
import xyz.d1n0.lib.model.WorldTimeText
import xyz.d1n0.lib.model.readClocks
import xyz.d1n0.lib.model.resolveWatchModel
import xyz.d1n0.lib.model.shouldSwitchToCustomModel
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Clock as KotlinClock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class) // advanceTimeBy, runCurrent, currentTime
class WatchSessionHandlerTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val OTHER_ADDRESS = "C0:FF:EE:00:00:01"
		val TONE = byteArrayOf(1, 2, 3)
		val OUR_APP_INFO = AppInfo(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
		val OTHER_APP_INFO = AppInfo(byteArrayOf(10, 9, 8, 7, 6, 5, 4, 3, 2, 1))
		val PAIRED_AT = Instant.parse("2026-01-01T00:00:00Z")
		const val UNKNOWN_NAME = "CASIO GBD-H2000"

		/** A peripheral id as iOS assigns it, never the watch's address. */
		const val IOS_PERIPHERAL_ID = "6f1c2a4e-3b7d-4f0a-9c5e-2d8b1a7e4c90"
		val ADJUSTED_MODEL = CustomWatchModel(clockCount = 4, reminderCount = 5, hasWeekdayLanguage = true)
	}

	private class FakePresenceMonitor : WatchPresenceMonitor {
		override val isSupported = true
		val registered = mutableListOf<PairedWatch>()
		val unregistered = mutableListOf<PairedWatch>()

		override suspend fun register(watch: PairedWatch): PairedWatch {
			registered += watch
			return watch.copy(platformAssociationId = 42)
		}

		override suspend fun unregister(watch: PairedWatch) {
			unregistered += watch
		}
	}

	private class FakeConnectionNotifier : WatchConnectionNotifier {
		val events = mutableListOf<String>()

		// the watch id of every call, in order
		val watchIds = mutableListOf<String>()

		override fun connectionStarted(watchId: String, name: String?) {
			watchIds += watchId
			events += "connected:$name"
		}

		override fun connectionNameUpdated(watchId: String, name: String?) {
			watchIds += watchId
			events += "connected:$name"
		}

		override fun timeSyncStarted(watchId: String) {
			watchIds += watchId
			events += "syncing"
		}

		override fun timeSyncFinished(watchId: String, name: String?) {
			watchIds += watchId
			events += "connected:$name"
		}

		override fun connectionEnded(watchId: String) {
			watchIds += watchId
			events += "disconnected"
		}

		override fun savingLocation(watchId: String) {
			watchIds += watchId
			events += "saving location"
		}
	}

	private class FakeConnectedWatch(
		advertisedName: String? = "CASIO GMW-B5000#",
		address: String? = ADDRESS,
		connectReason: ConnectReason? = ConnectReason.AUTO_SYNC,
		var appInfo: AppInfo = OUR_APP_INFO,
		private val reportedName: String? = "Test watch",
		var adjustResult: Result<Unit> = Result.success(Unit),
		customModel: CustomWatchModel? = null,
		override val id: String = ADDRESS,
		/** Like the Watch constructor's, the name of the row found before connecting. */
		storedAdvertisedName: String? = null,
	) : ConnectedWatch {
		private val mutableInfo = MutableStateFlow(
			WatchInfo(address = address, connectReason = connectReason),
		)
		override val info: StateFlow<WatchInfo> = mutableInfo

		// like the Watch constructor
		override var advertisedName: String? = advertisedName ?: storedAdvertisedName
			private set
		private val hasAdvertisedNameFromPlatform = advertisedName != null
		override var model: WatchFeatures = resolveWatchModel(this.advertisedName, customModel)
			private set

		/** The model when [adjustTime] was last called, null if it wasn't. */
		var modelAtAdjust: WatchFeatures? = null

		/** Every model passed to [useCustomModel], in order, including ones that changed nothing. */
		val customModelsUsed = mutableListOf<CustomWatchModel>()

		override fun useCustomModel(customModel: CustomWatchModel) {
			customModelsUsed += customModel
			if (shouldSwitchToCustomModel(model, customModel)) model = customModel
		}

		// like Watch.useStoredAdvertisedName
		override fun useStoredAdvertisedName(advertisedName: String?, customModel: CustomWatchModel?) {
			if (hasAdvertisedNameFromPlatform) return
			this.advertisedName = advertisedName
			model = resolveWatchModel(advertisedName, customModel)
		}

		val disconnected = CompletableDeferred<Unit>()
		var queryFailure: Pair<OpCode, Throwable>? = null
		var blockedQuery: OpCode? = null
		var timedOutQuery: OpCode? = null
		var ignoreAppInfoWrites = false
		var appInfoWriteCount = 0
		var statusRequestCount = 0
		var adjustCount = 0

		var reminders: () -> List<Reminder> = { emptyList() }
		var reminderReadCount = 0

		val adjustOverrides = mutableListOf<Map<Int, ClockNameOverride>?>()
		var disconnectCount = 0

		override suspend fun query(opCode: OpCode): ByteArray {
			if (blockedQuery == opCode) awaitCancellation()
			if (timedOutQuery == opCode) withTimeout(1.seconds) { awaitCancellation() }
			queryFailure?.takeIf { it.first == opCode }?.let { throw it.second }
			return when (opCode) {
				OpCode.APP_INFO -> appInfo.packet
				OpCode.WATCH_NAME -> {
					mutableInfo.update { it.copy(name = reportedName?.let(::WatchName)) }
					byteArrayOf(opCode.byte)
				}
				else -> byteArrayOf(opCode.byte)
			}
		}

		override suspend fun writeAppInfo(appInfo: AppInfo) {
			appInfoWriteCount++
			if (!ignoreAppInfoWrites) this.appInfo = appInfo
		}

		override suspend fun requestWatchStatus() {
			statusRequestCount++
		}

		var homeClockFailure: Throwable? = null

		override suspend fun homeClock() = homeClockFailure?.let { throw it } ?: defaultHomeClock

		var defaultHomeClock = HomeClock(
			HomeTimezoneData.values.first { it.cityName == "KOLKATA" },
			DstSettings(enable = false, auto = true),
		)

		override suspend fun readReminders(): List<Reminder> {
			reminderReadCount++
			return reminders()
		}

		/** How long the time adjustment takes, in the test's virtual time. */
		var adjustDuration: Duration = Duration.ZERO

		override suspend fun adjustTime(displayNameOverrides: Map<Int, ClockNameOverride>?): Result<Unit> {
			adjustCount++
			adjustOverrides += displayNameOverrides
			modelAtAdjust = model
			delay(adjustDuration)
			return adjustResult
		}

		override suspend fun disconnect() {
			disconnectCount++
			disconnected.complete(Unit)
		}

		override suspend fun awaitDisconnected() {
			disconnected.await()
		}
	}

	/**
	 * @param phoneFinderScope Where the phone rings, find phone tests pass the test's backgroundScope
	 *        for virtual time and so a ring left running doesn't keep the test waiting.
	 */
	private class Fixture(
		val locationProvider: FakeLocationProvider = FakeLocationProvider(),
		val ringer: FakePhoneRinger = FakePhoneRinger(),
		phoneFinderScope: CoroutineScope = CoroutineScope(SupervisorJob()),
	) {
		val dao = FakePairedWatchDao()
		val repository = PairedWatchRepository(dao)
		val presenceMonitor = FakePresenceMonitor()
		val connectionNotifier = FakeConnectionNotifier()
		val installationRepository = InstallationRepository(FakeAppConfigDao(OUR_APP_INFO.id))
		val settingsDao = FakeAppSettingsDao()
		val appSettingsRepository = AppSettingsRepository(settingsDao)
		val locationDao = FakePressedLocationDao(dao)
		val phoneFinder = PhoneFinder(ringer, loadSound = { TONE }, scope = phoneFinderScope)
		val connectionManager = WatchConnectionManager()
		val handler = WatchSessionHandler(
			connectionManager = connectionManager,
			pairedWatchRepository = repository,
			installationRepository = installationRepository,
			presenceMonitor = presenceMonitor,
			appSettingsRepository = appSettingsRepository,
			pressedLocationRepository = PressedLocationRepository(locationDao),
			locationProvider = locationProvider,
			phoneFinder = phoneFinder,
			connectionNotifier = connectionNotifier,
		)

		suspend fun enableLocationRecording() = appSettingsRepository.setLocationRecordingEnabled(true)

		suspend fun enableFindPhone(ringLength: Duration = 60.seconds, untilStopped: Boolean = false) {
			appSettingsRepository.setFindPhoneEnabled(true)
			appSettingsRepository.setFindPhoneRingLength(ringLength)
			appSettingsRepository.setFindPhoneRingUntilStopped(untilStopped)
		}

		suspend fun pair(
			address: String = ADDRESS,
			advertisedName: String = "CASIO GMW-B5000#",
			displayName: String = advertisedName,
			customModel: CustomWatchModel? = null,
			customModelIntroShown: Boolean = false,
			peripheralId: String? = null,
		): PairedWatch = PairedWatch(
			address = address,
			advertisedName = advertisedName,
			displayName = displayName,
			pairedAt = PAIRED_AT,
			customModel = customModel,
			customModelIntroShown = customModelIntroShown,
			peripheralId = peripheralId,
		).also { repository.upsert(it) }
	}

	@Test
	fun foregroundPairsRegistersSynchronizesAndRecordsResult() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(appInfo = OTHER_APP_INFO, reportedName = "My square")

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isSuccess)
		assertEquals(1, watch.appInfoWriteCount)
		assertEquals(OUR_APP_INFO, watch.appInfo)
		assertEquals(1, watch.statusRequestCount)
		assertEquals(1, watch.adjustCount)
		assertEquals(1, fixture.presenceMonitor.registered.size)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals("CASIO GMW-B5000#", stored.advertisedName)
		assertEquals("My square", stored.displayName)
		assertEquals(42, stored.platformAssociationId)
		assertNotNull(stored.lastSyncAt)
		assertNull(stored.lastSyncFailure)
		assertEquals(
			listOf("connected:My square", "syncing", "connected:My square"),
			fixture.connectionNotifier.events,
		)
	}

	@Test
	fun syncWritesTheClocksAsBeforeWhileTheWorldTimeTextIsOff() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch()

		fixture.handler.runForeground(watch)

		assertEquals(listOf<Map<Int, ClockNameOverride>?>(null), watch.adjustOverrides)
	}

	private suspend fun syncedTexts(
		vararg slots: WorldTimeSlot,
		watch: FakeConnectedWatch = FakeConnectedWatch(),
	): Map<Int, ClockNameOverride>? {
		val fixture = Fixture()
		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		slots.forEach { slot -> fixture.appSettingsRepository.changeWorldTimeSlot(slot.slot) { slot } }
		fixture.handler.runForeground(watch)
		return watch.adjustOverrides.single()
	}

	private val noText = WorldTimeSlot(1, WorldTimeTextOption.CITY_NAME)
	private suspend fun tomorrow() = FakeConnectedWatch().homeClock().getCurrentDateTime().date + DatePeriod(days = 1)
	private suspend fun dentistTomorrow() = Reminder(
		ReminderTitle("Dentist"),
		ReminderConfig(true, ReminderRecurrence.ONCE, tomorrow(), tomorrow(), emptySet()),
	)

	@Test
	fun syncWritesEachOption() = runTest {
		val sunTimes = assertNotNull(syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.SUN_TIMES)))
		assertTrue(Regex("RISE [0-9]{4}SET [0-9]{4}").matches(sunTimes.getValue(1).name))
		assertEquals(setOf(1), syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.MOON_PHASE))?.keys)
		assertEquals(
			mapOf(1 to ClockNameOverride("TRIP     1 DAY", "1D")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.DAY_COUNTER, counterTitle = "Trip", counterDate = tomorrow())),
		)
		val dentist = dentistTomorrow()
		val watch = FakeConnectedWatch().also { it.reminders = { listOf(dentist) } }
		val reminder = assertNotNull(syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.NEXT_REMINDER), watch = watch)).getValue(1)
		assertTrue(reminder.name.endsWith(" DENTIST"))
		assertEquals("1D", reminder.shortName)
		assertEquals(
			mapOf(1 to ClockNameOverride("SAM      5550142", "SAM")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.CONTACT, contactName = "Sam", contactNumber = "555-0142")),
		)
		assertEquals(
			mapOf(1 to ClockNameOverride("BUY MILK")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.OWN_TEXT, ownText = "Buy milk")),
		)
	}

	@Test
	fun changedTextsAreWrittenToAConnectedWatch() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch()

		fixture.handler.writeWorldTimeTexts(watch)
		assertEquals(0, watch.adjustCount)

		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		fixture.appSettingsRepository.changeWorldTimeSlot(1) { noText }
		fixture.appSettingsRepository.changeWorldTimeSlot(2) {
			it.copy(option = WorldTimeTextOption.OWN_TEXT, ownText = "two")
		}
		fixture.handler.writeWorldTimeTexts(watch)
		fixture.appSettingsRepository.setWorldTimeTextEnabled(false)
		fixture.handler.writeWorldTimeTexts(watch)
		fixture.handler.writeWorldTimeTexts(watch)

		assertEquals(listOf(mapOf(2 to ClockNameOverride("TWO", "TWO")), emptyMap()), watch.adjustOverrides.toList())
	}

	@Test
	fun syncWritesBothSlotsWithTheSameOptionAndTheirOwnText() = runTest {
		assertEquals(
			mapOf(1 to ClockNameOverride("ONE", "ONE"), 2 to ClockNameOverride("TWO", "TWO")),
			syncedTexts(
				WorldTimeSlot(1, WorldTimeTextOption.OWN_TEXT, ownText = "one"),
				WorldTimeSlot(2, WorldTimeTextOption.OWN_TEXT, ownText = "two"),
			),
		)
	}

	@Test
	fun syncWritesOnlyTheSlotThatIsSet() = runTest {
		assertEquals(
			mapOf(2 to ClockNameOverride("TWO", "TWO")),
			syncedTexts(noText, WorldTimeSlot(2, WorldTimeTextOption.OWN_TEXT, ownText = "two")),
		)
	}

	@Test
	fun aSlotWithNothingToShowKeepsItsCityAndLeavesTheOtherAlone() = runTest {
		val text = WorldTimeSlot(2, WorldTimeTextOption.OWN_TEXT, ownText = "two")
		listOf(
			WorldTimeTextOption.DAY_COUNTER,
			WorldTimeTextOption.NEXT_REMINDER,
			WorldTimeTextOption.CONTACT,
			WorldTimeTextOption.OWN_TEXT,
		).forEach { option ->
			assertEquals(mapOf(2 to ClockNameOverride("TWO", "TWO")), syncedTexts(WorldTimeSlot(1, option), text))
			assertEquals(emptyMap(), syncedTexts(WorldTimeSlot(1, option)))
		}
	}

	@Test
	fun failedReadsKeepTheCityAndLeaveTheOtherSlotAndTheSyncAlone() = runTest {
		val text = WorldTimeSlot(2, WorldTimeTextOption.OWN_TEXT, ownText = "two")
		val noReminders = FakeConnectedWatch().also { it.reminders = { throw IllegalStateException("no reply") } }
		val noHomeClock = FakeConnectedWatch().also { it.homeClockFailure = IllegalStateException("no reply") }

		assertEquals(
			mapOf(2 to ClockNameOverride("TWO", "TWO")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.NEXT_REMINDER), text, watch = noReminders),
		)
		assertEquals(
			mapOf(2 to ClockNameOverride("TWO", "TWO")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.SUN_TIMES), text, watch = noHomeClock),
		)
	}

	private fun sunTimesOf(city: String) = assertNotNull(
		WorldTimeText.sunTimes(WorldTimeText.sunTimesCities.single { it.cityName == city }, KotlinClock.System.now())
	)

	private fun sunSlot(slot: Int, city: String) = WorldTimeSlot(
		slot,
		WorldTimeTextOption.SUN_TIMES,
		sunTimesCityId = WorldTimeText.sunTimesCities.single { it.cityName == city }.identifier.toInt(),
	)

	@Test
	fun sunTimesAreForEachSlotsOwnCityWithoutTheHomeClock() = runTest {
		val noHomeClock = FakeConnectedWatch().also { it.homeClockFailure = IllegalStateException("no reply") }

		assertEquals(
			mapOf(1 to sunTimesOf("BANGALORE"), 2 to sunTimesOf("TOKYO")),
			syncedTexts(
				sunSlot(1, "BANGALORE"),
				sunSlot(2, "TOKYO"),
				WorldTimeSlot(3, WorldTimeTextOption.SUN_TIMES),
				watch = noHomeClock,
			),
		)
	}

	@Test
	fun aPickedCityHelpsAHomeCityWithoutAPlace() = runTest {
		fun watch() = FakeConnectedWatch().also {
			it.defaultHomeClock = HomeClock(
				HomeTimezoneData.values.first { home -> !WorldTimeText.hasSunTimes(home) },
				DstSettings(enable = false, auto = true),
			)
		}
		assertEquals(emptyMap(), syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.SUN_TIMES), watch = watch()))
		assertEquals(mapOf(1 to sunTimesOf("BANGALORE")), syncedTexts(sunSlot(1, "BANGALORE"), watch = watch()))
	}

	@Test
	fun anUnknownSunTimesCityFollowsTheHomeCity() = runTest {
		assertEquals(
			mapOf(1 to sunTimesOf("KOLKATA")),
			syncedTexts(WorldTimeSlot(1, WorldTimeTextOption.SUN_TIMES, sunTimesCityId = 29999)),
		)
	}

	@Test
	fun remindersAreReadOnceAndOnlyForTheirOption() = runTest {
		val dentist = dentistTomorrow()
		WorldTimeTextOption.entries.forEach { option ->
			val watch = FakeConnectedWatch().also { it.reminders = { listOf(dentist) } }
			syncedTexts(WorldTimeSlot(1, option), WorldTimeSlot(2, option), watch = watch)
			assertEquals(if (option == WorldTimeTextOption.NEXT_REMINDER) 1 else 0, watch.reminderReadCount, "$option")
		}
	}

	@Test
	fun syncSkipsASlotTheWatchDoesntHave() = runTest {
		val watch = FakeConnectedWatch(
			advertisedName = "CASIO UNKNOWN",
			customModel = CustomWatchModel(clockCount = 2),
		)
		assertEquals(
			mapOf(1 to ClockNameOverride("ONE", "ONE")),
			syncedTexts(
				WorldTimeSlot(1, WorldTimeTextOption.OWN_TEXT, ownText = "one"),
				WorldTimeSlot(2, WorldTimeTextOption.OWN_TEXT, ownText = "two"),
				watch = watch,
			),
		)
	}

	@Test
	fun syncWritesTheSlotsTheWatchHas() = runTest {
		val texts = (1..5).map { WorldTimeSlot(it, WorldTimeTextOption.OWN_TEXT, ownText = "text $it") }.toTypedArray()
		suspend fun writtenSlots(advertisedName: String) =
			syncedTexts(*texts, watch = FakeConnectedWatch(advertisedName = advertisedName))?.mapValues { it.value.name }

		assertEquals((1..5).associateWith { "TEXT $it" }, writtenSlots("CASIO GW-B5600"))
		assertEquals(mapOf(1 to "TEXT 1", 2 to "TEXT 2"), writtenSlots("CASIO GW-BX5600"))
		assertEquals(mapOf(1 to "TEXT 1"), writtenSlots("CASIO DW-B5600"))
	}

	@Test
	fun turningTheTextsOffPutsTheCityNamesOfEverySlotBack() = runTest {
		startKoin { modules(module { single { Log } }) }
		try {
			val fixture = Fixture()
			val demo = DemoWatch()
			val watch = Watch.demo(demo).also { it.connect() }
			val connected = KableConnectedWatch(watch)
			watch.readClocks().getOrThrow()
			suspend fun names() = (1..5).map {
				assertNotNull(demo.reply(OpCode.TIMEZONE_NAME, position = it, clockCount = 6)).copyOfRange(2, 20).toList()
			}
			fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
			(1..5).forEach { slot ->
				fixture.appSettingsRepository.changeWorldTimeSlot(slot) {
					it.copy(option = WorldTimeTextOption.OWN_TEXT, ownText = "text $slot")
				}
			}

			fixture.handler.writeWorldTimeTexts(connected)
			assertEquals((1..5).map { "TEXT $it".encodeToByteArray().copyOf(18).toList() }, names())
			fixture.appSettingsRepository.setWorldTimeTextEnabled(false)
			fixture.handler.writeWorldTimeTexts(connected)

			assertEquals(watch.clocks.value.clocks.map { assertNotNull(it).timeZone.cityNameBytes.toList() }, names())
			assertFalse(fixture.appSettingsRepository.worldTimeTextSettings().restorePending)
			watch.close()
		} finally {
			stopKoin()
		}
	}

	@Test
	fun goingBackToTheCityNamesWritesThemBackOnce() = runTest {
		val fixture = Fixture()
		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		fixture.appSettingsRepository.changeWorldTimeSlot(1) { it.copy(option = WorldTimeTextOption.CITY_NAME) }
		val watch = FakeConnectedWatch()

		fixture.handler.runForeground(watch)
		fixture.handler.runForeground(watch)

		assertEquals(listOf(emptyMap(), null), watch.adjustOverrides)
	}

	@Test
	fun turningTheWorldTimeTextOffWritesTheCityNamesBackOnce() = runTest {
		val fixture = Fixture()
		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		fixture.appSettingsRepository.setWorldTimeTextEnabled(false)
		val watch = FakeConnectedWatch()

		fixture.handler.runForeground(watch)
		fixture.handler.runForeground(watch)

		assertEquals(listOf(emptyMap(), null), watch.adjustOverrides)
		assertFalse(fixture.appSettingsRepository.worldTimeTextSettings().restorePending)
	}

	@Test
	fun turningTheTextsOffDuringASyncStillWritesTheCityNamesBack() = runTest {
		val fixture = Fixture()
		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		fixture.appSettingsRepository.changeWorldTimeSlot(2) {
			it.copy(option = WorldTimeTextOption.OWN_TEXT, ownText = "two")
		}
		fixture.appSettingsRepository.changeWorldTimeSlot(1) { noText }
		val watch = FakeConnectedWatch().also { it.adjustDuration = 2.seconds }
		launch {
			delay(1.seconds)
			fixture.appSettingsRepository.setWorldTimeTextEnabled(false)
		}

		fixture.handler.writeWorldTimeTexts(watch)
		assertTrue(fixture.appSettingsRepository.worldTimeTextSettings().restorePending)
		fixture.handler.writeWorldTimeTexts(watch)

		assertEquals(listOf(mapOf(2 to ClockNameOverride("TWO", "TWO")), emptyMap()), watch.adjustOverrides.toList())
		assertFalse(fixture.appSettingsRepository.worldTimeTextSettings().restorePending)
	}

	@Test
	fun failedSyncKeepsTheCityNamesToRestore() = runTest {
		val fixture = Fixture()
		fixture.appSettingsRepository.setWorldTimeTextEnabled(true)
		fixture.appSettingsRepository.setWorldTimeTextEnabled(false)
		val watch = FakeConnectedWatch().also { it.adjustResult = Result.failure(IllegalStateException("lost")) }

		fixture.handler.runForeground(watch)

		assertTrue(fixture.appSettingsRepository.worldTimeTextSettings().restorePending)
	}

	@Test
	fun foregroundReportsPairingFailureButStillAttemptsStatusAndSync() = runTest {
		val fixture = Fixture()
		val failure = IllegalStateException("app info unavailable")
		val watch = FakeConnectedWatch(address = null).also {
			it.queryFailure = OpCode.APP_INFO to failure
		}

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.exceptionOrNull() === failure)
		assertEquals(1, watch.statusRequestCount)
		assertEquals(1, watch.adjustCount)
		assertNull(fixture.repository.find(ADDRESS))
	}

	@Test
	fun foregroundPairsUnknownWatchWithDefaultCustomModel() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME, appInfo = OTHER_APP_INFO)

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isSuccess)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(CustomWatchModel(), stored.customModel)
		assertFalse(stored.customModelIntroShown)
		assertEquals(CustomWatchModel(), watch.modelAtAdjust)
	}

	@Test
	fun foregroundPairsKnownWatchWithoutCustomModel() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(advertisedName = "CASIO GW-BX5600", appInfo = OTHER_APP_INFO)

		fixture.handler.runForeground(watch)

		assertNull(assertNotNull(fixture.repository.find(ADDRESS)).customModel)
		assertTrue(watch.customModelsUsed.isEmpty())
		assertEquals(WatchModel.MIP_SQUARE, watch.modelAtAdjust)
	}

	@Test
	fun foregroundKeepsStoredKnownModelOfWatchPairedAgainWithoutName() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		// e.g. iOS connected to the watch without its name
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null)

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals("CASIO GW-BX5600", stored.advertisedName)
		assertNull(stored.customModel)
		assertEquals(WatchModel.MIP_SQUARE, watch.modelAtAdjust)
	}

	@Test
	fun foregroundKeepsStoredCustomModelOfWatchPairedAgainWithoutName() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null)

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(UNKNOWN_NAME, stored.advertisedName)
		assertEquals(ADJUSTED_MODEL, stored.customModel)
		assertTrue(stored.customModelIntroShown)
		assertEquals(ADJUSTED_MODEL, watch.modelAtAdjust)
	}

	@Test
	fun foregroundStoresAddressForNewWatchWithoutName() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(advertisedName = null, reportedName = null)

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(ADDRESS, stored.advertisedName)
		assertEquals(CustomWatchModel(), stored.customModel)
		assertNull(watch.advertisedName)
	}

	@Test
	fun foregroundReplacesAnotherWatchsStoredNameTheWatchConnectedWith() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		// connected without a name, with the name of another watch's row found by a stale id
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null, storedAdvertisedName = "CASIO GW-BX5600")

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(UNKNOWN_NAME, stored.advertisedName)
		assertEquals(ADJUSTED_MODEL, stored.customModel)
		assertTrue(stored.customModelIntroShown)
		assertEquals(UNKNOWN_NAME, watch.advertisedName)
		assertEquals(ADJUSTED_MODEL, watch.modelAtAdjust)
	}

	@Test
	fun foregroundDoesNotStoreAnotherWatchsNameForANewWatch() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(advertisedName = null, reportedName = null, storedAdvertisedName = "CASIO GW-BX5600")

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(ADDRESS, stored.advertisedName)
		assertEquals(CustomWatchModel(), stored.customModel)
		assertNull(watch.advertisedName)
	}

	@Test
	fun foregroundAdjustsTimeWithItsOwnStoredModelWhenPairingFails() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		// connected without a name, with the name of another watch's row found by a stale id
		val watch = FakeConnectedWatch(
			id = IOS_PERIPHERAL_ID,
			advertisedName = null,
			storedAdvertisedName = "CASIO GW-BX5600",
			appInfo = OTHER_APP_INFO,
		).also { it.ignoreAppInfoWrites = true }

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isFailure)
		assertEquals(1, watch.adjustCount)
		assertEquals(UNKNOWN_NAME, watch.advertisedName)
		assertEquals(ADJUSTED_MODEL, watch.modelAtAdjust)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(UNKNOWN_NAME, stored.advertisedName)
		assertEquals(ADJUSTED_MODEL, stored.customModel)
	}

	@Test
	fun foregroundAdjustsTimeWithItsOwnCustomModelWhenPairingFailsWithAPlatformName() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		// connected with its name, and with the custom model of another watch's row found by a stale id
		val watch = FakeConnectedWatch(
			id = IOS_PERIPHERAL_ID,
			advertisedName = UNKNOWN_NAME,
			customModel = CustomWatchModel(clockCount = 1),
			appInfo = OTHER_APP_INFO,
		).also { it.ignoreAppInfoWrites = true }

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isFailure)
		assertEquals(1, watch.adjustCount)
		assertEquals(ADJUSTED_MODEL, watch.modelAtAdjust)
	}

	/** Pairing fails before it looks up the row, so the failing lookup is the one after it. */
	private fun watchFailingToPairBeforeItsLookup() = FakeConnectedWatch(
		id = IOS_PERIPHERAL_ID,
		advertisedName = null,
		storedAdvertisedName = "CASIO GW-BX5600",
		appInfo = OTHER_APP_INFO,
	).also { it.ignoreAppInfoWrites = true }

	@Test
	fun foregroundStillAdjustsTimeWhenLookingUpTheStoredWatchFails() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
		val watch = watchFailingToPairBeforeItsLookup()
		fixture.dao.findFailure = IllegalStateException("Database closed")

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isFailure)
		assertEquals(1, watch.statusRequestCount)
		assertEquals(1, watch.adjustCount)
		// without the row nothing tells which name is right, the watch keeps the one it connected
		// with rather than falling back to the default model
		assertEquals("CASIO GW-BX5600", watch.advertisedName)
		assertEquals(WatchModel.MIP_SQUARE, watch.modelAtAdjust)
	}

	@Test
	fun foregroundIsCancelledWhileLookingUpTheStoredWatch() = runTest {
		val fixture = Fixture()
		val watch = watchFailingToPairBeforeItsLookup()
		fixture.dao.findFailure = CancellationException("Left the pairing screen")

		assertFailsWith<CancellationException> { fixture.handler.runForeground(watch) }
		assertEquals(0, watch.adjustCount)
	}

	@Test
	fun foregroundDropsAnotherWatchsStoredNameWhenTheAddressIsUnknown() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(address = null, advertisedName = null, storedAdvertisedName = "CASIO GW-BX5600")

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isFailure)
		assertEquals(1, watch.adjustCount)
		assertNull(watch.advertisedName)
		assertEquals(CustomWatchModel(), watch.modelAtAdjust)
	}

	@Test
	fun foregroundUsesStoredCustomModelBeforeAdjustingTime() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME)

		fixture.handler.runForeground(watch)

		assertEquals(listOf(ADJUSTED_MODEL), watch.customModelsUsed)
		assertEquals(ADJUSTED_MODEL, watch.modelAtAdjust)
	}

	@Test
	fun repairingKeepsAdjustedCustomModelAndIntroFlag() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		// the watch's app info was reset, so it is paired again
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME, appInfo = OTHER_APP_INFO)

		fixture.handler.runForeground(watch)

		assertEquals(1, watch.appInfoWriteCount)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(ADJUSTED_MODEL, stored.customModel)
		assertTrue(stored.customModelIntroShown)
	}

	@Test
	fun foregroundGivesExistingRowWithoutCustomModelTheDefaultWhenWatchIsUnknown() = runTest {
		val fixture = Fixture()
		// stored while the watch advertised a known name, it now advertises one skuare doesn't
		// recognise. A watch without a name keeps the stored one, see
		// foregroundKeepsStoredKnownModelOfWatchPairedAgainWithoutName
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME)

		fixture.handler.runForeground(watch)

		assertEquals(CustomWatchModel(), assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun foregroundClearsCustomModelOfWatchThatIsNowKnown() = runTest {
		val fixture = Fixture()
		// stored while GW-BX5600 wasn't recognised yet
		fixture.pair(advertisedName = "CASIO GW-BX5600", customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		val watch = FakeConnectedWatch(advertisedName = "CASIO GW-BX5600")

		fixture.handler.runForeground(watch)

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertNull(stored.customModel)
		assertFalse(stored.customModelIntroShown)
		assertTrue(watch.customModelsUsed.isEmpty())
		assertEquals(WatchModel.MIP_SQUARE, watch.modelAtAdjust)
		// the guard now refuses it too
		assertFalse(fixture.repository.updateCustomModel(ADDRESS, ADJUSTED_MODEL))
	}

	@Test
	fun backgroundClearsCustomModelOfWatchThatIsNowKnown() = runTest {
		val fixture = Fixture()
		fixture.pair(
			advertisedName = "CASIO GW-BX5600",
			displayName = "Old name",
			customModel = ADJUSTED_MODEL,
			customModelIntroShown = true,
		)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(ADDRESS) { stored ->
			FakeConnectedWatch(advertisedName = "CASIO GW-BX5600", reportedName = "New name", customModel = stored?.customModel)
				.also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(WatchModel.MIP_SQUARE, watch?.modelAtAdjust)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertNull(stored.customModel)
		// only the custom model is cleared, the rest of the row is still updated
		assertEquals("New name", stored.displayName)
		assertNotNull(stored.lastSyncAt)
		assertFalse(stored.customModelIntroShown)
	}

	@Test
	fun watchButtonSessionClearsCustomModelOfWatchThatIsNowKnown() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = "CASIO GW-BX5600", customModel = ADJUSTED_MODEL, customModelIntroShown = true)
		val watch = FakeConnectedWatch(advertisedName = "CASIO GW-BX5600", connectReason = ConnectReason.DEFAULT)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		// the app takes this watch over without running the foreground session
		assertIs<BackgroundSessionResult.OpenAppRequested>(result)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertNull(stored.customModel)
		assertFalse(stored.customModelIntroShown)
	}

	@Test
	fun watchButtonSessionGivesWatchThatIsNowUnknownTheDefaultCustomModel() = runTest {
		val fixture = Fixture()
		// stored while the watch advertised a known name
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME, connectReason = ConnectReason.DEFAULT)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		// the app takes this watch over without running the foreground session
		assertIs<BackgroundSessionResult.OpenAppRequested>(result)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(CustomWatchModel(), stored.customModel)
		assertFalse(stored.customModelIntroShown)
		// the Adjust button can store changes now
		assertTrue(fixture.repository.updateCustomModel(ADDRESS, ADJUSTED_MODEL))
	}

	@Test
	fun backgroundKeepsCustomModelOfUnknownWatch() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)

		fixture.handler.runBackground(ADDRESS) { stored ->
			FakeConnectedWatch(advertisedName = UNKNOWN_NAME, customModel = stored?.customModel)
		}

		assertEquals(ADJUSTED_MODEL, assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun foregroundKeepsDefaultModelWhenPairingFails() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(advertisedName = UNKNOWN_NAME, address = null)

		val result = fixture.handler.runForeground(watch)

		assertTrue(result.isFailure)
		assertTrue(watch.customModelsUsed.isEmpty())
		assertEquals(1, watch.adjustCount)
		assertEquals(CustomWatchModel(), watch.modelAtAdjust)
	}

	@Test
	fun backgroundConnectsWithStoredCustomModel() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(ADDRESS) { stored ->
			FakeConnectedWatch(advertisedName = UNKNOWN_NAME, customModel = stored?.customModel)
				.also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
	}

	@Test
	fun foregroundStoresPeripheralIdWhenPairing() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, appInfo = OTHER_APP_INFO)

		fixture.handler.runForeground(watch)

		assertEquals(IOS_PERIPHERAL_ID, assertNotNull(fixture.repository.find(ADDRESS)).peripheralId)
		// registered with it, iOS needs it to wait for the watch
		assertEquals(IOS_PERIPHERAL_ID, fixture.presenceMonitor.registered.single().peripheralId)
	}

	@Test
	fun foregroundStoresPeripheralIdOfWatchPairedBeforeIt() = runTest {
		val fixture = Fixture()
		fixture.pair(displayName = "Stored watch")

		fixture.handler.runForeground(FakeConnectedWatch(id = IOS_PERIPHERAL_ID))

		assertEquals(IOS_PERIPHERAL_ID, fixture.repository.find(ADDRESS)?.peripheralId)
	}

	@Test
	fun foregroundPairingClearsPeripheralIdFromAnotherWatch() = runTest {
		val fixture = Fixture()
		fixture.pair(address = OTHER_ADDRESS, peripheralId = IOS_PERIPHERAL_ID)

		fixture.handler.runForeground(FakeConnectedWatch(id = IOS_PERIPHERAL_ID))

		assertNull(assertNotNull(fixture.repository.find(OTHER_ADDRESS)).peripheralId)
		assertEquals(ADDRESS, fixture.repository.findByPeripheralId(IOS_PERIPHERAL_ID)?.address)
	}

	@Test
	fun pairingClearsPeripheralIdFromAnotherWatchBeforeStoringTheWatch() = runTest {
		val fixture = Fixture()
		fixture.pair(address = OTHER_ADDRESS, peripheralId = IOS_PERIPHERAL_ID)
		// e.g. the pairing is cancelled while the watch is stored
		fixture.dao.upsertFailure = IllegalStateException("Cancelled while storing")

		val result = fixture.handler.runForeground(FakeConnectedWatch(id = IOS_PERIPHERAL_ID))

		assertTrue(result.isFailure)
		// cleared first, so the id was never on two rows
		assertNull(assertNotNull(fixture.repository.find(OTHER_ADDRESS)).peripheralId)
	}

	@Test
	fun backgroundClearsPeripheralIdFromAnotherWatch() = runTest {
		val fixture = Fixture()
		fixture.pair()
		// e.g. a stale id of another watch, which iOS now gives this one
		fixture.pair(address = OTHER_ADDRESS, peripheralId = IOS_PERIPHERAL_ID)

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) { FakeConnectedWatch(id = IOS_PERIPHERAL_ID) }

		assertIs<BackgroundSessionResult.Synced>(result)
		assertNull(assertNotNull(fixture.repository.find(OTHER_ADDRESS)).peripheralId)
		assertEquals(ADDRESS, fixture.repository.findByPeripheralId(IOS_PERIPHERAL_ID)?.address)
	}

	@Test
	fun backgroundFindsWatchStoredWithoutPeripheralIdByAddressAndFillsItIn() = runTest {
		val fixture = Fixture()
		// stored before the peripheral id was recorded, while its advertised name was known
		fixture.pair(advertisedName = "CASIO GW-BX5600", displayName = "Stored watch")
		var storedBeforeConnecting: PairedWatch? = null

		val result = fixture.handler.runBackground(ADDRESS) { stored ->
			storedBeforeConnecting = stored
			FakeConnectedWatch(advertisedName = UNKNOWN_NAME)
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals("Stored watch", storedBeforeConnecting?.displayName)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(ADDRESS, stored.peripheralId)
		// storing the default custom model afterwards keeps the peripheral id
		assertEquals(CustomWatchModel(), stored.customModel)
	}

	@Test
	fun backgroundFindsWatchByIosPeripheralIdBeforeConnecting() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL, peripheralId = IOS_PERIPHERAL_ID)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) { stored ->
			// found before connecting, the custom model applied after connecting would hide a miss
			assertEquals(ADDRESS, stored?.address)
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = UNKNOWN_NAME, customModel = stored?.customModel)
				.also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
		assertEquals(IOS_PERIPHERAL_ID, assertNotNull(fixture.repository.find(ADDRESS)).peripheralId)
	}

	@Test
	fun backgroundUsesStoredCustomModelOfIosWatchStoredWithoutPeripheralId() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) { stored ->
			// a UUID is never an address, the row is only found once the watch says its address
			assertNull(stored)
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = UNKNOWN_NAME).also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
		assertEquals(IOS_PERIPHERAL_ID, assertNotNull(fixture.repository.find(ADDRESS)).peripheralId)
	}

	@Test
	fun backgroundGivesIosWatchConnectedWithoutNameItsStoredKnownModel() = runTest {
		val fixture = Fixture()
		// stored without a peripheral id, and iOS reconnected to the watch without its name
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) { stored ->
			assertNull(stored)
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null).also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals("CASIO GW-BX5600", watch?.advertisedName)
		assertEquals(WatchModel.MIP_SQUARE, watch?.modelAtAdjust)
		// not taken for an unrecognised watch, so no custom model is stored for it
		assertNull(assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun backgroundGivesIosWatchConnectedWithoutNameItsStoredCustomModel() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) {
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null).also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(UNKNOWN_NAME, watch?.advertisedName)
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
		assertEquals(ADJUSTED_MODEL, assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun backgroundDoesNotGiveWatchConnectedWithoutNameTheAddressStoredInItsPlace() = runTest {
		val fixture = Fixture()
		// paired without a name, pair stores the address instead
		fixture.pair(advertisedName = ADDRESS, customModel = ADJUSTED_MODEL)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) {
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null).also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertNull(watch?.advertisedName)
		// its custom model is still used
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
	}

	@Test
	fun backgroundReplacesAnotherWatchsStoredNameTheWatchConnectedWith() = runTest {
		val fixture = Fixture()
		fixture.pair(advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
		var watch: FakeConnectedWatch? = null

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) {
			// connected without a name, with the name of another watch's row found by a stale id
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = null, storedAdvertisedName = "CASIO GW-BX5600")
				.also { watch = it }
		}

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(UNKNOWN_NAME, watch?.advertisedName)
		assertEquals(ADJUSTED_MODEL, watch?.modelAtAdjust)
		assertEquals(ADJUSTED_MODEL, assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun backgroundAdjustsWithThisWatchsCustomModelNotTheOneItConnectedWith() = runTest {
		val fixture = Fixture()
		// stored while known, without a custom model
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		var watch: FakeConnectedWatch? = null

		fixture.handler.runBackground(IOS_PERIPHERAL_ID) {
			// connected with another watch's custom model, found by a stale id
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = UNKNOWN_NAME, customModel = ADJUSTED_MODEL)
				.also { watch = it }
		}

		assertEquals(CustomWatchModel(), watch?.modelAtAdjust)
		assertEquals(CustomWatchModel(), assertNotNull(fixture.repository.find(ADDRESS)).customModel)
	}

	@Test
	fun backgroundKeepsTheAdvertisedNameTheWatchConnectedWith() = runTest {
		val fixture = Fixture()
		// stored while known, the watch now advertises a name skuare doesn't recognise
		fixture.pair(advertisedName = "CASIO GW-BX5600")
		var watch: FakeConnectedWatch? = null

		fixture.handler.runBackground(IOS_PERIPHERAL_ID) {
			FakeConnectedWatch(id = IOS_PERIPHERAL_ID, advertisedName = UNKNOWN_NAME).also { watch = it }
		}

		assertEquals(UNKNOWN_NAME, watch?.advertisedName)
		assertEquals(CustomWatchModel(), watch?.modelAtAdjust)
	}

	@Test
	fun backgroundUpdatesPeripheralIdTheWatchNoLongerHas() = runTest {
		val fixture = Fixture()
		// e.g. iOS gave the watch a new UUID after the phone was restored
		fixture.pair(displayName = "Stored watch", peripheralId = "0a1b2c3d-0000-4000-8000-000000000000")

		val result = fixture.handler.runBackground(IOS_PERIPHERAL_ID) { FakeConnectedWatch(id = IOS_PERIPHERAL_ID) }

		assertIs<BackgroundSessionResult.Synced>(result)
		assertEquals(ADDRESS, fixture.repository.findByPeripheralId(IOS_PERIPHERAL_ID)?.address)
	}

	@Test
	fun backgroundDoesNotFindWatchByAnotherPeripheralId() = runTest {
		val fixture = Fixture()
		fixture.pair(displayName = "Stored watch", peripheralId = IOS_PERIPHERAL_ID)
		var called = false
		var storedBeforeConnecting: PairedWatch? = null

		fixture.handler.runBackground("0a1b2c3d-0000-4000-8000-000000000000") { stored ->
			called = true
			storedBeforeConnecting = stored
			null
		}

		assertTrue(called)
		assertNull(storedBeforeConnecting)
	}

	@Test
	fun foregroundNotifiesWithThePeripheralIdNotTheAddress() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, appInfo = OTHER_APP_INFO)

		fixture.handler.runForeground(watch)

		// name update, time sync start and finish
		assertEquals(listOf(IOS_PERIPHERAL_ID, IOS_PERIPHERAL_ID, IOS_PERIPHERAL_ID), fixture.connectionNotifier.watchIds)
	}

	@Test
	fun backgroundNotifiesWithThePeripheralIdNotTheAddress() = runTest {
		val fixture = Fixture()
		fixture.pair(peripheralId = IOS_PERIPHERAL_ID)
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, connectReason = ConnectReason.MANUAL_SYNC)

		fixture.handler.runBackground(IOS_PERIPHERAL_ID) { watch }

		// name update, time sync start and finish
		assertEquals(List(3) { IOS_PERIPHERAL_ID }, fixture.connectionNotifier.watchIds)
	}

	@Test
	fun backgroundReturnsBusyWithoutStartingSession() = runTest {
		val fixture = Fixture()
		var called = false
		var stored: PairedWatch? = null

		val result = fixture.handler.runBackground(ADDRESS) {
			called = true
			stored = it
			null
		}

		assertEquals(BackgroundSessionResult.Busy, result)
		assertTrue(called)
		assertNull(stored)
	}

	@Test
	fun backgroundSkipsWatchPairedWithAnotherInstallAndDisconnects() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(appInfo = OTHER_APP_INFO)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val skipped = assertIs<BackgroundSessionResult.Skipped>(result)
		assertTrue(skipped.reason.contains("another app"))
		assertEquals(0, watch.adjustCount)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun backgroundSkipsWatchMissingFromPairedDatabase() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch()

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val skipped = assertIs<BackgroundSessionResult.Skipped>(result)
		assertTrue(skipped.reason.contains("not paired"))
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun automaticSyncUpdatesNameRecordsSuccessAndDisconnects() = runTest {
		val fixture = Fixture()
		fixture.pair(displayName = "Old name")
		// the last sync failed, a successful one must clear it
		fixture.repository.recordSync(ADDRESS, failure = SyncFailure.TIMEOUT, errorDetail = "Timed out")
		val watch = FakeConnectedWatch(reportedName = "New name")
		var receivedStored: PairedWatch? = null

		val result = fixture.handler.runBackground(ADDRESS) { stored ->
			receivedStored = stored
			watch
		}

		val synced = assertIs<BackgroundSessionResult.Synced>(result)
		assertNull(synced.error)
		assertEquals("CASIO GMW-B5000#", receivedStored?.advertisedName)
		assertEquals(1, watch.adjustCount)
		assertEquals(1, watch.disconnectCount)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals("New name", stored.displayName)
		assertNotNull(stored.lastSyncAt)
		assertNull(stored.lastSyncFailure)
		assertNull(stored.lastSyncErrorDetail)
		assertEquals(
			listOf("connected:New name", "syncing", "connected:New name"),
			fixture.connectionNotifier.events,
		)
	}

	@Test
	fun failedTimeAdjustmentIsReturnedAndRecorded() = runTest {
		val fixture = Fixture()
		fixture.pair(displayName = "Stored watch")
		val failure = IllegalStateException("write failed")
		val watch = FakeConnectedWatch(
			connectReason = ConnectReason.MANUAL_SYNC,
			reportedName = null,
			adjustResult = Result.failure(failure),
		)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val synced = assertIs<BackgroundSessionResult.Synced>(result)
		assertTrue(synced.error === failure)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(SyncFailure.OTHER, stored.lastSyncFailure)
		assertEquals("write failed", stored.lastSyncErrorDetail)
		assertEquals(1, watch.disconnectCount)
		assertEquals(
			listOf(
				"connected:Stored watch",
				"syncing",
				"connected:Stored watch",
			),
			fixture.connectionNotifier.events,
		)
	}

	@Test
	fun watchErrorDuringTimeAdjustmentIsRecordedWithItsBytes() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(
			connectReason = ConnectReason.AUTO_SYNC,
			adjustResult = Result.failure(WatchErrorPacket("FF811D".hexToByteArray())),
		)

		fixture.handler.runBackground(ADDRESS) { watch }

		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertEquals(SyncFailure.WATCH_ERROR, stored.lastSyncFailure)
		assertEquals("FF 81 1D", stored.lastSyncErrorDetail)
	}

	@Test
	fun manualSyncCountsUnansweredTimeWriteAsSynced() = runTest {
		val fixture = Fixture()
		fixture.pair()
		// the last button press failed the same way before this fix, the error must go
		fixture.repository.recordSync(ADDRESS, failure = SyncFailure.OTHER, errorDetail = "GATT_ERROR(133)")
		val watch = FakeConnectedWatch(
			connectReason = ConnectReason.MANUAL_SYNC,
			adjustResult = Result.failure(unansweredTimeWrite()),
		)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val synced = assertIs<BackgroundSessionResult.Synced>(result)
		assertNull(synced.error)
		val stored = assertNotNull(fixture.repository.find(ADDRESS))
		assertNotNull(stored.lastSyncAt)
		assertNull(stored.lastSyncFailure)
		assertNull(stored.lastSyncErrorDetail)
	}

	@Test
	fun manualSyncStillRecordsAConnectionLostBeforeTheTimeWrite() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val lost = NotConnectedException("Disconnected")
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC, adjustResult = Result.failure(lost))

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertTrue(assertIs<BackgroundSessionResult.Synced>(result).error === lost)
		assertEquals(SyncFailure.CONNECTION_LOST, fixture.repository.find(ADDRESS)?.lastSyncFailure)
	}

	@Test
	fun autoSyncRecordsUnansweredTimeWriteAsLostConnection() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val unanswered = unansweredTimeWrite()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.AUTO_SYNC, adjustResult = Result.failure(unanswered))

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertTrue(assertIs<BackgroundSessionResult.Synced>(result).error === unanswered)
		assertEquals(SyncFailure.CONNECTION_LOST, fixture.repository.find(ADDRESS)?.lastSyncFailure)
	}

	@Test
	fun foregroundRecordsUnansweredTimeWriteAsLostConnection() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(adjustResult = Result.failure(unansweredTimeWrite()))

		fixture.handler.runForeground(watch)

		assertEquals(SyncFailure.CONNECTION_LOST, fixture.repository.find(ADDRESS)?.lastSyncFailure)
	}

	/** What the older GMW-B5000 module gives after taking the time, see [TimeWriteUnansweredException]. */
	private fun unansweredTimeWrite() = TimeWriteUnansweredException(
		IllegalStateException("OnCharacteristicWrite(characteristic=26eb002d-b012-49a8-b1f8-394fb2032b0f, status=GATT_ERROR(133))"),
	)

	@Test
	fun setupRequestKeepsWatchConnectedAndEndsItsSession() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.SETUP)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val open = assertIs<BackgroundSessionResult.OpenAppRequested>(result)
		assertTrue(open.watch === watch)
		assertEquals(0, watch.disconnectCount)
		// no session left on it, so it is Ready and the user can open it from the list
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun keptWatchIsAwaitedWithoutATimeoutOfOurOwn() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch()

		val released = async { fixture.handler.awaitReleased(watch) }
		advanceTimeBy(1.days)
		runCurrent()

		// a link lost without being reported keeps it waiting, see research/multi-watch-plan.md
		assertTrue(released.isActive)

		watch.disconnected.complete(Unit)
		released.await()
	}

	@Test
	fun backgroundSessionCountsFromConnectingUntilDisconnected() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch()
		var sessionsWhileConnecting: Set<String>? = null

		fixture.handler.runBackground(ADDRESS) {
			sessionsWhileConnecting = fixture.handler.sessionIds
			watch
		}

		assertEquals(setOf(ADDRESS), sessionsWhileConnecting)
		assertEquals(1, watch.disconnectCount)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun busyBackgroundSessionLeavesNoSession() = runTest {
		val fixture = Fixture()
		fixture.pair()

		val result = fixture.handler.runBackground(ADDRESS) { null }

		assertIs<BackgroundSessionResult.Busy>(result)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun failedBackgroundSessionLeavesNoSession() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch().apply { queryFailure = OpCode.APP_INFO to IllegalStateException("GATT error") }

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertIs<BackgroundSessionResult.Failed>(result)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun foregroundSessionCountsFromConnectingUntilPaired() = runTest {
		val fixture = Fixture()
		val watch = FakeConnectedWatch(appInfo = OTHER_APP_INFO)
		var sessionsWhileConnecting: Set<String>? = null

		val result = fixture.handler.connectForeground(ADDRESS) {
			sessionsWhileConnecting = fixture.handler.sessionIds
			watch
		}

		assertTrue(result.isSuccess)
		assertEquals(1, watch.adjustCount)
		assertEquals(setOf(ADDRESS), sessionsWhileConnecting)
		// the app keeps the watch, it is Ready once paired
		assertEquals(0, watch.disconnectCount)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun foregroundDisconnectsNewWatchThatFailedToPair() = runTest {
		val fixture = Fixture()
		// the watch ignores the app info write, so pairing fails and stores no row
		val watch = FakeConnectedWatch(appInfo = OTHER_APP_INFO).also { it.ignoreAppInfoWrites = true }

		val result = fixture.handler.connectForeground(ADDRESS) { watch }

		assertTrue(result.isFailure)
		assertNull(fixture.repository.find(ADDRESS))
		// no card to open or disconnect it from
		assertEquals(1, watch.disconnectCount)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun foregroundDisconnectsNewWatchWhenPairingIsCancelled() = runTest {
		val fixture = Fixture()
		// e.g. the search stopped or the app closed while the watch answered nothing yet
		val watch = FakeConnectedWatch().apply { blockedQuery = OpCode.APP_INFO }

		val session = launch { fixture.handler.connectForeground(ADDRESS) { watch } }
		runCurrent()
		session.cancelAndJoin()

		assertEquals(1, watch.disconnectCount)
		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun foregroundDisconnectsPairedWatchWhenPairingIsCancelled() = runTest {
		val fixture = Fixture()
		fixture.pair()
		// its card would show it Ready, though its time wasn't adjusted
		val watch = FakeConnectedWatch().apply { blockedQuery = OpCode.CONNECT_REASON }

		val session = launch { fixture.handler.connectForeground(ADDRESS) { watch } }
		runCurrent()
		session.cancelAndJoin()

		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun foregroundDisconnectsPairedWatchThatNeverReportedItsAddress() = runTest {
		val fixture = Fixture()
		fixture.pair()
		// found by its peripheral id, but the watch screens need the address
		val watch = FakeConnectedWatch(address = null)

		val result = fixture.handler.connectForeground(ADDRESS) { watch }

		assertTrue(result.isFailure)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun foregroundDisconnectsNewWatchFoundOnlyByAnotherRowsPeripheralId() = runTest {
		val fixture = Fixture()
		// iOS, a stale row of another watch still holds the peripheral id this new watch connected as
		fixture.pair(address = "D8:70:90:50:94:26", peripheralId = IOS_PERIPHERAL_ID)
		val watch = FakeConnectedWatch(id = IOS_PERIPHERAL_ID, appInfo = OTHER_APP_INFO)
			.also { it.ignoreAppInfoWrites = true }

		val result = fixture.handler.connectForeground(IOS_PERIPHERAL_ID) { watch }

		assertTrue(result.isFailure)
		// that row's card isn't this watch's
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun foregroundKeepsPairedWatchThatFailedToPairAgain() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(appInfo = OTHER_APP_INFO).also { it.ignoreAppInfoWrites = true }

		val result = fixture.handler.connectForeground(ADDRESS) { watch }

		assertTrue(result.isFailure)
		// its card shows it Ready, the user can open or disconnect it there
		assertEquals(0, watch.disconnectCount)
	}

	@Test
	fun foregroundSessionThatFailsToConnectLeavesNoSession() = runTest {
		val fixture = Fixture()

		assertFailsWith<IllegalStateException> {
			fixture.handler.connectForeground(ADDRESS) { throw IllegalStateException("Connection failed") }
		}

		assertEquals(emptySet(), fixture.handler.sessionIds)
	}

	@Test
	fun findWithFindPhoneOffOnlyDisconnects() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.FIND)

		val result = fixture.handler.runBackground(ADDRESS) { watch }
		runCurrent()

		assertEquals(BackgroundSessionResult.FoundPhone(rang = false), result)
		assertTrue(fixture.ringer.sounds.isEmpty())
		assertEquals(0, watch.adjustCount)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun findRingsForTheSetLengthAfterTheWatchIsLetGo() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone(ringLength = 90.seconds)
		val watch = FakeConnectedWatch(connectReason = ConnectReason.FIND)

		val result = fixture.handler.runBackground(ADDRESS) { watch }
		runCurrent()

		// the session is over and the watch disconnected, the phone still rings, with no time sync
		assertEquals(BackgroundSessionResult.FoundPhone(rang = true), result)
		assertEquals(1, watch.disconnectCount)
		assertEquals(0, watch.adjustCount)
		assertTrue(fixture.phoneFinder.ringing.value)
		assertContentEquals(TONE, fixture.ringer.sounds.single())

		advanceTimeBy(89.seconds)
		assertTrue(fixture.phoneFinder.ringing.value)
		advanceTimeBy(2.seconds)
		assertFalse(fixture.phoneFinder.ringing.value)
	}

	@Test
	fun findRingsAtFullVolumeUnlessTurnedOff() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone()

		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		runCurrent()
		fixture.phoneFinder.stop()
		fixture.appSettingsRepository.setFindPhoneMaxVolume(false)
		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		runCurrent()

		assertEquals(listOf(true, false), fixture.ringer.maxVolumes)
		assertEquals(listOf(true, true), fixture.ringer.vibrates)
	}

	@Test
	fun findUntilStoppedRingsUntilStopped() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone(untilStopped = true)

		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		advanceTimeBy(1.days)

		assertTrue(fixture.phoneFinder.ringing.value)
		fixture.phoneFinder.stop()
		assertFalse(fixture.phoneFinder.ringing.value)
	}

	@Test
	fun findWithAStoredLengthThatIsntPositiveRingsForAMinute() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.settingsDao.store(AppSettings(findPhoneEnabled = true, findPhoneRingSeconds = 0))

		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		advanceTimeBy(59.seconds)
		assertTrue(fixture.phoneFinder.ringing.value)
		advanceTimeBy(2.seconds)

		assertFalse(fixture.phoneFinder.ringing.value)
	}

	@Test
	fun aSecondFindWhileRingingRestartsTheTimer() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone(ringLength = 60.seconds)

		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		advanceTimeBy(40.seconds)
		fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		advanceTimeBy(40.seconds)

		// 80 s after the first press, 40 s after the second
		assertTrue(fixture.phoneFinder.ringing.value)
		assertEquals(1, fixture.ringer.sounds.size)
		advanceTimeBy(21.seconds)
		assertFalse(fixture.phoneFinder.ringing.value)
	}

	@Test
	fun findOnAPlatformThatCantRingDoesNothing() = runTest {
		val fixture = Fixture(ringer = FakePhoneRinger(isSupported = false), phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone()

		val result = fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		runCurrent()

		assertEquals(BackgroundSessionResult.FoundPhone(rang = false), result)
		assertTrue(fixture.ringer.sounds.isEmpty())
	}

	@Test
	fun findFromAWatchPairedWithAnotherAppDoesntRing() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.pair()
		fixture.enableFindPhone()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.FIND, appInfo = OTHER_APP_INFO)

		val result = fixture.handler.runBackground(ADDRESS) { watch }
		runCurrent()

		assertIs<BackgroundSessionResult.Skipped>(result)
		assertTrue(fixture.ringer.sounds.isEmpty())
	}

	@Test
	fun findFromAnUnpairedWatchDoesntRing() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.enableFindPhone()

		val result = fixture.handler.runBackground(ADDRESS) { FakeConnectedWatch(connectReason = ConnectReason.FIND) }
		runCurrent()

		assertIs<BackgroundSessionResult.Skipped>(result)
		assertTrue(fixture.ringer.sounds.isEmpty())
	}

	@Test
	fun connectingFromTheAppWithALongPressDoesntRing() = runTest {
		val fixture = Fixture(phoneFinderScope = backgroundScope)
		fixture.enableFindPhone()

		fixture.handler.runForeground(FakeConnectedWatch(connectReason = ConnectReason.FIND))
		runCurrent()

		assertTrue(fixture.ringer.sounds.isEmpty())
	}

	@Test
	fun backgroundFailureIsReturnedAndDisconnected() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val failure = IllegalStateException("read failed")
		val watch = FakeConnectedWatch().also { it.queryFailure = OpCode.APP_INFO to failure }

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		val failed = assertIs<BackgroundSessionResult.Failed>(result)
		assertEquals(failure::class, failed.error::class)
		assertEquals(failure.message, failed.error.message)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun wholeBackgroundSessionTimeoutIsReturnedAndDisconnected() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch().also { it.blockedQuery = OpCode.APP_INFO }

		val result = fixture.handler.runBackground(ADDRESS, timeout = 1.seconds) { watch }

		val failed = assertIs<BackgroundSessionResult.Failed>(result)
		assertTrue(failed.error.message?.contains("Timed out") == true)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun nestedWatchQueryTimeoutIsReturnedAndDisconnected() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch().also { it.timedOutQuery = OpCode.APP_INFO }

		val result = fixture.handler.runBackground(ADDRESS, timeout = 30.seconds) { watch }

		val failed = assertIs<BackgroundSessionResult.Failed>(result)
		assertTrue(failed.error is kotlinx.coroutines.TimeoutCancellationException)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun forgetUnregistersDeletesAndDisconnectsMatchingWatch() = runTest {
		val fixture = Fixture()
		val paired = fixture.pair()
		val watch = FakeConnectedWatch()

		fixture.handler.forget(ADDRESS, deleteLocations = false, findConnectedWatch = { watch })

		assertEquals(listOf(paired), fixture.presenceMonitor.unregistered)
		assertNull(fixture.repository.find(ADDRESS))
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun forgetDisconnectsWatchThatReportedItsAddressInAnotherCase() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(address = ADDRESS.lowercase())

		fixture.handler.forget(ADDRESS, deleteLocations = false, findConnectedWatch = { watch })

		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun forgetDoesNotDisconnectDifferentWatch() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val other = FakeConnectedWatch(address = "00:11:22:33:44:55")

		fixture.handler.forget(ADDRESS, deleteLocations = false, findConnectedWatch = { other })

		assertEquals(0, other.disconnectCount)
		assertFalse(fixture.presenceMonitor.unregistered.isEmpty())
	}

	@Test
	fun forgetLooksUpConnectedWatchAfterForgettingIt() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch()
		var foundAfterRemoval: Boolean? = null

		// a watch still connecting may only report its address meanwhile, so it is looked up last
		fixture.handler.forget(ADDRESS, deleteLocations = false, findConnectedWatch = {
			foundAfterRemoval = fixture.repository.find(ADDRESS) == null && fixture.presenceMonitor.unregistered.isNotEmpty()
			watch
		})

		assertEquals(true, foundAfterRemoval)
		assertEquals(1, watch.disconnectCount)
	}

	@Test
	fun manualSyncRecordsLocationAfterTheWatchDisconnected() = runTest {
		val fixture = Fixture()
		fixture.pair()
		fixture.enableLocationRecording()
		val answer = CompletableDeferred<Unit>()
		fixture.locationProvider.answer = answer
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)
		val before = Clock.System.now()

		val session = async { fixture.handler.runBackground(ADDRESS) { watch } }
		// the time is adjusted and the watch let go while the location read is still open
		watch.disconnected.await()
		assertEquals(1, watch.adjustCount)
		assertEquals(1, fixture.locationProvider.requestCount)
		assertTrue(fixture.locationDao.all.isEmpty())
		// the notification stops saying the watch is connected while the location is saved
		fixture.connectionNotifier.events.first { it == "saving location" }
		answer.complete(Unit)
		val result = session.await()

		val synced = assertIs<BackgroundSessionResult.Synced>(result)
		assertNull(synced.error)
		assertIs<LocationResult.Fix>(synced.location)
		val stored = fixture.locationDao.all.single()
		assertEquals(ADDRESS, stored.watchAddress)
		assertEquals("Test watch", stored.watchName)
		assertEquals(22.2793, stored.latitude)
		assertEquals(114.16281, stored.longitude)
		assertEquals(12.0, stored.accuracyMeters)
		assertTrue(stored.pressedAt in before..Clock.System.now())
		assertEquals(1, watch.disconnectCount)
		assertEquals("saving location", fixture.connectionNotifier.events.last())
	}

	@Test
	fun locationRecordingOffNeverShowsSavingLocation() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		fixture.handler.runBackground(ADDRESS) { watch }

		assertFalse("saving location" in fixture.connectionNotifier.events)
	}

	@Test
	fun manualSyncWithLocationRecordingOffDoesNotReadLocation() = runTest {
		val fixture = Fixture()
		fixture.pair()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertNull(assertIs<BackgroundSessionResult.Synced>(result).location)
		assertEquals(1, watch.adjustCount)
		assertEquals(0, fixture.locationProvider.requestCount)
		assertTrue(fixture.locationDao.all.isEmpty())
	}

	@Test
	fun autoSyncDoesNotReadLocation() = runTest {
		val fixture = Fixture()
		fixture.pair()
		fixture.enableLocationRecording()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.AUTO_SYNC)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertNull(assertIs<BackgroundSessionResult.Synced>(result).location)
		assertEquals(0, fixture.locationProvider.requestCount)
	}

	@Test
	fun unsupportedPlatformDoesNotReadLocation() = runTest {
		val fixture = Fixture(FakeLocationProvider(isSupported = false))
		fixture.pair()
		fixture.enableLocationRecording()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		fixture.handler.runBackground(ADDRESS) { watch }

		assertEquals(0, fixture.locationProvider.requestCount)
		assertEquals(1, watch.adjustCount)
	}

	@Test
	fun locationFailureKeepsTheSyncAndStoresNothing() = runTest {
		listOf(
			LocationResult.PermissionDenied,
			LocationResult.Disabled,
			LocationResult.TimedOut,
			LocationResult.Failed(IllegalStateException("no provider")),
		).forEach { failure ->
			val fixture = Fixture(FakeLocationProvider(result = failure))
			fixture.pair()
			fixture.enableLocationRecording()
			val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

			val result = fixture.handler.runBackground(ADDRESS) { watch }

			val synced = assertIs<BackgroundSessionResult.Synced>(result)
			assertNull(synced.error, "$failure")
			assertEquals(failure, synced.location)
			assertNotNull(fixture.repository.find(ADDRESS)?.lastSyncAt, "$failure")
			assertTrue(fixture.locationDao.all.isEmpty(), "$failure")
			assertEquals(1, watch.disconnectCount, "$failure")
		}
	}

	@Test
	fun locationReadThatNeverAnswersTimesOut() = runTest {
		val fixture = Fixture()
		fixture.pair()
		fixture.enableLocationRecording()
		// never completed
		fixture.locationProvider.answer = CompletableDeferred()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertEquals(LocationResult.TimedOut, assertIs<BackgroundSessionResult.Synced>(result).location)
		assertTrue(fixture.locationProvider.cancelled)
		assertTrue(fixture.locationDao.all.isEmpty())
		// 10 s after the disconnect, the session itself took no time
		assertEquals(10.seconds, testScheduler.currentTime.milliseconds)
	}

	@Test
	fun fixArrivingWithinTenSecondsOfTheDisconnectIsKeptAfterALongSession() = runTest {
		val fixture = Fixture()
		fixture.pair()
		fixture.enableLocationRecording()
		val answer = CompletableDeferred<Unit>()
		fixture.locationProvider.answer = answer
		// the read starts at the press, the session takes 30 s, the fix comes 8 s after it ended
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC).also { it.adjustDuration = 30.seconds }
		launch {
			delay(38.seconds)
			answer.complete(Unit)
		}

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertIs<LocationResult.Fix>(assertIs<BackgroundSessionResult.Synced>(result).location)
		assertFalse(fixture.locationProvider.cancelled)
		assertEquals(22.2793, fixture.locationDao.all.single().latitude)
	}

	@Test
	fun withoutAFixTenSecondsAfterTheDisconnectTheLastKnownLocationIsUsed() = runTest {
		val fixture = Fixture(FakeLocationProvider(lastKnown = GeoPoint(51.5, -0.12, accuracyMeters = 30.0)))
		fixture.pair()
		fixture.enableLocationRecording()
		val answer = CompletableDeferred<Unit>()
		fixture.locationProvider.answer = answer
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC).also { it.adjustDuration = 30.seconds }
		// 11 s after the session ended, too late
		launch {
			delay(41.seconds)
			answer.complete(Unit)
		}

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertIs<LocationResult.Fix>(assertIs<BackgroundSessionResult.Synced>(result).location)
		assertTrue(fixture.locationProvider.cancelled)
		assertEquals(40.seconds, testScheduler.currentTime.milliseconds)
		val stored = fixture.locationDao.all.single()
		assertEquals(51.5, stored.latitude)
		assertEquals(30.0, stored.accuracyMeters)
	}

	@Test
	fun platformGivingUpFallsBackToTheLastKnownLocation() = runTest {
		val fixture = Fixture(FakeLocationProvider(result = LocationResult.TimedOut, lastKnown = GeoPoint(51.5, -0.12)))
		fixture.pair()
		fixture.enableLocationRecording()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertIs<LocationResult.Fix>(assertIs<BackgroundSessionResult.Synced>(result).location)
		assertEquals(51.5, fixture.locationDao.all.single().latitude)
	}

	@Test
	fun deniedPermissionDoesNotFallBackToTheLastKnownLocation() = runTest {
		val fixture = Fixture(FakeLocationProvider(result = LocationResult.PermissionDenied, lastKnown = GeoPoint(51.5, -0.12)))
		fixture.pair()
		fixture.enableLocationRecording()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertEquals(LocationResult.PermissionDenied, assertIs<BackgroundSessionResult.Synced>(result).location)
		assertTrue(fixture.locationDao.all.isEmpty())
	}

	@Test
	fun watchPairedWithAnotherAppRecordsNoLocation() = runTest {
		val fixture = Fixture()
		fixture.pair()
		fixture.enableLocationRecording()
		val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC, appInfo = OTHER_APP_INFO)

		val result = fixture.handler.runBackground(ADDRESS) { watch }

		assertIs<BackgroundSessionResult.Skipped>(result)
		assertEquals(0, fixture.locationProvider.requestCount)
		assertTrue(fixture.locationDao.all.isEmpty())
	}

	@Test
	fun forgetDeletesLocationsOnlyWhenAsked() = runTest {
		suspend fun Fixture.recordFor(address: String) = PressedLocationRepository(locationDao).record(
			watchAddress = address,
			watchName = "Watch $address",
			pressedAt = PAIRED_AT,
			point = GeoPoint(1.0, 2.0),
		)

		val keeping = Fixture()
		keeping.pair()
		keeping.recordFor(ADDRESS)
		keeping.handler.forget(ADDRESS, deleteLocations = false, findConnectedWatch = { null })
		assertEquals(listOf(ADDRESS), keeping.locationDao.all.map(PressedLocation::watchAddress))

		val deleting = Fixture()
		deleting.pair()
		deleting.recordFor(ADDRESS)
		deleting.recordFor("00:11:22:33:44:55")
		deleting.handler.forget(ADDRESS, deleteLocations = true, findConnectedWatch = { null })
		// another watch's locations stay
		assertEquals(listOf("00:11:22:33:44:55"), deleting.locationDao.all.map(PressedLocation::watchAddress))
	}

	@Test
	fun forgettingAWatchWhileItsLocationIsReadLeavesNoLocation() = runTest {
		listOf(true, false).forEach { deleteLocations ->
			val fixture = Fixture()
			fixture.pair()
			fixture.enableLocationRecording()
			val answer = CompletableDeferred<Unit>()
			fixture.locationProvider.answer = answer
			val watch = FakeConnectedWatch(connectReason = ConnectReason.MANUAL_SYNC)

			val session = async { fixture.handler.runBackground(ADDRESS) { watch } }
			// the watch is let go, the read still runs, and the user forgets the watch meanwhile
			watch.disconnected.await()
			fixture.handler.forget(ADDRESS, deleteLocations = deleteLocations, findConnectedWatch = { null })
			answer.complete(Unit)
			session.await()

			assertTrue(fixture.locationDao.all.isEmpty(), "deleteLocations = $deleteLocations")
		}
	}

	@Test
	fun connectionsFollowTheAddressAConnectedWatchReportsLater() = runTest {
		// a Watch logs through Koin
		startKoin { modules(module { single { Log } }) }
		try {
			connectionsFollowTheReportedAddress()
		} finally {
			stopKoin()
		}
	}

	@Test
	fun aWatchLetGoIsNeverReadyAgainOnItsWayOut() = runTest {
		// a Watch logs through Koin
		startKoin { modules(module { single { Log } }) }
		try {
			val fixture = Fixture()
			val demo = fixture.connectionManager.connectDemo()
			val seen = mutableListOf<List<WatchConnection>>()
			backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { fixture.handler.connections.collect { seen += it } }
			runCurrent()
			assertEquals(ConnectionStatus.Ready, seen.last().single().status)
			seen.clear()

			fixture.connectionManager.disconnect(demo)
			runCurrent()

			// not marked as being let go and still connected, in one snapshot or the other
			assertTrue(seen.none { connections -> connections.any { it.status == ConnectionStatus.Ready } })
			assertEquals(emptyList(), seen.last())
		} finally {
			stopKoin()
		}
	}

	private suspend fun TestScope.connectionsFollowTheReportedAddress() {
		val fixture = Fixture()
		val demo = fixture.connectionManager.connectDemo()
		val seen = mutableListOf<List<WatchConnection>>()
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { fixture.handler.connections.collect { seen += it } }
		runCurrent()
		assertNull(seen.last().single().address)

		// reported partway through the session, e.g. after the app info was read
		demo._info.value = WatchInfo(address = ADDRESS)
		runCurrent()

		assertEquals(ADDRESS, seen.last().single().address)
	}
}
