package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.delay
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/**
 * Runs [block], which asks the Android Keystore or a file it sealed, and answers [otherwise]
 * when that fails. The Keystore also fails with unchecked exceptions (busy, or not up yet after
 * a restart), which would end the app. [failed] hears the kind of failure only, never its
 * message. Nothing is deleted: the next try may work.
 */
internal inline fun <T> orWithoutKeystore(otherwise: T, failed: (String) -> Unit, block: () -> T): T = try {
    block()
} catch (e: GeneralSecurityException) {
    failed(e.javaClass.simpleName)
    otherwise
} catch (e: ProviderException) {
    failed(e.javaClass.simpleName)
    otherwise
} catch (e: IllegalStateException) {
    failed(e.javaClass.simpleName)
    otherwise
} catch (e: IOException) {
    failed(e.javaClass.simpleName)
    otherwise
}

/** How long to wait before each further try to read a saved secret: the Keystore is usually back within a second. */
internal val READ_AGAIN_MS = listOf(250L, 500L, 1000L)

/** Runs [read] until it says what is saved is known, again after each of [waits]. False when it still is not. */
internal suspend fun readUntilKnown(waits: List<Long> = READ_AGAIN_MS, read: () -> Boolean): Boolean {
    if (read()) return true
    for (ms in waits) {
        delay(ms)
        if (read()) return true
    }
    return false
}
