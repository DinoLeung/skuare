package xyz.d1n0.ui.screen.appsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.permissions.compose.BindEffect
import dev.icerock.moko.permissions.compose.rememberPermissionsControllerFactory
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import xyz.d1n0.data.repository.FindPhoneSettings
import xyz.d1n0.data.repository.WorldTimeTextSettings
import xyz.d1n0.lib.helper.toCasioCharacters
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.WorldTimeText
import xyz.d1n0.lib.model.WorldTimezone
import xyz.d1n0.phone.FindPhoneSounds
import xyz.d1n0.resources.*
import xyz.d1n0.ui.component.CardView
import xyz.d1n0.ui.component.CityPickerDialog
import xyz.d1n0.ui.component.DurationTextInput
import xyz.d1n0.ui.component.EnumDropdown
import xyz.d1n0.ui.component.ErrorText
import xyz.d1n0.ui.component.PickerField
import xyz.d1n0.ui.component.SingleDatePickerField
import xyz.d1n0.ui.component.SwitchField
import xyz.d1n0.ui.component.rememberAudioFilePicker
import xyz.d1n0.ui.text.displayCity
import xyz.d1n0.ui.text.label
import xyz.d1n0.ui.theme.SkuareTheme
import kotlin.time.Duration

/**
 * Settings of the app itself, not of a watch, so it opens from the pairing screen too. Changes are
 * saved straight away.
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
		onChooseSound = soundPicker,
		onResetSound = viewModel::resetSound,
		onToggleSoundPlayback = viewModel::toggleSoundPlayback,
		onOpenSystemSettings = viewModel::openSystemSettings,
		onWorldTimeTextChange = viewModel::setWorldTimeText,
		onWorldTimeSlotChange = viewModel::changeWorldTimeSlot,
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
	onWorldTimeTextChange: (Boolean) -> Unit,
	onWorldTimeSlotChange: (slot: Int, change: (WorldTimeSlot) -> WorldTimeSlot) -> Unit,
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
				.padding(scaffoldPadding),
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
			if (state.worldTimeSlots.isNotEmpty()) {
				item {
					WorldTimeTextCard(
						state = state,
						onEnabledChange = onWorldTimeTextChange,
						onSlotChange = onWorldTimeSlotChange,
						modifier = Modifier.fillMaxWidth(),
					)
				}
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
		text = { Text(stringResource(Res.string.app_settings_location_disclosure_text)) },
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

@Composable
private fun WorldTimeTextCard(
	state: AppSettingsUiState,
	onEnabledChange: (Boolean) -> Unit,
	onSlotChange: (slot: Int, change: (WorldTimeSlot) -> WorldTimeSlot) -> Unit,
	modifier: Modifier = Modifier,
) {
	SettingCard(title = Res.string.app_settings_world_time_title, modifier = modifier) {
		SwitchField(
			modifier = Modifier.fillMaxWidth(),
			title = stringResource(Res.string.app_settings_world_time_switch),
			check = state.worldTimeText.enabled,
			onCheckedChange = onEnabledChange,
		)
		Description(Res.string.app_settings_world_time_note)
		state.worldTimeSlots.forEach { slot ->
			key(slot.slot) {
				WorldTimeSlotFields(
					slot = slot,
					options = state.worldTimeOptions(slot),
					homeCity = state.homeCity,
					needsSunTimesCity = state.needsSunTimesCity(slot),
					enabled = state.worldTimeText.enabled,
					onChange = { change -> onSlotChange(slot.slot, change) },
				)
			}
		}
	}
}

@Composable
private fun WorldTimeSlotFields(
	slot: WorldTimeSlot,
	options: Set<WorldTimeTextOption>,
	homeCity: Timezone?,
	needsSunTimesCity: Boolean,
	enabled: Boolean,
	onChange: ((WorldTimeSlot) -> WorldTimeSlot) -> Unit,
) {
	EnumDropdown(
		selectedOption = slot.option,
		options = options,
		optionLabel = { stringResource(it.label) },
		onOptionSelected = { option -> onChange { it.copy(option = option) } },
		label = stringResource(Res.string.app_settings_world_time_slot, slot.slot),
		enabled = enabled,
		modifier = Modifier.fillMaxWidth(),
	)
	when (slot.option) {
		WorldTimeTextOption.CITY_NAME -> Unit
		WorldTimeTextOption.SUN_TIMES -> {
			SunTimesCityField(
				city = slot.sunTimesCity,
				homeCity = homeCity,
				onCityChange = { city -> onChange { it.copy(sunTimesCityId = city?.identifier?.toInt()) } },
				enabled = enabled,
			)
			Description(
				if (needsSunTimesCity) Res.string.app_settings_world_time_city_missing
				else Res.string.app_settings_world_time_sync_hint
			)
		}

		WorldTimeTextOption.MOON_PHASE -> Description(Res.string.app_settings_world_time_sync_hint)
		WorldTimeTextOption.DAY_COUNTER -> {
			DayCounterFields(slot, enabled, onChange)
			Description(Res.string.app_settings_world_time_day_counter_hint)
		}

		WorldTimeTextOption.NEXT_REMINDER -> Description(Res.string.app_settings_world_time_next_reminder_hint)
		WorldTimeTextOption.CONTACT -> {
			ContactFields(slot, enabled, onChange)
			Description(Res.string.app_settings_world_time_contact_hint)
		}

		WorldTimeTextOption.OWN_TEXT -> {
			LimitedTextField(
				stored = slot.ownText,
				onValueChange = { text -> onChange { it.copy(ownText = text) } },
				maxLength = WorldTimeText.MAX_LENGTH,
				label = Res.string.app_settings_world_time_own_text,
				enabled = enabled,
				modifier = Modifier.fillMaxWidth(),
			)
			LengthHint()
		}
	}
}

@Composable
private fun SunTimesCityField(
	city: WorldTimezone?,
	homeCity: Timezone?,
	onCityChange: (WorldTimezone?) -> Unit,
	enabled: Boolean,
) {
	var isPicking by remember { mutableStateOf(false) }
	val homeLabel = homeCity?.let { stringResource(Res.string.app_settings_world_time_home_city_name, it.displayCity) }
		?: stringResource(Res.string.app_settings_world_time_home_city)
	PickerField(
		value = city?.displayCity ?: homeLabel,
		label = stringResource(Res.string.app_settings_world_time_city),
		onClickLabel = stringResource(Res.string.app_settings_world_time_select_city),
		onClick = { isPicking = true },
		enabled = enabled,
		modifier = Modifier.fillMaxWidth(),
	)
	if (isPicking) {
		CityPickerDialog(
			city = city,
			cities = WorldTimeText.sunTimesCities,
			noCityLabel = homeLabel,
			title = stringResource(Res.string.app_settings_world_time_select_city),
			onConfirm = {
				onCityChange(it)
				isPicking = false
			},
			onDismiss = { isPicking = false },
		)
	}
}

@Composable
private fun DayCounterFields(
	slot: WorldTimeSlot,
	enabled: Boolean,
	onChange: ((WorldTimeSlot) -> WorldTimeSlot) -> Unit,
) {
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		LimitedTextField(
			stored = slot.counterTitle,
			onValueChange = { title -> onChange { it.copy(counterTitle = title) } },
			maxLength = WorldTimeText.MAX_COUNTER_TITLE_LENGTH,
			label = Res.string.app_settings_world_time_counter_title,
			enabled = enabled,
			modifier = Modifier.weight(1f),
		)
		SingleDatePickerField(
			value = slot.counterDate,
			onValueChange = { date -> onChange { it.copy(counterDate = date) } },
			label = stringResource(Res.string.app_settings_world_time_counter_date),
			enabled = enabled,
			modifier = Modifier.weight(1f),
		)
	}
}

@Composable
private fun ContactFields(
	slot: WorldTimeSlot,
	enabled: Boolean,
	onChange: ((WorldTimeSlot) -> WorldTimeSlot) -> Unit,
) {
	LimitedTextField(
		stored = slot.contactName,
		onValueChange = { name -> onChange { it.copy(contactName = name) } },
		maxLength = WorldTimeText.MAX_CONTACT_NAME_LENGTH,
		label = Res.string.app_settings_world_time_contact_name,
		enabled = enabled,
		modifier = Modifier.fillMaxWidth(),
	)
	ContactNumberField(
		stored = slot.contactNumber,
		onValueChange = { number -> onChange { it.copy(contactNumber = number) } },
		enabled = enabled,
	)
}

@Composable
private fun ContactNumberField(stored: String, onValueChange: (String) -> Unit, enabled: Boolean) {
	val maxDigits = WorldTimeText.MAX_CONTACT_DIGITS
	var typed by remember { mutableStateOf<String?>(null) }
	var isTooLong by remember { mutableStateOf(false) }
	OutlinedTextField(
		value = typed ?: stored,
		onValueChange = { text ->
			val digits = WorldTimeText.contactDigits(text)
			isTooLong = digits.length > maxDigits
			if (!isTooLong) {
				typed = digits
				onValueChange(digits)
			}
		},
		label = { Text(stringResource(Res.string.app_settings_world_time_contact_number)) },
		singleLine = true,
		enabled = enabled,
		isError = enabled && isTooLong,
		supportingText = if (isTooLong) {
			{ Text(pluralStringResource(Res.plurals.app_settings_world_time_contact_number_error, maxDigits, maxDigits)) }
		} else null,
		keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
		modifier = Modifier.fillMaxWidth(),
	)
}

@Composable
private fun LimitedTextField(
	stored: String,
	onValueChange: (String) -> Unit,
	maxLength: Int,
	label: StringResource,
	enabled: Boolean,
	modifier: Modifier = Modifier,
) {
	var typed by remember { mutableStateOf<String?>(null) }
	fun shown(text: String) = text.toCasioCharacters().take(maxLength)
	OutlinedTextField(
		value = shown(typed ?: stored),
		onValueChange = { text ->
			shown(text).let {
				typed = it
				onValueChange(it)
			}
		},
		label = { Text(stringResource(label)) },
		singleLine = true,
		enabled = enabled,
		keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
		modifier = modifier,
	)
}

@Composable
private fun LengthHint() = Description(
	pluralStringResource(
		Res.plurals.app_settings_world_time_length_hint,
		WorldTimeText.MAX_LENGTH,
		WorldTimeText.MAX_LENGTH,
	)
)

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
private fun Description(text: StringResource) = Description(stringResource(text))

@Composable
private fun Description(text: String) {
	Text(
		text = text,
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

@Preview(showBackground = true, heightDp = 1400)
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
				worldTimeText = WorldTimeTextSettings(
					enabled = true,
					slots = listOf(
						WorldTimeSlot(1, WorldTimeTextOption.DAY_COUNTER, counterTitle = "TRIP"),
						WorldTimeSlot(2, WorldTimeTextOption.CONTACT, contactName = "SAM", contactNumber = "5550142"),
					),
				),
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
			onWorldTimeTextChange = {},
			onWorldTimeSlotChange = { _, _ -> },
		)
	}
}
