package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.sharp.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.model.Reminder
import xyz.d1n0.kasio.model.ReminderConfig
import xyz.d1n0.kasio.model.ReminderTitle
import xyz.d1n0.ui.text.label
import xyz.d1n0.ui.text.userMessage
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * A reminder's title, switch and schedule, with a menu beside the switch to reset it.
 *
 * @param number The reminder's number, from 1, named in the reset dialog.
 * @param label Names the reminder for screen readers, on its switch, e.g. Reminder 3.
 * @param onReset Called after confirming the reset in a dialog.
 */
@Composable
fun ReminderCard(
	modifier: Modifier = Modifier,
	number: Int,
	reminder: Reminder,
	label: String,

	titleText: String = reminder.title.value,
	onTitleChange: (String) -> Unit,
	titleEnabled: Boolean = true,
	titleIsError: Boolean = false,
	titleSupportingText: @Composable (() -> Unit)? = null,

	toggleChange: (Boolean) -> Unit,
	recurrenceChange: (ReminderRecurrence) -> Unit,
	startDateChange: (LocalDate) -> Unit,
	endDateChange: (LocalDate) -> Unit,
	daysOfWeekChange: (Set<ReminderDayOfWeek>) -> Unit,
	onReset: () -> Unit,

	configEnabled: Boolean = true,
	configError: Throwable? = null,
) {
	var showResetDialog by remember { mutableStateOf(false) }

	CardView(modifier = Modifier.fillMaxWidth()) {
		Column(
			modifier = Modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(8.dp),
			horizontalAlignment = Alignment.CenterHorizontally
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				SwitchField(
					title = {
						OutlinedTextField(
							modifier = Modifier.fillMaxWidth(),
							value = titleText,
							label = { Text(stringResource(Res.string.reminder_title)) },
							onValueChange = { onTitleChange(it.toSingleLine()) },
							enabled = titleEnabled,
							isError = titleIsError,
							supportingText = titleSupportingText,
							singleLine = true
						)
					},
					check = reminder.config.enable,
					onCheckedChange = toggleChange,
					enabled = configEnabled,
					switchLabel = label,
					modifier = Modifier.weight(1f)
				)
				ReminderMenu(
					enabled = titleEnabled && configEnabled,
					onReset = { showResetDialog = true },
				)
			}

			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				Box(modifier = Modifier.weight(1f)) {
					EnumDropdown(
						selectedOption = reminder.config.recurrence,
						optionLabel = { stringResource(it.label) },
						options = ReminderRecurrence.values().toSet(),
						label = stringResource(Res.string.reminder_recurrence),
						onOptionSelected = recurrenceChange,
						enabled = configEnabled,
					)
				}
				Box(modifier = Modifier.weight(2f)) {
					when (reminder.config.recurrence) {
						ReminderRecurrence.ONCE -> {
							SingleDatePickerField(
								value = reminder.config.startDate,
								onValueChange = {
									startDateChange(it)
									endDateChange(it)
								},
								modifier = Modifier.fillMaxWidth(),
								label = stringResource(Res.string.reminder_date_on),
								enabled = configEnabled
							)
						}

						ReminderRecurrence.REPEAT_DAILY -> {
							Row(
								horizontalArrangement = Arrangement.spacedBy(8.dp),
							) {
								SingleDatePickerField(
									value = reminder.config.startDate,
									onValueChange = { startDateChange(it) },
									modifier = Modifier.weight(1f),
									label = stringResource(Res.string.reminder_from),
									enabled = configEnabled
								)
								SingleDatePickerField(
									value = reminder.config.endDate,
									onValueChange = { endDateChange(it) },
									modifier = Modifier.weight(1f),
									label = stringResource(Res.string.reminder_to),
									enabled = configEnabled
								)
							}
						}

						ReminderRecurrence.REPEAT_WEEKLY -> {
							EnumDropdown(
								selectedOptions = reminder.config.daysOfWeek,
								optionLabel = { it.label },
								options = ReminderDayOfWeek.values().toSet(),
								onOptionSelected = { daysOfWeekChange(it) },
								allSelectedText = stringResource(Res.string.reminder_every_day),
								noneSelectedText = stringResource(Res.string.reminder_never),
								label = stringResource(Res.string.reminder_days_on),
								enabled = configEnabled
							)
						}

						ReminderRecurrence.REPEAT_MONTHLY, ReminderRecurrence.REPEAT_YEARLY -> {
							SingleDatePickerField(
								value = reminder.config.startDate,
								onValueChange = {
									startDateChange(it)
									endDateChange(it)
								},
								modifier = Modifier.fillMaxWidth(),
								label = stringResource(Res.string.reminder_starts_on),
								enabled = configEnabled
							)
						}
					}
				}
			}
			configError?.let { ErrorText(text = it.userMessage) }
		}
	}

	if (showResetDialog) {
		AlertDialog(
			onDismissRequest = { showResetDialog = false },
			title = { Text(stringResource(Res.string.reminder_reset_title, number)) },
			text = { Text(stringResource(Res.string.reminder_reset_text)) },
			confirmButton = {
				TextButton(onClick = {
					showResetDialog = false
					onReset()
				}) { Text(stringResource(Res.string.reminder_reset)) }
			},
			dismissButton = {
				TextButton(onClick = { showResetDialog = false }) { Text(stringResource(Res.string.common_cancel)) }
			},
		)
	}
}

@Composable
private fun ReminderMenu(enabled: Boolean, onReset: () -> Unit) {
	var expanded by remember { mutableStateOf(false) }
	// the box anchors the menu to the button
	Box {
		IconButton(onClick = { expanded = true }, enabled = enabled) {
			Icon(Icons.Sharp.MoreVert, contentDescription = stringResource(Res.string.common_more_options))
		}
		DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
			DropdownMenuItem(
				text = { Text(stringResource(Res.string.reminder_reset)) },
				onClick = {
					expanded = false
					onReset()
				},
			)
		}
	}
}

@Preview
@Composable
private fun ReminderCardPreview() {
	SkuareTheme {
		Column {
			ReminderCard(
				number = 1,
				label = "Reminder 1",
				reminder = Reminder(
					ReminderTitle("Reminder once"),
					ReminderConfig(
						enable = true,
						recurrence = ReminderRecurrence.ONCE,
						startDate = LocalDate(year = 2025, month = 1, day = 1),
						endDate = LocalDate(year = 2025, month = 1, day = 1),
						daysOfWeek = setOf<ReminderDayOfWeek>(),
					)
				),
				onTitleChange = {},
				toggleChange = {},
				recurrenceChange = {},
				startDateChange = {},
				endDateChange = {},
				daysOfWeekChange = {},
				onReset = {},
			)
			ReminderCard(
				number = 2,
				label = "Reminder 2",
				reminder = Reminder(
					ReminderTitle("Reminder Daily"),
					ReminderConfig(
						enable = true,
						recurrence = ReminderRecurrence.REPEAT_DAILY,
						startDate = LocalDate(year = 2025, month = 1, day = 1),
						endDate = LocalDate(year = 2025, month = 12, day = 31),
						daysOfWeek = setOf<ReminderDayOfWeek>(),
					)
				),
				onTitleChange = {},
				toggleChange = {},
				recurrenceChange = {},
				startDateChange = {},
				endDateChange = {},
				daysOfWeekChange = {},
				onReset = {},
			)
			ReminderCard(
				number = 3,
				label = "Reminder 3",
				reminder = Reminder(
					ReminderTitle("Reminder weekly"),
					ReminderConfig(
						enable = true,
						recurrence = ReminderRecurrence.REPEAT_WEEKLY,
						startDate = LocalDate(year = 2025, month = 1, day = 1),
						endDate = LocalDate(year = 2025, month = 1, day = 1),
						daysOfWeek = setOf(
							ReminderDayOfWeek.MONDAY,
							ReminderDayOfWeek.WEDNESDAY,
							ReminderDayOfWeek.FRIDAY
						)
					)
				),
				onTitleChange = {},
				toggleChange = {},
				recurrenceChange = {},
				startDateChange = {},
				endDateChange = {},
				daysOfWeekChange = {},
				onReset = {},
			)
			ReminderCard(
				number = 4,
				label = "Reminder 4",
				reminder = Reminder(
					ReminderTitle("Reminder monthly"),
					ReminderConfig(
						enable = true,
						recurrence = ReminderRecurrence.REPEAT_MONTHLY,
						startDate = LocalDate(year = 2025, month = 6, day = 13),
						endDate = LocalDate(year = 2025, month = 6, day = 13),
						daysOfWeek = setOf<ReminderDayOfWeek>(),
					)
				),
				onTitleChange = {},
				toggleChange = {},
				recurrenceChange = {},
				startDateChange = {},
				endDateChange = {},
				daysOfWeekChange = {},
				onReset = {},
			)
			ReminderCard(
				number = 5,
				label = "Reminder 5",
				reminder = Reminder(
					ReminderTitle("Reminder yearly"),
					ReminderConfig(
						enable = true,
						recurrence = ReminderRecurrence.REPEAT_YEARLY,
						startDate = LocalDate(year = 2025, month = 6, day = 9),
						endDate = LocalDate(year = 2025, month = 6, day = 9),
						daysOfWeek = setOf<ReminderDayOfWeek>(),
					)
				),
				onTitleChange = {},
				toggleChange = {},
				recurrenceChange = {},
				startDateChange = {},
				endDateChange = {},
				daysOfWeekChange = {},
				onReset = {},
			)
		}
	}
}
