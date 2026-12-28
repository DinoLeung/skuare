package xyz.d1n0.ui.screen.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.permissions.PermissionState
import dev.icerock.moko.permissions.compose.BindEffect
import dev.icerock.moko.permissions.compose.rememberPermissionsControllerFactory
import androidx.compose.ui.tooling.preview.Preview
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import xyz.d1n0.ui.navigation.LostChangesNotice
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.sync.ConnectionStatus
import xyz.d1n0.sync.WatchConnection
import xyz.d1n0.sync.connectionIn
import xyz.d1n0.ui.component.PairedWatchCard
import xyz.d1n0.ui.component.appVersion
import xyz.d1n0.ui.text.userMessage
import kotlin.time.Instant
import xyz.d1n0.ui.theme.SkuareTheme
import org.koin.compose.koinInject
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import xyz.d1n0.resources.*

@Composable
fun PairingScreen(
	onOpen: (watchId: String) -> Unit,
	onOpenAppSettings: () -> Unit,
	onOpenLocations: () -> Unit,
) {
	val permissionsControllerFactory = rememberPermissionsControllerFactory()
	val permissionsController =
		remember(permissionsControllerFactory) { permissionsControllerFactory.createPermissionsController() }
	val viewModel = koinViewModel<PairingScreenViewModel>(
		parameters = { parametersOf(permissionsController) }
	)
	val state by viewModel.state.collectAsStateWithLifecycle()
	// this composition's onOpen, the view model outlives the one it was created in
	val currentOnOpen by rememberUpdatedState(onOpen)
	val lifecycleOwner = LocalLifecycleOwner.current
	// only while the list is the screen on top: one animating away, e.g. to App settings, would open
	// the watch screens over it. A request meanwhile waits, or is dropped, see openRequests. Each
	// time it is on top again, e.g. back from the watch screens or App settings, or the app coming
	// back to the front, onListShown runs, and onListHidden once it isn't on top anymore
	LaunchedEffect(viewModel, lifecycleOwner) {
		lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			try {
				// shown as it starts to receive, so an Open tap enabled by it finds a receiver
				viewModel.openRequests.onStart { viewModel.onListShown() }.collect { currentOnOpen(it) }
			} finally {
				viewModel.onListHidden()
			}
		}
	}
	val snackbarHostState = remember { SnackbarHostState() }
	val connectError = state.connectError
	val connectErrorMessage = connectError?.let { stringResource(Res.string.pairing_connect_failed, it.userMessage) }
	// a failed connect or pairing, which would otherwise only be logged. A later one replaces it
	LaunchedEffect(connectError) {
		if (connectError != null && connectErrorMessage != null) {
			// not when cancelled: the list leaving the screen, e.g. rotated, shows it again. Opening
			// the watch screens clears it, see PairingScreenViewModel.onOpening
			snackbarHostState.showSnackbar(connectErrorMessage)
			viewModel.onEvent(PairingUiEvent.ConnectErrorShown(connectError))
		}
	}
	// a disconnect closes the watch screens before they can say what was lost
	val lostChangesNotice = koinInject<LostChangesNotice>()
	val hasLostChanges by lostChangesNotice.pending.collectAsStateWithLifecycle()
	val lostChangesMessage = stringResource(Res.string.common_save_failed)
	LaunchedEffect(hasLostChanges) {
		if (hasLostChanges) {
			snackbarHostState.showSnackbar(lostChangesMessage)
			lostChangesNotice.dismiss()
		}
	}
	val scope = rememberCoroutineScope()
	val watchPicker = rememberWatchPicker(
		onPicked = { viewModel.onEvent(PairingUiEvent.Connect(it)) },
		onNoWatchFound = {
			// long, it says what to do on the watch
			scope.launch {
				snackbarHostState.showSnackbar(getString(Res.string.pairing_no_watch_found), duration = SnackbarDuration.Long)
			}
		},
	)

	BindEffect(viewModel.permissionsController)
	LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
		viewModel.onEvent(PairingUiEvent.RequestPermissions)
	}

	PairingScreenContent(
		state = state,
		snackbarHostState = snackbarHostState,
		onEvent = { event ->
			// platforms with a watch picker show it instead of searching, not while the watch screens
			// open, see PairingUiState.isOpening. Read now, a tap may come before the next frame
			if (event == PairingUiEvent.Search && watchPicker != null) {
				if (!viewModel.state.value.isOpening) watchPicker()
			} else viewModel.onEvent(event)
		},
		onOpenSettings = viewModel.permissionsController::openAppSettings,
		onOpenAppSettings = onOpenAppSettings,
		onOpenLocations = onOpenLocations,
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairingScreenContent(
	state: PairingUiState,
	snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
	onEvent: (PairingUiEvent) -> Unit,
	onOpenSettings: () -> Unit,
	onOpenAppSettings: () -> Unit,
	onOpenLocations: () -> Unit,
) {
	Scaffold(
		snackbarHost = { SnackbarHost(snackbarHostState) },
		topBar = {
			TopAppBar(
				title = { Text(stringResource(Res.string.app_name)) },
				actions = {
					IconButton(onClick = onOpenLocations) {
						Icon(Icons.Default.Place, contentDescription = stringResource(Res.string.locations_title))
					}
					// the rarely used ones go in the menu, as in the watch screens' title bar
					var menuExpanded by remember { mutableStateOf(false) }
					// the box anchors the menu to the button
					Box {
						IconButton(onClick = { menuExpanded = true }) {
							Icon(Icons.Default.MoreVert, contentDescription = stringResource(Res.string.common_more_options))
						}
						DropdownMenu(
							expanded = menuExpanded,
							onDismissRequest = { menuExpanded = false },
						) {
							DropdownMenuItem(
								text = { Text(stringResource(Res.string.app_settings_title)) },
								leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
								onClick = {
									menuExpanded = false
									onOpenAppSettings()
								},
							)
							// needs no permissions, the demo watch uses no Bluetooth
							DropdownMenuItem(
								text = { Text(stringResource(Res.string.pairing_connect_demo_watch)) },
								leadingIcon = { Icon(Icons.Default.Watch, contentDescription = null) },
								onClick = {
									menuExpanded = false
									onEvent(PairingUiEvent.StartDemo)
								},
							)
						}
					}
				},
			)
		},
		// the FAB sits above the bottom bar, so the version stays visible in the corner
		bottomBar = {
			Text(
				text = appVersion(),
				style = MaterialTheme.typography.labelSmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				textAlign = TextAlign.End,
				modifier = Modifier
					.fillMaxWidth()
					.navigationBarsPadding()
					.padding(horizontal = 16.dp, vertical = 4.dp),
			)
		},
		floatingActionButton = {
			when {
				!state.isPermissionGranted -> Unit
				state.isSearching -> FloatingActionButton(onClick = { onEvent(PairingUiEvent.StopSearching) }) {
					Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.pairing_stop_searching))
				}

				// a new watch has no card to cancel its connect from
				state.connectsWithoutCard.isNotEmpty() -> FloatingActionButton(
					onClick = { onEvent(PairingUiEvent.CancelConnect(state.connectsWithoutCard)) },
				) {
					Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.common_cancel))
				}

				else -> FloatingActionButton(onClick = { onEvent(PairingUiEvent.Search) }) {
					Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.pairing_pair_new_watch))
				}
			}
		},
	) { scaffoldPadding ->
		if (!state.isPermissionGranted) {
			Column(
				modifier = Modifier
					.fillMaxSize()
					.padding(scaffoldPadding)
					.padding(32.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.Center,
			) {
				Button(onClick = onOpenSettings) {
					// centred when it takes several lines
					Text(stringResource(Res.string.pairing_grant_permissions), textAlign = TextAlign.Center)
				}
			}
		} else if (state.pairedWatches.isEmpty()) {
			Column(
				modifier = Modifier
					.fillMaxSize()
					.padding(scaffoldPadding)
					.padding(32.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
			) {
				Text(text = stringResource(Res.string.pairing_no_watches), style = MaterialTheme.typography.titleMedium)
				Text(
					text = stringResource(Res.string.pairing_no_watches_hint),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
				)
			}
		} else {
			LazyColumn(
				modifier = Modifier
					.fillMaxSize()
					.padding(scaffoldPadding),
				// extra bottom padding, so the FAB doesn't cover the last card's forget button
				contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 88.dp),
				// a single card sits in the middle of the screen; longer lists start at the top and scroll
				verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
			) {
				items(state.pairedWatches, key = { it.address }) { watch ->
					val connection = watch.connectionIn(state.connections)
					PairedWatchCard(
						watch = watch,
						status = connection?.status,
						locationCount = state.locationCounts[watch.address] ?: 0,
						canOpen = state.canOpen,
						canDisconnect = state.canDisconnect,
						onOpen = { connection?.let { onEvent(PairingUiEvent.Open(it.id)) } },
						onDisconnect = { connection?.let { onEvent(PairingUiEvent.Disconnect(it.id)) } },
						onCancel = connection?.takeIf(state::canCancel)
							?.let { { onEvent(PairingUiEvent.CancelConnect(setOf(it.id))) } },
						onForget = { deleteLocations -> onEvent(PairingUiEvent.Forget(watch.address, deleteLocations)) },
						modifier = Modifier.fillMaxWidth(),
					)
				}
			}
		}
	}
}

@Preview(showBackground = true)
@Composable
private fun PairingScreenPreview() {
	SkuareTheme {
		PairingScreenContent(
			state = PairingUiState(
				isSearching = false,
				isShown = true,
				pairedWatches = listOf(
					PairedWatch(
						address = "AA:BB:CC:DD:EE:FF",
						advertisedName = "CASIO GW-B5600#",
						displayName = "CASIO GW-B5600#",
						pairedAt = Instant.fromEpochMilliseconds(1792220000000),
						lastSyncAt = Instant.fromEpochMilliseconds(1792231646000),
					),
					PairedWatch(
						address = "A1:B2:C3:D4:E5:F6",
						advertisedName = "CASIO GW-B5000#",
						displayName = "CASIO GW-B5000#",
						pairedAt = Instant.fromEpochMilliseconds(1792220000000),
						lastSyncAt = Instant.fromEpochMilliseconds(1792231646000),
					),
				),
				connections = listOf(
					WatchConnection(id = "AA:BB:CC:DD:EE:FF", address = "AA:BB:CC:DD:EE:FF", status = ConnectionStatus.Ready),
				),
				scanPermissionState = PermissionState.Granted,
				connectPermissionState = PermissionState.Granted,
			),
			onEvent = {},
			onOpenSettings = {},
			onOpenAppSettings = {},
			onOpenLocations = {},
		)
	}
}
@Preview(showBackground = true)
@Composable
private fun PairingScreenEmptyPreview() {
	SkuareTheme {
		PairingScreenContent(
			state = PairingUiState(
				scanPermissionState = PermissionState.Granted,
				connectPermissionState = PermissionState.Granted,
			),
			onEvent = {},
			onOpenSettings = {},
			onOpenAppSettings = {},
			onOpenLocations = {},
		)
	}
}

@Preview(showBackground = true)
@Composable
private fun PairingScreenNoPermissionPreview() {
	SkuareTheme {
		PairingScreenContent(
			state = PairingUiState(),
			onEvent = {},
			onOpenSettings = {},
			onOpenAppSettings = {},
			onOpenLocations = {},
		)
	}
}
