package xyz.d1n0.ui.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.ui.text.joinLocalized
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * Asks before leaving the watch screens for the paired watch list while tabs have unsaved
 * changes, which leaving discards. The watch stays connected.
 *
 * @param unsavedTabs Names of the tabs with unsaved changes, e.g. Alarms.
 * @param onLeave Leaves the watch screens, discarding the changes.
 */
@Composable
fun LeaveDialog(
	unsavedTabs: List<String>,
	onLeave: () -> Unit,
	onDismiss: () -> Unit,
) {
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(Res.string.leave_title)) },
		text = {
			Text(stringResource(Res.string.leave_unsaved_changes, unsavedTabs.joinLocalized()))
		},
		confirmButton = {
			TextButton(onClick = onLeave) { Text(stringResource(Res.string.leave_confirm)) }
		},
		dismissButton = {
			TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
		},
	)
}

@Preview
@Composable
private fun LeaveDialogPreview() {
	SkuareTheme {
		LeaveDialog(unsavedTabs = listOf("Alarms", "Settings"), onLeave = {}, onDismiss = {})
	}
}
