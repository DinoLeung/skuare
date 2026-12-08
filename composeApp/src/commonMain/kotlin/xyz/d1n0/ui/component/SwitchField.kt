package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.ui.theme.SkuareTheme

@Composable
fun SwitchField(
	modifier: Modifier = Modifier,
	title: @Composable() (() -> Unit),
	check: Boolean,
	onCheckedChange: ((Boolean) -> Unit)? = null,
	enabled: Boolean = true,
	// read out by screen readers for the switch, since a title with its own controls can't label it
	switchLabel: String? = null,
) {
	Row(
		modifier = modifier,
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Box(modifier = Modifier.weight(1f)) {
			title()
		}
		Box {
			Switch(
				checked = check,
				onCheckedChange = onCheckedChange,
				enabled = enabled,
				modifier = if (switchLabel != null) {
					Modifier.semantics { contentDescription = switchLabel }
				} else Modifier,
			)
		}
	}
}

@Composable
fun SwitchField(
	modifier: Modifier = Modifier,
	title: String,
	check: Boolean,
	onCheckedChange: ((Boolean) -> Unit)? = null,
	enabled: Boolean = true,
) {
	Row(
		// the whole row toggles, so screen readers read the title with the switch and the title is
		// a touch target too
		modifier = modifier
			.then(
				if (onCheckedChange != null) {
					// the switch drops its own 48 dp touch target once the row takes the click
					Modifier.heightIn(min = 48.dp).toggleable(
						value = check,
						onValueChange = onCheckedChange,
						enabled = enabled,
						role = Role.Switch,
					)
				} else Modifier
			),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(
			text = title,
			textAlign = TextAlign.Start,
			style = MaterialTheme.typography.bodyMedium,
			modifier = Modifier.weight(1f),
		)
		// the row handles the click
		Switch(
			checked = check,
			onCheckedChange = null,
			enabled = enabled,
		)
	}
}

@Preview
@Composable
private fun SwitchCardPreview() {
	SkuareTheme {
		Column(
			modifier = Modifier
				.fillMaxSize()
				.safeContentPadding()
		) {
			CardView(modifier = Modifier.fillMaxWidth()) {
				SwitchField(
					title = "Test 123",
					check = true,
					onCheckedChange = {},
					enabled = true,
					modifier = Modifier.fillMaxWidth()
				)
			}

			CardView(modifier = Modifier.fillMaxWidth()) {
				SwitchField(
					title = "Test 123",
					check = true,
					onCheckedChange = {},
					enabled = false,
					modifier = Modifier.fillMaxWidth()
				)
			}

			CardView(modifier = Modifier.fillMaxWidth()) {
				SwitchField(
					title = "Test 456",
					check = false,
					onCheckedChange = {},
					enabled = true,
					modifier = Modifier.fillMaxWidth()
				)
			}

			CardView(modifier = Modifier.fillMaxWidth()) {
				SwitchField(
					title = "Test 456",
					check = false,
					onCheckedChange = {},
					enabled = false,
					modifier = Modifier.fillMaxWidth()
				)
			}
		}
	}
}
