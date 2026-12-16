package xyz.d1n0.sync

import com.juul.kable.State
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.model.AppInfo
import xyz.d1n0.lib.model.Clock
import xyz.d1n0.lib.model.ClockNameOverride
import xyz.d1n0.lib.model.CustomWatchModel
import xyz.d1n0.lib.model.Reminder
import xyz.d1n0.lib.model.Watch
import xyz.d1n0.lib.model.WatchFeatures
import xyz.d1n0.lib.model.WatchInfo
import xyz.d1n0.lib.model.adjustTime
import xyz.d1n0.lib.model.awaitClocks
import xyz.d1n0.lib.model.readReminders
import xyz.d1n0.lib.model.requestWatchStatus
import xyz.d1n0.lib.model.writeAppInfo

/**
 * Operations used while handling an already connected watch session.
 *
 * Keeping the session protocol separate from Kable's platform peripheral makes pairing and
 * background-sync decisions testable in common code.
 */
interface ConnectedWatch {
	/** See [Watch.id]. */
	val id: String
	val advertisedName: String?
	val info: StateFlow<WatchInfo>
	val model: WatchFeatures

	/** See [Watch.useCustomModel]. */
	fun useCustomModel(customModel: CustomWatchModel)

	/** See [Watch.useStoredAdvertisedName]. */
	fun useStoredAdvertisedName(advertisedName: String?, customModel: CustomWatchModel?)

	suspend fun query(opCode: OpCode): ByteArray
	suspend fun writeAppInfo(appInfo: AppInfo)
	suspend fun requestWatchStatus()

	suspend fun homeClock(): Clock

	suspend fun readReminders(): List<Reminder>

	suspend fun adjustTime(displayNameOverrides: Map<Int, ClockNameOverride>? = null): Result<Unit>
	suspend fun disconnect()
	suspend fun awaitDisconnected()
}

internal class KableConnectedWatch(internal val watch: Watch) : ConnectedWatch {
	override val id: String get() = watch.id
	override val advertisedName: String? get() = watch.advertisedName
	override val info: StateFlow<WatchInfo> get() = watch.info
	override val model: WatchFeatures get() = watch.model

	override fun useCustomModel(customModel: CustomWatchModel) = watch.useCustomModel(customModel)
	override fun useStoredAdvertisedName(advertisedName: String?, customModel: CustomWatchModel?) =
		watch.useStoredAdvertisedName(advertisedName, customModel)

	override suspend fun query(opCode: OpCode): ByteArray = watch.query(opCode)
	override suspend fun writeAppInfo(appInfo: AppInfo) = watch.writeAppInfo(appInfo)
	override suspend fun requestWatchStatus() {
		watch.requestWatchStatus()
	}
	override suspend fun homeClock(): Clock = requireNotNull(watch.awaitClocks().pinnedClock)
	override suspend fun readReminders(): List<Reminder> = watch.readReminders()
	override suspend fun adjustTime(displayNameOverrides: Map<Int, ClockNameOverride>?): Result<Unit> =
		watch.writeSession.withLock { watch.adjustTime(displayNameOverrides = displayNameOverrides) }.map { }
	override suspend fun disconnect() = watch.disconnect()
	override suspend fun awaitDisconnected() {
		watch.state.first { it is State.Disconnected }
	}
}
