package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServiceIdleTest {
	private fun idle(
		sessionRunning: Boolean = false,
		ringing: Boolean = false,
		connectionActive: Boolean = false,
		connectedIds: Set<String> = emptySet(),
		connecting: Set<String> = emptySet(),
	) = isServiceIdle(sessionRunning, ringing, connectionActive, connectedIds, connecting)

	@Test
	fun nothingGoingOnIsIdle() {
		assertTrue(idle())
	}

	@Test
	fun aSessionOrRingingIsNotIdle() {
		assertFalse(idle(sessionRunning = true))
		assertFalse(idle(ringing = true))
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
