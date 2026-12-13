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
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.sync.WatchOpenOutcome
import xyz.d1n0.sync.WatchOpenRequests
import xyz.d1n0.sync.WatchSessionHandler
import xyz.d1n0.ui.screen.appsettings.AppSettingsScreen
import xyz.d1n0.ui.screen.locations.LocationsScreen
import xyz.d1n0.ui.screen.pairing.PairingScreen

@Composable
fun RootNavGraph() {
	val rootNavHostController = rememberNavController()

	val openRequests = koinInject<WatchOpenRequests>()
	val sessionHandler = koinInject<WatchSessionHandler>()

	// the watch the watch screens are open for, see Watch.id. Kept across a reload
	var watchId by rememberSaveable { mutableStateOf<String?>(null) }

	// the tab to open the watch screens on, the one the user was on before a reload
	var watchStartRoute by rememberSaveable { mutableStateOf<String?>(null) }

	// the connection the watch screens are built for, reported by them each time they are shown,
	// also when restored. The same id may connect again meanwhile, e.g. while App settings covers
	// them, and the screens hold on to the one they started with. Null until they are shown
	var openedWatch by remember { mutableStateOf<Watch?>(null) }

	// on top of the pairing screen, which stays below so back returns to the list. The same watch
	// already shown stays as it is. Another watch, e.g. a request taken just as the list left, gets
	// a new back stack entry, so no view model built for the previous watch is reused. The list
	// takes requests only while it is on top, see PairingScreen, so none lands on App settings
	val onOpen = { id: String ->
		val shown = rootNavHostController.currentDestination?.route == RootNavRoute.Watch.route
		if (!shown || id != watchId) {
			watchId = id
			watchStartRoute = null
			rootNavHostController.navigate(RootNavRoute.Watch.route) {
				popUpTo(RootNavRoute.Watch.route) { inclusive = true }
			}
		}
	}

	// a request from outside, e.g. a tap on the watch's notification. It may come while App settings
	// or Locations is on top, which the list's own open requests never do: back to the watch screens
	// if they are the watch asked for and still on its connection, else to the list, so none stays
	// below the watch opened
	val currentOnOpen by rememberUpdatedState(onOpen)
	LaunchedEffect(openRequests, sessionHandler) {
		openRequests.handle(sessionHandler.connections) { outcome ->
			val route = rootNavHostController.currentDestination?.route
			val overlay = route == RootNavRoute.AppSettings.route || route == RootNavRoute.Locations.route
			when (outcome) {
				is WatchOpenOutcome.Open -> {
					if (overlay) {
						val backOnWatch = outcome.watchId == watchId &&
							openedWatch === sessionHandler.findReady(outcome.watchId) &&
							rootNavHostController.popBackStack(RootNavRoute.Watch.route, inclusive = false)
						if (backOnWatch) return@handle
						rootNavHostController.popBackStack(RootNavRoute.Pairing.route, inclusive = false)
					}
					currentOnOpen(outcome.watchId)
				}
				// not away from another watch's screens, which may hold unsaved changes
				is WatchOpenOutcome.ShowList -> {
					val otherWatchOpen = outcome.watchId != watchId &&
						runCatching { rootNavHostController.getBackStackEntry(RootNavRoute.Watch.route) }.isSuccess
					if (!otherWatchOpen) rootNavHostController.popBackStack(RootNavRoute.Pairing.route, inclusive = false)
				}
			}
		}
	}

	// back to the list, whether the watch disconnected or the user left it connected
	val onClose: () -> Unit = {
		rootNavHostController.popBackStack(RootNavRoute.Pairing.route, inclusive = false)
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

	// navigateUp never pops the start destination, a double tap on back can't empty the back stack
	val onBack: () -> Unit = { rootNavHostController.navigateUp() }

	NavHost(
		navController = rootNavHostController,
		startDestination = RootNavRoute.Pairing.route,
	) {
		composable(RootNavRoute.Pairing.route) {
			PairingScreen(
				onOpen = onOpen,
				onOpenAppSettings = onOpenAppSettings,
				onOpenLocations = onOpenLocations,
			)
		}
		composable(RootNavRoute.Watch.route) {
			NavBarScaffold(
				watchId = watchId,
				startRoute = watchStartRoute,
				onClose = onClose,
				onReload = onReload,
				onWatchShown = { openedWatch = it },
				onOpenAppSettings = onOpenAppSettings,
				onOpenLocations = onOpenLocations,
			)
		}
		composable(RootNavRoute.AppSettings.route) {
			AppSettingsScreen(onBack = onBack)
		}
		composable(RootNavRoute.Locations.route) {
			LocationsScreen(onBack = onBack)
		}
	}
}

