package xyz.d1n0.ui.boilerplate

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Saves a section of a [xyz.d1n0.ui.navigation.SaveableScreen] with [write], one of the watch's
 * writes that reads the section back, e.g. [xyz.d1n0.kasio.model.writeAlarms], then ends the save
 * with [onReadBack]. It gets what the watch reported, null when the read-back failed.
 *
 * The section should then show what the watch reported, even when it's the old value because the
 * watch rejected the write. A screen's collector can't end the save then: the watch's state flow
 * doesn't emit a value equal to the one it holds. Without a reply the edit should stay, so it can
 * be saved again.
 *
 * The save also ends when it's cancelled, e.g. by a disconnect.
 */
suspend fun <S, T> MutableStateFlow<S>.writeAndReadBack(
	write: suspend () -> Result<T>,
	onReadBack: S.(reported: T?) -> S,
) {
	var reported: T? = null
	try {
		reported = write().getOrNull()
	} finally {
		update { it.onReadBack(reported) }
	}
}

/**
 * What a pending value becomes when the watch reports [reported]: the watch's value wins when it
 * differs from [saved], the value it reported before, edited or not. Otherwise the pending value
 * stays, and so does a value not read yet, null.
 *
 * Applied to each section, or each entry of a list, so the reply to one packet doesn't reset the
 * edits held in another while several are being saved.
 */
fun <T> followWatch(pending: T, saved: T, reported: T?): T =
	if (reported != null && reported != saved) reported else pending

/** [followWatch] for each entry, as many as [reported] has. */
fun <T> List<T>.followWatch(saved: List<T>, reported: List<T?>): List<T> =
	reported.zip(zip(saved)) { new, (pending, old) -> followWatch(pending, old, new) }
