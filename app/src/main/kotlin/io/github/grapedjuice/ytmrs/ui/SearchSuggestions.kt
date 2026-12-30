package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Suggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How long typing has to pause before suggestions are asked for. */
private const val PAUSE_MS = 220L

/**
 * What the Search field's typing turns up: search terms, and songs, albums and artists. [find] asks
 * YouTube Music and [forget] takes a past search out of the account's history; [failed] hears when that
 * did not work. Past searches are among the terms only while [past] is on. Everything here runs on
 * [scope]'s one thread.
 */
internal class SuggestionModel(
    private val scope: CoroutineScope,
    private val find: suspend (String) -> Pair<List<Suggestion>, List<Card>>,
    private val forget: suspend (String) -> Unit,
    private val past: StateFlow<Boolean>,
    private val failed: () -> Unit,
    private val pause: Long = PAUSE_MS,
) {
    private var text = ""

    /** The last answer as it came, with the past searches [shown] leaves out. */
    private var answer = NOTHING
    private val _shown = MutableStateFlow(NOTHING)
    val shown: StateFlow<Suggestions> = _shown.asStateFlow()
    private var job: Job? = null

    /** The past searches being removed: they stay out until the last of the removals is through. */
    private val removing = HashSet<String>()
    private var removals = 0

    /** Counts [again], so a removal from before it changes nothing after it. */
    private var round = 0

    init {
        scope.launch { past.collect { publish() } }
    }

    /** The typed text changed: suggestions for it, shortly after typing pauses. What shows stays until they are here. */
    fun type(typed: String) {
        text = typed.trim()
        if (text.isEmpty()) {
            answer = NOTHING
            publish()
        }
        ask(pause)
    }

    /** Takes [s], a past search, out of the account's history. Its row goes at once, and comes back if that fails. */
    fun remove(s: Suggestion) {
        val token = s.forget ?: return
        if (!removing.add(s.text)) return
        removals++
        publish()
        val from = round
        scope.launch {
            val gone = try {
                forget(token)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (round != from) return@launch
            if (!gone) {
                removing -= s.text
                publish()
                failed()
            }
            if (--removals > 0) return@launch
            // What is removed stays out of what shows until the new answer is here.
            answer = answer.copy(terms = answer.terms.filterNot(::leaving))
            removing.clear()
            ask(0)
        }
    }

    /** Someone else signed in, or the language is another: nothing is kept, and the text is asked for again. */
    fun again() {
        round++
        removing.clear()
        removals = 0
        answer = NOTHING
        publish()
        ask(0)
    }

    private fun ask(wait: Long) {
        job?.cancel()
        val q = text
        if (q.isEmpty()) return
        job = scope.launch {
            if (wait > 0) delay(wait)
            val (terms, hits) = try {
                find(q)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Suggestions are a nicety; the search itself reports errors.
                return@launch
            }
            // Only for the text as it still is.
            if (!isActive || q != text) return@launch
            answer = Suggestions(q, terms, hits)
            publish()
        }
    }

    private fun leaving(s: Suggestion): Boolean = s.forget != null && s.text in removing

    private fun publish() {
        _shown.value = answer.copy(terms = answer.terms.filter { it.forget == null || past.value && !leaving(it) })
    }

    private companion object {
        val NOTHING = Suggestions("", emptyList(), emptyList())
    }
}

/** How much of [text] is what was [typed], from its beginning; 0 when it begins otherwise. */
internal fun typedLength(text: String, typed: String): Int = if (text.startsWith(typed, ignoreCase = true)) typed.length else 0

/** The search terms, then the songs, albums and artists, with a line between the two. */
internal fun LazyListScope.suggestionItems(
    s: Suggestions?, onTerm: (String) -> Unit, onFill: (String) -> Unit, onRemove: (Suggestion) -> Unit, onHit: (Card) -> Unit, onHitMenu: (Card) -> Unit,
) {
    if (s == null) return
    items(s.terms, contentType = { "term" }) { t -> SuggestionRow(t, s.query, onTerm, onFill, onRemove) }
    if (s.terms.isNotEmpty() && s.hits.isNotEmpty()) {
        item(contentType = "line") { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(1.dp).background(Ytm.line)) }
    }
    items(s.hits, contentType = { "hit" }) { c ->
        Row(
            // A long press opens its menu (a song's, or an album's or artist's), as everywhere else.
            Modifier.fillMaxWidth().heightIn(min = 64.dp).combinedClickable(onLongClick = { onHitMenu(c) }) { onHit(c) }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(c.thumbs, 48.dp, Modifier.size(48.dp), if (c.round) CircleShape else Ytm.corners.thumb(10))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(cardLine(c, withKind = true), color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A term to search for: what was [typed] stands out from the rest of it. A past search has a clock, and a cross that removes it. */
@Composable
internal fun SuggestionRow(s: Suggestion, typed: String, onSearch: (String) -> Unit, onFill: (String) -> Unit, onRemove: (Suggestion) -> Unit) {
    val past = s.forget != null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onSearch(s.text) }.padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (past) Icons.History else Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(14.dp))
        val same = typedLength(s.text, typed)
        val strong = SpanStyle(color = Ytm.text, fontWeight = FontWeight.SemiBold)
        val words = buildAnnotatedString {
            withStyle(strong) { append(s.text.take(same)) }
            append(s.text.drop(same))
        }
        Text(words, color = Ytm.dim, fontSize = 15.sp, fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (past) IconButton(Icons.Close, stringResource(R.string.remove_past_search, s.text), onClick = { onRemove(s) }, size = 40.dp, iconSize = 18.dp)
        IconButton(Icons.Fill, stringResource(R.string.use_suggestion), onClick = { onFill(s.text) }, size = 40.dp, iconSize = 18.dp)
    }
}
