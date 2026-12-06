package xyz.d1n0.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.lib.constant.AutoSyncDelay
import xyz.d1n0.ui.text.userMessage
import xyz.d1n0.ui.theme.SkuareTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SliderField(
	modifier: Modifier = Modifier,
	label: String,
	enabled: Boolean = true,
	value: Int,
	range: IntRange,
	onValueChange: (Int) -> Unit,
	error: Throwable?,
	supportingText: String? = null,
) {
	var textFieldValue by remember {
		mutableStateOf(
			TextFieldValue(
				text = value.toString(),
				selection = TextRange(value.toString().length)
			)
		)
	}

	LaunchedEffect(value) {
		textFieldValue =
			TextFieldValue(text = value.toString(), selection = TextRange(value.toString().length))
	}

	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)
		) {
			Text(
				text = label,
				style = MaterialTheme.typography.bodyMedium,
				modifier = modifier.weight(5f),
			)
			OutlinedTextField(
				value = textFieldValue,
				onValueChange = {
					textFieldValue = it.copy(selection = TextRange(it.text.length))
					// e.g. a lone "-" isn't a number yet
					it.text.toIntOrNull()?.let(onValueChange)
				},
				enabled = enabled,
				keyboardOptions = KeyboardOptions.Default.copy(keyboardType = KeyboardType.Number),
				isError = error != null,
				// the label sits beside the field rather than in it, so name it for screen readers
				modifier = modifier.weight(1f).semantics { contentDescription = label },
			)
		}
		Slider(
			enabled = enabled,
			value = value.toFloat(),
			// stops between the ends, so every whole number in range is one stop
			steps = (range.last - range.first - 1).coerceAtLeast(0),
			valueRange = range.first.toFloat()..range.last.toFloat(),
			onValueChange = { onValueChange(it.roundToInt()) },
			modifier = modifier.semantics { contentDescription = label },
		)
		val errorMessage = error?.userMessage
		if (errorMessage != null) {
			ErrorText(text = errorMessage)
		} else if (supportingText != null) {
			Text(
				text = supportingText,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.fillMaxWidth(),
			)
		}
	}

}

@Preview
@Composable
private fun SliderPreview() {
	SkuareTheme {

		var delay by remember { mutableStateOf(AutoSyncDelay(30)) }
		var error: Throwable? by remember { mutableStateOf(null) }

		fun update(value: Int) {
			runCatching {
				AutoSyncDelay(value)
			}.fold(
				onSuccess = {
					delay = it
					error = null
				},
				onFailure = { error = it },
			)
		}

		Column(
			modifier = Modifier
				.fillMaxSize()
				.safeContentPadding(),
			verticalArrangement = Arrangement.spacedBy(8.dp)
		) {
			CardView(modifier = Modifier.fillMaxWidth()) {
				SliderField(
					modifier = Modifier.fillMaxWidth(),
					label = "test",
					enabled = true,
					value = delay.minutes,
					range = 0..59,
					onValueChange = {
						update(it)
					},
					error = error,
				)
			}
		}
	}
}
