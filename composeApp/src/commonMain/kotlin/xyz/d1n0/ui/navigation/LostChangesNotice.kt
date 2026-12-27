package xyz.d1n0.ui.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tells the paired watch list that changes didn't reach a watch before it disconnected. The watch
 * screens close then, taking their own message with them.
 */
class LostChangesNotice {
	private val _pending = MutableStateFlow(false)

	/** Whether there is a notice the list hasn't shown yet. */
	val pending: StateFlow<Boolean> = _pending.asStateFlow()

	fun raise() {
		_pending.value = true
	}

	fun dismiss() {
		_pending.value = false
	}
}
