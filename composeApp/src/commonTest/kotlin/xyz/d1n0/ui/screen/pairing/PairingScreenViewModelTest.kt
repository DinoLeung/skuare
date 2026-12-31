package xyz.d1n0.ui.screen.pairing

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.icerock.moko.permissions.DeniedAlwaysException
import dev.icerock.moko.permissions.DeniedException
import dev.icerock.moko.permissions.Permission
import dev.icerock.moko.permissions.PermissionState
import dev.icerock.moko.permissions.RequestCanceledException
import dev.icerock.moko.permissions.bluetooth.BLUETOOTH_CONNECT
import dev.icerock.moko.permissions.bluetooth.BLUETOOTH_SCAN
import dev.icerock.moko.permissions.notifications.REMOTE_NOTIFICATION
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.connection.WatchConnectionManager
import xyz.d1n0.data.database.FakeAppConfigDao
import xyz.d1n0.data.database.FakeAppSettingsDao
import xyz.d1n0.data.database.FakePairedWatchDao
import xyz.d1n0.data.database.FakePressedLocationDao
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.data.repository.AppSettingsRepository
import xyz.d1n0.data.repository.InstallationRepository
import xyz.d1n0.data.repository.PairedWatchRepository
import xyz.d1n0.data.repository.PressedLocationRepository
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.phone.FakeLocationProvider
import xyz.d1n0.phone.FakePhoneRinger
import xyz.d1n0.phone.PhoneFinder
import xyz.d1n0.sync.ConnectionStatus
import xyz.d1n0.sync.WatchOpenRequests
import xyz.d1n0.sync.WatchPresenceMonitor
import xyz.d1n0.sync.WatchSessionHandler
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class) // setMain, UnconfinedTestDispatcher, runCurrent, advanceTimeBy
class PairingScreenViewModelTest {
	private companion object {
		const val ADDRESS = "ED:A1:AF:D5:A2:40"
		const val OTHER_ADDRESS = "C0:FF:EE:00:00:01"
		val PAIRED_AT = Instant.parse("2026-01-01T00:00:00Z")
	}

	private class FakePresence(override val isSupported: Boolean) : WatchPresenceMonitor {
		override suspend fun register(watch: PairedWatch) = watch
		override suspend fun unregister(watch: PairedWatch) = Unit
	}

	// runTest takes its virtual time from this one, so the managers' and the view model's is the same
	private val dispatcher = UnconfinedTestDispatcher()

	// cancelled with the test: a watch kept connected holds a coroutine in it
	private val appScope = CoroutineScope(SupervisorJob() + dispatcher)

	// holds the view model like the screen does, clearing it is leaving the app
	private val viewModelStore = ViewModelStore()
	private val permissions = FakePermissions()
	private val watchDao = FakePairedWatchDao()
	private val locationDao = FakePressedLocationDao(watchDao)
	private val manager = WatchConnectionManager(scope = appScope)
	private val openRequests = WatchOpenRequests()
	private lateinit var handler: WatchSessionHandler

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(dispatcher)
	}

	@AfterTest
	fun tearDown() {
		viewModelStore.clear()
		appScope.cancel()
		stopKoin()
		Dispatchers.resetMain()
	}

	private fun viewModel(backgroundSync: Boolean = true): PairingScreenViewModel {
		val pairedWatches = PairedWatchRepository(watchDao)
		val locations = PressedLocationRepository(locationDao)
		val presence = FakePresence(backgroundSync)
		handler = WatchSessionHandler(
			connectionManager = manager,
			pairedWatchRepository = pairedWatches,
			installationRepository = InstallationRepository(FakeAppConfigDao()),
			presenceMonitor = presence,
			appSettingsRepository = AppSettingsRepository(FakeAppSettingsDao()),
			pressedLocationRepository = locations,
			locationProvider = FakeLocationProvider(),
			phoneFinder = PhoneFinder(FakePhoneRinger(), loadSound = { byteArrayOf() }, scope = appScope),
		)
		startKoin {
			modules(
				module {
					single { Log }
					single { manager }
					single { handler }
					single { pairedWatches }
					single { locations }
					single<WatchPresenceMonitor> { presence }
					single { openRequests }
				}
			)
		}
		return ViewModelProvider.create(
			viewModelStore,
			viewModelFactory {
				initializer {
					// a scan that finds nothing and doesn't end
					PairingScreenViewModel(permissions.asController(), advertisements = { MutableSharedFlow() })
				}
			},
		)[PairingScreenViewModel::class]
	}

	/** The watches the screen opened, filled while the list is shown, like PairingScreen does. */
	private val opened = mutableListOf<String>()

	private fun TestScope.show(viewModel: PairingScreenViewModel): Job {
		viewModel.onListShown()
		return backgroundScope.launch(dispatcher) { viewModel.openRequests.collect { opened += it } }
	}

	/** Connects a stand-in for a real watch, with the id Android gives it. */
	private suspend fun connect(id: String): Watch =
		manager.connectWatch(id, null) { Watch.demo(DemoWatch().apply { this.id = id }) }

	/** Runs a session on the watch, e.g. a background sync, until the result is completed. */
	private fun TestScope.sync(id: String) = CompletableDeferred<Unit>().also { done ->
		backgroundScope.launch(dispatcher) { handler.foregroundSession(id) { done.await(); null } }
	}

	private suspend fun pair(address: String) {
		watchDao.upsert(PairedWatch(address, "CASIO GW-B5600#", "CASIO GW-B5600#", PAIRED_AT))
		locationDao.insert(
			PressedLocation(
				watchAddress = address,
				watchName = "CASIO GW-B5600#",
				pressedAt = PAIRED_AT,
				latitude = 22.2793,
				longitude = 114.16281,
				accuracyMeters = 12.0,
			),
		)
	}

	private suspend fun isPaired(address: String) = watchDao.find(address) != null
	private fun hasLocations(address: String) = locationDao.all.any { it.watchAddress == address }

	// the demo watch

	@Test
	fun theDemoWatchOpensAtOnceAndIsLetGoOnceTheListIsBack() = runTest {
		val viewModel = viewModel()
		show(viewModel)

		viewModel.onEvent(PairingUiEvent.StartDemo)

		assertEquals(listOf(Watch.DEMO_ID), opened)
		assertTrue(viewModel.state.value.isOpening)
		assertNotNull(manager.find(Watch.DEMO_ID))

		viewModel.onListShown()

		assertNull(manager.find(Watch.DEMO_ID))
		assertFalse(viewModel.state.value.isOpening)
	}

	@Test
	fun theDemoWatchIsLetGoWhenNoScreenOpensIt() = runTest {
		val viewModel = viewModel()

		viewModel.onEvent(PairingUiEvent.StartDemo)
		advanceTimeBy(900.milliseconds)
		assertNotNull(manager.find(Watch.DEMO_ID))
		advanceTimeBy(1.seconds)

		// it has no card, nothing else could disconnect it
		assertNull(manager.find(Watch.DEMO_ID))
		assertFalse(viewModel.state.value.isOpening)
	}

	@Test
	fun theDemoWatchIsLetGoWhenTheAppIsLeftBeforeItOpens() = runTest {
		val viewModel = viewModel()
		viewModel.onEvent(PairingUiEvent.StartDemo)
		assertNotNull(manager.find(Watch.DEMO_ID))

		viewModelStore.clear()
		runCurrent()

		assertNull(manager.find(Watch.DEMO_ID))
	}

	@Test
	fun aDemoWatchOnItsWayToTheScreenIsKeptWhenTheListIsShown() = runTest {
		val viewModel = viewModel()
		viewModel.onEvent(PairingUiEvent.StartDemo)

		// e.g. the activity was recreated, the new list takes the request
		show(viewModel)

		assertEquals(listOf(Watch.DEMO_ID), opened)
		assertNotNull(manager.find(Watch.DEMO_ID))
	}

	@Test
	fun aSecondDemoTapKeepsTheDemoWatchBeingOpened() = runTest {
		val viewModel = viewModel()
		viewModel.onEvent(PairingUiEvent.StartDemo)
		val first = manager.find(Watch.DEMO_ID)

		viewModel.onEvent(PairingUiEvent.StartDemo)

		assertSame(first, manager.find(Watch.DEMO_ID))
	}

	// opening and disconnecting a watch

	@Test
	fun aReadyWatchOpensOnce() = runTest {
		val viewModel = viewModel()
		show(viewModel)
		connect(ADDRESS)
		connect(OTHER_ADDRESS)

		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))
		// taps while the watch screens open over the list
		viewModel.onEvent(PairingUiEvent.Open(OTHER_ADDRESS))
		viewModel.onEvent(PairingUiEvent.Disconnect(ADDRESS))
		viewModel.onEvent(PairingUiEvent.StartDemo)

		assertEquals(listOf(ADDRESS), opened)
		assertTrue(viewModel.state.value.isOpening)
		assertEquals(setOf(ADDRESS, OTHER_ADDRESS), manager.watches.value.keys)
	}

	@Test
	fun aTapThatNoScreenTakesOpensNothingLater() = runTest {
		val viewModel = viewModel()
		connect(ADDRESS)

		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))
		assertFalse(viewModel.state.value.isOpening)
		show(viewModel)

		assertEquals(emptyList(), opened)
	}

	@Test
	fun aSyncingWatchDoesNotOpenOrDisconnect() = runTest {
		val viewModel = viewModel()
		show(viewModel)
		connect(ADDRESS)
		val sync = sync(ADDRESS)
		assertEquals(ConnectionStatus.Syncing, viewModel.state.value.connections.single().status)

		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))
		viewModel.onEvent(PairingUiEvent.Disconnect(ADDRESS))
		assertEquals(emptyList(), opened)
		assertNotNull(manager.find(ADDRESS))

		sync.complete(Unit)
		assertEquals(ConnectionStatus.Ready, viewModel.state.value.connections.single().status)
		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))
		assertEquals(listOf(ADDRESS), opened)
	}

	@Test
	fun disconnectLetsOnlyThatWatchGo() = runTest {
		val viewModel = viewModel()
		connect(ADDRESS)
		connect(OTHER_ADDRESS)

		viewModel.onEvent(PairingUiEvent.Disconnect(ADDRESS))

		assertEquals(setOf(OTHER_ADDRESS), manager.watches.value.keys)
		assertEquals(listOf(OTHER_ADDRESS), viewModel.state.value.connections.map { it.id })
	}

	@Test
	fun aWatchOpenedFromANotificationBlocksTheListUntilItIsDeclined() = runTest {
		val viewModel = viewModel()
		show(viewModel)
		connect(ADDRESS)
		backgroundScope.launch(dispatcher) { openRequests.handle(handler.connections) {} }

		openRequests.request(ADDRESS)
		assertTrue(viewModel.state.value.isOpening)

		// the watch went before its screens opened
		openRequests.declined(ADDRESS)
		assertFalse(viewModel.state.value.isOpening)
	}

	// the search

	@Test
	fun disconnectStopsTheSearch() = runTest {
		val viewModel = viewModel()
		connect(ADDRESS)
		viewModel.onEvent(PairingUiEvent.Search)
		assertTrue(viewModel.state.value.isSearching)

		viewModel.onEvent(PairingUiEvent.Disconnect(ADDRESS))

		assertFalse(viewModel.state.value.isSearching)
	}

	@Test
	fun forgettingAConnectedWatchStopsTheSearch() = runTest {
		val viewModel = viewModel()
		pair(ADDRESS)
		connect(ADDRESS)
		viewModel.onEvent(PairingUiEvent.Search)
		assertTrue(viewModel.state.value.isSearching)

		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = false))

		assertFalse(viewModel.state.value.isSearching)
	}

	@Test
	fun forgettingAWatchThatIsNotConnectedKeepsSearching() = runTest {
		val viewModel = viewModel()
		pair(ADDRESS)
		viewModel.onEvent(PairingUiEvent.Search)
		assertTrue(viewModel.state.value.isSearching)

		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = false))

		assertFalse(isPaired(ADDRESS))
		assertTrue(viewModel.state.value.isSearching)
	}

	// forgetting a watch

	@Test
	fun forgettingAWatchKeepsItsLocationsUnlessAsked() = runTest {
		val viewModel = viewModel()
		pair(ADDRESS)
		pair(OTHER_ADDRESS)

		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = false))
		assertEquals(listOf(OTHER_ADDRESS), viewModel.state.value.pairedWatches.map { it.address })
		assertTrue(hasLocations(ADDRESS))

		viewModel.onEvent(PairingUiEvent.Forget(OTHER_ADDRESS, deleteLocations = true))
		assertEquals(emptyList(), viewModel.state.value.pairedWatches)
		assertEquals(mapOf(ADDRESS to 1), viewModel.state.value.locationCounts)
	}

	@Test
	fun aWatchCanBeForgottenWhileItSyncs() = runTest {
		val viewModel = viewModel()
		pair(ADDRESS)
		connect(ADDRESS)
		sync(ADDRESS)

		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = true))

		assertFalse(isPaired(ADDRESS))
		assertFalse(hasLocations(ADDRESS))
	}

	@Test
	fun aWatchForgottenWhileItOpensIsForgottenOnceTheListIsBack() = runTest {
		val viewModel = viewModel()
		show(viewModel)
		pair(ADDRESS)
		connect(ADDRESS)
		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))

		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = true))
		assertTrue(isPaired(ADDRESS))

		viewModel.onListShown()
		assertFalse(isPaired(ADDRESS))
		assertFalse(hasLocations(ADDRESS))
	}

	@Test
	fun aWatchForgottenWhileItOpensIsForgottenWhenTheAppIsLeft() = runTest {
		val viewModel = viewModel()
		show(viewModel)
		pair(ADDRESS)
		connect(ADDRESS)
		viewModel.onEvent(PairingUiEvent.Open(ADDRESS))
		viewModel.onEvent(PairingUiEvent.Forget(ADDRESS, deleteLocations = true))

		viewModelStore.clear()
		runCurrent()

		assertFalse(isPaired(ADDRESS))
		assertFalse(hasLocations(ADDRESS))
	}

	// the permissions

	@Test
	fun asksForBluetoothThenNotifications() = runTest {
		val viewModel = viewModel()

		viewModel.onEvent(PairingUiEvent.RequestPermissions)

		assertEquals(
			listOf(Permission.BLUETOOTH_SCAN, Permission.BLUETOOTH_CONNECT, Permission.REMOTE_NOTIFICATION),
			permissions.prompted,
		)
		assertTrue(viewModel.state.value.isPermissionGranted)
	}

	@Test
	fun aDeniedPromptIsNotShownAgain() = runTest {
		permissions.refusals[Permission.BLUETOOTH_SCAN] = DeniedException(Permission.BLUETOOTH_SCAN)
		val viewModel = viewModel()

		viewModel.onEvent(PairingUiEvent.RequestPermissions)
		assertEquals(PermissionState.Denied, viewModel.state.value.scanPermissionState)
		// a closed prompt resumes the screen
		viewModel.onEvent(PairingUiEvent.RequestPermissions)

		// Android asks for both Bluetooth permissions with one prompt, so not for the second one either
		assertEquals(listOf(Permission.BLUETOOTH_SCAN, Permission.REMOTE_NOTIFICATION), permissions.prompted)
		assertFalse(viewModel.state.value.isPermissionGranted)
	}

	@Test
	fun permissionsAllowedInTheSettingsCountOnceTheListIsBack() = runTest {
		permissions[Permission.BLUETOOTH_SCAN] = PermissionState.DeniedAlways
		val viewModel = viewModel()

		viewModel.onEvent(PairingUiEvent.RequestPermissions)
		// the system shows no prompt for it any more
		assertFalse(Permission.BLUETOOTH_SCAN in permissions.prompted)
		assertEquals(PermissionState.DeniedAlways, viewModel.state.value.scanPermissionState)

		permissions[Permission.BLUETOOTH_SCAN] = PermissionState.Granted
		permissions[Permission.BLUETOOTH_CONNECT] = PermissionState.Granted
		viewModel.onEvent(PairingUiEvent.RequestPermissions)

		assertTrue(viewModel.state.value.isPermissionGranted)
	}

	@Test
	fun tellsAPromptDeniedForGoodFromOneThatWasClosed() = runTest {
		permissions[Permission.BLUETOOTH_SCAN] = PermissionState.Granted
		permissions.refusals[Permission.BLUETOOTH_CONNECT] = DeniedAlwaysException(Permission.BLUETOOTH_CONNECT)
		val denied = viewModel()
		denied.onEvent(PairingUiEvent.RequestPermissions)
		assertEquals(PermissionState.DeniedAlways, denied.state.value.connectPermissionState)

		// the app opened again
		viewModelStore.clear()
		stopKoin()
		permissions.refusals[Permission.BLUETOOTH_CONNECT] = RequestCanceledException(Permission.BLUETOOTH_CONNECT)
		val closed = viewModel()
		closed.onEvent(PairingUiEvent.RequestPermissions)
		assertEquals(PermissionState.NotDetermined, closed.state.value.connectPermissionState)
	}

	@Test
	fun notificationsAreNotAskedForWithoutBackgroundSync() = runTest {
		viewModel(backgroundSync = false).onEvent(PairingUiEvent.RequestPermissions)

		assertFalse(Permission.REMOTE_NOTIFICATION in permissions.prompted)
	}

	@Test
	fun notificationsDeniedForGoodAreNotAskedForAgain() = runTest {
		permissions[Permission.REMOTE_NOTIFICATION] = PermissionState.DeniedAlways

		viewModel().onEvent(PairingUiEvent.RequestPermissions)

		assertFalse(Permission.REMOTE_NOTIFICATION in permissions.prompted)
	}
}
