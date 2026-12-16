package xyz.d1n0.lib.model

/**
 * @property name Written as the city name, 1F at the clock's position.
 * @property shortName Written as the 3-letter code, 1F at position + 6, null to keep the city's.
 */
data class ClockNameOverride(val name: String, val shortName: String? = null)
