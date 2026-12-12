package xyz.d1n0.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalTime
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.kasio.helper.toHHMMString
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * A read-only time field that opens a time picker when tapped.
 *
 * @param contentDescription Read out by screen readers before the time, e.g. the alarm's name.
 *        Without it the time alone names the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerField(
	value: LocalTime,
	onValueChange: (LocalTime) -> Unit,
	leadingIcon: @Composable() (() -> Unit)? = null,
	enabled: Boolean = true,
	modifier: Modifier = Modifier,
	contentDescription: String? = null,
) {
	var expanded by remember { mutableStateOf(false) }
	val time = value.toHHMMString()

	Box(
		modifier = modifier.height(IntrinsicSize.Min).width(IntrinsicSize.Min)
	) {
		OutlinedTextField(
			value = time,
			onValueChange = { /* no-op */ },
//			textStyle = TextStyle(fontSize = TextUnit(value = 3.5f, type = TextUnitType.Em)),
			readOnly = true,
			enabled = enabled,
			leadingIcon = leadingIcon,
			colors = ExposedDropdownMenuDefaults.textFieldColors(),
			// the overlay below takes the taps, so screen readers and keyboard focus reach the field
			// there as one control
			modifier = Modifier.fillMaxWidth()
				.focusProperties { canFocus = false }
				.clearAndSetSemantics {}
		)
		Surface(
			modifier = Modifier
				.fillMaxSize()
				.padding(top = 8.dp)
				.clip(MaterialTheme.shapes.extraSmall)
				.clickable(
					enabled = enabled,
					onClickLabel = stringResource(Res.string.common_change_time),
					role = Role.Button,
				) { expanded = true }
				.semantics {
					if (contentDescription != null) {
						this.contentDescription = contentDescription
						stateDescription = time
					} else {
						this.contentDescription = time
					}
				},
			color = Color.Transparent,
		) {}

	}

	TimePickerDialog(
		time = value,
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
private fun TimePickerFieldPreview() {
	SkuareTheme {
		var time by remember { mutableStateOf(LocalTime(hour = 10, minute = 10)) }

		Column(
			modifier = Modifier.fillMaxSize(),
			horizontalAlignment = Alignment.Start,
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			TimePickerField(
				value = time,
				onValueChange = { time = it },
				leadingIcon = {
					Icon(
						imageVector = Icons.Outlined.Alarm,
						contentDescription = "Alarm"
					)
				},
				enabled = false,
				modifier = Modifier.fillMaxWidth()
			)
			TimePickerField(
				value = time,
				onValueChange = { time = it },
				leadingIcon = {
					Icon(
						imageVector = Icons.Outlined.Snooze,
						contentDescription = "Snooze Alarm"
					)
				},
				enabled = true,
				modifier = Modifier.fillMaxWidth()
			)
		}
	}
}
