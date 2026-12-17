package xyz.d1n0.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
fun PickerField(
	value: String,
	label: String,
	onClickLabel: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
) {
	Box(modifier = modifier.height(IntrinsicSize.Min)) {
		OutlinedTextField(
			value = value,
			onValueChange = {},
			label = { Text(label) },
			singleLine = true,
			readOnly = true,
			enabled = enabled,
			modifier = Modifier
				.fillMaxWidth()
				.focusProperties { canFocus = false }
				.clearAndSetSemantics {},
		)
		Box(
			modifier = Modifier
				.fillMaxSize()
				.padding(top = 8.dp)
				.clip(MaterialTheme.shapes.extraSmall)
				.clickable(enabled = enabled, onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
				.semantics {
					contentDescription = label
					stateDescription = value
				},
		)
	}
}
