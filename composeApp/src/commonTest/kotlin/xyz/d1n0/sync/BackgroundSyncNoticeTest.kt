package xyz.d1n0.sync

import xyz.d1n0.kasio.model.Watch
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
	fun theIncomingWatchBeingConnectedOrConnectingShowsNoName() {
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf("b")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connecting = setOf("b")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), notice(connectedIds = setOf("a", "b")))
	}

	@Test
	fun otherWatchesConnectedConnectingOrInASessionDontHoldTheIncomingWatchOff() {
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(sessionIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(connectedIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(connecting = setOf("a")))
		// the demo watch has no notification of its own, and holds no other watch off either
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(connectedIds = setOf(Watch.DEMO_ID)))
		// a second presence event for a watch whose session runs already
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(sessionIds = setOf("a", "b")))
		assertEquals(BackgroundSyncNotice.Connected("B", "b"), notice(sessionIds = setOf("b")))
	}

	@Test
	fun anIncomingWatchWithoutAnIdShowsNoNameWhileAnythingIsGoingOn() {
		fun withoutId(sessionIds: Set<String> = emptySet(), connectedIds: Set<String> = emptySet()) =
			backgroundSyncNotice(false, sessionIds, connectedIds, emptySet(), incomingName = "B", incomingId = null)
		assertEquals(BackgroundSyncNotice.Connected("B", null), withoutId())
		assertEquals(BackgroundSyncNotice.Connected(null, null), withoutId(sessionIds = setOf("a")))
		assertEquals(BackgroundSyncNotice.Connected(null, null), withoutId(connectedIds = setOf(Watch.DEMO_ID)))
	}
}
