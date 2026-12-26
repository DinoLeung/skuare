package xyz.d1n0.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.sharp.Home
import androidx.compose.material.icons.sharp.Public
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import xyz.d1n0.kasio.model.Clock
import xyz.d1n0.kasio.model.DstSettings
import xyz.d1n0.kasio.model.HomeClock
import xyz.d1n0.kasio.model.WorldClock
import xyz.d1n0.ui.text.displayCity
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

/**
 * Shows a clock. If [onPin] is set, pressing and holding the card opens a menu with a "Pin" option.
 * A [pinned] clock is the one shown on the watch's home screen, and gets an accent-coloured border,
 * which screen readers hear as a state.
 */
@Composable
fun ClockCard(
	clock: Clock,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	pinned: Boolean = false,
	onPin: (() -> Unit)? = null,
) {
	var menuExpanded by remember { mutableStateOf(false) }
	val pinnedState = stringResource(Res.string.clock_pinned)

	Box(modifier = modifier, propagateMinConstraints = true) {
		CardView(
			modifier = if (pinned) Modifier.semantics { stateDescription = pinnedState } else Modifier,
			enabled = enabled,
			onClick = onClick,
			onLongClick = onPin?.let { { menuExpanded = true } },
			onLongClickLabel = onPin?.let { stringResource(Res.string.clock_pin) },
			border = if (pinned) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
			leadingIcon = {
				if (clock is HomeClock) {
					Icon(
						imageVector = Icons.Sharp.Home,
						contentDescription = stringResource(Res.string.clock_home_time),
					)
				} else {
					Icon(
						imageVector = Icons.Sharp.Public,
						contentDescription = stringResource(Res.string.clock_world_time),
					)
				}
			},
			title = {
				Text(
					text = clock.timeZone.displayCity,
					style = MaterialTheme.typography.headlineSmall,
				)
			},
			indicator = {
				AssistChip(
					// what the watch uses, auto DST turns it on when the city's DST starts
					enabled = clock.dstSettings.enable,
					label = { Text(stringResource(Res.string.clock_dst)) },
					onClick = onClick,
				)
			},
			content = {
				Text(
					text = clock.offsetString(),
					textAlign = TextAlign.End,
					modifier = Modifier.fillMaxWidth(),
					style = MaterialTheme.typography.titleMedium,
				)
			},
		)

		onPin?.let { pin ->
			DropdownMenu(
				expanded = menuExpanded,
				onDismissRequest = { menuExpanded = false },
			) {
				DropdownMenuItem(
					text = { Text(stringResource(Res.string.clock_pin)) },
					leadingIcon = { Icon(imageVector = Icons.Outlined.PushPin, contentDescription = null) },
					onClick = {
						menuExpanded = false
						pin()
					},
				)
			}
		}
	}
}

@Preview
@Composable
private fun ClockCardPreview() {
	SkuareTheme {
		Column {
			ClockCard(
				clock = HomeClock.fromTimeZoneId(30335, DstSettings(false, true)),
				pinned = true,
				onClick = {},
			)
			ClockCard(
				clock = WorldClock.fromTimeZoneId(95, DstSettings(true, false)),
				onClick = {},
				onPin = {},
			)
		}
	}
}
