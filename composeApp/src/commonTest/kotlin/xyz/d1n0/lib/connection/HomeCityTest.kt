package xyz.d1n0.lib.connection

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import xyz.d1n0.Log
import xyz.d1n0.lib.model.ClocksSettings
import xyz.d1n0.lib.model.DstSettings
import xyz.d1n0.lib.model.HomeClock
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.Watch
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class HomeCityTest {
	@BeforeTest
	fun setUp() {
		startKoin { modules(module { single { Log } }) }
	}

	@AfterTest
	fun tearDown() = stopKoin()

	private fun clocks(homeId: Short) =
		ClocksSettings(pinnedClock = HomeClock.fromTimeZoneId(homeId, DstSettings(enable = false, auto = true)))

	@Test
	fun isKnownOnlyWhileTheConnectedWatchesAgree() = runTest {
		val first = Watch.demo()
		val second = Watch.demo()
		val watches = MutableStateFlow(emptyList<Watch>())
		var city: Timezone? = null
		backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { homeCityOf(watches).collect { city = it } }
		assertEquals(null, city)

		watches.value = listOf(first)
		assertEquals(null, city)
		first._clocks.value = clocks(30275)
		assertEquals("KOLKATA", city?.cityName)

		watches.value = listOf(first, second)
		assertEquals(null, city)
		second._clocks.value = clocks(30275)
		assertEquals("KOLKATA", city?.cityName)
		second._clocks.value = clocks(30000)
		assertEquals(null, city)

		watches.value = emptyList()
		assertEquals(null, city)
		first.close()
		second.close()
	}
}
