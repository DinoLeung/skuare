package xyz.d1n0.kasio.connection

import com.juul.kable.State
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The connection state of a watch, see [xyz.d1n0.kasio.model.Watch.state].
 */
sealed interface ConnectionState {
	/** Connecting, including the service discovery and the first observations. */
	data object Connecting : ConnectionState

	/** Connected and ready for requests and writes. */
	data object Connected : ConnectionState

	/** Disconnecting, requests and writes fail. */
	data object Disconnecting : ConnectionState

	/** Not connected: not connected yet, disconnected, or the connection was lost or failed. */
	data object Disconnected : ConnectionState
}

internal fun State.toConnectionState(): ConnectionState = when (this) {
	is State.Connecting -> ConnectionState.Connecting
	is State.Connected -> ConnectionState.Connected
	is State.Disconnecting -> ConnectionState.Disconnecting
	is State.Disconnected -> ConnectionState.Disconnected
}

/**
 * [source] with each value mapped by [transform], still a [StateFlow]. The value is always read
 * from [source], so it needs no scope of its own.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class MappedStateFlow<T, R>(
	private val source: StateFlow<T>,
	private val transform: (T) -> R,
) : StateFlow<R> {
	override val value: R get() = transform(source.value)

	override val replayCache: List<R> get() = listOf(value)

	override suspend fun collect(collector: FlowCollector<R>): Nothing {
		source.map(transform).distinctUntilChanged().collect(collector)
		error("A StateFlow never completes")
	}
}
