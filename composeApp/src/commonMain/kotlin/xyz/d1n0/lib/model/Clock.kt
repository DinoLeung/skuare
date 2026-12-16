package xyz.d1n0.lib.model

import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toLocalDateTime
import xyz.d1n0.lib.constant.HomeTimezoneData
import xyz.d1n0.lib.constant.OpCode
import xyz.d1n0.lib.constant.WorldTimezoneData
import xyz.d1n0.lib.helper.toCasioByteArray
import xyz.d1n0.lib.helper.toByteArray
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.Clock as KotlinClock
import kotlinx.datetime.LocalDateTime as KotlinLocalDateTime

/**
 * A clock on the watch. The subclass says which lookup table the time zone comes from,
 * [HomeClock] for the home table and [WorldClock] for the world table, not which slot it is in.
 * The watch can swap them, so the pinned slot can hold a [WorldClock] and the other slots a [HomeClock].
 */
sealed class Clock {
	abstract val timeZone: Timezone
	abstract val dstSettings: DstSettings

	abstract val nameOverride: ClockNameOverride?

	val cityNameBytes: ByteArray
		get() = nameOverride?.name?.let(::encodeOverride) ?: timeZone.cityNameBytes

	val cityCodeBytes: ByteArray
		get() = nameOverride?.shortName?.let(::encodeOverride) ?: timeZone.cityCodeBytes

	private fun encodeOverride(text: String): ByteArray = text.toCasioByteArray().copyOf(Timezone.CITY_NAME_SIZE)

	companion object {
		/**
		 * Home time zone identifiers start at this value; world time zone identifiers are all below it.
		 */
		const val HOME_TIMEZONE_ID_START = 30000

		/**
		 * Creates a [HomeClock] or a [WorldClock] depending on which table [timeZoneId] belongs to.
		 *
		 * @throws IllegalArgumentException If the time zone ID exists in neither table.
		 */
		fun fromTimeZoneId(timeZoneId: Short, dstSettings: DstSettings): Clock =
			if (timeZoneId >= HOME_TIMEZONE_ID_START) HomeClock.fromTimeZoneId(timeZoneId, dstSettings)
			else WorldClock.fromTimeZoneId(timeZoneId, dstSettings)

		/**
		 * Like [fromTimeZoneId], null if the time zone ID exists in neither table, e.g. a corrupted
		 * reply from the watch.
		 */
		fun fromTimeZoneIdOrNull(timeZoneId: Short, dstSettings: DstSettings): Clock? =
			if (timeZoneId >= HOME_TIMEZONE_ID_START) {
				HomeTimezoneData[timeZoneId.toInt()]?.let { HomeClock(it, dstSettings) }
			} else {
				WorldTimezoneData[timeZoneId.toInt()]?.let { WorldClock(it, dstSettings) }
			}
	}

	/**
	 * This clock with [DstSettings.unknownBits] replaced, the time zone and the rest of the DST
	 * settings unchanged.
	 */
	fun withUnknownDstBits(unknownBits: Int): Clock {
		val dstSettings = dstSettings.copy(unknownBits = unknownBits)
		return when (this) {
			is HomeClock -> copy(dstSettings = dstSettings)
			is WorldClock -> copy(dstSettings = dstSettings)
		}
	}

	fun withNameOverride(override: ClockNameOverride): Clock = when (this) {
		is HomeClock -> copy(nameOverride = override)
		is WorldClock -> copy(nameOverride = override)
	}

	/**
	 * The UTC offset this clock shows at [instant], in whole minutes, see
	 * [Timezone.currentOffsetMinutes].
	 */
	fun currentOffsetMinutes(instant: Instant = KotlinClock.System.now()): Int =
		timeZone.currentOffsetMinutes(dstSettings, instant)

	/** [currentOffsetMinutes] as signed hours and minutes, e.g. `+9:30`. */
	fun offsetString(instant: Instant = KotlinClock.System.now()): String =
		timeZone.offsetString(dstSettings, instant)

	/**
	 * Returns the current local date and time at [currentOffsetMinutes], optionally adjusted by a
	 * delay.
	 *
	 * @param delay An optional duration to shift the current time forward (default is no delay).
	 * @param now The current instant.
	 * @return The adjusted local date and time.
	 */
	fun getCurrentDateTime(
		delay: Duration = 0.seconds,
		now: Instant = KotlinClock.System.now(),
	): KotlinLocalDateTime {
		val instant = now + delay
		val offset = UtcOffset(seconds = currentOffsetMinutes(instant) * 60)
		return instant.toLocalDateTime(FixedOffsetTimeZone(offset))
	}

	/**
	 * Creates a byte array representing the current date and time packet.
	 *
	 * The packet includes:
	 * - A command identifier byte
	 * - The current date and time (optionally delayed) as a byte array
	 * - A status byte
	 *
	 * @param delay An optional duration to shift the current time forward (default is no delay).
	 * @return A [ByteArray] formatted for transmission.
	 */
	fun getCurrentDateTimePacket(delay: Duration = 0.seconds) = byteArrayOf(
		OpCode.CURRENT_TIME.byte, *getCurrentDateTime(delay).toByteArray(), 0x01.toByte()
	)
}
