package xyz.d1n0.data.repository

import kotlinx.coroutines.flow.Flow
import xyz.d1n0.data.database.PairedWatch
import xyz.d1n0.data.database.PairedWatchDao
import xyz.d1n0.data.database.SyncFailure
import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.time.Clock
import kotlin.time.Instant

class PairedWatchRepository(private val dao: PairedWatchDao) {
	fun observeAll(): Flow<List<PairedWatch>> = dao.observeAll()

	suspend fun find(address: String): PairedWatch? = dao.find(address)

	/** See [PairedWatchDao.findByPeripheralId]. */
	suspend fun findByPeripheralId(peripheralId: String): PairedWatch? = dao.findByPeripheralId(peripheralId)

	fun observe(address: String): Flow<PairedWatch?> = dao.observe(address)

	suspend fun upsert(watch: PairedWatch) = dao.upsert(watch)

	/**
	 * Stores the result of a background sync.
	 *
	 * @param address BLE address of the watch.
	 * @param failure Why the sync failed, null if it succeeded.
	 * @param errorDetail Technical detail of [failure], see [PairedWatch.lastSyncErrorDetail].
	 * @param at When the sync finished.
	 */
	suspend fun recordSync(
		address: String,
		failure: SyncFailure? = null,
		errorDetail: String? = null,
		at: Instant = Clock.System.now(),
	) = dao.updateLastSync(address = address, at = at, failure = failure, errorDetail = errorDetail)

	/** See [PairedWatchDao.updatePeripheralId]. */
	suspend fun updatePeripheralId(address: String, peripheralId: String) =
		dao.updatePeripheralId(address = address, peripheralId = peripheralId)

	/** See [PairedWatchDao.clearPeripheralIdOfOtherWatches]. */
	suspend fun clearPeripheralIdOfOtherWatches(address: String, peripheralId: String) =
		dao.clearPeripheralIdOfOtherWatches(address = address, peripheralId = peripheralId)

	suspend fun updateDisplayName(address: String, displayName: String) =
		dao.updateDisplayName(address = address, displayName = displayName)

	/**
	 * Stores [model] for a watch paired as custom, see [PairedWatchDao.updateCustomModel].
	 *
	 * @return false if the watch isn't paired or isn't custom, nothing was stored then.
	 */
	suspend fun updateCustomModel(address: String, model: CustomWatchModel): Boolean =
		dao.updateCustomModel(
			address = address,
			clockCount = model.clockCount,
			reminderCount = model.reminderCount,
			hasFontStyle = model.hasFontStyle,
			hasShortCityNames = model.hasShortCityNames,
			hasWeekdayLanguage = model.hasWeekdayLanguage,
			hasSnoozeAlarm = model.hasSnoozeAlarm,
			hasTimeZoneLocation = model.hasTimeZoneLocation,
			canAdjustHands = model.canAdjustHands,
		) > 0

	/**
	 * Stores [model] for a watch stored without a custom model, see
	 * [PairedWatchDao.storeCustomModelIfMissing].
	 *
	 * @return false if the watch isn't paired or already has one, nothing was stored then.
	 */
	suspend fun storeCustomModelIfMissing(address: String, model: CustomWatchModel): Boolean =
		dao.storeCustomModelIfMissing(
			address = address,
			clockCount = model.clockCount,
			reminderCount = model.reminderCount,
			hasFontStyle = model.hasFontStyle,
			hasShortCityNames = model.hasShortCityNames,
			hasWeekdayLanguage = model.hasWeekdayLanguage,
			hasSnoozeAlarm = model.hasSnoozeAlarm,
			hasTimeZoneLocation = model.hasTimeZoneLocation,
			canAdjustHands = model.canAdjustHands,
		) > 0

	suspend fun markCustomModelIntroShown(address: String) = dao.markCustomModelIntroShown(address)

	/** See [PairedWatchDao.clearCustomModel]. */
	suspend fun clearCustomModel(address: String) = dao.clearCustomModel(address)

	suspend fun remove(address: String) = dao.delete(address)
}
