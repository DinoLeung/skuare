package xyz.d1n0.data.database

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.time.Instant

/**
 * In-memory [PairedWatchDao] that follows the same rules as the Room queries.
 */
internal class FakePairedWatchDao : PairedWatchDao {
	private val watches = MutableStateFlow<List<PairedWatch>>(emptyList())

	override fun observeAll(): Flow<List<PairedWatch>> = watches

	/** Thrown by the next [find] instead of looking up, e.g. a failing query. */
	var findFailure: Throwable? = null

	override suspend fun find(address: String): PairedWatch? {
		findFailure?.let { findFailure = null; throw it }
		return watches.value.firstOrNull { it.address == address }
	}

	override suspend fun findByPeripheralId(peripheralId: String): PairedWatch? =
		watches.value
			.filter { it.peripheralId == peripheralId || it.address == peripheralId.uppercase() }
			.sortedByDescending { it.peripheralId == peripheralId }
			.firstOrNull()

	override fun observe(address: String): Flow<PairedWatch?> =
		watches.map { current -> current.firstOrNull { it.address == address } }

	/** Thrown by the next [upsert] instead of storing, e.g. to cancel a pairing halfway. */
	var upsertFailure: Throwable? = null

	override suspend fun upsert(watch: PairedWatch) {
		upsertFailure?.let { upsertFailure = null; throw it }
		watches.update { current -> current.filterNot { it.address == watch.address } + watch }
	}

	override suspend fun clearPeripheralIdOfOtherWatches(address: String, peripheralId: String) {
		watches.update { current ->
			current.map { if (it.address != address && it.peripheralId == peripheralId) it.copy(peripheralId = null) else it }
		}
	}

	override suspend fun updateLastSync(address: String, at: Instant, failure: SyncFailure?, errorDetail: String?) =
		updateWhere(address) { it.copy(lastSyncAt = at, lastSyncFailure = failure, lastSyncErrorDetail = errorDetail) }

	override suspend fun updatePeripheralId(address: String, peripheralId: String) {
		// like the query, any other row holding the id loses it, unless the watch isn't stored
		if (find(address) == null) return
		watches.update { current ->
			current.map {
				when {
					it.address == address -> it.copy(peripheralId = peripheralId)
					it.peripheralId == peripheralId -> it.copy(peripheralId = null)
					else -> it
				}
			}
		}
	}

	override suspend fun updateDisplayName(address: String, displayName: String) =
		updateWhere(address) { it.copy(displayName = displayName) }

	override suspend fun updateCustomModel(
		address: String,
		clockCount: Int,
		reminderCount: Int,
		hasFontStyle: Boolean,
		hasShortCityNames: Boolean,
		hasWeekdayLanguage: Boolean,
		hasSnoozeAlarm: Boolean,
		hasTimeZoneLocation: Boolean,
		canAdjustHands: Boolean,
	): Int {
		// like the query, only a watch that already has a custom model is updated
		val target = find(address)?.takeIf { it.customModel != null } ?: return 0
		upsert(
			target.copy(
				customModel = CustomWatchModel(
					clockCount = clockCount,
					reminderCount = reminderCount,
					hasFontStyle = hasFontStyle,
					hasShortCityNames = hasShortCityNames,
					hasWeekdayLanguage = hasWeekdayLanguage,
					hasSnoozeAlarm = hasSnoozeAlarm,
					hasTimeZoneLocation = hasTimeZoneLocation,
					canAdjustHands = canAdjustHands,
				)
			)
		)
		return 1
	}

	override suspend fun storeCustomModelIfMissing(
		address: String,
		clockCount: Int,
		reminderCount: Int,
		hasFontStyle: Boolean,
		hasShortCityNames: Boolean,
		hasWeekdayLanguage: Boolean,
		hasSnoozeAlarm: Boolean,
		hasTimeZoneLocation: Boolean,
		canAdjustHands: Boolean,
	): Int {
		// like the query, only a stored watch without a custom model is updated
		find(address)?.takeIf { it.customModel == null } ?: return 0
		// a targeted update, not an upsert, so upsertFailure doesn't apply
		updateWhere(address) {
			it.copy(
				customModel = CustomWatchModel(
					clockCount = clockCount,
					reminderCount = reminderCount,
					hasFontStyle = hasFontStyle,
					hasShortCityNames = hasShortCityNames,
					hasWeekdayLanguage = hasWeekdayLanguage,
					hasSnoozeAlarm = hasSnoozeAlarm,
					hasTimeZoneLocation = hasTimeZoneLocation,
					canAdjustHands = canAdjustHands,
				),
				customModelIntroShown = false,
			)
		}
		return 1
	}

	override suspend fun clearCustomModel(address: String) =
		updateWhere(address) { it.copy(customModel = null, customModelIntroShown = false) }

	override suspend fun markCustomModelIntroShown(address: String) =
		updateWhere(address) { it.copy(customModelIntroShown = true) }

	override suspend fun delete(address: String) {
		watches.update { current -> current.filterNot { it.address == address } }
	}

	private fun updateWhere(address: String, transform: (PairedWatch) -> PairedWatch) {
		watches.update { current -> current.map { if (it.address == address) transform(it) else it } }
	}
}
