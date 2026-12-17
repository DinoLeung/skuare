package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.d1n0.lib.model.HomeTimezone
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.WorldTimezone
import xyz.d1n0.ui.text.displayCity

/**
 * @param offset The offset to show, e.g. from [Timezone.offsetString] with the picked DST settings.
 */
@Composable
internal fun TimeZoneResultRow(
	timeZone: Timezone,
	offset: String,
	selected: Boolean,
	onClick: () -> Unit,
) = PickerRow(
	text = timeZone.displayCity,
	label = timeZone.secondaryLabel,
	trailing = offset,
	selected = selected,
	onClick = onClick,
)

@Composable
internal fun PickerRow(
	text: String,
	selected: Boolean,
	onClick: () -> Unit,
	label: String? = null,
	trailing: String? = null,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = 64.dp)
			// one stop for screen readers, read as a radio button with the city
			.selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
			.padding(horizontal = 12.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		RadioButton(
			selected = selected,
			onClick = null,
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.padding(horizontal = 8.dp),
		) {
			Text(
				text = text,
				style = MaterialTheme.typography.bodyLarge,
			)
			label?.let {
				Text(
					text = it,
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		}
		trailing?.let {
			Text(
				text = it,
				style = MaterialTheme.typography.labelLarge,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
	}
}

private val Timezone.secondaryLabel: String?
	get() = when (this) {
		is WorldTimezone -> country.ifBlank { null }
		is HomeTimezone -> timeZone
		else -> null
	}
