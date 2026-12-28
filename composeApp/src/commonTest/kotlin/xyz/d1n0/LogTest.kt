package xyz.d1n0

import co.touchlab.kermit.Severity
import kotlin.test.Test
import kotlin.test.assertEquals

class LogTest {
	// one test for both, the level is global
	@Test
	fun onlyWarningsAndErrorsAreLoggedUntilADebugBuildAsksForAll() {
		assertEquals(Severity.Warn, Log.config.minSeverity)

		Log.logEverything()

		assertEquals(Severity.Verbose, Log.config.minSeverity)
	}
}
