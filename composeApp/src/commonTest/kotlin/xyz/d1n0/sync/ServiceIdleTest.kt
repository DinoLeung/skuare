package xyz.d1n0.sync

import xyz.d1n0.kasio.model.Watch
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServiceIdleTest {
	private fun idle(
		sessionIds: Set<String> = emptySet(),
		ringing: Boolean = false,
		connectionActive: Boolean = false,
		connectedIds: Set<String> = emptySet(),
		connecting: Set<String> = emptySet(),
	) = isServiceIdle(sessionIds, ringing, connectionActive, connectedIds, connecting)

	@Test
	fun nothingGoingOnIsIdle() {
		assertTrue(idle())
	}

	@Test
	fun aSessionOrRingingIsNotIdle() {
		assertFalse(idle(sessionIds = setOf("a")))
		assertFalse(idle(ringing = true))
	}

	@Test
	fun aSessionOfEitherWatchKeepsTheServiceUp() {
		assertFalse(idle(sessionIds = setOf("b"), connectionActive = true, connectedIds = setOf("a")))
		assertFalse(idle(sessionIds = setOf("a", "b")))
	}

	@Test
	fun aKeptWatchWithoutASessionKeepsTheServiceUpWhileItIsConnected() {
		// its session ended when it was left connected, the connection alone holds the service
		assertFalse(idle(connectionActive = true, connectedIds = setOf("a")))
		// and the service stops once the watch is gone, with no session left
		assertTrue(idle(connectionActive = false, connectedIds = emptySet()))
	}

	@Test
	fun aConnectedWatchIsNotIdleWhileItsConnectionIsActive() {
		assertFalse(idle(connectionActive = true, connectedIds = setOf("a")))
	}

	@Test
	fun aConnectedWatchWithoutAnActiveConnectionIsIdle() {
		// e.g. one the app connected, it has no notification of the service's
		assertTrue(idle(connectionActive = false, connectedIds = setOf("a")))
	}

	@Test
	fun theDemoWatchAloneIsIdle() {
		assertTrue(idle(connectionActive = true, connectedIds = setOf(Watch.DEMO_ID)))
		assertFalse(idle(connectionActive = true, connectedIds = setOf(Watch.DEMO_ID, "a")))
	}

	@Test
	fun aWatchConnectingIsNotIdle() {
		assertFalse(idle(connecting = setOf("a")))
	}
}
