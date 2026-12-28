package xyz.d1n0.kasio.connection

import co.touchlab.kermit.Severity
import com.juul.kable.logs.LogEngine
import com.juul.kable.logs.Logging
import xyz.d1n0.kasio.KasioLog

/**
 * Sends Kable's own log lines to [KasioLog.logger], so library users configure one logger. Kable's
 * tag is kept in the message.
 */
internal object KasioLogEngine : LogEngine {
	override fun verbose(throwable: Throwable?, tag: String, message: String) = log(Severity.Verbose, throwable, tag, message)
	override fun debug(throwable: Throwable?, tag: String, message: String) = log(Severity.Debug, throwable, tag, message)
	override fun info(throwable: Throwable?, tag: String, message: String) = log(Severity.Info, throwable, tag, message)
	override fun warn(throwable: Throwable?, tag: String, message: String) = log(Severity.Warn, throwable, tag, message)
	override fun error(throwable: Throwable?, tag: String, message: String) = log(Severity.Error, throwable, tag, message)
	override fun assert(throwable: Throwable?, tag: String, message: String) = log(Severity.Assert, throwable, tag, message)

	private fun log(severity: Severity, throwable: Throwable?, tag: String, message: String) {
		KasioLog.logger.log(severity, KasioLog.logger.tag, throwable, "$tag: $message")
	}
}

/** Kable's logging for everything kasio creates in Kable, see [KasioLogEngine]. */
internal fun Logging.useKasioLog(level: Logging.Level = Logging.Level.Warnings) {
	engine = KasioLogEngine
	this.level = level
}
