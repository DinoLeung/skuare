package xyz.d1n0.ui.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import xyz.d1n0.kasio.constant.AutoSyncDelay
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
		val errorMessage = error?.userMessage
		val isError = errorMessage != null
		// OutlinedTextField with the label beside the box instead of in it. The label is drawn in
		// the field's decoration so screen readers read it as part of the field, which merges its
		// children. A contentDescription on the field would name it too, but then TalkBack reads
		// and moves through the description instead of the number typed in.
		val colors = OutlinedTextFieldDefaults.colors()
		val interactionSource = remember { MutableInteractionSource() }
		val focused by interactionSource.collectIsFocusedAsState()
		val textColor = when {
			!enabled -> colors.disabledTextColor
			isError -> colors.errorTextColor
			focused -> colors.focusedTextColor
			else -> colors.unfocusedTextColor
		}
		// room for the box's padding and two digits at any text size
		val boxWidth = with(LocalDensity.current) { LocalTextStyle.current.fontSize.toDp() } * 2 + 32.dp
		CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
			BasicTextField(
				value = textFieldValue,
				onValueChange = {
					textFieldValue = it.copy(selection = TextRange(it.text.length))
					// e.g. a lone "-" isn't a number yet
					it.text.toIntOrNull()?.let(onValueChange)
				},
				modifier = Modifier.fillMaxWidth().semantics {
					if (errorMessage != null) error(errorMessage)
				},
				enabled = enabled,
				singleLine = true,
				textStyle = LocalTextStyle.current.merge(TextStyle(color = textColor)),
				cursorBrush = SolidColor(if (isError) colors.errorCursorColor else colors.cursorColor),
				keyboardOptions = KeyboardOptions.Default.copy(keyboardType = KeyboardType.Number),
				interactionSource = interactionSource,
				decorationBox = { innerTextField ->
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(8.dp)
					) {
						Text(
							text = label,
							style = MaterialTheme.typography.bodyMedium,
							modifier = Modifier.weight(1f),
						)
						Box(modifier = Modifier.width(boxWidth)) {
							OutlinedTextFieldDefaults.DecorationBox(
								value = textFieldValue.text,
								innerTextField = innerTextField,
								enabled = enabled,
								singleLine = true,
								visualTransformation = VisualTransformation.None,
								interactionSource = interactionSource,
								isError = isError,
								colors = colors,
							)
						}
					}
				},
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
