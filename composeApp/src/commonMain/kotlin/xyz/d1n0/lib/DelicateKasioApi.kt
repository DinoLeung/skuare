package xyz.d1n0.kasio

/**
 * Marks an API that can leave kasio with the wrong idea of the watch, without anything failing.
 * Read the API's documentation before using it, then opt in with `@OptIn(DelicateKasioApi::class)`.
 *
 * Most library users do not need these APIs: kasio decides the watch model from the advertised
 * name on its own. They are for an app that stores a watch's data and gives it back later.
 */
@RequiresOptIn(
	level = RequiresOptIn.Level.ERROR,
	message = "This API can make kasio assume the wrong watch, without an error. Read its documentation first.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
annotation class DelicateKasioApi
