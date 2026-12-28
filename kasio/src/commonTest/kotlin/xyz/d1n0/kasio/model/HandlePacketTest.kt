package xyz.d1n0.kasio.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class HandlePacketTest {
	@Test
	fun ignoresAnEmptyPacket() = runTest {
		// a throw here would end the job that reads the watch's replies, see Watch.ioDataObserverJob
		Watch.demo().handlePacket(byteArrayOf())
	}
}
