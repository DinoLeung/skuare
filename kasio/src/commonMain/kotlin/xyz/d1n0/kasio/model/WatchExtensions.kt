package xyz.d1n0.kasio.model

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import xyz.d1n0.kasio.connection.ConnectionState
import xyz.d1n0.kasio.connection.WatchNotConnectedException
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.helper.runSuspendCatching
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

suspend fun Watch.requestConnectReason() = request(OpCode.CONNECT_REASON)

suspend fun Watch.requestAppInfo() = request(OpCode.APP_INFO)
suspend fun Watch.writeAppInfo(appInfo: AppInfo) = write(appInfo.packet)

suspend fun Watch.requestWatchCondition() = request(OpCode.WATCH_CONDITION)

/**
 * Requests the watch status, which holds the battery level shown in the official app, and stores it
 * in [Watch.info].
 *
 * @return A [Result] that fails if the transfer times out or the watch status could not be parsed.
 */
suspend fun Watch.requestWatchStatus() =
	runSuspendCatching {
		val packet = requestData(WatchStatus.requestPacket, WatchStatus.endPacket)
		_info.update { it.parseWatchStatusPacket(packet) }
	}.onSuccess {
		log.d { "Watch status: ${info.value.watchStatus}, battery level: ${info.value.watchStatus?.batteryLevel?.let { "${it.bars}/5" } ?: "unknown"}" }
	}.onFailure { error ->
		log.e { "Error requesting watch status: ${error.message}" }
	}

/**
 * Runs [write], then [read], so the result is what the watch kept, e.g. the old value when it
 * rejected the write. A failed write is logged, not thrown, see [Watch.write], so the result is
 * still what the watch has.
 *
 * @param what What is written, for the log.
 * @return What [read] returned. Fails if the read-back does, e.g. no reply within its timeout.
 */
private suspend fun <T> Watch.writeThenRead(
	what: String,
	write: suspend Watch.() -> Unit,
	read: suspend Watch.() -> Result<T>,
): Result<T> =
	runSuspendCatching {
		write()
		read().getOrThrow()
	}.onFailure { error ->
		log.e { "Error reading back $what: ${error.message}" }
	}

/**
 * Requests [opCode], waits for the reply, see [Watch.query], then returns what [parse] reads from
 * it. The reply is parsed here, not read from the watch's state: a reply that doesn't parse leaves
 * the state as it was, and the read fails instead of returning the old value.
 */
private suspend fun <T : Any> Watch.read(opCode: OpCode, parse: Watch.(reply: ByteArray) -> T?): Result<T> =
	runSuspendCatching {
		val reply = query(opCode)
		checkNotNull(parse(reply)) { "No ${opCode.name} in its reply" }
	}

suspend fun Watch.requestConnectionSettings() = request(OpCode.CONNECTION_SETTINGS)
suspend fun Watch.readConnectionSettings() =
	read(OpCode.CONNECTION_SETTINGS) { info.value.parseConnectionSettingsPacket(it).connectionSettings }

/** Writes [connectionSettings], then reads them back. */
suspend fun Watch.writeConnectionSettings(connectionSettings: ConnectionSettings) =
	writeThenRead("connection settings", { write(connectionSettings.packet) }) { readConnectionSettings() }

suspend fun Watch.requestWatchSettings() = request(OpCode.WATCH_SETTINGS)
suspend fun Watch.readWatchSettings() =
	read(OpCode.WATCH_SETTINGS) { info.value.parseWatchSettingsPacket(it).watchSettings }

/** Writes [watchSettings], then reads them back. */
suspend fun Watch.writeWatchSettings(watchSettings: WatchSettings) =
	writeThenRead("watch settings", { write(watchSettings.packet) }) { readWatchSettings() }

suspend fun Watch.requestName() = request(OpCode.WATCH_NAME)
suspend fun Watch.readName() = read(OpCode.WATCH_NAME) { info.value.parseNamePacket(it).name }

/** Writes [watchName], then reads it back. */
suspend fun Watch.writeName(watchName: WatchName) =
	writeThenRead("watch name", { write(watchName.packet) }) { readName() }

suspend fun Watch.requestTimer() = request(OpCode.TIMER)
suspend fun Watch.readTimer() = read(OpCode.TIMER) { timer.value.parseTimerPacket(it).timer }

/**
 * Writes [timer] with the size of the watch's last timer reply, see [TimerSettings.packetSize],
 * then reads it back.
 */
suspend fun Watch.writeTimer(timer: Timer) =
	writeThenRead("timer", { write(timer.packet(size = this.timer.value.packetSize)) }) { readTimer() }

/**
 * Requests the clocks, one request per pair of clocks. The watch walks the pairs itself, a
 * request past the last pair gets an error.
 *
 * On watches with [Watch.hasBatchCharacteristics] the requests go in one batch, as the official
 * app does, e.g. 02 1D00 1D00, and this returns once the reply is processed. A failed batch is
 * stored in [Watch._clocksError], so waits for the clocks fail fast.
 */
suspend fun Watch.requestClocks() {
	_clocksError.value = null
	val pairs = (model.clockCount + 1) / 2
	if (hasBatchCharacteristics) {
		requestBatch(List(pairs) { OpCode.CLOCK to 0 }).onFailure { _clocksError.value = it }
	} else {
		repeat(pairs) {
			log.d { "requestClocks" }
			request(OpCode.CLOCK)
		}
	}
}

/**
 * Requests the clocks like [requestClocks] and waits until the watch has replied to every
 * request. The clocks may differ from what was last written, the watch ignores clocks it doesn't
 * have, e.g. a 4th clock on a watch with 3.
 *
 * @return The clocks the watch sent, see [Watch.clocks]. Fails if the watch replies to a clocks
 *         request with an error, or doesn't reply within [timeout].
 */
suspend fun Watch.readClocks(timeout: Duration = 5.seconds): Result<ClocksSettings> =
	runSuspendCatching {
		val replies = (model.clockCount + 1) / 2
		withTimeout(timeout) {
			coroutineScope {
				// subscribe before requesting, so no reply arrives before we listen
				val received = async(start = CoroutineStart.UNDISPATCHED) {
					packets
						.filter { it.isClocksReply() }
						.onEach { if (it.first() == OpCode.ERROR.byte) throw WatchErrorPacket(it) }
						.take(replies)
						.collect()
				}
				requestClocks()
				// a failed batch request sends no packets, see requestClocks
				_clocksError.value?.let { throw it }
				received.await()
			}
		}
		clocks.value
	}

private fun ByteArray.isClocksReply() = when (firstOrNull()) {
	OpCode.CLOCK.byte -> true
	OpCode.ERROR.byte -> getOrNull(2) == OpCode.CLOCK.byte
	else -> false
}

suspend fun Watch.writeClocks(clocksSettings: ClocksSettings) =
	clocksSettings.clocksPackets.forEach { writeOrThrow(it) }

/**
 * Writes the current time for the pinned clock, nothing if there is none.
 *
 * @throws TimeWriteUnansweredException if the write fails and the watch disconnects right after,
 *         see [timeWriteFailure]. Any other failure is thrown as it is.
 */
suspend fun Watch.writeTime(delay: Duration = 0.seconds) {
	val packet = clocks.value.pinnedClock?.getCurrentDateTimePacket(delay = delay) ?: return
	try {
		writeOrThrow(packet)
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		throw timeWriteFailure(e) { awaitDisconnecting() }
	}
}

private suspend fun Watch.awaitDisconnecting() {
	state.first { it is ConnectionState.Disconnecting || it is ConnectionState.Disconnected }
}

suspend fun Watch.requestAlarms() {
	request(OpCode.ALARM_A)
	request(OpCode.ALARM_B)
}

/**
 * Requests both alarm packets like [requestAlarms] and waits for the replies. Fails if one doesn't
 * arrive or parse, see [read]. The second is requested even if the first fails, so [Watch.alarms]
 * still gets it.
 */
suspend fun Watch.readAlarms(): Result<AlarmsSettings> =
	runSuspendCatching {
		val alarmA = runSuspendCatching { query(OpCode.ALARM_A) }
		val alarmB = query(OpCode.ALARM_B)
		alarms.value.parseAlarmAPacket(alarmA.getOrThrow()).parseAlarmBPacket(alarmB)
	}

/**
 * Writes the alarm packets, they hold every alarm and the hourly signal, then reads them back.
 * A packet not yet read from the watch is not written: [alarmSettings] can't hold its values, so
 * writing it would replace the alarms on the watch.
 */
suspend fun Watch.writeAlarms(alarmSettings: AlarmsSettings) =
	writeThenRead(
		what = "alarms",
		write = {
			val read = alarms.value
			// each of these values comes from one packet only
			if (read.hourlySignal != null) write(alarmSettings.alarmAPacket)
			if (read.snoozeAlarm != null) write(alarmSettings.alarmBPacket)
		},
	) { readAlarms() }

suspend fun Watch.requestTimeZoneConfigs() {
	for (i in 0 until model.clockCount) {
		request(OpCode.TIMEZONE_CONFIG, i)
	}
}

suspend fun Watch.writeTimeZoneConfigs(clocksSettings: ClocksSettings) =
	clocksSettings.timeZoneConfigPackets.forEach { writeOrThrow(it) }

suspend fun Watch.requestTimeZoneNames() {
	for (i in 0 until model.clockCount) {
		request(OpCode.TIMEZONE_NAME, i)
	}
}

/**
 * Writes the city names. On watches with short city names each name is followed by its short
 * name, the same order as the official app: 1F 00, 1F 06, 1F 01, 1F 07, …
 */
suspend fun Watch.writeTimeZoneNames(clocksSettings: ClocksSettings) =
	timeZoneNamePackets(clocksSettings).forEach { writeOrThrow(it) }

private fun Watch.timeZoneNamePackets(clocksSettings: ClocksSettings): List<ByteArray> =
	if (model.hasShortCityNames) {
		clocksSettings.timeZoneNamePackets
			.zip(clocksSettings.timeZoneShortNamePackets) { name, shortName -> listOf(name, shortName) }
			.flatten()
	} else {
		clocksSettings.timeZoneNamePackets
	}

private fun Watch.timeZoneLocationPackets(clocksSettings: ClocksSettings): List<ByteArray> =
	if (model.hasTimeZoneLocation) clocksSettings.coordinatesRadioIdPackets else emptyList()

suspend fun Watch.requestTimeZoneCoordinatesAndRadioId() {
	for (i in 0 until model.clockCount) {
		request(OpCode.TIMEZONE_LOCATION_RADIO_ID, i)
	}
}

/** Writes nothing on watches without [WatchFeatures.hasTimeZoneLocation]. */
suspend fun Watch.writeTimeZoneCoordinatesAndRadioId(clocksSettings: ClocksSettings) =
	timeZoneLocationPackets(clocksSettings).forEach { writeOrThrow(it) }

suspend fun Watch.requestReminderTitles() {
	for (i in 1..model.reminderCount) {
		request(OpCode.REMINDER_TITLE, i)
	}
}

/**
 * Writes the titles at [indexes], every title by default, then reads all of them back. Each title
 * is a packet of its own, see [RemindersSettings.reminderTitlePackets].
 */
suspend fun Watch.writeReminderTitles(
	remindersSettings: RemindersSettings,
	indexes: List<Int> = remindersSettings.reminderTitles.indices.toList(),
) = writeThenRead(
	what = "reminder titles",
	write = { remindersSettings.reminderTitlePackets.slice(indexes).forEach { write(it) } },
) { readReminderTitles() }

suspend fun Watch.requestReminderConfigs() {
	for (i in 1..model.reminderCount) {
		request(OpCode.REMINDER_CONFIG, i)
	}
}

/**
 * Writes the configs at [indexes], every config by default, then reads all of them back. Each
 * config is a packet of its own, see [RemindersSettings.reminderConfigPackets].
 */
suspend fun Watch.writeReminderConfigs(
	remindersSettings: RemindersSettings,
	indexes: List<Int> = remindersSettings.reminderConfigs.indices.toList(),
) = writeThenRead(
	what = "reminder configs",
	write = { remindersSettings.reminderConfigPackets.slice(indexes).forEach { write(it) } },
) { readReminderConfigs() }

/**
 * Requests the reminder titles like [requestReminderTitles] and waits for the watch to send each one.
 *
 * @return The titles the watch sent, parsed from the replies, see [awaitReminderReplies]. Fails if
 *         a title doesn't arrive within [timeout], e.g. the watch replied to its request with an
 *         error, or doesn't parse.
 */
suspend fun Watch.readReminderTitles(timeout: Duration = 5.seconds): Result<List<ReminderTitle?>> =
	runSuspendCatching {
		awaitReminderReplies(OpCode.REMINDER_TITLE, timeout) { requestReminderTitles() }
			.fold(reminders.value) { settings, reply -> settings.parseReminderTitlePacket(reply) }
			.reminderTitles
	}

/**
 * Requests the reminder configs like [requestReminderConfigs] and waits for the watch to send each
 * one.
 *
 * @return The configs the watch sent, parsed from the replies, see [awaitReminderReplies]. Fails if
 *         a config doesn't arrive within [timeout], e.g. the watch replied to its request with an
 *         error, or doesn't parse.
 */
suspend fun Watch.readReminderConfigs(timeout: Duration = 5.seconds): Result<List<ReminderConfig?>> =
	runSuspendCatching {
		awaitReminderReplies(OpCode.REMINDER_CONFIG, timeout) { requestReminderConfigs() }
			.fold(reminders.value) { settings, reply -> settings.parseReminderConfigPacket(reply) }
			.reminderConfigs
	}

/**
 * Sends the requests in [request] and waits for a reply with [opCode] for each reminder, like
 * [Watch.query] for several records. A reply is told apart by its position, byte 1, see
 * [RemindersSettings.parseReminderTitlePacket], so the replies can come in any order and a repeated
 * one doesn't stand in for a missing one.
 *
 * The replies are parsed again by the caller, not read from the watch's state, which keeps the old
 * value when a reply doesn't parse.
 *
 * @return The replies, by position.
 */
private suspend fun Watch.awaitReminderReplies(
	opCode: OpCode,
	timeout: Duration,
	request: suspend Watch.() -> Unit,
): List<ByteArray> {
	val positions = 1..model.reminderCount
	if (positions.isEmpty()) return emptyList()
	val replies = mutableMapOf<Int, ByteArray>()
	withTimeout(timeout) {
		coroutineScope {
			// subscribe before requesting, so no reply arrives before we listen
			val received = async(start = CoroutineStart.UNDISPATCHED) {
				packets.filter { it.firstOrNull() == opCode.byte }.first { reply ->
					reply.getOrNull(1)?.toInt()?.takeIf { it in positions }?.let { replies[it] = reply }
					replies.size == positions.count()
				}
			}
			request()
			received.await()
		}
	}
	return positions.map { replies.getValue(it) }
}

/**
 * Writes the clocks, then their time zone configs, names, coordinates and radio IDs. Coordinates
 * and radio IDs are left out on watches without [WatchFeatures.hasTimeZoneLocation], as the
 * official app does.
 *
 * On watches with [Watch.hasBatchCharacteristics] they go in batches, in the official app's order:
 * clocks, configs, coordinates and radio IDs, then names. Otherwise each packet is written to the
 * IO characteristic.
 *
 * Unlike most writes, a failed one throws, e.g. [WatchNotConnectedException], so a sync
 * or save that didn't reach the watch fails.
 *
 * @throws IllegalArgumentException if a clock isn't initialized.
 */
private suspend fun Watch.writeClocksAndTimeZoneData(clocksSettings: ClocksSettings) {
	if (hasBatchCharacteristics) {
		val batches = listOf(
			clocksSettings.clocksPackets,
			clocksSettings.timeZoneConfigPackets,
			timeZoneLocationPackets(clocksSettings),
			timeZoneNamePackets(clocksSettings),
		)
		// no coordinates without hasTimeZoneLocation, and an empty batch can't be encoded
		batches.filter { it.isNotEmpty() }.forEach { writeBatchOrThrow(it) }
	} else {
		writeClocks(clocksSettings)
		writeTimeZoneConfigs(clocksSettings)
		writeTimeZoneNames(clocksSettings)
		writeTimeZoneCoordinatesAndRadioId(clocksSettings)
	}
}

/**
 * Writes clocks and their time zone data to the watch, then reads the clocks back.
 *
 * Clock and time zone writes must be wrapped in a clocks update session (`21 00 01` … `21 01 01`),
 * as the official app does, otherwise requesting clocks afterwards errors. The end packet
 * persists the changes on the watch, but doesn't adjust its time, e.g. turning DST off on the
 * home clock leaves the time as it was, so the time is written last.
 *
 * This function:
 * 1. Starts the clocks update session.
 * 2. Writes clocks and their time zone data, see [writeClocksAndTimeZoneData].
 * 3. Ends the clocks update session.
 * 4. Reads the clocks back, see [readClocks], so [Watch.clocks] holds what the watch saved.
 *    That can differ from [clocksSettings], e.g. the watch ignores clocks it doesn't have.
 * 5. Writes the current time for the saved pinned clock, see [writeTime].
 *
 * Packets are built by each write as it runs, so if one cannot be built (e.g. an uninitialized
 * clock) the update session has already started and is left open.
 *
 * @param clocksSettings The clocks to write, all clocks must be initialized.
 * @return A [Result] with the clocks the watch saved, that fails if a packet could not be built
 *         or written, or if reading the clocks back fails.
 */
suspend fun Watch.writeClocksTimezones(clocksSettings: ClocksSettings): Result<ClocksSettings> =
	runSuspendCatching {
		startClockUpdateSession()
		writeClocksAndTimeZoneData(clocksSettings)
		endClockUpdateSession()

		val saved = readClocks().getOrThrow()
		writeTime()
		saved
	}.onSuccess {
		log.d { "Clocks and time zones written" }
	}.onFailure { error ->
		log.e { "Error writing clocks and time zones: ${error.message}" }
	}

/**
 * Synchronizes the watch's time, optionally including time zone data.
 *
 * This function:
 * 1. Ensures clock settings are initialized, requesting them if necessary (with a 10-second timeout).
 * 2. Writes current clock settings to the watch.
 * 3. Writes time zone radio configuration and coordinates.
 * 4. Sends the current date and time (optionally delayed) to the watch.
 *
 * A clocks or time zone write that fails as the watch disconnects is thrown as
 * [ClocksWriteUnansweredException], see [clocksWriteFailure]. The time write throws as [writeTime].
 *
 * @param delay Optional delay to apply to the current time before syncing (default is 0).
 */
suspend fun Watch.adjustTime(delay: Duration = 0.seconds) =
	runSuspendCatching {
		if (clocks.value.isInitialized == false) {
			requestClocks()
			withTimeoutOrNull(10.seconds) {
				while (clocks.value.isInitialized == false) {
					_clocksError.value?.let { throw it }
					// a request the watch never got isn't a timeout
					requireConnected()
					delay(100.milliseconds)
				}
			} ?: throw WatchTimeoutException("Timeout waiting for clocks initialization")
		}
		try {
			writeClocksAndTimeZoneData(clocks.value)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			throw clocksWriteFailure(e) { awaitDisconnecting() }
		}
		writeTime(delay = delay)
	}.onSuccess {
		log.d { "Time sync completed" }
	}.onFailure { error ->
		log.e { "Error syncing time: ${error.message}" }
	}

/**
 * Throws [WatchNotConnectedException] if the watch is no longer connected. [Watch.request] logs a
 * failure instead of throwing, so a wait for its reply checks the connection, e.g. to report a
 * lost connection rather than a timeout.
 */
private fun Watch.requireConnected() {
	if (state.value !is ConnectionState.Connected) throw WatchNotConnectedException("Watch disconnected")
}

/**
 * Hand adjustment on this watch, see [HandAdjuster]. Only for watches with
 * [WatchFeatures.canAdjustHands].
 *
 * @throws IllegalStateException if the watch can't adjust hands.
 */
fun Watch.handAdjuster(): HandAdjuster {
	check(model.canAdjustHands) { "$model can't adjust hands" }
	return HandAdjuster(write = ::write, packets = packets)
}

suspend fun Watch.startClockUpdateSession() = writeOrThrow(ClocksSettings.clocksUpdateSessionStartPacket)

suspend fun Watch.endClockUpdateSession() = writeOrThrow(ClocksSettings.clocksUpdateSessionEndPacket)

/**
 * Processes an incoming BLE packet by dispatching it based on its opcode.
 *
 * This suspend function extracts the opcode from the first byte of the [packet] and routes the packet
 * to the corresponding handler. Depending on the opcode, it will attempt to parse the packet data using
 * various parsing methods.
 *
 * If an error occurs during parsing, the function logs an appropriate error message.
 *
 * TODO: now all top level properties are MutableStateFlow, should make all underlying properties val
 *
 * @param packet A [ByteArray] containing the raw BLE packet data received from the peripheral.
 */
internal suspend fun Watch.handlePacket(packet: ByteArray) = when (packet.firstOrNull()?.let { OpCode.fromByte(it) }) {
	OpCode.CONNECT_REASON -> {
		runCatching {
			_info.update { it.parseConnectReasonPacket(packet) }
		}.onFailure { log.e { "Failed to parse connect reason packet: ${it.message}" } }
	}

	OpCode.CONNECTION_SETTINGS -> {
		runCatching {
			_info.update { it.parseConnectionSettingsPacket(packet) }
		}.onFailure { log.e { "Failed to parse auto sync settings packet: ${it.message}" } }
	}

	OpCode.WATCH_SETTINGS -> {
		runCatching {
			_info.update { it.parseWatchSettingsPacket(packet) }
		}.onFailure { log.e { "Failed to parse settings packet: ${it.message}" } }
	}

	OpCode.WATCH_NAME -> {
		runCatching {
			_info.update { it.parseNamePacket(packet) }
		}.onFailure { log.e { "Failed to parse name packet: ${it.message}" } }
	}

	OpCode.APP_INFO -> {
		runCatching {
			_info.update { it.parseAppInfoPacket(packet) }
		}.onFailure { log.e { "Failed to parse app info packet: ${it.message}" } }
	}

	OpCode.WATCH_CONDITION -> {
		// 28 13 1A 01 (4/5 battery in official app)
		// 28 0F 1D 00 (2/5 battery in official app)
		// 28 0F 19 00 (3/5 battery in official app)
		// battery byte does not match the official app, which uses the watch status instead, see WatchStatus
		log.d { packet.toHexString(HexFormat.UpperCase) }
	}

	OpCode.CLOCK -> {
		runCatching {
			log.d { packet.toHexString(HexFormat.UpperCase) }
			_clocks.update { it.parseClocksPacket(packet) }
		}.onFailure {
			_clocksError.value = it
			log.e { "Failed to parse clocks packet: ${it.message}" }
		}
	}

	OpCode.TIMEZONE_NAME -> { /* Do Nothing */
	}

	OpCode.TIMEZONE_CONFIG -> { /* Do Nothing */
	}

	OpCode.TIMEZONE_LOCATION_RADIO_ID -> { /* Do Nothing */
	}

	OpCode.ALARM_A -> {
		runCatching {
			_alarms.update { it.parseAlarmAPacket(packet) }
		}.onFailure { log.e { "Failed to parse alarm A packet: ${it.message}" } }
	}

	OpCode.ALARM_B -> {
		runCatching {
			_alarms.update { it.parseAlarmBPacket(packet) }
		}.onFailure { log.e { "Failed to parse alarm B packet: ${it.message}" } }
	}

	OpCode.TIMER -> {
		runCatching {
			_timer.update { it.parseTimerPacket(packet) }
		}.onFailure { log.e { "Failed to parse timer packet: ${it.message}" } }
	}

	OpCode.REMINDER_TITLE -> {
		runCatching {
			_reminders.update { it.parseReminderTitlePacket(packet) }
		}.onFailure { log.e { "Failed to parse reminder title packet: ${it.message}" } }
	}

	OpCode.REMINDER_CONFIG -> {
		runCatching {
			// it returns 3101000000000000000000 on new watches
			_reminders.update { it.parseReminderConfigPacket(packet) }
		}.onFailure { log.e { "Failed to parse reminder config packet: ${it.message}" } }
	}

	OpCode.HAND_ADJUST -> {
		// a reply to a command, waited on by HandAdjuster
		log.d { packet.toHexString(HexFormat.UpperCase) }
	}

	OpCode.ERROR -> {
		log.e { "Error: ${packet.toHexString(HexFormat.UpperCase)}" }
		// so waits for the clocks, e.g. adjustTime, fail fast instead of timing out
		runCatching { WatchErrorPacket(packet) }
			.getOrNull()
			?.takeIf { it.failedOpCode == OpCode.CLOCK }
			?.let { _clocksError.value = it }
	}
	else -> log.e { "Unsupported packet: ${packet.toHexString(HexFormat.UpperCase)}" }
}
