package android.database

/**
 * Stands in for Android's class in unit tests, where the stub drops the message. Room's upsert
 * reads it to see that the row exists and must be updated instead.
 */
open class SQLException(message: String?) : RuntimeException(message) {
	constructor() : this(null)
}
