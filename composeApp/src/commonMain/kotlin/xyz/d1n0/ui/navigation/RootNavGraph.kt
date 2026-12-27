package xyz.d1n0.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import org.koin.compose.koinInject
import xyz.d1n0.donation.DonationStore
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.sync.WatchOpenOutcome
import xyz.d1n0.sync.WatchOpenRequests
import xyz.d1n0.sync.WatchSessionHandler
import xyz.d1n0.ui.component.LeaveDialog
import xyz.d1n0.ui.screen.appsettings.AppSettingsScreen
import xyz.d1n0.ui.screen.donation.DonationScreen
import xyz.d1n0.ui.screen.locations.LocationsScreen
import xyz.d1n0.ui.screen.pairing.PairingScreen

/** What brings back watch screens held by [SetAsideScreens]. */
private class WatchScreens(
	val watchId: String?,
	val watch: Watch?,
	val startRoute: String?,
	val unsavedTabs: List<String>,
)

@Composable
fun RootNavGraph() {
	val rootNavHostController = rememberNavController()

	val openRequests = koinInject<WatchOpenRequests>()
	val sessionHandler = koinInject<WatchSessionHandler>()
	val donationStore = koinInject<DonationStore>()

	// the watch the watch screens are open for, see Watch.id. Kept across a reload
	var watchId by rememberSaveable { mutableStateOf<String?>(null) }

	// the tab to open the watch screens on, the one the user was on before a reload
	var watchStartRoute by rememberSaveable { mutableStateOf<String?>(null) }

	// the connection the watch screens are built for, reported by them each time they are shown,
	// also when restored. The same id may connect again meanwhile, e.g. while App settings covers
	// them, and the screens hold on to the one they started with. Null until they are shown
	var openedWatch by remember { mutableStateOf<Watch?>(null) }

	// the tabs with unsaved changes on the watch screens, as they report them. Counts only while
	// they are in the back stack, see watchScreensOpen
	var unsavedTabs by remember { mutableStateOf<List<String>>(emptyList()) }

	// the connection found for the watch the screens are being opened for, handed to them so they bind
	// to it rather than look it up again: a watch going between this and their first composition
	// would close them to the list with the screens they replaced already gone. Cleared once they
	// are shown
	var boundWatch by remember { mutableStateOf<Watch?>(null) }

	// screens with unsaved changes being replaced by another watch's, their navigation state and
	// view models saved until those have it
	val setAside = remember(rootNavHostController) {
		SetAsideScreens<WatchScreens>(
			discard = { rootNavHostController.clearBackStack(RootNavRoute.Watch.route) },
		)
	}

	// on top of the pairing screen, which stays below so back returns to the list. The same watch
	// already shown stays as it is. Another watch, e.g. a request taken just as the list left, gets
	// a new back stack entry, so no view model built for the previous watch is reused. [ready] is the
	// connection found for the watch, see boundWatch. The list takes requests only while it is on
	// top, see PairingScreen, so none lands on App settings
	val openReady = { id: String, ready: Watch ->
		val shown = rootNavHostController.currentDestination?.route == RootNavRoute.Watch.route
		if (!shown || id != watchId) {
			// the user chose to leave unsaved changes for this watch, not for the list: kept until
			// its screens have it
			val keep = setAside.onReplace(shown, unsavedTabs) {
				WatchScreens(watchId, openedWatch, watchStartRoute, unsavedTabs)
			}
			boundWatch = ready
			watchId = id
			watchStartRoute = null
			unsavedTabs = emptyList()
			// the new screens report their own, not the connection of the ones they replace
			openedWatch = null
			rootNavHostController.navigate(RootNavRoute.Watch.route) {
				popUpTo(RootNavRoute.Watch.route) {
					inclusive = true
					saveState = keep
				}
			}
		}
	}

	// a watch that isn't ready any more is not opened, the screens as they are stay. The list, which
	// marked itself as opening it, is told, see WatchOpenRequests.declined
	val onOpen: (String) -> Unit = { id ->
		val ready = sessionHandler.findReady(id)
		if (ready != null) openReady(id, ready) else openRequests.declined(id)
	}

	// the user opening a watch themselves, a request still waiting for another mustn't open it over
	// this one later
	val onOpenFromList = { id: String ->
		openRequests.cancel()
		onOpen(id)
	}

	val watchScreensOpen = {
		runCatching { rootNavHostController.getBackStackEntry(RootNavRoute.Watch.route) }.isSuccess
	}

	// opens the watch of a request from outside, e.g. a tap on the watch's notification. It may come
	// while App settings or Locations is on top, which the list's own open requests never do: back
	// to the watch screens if they are the watch asked for and still on its connection, else to the
	// list, so none stays below the watch opened
	val onCoveringScreen = {
		val route = rootNavHostController.currentDestination?.route
		route == RootNavRoute.AppSettings.route || route == RootNavRoute.Locations.route ||
			route == RootNavRoute.Donation.route
	}
	// a connection not reported yet, e.g. the screens were restored and not shown since, counts as
	// current: replacing screens that may hold unsaved changes is the worse mistake, and screens
	// built for a connection that is gone close themselves once shown, see NavBarScaffold
	val watchScreensCurrent = { id: String ->
		id == watchId && (openedWatch == null || openedWatch === sessionHandler.findReady(id))
	}
	val openFromOutside: (String) -> Unit = open@{ id ->
		// went since it was taken, e.g. while the question about leaving was open: nothing is left
		// for the request, and the screens open stay as they are, with their unsaved changes. Also
		// App settings or Locations on top, the user is left where they are rather than moved to the
		// list for a watch that can't be opened
		val ready = sessionHandler.findReady(id)
		if (ready == null) {
			openRequests.declined(id)
			return@open
		}
		if (onCoveringScreen()) {
			val backOnWatch = watchScreensCurrent(id) &&
				rootNavHostController.popBackStack(RootNavRoute.Watch.route, inclusive = false)
			if (backOnWatch) return@open
			// another watch's screens with unsaved changes go back on top, so openReady can set
			// them aside. Else back to the list
			val keep = id != watchId && unsavedTabs.isNotEmpty() && watchScreensOpen()
			val below = if (keep) RootNavRoute.Watch else RootNavRoute.Pairing
			rootNavHostController.popBackStack(below.route, inclusive = false)
		}
		// the connection found above, not looked up again after the screens on top were left: the
		// request would be lost with them gone
		openReady(id, ready)
	}
	val currentOpenFromOutside by rememberUpdatedState(openFromOutside)

	// another watch's screens with unsaved changes, asked about before they are left. The request
	// waits for the answer, a newer one replaces it
	val leaveGate = remember(openRequests, sessionHandler) {
		OpenLeaveGate(
			pendingId = { openRequests.pendingId.value },
			isReady = { sessionHandler.findReady(it) != null },
			open = { currentOpenFromOutside(it) },
		)
	}
	leaveGate.confirmId?.let { id ->
		LeaveDialog(
			unsavedTabs = unsavedTabs,
			onLeave = { leaveGate.onLeave(id) },
			onDismiss = leaveGate::onStay,
		)
	}

	// a newer request replaces the one asked about, also while it waits for its watch: the answer
	// would open the older one over it. A request handled sets the question itself, after this
	LaunchedEffect(openRequests, leaveGate) {
		openRequests.pendingId.collect { id -> if (id != null) leaveGate.drop() }
	}

	LaunchedEffect(openRequests, sessionHandler, leaveGate) {
		openRequests.handle(sessionHandler.connections) { outcome ->
			when (outcome) {
				is WatchOpenOutcome.Open -> {
					// also the same watch's screens built for an earlier connection, which are
					// replaced when App settings or Locations covers them
					val replacesScreens = outcome.watchId != watchId ||
						(onCoveringScreen() && !watchScreensCurrent(outcome.watchId))
					leaveGate.onOpen(outcome.watchId, replacesScreens, unsavedTabs, watchScreensOpen())
				}
				// only away from the screens of the watch that is gone: another watch's may hold
				// unsaved changes, App settings or Locations is none of this request's business
				is WatchOpenOutcome.ShowList -> {
					val goneWatchOpen = outcome.watchId == watchId && watchScreensOpen()
					if (goneWatchOpen) rootNavHostController.popBackStack(RootNavRoute.Pairing.route, inclusive = false)
				}
				// only ever on WatchOpenRequests.outcomes, for the list
				is WatchOpenOutcome.Declined -> Unit
			}
		}
	}

	// the screens being opened have their watch: the ones set aside for them aren't needed any more
	val onWatchShown = { shownWatch: Watch ->
		openedWatch = shownWatch
		boundWatch = null
		setAside.drop()
	}

	// back to the list, whether the watch disconnected or the user left it connected. Unless the
	// watch went before its screens had it, then back to the ones set aside for them
	val onClose: () -> Unit = {
		// nothing unsaved is left to ask about
		leaveGate.drop()
		val previous = setAside.takeBack()
		if (previous == null) {
			unsavedTabs = emptyList()
			boundWatch = null
			openedWatch = null
			rootNavHostController.popBackStack(RootNavRoute.Pairing.route, inclusive = false)
		} else {
			watchId = previous.watchId
			// the connection they are built for. They close as usual if it is gone by now
			boundWatch = previous.watch
			openedWatch = previous.watch
			watchStartRoute = previous.startRoute
			unsavedTabs = previous.unsavedTabs
			rootNavHostController.navigate(RootNavRoute.Watch.route) {
				popUpTo(RootNavRoute.Watch.route) { inclusive = true }
				restoreState = true
			}
		}
	}

	// a new back stack entry, so every watch screen view model is created again for the
	// watch's new features, e.g. after its custom model changed. Opens on the tab the user was on.
	val onReload = { currentRoute: NavBarRoute? ->
		watchStartRoute = currentRoute?.route
		rootNavHostController.navigate(RootNavRoute.Watch.route) {
			popUpTo(RootNavRoute.Watch.route) { inclusive = true }
		}
	}

	// on top of the pairing or the watch screens. A watch disconnecting meanwhile doesn't close it,
	// the watch screens go back to pairing once they're shown again
	val onOpenAppSettings = {
		rootNavHostController.navigate(RootNavRoute.AppSettings.route) { launchSingleTop = true }
	}

	// like App settings, on top of the pairing or the watch screens
	val onOpenLocations = {
		rootNavHostController.navigate(RootNavRoute.Locations.route) { launchSingleTop = true }
	}

	// like App settings, on top of the pairing or the watch screens. Null hides its menu item
	val onOpenDonation: (() -> Unit)? = if (donationStore.isSupported) {
		{ rootNavHostController.navigate(RootNavRoute.Donation.route) { launchSingleTop = true } }
	} else null

	// navigateUp never pops the start destination, a double tap on back can't empty the back stack
	val onBack: () -> Unit = { rootNavHostController.navigateUp() }

	NavHost(
		navController = rootNavHostController,
		startDestination = RootNavRoute.Pairing.route,
	) {
		composable(RootNavRoute.Pairing.route) {
			PairingScreen(
				onOpen = onOpenFromList,
				onOpenAppSettings = onOpenAppSettings,
				onOpenLocations = onOpenLocations,
				onOpenDonation = onOpenDonation,
			)
		}
		composable(RootNavRoute.Watch.route) {
			NavBarScaffold(
				watchId = watchId,
				boundWatch = boundWatch,
				startRoute = watchStartRoute,
				onClose = onClose,
				onReload = onReload,
				onWatchShown = onWatchShown,
				onUnsavedTabs = { unsavedTabs = it },
				onOpenAppSettings = onOpenAppSettings,
				onOpenLocations = onOpenLocations,
				onOpenDonation = onOpenDonation,
			)
		}
		composable(RootNavRoute.AppSettings.route) {
			AppSettingsScreen(onBack = onBack)
		}
		composable(RootNavRoute.Locations.route) {
			LocationsScreen(onBack = onBack)
		}
		composable(RootNavRoute.Donation.route) {
			DonationScreen(onBack = onBack)
		}
	}
}

