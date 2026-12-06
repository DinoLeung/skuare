package xyz.d1n0.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.ui.text.LocalLocaleFormatter
import xyz.d1n0.ui.text.formatShortDate
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SingleDatePickerField(
	value: LocalDate,
	onValueChange: (LocalDate) -> Unit,
	label: String,
	leadingIcon: @Composable() (() -> Unit)? = null,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
) {
	var expanded by remember { mutableStateOf(false) }
	val date = LocalLocaleFormatter.current.formatShortDate(value)

	Box(
		modifier = modifier.height(IntrinsicSize.Min).width(IntrinsicSize.Min)
	) {
		OutlinedTextField(
			value = date,
			singleLine = true,
			readOnly = true,
			enabled = enabled,
			onValueChange = { /* no-op */ },
//			textStyle = TextStyle(fontSize = TextUnit(value = 3.5f, type = TextUnitType.Em)),
			label = { Text(label) },
			leadingIcon = leadingIcon,
			colors = ExposedDropdownMenuDefaults.textFieldColors(),
			// the overlay below takes the taps, so screen readers read the field there as one control
			modifier = Modifier.fillMaxWidth().clearAndSetSemantics {}
		)
		Surface(
			modifier = Modifier
				.fillMaxSize()
				.padding(top = 8.dp)
				.clip(MaterialTheme.shapes.extraSmall)
				.clickable(
					enabled = enabled,
					onClickLabel = stringResource(Res.string.common_change_date),
					role = Role.Button,
				) { expanded = true }
				.semantics {
					contentDescription = label
					stateDescription = date
				},
			color = Color.Transparent,
		) {}

	}

	SingleDatePickerDialog(
		date = value,
		visible = expanded,
		onConfirm = {
			onValueChange(it)
			expanded = false
		},
		onDismiss = { expanded = false },
	)
}

@Preview
@Composable
private fun SingleDatePickerFieldPreview() {
	SkuareTheme {
		var date by remember { mutableStateOf(LocalDate(2025, 6, 9)) }

		Column(
			modifier = Modifier.fillMaxSize(),
			horizontalAlignment = Alignment.Start,
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			SingleDatePickerField(
				value = date,
				onValueChange = { date = it },
				label = "on",
				leadingIcon = {
					Icon(
						imageVector = Icons.Outlined.CalendarMonth,
						contentDescription = "Alarm"
					)
				},
				enabled = false,
				modifier = Modifier.fillMaxWidth()
			)
			SingleDatePickerField(
				value = date,
				onValueChange = { date = it },
				label = "on",
				leadingIcon = {
					Icon(
						imageVector = Icons.Outlined.CalendarToday,
						contentDescription = "Snooze Alarm"
					)
				},
				enabled = true,
				modifier = Modifier.fillMaxWidth()
			)
		}
	}
}
