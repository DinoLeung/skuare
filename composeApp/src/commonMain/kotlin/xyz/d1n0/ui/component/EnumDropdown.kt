package xyz.d1n0.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.kasio.constant.ConnectionTimeout
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.constant.WeekdayLanguage
import xyz.d1n0.ui.text.joinLocalized
import xyz.d1n0.ui.text.label
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * Picks one of [options]. [optionLabel] names each option, in the menu and in the field, e.g. a
 * label from `xyz.d1n0.ui.text`.
 */
@Composable
fun <T : Enum<T>> EnumDropdown(
	selectedOption: T,
	options: Set<T>,
	optionLabel: @Composable (T) -> String,
	onOptionSelected: (T) -> Unit,
	label: String,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
) {
	BaseEnumDropdown(
		value = optionLabel(selectedOption),
		options = options,
		optionLabel = optionLabel,
		selectedChecker = { it == selectedOption },
		onItemClick = onOptionSelected,
		label = label,
		enabled = enabled,
		modifier = modifier
	)
}

/**
 * Picks any of [options]. The field lists the selected ones in enum order, or shows
 * [allSelectedText] / [noneSelectedText].
 */
@Composable
fun <T : Enum<T>> EnumDropdown(
	selectedOptions: Set<T>,
	options: Set<T>,
	optionLabel: @Composable (T) -> String,
	onOptionSelected: (Set<T>) -> Unit,
	allSelectedText: String = "",
	noneSelectedText: String = "",
	label: String,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
) {
	BaseEnumDropdown(
		value = when (selectedOptions.size) {
			0 -> noneSelectedText
			options.size -> allSelectedText
			else -> selectedOptions.sorted().map { optionLabel(it) }.joinLocalized()
		},
		options = options,
		optionLabel = optionLabel,
		selectedChecker = { it in selectedOptions },
		onItemClick = { option ->
			onOptionSelected(
				if (option in selectedOptions) selectedOptions - option
				else selectedOptions + option
			)
		},
		label = label,
		isMultiSelect = true,
		enabled = enabled,
		modifier = modifier
	)
}

/**
 * Picks one of [options], for values that aren't an enum. [optionLabel] names each option, in the
 * menu and in the field.
 */
@Composable
fun <T> Dropdown(
	selectedOption: T,
	options: List<T>,
	optionLabel: @Composable (T) -> String,
	onOptionSelected: (T) -> Unit,
	label: String,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
) {
	BaseEnumDropdown(
		value = optionLabel(selectedOption),
		options = options,
		optionLabel = optionLabel,
		selectedChecker = { it == selectedOption },
		onItemClick = onOptionSelected,
		label = label,
		enabled = enabled,
		modifier = modifier
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> BaseEnumDropdown(
	value: String,
	options: Collection<T>,
	selectedChecker: (T) -> Boolean,
	onItemClick: (T) -> Unit,
	label: String,
	optionLabel: @Composable (T) -> String,
	isMultiSelect: Boolean = false,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
) {
	var expanded by remember { mutableStateOf(false) }

	ExposedDropdownMenuBox(
		expanded = expanded,
		onExpandedChange = { if (enabled) expanded = !expanded },
		modifier = modifier
	) {
		OutlinedTextField(
			value = value,
			singleLine = true,
			readOnly = true,
			enabled = enabled,
			onValueChange = { /* no-op */ },
			label = { Text(label) },
			trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
			colors = ExposedDropdownMenuDefaults.textFieldColors(),
			modifier = Modifier
				.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
				.fillMaxWidth()
		)
		ExposedDropdownMenu(
			expanded = expanded,
			onDismissRequest = { expanded = false },
		) {
			options.forEach { option ->
				val isSelected = selectedChecker(option)
				DropdownMenuItem(
					text = { Text(optionLabel(option)) },
					leadingIcon = if (isMultiSelect) {
						{
							if (isSelected)
								Icon(
									imageVector = Icons.Filled.Check,
									contentDescription = stringResource(Res.string.common_selected),
									modifier = Modifier.size(20.dp)
								)
						}
					} else null,
					modifier = (if (isSelected)
						Modifier.background(MaterialTheme.colorScheme.primaryContainer)
					else Modifier)
						// The check mark already says it in a menu with several choices
						.then(if (isMultiSelect) Modifier else Modifier.semantics { selected = isSelected }),
					colors = if (isSelected) MenuDefaults.itemColors(
						textColor = MaterialTheme.colorScheme.onPrimaryContainer,
						leadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
					) else MenuDefaults.itemColors(),
					onClick = {
						onItemClick(option)
						if (isMultiSelect == false)
							expanded = false
					}
				)
			}
		}
	}
}

@Preview
@Composable
private fun EnumSingleDropdownPreview() {
	SkuareTheme {
		var connectionTimeout by remember { mutableStateOf(ConnectionTimeout.MINUTES_5) }
		var selectedLanguage by remember { mutableStateOf(WeekdayLanguage.EN) }

		var selectedRecurrence by remember { mutableStateOf(ReminderRecurrence.REPEAT_WEEKLY) }
		var selectedWeekDays by remember { mutableStateOf(setOf<ReminderDayOfWeek>()) }

		Column(
			modifier = Modifier
				.fillMaxSize()
				.safeContentPadding(),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			CardView(modifier = Modifier.fillMaxWidth()) {
				EnumDropdown(
					selectedOption = connectionTimeout,
					optionLabel = { it.label },
					onOptionSelected = { connectionTimeout = it },
					label = "Select delay",
					options = ConnectionTimeout.values().toSet(),
					modifier = Modifier.fillMaxWidth()
				)
			}

			CardView(modifier = Modifier.fillMaxWidth()) {
				EnumDropdown(
					selectedOption = selectedLanguage,
					optionLabel = { stringResource(it.label) },
					onOptionSelected = { selectedLanguage = it },
					label = "Select language",
					options = WeekdayLanguage.values().toSet(),
					modifier = Modifier.wrapContentWidth(),
					enabled = false
				)
			}

			CardView(modifier = Modifier.fillMaxWidth()) {
				Column(
					modifier = Modifier.fillMaxWidth(),
					verticalArrangement = Arrangement.spacedBy(8.dp)
				) {
					SwitchField(
						title = "Test 123",
						check = true,
						onCheckedChange = {},
						enabled = true,
						modifier = Modifier.fillMaxWidth()
					)
					Row(
						modifier = Modifier.fillMaxWidth(),
						horizontalArrangement = Arrangement.spacedBy(8.dp)
					) {
						EnumDropdown(
							selectedOption = selectedRecurrence,
							optionLabel = { stringResource(it.label) },
							onOptionSelected = { selectedRecurrence = it },
							label = "Recurrence",
							options = ReminderRecurrence.values().toSet(),
							modifier = Modifier.weight(1f)
						)
						EnumDropdown(
							selectedOptions = selectedWeekDays,
							optionLabel = { it.label },
							onOptionSelected = { selectedWeekDays = it },
							label = "On",
							options = ReminderDayOfWeek.values().toSet(),
							modifier = Modifier.weight(2f)
						)
					}

				}
			}

		}
	}
}
