package xyz.d1n0.kasio

import co.touchlab.kermit.Severity
import kotlin.test.Test
import kotlin.test.assertEquals

class KasioLogTest {
	@Test
	fun `the minimum severity of the library logger can be changed in place`() {
		val config = KasioLog.logger.mutableConfig
		val severity = config.minSeverity
		try {
			config.minSeverity = Severity.Warn
			assertEquals(Severity.Warn, KasioLog.logger.config.minSeverity)
		} finally {
			config.minSeverity = severity
		}
	}
}
