package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch
import kotlin.test.Test
import kotlin.test.assertEquals

class BackgroundSyncNoticeTest {
	private fun notice(
		hasNotice: Boolean = false,
		sessionIds: Set<String> = emptySet(),
		connectedIds: Set<String> = emptySet(),
		connecting: Set<String> = emptySet(),
	) = backgroundSyncNotice(
		hasNotice = hasNotice,
		sessionIds = sessionIds,
		connectedIds = connectedIds,
		connecting = connecting,
		incomingName = "B",
		incomingId = "b",
	)

	@Test
	fun aWatchComingInRangeWithNothingElseGoingOnShowsItsOwnName() {
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice())
	}

	@Test
	fun aWatchWithANotificationKeepsEveryNotificationAsItIs() {
		assertEquals(BackgroundSyncNotice.KeepCurrent, notice(hasNotice = true))
		// also while a session runs, a kept watch holds its session until it is released
		assertEquals(BackgroundSyncNotice.KeepCurrent, notice(hasNotice = true, sessionIds = setOf("a"), connectedIds = setOf("a")))
	}

	@Test
	fun aSessionRunningOrAWatchConnectedOrConnectingWithoutANotificationShowsNoName() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(sessionIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connecting = setOf("a")))
	}

	@Test
	fun aSessionOfAnotherWatchShowsNoNameButTheWatchsOwnSessionKeepsIt() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(sessionIds = setOf("a", "b")))
		// a second presence event for a watch whose session runs already
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(sessionIds = setOf("b")))
	}

	@Test
	fun onlyTheDemoWatchConnectedShowsNoNameAsItHoldsTheIncomingWatchOffToo() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf(Watch.DEMO_ID)))
	}
}
