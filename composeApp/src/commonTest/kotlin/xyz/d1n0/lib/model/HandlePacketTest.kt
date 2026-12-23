package xyz.d1n0.lib.model

import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

class HandlePacketTest {
	@BeforeTest
	fun startLog() {
		startKoin { modules(module { single { Log } }) }
	}

	@AfterTest
	fun stopLog() {
		stopKoin()
	}

	@Test
	fun ignoresAnEmptyPacket() = runTest {
		// a throw here would end the job that reads the watch's replies, see Watch.ioDataObserverJob
		Watch.demo().handlePacket(byteArrayOf())
	}
}
