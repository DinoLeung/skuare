package xyz.d1n0.ui.screen.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.d1n0.kasio.model.ReminderTitle
import xyz.d1n0.ui.component.ReminderCard
import xyz.d1n0.ui.text.userMessage
import xyz.d1n0.ui.theme.SkuareTheme
import org.jetbrains.compose.resources.stringResource
import xyz.d1n0.resources.*

@Composable
fun RemindersScreen(viewModel: RemindersScreenViewModel) {
	val state by viewModel.uiState.collectAsStateWithLifecycle()

	LaunchedEffect(Unit) {
		if (state.isInitialized == false) viewModel.onEvent(RemindersUiEvent.RequestReminders)
	}

	RemindersScreenContent(
		state = state,
		onEvent = { viewModel.onEvent(it) },
	)
}

@Composable
private fun RemindersScreenContent(
	state: ReminderUiState,
	onEvent: (RemindersUiEvent) -> Unit,
) {
	LazyColumn(
		state = rememberLazyListState(),
		modifier = Modifier.fillMaxSize(),
		contentPadding = PaddingValues(8.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		state.reminders.forEachIndexed { index, reminder ->
			item {
				ReminderCard(
					modifier = Modifier.fillMaxWidth(),
					number = index + 1,
					reminder = reminder,
					label = stringResource(Res.string.reminder_name, index + 1),
					titleText = state.titleTexts[index],
					titleEnabled = state.isTitlesInitialized && state.isLoading == false,
					titleIsError = state.pendingTitleErrors[index] != null,
					titleSupportingText = { state.pendingTitleErrors[index]?.let { Text(it.userMessage) } },
					configEnabled = state.isConfigsInitialized && state.isLoading == false,
					configError = state.pendingConfigErrors[index],
					onTitleChange = {
						onEvent(RemindersUiEvent.ReminderTitleChange(index = index, title = it))
					},
					toggleChange = {
						onEvent(RemindersUiEvent.ReminderToggle(index = index, enable = it))
					},
					recurrenceChange = {
						onEvent(RemindersUiEvent.ReminderRecurrenceChange(index = index, recurrence = it))
					},
					startDateChange = {
						onEvent(RemindersUiEvent.ReminderStartDateChange(index = index, date = it))
					},
					endDateChange = {
						onEvent(RemindersUiEvent.ReminderEndDateChange(index = index, date = it))
					},
					daysOfWeekChange = {
						onEvent(RemindersUiEvent.ReminderDaysChange(index = index, days = it))
					},
					onReset = { onEvent(RemindersUiEvent.ReminderReset(index = index)) },
				)
			}
		}
	}
}

@Preview(showBackground = true)
@Composable
private fun RemindersScreenPreview() {
	SkuareTheme {
		RemindersScreenContent(
			state = ReminderUiState(
				isTitlesInitialized = true,
				isTitlesLoading = false,
				pendingTitles = listOf(
					ReminderTitle("Doctor appointment"),
					ReminderTitle("Pay rent"),
					ReminderTitle("Water plants"),
					ReminderTitle("Call family"),
					ReminderTitle("Anniversary"),
				),
				isConfigsInitialized = true,
				isConfigsLoading = false,
			),
			onEvent = {},
		)
	}
}
