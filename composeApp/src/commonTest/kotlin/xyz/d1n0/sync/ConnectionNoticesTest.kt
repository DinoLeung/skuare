package xyz.d1n0.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionNoticesTest {
	@Test
	fun everyWatchGetsItsOwnNotificationIdAndKeepsIt() {
		val notices = ConnectionNotices(firstNotificationId = 2)
		val a = notices.started("a", "A")
		val b = notices.started("b", "B")

		assertEquals(2, a.notificationId)
		assertEquals(3, b.notificationId)
		notices.ended("a")
		notices.dropEnded()
		assertEquals(2, notices.started("a", "A").notificationId)
		assertEquals(listOf("b", "a"), notices.all.map { it.watchId })
	}

	@Test
	fun eachWatchKeepsItsOwnNameAndStatus() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", null)

		notices.syncing("a")
		notices.connected("b", "B")

		assertEquals(NoticeStatus.Syncing, notices["a"]?.status)
		assertEquals("A", notices["a"]?.name)
		assertEquals(NoticeStatus.Connected, notices["b"]?.status)
		assertEquals("B", notices["b"]?.name)
	}

	@Test
	fun connectedAfterSyncingShowsConnectedAgain() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.syncing("a")

		assertEquals(NoticeStatus.Connected, notices.connected("a", "A")?.status)
	}

	@Test
	fun anUpdateForAWatchThatIsNotConnectedChangesNothing() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")

		assertNull(notices.connected("a", "A2"))
		assertNull(notices.syncing("a"))
		assertNull(notices.connected("unknown", "U"))
		assertEquals("A", notices["a"]?.name)
		assertNull(notices["unknown"])
	}

	@Test
	fun endingReportsWhetherTheWatchWasConnected() {
		val notices = ConnectionNotices()
		notices.started("a", "A")

		assertTrue(notices.ended("a"))
		// ended again, e.g. after the failure that ended it
		assertFalse(notices.ended("a"))
		assertFalse(notices.ended("unknown"))
	}

	@Test
	fun anEndedWatchKeepsItsNotificationUntilItIsDropped() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", "B")
		notices.ended("a")

		assertFalse(notices.isConnected("a"))
		assertTrue(notices.isConnected("b"))
		assertTrue(notices.hasConnected())
		assertEquals(listOf("a"), notices.dropEnded().map { it.watchId })
		assertEquals(listOf("b"), notices.all.map { it.watchId })
		assertTrue(notices.dropEnded().isEmpty())
	}

	@Test
	fun noConnectedWatchIsLeftOnceTheLastEnds() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", "B")
		notices.ended("a")
		assertTrue(notices.hasConnected())
		notices.ended("b")

		assertFalse(notices.hasConnected())
	}

	@Test
	fun savingLocationKeepsTheNotificationOfTheWatchThatLetGo() {
		val notices = ConnectionNotices()
		val started = notices.started("a", "A")
		notices.ended("a")

		val saving = notices.savingLocation("a")

		assertEquals(started.notificationId, saving.notificationId)
		assertEquals(NoticeStatus.SavingLocation, saving.status)
		assertFalse(saving.connected)
		assertEquals(listOf("a"), notices.dropEnded().map { it.watchId })
	}

	@Test
	fun savingLocationForAWatchWithNoNotificationGivesItItsOwn() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A")

		val saving = notices.savingLocation("b")

		assertNotEquals(a.notificationId, saving.notificationId)
		assertEquals(NoticeStatus.SavingLocation, notices["b"]?.status)
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
	}

	@Test
	fun noNotificationsHaveNoForegroundOne() {
		assertNull(ConnectionNotices().foreground(null))
	}

	@Test
	fun theForegroundNotificationStaysWithItsWatchWhenAnotherConnects() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		val foreground = notices.foreground(null)?.watchId
		notices.started("b", "B")

		assertEquals("a", foreground)
		assertEquals("a", notices.foreground("a")?.watchId)
		// also while it is the second one that is current
		assertEquals("b", notices.foreground("b")?.watchId)
	}

	@Test
	fun theForegroundNotificationMovesToAConnectedWatchWhenItsEnds() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", "B")
		notices.started("c", "C")
		notices.ended("a")

		assertEquals("b", notices.foreground("a")?.watchId)
		notices.dropEnded()
		assertEquals("b", notices.foreground("a")?.watchId)
		assertEquals("c", notices.foreground("c")?.watchId)
	}

	@Test
	fun theForegroundNotificationStaysWithAnEndedWatchWhileNoneIsConnected() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")

		assertEquals("a", notices.foreground("a")?.watchId)
		assertEquals("a", notices.foreground(null)?.watchId)
	}

	@Test
	fun aConnectedWatchTakesTheForegroundFromOneThatEndedButStillShowsSavingLocation() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")
		notices.savingLocation("a")
		notices.started("b", "B")

		assertEquals("b", notices.foreground("a")?.watchId)
		assertEquals(NoticeStatus.SavingLocation, notices["a"]?.status)
	}

	@Test
	fun startingAWatchAgainReplacesWhatItShowed() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.syncing("a")
		notices.started("a", "A2")

		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
		assertEquals("A2", notices["a"]?.name)
		assertEquals(1, notices.all.size)
	}

	@Test
	fun aDiscardedWatchLeavesNothingBehindAndTheOthersStay() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", "B")
		notices.ended("b")

		notices.discard("a")

		assertNull(notices["a"])
		assertEquals(listOf("b"), notices.all.map { it.watchId })
		// unlike an ended one, it isn't left for dropEnded
		assertEquals(listOf("b"), notices.dropEnded().map { it.watchId })
		assertNull(notices.foreground("a"))
		notices.discard("unknown")
	}

	@Test
	fun aWatchConnectedAgainKeepsItsStatusWhenALateSavingLocationComes() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")
		notices.started("a", "A")

		val saving = notices.savingLocation("a")

		assertEquals(NoticeStatus.Connected, saving.status)
		assertTrue(saving.connected)
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
	}

	@Test
	fun aRestoredNoticeIsAsItWasBeforeTheStartThatFailed() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")
		notices.savingLocation("a")
		val before = notices["a"]!!

		notices.started("a", "A")
		notices.restore(before)

		assertEquals(before, notices["a"])
		assertFalse(notices.isConnected("a"))
		assertEquals(1, notices.all.size)
	}
}

class ConnectionNoticesReleaseTest {
	private fun release(
		notices: ConnectionNotices,
		sessionRunning: Boolean = false,
		ringing: Boolean = false,
		foregroundNotificationId: Int? = null,
	) = notices.releaseEnded(sessionRunning, ringing, foregroundNotificationId)

	@Test
	fun aRunningSessionKeepsEveryEndedNotification() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.ended("a")

		val release = release(notices, sessionRunning = true)

		assertEquals(listOf("a"), notices.all.map { it.watchId })
		assertTrue(release.cancel.isEmpty())
		// nothing is connected to move the foreground to
		assertFalse(release.refresh)
	}

	@Test
	fun aRunningSessionStillMovesTheForegroundToAConnectedWatch() {
		val notices = ConnectionNotices()
		notices.started("a", "A")
		notices.started("b", "B")
		notices.ended("a")

		val release = release(notices, sessionRunning = true)

		assertTrue(release.refresh)
		assertTrue(release.cancel.isEmpty())
		assertEquals(listOf("a", "b"), notices.all.map { it.watchId })
	}

	@Test
	fun withNoSessionTheEndedNotificationsAreDroppedAndTheForegroundRefreshed() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A")
		notices.started("b", "B")
		notices.ended("a")

		val release = release(notices, foregroundNotificationId = a.notificationId)

		// the service is foreground with a's still, the refresh moves it to b's and a's goes. Their order is the
		// service's, it posts and cancels in the order of the result
		assertTrue(release.refresh)
		assertEquals(listOf(a.notificationId), release.cancel.map { it.notificationId })
		assertEquals(listOf("b"), notices.all.map { it.watchId })
	}

	@Test
	fun theForegroundNotificationIsNotCancelledWhenNothingIsLeftToShow() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A")
		val b = notices.started("b", "B")
		notices.ended("a")
		notices.ended("b")

		val release = release(notices, foregroundNotificationId = a.notificationId)

		assertFalse(release.refresh)
		assertEquals(listOf(b.notificationId), release.cancel.map { it.notificationId })
		assertTrue(notices.all.isEmpty())
	}

	@Test
	fun ringingRefreshesEvenWhenNoNoticeIsLeft() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A")
		notices.ended("a")

		val release = release(notices, ringing = true, foregroundNotificationId = a.notificationId)

		// find phone's takes the service's place, so every dropped one goes
		assertTrue(release.refresh)
		assertEquals(listOf(a.notificationId), release.cancel.map { it.notificationId })
	}

	@Test
	fun aSessionThatReplacedTheOneThatEndedKeepsTheNotificationsUntilItEnds() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A")
		notices.ended("a")
		notices.savingLocation("a")

		// asked after the first session ended, with the second one running
		assertTrue(release(notices, sessionRunning = true).cancel.isEmpty())
		assertEquals(NoticeStatus.SavingLocation, notices["a"]?.status)

		val last = release(notices, foregroundNotificationId = null)
		assertEquals(listOf(a.watchId), last.cancel.map { it.watchId })
		assertTrue(notices.all.isEmpty())
	}
}
