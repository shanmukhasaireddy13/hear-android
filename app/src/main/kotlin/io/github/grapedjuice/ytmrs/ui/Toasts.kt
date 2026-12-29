package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.R
import kotlinx.coroutines.flow.Flow

/**
 * A message at the bottom, with a button that does [act] when that is set: Undo, or whatever
 * [label] says. [topic], when set, is what the words are a running value of (the volume). [popup]
 * is the [id] of the first message of the popup it shows in: it stays while the value changes.
 */
class ToastMessage(
    val id: Long,
    val text: String,
    val act: (() -> Unit)?,
    @param:StringRes val label: Int = R.string.undo,
    val topic: String? = null,
    val popup: Long = id,
)

/** The message at the bottom, one at a time. */
@Stable
internal class Toasts {
    var now by mutableStateOf<ToastMessage?>(null)
        private set
    private var ids = 0L

    fun toast(text: String, undo: (() -> Unit)? = null) {
        now = ToastMessage(++ids, text, undo)
    }

    /** The same with another button than Undo: [label] on it, and what it does. */
    fun toast(text: String, @StringRes label: Int, act: () -> Unit) {
        now = ToastMessage(++ids, text, act, label)
    }

    /**
     * A value that keeps changing: while a message of the same [topic] is up, its words change in
     * place. A message with a button is left alone, so that Undo is not taken away.
     */
    fun running(text: String, topic: String) {
        val up = now
        if (up?.act != null) return
        val id = ++ids
        now = ToastMessage(id, text, null, topic = topic, popup = if (up != null && up.topic == topic) up.popup else id)
    }

    /** What a [notice] has to say, in [words]. */
    fun say(notice: Notice, words: String) {
        val topic = notice.topic
        if (topic == null) toast(words, notice.undo) else running(words, topic)
    }

    /** Says every one of [notices] as it comes, in [context]'s words. */
    suspend fun follow(notices: Flow<Notice>, context: Context) = notices.collect { say(it, it.words(context)) }

    fun dismiss(id: Long) {
        if (now?.id == id) now = null
    }
}
