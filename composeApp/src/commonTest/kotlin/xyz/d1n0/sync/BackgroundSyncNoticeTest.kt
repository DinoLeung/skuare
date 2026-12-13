package xyz.d1n0.sync

import xyz.d1n0.lib.model.Watch
import kotlin.test.Test
import kotlin.test.assertEquals

class BackgroundSyncNoticeTest {
	private fun notice(
		sessionRunning: Boolean = false,
		ringing: Boolean = false,
		connectedIds: Set<String> = emptySet(),
		connecting: Set<String> = emptySet(),
	) = backgroundSyncNotice(
		sessionRunning = sessionRunning,
		ringing = ringing,
		connectedIds = connectedIds,
		connecting = connecting,
		incomingName = "B",
		lastName = "A",
	)

	@Test
	fun aWatchComingInRangeWithNothingElseGoingOnShowsItsOwnName() {
		assertEquals(BackgroundSyncNotice.Connected("B"), notice())
	}

	@Test
	fun aSessionRunningLeavesTheNotificationAsItIs() {
		assertEquals(BackgroundSyncNotice.KeepCurrent, notice(sessionRunning = true))
		// also with a watch connected, a kept watch holds its session until it is released
		assertEquals(BackgroundSyncNotice.KeepCurrent, notice(sessionRunning = true, connectedIds = setOf("a")))
	}

	@Test
	fun aSessionRunningWhileFindPhoneRingsKeepsTheNameForTheRingingNotification() {
		assertEquals(BackgroundSyncNotice.Connected("A"), notice(sessionRunning = true, ringing = true))
	}

	@Test
	fun aWatchConnectedOrConnectingKeepsItsName() {
		assertEquals(BackgroundSyncNotice.Connected("A"), notice(connectedIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected("A"), notice(connecting = setOf("a")))
	}

	@Test
	fun onlyTheDemoWatchConnectedShowsNoNameAsItHoldsTheIncomingWatchOffToo() {
		assertEquals(BackgroundSyncNotice.Connected(null), notice(connectedIds = setOf(Watch.DEMO_ID)))
	}

	@Test
	fun theDemoWatchDoesNotHideAnotherWatchConnectedWithIt() {
		assertEquals(BackgroundSyncNotice.Connected("A"), notice(connectedIds = setOf(Watch.DEMO_ID, "a")))
	}
}
