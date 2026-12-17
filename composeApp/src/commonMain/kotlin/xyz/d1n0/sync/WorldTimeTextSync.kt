package xyz.d1n0.sync

import xyz.d1n0.Log
import xyz.d1n0.data.database.WorldTimeSlot
import xyz.d1n0.data.database.WorldTimeTextOption
import xyz.d1n0.data.repository.WorldTimeTextSettings
import xyz.d1n0.lib.helper.runSuspendCatching
import xyz.d1n0.lib.model.Clock
import xyz.d1n0.lib.model.ClockNameOverride
import xyz.d1n0.lib.model.Reminder
import xyz.d1n0.lib.model.WorldTimeText
import kotlin.time.Instant
import kotlin.time.Clock as KotlinClock

internal object WorldTimeTextSync {
	private val log = Log

	private val WorldTimeSlot.needsHomeClock: Boolean
		get() = when (option) {
			WorldTimeTextOption.SUN_TIMES -> sunTimesCity == null
			WorldTimeTextOption.DAY_COUNTER, WorldTimeTextOption.NEXT_REMINDER -> true
			else -> false
		}

	suspend fun displayNameOverrides(
		settings: WorldTimeTextSettings,
		watch: ConnectedWatch,
	): Map<Int, ClockNameOverride>? = displayNameOverrides(
		settings = settings,
		clockCount = watch.model.clockCount,
		readHomeClock = watch::homeClock,
		readReminders = watch::readReminders,
	)

	suspend fun displayNameOverrides(
		settings: WorldTimeTextSettings,
		clockCount: Int,
		readHomeClock: suspend () -> Clock,
		readReminders: suspend () -> List<Reminder>,
	): Map<Int, ClockNameOverride>? {
		val slots = settings.slots.filter {
			settings.enabled && it.option != WorldTimeTextOption.CITY_NAME && it.slot < clockCount
		}
		if (slots.isEmpty()) return if (settings.restorePending) emptyMap() else null

		val homeClock = if (slots.any { it.needsHomeClock }) read("home clock", readHomeClock) else null
		val reminders =
			if (slots.any { it.option == WorldTimeTextOption.NEXT_REMINDER }) read("reminders", readReminders)
			else null
		val now = KotlinClock.System.now()
		return buildMap {
			slots.forEach { slot ->
				val text = text(slot, homeClock, reminders, now)
				if (text == null) log.i { "No ${slot.option} text, world time slot ${slot.slot} keeps its city" }
				else put(slot.slot, text)
			}
		}
	}

	private suspend fun <T> read(what: String, read: suspend () -> T): T? =
		runSuspendCatching { read() }
			.onFailure { log.w { "Failed to read the $what for a world time text: ${it.message}" } }
			.getOrNull()

	private fun text(
		slot: WorldTimeSlot,
		homeClock: Clock?,
		reminders: List<Reminder>?,
		now: Instant,
	): ClockNameOverride? {
		val today = homeClock?.getCurrentDateTime(now = now)?.date
		return when (slot.option) {
			WorldTimeTextOption.CITY_NAME -> null
			WorldTimeTextOption.SUN_TIMES -> {
				val city = slot.sunTimesCity
				if (city != null) WorldTimeText.sunTimes(city, now) else homeClock?.let { WorldTimeText.sunTimes(it, now) }
			}

			WorldTimeTextOption.MOON_PHASE -> WorldTimeText.moonPhase(now)
			WorldTimeTextOption.DAY_COUNTER ->
				today?.let { WorldTimeText.dayCounter(slot.counterTitle, slot.counterDate, it) }

			WorldTimeTextOption.NEXT_REMINDER ->
				if (today != null && reminders != null) WorldTimeText.nextReminder(reminders, today) else null

			WorldTimeTextOption.CONTACT -> WorldTimeText.contact(slot.contactName, slot.contactNumber)
			WorldTimeTextOption.OWN_TEXT -> WorldTimeText.ownText(slot.ownText)
		}
	}
}
