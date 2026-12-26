package xyz.d1n0.sync

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.AppInfo
import xyz.d1n0.kasio.model.CustomWatchModel
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchFeatures
import xyz.d1n0.kasio.model.WatchInfo
import xyz.d1n0.kasio.model.adjustTime
import xyz.d1n0.kasio.model.requestWatchStatus
import xyz.d1n0.kasio.model.writeAppInfo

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
	suspend fun adjustTime(): Result<Unit>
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
	override suspend fun adjustTime(): Result<Unit> = watch.adjustTime().map { }
	override suspend fun disconnect() = watch.disconnect()
	override suspend fun awaitDisconnected() {
		watch.state.first { it is ConnectionState.Disconnected }
	}
}

/**
 * What stands for this watch's connection in [WatchConnectionNotifier]: the [Watch] the manager
 * connected, the one [WatchConnectionNotifier.connectionStarted] was given. A [ConnectedWatch] that
 * isn't backed by one, e.g. a test's, stands for itself.
 */
internal val ConnectedWatch.connection: Any
	get() = (this as? KableConnectedWatch)?.watch ?: this
