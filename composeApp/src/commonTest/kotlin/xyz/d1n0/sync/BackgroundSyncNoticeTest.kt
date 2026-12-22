package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch
import kotlin.test.Test
import kotlin.test.assertEquals

class BackgroundSyncNoticeTest {
	private fun notice(
		hasNotice: Boolean = false,
		sessionRunning: Boolean = false,
		connectedIds: Set<String> = emptySet(),
		connecting: Set<String> = emptySet(),
	) = backgroundSyncNotice(
		hasNotice = hasNotice,
		sessionRunning = sessionRunning,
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
		assertEquals(BackgroundSyncNotice.KeepCurrent, notice(hasNotice = true, sessionRunning = true, connectedIds = setOf("a")))
	}

	@Test
	fun aSessionRunningOrAWatchConnectedOrConnectingWithoutANotificationShowsNoName() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(sessionRunning = true))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connecting = setOf("a")))
	}

	@Test
	fun onlyTheDemoWatchConnectedShowsNoNameAsItHoldsTheIncomingWatchOffToo() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf(Watch.DEMO_ID)))
	}
}
