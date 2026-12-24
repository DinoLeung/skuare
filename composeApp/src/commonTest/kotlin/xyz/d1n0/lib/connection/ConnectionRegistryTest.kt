package xyz.d1n0.lib.connection

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionRegistryTest {
	private class FakeConnection {
		val disconnected = CompletableDeferred<Unit>()
		var disconnectCalls = 0
		var closeCalls = 0
	}

	private fun TestScope.registry(onDisconnected: (String) -> Unit = {}) =
		ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			disconnect = { it.disconnectCalls++ },
			awaitDisconnected = { it.disconnected.await() },
			close = { it.closeCalls++ },
			onDisconnected = { id, _ -> onDisconnected(id) },
		)

	@Test
	fun startsEmpty() = runTest {
		assertEquals(emptyMap(), registry().values.value)
	}

	@Test
	fun connectPublishesConnectedValue() = runTest {
		val connection = FakeConnection()
		val registry = registry()

		val result = registry.connect("a") { connection }

		assertTrue(result === connection)
		assertTrue(registry.values.value["a"] === connection)
	}

	@Test
	fun connectDisconnectsAndClosesPreviousValueOfSameId() = runTest {
		val first = FakeConnection()
		val second = FakeConnection()
		val registry = registry()
		registry.connect("a") { first }

		registry.connect("a") { second }

		assertEquals(1, first.disconnectCalls)
		assertEquals(1, first.closeCalls)
		assertTrue(registry.values.value["a"] === second)
	}

	@Test
	fun connectLeavesOtherIdsAlone() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val registry = registry()
		registry.connect("a") { a }

		registry.connect("b") { b }

		assertEquals(0, a.disconnectCalls)
		assertEquals(0, a.closeCalls)
		assertEquals(setOf("a", "b"), registry.values.value.keys)
		assertTrue(registry.values.value["a"] === a)
		assertTrue(registry.values.value["b"] === b)
	}

	@Test
	fun differentIdsConnectAtTheSameTime() = runTest {
		val registry = registry()
		val aConnecting = CompletableDeferred<Unit>()
		val releaseA = CompletableDeferred<Unit>()
		val a = FakeConnection()
		val b = FakeConnection()

		val connectingA = async {
			registry.connect("a") {
				aConnecting.complete(Unit)
				releaseA.await()
				a
			}
		}
		aConnecting.await()

		// b connects while a is still connecting
		assertTrue(registry.connect("b") { b } === b)
		assertTrue(connectingA.isActive)

		releaseA.complete(Unit)
		assertTrue(connectingA.await() === a)
		assertEquals(setOf("a", "b"), registry.values.value.keys)
	}

	@Test
	fun connectsForSameIdRunOneAfterTheOther() = runTest {
		val registry = registry()
		val firstConnecting = CompletableDeferred<Unit>()
		val releaseFirst = CompletableDeferred<Unit>()
		val first = FakeConnection()
		val second = FakeConnection()
		var secondStarted = false

		val connectingFirst = async {
			registry.connect("a") {
				firstConnecting.complete(Unit)
				releaseFirst.await()
				first
			}
		}
		firstConnecting.await()
		val connectingSecond = async {
			registry.connect("a") {
				secondStarted = true
				second
			}
		}
		runCurrent()

		assertFalse(secondStarted)

		releaseFirst.complete(Unit)
		connectingFirst.await()
		assertTrue(connectingSecond.await() === second)
		// the second replaced the first once it got its turn
		assertEquals(1, first.disconnectCalls)
		assertEquals(1, first.closeCalls)
		assertTrue(registry.values.value["a"] === second)
	}

	@Test
	fun replacedValueDisconnectingLateDoesNotReleaseCurrentValue() = runTest {
		val first = FakeConnection()
		val second = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = registry { observed += it }
		registry.connect("a") { first }
		registry.connect("a") { second }

		first.disconnected.complete(Unit)
		runCurrent()

		assertTrue(registry.values.value["a"] === second)
		assertEquals(emptyList(), observed)
	}

	@Test
	fun connectIfAbsentRejectsSecondConnectionForSameIdWithoutCreatingIt() = runTest {
		val first = FakeConnection()
		val registry = registry()
		var presentCalls = 0
		var connectCalls = 0
		registry.connectIfAbsent("a", onPresent = {}, connect = { first })

		val result = registry.connectIfAbsent(
			"a",
			onPresent = { presentCalls++ },
			connect = {
				connectCalls++
				FakeConnection()
			},
		)

		assertNull(result)
		assertEquals(1, presentCalls)
		assertEquals(0, connectCalls)
		assertTrue(registry.values.value["a"] === first)
	}

	@Test
	fun connectIfAbsentConnectsWhileAnotherIdIsHeld() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val registry = registry()
		var presentCalls = 0
		registry.connect("a") { a }

		val result = registry.connectIfAbsent("b", onPresent = { presentCalls++ }, connect = { b })

		assertTrue(result === b)
		assertEquals(0, presentCalls)
		assertEquals(0, a.disconnectCalls)
		assertEquals(setOf("a", "b"), registry.values.value.keys)
	}

	@Test
	fun observedDisconnectionClearsAndClosesOnlyThatValue() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = registry { observed += it }
		registry.connect("a") { a }
		registry.connect("b") { b }

		a.disconnected.complete(Unit)
		runCurrent()

		assertEquals(setOf("b"), registry.values.value.keys)
		assertEquals(1, a.closeCalls)
		assertEquals(0, b.closeCalls)
		assertEquals(listOf("a"), observed)
	}

	@Test
	fun alreadyDisconnectedValueIsReleasedWithoutWaitingForAnotherState() = runTest {
		val connection = FakeConnection().also { it.disconnected.complete(Unit) }
		val registry = registry()

		registry.connect("a") { connection }
		runCurrent()

		assertEquals(emptyMap(), registry.values.value)
		assertEquals(1, connection.closeCalls)
	}

	@Test
	fun disconnectDelegatesToValueOfThatIdOnly() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val registry = registry()
		registry.connect("a") { a }
		registry.connect("b") { b }

		registry.disconnect("a")

		assertEquals(1, a.disconnectCalls)
		assertEquals(0, b.disconnectCalls)
	}

	@Test
	fun disconnectOfExpectedValueLeavesAnotherOneHeldForThatId() = runTest {
		val first = FakeConnection()
		val second = FakeConnection()
		val registry = registry()
		registry.connect("a") { first }
		registry.connect("a") { second }

		registry.disconnect("a", expected = first)

		assertEquals(0, second.disconnectCalls)
		assertTrue(registry.values.value["a"] === second)

		registry.disconnect("a", expected = second)

		assertEquals(1, second.disconnectCalls)
	}

	@Test
	fun disconnectOfUnknownIdDoesNothing() = runTest {
		val a = FakeConnection()
		val registry = registry()
		registry.connect("a") { a }

		registry.disconnect("b")

		assertEquals(0, a.disconnectCalls)
		assertTrue(registry.values.value["a"] === a)
	}

	@Test
	fun replacingValueLeavesOtherIdsAloneAndDoesNotReportIt() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = registry { observed += it }
		registry.connect("a") { a }
		registry.connect("b") { b }

		registry.connect("a") { FakeConnection() }

		assertEquals(1, a.disconnectCalls)
		assertEquals(1, a.closeCalls)
		assertEquals(0, b.disconnectCalls)
		assertEquals(0, b.closeCalls)
		assertTrue(registry.values.value["b"] === b)

		// its disconnect showing up later isn't reported either
		a.disconnected.complete(Unit)
		runCurrent()
		assertEquals(emptyList(), observed)
	}

	@Test
	fun replacedValueDisconnectingBeforeConnectReturnsIsNotReported() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			// the disconnect is observed while the eviction is still going on
			disconnect = {
				it.disconnectCalls++
				it.disconnected.complete(Unit)
				runCurrent()
			},
			awaitDisconnected = { it.disconnected.await() },
			close = { it.closeCalls++ },
			onDisconnected = { id, _ -> observed += id },
		)
		registry.connect("a") { a }

		registry.connect("a") { b }
		runCurrent()

		assertEquals(emptyList(), observed)
		assertEquals(1, a.closeCalls)
		assertEquals(0, b.closeCalls)
		assertTrue(registry.values.value["a"] === b)
	}

	@Test
	fun replacedValueIsReleasedWithoutReportingWhenDisconnectNeverReturns() = runTest {
		val a = FakeConnection()
		val b = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			disconnect = { awaitCancellation() },
			awaitDisconnected = { it.disconnected.await() },
			close = { it.closeCalls++ },
			onDisconnected = { id, _ -> observed += id },
		)
		registry.connect("a") { a }

		// the connect behind it isn't held up for good, virtual time passes here
		registry.connect("a") { b }

		assertEquals(1, a.closeCalls)
		assertTrue(registry.values.value["a"] === b)
		assertEquals(emptyList(), observed)
	}

	@Test
	fun releaseIfHeldReleasesAndReportsWithoutObservedDisconnection() = runTest {
		val a = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = registry { observed += it }
		registry.connect("a") { a }

		assertTrue(registry.releaseIfHeld("a", a))

		assertEquals(1, a.closeCalls)
		assertEquals(emptyMap(), registry.values.value)
		assertEquals(listOf("a"), observed)

		// its disconnect showing up later isn't released or reported again
		a.disconnected.complete(Unit)
		runCurrent()
		assertEquals(1, a.closeCalls)
		assertEquals(listOf("a"), observed)
	}

	@Test
	fun onDisconnectedGetsTheResourceThatWasReleased() = runTest {
		val released = mutableListOf<FakeConnection>()
		val registry = ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			disconnect = {},
			awaitDisconnected = { it.disconnected.await() },
			close = {},
			onDisconnected = { _, value -> released += value },
		)
		val first = FakeConnection()
		val second = FakeConnection()
		val third = FakeConnection()
		registry.connect("a") { first }
		registry.connect("a") { second }

		// the one a connection replaced isn't reported, the end of the one held now is its own
		second.disconnected.complete(Unit)
		runCurrent()
		assertEquals(listOf(second), released)

		registry.connect("a") { third }
		assertTrue(registry.releaseIfHeld("a", third))
		assertEquals(listOf(second, third), released)
	}

	@Test
	fun releaseIfHeldLeavesAnotherValueHeldForThatId() = runTest {
		val first = FakeConnection()
		val second = FakeConnection()
		val observed = mutableListOf<String>()
		val registry = registry { observed += it }
		registry.connect("a") { first }
		registry.connect("a") { second }

		assertFalse(registry.releaseIfHeld("a", first))

		assertEquals(0, second.closeCalls)
		assertTrue(registry.values.value["a"] === second)
		assertEquals(emptyList(), observed)
	}

	@Test
	fun failedDisconnectStillReplacesPreviousValue() = runTest {
		val first = FakeConnection()
		val second = FakeConnection()
		val registry = ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			disconnect = { error("disconnect failed") },
			awaitDisconnected = { it.disconnected.await() },
			close = { it.closeCalls++ },
		)
		registry.connect("a") { first }

		registry.connect("a") { second }

		assertEquals(1, first.closeCalls)
		assertTrue(registry.values.value["a"] === second)
	}

	@Test
	fun connectCancelledWhileDisconnectingReleasesPreviousWithoutConnecting() = runTest {
		val first = FakeConnection()
		val other = FakeConnection()
		val disconnecting = CompletableDeferred<Unit>()
		val observed = mutableListOf<String>()
		val registry = ConnectionRegistry<String, FakeConnection>(
			scope = backgroundScope,
			disconnect = {
				disconnecting.complete(Unit)
				awaitCancellation()
			},
			awaitDisconnected = { it.disconnected.await() },
			close = { it.closeCalls++ },
			// nothing replaces it, so its end is reported, e.g. to end its notification
			onDisconnected = { id, _ -> observed += id },
		)
		registry.connect("a") { first }
		registry.connect("b") { other }
		var connectCalls = 0

		val job = launch {
			registry.connect("a") {
				connectCalls++
				FakeConnection()
			}
		}
		disconnecting.await()
		job.cancel()
		runCurrent()

		assertTrue(job.isCompleted)
		assertEquals(0, connectCalls)
		assertEquals(1, first.closeCalls)
		assertEquals(listOf("a"), observed)
		assertEquals(setOf("b"), registry.values.value.keys)

		// its disconnect showing up later doesn't report it again
		first.disconnected.complete(Unit)
		runCurrent()
		assertEquals(listOf("a"), observed)
	}

	@Test
	fun failedConnectionLeavesIdEmpty() = runTest {
		val registry = registry()
		val failure = IllegalStateException("connect failed")

		val thrown = assertFailsWith<IllegalStateException> {
			registry.connect("a") { throw failure }
		}

		assertTrue(thrown === failure)
		assertEquals(emptyMap(), registry.values.value)
	}

	@Test
	fun failedConnectionDoesNotBlockNextConnectForSameId() = runTest {
		val registry = registry()
		val connection = FakeConnection()
		assertFailsWith<IllegalStateException> { registry.connect("a") { error("connect failed") } }

		assertTrue(registry.connect("a") { connection } === connection)
	}
}
