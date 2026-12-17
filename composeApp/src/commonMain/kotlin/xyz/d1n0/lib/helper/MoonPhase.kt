package xyz.d1n0.lib.helper

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Instant

data class MoonPhase(val litPercent: Int, val isWaxing: Boolean) {
	companion object {
		fun at(time: Instant): MoonPhase {
			val t = time.julianCenturies()
			val elongation = 297.8501921 + 445267.1114034 * t
			val d = elongation.mod(360.0).toRadians()
			val sun = (357.5291092 + 35999.0502909 * t).mod(360.0).toRadians()
			val moon = (134.9633964 + 477198.8675055 * t).mod(360.0).toRadians()
			val age = (elongation + 6.289 * sin(moon) - 2.100 * sin(sun) + 1.274 * sin(2 * d - moon) +
				0.658 * sin(2 * d) + 0.214 * sin(2 * moon) + 0.110 * sin(d)).mod(360.0)
			return MoonPhase(
				litPercent = ((1 - cos(age.toRadians())) / 2 * 100).roundToInt(),
				isWaxing = age < 180,
			)
		}
	}
}
