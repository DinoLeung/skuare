package xyz.d1n0

import co.touchlab.kermit.Logger
import co.touchlab.kermit.NoTagFormatter
import co.touchlab.kermit.Severity
import co.touchlab.kermit.mutableLoggerConfigInit
import co.touchlab.kermit.platformLogWriter

// Warnings and errors only, unless a debug build asks for more, see Log.logEverything. The quieter
// levels hold what a user wouldn't expect in a shared bug report: the packets, with reminder titles
// and the watch name in them, and the app info id the watch knows the app by.
private val logConfig = mutableLoggerConfigInit(
	platformLogWriter(NoTagFormatter),
	minSeverity = Severity.Warn,
)

object Log : Logger(
	config = logConfig,
	tag = "Skuare",
) {
	/** Logs every level, for debug builds. */
	fun logEverything() {
		logConfig.minSeverity = Severity.Verbose
	}
}
