package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import xyz.d1n0.lib.constant.WorldTimezoneData
import xyz.d1n0.lib.helper.searchTimeZones
import xyz.d1n0.lib.model.DstSettings
import xyz.d1n0.lib.model.HomeTimezone
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.WorldTimezone
import xyz.d1n0.ui.text.loadDisplayCity
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * Selects a timezone from either [HomeTimezone] or [WorldTimezone] data.
 *
 * Selection is kept as dialog-local draft state and is only emitted through [onConfirm].
 * [timeZones] should contain one timezone family because the returned value has the same
 * generic type as the supplied collection and current [timeZone].
 *
 * @param dstSettings The clock's DST settings, picked next to the search field as Auto, On or
 *        Off. Auto turns DST on if the selected time zone is in DST now, see
 *        [DstSettings.autoFor]. Unknown bits are kept.
 * @param onConfirm Called with the selected time zone and DST settings.
 */
@Composable
fun <T : Timezone> TimeZonePickerDialog(
	timeZone: T,
	timeZones: Collection<T>,
	dstSettings: DstSettings,
	visible: Boolean,
	onConfirm: (T, DstSettings) -> Unit,
	onDismiss: () -> Unit,
	title: String = stringResource(Res.string.timezone_picker_title),
) {
	if (!visible) return

	var selectedTimeZone by remember(timeZone.identifier) { mutableStateOf(timeZone) }
	var selectedDstSettings by remember(dstSettings) { mutableStateOf(dstSettings) }
	// auto follows the selected time zone, so its enable is worked out for it
	val dstSettingsFor = { settings: DstSettings ->
		if (settings.auto) settings.autoFor(selectedTimeZone) else settings
	}
	val dstOptions = listOf(
		selectedDstSettings.copy(auto = true),
		selectedDstSettings.copy(enable = true, auto = false),
		selectedDstSettings.copy(enable = false, auto = false),
	).map(dstSettingsFor)

	TimeZoneSearchDialog(
		title = title,
		timeZones = timeZones,
		initialId = timeZone.identifier,
		selectedId = selectedTimeZone.identifier,
		dstSettings = selectedDstSettings,
		onSelect = { selectedTimeZone = it },
		onConfirm = { onConfirm(selectedTimeZone, dstSettingsFor(selectedDstSettings)) },
		onDismiss = onDismiss,
		besideSearch = {
			Dropdown(
				selectedOption = dstSettingsFor(selectedDstSettings),
				options = dstOptions,
				optionLabel = { stringResource(it.label) },
				onOptionSelected = { selectedDstSettings = it },
				label = stringResource(Res.string.timezone_picker_dst),
				modifier = Modifier.width(112.dp),
			)
		},
	)
}

@Composable
fun CityPickerDialog(
	city: WorldTimezone?,
	cities: Collection<WorldTimezone>,
	noCityLabel: String,
	title: String,
	onConfirm: (WorldTimezone?) -> Unit,
	onDismiss: () -> Unit,
) {
	var selectedCity by remember(city) { mutableStateOf(city) }
	TimeZoneSearchDialog(
		title = title,
		timeZones = cities,
		initialId = city?.identifier,
		selectedId = selectedCity?.identifier,
		dstSettings = DstSettings(enable = false, auto = true),
		onSelect = { selectedCity = it },
		onConfirm = { onConfirm(selectedCity) },
		onDismiss = onDismiss,
		firstRow = {
			PickerRow(text = noCityLabel, selected = selectedCity == null, onClick = { selectedCity = null })
		},
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Timezone> TimeZoneSearchDialog(
	title: String,
	timeZones: Collection<T>,
	initialId: Short?,
	selectedId: Short?,
	dstSettings: DstSettings,
	onSelect: (T) -> Unit,
	onConfirm: () -> Unit,
	onDismiss: () -> Unit,
	besideSearch: @Composable () -> Unit = {},
	firstRow: (@Composable () -> Unit)? = null,
) {
	var query by remember { mutableStateOf("") }
	// the names the rows show, in the language they render in, so they can be searched for too.
	// Null while loading, also again after the language changed: until then the search only knows
	// the English and watch names.
	val environment = rememberResourceEnvironment()
	val cityNames by produceState<Map<Short, String>?>(null, timeZones, environment) {
		value = null
		value = timeZones.associate { it.identifier to it.loadDisplayCity(environment) }
	}
	// offsets are matched as the rows show them, with the picked DST settings
	val results = remember(query, timeZones, initialId, dstSettings, cityNames) {
		searchTimeZones(
			timeZones, query, dstSettings = dstSettings, localizedNames = cityNames.orEmpty(),
		).let { matches ->
			if (query.isBlank() && initialId != null) matches.withTimeZoneFirst(initialId) else matches
		}
	}
	val listState = rememberLazyListState()

	LaunchedEffect(query, initialId) {
		if (results.isNotEmpty()) listState.scrollToItem(0)
	}

	BasicAlertDialog(
		onDismissRequest = onDismiss,
		modifier = Modifier.wrapContentSize(),
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		// imePadding shrinks the space available to the dialog while the keyboard is open, so the
		// buttons stay visible and the list shrinks to fit the remaining height.
		Box(
			modifier = Modifier
				.fillMaxSize()
				.imePadding(),
			contentAlignment = Alignment.Center,
		) {
			Surface(
				modifier = Modifier
					.wrapContentSize()
					.heightIn(max = 600.dp),
				shape = MaterialTheme.shapes.extraLarge,
				color = AlertDialogDefaults.containerColor,
				tonalElevation = AlertDialogDefaults.TonalElevation,
			) {
				Column {
					Text(
						text = title,
						style = MaterialTheme.typography.headlineSmall,
						modifier = Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp),
					)
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = 24.dp, vertical = 16.dp),
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						OutlinedTextField(
							value = query,
							onValueChange = { query = it },
							modifier = Modifier.weight(1f),
							singleLine = true,
							label = { Text(stringResource(Res.string.timezone_picker_search)) },
							leadingIcon = {
								Icon(
									imageVector = Icons.Outlined.Search,
									contentDescription = null,
								)
							},
							trailingIcon = if (query.isNotEmpty()) {
								{
									IconButton(onClick = { query = "" }) {
										Icon(
											imageVector = Icons.Outlined.Clear,
											contentDescription = stringResource(Res.string.timezone_picker_clear_search),
										)
									}
								}
							} else null,
						)
						besideSearch()
					}
					HorizontalDivider()
					if (results.isEmpty()) {
						Column(
							modifier = Modifier
								.weight(1f)
								.fillMaxWidth()
								.padding(24.dp),
							verticalArrangement = Arrangement.Center,
							horizontalAlignment = Alignment.CenterHorizontally,
						) {
							// a translated name may still match once the names have loaded
							if (cityNames == null) {
								CircularProgressIndicator()
							} else {
								Text(
									text = stringResource(Res.string.timezone_picker_no_results),
									style = MaterialTheme.typography.bodyLarge,
								)
							}
						}
					} else {
						LazyColumn(
							state = listState,
							modifier = Modifier
								.weight(1f)
								.fillMaxWidth()
								.clipToBounds(),
						) {
							if (firstRow != null && query.isBlank()) item { firstRow() }
							items(
								items = results,
								key = { it.identifier },
							) { result ->
								TimeZoneResultRow(
									timeZone = result,
									// what the clock would show with the picked DST settings
									offset = result.offsetString(dstSettings),
									selected = result.identifier == selectedId,
									onClick = { onSelect(result) },
								)
							}
						}
					}
					Surface(
						color = AlertDialogDefaults.containerColor,
					) {
						Column {
							HorizontalDivider()
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.padding(horizontal = 16.dp, vertical = 8.dp),
								horizontalArrangement = Arrangement.End,
							) {
								TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
								TextButton(onClick = onConfirm) { Text(stringResource(Res.string.common_confirm)) }
							}
						}
					}
				}
			}
		}
	}
}

private val DstSettings.label: StringResource
	get() = when {
		auto -> Res.string.dst_auto
		enable -> Res.string.dst_on
		else -> Res.string.dst_off
	}

internal fun <T : Timezone> List<T>.withTimeZoneFirst(identifier: Short): List<T> {
	val selectedIndex = indexOfFirst { it.identifier == identifier }
	if (selectedIndex <= 0) return this

	return buildList(size) {
		add(this@withTimeZoneFirst[selectedIndex])
		this@withTimeZoneFirst.forEachIndexed { index, timeZone ->
			if (index != selectedIndex) add(timeZone)
		}
	}
}

@Preview(showBackground = true, widthDp = 420, heightDp = 720)
@Composable
private fun TimeZonePickerDialogPreview() {
	val timeZones = WorldTimezoneData.values.toList()
	val selectedTimeZone = timeZones.find { it.city == "Hong Kong" } ?: timeZones.first()
	SkuareTheme {
		TimeZonePickerDialog(
			timeZone = selectedTimeZone,
			timeZones = timeZones,
			dstSettings = DstSettings(enable = false, auto = true),
			visible = true,
			onConfirm = { _, _ -> },
			onDismiss = {},
		)
	}
}
