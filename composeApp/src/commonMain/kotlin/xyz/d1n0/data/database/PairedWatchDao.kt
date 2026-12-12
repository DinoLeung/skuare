package xyz.d1n0.data.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

@Dao
interface PairedWatchDao {
	@Query("SELECT * FROM paired_watch ORDER BY pairedAt")
	fun observeAll(): Flow<List<PairedWatch>>

	@Query("SELECT * FROM paired_watch WHERE address = :address")
	suspend fun find(address: String): PairedWatch?

	/**
	 * Finds a watch by [PairedWatch.peripheralId], before connecting to it. A watch stored before
	 * that column was added has none, so its address is matched too, ignoring case as the address
	 * lookup always did: on Android the identifier is the address. An iOS UUID never equals an
	 * address. A row matched by its peripheral id comes first.
	 */
	@Query(
		"SELECT * FROM paired_watch WHERE peripheralId = :peripheralId OR address = UPPER(:peripheralId) " +
			"ORDER BY peripheralId = :peripheralId DESC LIMIT 1"
	)
	suspend fun findByPeripheralId(peripheralId: String): PairedWatch?

	@Query("SELECT * FROM paired_watch WHERE address = :address")
	fun observe(address: String): Flow<PairedWatch?>

	@Upsert
	suspend fun upsert(watch: PairedWatch)

	@Query(
		"UPDATE paired_watch SET lastSyncAt = :at, lastSyncFailure = :failure, lastSyncErrorDetail = :errorDetail " +
			"WHERE address = :address"
	)
	suspend fun updateLastSync(address: String, at: Instant, failure: SyncFailure?, errorDetail: String?)

	/**
	 * Stores [peripheralId] for the watch at [address] and clears it from any other row, so
	 * [findByPeripheralId] never finds another watch by it, e.g. one that held it before. A watch
	 * forgotten meanwhile isn't stored again, and then no other row loses the id either.
	 */
	@Query(
		"UPDATE paired_watch SET peripheralId = CASE WHEN address = :address THEN :peripheralId END " +
			"WHERE (address = :address OR peripheralId = :peripheralId) " +
			"AND EXISTS (SELECT 1 FROM paired_watch WHERE address = :address)"
	)
	suspend fun updatePeripheralId(address: String, peripheralId: String)

	/**
	 * Clears [peripheralId] from every row but the one at [address], before that row is stored with
	 * it, so no two rows ever hold it, even if storing it fails.
	 */
	@Query("UPDATE paired_watch SET peripheralId = NULL WHERE peripheralId = :peripheralId AND address != :address")
	suspend fun clearPeripheralIdOfOtherWatches(address: String, peripheralId: String)

	@Query("UPDATE paired_watch SET displayName = :displayName WHERE address = :address")
	suspend fun updateDisplayName(address: String, displayName: String)

	/**
	 * Updates the custom model of a watch paired as custom, a watch without one is left alone, so
	 * a known [xyz.d1n0.kasio.model.WatchModel] can't get one here. The first custom model is stored
	 * with the whole row when the watch is paired.
	 *
	 * @return Rows updated, 0 if the watch isn't paired or isn't custom.
	 */
	@Query(
		"""
		UPDATE paired_watch SET
			model_clockCount = :clockCount, model_reminderCount = :reminderCount,
			model_hasFontStyle = :hasFontStyle, model_hasShortCityNames = :hasShortCityNames,
			model_hasWeekdayLanguage = :hasWeekdayLanguage, model_hasSnoozeAlarm = :hasSnoozeAlarm,
			model_hasTimeZoneLocation = :hasTimeZoneLocation, model_canAdjustHands = :canAdjustHands
		WHERE address = :address AND model_clockCount IS NOT NULL
		"""
	)
	suspend fun updateCustomModel(
		address: String,
		clockCount: Int,
		reminderCount: Int,
		hasFontStyle: Boolean,
		hasShortCityNames: Boolean,
		hasWeekdayLanguage: Boolean,
		hasSnoozeAlarm: Boolean,
		hasTimeZoneLocation: Boolean,
		canAdjustHands: Boolean,
	): Int

	/**
	 * Stores a custom model for a watch stored without one, e.g. paired while its model was known,
	 * and resets its intro. A watch that has one is left alone, and a watch forgotten meanwhile
	 * isn't stored again, unlike an upsert of the row read earlier.
	 *
	 * @return Rows updated, 0 if the watch isn't paired or already has a custom model.
	 */
	@Query(
		"""
		UPDATE paired_watch SET
			model_clockCount = :clockCount, model_reminderCount = :reminderCount,
			model_hasFontStyle = :hasFontStyle, model_hasShortCityNames = :hasShortCityNames,
			model_hasWeekdayLanguage = :hasWeekdayLanguage, model_hasSnoozeAlarm = :hasSnoozeAlarm,
			model_hasTimeZoneLocation = :hasTimeZoneLocation, model_canAdjustHands = :canAdjustHands,
			customModelIntroShown = 0
		WHERE address = :address AND model_clockCount IS NULL
		"""
	)
	suspend fun storeCustomModelIfMissing(
		address: String,
		clockCount: Int,
		reminderCount: Int,
		hasFontStyle: Boolean,
		hasShortCityNames: Boolean,
		hasWeekdayLanguage: Boolean,
		hasSnoozeAlarm: Boolean,
		hasTimeZoneLocation: Boolean,
		canAdjustHands: Boolean,
	): Int

	/**
	 * Removes the custom model and resets its intro, for a watch that is a known
	 * [xyz.d1n0.kasio.model.WatchModel] now, so its row is the same as a watch that never had one.
	 */
	@Query(
		"""
		UPDATE paired_watch SET
			model_clockCount = NULL, model_reminderCount = NULL, model_hasFontStyle = NULL,
			model_hasShortCityNames = NULL, model_hasWeekdayLanguage = NULL, model_hasSnoozeAlarm = NULL,
			model_hasTimeZoneLocation = NULL, model_canAdjustHands = NULL,
			customModelIntroShown = 0
		WHERE address = :address
		"""
	)
	suspend fun clearCustomModel(address: String)

	@Query("UPDATE paired_watch SET customModelIntroShown = 1 WHERE address = :address")
	suspend fun markCustomModelIntroShown(address: String)

	@Query("DELETE FROM paired_watch WHERE address = :address")
	suspend fun delete(address: String)
}
