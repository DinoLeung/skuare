package xyz.d1n0.sync

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveConnectionsTest {
	@Test
	fun lastEndedConnectionIsReported() {
		val connections = ActiveConnections()
		connections.started("a")

		assertTrue("a" in connections)
		assertTrue(connections.ended("a"))
		assertTrue(connections.isEmpty)
	}

	@Test
	fun endingOneOfSeveralIsNotTheLast() {
		val connections = ActiveConnections()
		connections.started("a")
		connections.started("b")

		assertFalse(connections.ended("a"))
		assertFalse("a" in connections)
		assertTrue("b" in connections)
		assertTrue(connections.ended("b"))
	}

	@Test
	fun endingAnIdThatIsNotActiveIsNeverTheLast() {
		val connections = ActiveConnections()
		connections.started("a")

		assertFalse(connections.ended("b"))
		assertTrue("a" in connections)
		// ended twice, the second one finds nothing
		assertTrue(connections.ended("a"))
		assertFalse(connections.ended("a"))
	}

	@Test
	fun startingTwiceCountsOnce() {
		val connections = ActiveConnections()
		connections.started("a")
		connections.started("a")

		assertTrue(connections.ended("a"))
	}
}
