package xyz.d1n0.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.sharp.ArrowBack
import androidx.compose.material.icons.sharp.Build
import androidx.compose.material.icons.sharp.LinkOff
import androidx.compose.material.icons.sharp.MoreVert
import androidx.compose.material.icons.sharp.Place
import androidx.compose.material.icons.sharp.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.ParametersDefinition
import org.koin.core.parameter.parametersOf
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.sync.WatchSessionHandler
import xyz.d1n0.resources.*
import xyz.d1n0.ui.component.CustomWatchModelDialog
import xyz.d1n0.ui.component.CustomWatchModelIntroDialog
import xyz.d1n0.ui.component.DisconnectDialog
import xyz.d1n0.ui.component.LeaveDialog
import xyz.d1n0.ui.component.SaveFab
import xyz.d1n0.ui.component.WatchErrorDialog
import xyz.d1n0.ui.screen.alarms.AlarmsScreenViewModel
import xyz.d1n0.ui.screen.timezones.TimezonesScreenViewModel
import xyz.d1n0.ui.screen.reminders.RemindersScreenViewModel
import xyz.d1n0.ui.screen.settings.SettingsScreenViewModel
import xyz.d1n0.ui.screen.timer.TimerScreenViewModel

/**
 * @param watchId [xyz.d1n0.kasio.model.Watch.id] of the watch to show. [onClose] is called
 *        instead if it isn't [xyz.d1n0.sync.ConnectionStatus.Ready].
 * @param boundWatch The connection the screens are being opened for, found when they were asked
 *        for. Used instead of looking [watchId] up again, which may be gone by now: they would close
 *        with the screens they replaced already left. Null for screens shown again or restored.
 * @param startRoute Route of the tab to open on, e.g. the one the user was on before a reload.
 *        Timezones if null or the watch has no such tab.
 * @param onClose Back to the paired watch list, after the watch disconnected or when the user
 *        leaves it connected.
 * @param onReload Rebuilds the watch screens, with the route of the tab the user is on.
 * @param onWatchShown Called with the connection these screens are built for each time they are
 *        shown with its watch still there, also when restored or shown again. That is the one their
 *        view models hold, not necessarily the one connected for the id now.
 * @param onUnsavedTabs Called with the names of the tabs with unsaved changes whenever they change,
 *        for a request to open another watch to ask before it discards them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavBarScaffold(
	watchId: String?,
	boundWatch: Watch?,
	startRoute: String?,
	onClose: () -> Unit,
	onReload: (NavBarRoute?) -> Unit,
	onWatchShown: (Watch) -> Unit,
	onUnsavedTabs: (List<String>) -> Unit,
	onOpenAppSettings: () -> Unit,
	onOpenLocations: () -> Unit,
) {
	val sessionHandler = koinInject<WatchSessionHandler>()
	// gone e.g. when it disconnected while App settings covered these screens, or when the app is
	// restored after its process was stopped. Found then only if something connected it again
	// meanwhile, e.g. background sync: a session still running on it keeps it from Ready, the user
	// opens it from the list once it is
	val watch = remember(watchId) {
		boundWatch?.takeIf { it.id == watchId } ?: watchId?.let(sessionHandler::findReady)
	}
	if (watch == null) {
		LaunchedEffect(Unit) { onClose() }
		return
	}
	// the view models are built for this watch, see uiModule. Only read when one is created
	val watchParameters: ParametersDefinition = { parametersOf(watch) }

	val viewModel = koinViewModel<NavBarViewModel>(parameters = watchParameters)
	// not for a watch gone already, onClose follows below
	LaunchedEffect(viewModel) { if (!viewModel.isGone) onWatchShown(viewModel.watch) }

	// Screen view models are scoped here rather than to each tab's back stack entry,
	// so pending changes survive switching tabs and can be saved from the shared FAB
	val timezonesViewModel = koinViewModel<TimezonesScreenViewModel>(parameters = watchParameters)
	val alarmsViewModel = koinViewModel<AlarmsScreenViewModel>(parameters = watchParameters)
	val timerViewModel = koinViewModel<TimerScreenViewModel>(parameters = watchParameters)
	val remindersViewModel = koinViewModel<RemindersScreenViewModel>(parameters = watchParameters)
	val settingsViewModel = koinViewModel<SettingsScreenViewModel>(parameters = watchParameters)

	val navBarItems = viewModel.navBarItems
	val advertisedName by viewModel.watchName.collectAsStateWithLifecycle()
	val watchName = when {
		viewModel.isDemo -> stringResource(Res.string.nav_demo_watch)
		else -> advertisedName ?: stringResource(Res.string.nav_this_watch)
	}
	// only screens with a tab, so a hidden screen is never saved
	val saveableScreens: Map<NavBarRoute, SaveableScreen> = mapOf(
		NavBarRoute.Timezones to timezonesViewModel,
		NavBarRoute.Alarms to alarmsViewModel,
		NavBarRoute.Timer to timerViewModel,
		NavBarRoute.Reminders to remindersViewModel,
		NavBarRoute.Settings to settingsViewModel,
	).filterKeys { route -> navBarItems.any { it.route == route } }
	val saveStates = saveableScreens.mapValues { (_, screen) ->
		screen.saveState.collectAsStateWithLifecycle().value
	}
	val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
	val isLoading = isSaving || saveStates.values.any { it.isLoading }

	val startDestination = navBarItems.find { it.route.route == startRoute }?.route
		?: NavBarRoute.Timezones
	val navHostController = rememberNavController()
	val navBackStackEntry by navHostController.currentBackStackEntryAsState()
	val currentBottomNavBarRoute by remember(navBackStackEntry) {
		derivedStateOf {
			navBackStackEntry?.destination?.route?.let { route ->
				navBarItems.find { it.route.route == route }?.route
			}
		}
	}

	val watchConnectionState = viewModel.watchState.collectAsStateWithLifecycle()

	LaunchedEffect(viewModel.disconnectEvents) {
		// disconnectEvents drops a disconnect nobody collected, e.g. while App settings covered
		// these screens, so the state is checked when they're shown again
		val onGone = {
			// read now, not from the composition this effect started in
			viewModel.onWatchLost(saveableScreens.values.any { it.saveState.value.hasUpdates })
			onClose()
		}
		if (viewModel.isGone) onGone()
		else viewModel.disconnectEvents.collect { onGone() }
	}

	LaunchedEffect(viewModel.reloadEvents) {
		viewModel.reloadEvents.collect {
			val route = navHostController.currentDestination?.route
			onReload(navBarItems.find { it.route.route == route }?.route)
		}
	}

	val customModel by viewModel.customModel.collectAsStateWithLifecycle()
	val showCustomModelIntro by viewModel.showCustomModelIntro.collectAsStateWithLifecycle()
	var showCustomModelDialog by remember { mutableStateOf(false) }
	// only when opened from the watch error dialog, see NavBarViewModel.saveCustomModel
	var customModelDisconnectsOnSave by remember { mutableStateOf(false) }
	val openCustomModelDialog = { disconnectsOnSave: Boolean ->
		customModelDisconnectsOnSave = disconnectsOnSave
		showCustomModelDialog = true
	}

	if (showCustomModelIntro) {
		CustomWatchModelIntroDialog(
			watchName = watchName,
			onAdjust = {
				viewModel.dismissCustomModelIntro()
				openCustomModelDialog(false)
			},
			onLater = viewModel::dismissCustomModelIntro,
		)
	}

	// in tab order, for the disconnect dialog
	val unsavedTabs = navBarItems
		.filter { saveStates[it.route]?.hasUpdates == true }
		.map { stringResource(it.title) }
	// nor the unsaved tabs of a watch gone already: screens set aside for this one may be back by
	// now, and these would replace what those hold
	LaunchedEffect(unsavedTabs) { if (!viewModel.isGone) onUnsavedTabs(unsavedTabs) }
	var showDisconnectDialog by remember { mutableStateOf(false) }

	// asks first if that would discard unsaved changes
	val onDisconnectClick: () -> Unit = {
		if (unsavedTabs.isEmpty()) viewModel.disconnect() else showDisconnectDialog = true
	}

	val watchError by viewModel.watchError.collectAsStateWithLifecycle()
	watchError?.let { error ->
		WatchErrorDialog(
			error = error,
			onAdjustFeatures = customModel?.let {
				{
					viewModel.dismissWatchError()
					openCustomModelDialog(true)
				}
			},
			onDisconnect = {
				viewModel.dismissWatchError()
				onDisconnectClick()
			},
			onDismiss = viewModel::dismissWatchError,
		)
	}

	customModel?.takeIf { showCustomModelDialog }?.let { model ->
		CustomWatchModelDialog(
			watchName = watchName,
			initial = model,
			hasUnsavedChanges = saveStates.values.any { it.hasUpdates },
			disconnectsOnSave = customModelDisconnectsOnSave,
			onSave = {
				showCustomModelDialog = false
				viewModel.saveCustomModel(it, disconnect = customModelDisconnectsOnSave)
			},
			onDismiss = { showCustomModelDialog = false },
		)
	}

	if (showDisconnectDialog) {
		DisconnectDialog(
			unsavedTabs = unsavedTabs,
			onDisconnect = {
				showDisconnectDialog = false
				viewModel.disconnect()
			},
			onDismiss = { showDisconnectDialog = false },
		)
	}

	var showLeaveDialog by remember { mutableStateOf(false) }
	if (showLeaveDialog) {
		LeaveDialog(
			unsavedTabs = unsavedTabs,
			onLeave = {
				showLeaveDialog = false
				onClose()
			},
			onDismiss = { showLeaveDialog = false },
		)
	}

	// back leaves the watch connected. The demo watch has no card to open it again from, so back
	// disconnects it. Leaving mid-save could leave a write session half done, so back does nothing
	// then, like the disabled back button
	val onBack: () -> Unit = {
		when {
			isSaving -> Unit
			viewModel.isDemo -> onDisconnectClick()
			unsavedTabs.isEmpty() -> onClose()
			else -> showLeaveDialog = true
		}
	}
	// only while these screens are on top: not while App settings or Locations comes in over them,
	// nor while they leave, a back then is the root NavHost's. Nor while they come in, back goes
	// straight to the list then: nothing is unsaved yet, and a demo watch left connected is let go
	// once the list is shown, see PairingScreenViewModel.onListShown
	val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
	// the tabs' NavHost never has a tab to go back from, see onItemClick: it keeps a single tab in
	// its back stack, so back from any tab ends up here
	NavigationBackHandler(
		state = rememberNavigationEventState(NavigationEventInfo.None),
		isBackEnabled = lifecycleState.isAtLeast(Lifecycle.State.RESUMED),
		onBackCompleted = onBack,
	)

	val snackbarHostState = remember { SnackbarHostState() }
	val saveFailed by viewModel.saveFailed.collectAsStateWithLifecycle()
	val saveFailedMessage = stringResource(Res.string.common_save_failed)
	LaunchedEffect(saveFailed) {
		if (saveFailed) {
			snackbarHostState.showSnackbar(saveFailedMessage)
			viewModel.dismissSaveFailure()
		}
	}

	Scaffold(
		snackbarHost = { SnackbarHost(snackbarHostState) },
		topBar = {
			TopAppBar(
				title = {
					val tab = navBarItems.find { it.route == currentBottomNavBarRoute }
					Text(stringResource(tab?.title ?: Res.string.app_name))
				},
				navigationIcon = {
					IconButton(onClick = onBack, enabled = !isSaving && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
						Icon(Icons.AutoMirrored.Sharp.ArrowBack, contentDescription = stringResource(Res.string.watch_back))
					}
				},
				actions = {
					IconButton(
						onClick = onDisconnectClick,
						// disconnecting mid-save could leave a write session half done
						enabled = !isSaving && watchConnectionState.value is ConnectionState.Connected,
					) {
						Icon(Icons.Sharp.LinkOff, contentDescription = stringResource(Res.string.common_disconnect))
					}
					IconButton(onClick = onOpenLocations) {
						Icon(Icons.Sharp.Place, contentDescription = stringResource(Res.string.locations_title))
					}
					// the rarely used ones go in the menu, so the bar has as many icons on every watch and
					// leaves room for the tab's title
					var menuExpanded by remember { mutableStateOf(false) }
					// the box anchors the menu to the button
					Box {
						IconButton(onClick = { menuExpanded = true }) {
							Icon(Icons.Sharp.MoreVert, contentDescription = stringResource(Res.string.common_more_options))
						}
						DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
							if (customModel != null) {
								DropdownMenuItem(
									text = { Text(stringResource(Res.string.nav_adjust_watch_features)) },
									leadingIcon = { Icon(Icons.Sharp.Build, contentDescription = null) },
									onClick = {
										menuExpanded = false
										openCustomModelDialog(false)
									},
									enabled = !isSaving && watchConnectionState.value is ConnectionState.Connected,
								)
							}
							DropdownMenuItem(
								text = { Text(stringResource(Res.string.app_settings_title)) },
								leadingIcon = { Icon(Icons.Sharp.Settings, contentDescription = null) },
								onClick = {
									menuExpanded = false
									onOpenAppSettings()
								},
							)
						}
					}
				},
			)
		},
		bottomBar = {
			AnimatedVisibility(
				visible = currentBottomNavBarRoute != null,
				enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }),
				exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight })
			) {
				NavBar(
					items = navBarItems,
					currentRoute = currentBottomNavBarRoute,
					unsavedRoutes = saveStates.filterValues { it.hasUpdates }.keys,
					onItemClick = { item ->
						// the tab already shown: nothing to open, and navigating would replay its enter
						// animation
						if (item.route != currentBottomNavBarRoute) {
							navHostController.navigate(item.route.route) {
								// the tab left is replaced, never kept below: the tabs' NavHost would
								// take back to it, but back leaves the watch from every tab
								navHostController.currentDestination?.route?.let {
									popUpTo(it) { inclusive = true }
								}
								launchSingleTop = true
							}
						}
					},
				)
			}
		},
		floatingActionButton = {
			SaveFab(
				visible = isSaving == false &&
					watchConnectionState.value is ConnectionState.Connected &&
					saveStates.values.any { it.canSave },
				onClick = { viewModel.saveAll(saveableScreens.values) },
			)
		},
	) { scaffoldPadding ->
		Box(
			modifier = Modifier
				.fillMaxSize()
				.padding(scaffoldPadding)
				.consumeWindowInsets(scaffoldPadding)
				.imePadding()
		) {
			if (watchConnectionState.value is ConnectionState.Connected)
				NavGraph(
					navHostController = navHostController,
					startDestination = startDestination,
					timezonesViewModel = timezonesViewModel,
					alarmsViewModel = alarmsViewModel,
					timerViewModel = timerViewModel,
					remindersViewModel = remindersViewModel,
					settingsViewModel = settingsViewModel,
				)

			AnimatedVisibility(
				visible = isLoading,
				enter = fadeIn(),
				exit = fadeOut(),
				modifier = Modifier
					.align(Alignment.TopCenter)
					.fillMaxWidth(),
			) {
				LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
			}
		}
	}
}
