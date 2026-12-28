package xyz.d1n0.kasio.model

/**
 * What a [Watch] is: the name it advertises, e.g. CASIO GMW-B5000#, null if unknown, and the model
 * that name decides, see [resolveWatchModel]. Kept together, so the name and the model never
 * disagree, see [Watch.identity].
 */
data class WatchIdentity(val advertisedName: String?, val model: WatchFeatures)
