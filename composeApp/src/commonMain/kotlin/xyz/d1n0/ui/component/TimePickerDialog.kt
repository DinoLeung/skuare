package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.datetime.LocalTime
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
	time: LocalTime,
	visible: Boolean,
	onConfirm: (LocalTime) -> Unit,
	onDismiss: () -> Unit,
) {
	if (visible) {
		val state = rememberTimePickerState(
			initialHour = time.hour,
			initialMinute = time.minute,
			is24Hour = true
		)

		BasicAlertDialog(
			onDismissRequest = onDismiss,
			modifier = Modifier.wrapContentSize(),
			// The platform's default width is set when the window opens and does not follow a rotation. The
			// wide picker of a landscape phone (display and dial side by side) then overlapped itself.
			properties = DialogProperties(usePlatformDefaultWidth = false)
		) {
			Surface(
				modifier = Modifier.padding(horizontal = 16.dp).wrapContentSize(),
				shape = MaterialTheme.shapes.large,
				color = AlertDialogDefaults.containerColor,
				tonalElevation = AlertDialogDefaults.TonalElevation
			) {
				// a phone in landscape is lower than the picker and its button
				Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
					TimePicker(state = state)
					Spacer(modifier = Modifier.height(24.dp))
					TextButton(
						onClick = {
							onConfirm(LocalTime(hour = state.hour, minute = state.minute))
						},
						modifier = Modifier.align(Alignment.End)
					) { Text(stringResource(Res.string.common_confirm)) }
				}
			}
		}
	}
}


@Preview(showBackground = true, widthDp = 420, heightDp = 720)
@Composable
private fun TimePicketDialogPreview() {
	SkuareTheme {
		TimePickerDialog(
			time = LocalTime(hour = 10, minute = 10),
			visible = true,
			onConfirm = { },
			onDismiss = { }
		)
	}
}
