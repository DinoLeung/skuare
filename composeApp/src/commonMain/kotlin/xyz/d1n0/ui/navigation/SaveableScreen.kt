package xyz.d1n0.ui.navigation

import kotlinx.coroutines.flow.StateFlow

data class SaveState(
	val hasUpdates: Boolean = false,
	val isLoading: Boolean = false,
	val hasErrors: Boolean = false,
) {
	val canSave: Boolean
		get() = hasUpdates && isLoading == false && hasErrors == false
}

/**
 * Implemented by nav bar screen view models so [NavBarScaffold] can show a single save FAB
 * for unsaved changes across all tabs.
 */
interface SaveableScreen {
	val saveState: StateFlow<SaveState>

	/**
	 * Writes pending changes to the watch, suspending until it has been read back.
	 *
	 * @return False if the watch didn't take one of the changes, see [xyz.d1n0.ui.boilerplate.wasTaken].
	 */
	suspend fun save(): Boolean
}
