package xyz.d1n0.ui.screen.appsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.permissions.compose.BindEffect
import dev.icerock.moko.permissions.compose.rememberPermissionsControllerFactory
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import xyz.d1n0.data.repository.FindPhoneSettings
import xyz.d1n0.phone.FindPhoneSounds
import xyz.d1n0.resources.*
import xyz.d1n0.ui.component.CardView
import xyz.d1n0.ui.component.DurationTextInput
import xyz.d1n0.ui.component.ErrorText
import xyz.d1n0.ui.component.SwitchField
import xyz.d1n0.ui.component.rememberAudioFilePicker
import xyz.d1n0.ui.theme.SkuareTheme
import kotlin.time.Duration

/**
 * Settings of the app itself, not of a watch, so it opens from the pairing screen too. Changes are
 * saved straight away, nothing is written to a watch.
 */
@Composable
fun AppSettingsScreen(onBack: () -> Unit) {
	val permissionsControllerFactory = rememberPermissionsControllerFactory()
	val permissionsController =
		remember(permissionsControllerFactory) { permissionsControllerFactory.createPermissionsController() }
	val viewModel = koinViewModel<AppSettingsScreenViewModel>(
		parameters = { parametersOf(permissionsController.asRequester()) }
	)
	val state by viewModel.state.collectAsStateWithLifecycle()
	val soundPicker = rememberAudioFilePicker(onPicked = viewModel::chooseSound)

	BindEffect(permissionsController)
	LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermissions() }
	LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.stopSoundPlayback() }

	AppSettingsScreenContent(
		state = state,
		onBack = onBack,
		onLocationRecordingChange = viewModel::setLocationRecording,
		onAcceptLocationDisclosure = viewModel::acceptLocationDisclosure,
		onDismissLocationDisclosure = viewModel::dismissLocationDisclosure,
		onFindPhoneChange = viewModel::setFindPhone,
		onRingUntilStoppedChange = viewModel::setRingUntilStopped,
		onMaxVolumeChange = viewModel::setMaxVolume,
		onRingLengthChange = viewModel::setRingLength,
		// the iOS picker opens inside the app without pausing the screen, Play sound would go on behind it
		onChooseSound = soundPicker?.let { pick ->
			{
				viewModel.stopSoundPlayback()
				pick()
			}
		},
		onResetSound = viewModel::resetSound,
		onToggleSoundPlayback = viewModel::toggleSoundPlayback,
		onOpenSystemSettings = viewModel::openSystemSettings,
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppSettingsScreenContent(
	state: AppSettingsUiState,
	onBack: () -> Unit,
	onLocationRecordingChange: (Boolean) -> Unit,
	onAcceptLocationDisclosure: () -> Unit,
	onDismissLocationDisclosure: () -> Unit,
	onFindPhoneChange: (Boolean) -> Unit,
	onRingUntilStoppedChange: (Boolean) -> Unit,
	onMaxVolumeChange: (Boolean) -> Unit,
	onRingLengthChange: (Duration) -> Unit,
	onChooseSound: (() -> Unit)?,
	onResetSound: () -> Unit,
	onToggleSoundPlayback: () -> Unit,
	onOpenSystemSettings: () -> Unit,
) {
	if (state.isLocationDisclosureShown) {
		LocationDisclosureDialog(onAccept = onAcceptLocationDisclosure, onDismiss = onDismissLocationDisclosure)
	}
	Scaffold(
		topBar = {
			TopAppBar(
				title = { Text(stringResource(Res.string.app_settings_title)) },
				navigationIcon = {
					IconButton(onClick = onBack) {
						Icon(
							Icons.AutoMirrored.Filled.ArrowBack,
							contentDescription = stringResource(Res.string.app_settings_back),
						)
					}
				},
			)
		},
	) { scaffoldPadding ->
		LazyColumn(
			modifier = Modifier
				.fillMaxSize()
				.padding(scaffoldPadding)
				.consumeWindowInsets(scaffoldPadding)
				.imePadding(),
			contentPadding = PaddingValues(8.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			item {
				LocationRecordingCard(
					state = state,
					onLocationRecordingChange = onLocationRecordingChange,
					onOpenSystemSettings = onOpenSystemSettings,
					modifier = Modifier.fillMaxWidth(),
				)
			}
			item {
				FindPhoneCard(
					state = state,
					onFindPhoneChange = onFindPhoneChange,
					onRingUntilStoppedChange = onRingUntilStoppedChange,
					onMaxVolumeChange = onMaxVolumeChange,
					onRingLengthChange = onRingLengthChange,
					onChooseSound = onChooseSound,
					onResetSound = onResetSound,
					onToggleSoundPlayback = onToggleSoundPlayback,
					onOpenSystemSettings = onOpenSystemSettings,
					modifier = Modifier.fillMaxWidth(),
				)
			}
		}
	}
}

@Composable
private fun LocationRecordingCard(
	state: AppSettingsUiState,
	onLocationRecordingChange: (Boolean) -> Unit,
	onOpenSystemSettings: () -> Unit,
	modifier: Modifier = Modifier,
) {
	SettingCard(title = Res.string.app_settings_location_title, modifier = modifier) {
		if (!state.isLocationSupported) {
			Description(Res.string.app_settings_location_unsupported)
			return@SettingCard
		}
		SwitchField(
			modifier = Modifier.fillMaxWidth(),
			title = stringResource(Res.string.app_settings_location_switch),
			check = state.isLocationRecordingEnabled,
			onCheckedChange = onLocationRecordingChange,
			enabled = !state.isRequestingPermission,
		)
		Description(Res.string.app_settings_location_description)
		PermissionProblem(
			problem = when {
				state.isLocationPermissionMissing -> Res.string.app_settings_location_permission_missing
				state.locationPermissionDenied -> Res.string.app_settings_location_permission_denied
				else -> null
			},
			onOpenSystemSettings = onOpenSystemSettings,
		)
	}
}

/**
 * Says what the location is used for before the system's prompts, the prominent disclosure Google
 * Play requires for background location. The prompts follow only on [onAccept].
 */
@Composable
private fun LocationDisclosureDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(Res.string.app_settings_location_disclosure_title)) },
		text = {
			Text(
				stringResource(Res.string.app_settings_location_disclosure_text),
				modifier = Modifier.verticalScroll(rememberScrollState()),
			)
		},
		confirmButton = {
			TextButton(onClick = onAccept) {
				Text(stringResource(Res.string.app_settings_location_disclosure_continue))
			}
		},
		dismissButton = {
			TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
		},
	)
}

@Composable
private fun FindPhoneCard(
	state: AppSettingsUiState,
	onFindPhoneChange: (Boolean) -> Unit,
	onRingUntilStoppedChange: (Boolean) -> Unit,
	onMaxVolumeChange: (Boolean) -> Unit,
	onRingLengthChange: (Duration) -> Unit,
	onChooseSound: (() -> Unit)?,
	onResetSound: () -> Unit,
	onToggleSoundPlayback: () -> Unit,
	onOpenSystemSettings: () -> Unit,
	modifier: Modifier = Modifier,
) {
	SettingCard(title = Res.string.app_settings_find_phone_title, modifier = modifier) {
		if (!state.isFindPhoneSupported) {
			Description(Res.string.app_settings_find_phone_unsupported)
			return@SettingCard
		}
		val findPhone = state.findPhone
		SwitchField(
			modifier = Modifier.fillMaxWidth(),
			title = stringResource(Res.string.app_settings_find_phone_switch),
			check = findPhone.enabled,
			onCheckedChange = onFindPhoneChange,
			enabled = !state.isRequestingPermission,
		)
		Description(Res.string.app_settings_find_phone_description)
		if (state.canForceMaxVolume) {
			SwitchField(
				modifier = Modifier.fillMaxWidth(),
				title = stringResource(Res.string.app_settings_find_phone_max_volume),
				check = findPhone.maxVolume,
				onCheckedChange = onMaxVolumeChange,
			)
		} else {
			Description(Res.string.app_settings_find_phone_volume_note)
		}
		PermissionProblem(
			problem = when {
				state.isNotificationPermissionMissing -> Res.string.app_settings_find_phone_notifications_missing
				state.notificationPermissionDenied -> Res.string.app_settings_find_phone_notifications_denied
				else -> null
			},
			onOpenSystemSettings = onOpenSystemSettings,
		)
		SwitchField(
			modifier = Modifier.fillMaxWidth(),
			title = stringResource(Res.string.app_settings_find_phone_until_stopped),
			check = findPhone.ringUntilStopped,
			onCheckedChange = onRingUntilStoppedChange,
		)
		RingLengthField(
			stored = findPhone.ringLength,
			enabled = !findPhone.ringUntilStopped,
			onRingLengthChange = onRingLengthChange,
		)
		// only where the platform has a file picker
		onChooseSound?.let {
			SoundRow(
				state = state,
				onChooseSound = it,
				onResetSound = onResetSound,
				onToggleSoundPlayback = onToggleSoundPlayback,
			)
		}
	}
}

/** Which sound rings, the user's own or the built-in tone, with Choose, Reset and Play sound. */
@Composable
private fun SoundRow(
	state: AppSettingsUiState,
	onChooseSound: () -> Unit,
	onResetSound: () -> Unit,
	onToggleSoundPlayback: () -> Unit,
) {
	val soundName = state.findPhone.soundName
	Text(
		text = stringResource(
			Res.string.app_settings_find_phone_sound,
			soundName ?: stringResource(Res.string.app_settings_find_phone_sound_default),
		),
		style = MaterialTheme.typography.bodyMedium,
		maxLines = 2,
		overflow = TextOverflow.Ellipsis,
	)
	if (state.isCustomSoundMissing) ErrorText(stringResource(Res.string.app_settings_find_phone_sound_missing))
	when (val rejection = state.soundRejection) {
		null -> Unit
		FindPhoneSounds.Rejection.TooLarge -> ErrorText(
			stringResource(
				Res.string.app_settings_find_phone_sound_too_large,
				FindPhoneSounds.MAX_SIZE_BYTES / (1024 * 1024),
			)
		)
		FindPhoneSounds.Rejection.Unplayable -> ErrorText(stringResource(Res.string.app_settings_find_phone_sound_unplayable))
		is FindPhoneSounds.Rejection.Failed -> ErrorText(stringResource(Res.string.app_settings_find_phone_sound_failed))
	}
	FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		TextButton(onClick = onChooseSound, enabled = !state.isTakingSound) {
			Text(stringResource(Res.string.app_settings_find_phone_sound_choose))
		}
		TextButton(onClick = onToggleSoundPlayback) {
			Text(
				stringResource(
					if (state.isPlayingSound) Res.string.find_phone_stop else Res.string.app_settings_find_phone_sound_play
				)
			)
		}
		if (soundName != null) {
			TextButton(onClick = onResetSound) {
				Text(stringResource(Res.string.app_settings_find_phone_sound_reset))
			}
		}
	}
}

/**
 * The field keeps what the user types, only a valid length is stored. While it's too short, it
 * shows an error and the stored length stays.
 */
@Composable
private fun RingLengthField(
	stored: Duration,
	enabled: Boolean,
	onRingLengthChange: (Duration) -> Unit,
) {
	var typed by remember { mutableStateOf(stored) }
	// e.g. the stored length loading after the screen opened
	LaunchedEffect(stored) { typed = stored }
	val isValid = AppSettingsScreenViewModel.isValidRingLength(typed)
	val error: (@Composable () -> Unit)? =
		if (isValid) null
		else { { Text(stringResource(Res.string.app_settings_find_phone_ring_length_error)) } }
	DurationTextInput(
		duration = typed,
		onDurationChange = {
			typed = it
			onRingLengthChange(it)
		},
		label = { Text(stringResource(Res.string.app_settings_find_phone_ring_for)) },
		supportingText = error,
		isError = enabled && !isValid,
		enabled = enabled,
		modifier = Modifier.fillMaxWidth(),
	)
}

@Composable
private fun SettingCard(
	title: StringResource,
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	CardView(
		modifier = modifier,
		title = { Text(text = stringResource(title), style = MaterialTheme.typography.titleMedium) },
	) {
		Column(
			modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			content()
		}
	}
}

@Composable
private fun Description(text: StringResource) {
	Text(
		text = stringResource(text),
		style = MaterialTheme.typography.bodySmall,
		color = MaterialTheme.colorScheme.onSurfaceVariant,
	)
}

/** What's wrong with a permission, and the button to fix it in the system settings. */
@Composable
private fun PermissionProblem(problem: StringResource?, onOpenSystemSettings: () -> Unit) {
	problem ?: return
	ErrorText(stringResource(problem))
	TextButton(onClick = onOpenSystemSettings) {
		Text(stringResource(Res.string.app_settings_open_system_settings))
	}
}

@Preview(showBackground = true, heightDp = 1000)
@Composable
private fun AppSettingsScreenPreview() {
	SkuareTheme {
		AppSettingsScreenContent(
			state = AppSettingsUiState(
				isLocationSupported = true,
				isLocationRecordingEnabled = true,
				isLocationPermissionGranted = false,
				isFindPhoneSupported = true,
				canForceMaxVolume = true,
				findPhone = FindPhoneSettings(enabled = true, soundName = "Ringtone.mp3"),
				isNotificationPermissionGranted = true,
			),
			onBack = {},
			onLocationRecordingChange = {},
			onAcceptLocationDisclosure = {},
			onDismissLocationDisclosure = {},
			onFindPhoneChange = {},
			onRingUntilStoppedChange = {},
			onMaxVolumeChange = {},
			onRingLengthChange = {},
			onChooseSound = {},
			onResetSound = {},
			onToggleSoundPlayback = {},
			onOpenSystemSettings = {},
		)
	}
}
