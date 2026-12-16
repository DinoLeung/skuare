package xyz.d1n0.lib.helper

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

data class SunTimes(val sunrise: Instant, val sunset: Instant) {
	companion object {
		private const val ZENITH = 90.833

		fun of(date: LocalDate, offsetMinutes: Int, latitude: Double, longitude: Double): SunTimes? {
			val utcMidnight = date.atStartOfDayIn(TimeZone.UTC)
			val dayStart = utcMidnight - offsetMinutes.minutes
			var noon = utcMidnight + 12.hours - (longitude * 4).minutes
			while (noon < dayStart) noon += 1.days
			while (noon >= dayStart + 1.days) noon -= 1.days

			val sunrise = event(noon, latitude, sign = -1) ?: return null
			val sunset = event(noon, latitude, sign = 1) ?: return null
			return SunTimes(sunrise, sunset)
		}

		private fun event(noon: Instant, latitude: Double, sign: Int): Instant? {
			var time = noon
			repeat(3) {
				val sun = sunAt(time)
				val lat = latitude.toRadians()
				val cosHourAngle = cos(ZENITH.toRadians()) / (cos(lat) * cos(sun.declination)) -
					tan(lat) * tan(sun.declination)
				if (cosHourAngle !in -1.0..1.0) return null
				val hourAngle = acos(cosHourAngle) * 180 / PI
				time = noon + (sign * hourAngle * 4 - sun.equationOfTimeMinutes).minutes
			}
			return time
		}

		private class Sun(val declination: Double, val equationOfTimeMinutes: Double)

		private fun sunAt(time: Instant): Sun {
			val t = time.julianCenturies()
			val meanLongitude = (280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0).toRadians()
			val meanAnomaly = (357.52911 + t * (35999.05029 - 0.0001537 * t)).toRadians()
			val eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
			val center = sin(meanAnomaly) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
				sin(2 * meanAnomaly) * (0.019993 - 0.000101 * t) + sin(3 * meanAnomaly) * 0.000289
			val node = (125.04 - 1934.136 * t).toRadians()
			val longitude = meanLongitude + (center - 0.00569 - 0.00478 * sin(node)).toRadians()
			val obliquity = (23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60 +
				0.00256 * cos(node)).toRadians()
			val y = tan(obliquity / 2).let { it * it }
			val equationOfTime = y * sin(2 * meanLongitude) - 2 * eccentricity * sin(meanAnomaly) +
				4 * eccentricity * y * sin(meanAnomaly) * cos(2 * meanLongitude) -
				0.5 * y * y * sin(4 * meanLongitude) - 1.25 * eccentricity * eccentricity * sin(2 * meanAnomaly)
			return Sun(
				declination = asin(sin(obliquity) * sin(longitude)),
				equationOfTimeMinutes = equationOfTime * 180 / PI * 4,
			)
		}
	}
}

private val J2000 = Instant.parse("2000-01-01T12:00:00Z")

internal fun Instant.julianCenturies(): Double = (this - J2000) / 36525.days

internal fun Double.toRadians() = this * PI / 180
