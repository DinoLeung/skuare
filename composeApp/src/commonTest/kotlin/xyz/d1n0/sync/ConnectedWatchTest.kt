package xyz.d1n0.sync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.kasio.constant.OpCode
import xyz.d1n0.kasio.model.DemoWatch
import xyz.d1n0.kasio.model.Watch
import xyz.d1n0.kasio.model.WatchErrorPacket
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The time sync a session runs on a real [Watch], here the demo watch, which keeps what was
 * written. The session tests replace it with a fake.
 */
class ConnectedWatchTest {
	private lateinit var watch: Watch

	@BeforeTest
	fun setUp() {
		startKoin { modules(module { single { Log } }) }
	}

	@AfterTest
	fun tearDown() {
		watch.close()
		stopKoin()
	}

	private suspend fun connected(demo: DemoWatch = DemoWatch()): ConnectedWatch {
		watch = Watch.demo(demo)
		watch.connect()
		return KableConnectedWatch(watch)
	}

	/** What was last written with [opCode] at [position], null if nothing was. */
	private suspend fun written(opCode: OpCode, position: Int): ByteArray? = withTimeoutOrNull(1000) {
		coroutineScope {
			val reply = async(start = CoroutineStart.UNDISPATCHED) {
				watch.packets.first { it[0] == opCode.byte && it[1] == position.toByte() }
			}
			watch.request(opCode, position)
			reply.await()
		}
	}

	@Test
	fun aSyncReadsTheClocksAndSendsThePinnedClocksTime() = runTest {
		val connected = connected()

		assertTrue(connected.adjustTime().isSuccess)

		// year (2 bytes, little endian), month, day, hour, minute, second
		val packet = watch.query(OpCode.CURRENT_TIME)
		val bytes = packet.map { it.toInt() and 0xFF }
		val sent = LocalDateTime(bytes[1] + bytes[2] * 256, bytes[3], bytes[4], bytes[5], bytes[6], bytes[7])
		// the pinned clock is Adelaide, so the phone's own time fails here unless the phone is there too
		val expected = assertNotNull(watch.clocks.value.pinnedClock).getCurrentDateTime()
		val apart = (expected.toInstant(UtcOffset.ZERO) - sent.toInstant(UtcOffset.ZERO)).absoluteValue
		assertTrue(apart < 1.minutes, "Sent ${packet.toHexString()}, expected $expected")
	}

	@Test
	fun aSyncWritesTheTimeZoneDataOfEveryClock() = runTest {
		connected().adjustTime().getOrThrow()

		repeat(watch.model.clockCount) { position ->
			assertNotNull(written(OpCode.TIMEZONE_CONFIG, position), "config $position")
			assertNotNull(written(OpCode.TIMEZONE_NAME, position), "name $position")
			// the short name is 6 positions after the full one
			assertNotNull(written(OpCode.TIMEZONE_NAME, position + 6), "short name $position")
			assertNotNull(written(OpCode.TIMEZONE_LOCATION_RADIO_ID, position), "location $position")
		}
	}

	@Test
	fun aSyncLeavesOutWhatTheWatchDoesNotHave() = runTest {
		val connected = connected()
		connected.useCustomModel(DemoWatch.model.copy(clockCount = 2, hasShortCityNames = false, hasTimeZoneLocation = false))

		connected.adjustTime().getOrThrow()

		assertNotNull(written(OpCode.TIMEZONE_NAME, 1))
		assertNull(written(OpCode.TIMEZONE_NAME, 2))
		assertNull(written(OpCode.TIMEZONE_NAME, 6))
		assertNull(written(OpCode.TIMEZONE_LOCATION_RADIO_ID, 0))
	}

	@Test
	fun aWatchThatRefusesItsClocksFailsTheSyncAtOnceAndGetsNoTime() = runTest {
		val connected = connected(DemoWatch().apply { erroredRequests = setOf(OpCode.CLOCK) })

		assertIs<WatchErrorPacket>(connected.adjustTime().exceptionOrNull())

		// not after the 10 seconds it waits for clocks that never come
		assertEquals(0, testScheduler.currentTime)
		assertFailsWith<TimeoutCancellationException> { watch.query(OpCode.CURRENT_TIME) }
	}
}
