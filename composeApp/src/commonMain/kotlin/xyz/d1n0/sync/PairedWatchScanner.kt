package xyz.d1n0.sync

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import xyz.d1n0.Log
import xyz.d1n0.data.database.PairedWatch
import kotlin.time.Duration.Companion.seconds

internal class PairedWatchScanner(
	private val busyIds: Flow<Set<String>>,
	private val pairedWatches: Flow<List<PairedWatch>>,
	private val advertisingAddresses: () -> Flow<String>,
	private val startSync: (address: String, advertisedName: String) -> Unit,
	private val returning: ReturningWatches = ReturningWatches(),
) {
	companion object {
		val RETRY_DELAY = 10.seconds
	}

	private val log = Log
	private var lastBusy = emptySet<String>()

	suspend fun run() {
		combine(busyIds, pairedWatches) { busy, paired ->
			busy to paired.associate { it.address.uppercase() to it.advertisedName }
		}.distinctUntilChanged().collectLatest { (busy, paired) ->
			(busy + lastBusy).forEach { returning.connected(it.uppercase()) }
			lastBusy = busy
			if (busy.isEmpty() && paired.isNotEmpty()) scan(paired)
		}
	}

	private suspend fun scan(paired: Map<String, String>) {
		while (true) {
			advertisingAddresses()
				.catch { log.w { "Looking for paired watches failed: ${it.message}" } }
				.collect { advertised ->
					val address = advertised.uppercase()
					val advertisedName = paired[address] ?: return@collect
					if (returning.advertised(address)) {
						log.d { "Watch is back: $address" }
						startSync(address, advertisedName)
					}
				}
			delay(RETRY_DELAY)
		}
	}
}
