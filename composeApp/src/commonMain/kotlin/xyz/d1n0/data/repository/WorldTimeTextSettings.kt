package xyz.d1n0.data.repository

import xyz.d1n0.data.database.AppSettings
import xyz.d1n0.data.database.WorldTimeSlot

data class WorldTimeTextSettings(
	val enabled: Boolean = false,
	val restorePending: Boolean = false,
	val slots: List<WorldTimeSlot> = SLOTS.map { WorldTimeSlot.default(it) },
) {
	companion object {
		val SLOTS = 1..2

		fun from(settings: AppSettings, changed: List<WorldTimeSlot>) = WorldTimeTextSettings(
			enabled = settings.worldTimeTextEnabled,
			restorePending = settings.worldTimeTextRestorePending,
			slots = SLOTS.map { slot -> changed.find { it.slot == slot } ?: WorldTimeSlot.default(slot) },
		)
	}
}
