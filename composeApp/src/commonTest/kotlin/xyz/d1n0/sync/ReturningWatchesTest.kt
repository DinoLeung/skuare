package xyz.d1n0.sync

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ReturningWatchesTest {
	private val time = TestTimeSource()
	private val returning = ReturningWatches(quietTime = 2.seconds, timeSource = time)

	@Test
	fun aWatchNotSeenBeforeCounts() = assertTrue(returning.advertised("A"))

	@Test
	fun aWatchStillAdvertisingAfterItWasLetGoDoesntCount() {
		returning.connected("A")
		repeat(20) {
			time += 500.milliseconds
			assertFalse(returning.advertised("A"))
		}
	}

	@Test
	fun aWatchBackAfterASilenceCountsOnce() {
		returning.connected("A")
		time += 3.seconds

		assertTrue(returning.advertised("A"))
		time += 500.milliseconds
		assertFalse(returning.advertised("A"))
		assertTrue(returning.advertised("B"))
	}
}
