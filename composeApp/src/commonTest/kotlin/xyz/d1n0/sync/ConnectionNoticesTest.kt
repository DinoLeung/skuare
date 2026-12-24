package xyz.d1n0.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// one connection per watch id, compared by identity like the real ones: a class has its own
// tokens, every test gets a new instance of it
private class Tokens {
	private val tokens = mutableMapOf<String, Any>()

	operator fun invoke(watchId: String): Any = tokens.getOrPut(watchId) { Any() }
}

class ConnectionNoticesTest {
	private val token = Tokens()

	@Test
	fun everyWatchGetsItsOwnNotificationIdAndKeepsIt() {
		val notices = ConnectionNotices(firstNotificationId = 2)
		val a = notices.started("a", "A", token("a"))
		val b = notices.started("b", "B", token("b"))

		assertEquals(2, a.notificationId)
		assertEquals(3, b.notificationId)
		notices.ended("a", token("a"))
		notices.dropEnded()
		assertEquals(2, notices.started("a", "A", token("a")).notificationId)
		assertEquals(listOf("b", "a"), notices.all.map { it.watchId })
	}

	@Test
	fun eachWatchKeepsItsOwnNameAndStatus() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.started("b", null, token("b"))

		notices.syncing("a", token("a"))
		notices.connected("b", "B", token("b"))

		assertEquals(NoticeStatus.Syncing, notices["a"]?.status)
		assertEquals("A", notices["a"]?.name)
		assertEquals(NoticeStatus.Connected, notices["b"]?.status)
		assertEquals("B", notices["b"]?.name)
	}

	@Test
	fun connectedAfterSyncingShowsConnectedAgain() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.syncing("a", token("a"))

		assertEquals(NoticeStatus.Connected, notices.connected("a", "A", token("a"))?.status)
	}

	@Test
	fun anUpdateForAWatchThatIsNotConnectedChangesNothing() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))

		assertNull(notices.connected("a", "A2", token("a")))
		assertNull(notices.syncing("a", token("a")))
		assertNull(notices.connected("unknown", "U", token("unknown")))
		assertEquals("A", notices["a"]?.name)
		assertNull(notices["unknown"])
	}

	@Test
	fun endingReportsWhetherTheWatchWasConnected() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))

		assertTrue(notices.ended("a", token("a")))
		// ended again, e.g. after the failure that ended it
		assertFalse(notices.ended("a", token("a")))
		assertFalse(notices.ended("unknown", token("unknown")))
	}

	@Test
	fun anEndedWatchKeepsItsNotificationUntilItIsDropped() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))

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
		notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))
		assertTrue(notices.hasConnected())
		notices.ended("b", token("b"))

		assertFalse(notices.hasConnected())
	}

	@Test
	fun aLateEndOfAnEarlierConnectionLeavesTheNoticeOfTheReplacingOne() {
		val notices = ConnectionNotices()
		val old = Any()
		val replacement = Any()
		notices.started("a", "A", old)
		notices.started("a", "A", replacement)

		// the old connection's disconnect shows up after the replacement published its notice
		assertFalse(notices.ended("a", old))

		assertTrue(notices.isConnected("a"))
		assertEquals(emptyList(), notices.dropEnded())
		// later updates still find the notice
		assertEquals(NoticeStatus.Syncing, notices.syncing("a", replacement)?.status)
		assertEquals(NoticeStatus.Connected, notices.connected("a", "A2", replacement)?.status)

		assertTrue(notices.ended("a", replacement))
		assertFalse(notices.isConnected("a"))
	}

	@Test
	fun aLateUpdateOfAnEarlierConnectionLeavesTheNoticeOfTheReplacingOne() {
		val notices = ConnectionNotices()
		val old = Any()
		val replacement = Any()
		notices.started("a", "A", old)
		notices.started("a", "A", replacement)

		// the old session's name and time sync callbacks come after the replacement published its notice
		assertNull(notices.syncing("a", old))
		assertNull(notices.connected("a", "stale", old))

		assertEquals("A", notices["a"]?.name)
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
		assertEquals(NoticeStatus.Syncing, notices.syncing("a", replacement)?.status)
	}

	@Test
	fun anEndOfAnotherWatchesConnectionChangesNothing() {
		val notices = ConnectionNotices()
		val a = Any()
		notices.started("a", "A", a)
		notices.started("b", "B", Any())

		assertFalse(notices.ended("b", a))

		assertTrue(notices.isConnected("a"))
		assertTrue(notices.isConnected("b"))
	}

	@Test
	fun anEndNoConnectionOwnsLeavesAWatchThatOnlyShowsSavingLocation() {
		val notices = ConnectionNotices()
		val saving = notices.savingLocation("a", token("a"))

		assertFalse(notices.ended("a", Any()))

		assertEquals(saving, notices["a"])
	}

	@Test
	fun savingLocationKeepsTheNotificationOfTheWatchThatLetGo() {
		val notices = ConnectionNotices()
		val started = notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))

		val saving = notices.savingLocation("a", token("a"))!!

		assertEquals(started.notificationId, saving.notificationId)
		assertEquals(NoticeStatus.SavingLocation, saving.status)
		assertFalse(saving.connected)
		assertEquals(listOf("a"), notices.dropEnded().map { it.watchId })
	}

	@Test
	fun savingLocationBeforeTheEndIsReportedEndsTheNoticeAndTheLateEndChangesNothing() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))

		// the session let the watch go, the registry hasn't reported it yet
		val saving = notices.savingLocation("a", token("a"))!!

		assertEquals(NoticeStatus.SavingLocation, saving.status)
		assertFalse(saving.connected)
		assertFalse(notices.ended("a", token("a")))
		assertEquals(NoticeStatus.SavingLocation, notices["a"]?.status)
	}

	@Test
	fun savingLocationForAWatchWithNoNotificationGivesItItsOwn() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A", token("a"))

		val saving = notices.savingLocation("b", token("b"))!!

		assertNotEquals(a.notificationId, saving.notificationId)
		assertEquals(NoticeStatus.SavingLocation, notices["b"]?.status)
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
	}

	@Test
	fun savingLocationOfASessionThatNeverConnectedChangesOnlyANoticeThatEnded() {
		val notices = ConnectionNotices()
		assertNull(notices.savingLocation("a", connection = null))

		notices.started("a", "A", token("a"))
		assertNull(notices.savingLocation("a", connection = null))
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)

		// the attempt failed
		notices.ended("a", token("a"))
		assertEquals(NoticeStatus.SavingLocation, notices.savingLocation("a", connection = null)?.status)
	}

	@Test
	fun noNotificationsHaveNoForegroundOne() {
		assertNull(ConnectionNotices().foreground(null))
	}

	@Test
	fun theForegroundNotificationStaysWithItsWatchWhenAnotherConnects() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		val foreground = notices.foreground(null)?.watchId
		notices.started("b", "B", token("b"))

		assertEquals("a", foreground)
		assertEquals("a", notices.foreground("a")?.watchId)
		// also while it is the second one that is current
		assertEquals("b", notices.foreground("b")?.watchId)
	}

	@Test
	fun theForegroundNotificationMovesToAConnectedWatchWhenItsEnds() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.started("c", "C", token("c"))
		notices.ended("a", token("a"))

		assertEquals("b", notices.foreground("a")?.watchId)
		notices.dropEnded()
		assertEquals("b", notices.foreground("a")?.watchId)
		assertEquals("c", notices.foreground("c")?.watchId)
	}

	@Test
	fun theForegroundNotificationStaysWithAnEndedWatchWhileNoneIsConnected() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))

		assertEquals("a", notices.foreground("a")?.watchId)
		assertEquals("a", notices.foreground(null)?.watchId)
	}

	@Test
	fun aConnectedWatchTakesTheForegroundFromOneThatEndedButStillShowsSavingLocation() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))
		notices.savingLocation("a", token("a"))
		notices.started("b", "B", token("b"))

		assertEquals("b", notices.foreground("a")?.watchId)
		assertEquals(NoticeStatus.SavingLocation, notices["a"]?.status)
	}

	@Test
	fun startingAWatchAgainReplacesWhatItShowed() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.syncing("a", token("a"))
		notices.started("a", "A2", token("a"))

		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
		assertEquals("A2", notices["a"]?.name)
		assertEquals(1, notices.all.size)
	}

	@Test
	fun aDiscardedWatchLeavesNothingBehindAndTheOthersStay() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("b", token("b"))

		notices.discard("a")

		assertNull(notices["a"])
		assertEquals(listOf("b"), notices.all.map { it.watchId })
		// unlike an ended one, it isn't left for dropEnded
		assertEquals(listOf("b"), notices.dropEnded().map { it.watchId })
		assertNull(notices.foreground("a"))
		notices.discard("unknown")
	}

	@Test
	fun aLateSavingLocationLeavesTheNoticeOfAConnectionThatStartedAndEndedSince() {
		val notices = ConnectionNotices()
		val old = Any()
		val newer = Any()
		notices.started("a", "A", old)
		notices.ended("a", old)
		notices.started("a", "A", newer)
		notices.syncing("a", newer)
		notices.ended("a", newer)
		val before = notices["a"]

		assertNull(notices.savingLocation("a", old))

		assertEquals(before, notices["a"])
		assertEquals(NoticeStatus.Syncing, notices["a"]?.status)
	}

	@Test
	fun savingLocationOfASessionWithNoNoticeBelongsToItsConnection() {
		val notices = ConnectionNotices()
		val session = Any()

		val saving = notices.savingLocation("a", session)

		assertEquals(NoticeStatus.SavingLocation, saving?.status)
		assertFalse(saving!!.connected)
		// another connection's end doesn't match it, and it is not connected for the session's own to end
		assertFalse(notices.ended("a", Any()))
		assertFalse(notices.ended("a", session))
		assertEquals(listOf("a"), notices.dropEnded().map { it.watchId })
	}

	@Test
	fun aWatchConnectedAgainKeepsItsStatusWhenALateSavingLocationComes() {
		val notices = ConnectionNotices()
		val old = Any()
		notices.started("a", "A", old)
		notices.ended("a", old)
		notices.started("a", "A", Any())

		// the session of the old connection asks, the new one owns the notice now
		assertNull(notices.savingLocation("a", old))

		assertTrue(notices.isConnected("a"))
		assertEquals(NoticeStatus.Connected, notices["a"]?.status)
	}

	@Test
	fun aRestoredNoticeOfAConnectionThatWasLetGoCanStillBeEnded() {
		val notices = ConnectionNotices()
		val letGo = Any()
		notices.started("a", "A", letGo)
		val before = notices["a"]!!
		// a connect replaced it, and its start failed before the replacement posted anything
		notices.started("a", "A", Any())
		notices.restore(before)

		assertTrue(notices.ended("a", letGo))

		assertFalse(notices.isConnected("a"))
		assertEquals(listOf("a"), notices.dropEnded().map { it.watchId })
	}

	@Test
	fun aFailedStartWithNoNoticeBeforeRemovesIt() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))

		assertFalse(notices.failedStart("a", null))

		assertNull(notices["a"])
	}

	@Test
	fun aFailedStartRestoresAnEndedNoticeAndEndsNothing() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))
		val before = notices["a"]!!
		notices.started("a", "A", Any())

		assertFalse(notices.failedStart("a", before))

		assertEquals(before, notices["a"])
	}

	@Test
	fun aFailedStartEndsTheRestoredNoticeOfAConnectionThatWasLetGo() {
		val notices = ConnectionNotices()
		val letGo = Any()
		notices.started("a", "A", letGo)
		val before = notices["a"]!!
		notices.started("a", "A", Any())

		assertTrue(notices.failedStart("a", before))

		assertFalse(notices.isConnected("a"))
		// a second end of it changes nothing
		assertFalse(notices.ended("a", letGo))
	}

	@Test
	fun aRestoredNoticeIsAsItWasBeforeTheStartThatFailed() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))
		notices.savingLocation("a", token("a"))
		val before = notices["a"]!!

		notices.started("a", "A", token("a"))
		notices.restore(before)

		assertEquals(before, notices["a"])
		assertFalse(notices.isConnected("a"))
		assertEquals(1, notices.all.size)
	}
}

class ConnectionNoticesReleaseTest {
	private val token = Tokens()

	private fun release(
		notices: ConnectionNotices,
		sessionRunning: Boolean = false,
		ringing: Boolean = false,
		foregroundNotificationId: Int? = null,
	) = notices.releaseEnded(sessionRunning, ringing, foregroundNotificationId)

	@Test
	fun aRunningSessionKeepsEveryEndedNotification() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))

		val release = release(notices, sessionRunning = true)

		assertEquals(listOf("a"), notices.all.map { it.watchId })
		assertTrue(release.cancel.isEmpty())
		// nothing is connected to move the foreground to
		assertFalse(release.refresh)
	}

	@Test
	fun aRunningSessionStillMovesTheForegroundToAConnectedWatch() {
		val notices = ConnectionNotices()
		notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))

		val release = release(notices, sessionRunning = true, foregroundNotificationId = 2)

		assertTrue(release.refresh)
		assertTrue(release.cancel.isEmpty())
		assertEquals(listOf("a", "b"), notices.all.map { it.watchId })
	}

	@Test
	fun withNoSessionTheEndedNotificationsAreDroppedAndTheForegroundRefreshed() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))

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
		val a = notices.started("a", "A", token("a"))
		val b = notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))
		notices.ended("b", token("b"))

		val release = release(notices, foregroundNotificationId = a.notificationId)

		assertFalse(release.refresh)
		assertEquals(listOf(b.notificationId), release.cancel.map { it.notificationId })
		assertTrue(notices.all.isEmpty())
	}

	@Test
	fun aServiceThatIsNotForegroundIsNeverRefreshed() {
		// created by a start from the background, showing notifications would make it foreground
		val notices = ConnectionNotices()
		val a = notices.started("a", "A", token("a"))
		notices.started("b", "B", token("b"))
		notices.ended("a", token("a"))

		val running = release(notices, sessionRunning = true, foregroundNotificationId = null)
		assertFalse(running.refresh)
		assertTrue(running.cancel.isEmpty())

		val idle = release(notices, ringing = true, foregroundNotificationId = null)
		assertFalse(idle.refresh)
		// the ended one goes, b's stays for the next foreground start
		assertEquals(listOf(a.notificationId), idle.cancel.map { it.notificationId })
		assertEquals(listOf("b"), notices.all.map { it.watchId })
	}

	@Test
	fun ringingRefreshesEvenWhenNoNoticeIsLeft() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))

		val release = release(notices, ringing = true, foregroundNotificationId = a.notificationId)

		// find phone's takes the service's place, so every dropped one goes
		assertTrue(release.refresh)
		assertEquals(listOf(a.notificationId), release.cancel.map { it.notificationId })
	}

	@Test
	fun aSessionThatReplacedTheOneThatEndedKeepsTheNotificationsUntilItEnds() {
		val notices = ConnectionNotices()
		val a = notices.started("a", "A", token("a"))
		notices.ended("a", token("a"))
		notices.savingLocation("a", token("a"))

		// asked after the first session ended, with the second one running
		assertTrue(release(notices, sessionRunning = true).cancel.isEmpty())
		assertEquals(NoticeStatus.SavingLocation, notices["a"]?.status)

		val last = release(notices, foregroundNotificationId = null)
		assertEquals(listOf(a.watchId), last.cancel.map { it.watchId })
		assertTrue(notices.all.isEmpty())
	}
}
