package xyz.d1n0.data.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.datetime.LocalDate
import xyz.d1n0.lib.constant.WorldTimezoneData
import xyz.d1n0.lib.model.WorldTimezone

@Entity(tableName = "world_time_slot")
data class WorldTimeSlot(
	@PrimaryKey val slot: Int,
	val option: WorldTimeTextOption,
	val counterTitle: String = "",
	val counterDate: LocalDate? = null,
	val contactName: String = "",
	val contactNumber: String = "",
	val ownText: String = "",
	val sunTimesCityId: Int? = null,
) {
	val sunTimesCity: WorldTimezone?
		get() = sunTimesCityId?.let { WorldTimezoneData[it] }

	companion object {
		fun default(slot: Int) =
			WorldTimeSlot(slot, if (slot == 1) WorldTimeTextOption.SUN_TIMES else WorldTimeTextOption.CITY_NAME)
	}
}
