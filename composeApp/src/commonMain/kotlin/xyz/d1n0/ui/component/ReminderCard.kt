package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.sharp.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import kotlinx.datetime.LocalDate
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.kasio.constant.ReminderDayOfWeek
import xyz.d1n0.kasio.constant.ReminderRecurrence
import xyz.d1n0.kasio.model.Reminder
import xyz.d1n0.kasio.model.ReminderConfig
import xyz.d1n0.kasio.model.ReminderTitle
import xyz.d1n0.ui.text.LocalLocaleFormatter
import xyz.d1n0.ui.text.formatShortDate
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

			BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
				val recurrenceWidth = recurrenceWidth()
				val rowWidth = maxWidth - RowSpacing
				val datesWidth = datesWidth(reminder.config, daysWidth = rowWidth / 3)
				// only Daily, with its two dates, moves them below the recurrence
				val stacked = reminder.config.recurrence == ReminderRecurrence.REPEAT_DAILY &&
					recurrenceWidth + datesWidth > rowWidth
				// on one row the date comes first, but the menu keeps at least a third of it
				val menuWidth = min(recurrenceWidth, max(rowWidth - datesWidth, rowWidth / 3))
				// with a very large font, From and To do not fit side by side on a row of their own
				val datesStacked = datesWidth > maxWidth

				val recurrence: @Composable (Modifier) -> Unit = { fieldModifier ->
					EnumDropdown(
						selectedOption = reminder.config.recurrence,
						optionLabel = { stringResource(it.label) },
						options = ReminderRecurrence.values().toSet(),
						label = stringResource(Res.string.reminder_recurrence),
						onOptionSelected = recurrenceChange,
						enabled = configEnabled,
						modifier = fieldModifier,
					)
				}
				val dates: @Composable () -> Unit = {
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
							val from: @Composable (Modifier) -> Unit = { fieldModifier ->
								SingleDatePickerField(
									value = reminder.config.startDate,
									onValueChange = { startDateChange(it) },
									modifier = fieldModifier,
									label = stringResource(Res.string.reminder_from),
									enabled = configEnabled
								)
							}
							val to: @Composable (Modifier) -> Unit = { fieldModifier ->
								SingleDatePickerField(
									value = reminder.config.endDate,
									onValueChange = { endDateChange(it) },
									modifier = fieldModifier,
									label = stringResource(Res.string.reminder_to),
									enabled = configEnabled
								)
							}
							StackOrRow(
								stacked = datesStacked,
								spacing = FieldSpacing,
								first = { from(Modifier.fillMaxWidth()) },
								second = { to(Modifier.fillMaxWidth()) },
							)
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
								enabled = configEnabled,
								modifier = Modifier.fillMaxWidth()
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

				StackOrRow(
					stacked = stacked,
					spacing = RowSpacing,
					firstWidth = menuWidth,
					first = { recurrence(Modifier.fillMaxWidth()) },
					second = dates,
				)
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

/**
 * [first] beside [second], or above it if [stacked]. It is one layout for both, so an open menu or
 * date picker in them stays open when the width changes, e.g. on rotation.
 *
 * @param spacing The space between them side by side, [FieldSpacing] is between them when stacked.
 * @param firstWidth The width of [first] beside [second], which takes the rest. Half each if null.
 */
@Composable
private fun StackOrRow(
	stacked: Boolean,
	spacing: Dp,
	first: @Composable () -> Unit,
	second: @Composable () -> Unit,
	firstWidth: Dp? = null,
) {
	Layout(
		contents = listOf<@Composable () -> Unit>(
			{ Box(propagateMinConstraints = true) { first() } },
			{ Box(propagateMinConstraints = true) { second() } },
		),
		modifier = Modifier.fillMaxWidth(),
	) { (firstMeasurables, secondMeasurables), constraints ->
		val width = constraints.maxWidth
		val gap = spacing.roundToPx()
		val startWidth = when {
			stacked -> width
			firstWidth != null -> firstWidth.roundToPx()
			else -> (width - gap) / 2
		}.coerceIn(0, width)
		val endWidth = if (stacked) width else (width - gap - startWidth).coerceAtLeast(0)
		val start = firstMeasurables.single().measure(Constraints.fixedWidth(startWidth))
		val end = secondMeasurables.single().measure(Constraints.fixedWidth(endWidth))
		if (stacked) {
			val below = start.height + FieldSpacing.roundToPx()
			layout(width, below + end.height) {
				start.placeRelative(0, 0)
				end.placeRelative(0, below)
			}
		} else {
			val height = maxOf(start.height, end.height)
			layout(width, height) {
				start.placeRelative(0, (height - start.height) / 2)
				end.placeRelative(startWidth + gap, (height - end.height) / 2)
			}
		}
	}
}

private val FieldSpacing = 8.dp

// less than FieldSpacing, to leave the second field more of a narrow card
private val RowSpacing = 4.dp

/** The space of a text field beside its value: the padding, and the arrow of a dropdown. */
private val FieldInsets = 32.dp
private val DropdownInsets = 68.dp

/** The width that shows each recurrence, and the field's label, in full. */
@Composable
private fun recurrenceWidth(): Dp {
	val typography = MaterialTheme.typography
	val longest = ReminderRecurrence.entries.maxOf {
		textWidth(stringResource(it.label), typography.bodyLarge)
	}
	val label = textWidth(stringResource(Res.string.reminder_recurrence), typography.bodySmall)
	return max(longest + DropdownInsets, label + FieldInsets)
}

/**
 * The narrowest width that shows the dates of [config] in full. A list of days of the week can be as
 * long as the choice, so Weekly asks for [daysWidth] and its field cuts off the rest.
 */
@Composable
private fun datesWidth(config: ReminderConfig, daysWidth: Dp): Dp {
	val formatter = LocalLocaleFormatter.current
	val style = MaterialTheme.typography.bodyLarge

	@Composable
	fun dateWidth(date: LocalDate): Dp =
		textWidth(formatter.formatShortDate(date), style) + FieldInsets

	return when (config.recurrence) {
		// From and To share the width equally
		ReminderRecurrence.REPEAT_DAILY ->
			max(dateWidth(config.startDate), dateWidth(config.endDate)) * 2 + FieldSpacing

		ReminderRecurrence.REPEAT_WEEKLY -> daysWidth

		ReminderRecurrence.ONCE,
		ReminderRecurrence.REPEAT_MONTHLY,
		ReminderRecurrence.REPEAT_YEARLY -> dateWidth(config.startDate)
	}
}

@Composable
private fun textWidth(text: String, style: TextStyle): Dp {
	val measurer = rememberTextMeasurer()
	return with(LocalDensity.current) { measurer.measure(text, style).size.width.toDp() }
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
