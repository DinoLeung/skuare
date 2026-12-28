package xyz.d1n0.kasio.connection

import com.juul.kable.NotConnectedException
import kotlinx.io.IOException

/**
 * The watch is not connected, so a request or a write could not be sent, e.g. the connection was
 * lost.
 */
class WatchNotConnectedException(message: String? = null, cause: Throwable? = null) :
	IOException(message, cause)

/**
 * Runs [block] and throws a [WatchNotConnectedException] in place of Kable's
 * [NotConnectedException], so Kable's exceptions stay out of the library's API.
 */
internal inline fun <T> translateNotConnected(block: () -> T): T = try {
	block()
} catch (e: NotConnectedException) {
	throw WatchNotConnectedException(e.message, e)
}
