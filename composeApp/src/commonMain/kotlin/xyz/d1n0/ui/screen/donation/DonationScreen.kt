package xyz.d1n0.ui.screen.donation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import xyz.d1n0.donation.DonationOption
import xyz.d1n0.donation.DonationResult
import xyz.d1n0.donation.DonationTier
import xyz.d1n0.resources.*
import xyz.d1n0.ui.theme.SkuareTheme

@Composable
fun DonationScreen(onBack: () -> Unit) {
	val viewModel = koinViewModel<DonationScreenViewModel>()
	val state by viewModel.state.collectAsStateWithLifecycle()

	DonationScreenContent(
		state = state,
		onBack = onBack,
		onDonate = viewModel::donate,
		onRetry = viewModel::load,
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DonationScreenContent(
	state: DonationUiState,
	onBack: () -> Unit,
	onDonate: (DonationTier) -> Unit,
	onRetry: () -> Unit,
) {
	Scaffold(
		topBar = {
			TopAppBar(
				title = { Text(stringResource(Res.string.donate_title)) },
				navigationIcon = {
					IconButton(onClick = onBack) {
						Icon(
							Icons.AutoMirrored.Filled.ArrowBack,
							contentDescription = stringResource(Res.string.donate_back),
						)
					}
				},
			)
		},
	) { scaffoldPadding ->
		Column(
			modifier = Modifier
				.fillMaxSize()
				.padding(scaffoldPadding)
				.verticalScroll(rememberScrollState())
				.padding(16.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Text(stringResource(Res.string.donate_description), modifier = Modifier.fillMaxWidth())
			val options = state.options
			when {
				options == null -> CircularProgressIndicator()
				options.isEmpty() -> {
					Text(stringResource(Res.string.donate_unavailable), modifier = Modifier.fillMaxWidth())
					OutlinedButton(onClick = onRetry) { Text(stringResource(Res.string.donate_retry)) }
				}

				else -> options.forEach { option ->
					Button(
						onClick = { onDonate(option.tier) },
						enabled = !state.isDonating,
						modifier = Modifier.fillMaxWidth(),
					) {
						Text(option.price)
					}
				}
			}
			state.result?.let { result ->
				val message = when (result) {
					DonationResult.Completed -> Res.string.donate_thanks
					DonationResult.Pending -> Res.string.donate_pending
					DonationResult.Failed, DonationResult.Cancelled -> Res.string.donate_failed
				}
				Text(
					text = stringResource(message),
					color = if (result == DonationResult.Failed) MaterialTheme.colorScheme.error
					else MaterialTheme.colorScheme.onSurface,
					// read out by screen readers, the purchase sheet covered it while it changed
					modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
				)
			}
		}
	}
}

@Preview
@Composable
private fun DonationScreenPreview() {
	SkuareTheme {
		DonationScreenContent(
			state = DonationUiState(
				options = DonationTier.entries.zip(listOf("$5.00", "$10.00", "$15.00", "$20.00"))
					.map { (tier, price) -> DonationOption(tier, price) },
				result = DonationResult.Completed,
			),
			onBack = {},
			onDonate = {},
			onRetry = {},
		)
	}
}
