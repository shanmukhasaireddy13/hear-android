package io.github.grapedjuice.ytmrs.cast

/**
 * Where this module's notes go: nowhere, until the app gives them somewhere ([sink], debug builds
 * only). They say what a receiver did, and never hold a song's url.
 */
object CastLog {
    @Volatile
    var sink: ((tag: String, message: String, error: Throwable?) -> Unit)? = null

    internal fun d(tag: String, message: String, error: Throwable? = null) = sink?.invoke(tag, message, error) ?: Unit

    internal fun i(tag: String, message: String, error: Throwable? = null) = d(tag, message, error)

    internal fun w(tag: String, message: String, error: Throwable? = null) = d(tag, message, error)
}
