package xyz.d1n0.lib.model

import xyz.d1n0.lib.constant.WorldTimezoneData

data class WorldClock(
	override val timeZone: WorldTimezone,
	override val dstSettings: DstSettings,
	override val nameOverride: ClockNameOverride? = null,
) : Clock() {
	companion object {
		/**
		 * @param timeZoneId Identifier of a time zone in [WorldTimezoneData].
		 * @param dstSettings The DST settings of the clock.
		 * @throws IllegalArgumentException if [timeZoneId] is not in [WorldTimezoneData].
		 */
		fun fromTimeZoneId(timeZoneId: Short, dstSettings: DstSettings): WorldClock {
			val timeZone = requireNotNull(WorldTimezoneData[timeZoneId.toInt()]) { "Time Zone ID $timeZoneId not found" }
			return WorldClock(timeZone, dstSettings)
		}

		/**
		 * The world clock read for a clock whose time zone ID is in neither table, e.g. a corrupted
		 * reply from the watch: UTC, with DST set to auto, see [DstSettings.autoFor].
		 */
		fun fallback(dstSettings: DstSettings): WorldClock {
			val timeZone = WorldTimezoneData.values.first { it.timeZone == UTC }
			return WorldClock(timeZone, dstSettings.autoFor(timeZone))
		}

		private const val UTC = "Etc/UTC"
	}
}
