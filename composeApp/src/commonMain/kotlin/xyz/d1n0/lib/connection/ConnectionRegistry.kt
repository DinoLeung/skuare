package xyz.d1n0.lib.connection

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.lib.helper.runSuspendCatching

/**
 * Owns at most one connected resource per id and releases each one when its disconnection is
 * observed.
 *
 * Connecting is serialized per id: two connects for the same id run one after the other, connects
 * for different ids run at the same time.
 *
 * @param scope Where each held resource is awaited until it disconnects.
 * @param onDisconnected Called with the id of a resource that was released without another one
 *        taking its place, e.g. to end its notification.
 */
internal class ConnectionRegistry<K, T>(
	private val scope: CoroutineScope,
	private val disconnect: suspend (T) -> Unit,
	private val awaitDisconnected: suspend (T) -> Unit,
	private val close: (T) -> Unit,
	private val onDisconnected: (K) -> Unit = {},
) {
	// one lock per id, kept once created: there are as few ids as paired watches
	private val locks = MutableStateFlow<Map<K, Mutex>>(emptyMap())
	private val _values = MutableStateFlow<Map<K, T>>(emptyMap())

	/**
	 * The connected resources by id.
	 */
	val values: StateFlow<Map<K, T>> = _values.asStateFlow()

	/**
	 * Connects a resource for [id], disconnecting and closing the one held for [id] first, if any.
	 * Resources held for other ids are left alone.
	 */
	suspend fun connect(id: K, connect: suspend () -> T): T = lockFor(id).withLock {
		evictLocked(id)
		connect().also { hold(id, it) }
	}

	/**
	 * Disconnects and closes the resource held for [id], if any, without reporting it to
	 * `onDisconnected`: the caller reports its end, e.g. a connection taking its place does.
	 *
	 * A failed disconnect still releases it. A cancelled one releases it too, and then reports it,
	 * nothing takes its place.
	 */
	suspend fun evict(id: K) {
		lockFor(id).withLock { evictLocked(id) }
	}

	private suspend fun evictLocked(id: K) {
		val previous = _values.value[id] ?: return
		try {
			runSuspendCatching { disconnect(previous) }
		} catch (e: Throwable) {
			if (release(id, previous)) onDisconnected(id)
			throw e
		}
		release(id, previous)
	}

	/**
	 * Like [connect], but leaves a resource already held for [id] alone: [onPresent] is called and
	 * [connect] isn't.
	 *
	 * @return The connected resource, or null if one was already held for [id].
	 */
	suspend fun connectIfAbsent(id: K, onPresent: () -> Unit, connect: suspend () -> T): T? =
		lockFor(id).withLock {
			if (id in _values.value) {
				onPresent()
				null
			} else {
				connect().also { hold(id, it) }
			}
		}

	/**
	 * Disconnects the resource held for [id], if any. It is released once its disconnection is
	 * observed.
	 *
	 * @param expected Disconnects only this resource: nothing happens if another one is held for
	 *        [id] by now, e.g. one connected again after it dropped. Null for whichever is held.
	 */
	suspend fun disconnect(id: K, expected: T? = null) {
		_values.value[id]
			?.takeIf { expected == null || it === expected }
			?.let { disconnect(it) }
	}

	/**
	 * Releases [expected] if it is still held for [id] and reports it, without waiting for its
	 * disconnection to be observed, e.g. after a disconnect that never got there.
	 *
	 * @return true if [expected] was released here, false if it was already gone.
	 */
	fun releaseIfHeld(id: K, expected: T): Boolean =
		release(id, expected).also { if (it) onDisconnected(id) }

	private fun lockFor(id: K): Mutex =
		locks.updateAndGet { if (id in it) it else it + (id to Mutex()) }.getValue(id)

	private fun hold(id: K, value: T) {
		_values.update { it + (id to value) }
		scope.launch {
			awaitDisconnected(value)
			if (release(id, value)) onDisconnected(id)
		}
	}

	/**
	 * Drops [value] from [id] and closes it, unless another resource took its place.
	 *
	 * @return true if [value] was released here.
	 */
	private fun release(id: K, value: T): Boolean {
		while (true) {
			val current = _values.value
			if (current[id] !== value) return false
			if (_values.compareAndSet(current, current - id)) {
				close(value)
				return true
			}
		}
	}
}
