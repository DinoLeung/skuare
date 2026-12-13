package xyz.d1n0.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import xyz.d1n0.ui.screen.appsettings.AppSettingsScreen
import xyz.d1n0.ui.screen.locations.LocationsScreen
import xyz.d1n0.ui.screen.pairing.PairingScreen

@Composable
fun RootNavGraph() {
	val rootNavHostController = rememberNavController()

	// the watch the watch screens are open for, see Watch.id. Kept across a reload
	var watchId by rememberSaveable { mutableStateOf<String?>(null) }

	// the tab to open the watch screens on, the one the user was on before a reload
	var watchStartRoute by rememberSaveable { mutableStateOf<String?>(null) }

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

