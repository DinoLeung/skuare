package xyz.d1n0.kasio.connection

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import co.touchlab.kermit.loggerConfigInit
import com.juul.kable.NotConnectedException
import com.juul.kable.State
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import xyz.d1n0.kasio.KasioLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ConnectionStateTest {
	@Test
	fun mapsKableStates() = runTest {
		assertEquals(ConnectionState.Connecting, State.Connecting.Services.toConnectionState())
		assertEquals(ConnectionState.Connected, State.Connected(this).toConnectionState())
		assertEquals(ConnectionState.Disconnecting, State.Disconnecting.toConnectionState())
		assertEquals(
			ConnectionState.Disconnected,
			State.Disconnected(State.Disconnected.Status.Timeout).toConnectionState(),
		)
	}

	@Test
	fun mappedStateFlowFollowsItsSource() = runTest {
		val source = MutableStateFlow<State>(State.Disconnected())
		val state = MappedStateFlow(source) { it.toConnectionState() }
		assertEquals(ConnectionState.Disconnected, state.value)

		val seen = mutableListOf<ConnectionState>()
		val collecting = launch { state.take(3).toList(seen) }
		runCurrent()
		source.value = State.Connecting.Bluetooth
		runCurrent()
		// the same connection state again is not emitted twice
		source.value = State.Connecting.Services
		runCurrent()
		source.value = State.Connected(this)
		collecting.join()

		assertEquals(
			listOf(ConnectionState.Disconnected, ConnectionState.Connecting, ConnectionState.Connected),
			seen,
		)
		assertEquals(ConnectionState.Connected, state.value)
	}

	@Test
	fun translatesKableNotConnectedException() {
		val kable = NotConnectedException("Disconnected")
		val thrown = assertFailsWith<WatchNotConnectedException> { translateNotConnected { throw kable } }
		assertSame(kable, thrown.cause)
	}

	@Test
	fun kableLogsGoToTheKasioLogger() {
		val lines = mutableListOf<String>()
		val previous = KasioLog.logger
		KasioLog.logger = Logger(
			config = loggerConfigInit(
				object : LogWriter() {
					override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
						lines += "$severity $tag $message"
					}
				},
				minSeverity = Severity.Info,
			),
			tag = "kasio",
		)
		try {
			KasioLogEngine.debug(null, "Kable/Peripheral", "dropped, below the minimum severity")
			KasioLogEngine.warn(null, "Kable/Peripheral", "Disconnected")
		} finally {
			KasioLog.logger = previous
		}

		assertEquals(listOf("Warn kasio Kable/Peripheral: Disconnected"), lines)
	}
}
