package xyz.d1n0.lib.model

import xyz.d1n0.lib.constant.HomeTimezoneData

data class HomeClock(
	override val timeZone: HomeTimezone,
	override val dstSettings: DstSettings,
	override val nameOverride: ClockNameOverride? = null,
) : Clock() {
	companion object {
		/**
		 * @param timeZoneId Identifier of a time zone in [HomeTimezoneData].
		 * @param dstSettings The DST settings of the clock.
		 * @throws IllegalArgumentException if [timeZoneId] is not in [HomeTimezoneData].
		 */
		fun fromTimeZoneId(timeZoneId: Short, dstSettings: DstSettings): HomeClock {
			val timeZone = requireNotNull(HomeTimezoneData[timeZoneId.toInt()]) { "Time Zone ID $timeZoneId not found" }
			return HomeClock(timeZone, dstSettings)
		}

		/**
		 * The home clock read for a pinned clock whose time zone ID is in neither table, e.g. a
		 * corrupted reply from the watch: the first city in [ianaTimeZone], the phone's time zone,
		 * or UTC if no city has it. DST is set to auto, see [DstSettings.autoFor], so a time sync
		 * writes the phone's local time.
		 */
		fun fallback(dstSettings: DstSettings, ianaTimeZone: String): HomeClock {
			val timeZone = HomeTimezoneData.values.firstOrNull { it.timeZone == ianaTimeZone }
				?: HomeTimezoneData.values.first { it.timeZone == UTC }
			return HomeClock(timeZone, dstSettings.autoFor(timeZone))
		}

		private const val UTC = "Etc/UTC"
	}
}
