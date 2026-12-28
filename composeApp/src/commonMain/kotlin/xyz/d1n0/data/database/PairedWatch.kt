package xyz.d1n0.data.database

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import xyz.d1n0.kasio.model.CustomWatchModel
import kotlin.time.Instant

/**
 * A watch paired with this app, i.e. its app info holds our installation id.
 *
 * @property address BLE address of the watch, e.g. ED:A1:AF:D5:A2:40, see [xyz.d1n0.kasio.model.WatchInfo.address].
 * @property advertisedName Name the watch advertises, e.g. CASIO GMW-B5000#.
 * @property displayName Name the user set on the watch, see [xyz.d1n0.kasio.model.WatchInfo.name]. Falls
 *           back to [advertisedName] until the watch has told us its name.
 * @property lastSyncAt When the last time sync finished, in the background or from the app, null if it never ran.
 * @property lastSyncFailure Why the last time sync failed, null if it succeeded.
 * @property lastSyncErrorDetail Technical detail of [lastSyncFailure], English, e.g. the watch's error packet in hex.
 * @property platformAssociationId Android Companion Device Manager association id, unused on iOS.
 * @property customModel Features the user set for a watch skuare doesn't recognise, null for a
 *           known [xyz.d1n0.kasio.model.WatchModel]. Only a watch paired as custom has one, see
 *           [PairedWatchDao.updateCustomModel].
 * @property customModelIntroShown Whether the dialog explaining [customModel] was shown.
 * @property peripheralId How the platform identifies the watch before connecting, see
 *           [xyz.d1n0.kasio.model.Watch.id]: the BLE address on Android, a UUID iOS assigns per
 *           phone. Null for a watch stored before it was recorded, filled in on its next connect,
 *           and updated then if the platform changed it.
 */
@Entity(tableName = "paired_watch")
data class PairedWatch(
	@PrimaryKey val address: String,
	val advertisedName: String,
	val displayName: String,
	val pairedAt: Instant,
	val lastSyncAt: Instant? = null,
	val lastSyncFailure: SyncFailure? = null,
	val lastSyncErrorDetail: String? = null,
	val platformAssociationId: Int? = null,
	@Embedded(prefix = "model_") val customModel: CustomWatchModel? = null,
	@ColumnInfo(defaultValue = "0") val customModelIntroShown: Boolean = false,
	val peripheralId: String? = null,
)

/**
 * [PairedWatch.advertisedName], null for a watch paired without one, which has its address stored
 * in its place. It decides the watch's model, see [xyz.d1n0.kasio.model.resolveWatchModel].
 */
val PairedWatch.knownAdvertisedName: String? get() = advertisedName.takeIf { it != address }
