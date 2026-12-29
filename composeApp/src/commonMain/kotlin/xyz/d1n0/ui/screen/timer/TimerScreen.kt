package xyz.d1n0.ui.screen.timer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.d1n0.kasio.constant.TimerStatus
import xyz.d1n0.kasio.model.Timer
import xyz.d1n0.ui.component.TimerCard
import xyz.d1n0.ui.text.userMessage
import xyz.d1n0.ui.theme.SkuareTheme
import kotlin.time.Duration.Companion.minutes
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

@Composable
fun TimerScreen(viewModel: TimerScreenViewModel) {
	val state by viewModel.uiState.collectAsStateWithLifecycle()

	LaunchedEffect(Unit) {
		if (state.isInitialized == false)
			viewModel.onEvent(TimerUiEvent.RequestTimer)
	}

	TimerScreenContent(
		state = state,
		onEvent = { viewModel.onEvent(it) },
	)
}

@Composable
private fun TimerScreenContent(
	state: TimerUiState,
	onEvent: (TimerUiEvent) -> Unit,
) {
	Box(
		// the margin the other tabs have around their cards
		modifier = Modifier.fillMaxSize().padding(8.dp),
		contentAlignment = Alignment.Center,
	) {
		TimerCard(
			modifier = Modifier.fillMaxWidth(),
			timer = state.pendingTimer,
			onDurationChange = { onEvent(TimerUiEvent.TimerInputChange(it)) },
			enabled = state.isInitialized && state.isLoading == false,
			isError = state.hasErrors,
			supportingText = {
				state.pendingTimerError?.let { Text(it.userMessage) }
			}
		)
	}
}

@Preview(showBackground = true)
@Composable
private fun TimerScreenPreview() {
	val timer = Timer(duration = 10.minutes, status = TimerStatus.NOT_STARTED)

	SkuareTheme {
		TimerScreenContent(
			state = TimerUiState(
				isInitialized = true,
				isTimerLoading = false,
				savedTimer = timer,
				pendingTimer = timer,
			),
			onEvent = {},
		)
	}
}
