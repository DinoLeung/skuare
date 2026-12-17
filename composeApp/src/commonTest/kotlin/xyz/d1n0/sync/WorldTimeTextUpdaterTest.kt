package xyz.d1n0.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class WorldTimeTextUpdaterTest {
	private val settle = WorldTimeTextUpdater.SETTLE_TIME + 1.milliseconds

	@BeforeTest
	fun startLog() {
		startKoin { modules(module { single { Log } }) }
	}

	@AfterTest
	fun stopLog() = stopKoin()

	@Test
	fun typingWritesOnce() = runTest {
		var writes = 0
		val updater = WorldTimeTextUpdater(write = { writes++ }, scope = backgroundScope)

		repeat(5) {
			updater.changed()
			advanceTimeBy(300.milliseconds)
		}
		assertEquals(0, writes)
		advanceTimeBy(settle)

		assertEquals(1, writes)
	}

	@Test
	fun aChangeWhileWritingIsWrittenAfterItWithoutCuttingItShort() = runTest {
		val gate = CompletableDeferred<Unit>()
		val events = mutableListOf<String>()
		val updater = WorldTimeTextUpdater(
			write = {
				events += "start"
				gate.await()
				events += "end"
			},
			scope = backgroundScope,
		)

		updater.changed()
		advanceTimeBy(settle)
		updater.changed()
		advanceTimeBy(settle)
		assertEquals(listOf("start"), events)
		gate.complete(Unit)
		runCurrent()

		assertEquals(listOf("start", "end", "start", "end"), events)
	}

	@Test
	fun aFailedWriteDoesntStopTheNext() = runTest {
		var writes = 0
		val updater = WorldTimeTextUpdater(write = { if (writes++ == 0) error("gone") }, scope = backgroundScope)

		repeat(2) {
			updater.changed()
			advanceTimeBy(settle)
		}

		assertEquals(2, writes)
	}
}
