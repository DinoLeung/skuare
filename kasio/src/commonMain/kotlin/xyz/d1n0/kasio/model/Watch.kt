package xyz.d1n0.kasio.model

import com.juul.kable.Peripheral
import com.juul.kable.WriteType
import com.juul.kable.characteristicOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import xyz.d1n0.kasio.DelicateKasioApi
import xyz.d1n0.kasio.KasioLog
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.connection.MappedStateFlow
import xyz.d1n0.kasio.connection.WatchAdvertisement
import xyz.d1n0.kasio.connection.WatchNotConnectedException
import xyz.d1n0.kasio.connection.WatchPeripheral
import xyz.d1n0.kasio.connection.WatchScanner
import xyz.d1n0.kasio.connection.toConnectionState
import xyz.d1n0.kasio.connection.translateNotConnected
import xyz.d1n0.kasio.constant.BleUuid
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.helper.runSuspendCatching
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi

/**
 * A connected Casio watch, or the demo watch, see [demo].
 *
 * @param watchPeripheral The watch to talk to, null for the demo watch.
 * @param demo What stands in for Bluetooth on the demo watch, null for a real one. Every
 *        function that would use Bluetooth uses it instead.
 */
class Watch private constructor(
	private val watchPeripheral: WatchPeripheral?,
	advertisedName: String?,
	storedAdvertisedName: String?,
	customModel: CustomWatchModel?,
	private val demo: DemoWatch?,
) {

	/**
	 * @param peripheral The watch to talk to.
	 * @param advertisedName Name the watch advertises, e.g. CASIO GMW-B5000#, as the platform or a
	 *        scan gave it, null if unknown, see [Watch.advertisedName].
	 * @param customModel The custom model stored for the watch, null if none or not known yet, see
	 *        [resolveWatchModel]. Ignored for watches with a known [advertisedName].
	 * @param storedAdvertisedName The advertised name stored for the watch found before connecting,
	 *        used while [advertisedName] is null. Until the connected watch says its address, that
	 *        row may not be this watch's, so [useStoredAdvertisedName] can replace it.
	 */
	constructor(
		peripheral: WatchPeripheral,
		advertisedName: String? = peripheral.name,
		customModel: CustomWatchModel? = null,
		storedAdvertisedName: String? = null,
	) : this(
		watchPeripheral = peripheral,
		advertisedName = advertisedName,
		storedAdvertisedName = storedAdvertisedName,
		customModel = customModel,
		demo = null,
	)

	@OptIn(ExperimentalUuidApi::class)
	companion object {
		/**
		 * A watch to try an app, or to test one, without a real watch. It uses no Bluetooth: writes are kept in memory and
		 * requests are answered from them, see [DemoWatch]. It has every feature, see
		 * [DemoWatch.model], and no advertised name. Not connected until [connect].
		 */
		fun demo(): Watch = demo(DemoWatch())

		/**
		 * The demo watch on [demo], for tests that set it up first, e.g. [DemoWatch.ignoredWrites].
		 * Each [DemoWatch] belongs to one watch.
		 */
		fun demo(demo: DemoWatch): Watch = Watch(
			watchPeripheral = null,
			advertisedName = null,
			storedAdvertisedName = null,
			customModel = DemoWatch.model,
			demo = demo,
		)

		/** [id] of the demo watch, never a real peripheral's identifier. */
		const val DEMO_ID = "demo"

		/** The [id] a watch connected to [peripheral] gets, known before connecting. */
		fun idOf(peripheral: WatchPeripheral): String = peripheral.id

		/** The [id] a watch found by [advertisement] gets once connected, the same as [idOf] of its peripheral. */
		fun idOf(advertisement: WatchAdvertisement): String = advertisement.id

		private val requestCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.REQUEST_CHARACTERISTIC_UUID
		)
		private val ioCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.IO_CHARACTERISTIC_UUID
		)
		private val dataRequestCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.DATA_REQUEST_CHARACTERISTIC_UUID
		)
		private val dataTransferCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.DATA_TRANSFER_CHARACTERISTIC_UUID
		)
		private val batchRequestCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.BATCH_REQUEST_CHARACTERISTIC_UUID
		)
		private val batchTransferCharacteristic = characteristicOf(
			service = BleUuid.ALL_FEATURES_CHARACTERISTIC_UUID,
			characteristic = BleUuid.BATCH_TRANSFER_CHARACTERISTIC_UUID
		)

		/** Finds watches nearby, see [WatchScanner]. Made on first use. */
		val scanner: WatchScanner by lazy { WatchScanner() }
	}

	internal val log: KasioLog = KasioLog

	/** Whether this is the demo watch, see [demo]. */
	val isDemo: Boolean get() = demo != null

	/**
	 * How the platform identifies the watch, known before connecting: the BLE address on Android,
	 * a UUID iOS assigns per phone. Not the same as [WatchInfo.address], which iOS only learns from
	 * the watch after connecting. [DEMO_ID] for the demo watch.
	 */
	val id: String = watchPeripheral?.id ?: demo?.id ?: DEMO_ID

	/** Only used once [demo] has been ruled out. */
	private val peripheral: Peripheral
		get() = checkNotNull(watchPeripheral) { "The demo watch has no peripheral" }.peripheral

	/** Whether the platform or a scan gave the advertised name, rather than a stored row. */
	private val hasAdvertisedNameFromPlatform = advertisedName != null

	private val _identity = MutableStateFlow(
		(advertisedName ?: storedAdvertisedName).let { name ->
			WatchIdentity(name, resolveWatchModel(name, customModel)).also { log.i { "Watch $name is ${it.model}" } }
		}
	)

	/**
	 * The watch's advertised name and the model it decided, changed together. Collect it to follow
	 * [useStoredAdvertisedName] and [useCustomModel].
	 */
	val identity: StateFlow<WatchIdentity> = _identity.asStateFlow()

	/**
	 * Name the watch advertises, e.g. CASIO GMW-B5000#, null if unknown. It decides [model]. One the
	 * platform gave is fixed, one stored for the watch can be replaced, see
	 * [useStoredAdvertisedName]. Not the same as the watch name from [OpCode.WATCH_NAME], which the
	 * user can set to anything.
	 */
	val advertisedName: String? get() = _identity.value.advertisedName

	/**
	 * What this watch has, see [resolveWatchModel]. A known [WatchModel] is fixed, a
	 * [CustomWatchModel] can be replaced with [useCustomModel], or with a known model by
	 * [useStoredAdvertisedName].
	 */
	val model: WatchFeatures get() = _identity.value.model

	internal val _info = MutableStateFlow(WatchInfo())
	val info: StateFlow<WatchInfo> = _info.asStateFlow()

	internal val _clocks = MutableStateFlow(ClocksSettings.empty(model.clockCount))
	val clocks: StateFlow<ClocksSettings> get() = _clocks.asStateFlow()

	/** Last clocks packet parse failure since clocks were requested, so waits can fail fast. */
	internal val _clocksError = MutableStateFlow<Throwable?>(null)

	internal val _alarms = MutableStateFlow(AlarmsSettings())
	val alarms: StateFlow<AlarmsSettings> get() = _alarms.asStateFlow()

	internal val _timer = MutableStateFlow(TimerSettings())
	val timer: StateFlow<TimerSettings> get() = _timer.asStateFlow()

	internal val _reminders = MutableStateFlow(RemindersSettings.empty(model.reminderCount))
	val reminders: StateFlow<RemindersSettings> = _reminders.asStateFlow()

	/**
	 * Switches an unrecognised watch to [customModel], e.g. the one stored when it was paired.
	 * Clocks and reminders are resized to its counts, see [ClocksSettings.resizedTo] and
	 * [RemindersSettings.resizedTo]: fewer keep the ones already read, more must be requested
	 * again, e.g. [adjustTime] requests the clocks when they aren't initialized. Does nothing if
	 * the watch already uses [customModel].
	 *
	 * @throws IllegalStateException if the watch is a known [WatchModel], its features are fixed.
	 */
	fun useCustomModel(customModel: CustomWatchModel) {
		if (!shouldSwitchToCustomModel(model, customModel)) return
		switchIdentity(WatchIdentity(advertisedName, customModel))
	}

	/**
	 * Gives a watch the platform gave no advertised name the one stored for it, once its row is
	 * found by the address it reported, e.g. one iOS reconnected to without its name before its
	 * row could be looked up. It replaces a name taken from a row found before connecting, which
	 * may be another watch's. Resolves [model] again from it, see [resolveWatchModel], clocks and
	 * reminders are resized like in [useCustomModel]. Does nothing if the platform gave the watch
	 * its advertised name, which decided its model, or for the demo watch.
	 *
	 * This overrides the advertised name that the model is decided by. A name from another watch
	 * gives the wrong model, and nothing fails. Use it only with a name stored for this watch.
	 *
	 * @param advertisedName The stored advertised name, null if the watch was paired without one.
	 * @param customModel The custom model stored for the watch, used if [advertisedName] isn't a
	 *        known [WatchModel].
	 */
	@DelicateKasioApi
	fun useStoredAdvertisedName(advertisedName: String?, customModel: CustomWatchModel?) {
		if (hasAdvertisedNameFromPlatform || isDemo) return
		val next = WatchIdentity(advertisedName, resolveWatchModel(advertisedName, customModel))
		if (next != _identity.value) switchIdentity(next)
	}

	/** Sets the name and model in one step, so nobody sees one without the other. */
	private fun switchIdentity(identity: WatchIdentity) {
		val current = model
		val next = identity.model
		log.i { "Watch ${identity.advertisedName} now uses $next" }
		_identity.value = identity
		if (next.clockCount != current.clockCount) {
			_clocks.update { it.resizedTo(next.clockCount) }
			_clocksError.value = null
		}
		if (next.reminderCount != current.reminderCount) {
			_reminders.update { it.resizedTo(next.reminderCount) }
		}
	}

	/**
	 * Provides the [CoroutineScope] associated with the watch connection.
	 * This scope is used to launch coroutines tied to the lifecycle of the peripheral.
	 */
	val scope: CoroutineScope get() = demo?.scope ?: peripheral.scope

	/**
	 * Represents the current connection state of the watch as a [StateFlow].
	 * This can be observed to react to connection state changes, such as connected, disconnected, or connecting.
	 */
	val state: StateFlow<ConnectionState> = demo?.state ?: MappedStateFlow(peripheral.state) { it.toConnectionState() }

	private val _packets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)

	/**
	 * Packets received on the IO characteristic, emitted after the watch's state has been updated
	 * from them.
	 */
	val packets: SharedFlow<ByteArray> = _packets.asSharedFlow()

	/**
	 * Errors the watch sent instead of a reply, e.g. when asked for more clocks than it has.
	 * A request that errors gets no reply, so anything waiting for one should stop.
	 */
	val errors: Flow<WatchErrorPacket> = packets
		.filter { it.firstOrNull() == OpCode.ERROR.byte }
		.map(::WatchErrorPacket)

	/**
	 * A coroutine Job that continuously observes the peripheral’s IO characteristic.
	 *
	 * This job is launched in the [peripheral]'s coroutine scope and collects data packets emitted by the IO characteristic.
	 * Each received packet updates the watch's state, then is emitted to [packets].
	 * The job will automatically be cancelled when the peripheral's scope is cancelled. Null on
	 * the demo watch, its replies are handled where they are made, see [receive].
	 */
	val ioDataObserverJob: Job? = watchPeripheral?.peripheral?.scope?.launch {
		peripheral.observe(ioCharacteristic).collect {
			handlePacket(it)
			_packets.emit(it)
		}
	}

	/**
	 * Handles a reply from the demo watch the same way as one received on the IO characteristic.
	 */
	private suspend fun receive(packet: ByteArray) {
		handlePacket(packet)
		_packets.emit(packet)
	}

	/**
	 * Connects to the watch.
	 */
	suspend fun connect() {
		demo?.let { return it.connect() }
		translateNotConnected { peripheral.connect() }
	}

	/**
	 * Disconnects the BLE connection from the peripheral.
	 */
	suspend fun disconnect() {
		demo?.let { return it.disconnect() }
		peripheral.disconnect()
	}

	/**
	 * Closes the peripheral and cancels [scope], the watch can't be connected again afterwards.
	 */
	fun close() {
		demo?.let { return it.close() }
		peripheral.close()
	}

	/**
	 * Sends a request to the peripheral with a specified command and position.
	 * Results will be returned through the IO characteristic.
	 *
	 * @param opCode The command to be sent to the peripheral.
	 * @return A [Unit] that completes when the command and position are written successfully.
	 *         A failed write is logged, not thrown.
	 */
	@Throws(CancellationException::class)
	suspend fun request(opCode: OpCode) {
		log.d { "Requesting: ${opCode.byte.toHexString(HexFormat.UpperCase)}" }
		demo?.let { demo ->
			demo.reply(opCode, position = null, clockCount = model.clockCount)?.let { receive(it) }
			return
		}
		runSuspendCatching {
			translateNotConnected { peripheral.write(requestCharacteristic, byteArrayOf(opCode.byte)) }
		}.onFailure { log.e { "Failed to request ${opCode.name}: ${it.message}" } }
	}

	/**
	 * Sends a request to the peripheral with a specified command and position.
	 * Results will be returned through the IO characteristic.
	 *
	 * @param opCode The command to be sent to the peripheral.
	 * @param position The position value accompanying the command.
	 * @return A [Unit] that completes when the command and position are written successfully.
	 *         A failed write is logged, not thrown.
	 */
	@Throws(CancellationException::class)
	suspend fun request(opCode: OpCode, position: Int) {
		log.d { "Requesting: ${opCode.byte.toHexString(HexFormat.UpperCase)} position: $position" }
		demo?.let { demo ->
			demo.reply(opCode, position = position, clockCount = model.clockCount)?.let { receive(it) }
			return
		}
		runSuspendCatching {
			translateNotConnected {
				peripheral.write(requestCharacteristic, byteArrayOf(opCode.byte, position.toByte()))
			}
		}.onFailure { log.e { "Failed to request ${opCode.name} on $position: ${it.message}" } }
	}

	/**
	 * Sends a request and waits for the reply, for when the caller needs the reply before it can
	 * continue. The reply also updates the watch's state as usual.
	 *
	 * @param opCode The command to be sent to the peripheral.
	 * @param timeout How long to wait for the reply.
	 * @return The first packet received with the same opcode.
	 * @throws kotlinx.coroutines.TimeoutCancellationException if no reply arrives in time, e.g. the
	 *         watch replied with an error instead.
	 */
	@Throws(CancellationException::class, IOException::class, WatchNotConnectedException::class)
	suspend fun query(opCode: OpCode, timeout: Duration = 5.seconds): ByteArray =
		withTimeout(timeout) {
			coroutineScope {
				// subscribe before requesting, so the reply can't arrive before we listen
				val reply = async(start = CoroutineStart.UNDISPATCHED) {
					packets.first { it.firstOrNull() == opCode.byte }
				}
				request(opCode)
				reply.await()
			}
		}

	/**
	 * Writes data to the peripheral using the IO characteristic.
	 *
	 * @param data The [ByteArray] containing data to be written to the peripheral.
	 *             This data will be sent over the IO characteristic.
	 *
	 * @return A [Unit] that completes when the data is written successfully.
	 *
	 * Usage of this function requires an established connection to the peripheral. A failed write is
	 * logged, not thrown, use [writeOrThrow] to handle it.
	 */
	@Throws(CancellationException::class)
	suspend fun write(data: ByteArray) {
		runSuspendCatching { writeOrThrow(data) }
	}

	/**
	 * Like [write], but throws what the write threw after logging it, for writes that must not count
	 * as done when one fails, e.g. a time sync.
	 */
	@Throws(CancellationException::class, IOException::class, WatchNotConnectedException::class)
	suspend fun writeOrThrow(data: ByteArray) {
		log.d { "Writing: ${data.toHexString(HexFormat.UpperCase)}" }
		demo?.let { demo ->
			demo.write(data)?.let { receive(it) }
			return
		}
		try {
			translateNotConnected { peripheral.write(ioCharacteristic, data, WriteType.WithResponse) }
		} catch (e: Exception) {
			// the opcode only, the rest of the packet can hold what the user typed
			log.e { "Failed to write ${data.firstOrNull()?.toHexString(HexFormat.UpperCase)}: ${e.message}" }
			throw e
		}
	}

	/**
	 * Whether the connected watch has the batched characteristics, see [BatchPacket], e.g. the
	 * GW-BX5600. Decided from the discovered services rather than the [model], so it holds for
	 * custom models too. False while not connected, and on the demo watch, so batches are never
	 * used on it.
	 */
	@OptIn(ExperimentalUuidApi::class)
	val hasBatchCharacteristics: Boolean
		get() = !isDemo && peripheral.services.value.orEmpty()
			.flatMap { it.characteristics }
			.map { it.characteristicUuid }
			.containsAll(listOf(BleUuid.BATCH_REQUEST_CHARACTERISTIC_UUID, BleUuid.BATCH_TRANSFER_CHARACTERISTIC_UUID))

	/**
	 * Requests several records at once on the batched characteristics and waits for the reply,
	 * see [BatchPacket]. Like the official app, notifications on the batch transfer characteristic are
	 * enabled for the request, but only while it waits, so watches without it are never affected.
	 *
	 * Each record of the reply updates the watch's state and is emitted to [packets], the same as a
	 * reply on the IO characteristic, so waits on [packets] work either way.
	 *
	 * @param requests Opcode and index of each record, e.g. [OpCode.CLOCK] to 0.
	 * @param timeout How long to wait for the reply.
	 * @return A [Result] with the records the watch sent. Fails if the reply times out or can't be
	 *         decoded, or with a [WatchErrorPacket] if the watch replied to one of the requested
	 *         opcodes with an error on the IO characteristic.
	 */
	suspend fun requestBatch(
		requests: List<Pair<OpCode, Int>>,
		timeout: Duration = 5.seconds,
	): Result<List<ByteArray>> = runSuspendCatching {
		check(!isDemo) { "The demo watch has no batch characteristics" }
		val request = BatchPacket.request(requests)
		val opCodes = requests.map { it.first }.toSet()
		log.d { "Requesting batch: ${request.toHexString(HexFormat.UpperCase)}" }
		val batch = translateNotConnected {
			withTimeout(timeout) {
				merge(
					peripheral.observe(batchTransferCharacteristic) {
						peripheral.write(batchRequestCharacteristic, request, WriteType.WithoutResponse)
					},
					errors.filter { it.failedOpCode in opCodes }.map<WatchErrorPacket, ByteArray> { throw it },
				).first()
			}
		}
		log.d { "Received batch: ${batch.toHexString(HexFormat.UpperCase)}" }
		BatchPacket.decode(batch).onEach {
			handlePacket(it)
			_packets.emit(it)
		}
	}.onFailure { log.e { "Failed to request batch: ${it.message}" } }

	/**
	 * Writes several records at once to the batch transfer characteristic, see [BatchPacket]. The watch
	 * doesn't reply. Like [write], failures are logged, not thrown.
	 *
	 * @param records The packets to write, e.g. [ClocksSettings.clocksPackets].
	 */
	@Throws(CancellationException::class)
	suspend fun writeBatch(records: List<ByteArray>) {
		runSuspendCatching { writeBatchOrThrow(records) }
	}

	/** Like [writeBatch], but throws what the write threw after logging it, see [writeOrThrow]. */
	@Throws(CancellationException::class, IOException::class, WatchNotConnectedException::class)
	suspend fun writeBatchOrThrow(records: List<ByteArray>) {
		check(!isDemo) { "The demo watch has no batch characteristics" }
		val batch = BatchPacket.encode(records)
		log.d { "Writing batch: ${batch.toHexString(HexFormat.UpperCase)}" }
		try {
			translateNotConnected { peripheral.write(batchTransferCharacteristic, batch, WriteType.WithResponse) }
		} catch (e: Exception) {
			log.e { "Failed to write a batch of ${records.size} records: ${e.message}" }
			throw e
		}
	}

	/**
	 * Requests data from the data request characteristic and waits for the reply on the data
	 * transfer characteristic, the same way the official app does:
	 * 1. Enables notifications on the data transfer characteristic.
	 * 2. Writes [request] to the data request characteristic.
	 * 3. Waits for one notification on the data transfer characteristic.
	 * 4. Writes [end] to the data request characteristic.
	 * 5. Disables notifications on the data transfer characteristic.
	 *
	 * @param request The packet that starts the transfer, e.g. [WatchStatus.requestPacket].
	 * @param end The packet that ends the transfer, e.g. [WatchStatus.endPacket].
	 * @param timeout How long to wait for the reply.
	 * @return The received data.
	 * @throws IllegalStateException on the demo watch, it has no data transfer characteristic.
	 */
	@Throws(CancellationException::class, IOException::class, WatchNotConnectedException::class)
	suspend fun requestData(request: ByteArray, end: ByteArray, timeout: Duration = 5.seconds): ByteArray {
		check(!isDemo) { "The demo watch has no data transfer characteristic" }
		log.d { "Requesting data: ${request.toHexString(HexFormat.UpperCase)}" }
		return translateNotConnected {
			withTimeout(timeout) {
				peripheral.observe(dataTransferCharacteristic) {
					peripheral.write(dataRequestCharacteristic, request, WriteType.WithResponse)
				}
					// write end packet before first() cancels the observation, which disables notifications
					.onEach { peripheral.write(dataRequestCharacteristic, end, WriteType.WithResponse) }
					.first()
			}
		}.also { log.d { "Received data: ${it.toHexString(HexFormat.UpperCase)}" } }
	}
}
