package xyz.d1n0.ui.navigation

/**
 * Holds on to watch screens with unsaved changes while another watch's replace them, until those
 * have their watch. Should it be gone before, they are brought back.
 *
 * @param T what brings the screens back
 * @param discard throws away the screens held on to, their view models included
 */
class SetAsideScreens<T : Any>(private val discard: () -> Unit) {
	private var held: T? = null

	/**
	 * Another watch's screens are about to be opened. [screens] are held on to if they are [shown]
	 * with [unsavedTabs]: true then, for their navigation state to be saved. Opened from anywhere
	 * else, e.g. the list, whatever was still held is dropped: back left it behind.
	 */
	fun onReplace(shown: Boolean, unsavedTabs: List<String>, screens: () -> T): Boolean {
		if (!shown) drop()
		val keep = shown && unsavedTabs.isNotEmpty()
		if (keep) held = screens()
		return keep
	}

	/** The screens held on to aren't needed any more, e.g. the new ones have their watch. */
	fun drop() {
		if (held == null) return
		held = null
		discard()
	}

	/** The new screens closed. Returns the ones to bring back, if any, no longer held. */
	fun takeBack(): T? = held.also { held = null }
}
