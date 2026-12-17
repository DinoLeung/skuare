package xyz.d1n0.sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal class ReturningWatches(
	private val quietTime: Duration = 2.seconds,
	private val timeSource: TimeSource = TimeSource.Monotonic,
) {
	private val lastSeen = mutableMapOf<String, TimeMark>()

	fun connected(id: String) {
		lastSeen[id] = timeSource.markNow()
	}

	fun advertised(id: String): Boolean {
		val last = lastSeen.put(id, timeSource.markNow())
		return last == null || last.elapsedNow() >= quietTime
	}
}
