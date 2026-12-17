package xyz.d1n0.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.data.database.AppSettings
import xyz.d1n0.data.database.AppSettingsDao
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The settings on the App settings screen, see [AppSettings]. A missing row reads as the defaults.
 */
class AppSettingsRepository(private val dao: AppSettingsDao) {
	private val defaults = AppSettings()
	private val worldTimeSlotChange = Mutex()

	/** See [AppSettings.locationRecordingEnabled]. */
	fun observeLocationRecordingEnabled(): Flow<Boolean> =
		dao.observe().map { (it ?: defaults).locationRecordingEnabled }

	suspend fun isLocationRecordingEnabled(): Boolean = (dao.get() ?: defaults).locationRecordingEnabled

	suspend fun setLocationRecordingEnabled(enabled: Boolean) = update { dao.setLocationRecordingEnabled(enabled) }

	fun observeFindPhoneSettings(): Flow<FindPhoneSettings> =
		dao.observe().map { FindPhoneSettings.from(it ?: defaults) }

	/** Read at each long press, so a change takes effect at the next one. */
	suspend fun findPhoneSettings(): FindPhoneSettings = FindPhoneSettings.from(dao.get() ?: defaults)

	suspend fun setFindPhoneEnabled(enabled: Boolean) = update { dao.setFindPhoneEnabled(enabled) }

	suspend fun setFindPhoneRingUntilStopped(untilStopped: Boolean) =
		update { dao.setFindPhoneRingUntilStopped(untilStopped) }

	/**
	 * Stores [length] in whole seconds, the screen only offers those.
	 *
	 * @throws IllegalArgumentException If [length] is under a second, the screen shows that as an
	 *         error and doesn't save it.
	 */
	suspend fun setFindPhoneRingLength(length: Duration) {
		require(length >= 1.seconds) { "Ring length must be at least a second, was $length" }
		update { dao.setFindPhoneRingSeconds(length.inWholeSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
	}

	/** Null for the built-in tone, see [FindPhoneSettings.soundName]. */
	suspend fun setFindPhoneSoundName(name: String?) = update { dao.setFindPhoneSoundName(name) }

	/** See [FindPhoneSettings.maxVolume]. */
	suspend fun setFindPhoneMaxVolume(maxVolume: Boolean) = update { dao.setFindPhoneMaxVolume(maxVolume) }

	fun observeWorldTimeTextSettings(): Flow<WorldTimeTextSettings> =
		combine(dao.observe(), dao.observeWorldTimeSlots()) { settings, slots ->
			WorldTimeTextSettings.from(settings ?: defaults, slots)
		}

	suspend fun worldTimeTextSettings(): WorldTimeTextSettings =
		WorldTimeTextSettings.from(dao.get() ?: defaults, dao.getWorldTimeSlots())

	suspend fun setWorldTimeTextEnabled(enabled: Boolean) = update { dao.setWorldTimeTextEnabled(enabled) }

	suspend fun changeWorldTimeSlot(slot: Int, change: (WorldTimeSlot) -> WorldTimeSlot): Boolean {
		require(slot in WorldTimeTextSettings.SLOTS) { "World time slot must be in ${WorldTimeTextSettings.SLOTS}, was $slot" }
		return worldTimeSlotChange.withLock {
			val before = dao.getWorldTimeSlots().find { it.slot == slot } ?: WorldTimeSlot.default(slot)
			val after = change(before).copy(slot = slot)
			if (after == before) return@withLock false
			if (after.option == WorldTimeTextOption.CITY_NAME && before.option != after.option) {
				dao.saveWorldTimeSlotAndMarkRestorePending(after)
			} else {
				dao.saveWorldTimeSlot(after)
			}
			true
		}
	}

	suspend fun clearWorldTimeTextRestorePending() = dao.clearWorldTimeTextRestorePending()

	/** Creates the row with every default first, the setters only update an existing one. */
	private suspend fun update(set: suspend () -> Unit) {
		dao.insertIfMissing(defaults)
		set()
	}
}
