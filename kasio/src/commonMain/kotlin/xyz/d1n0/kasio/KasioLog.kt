package xyz.d1n0.kasio

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import co.touchlab.kermit.mutableLoggerConfigInit
import co.touchlab.kermit.platformLogWriter

/**
 * The library's logger, tagged `kasio`. By default it writes to the platform log at every
 * severity.
 *
 * To change where the lines go, assign a new [logger], or change the writers and the minimum
 * severity of the current one. Lines logged before the change are not repeated.
 */
object KasioLog {
	var logger: Logger = Logger(
		config = mutableLoggerConfigInit(platformLogWriter(), minSeverity = Severity.Verbose),
		tag = "kasio",
	)

	fun v(message: () -> String) = logger.v(message = message)
	fun d(message: () -> String) = logger.d(message = message)
	fun i(message: () -> String) = logger.i(message = message)
	fun w(message: () -> String) = logger.w(message = message)
	fun w(throwable: Throwable, message: () -> String) = logger.w(throwable, message = message)
	fun e(message: () -> String) = logger.e(message = message)
	fun e(throwable: Throwable, message: () -> String) = logger.e(throwable, message = message)
}
