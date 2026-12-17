package xyz.d1n0.lib.connection

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import xyz.d1n0.lib.model.Timezone
import xyz.d1n0.lib.model.Watch

fun WatchConnectionManager.homeCity(): Flow<Timezone?> =
	homeCityOf(watches.map { watches -> watches.values.filterNot { it.isDemo } })

@OptIn(ExperimentalCoroutinesApi::class)
internal fun homeCityOf(watches: Flow<Collection<Watch>>): Flow<Timezone?> =
	watches.flatMapLatest { connected ->
		if (connected.isEmpty()) {
			flowOf(null)
		} else {
			combine(connected.map { it.clocks }) { clocks ->
				clocks.map { it.pinnedClock?.timeZone }.distinct().singleOrNull()
			}
		}
	}.distinctUntilChanged()
