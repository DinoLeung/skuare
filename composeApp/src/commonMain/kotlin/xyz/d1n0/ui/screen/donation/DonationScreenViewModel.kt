package xyz.d1n0.ui.screen.donation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.d1n0.donation.DonationOption
import xyz.d1n0.donation.DonationResult
import xyz.d1n0.donation.DonationStore
import xyz.d1n0.donation.DonationTier

data class DonationUiState(
	/** Null while the store is asked, empty if it offers nothing. */
	val options: List<DonationOption>? = null,
	val isDonating: Boolean = false,
	/** How the last donation ended, null before one and after a cancelled one. */
	val result: DonationResult? = null,
)

class DonationScreenViewModel(private val store: DonationStore) : ViewModel() {
	private val _state = MutableStateFlow(DonationUiState())
	val state = _state.asStateFlow()

	init {
		load()
	}

	fun load() {
		_state.update { it.copy(options = null) }
		viewModelScope.launch {
			val options = store.options()
			_state.update { it.copy(options = options) }
		}
	}

	fun donate(tier: DonationTier) {
		// one purchase sheet at a time, a second tap may come before the store shows it
		if (_state.value.isDonating) return
		_state.update { it.copy(isDonating = true, result = null) }
		viewModelScope.launch {
			val result = store.donate(tier)
			_state.update {
				it.copy(isDonating = false, result = result.takeIf { r -> r != DonationResult.Cancelled })
			}
		}
	}
}
