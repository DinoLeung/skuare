package xyz.d1n0.data.database

/** The app database's location table as it was left by an earlier version, holding [rows]. */
internal class FakeOldLocationTable(var rows: List<PressedLocation> = emptyList()) : OldLocationTable {
	var erasures = 0
	var failNextErase = false

	override suspend fun all(): List<PressedLocation> = rows

	override suspend fun erase() {
		if (failNextErase) {
			failNextErase = false
			error("disk full")
		}
		erasures++
		rows = emptyList()
	}
}
