package xyz.d1n0.data.database

import androidx.room.TypeConverter
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

class Converters {
	@TypeConverter
	fun fromInstant(instant: Instant?): Long? = instant?.toEpochMilliseconds()

	@TypeConverter
	fun toInstant(epochMilliseconds: Long?): Instant? = epochMilliseconds?.let { Instant.fromEpochMilliseconds(it) }

	@TypeConverter
	fun fromLocalDate(date: LocalDate?): String? = date?.toString()

	@TypeConverter
	fun toLocalDate(date: String?): LocalDate? = date?.let { LocalDate.parse(it) }
}
