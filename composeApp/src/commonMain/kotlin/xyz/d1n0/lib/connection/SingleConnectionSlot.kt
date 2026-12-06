package xyz.d1n0.lib.connection

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Owns at most one connected resource and releases it when disconnection is observed.
 */
internal class SingleConnectionSlot<T>(
	private val scope: CoroutineScope,
	private val disconnect: suspend (T) -> Unit,
	private val awaitDisconnected: suspend (T) -> Unit,
	private val close: (T) -> Unit,
	private val onDisconnected: () -> Unit = {},
) {
	private val mutex = Mutex()
	private val _value = MutableStateFlow<T?>(null)

	val value: StateFlow<T?> = _value.asStateFlow()

	fun requireValue(): T = _value.value ?: error("No watch connected")

	suspend fun replace(connect: suspend () -> T): T = mutex.withLock {
		_value.value?.let { previous ->
			try {
				disconnect(previous)
			} catch (e: CancellationException) {
				// connect doesn't run, so nothing else reports the end of the previous value
				if (release(previous)) onDisconnected()
				throw e
			} catch (e: Throwable) {
				// A failed disconnect must not block the new connection.
			} finally {
				release(previous)
			}
		}
		connect().also(::hold)
	}

	suspend fun connectIfIdle(onBusy: () -> Unit, connect: suspend () -> T): T? = mutex.withLock {
		if (_value.value != null) {
			onBusy()
			null
		} else {
			connect().also(::hold)
		}
	}

	suspend fun disconnect() {
		_value.value?.let { disconnect(it) }
	}

	private fun hold(value: T) {
		_value.value = value
		scope.launch {
			awaitDisconnected(value)
			if (release(value)) onDisconnected()
		}
	}

	private fun release(value: T): Boolean = _value.compareAndSet(value, null).also { released ->
		if (released) close(value)
	}
}
