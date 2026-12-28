package xyz.d1n0.kasio.model

import xyz.d1n0.kasio.helper.unsupportedCasioCharacters
import kotlin.time.Duration

/**
 * A value the watch can't store, thrown by the models when they are created so the UI can say
 * what is wrong in the user's language. The message stays English, for logs.
 *
 * They are [IllegalArgumentException]s, like the `require` checks they replace.
 */
sealed class ValidationException(message: String) : IllegalArgumentException(message)

/** Text longer than [maxLength] characters, e.g. a reminder title. */
class TextTooLongException(val maxLength: Int, message: String) : ValidationException(message)

/** A duration of [limit] or more, the limit itself isn't allowed either. */
class DurationTooLongException(val limit: Duration, message: String) : ValidationException(message)

/** A number outside [range]. */
class ValueOutOfRangeException(val range: IntRange, message: String) : ValidationException(message)

/** [characters] are the ones the watch has no byte for. */
class UnsupportedCharactersException(val characters: List<String>, message: String) : ValidationException(message)

/**
 * Throws if [text] has characters the watch can't show. ■, which stands for a byte outside the
 * character set, is accepted, so a text read from the watch can be saved again.
 */
internal fun requireCasioCharacters(text: String, name: String) {
	val unsupported = text.unsupportedCasioCharacters()
	if (unsupported.isNotEmpty()) {
		throw UnsupportedCharactersException(
			unsupported,
			"$name has characters outside the Casio character set: $unsupported",
		)
	}
}
