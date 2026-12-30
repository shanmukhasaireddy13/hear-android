package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.CardPage
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Target
import kotlinx.coroutines.CancellationException
import java.util.Collections

/**
 * The playlists a search finds as one list: YouTube Music's own, then the ones its listeners made. [page]
 * gets the first page of either, [more] the one after a token. The tokens handed out here say whose page
 * comes next, so a page that failed can be asked for again with the same one.
 */
internal class PlaylistPages(private val page: suspend (InnerTube.Filter) -> CardPage, private val more: suspend (String) -> CardPage) {
    /** What is listed by now: each playlist shows once. */
    private val seen: MutableSet<Target> = Collections.synchronizedSet(HashSet())

    /** The start of the list: with the listeners' playlists when the own ones don't load. */
    suspend fun first(): Paged<Unit, Card> {
        seen.clear()
        val own = try {
            ask(OWN)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (cards, token) = try {
                next(LISTENERS)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                throw e
            }
            return Paged(Unit, cards, token)
        }
        val (cards, token) = from(OWN, own)
        return Paged(Unit, cards, token)
    }

    /** What comes at [token], and the token after it. */
    suspend fun next(token: String): Pair<List<Card>, String?> = from(token, ask(token))

    /** The new cards of [start], the page at [token]; a page without any is passed over for the one after it. */
    private suspend fun from(token: String, start: CardPage): Pair<List<Card>, String?> {
        val asked = hashSetOf(token)
        var at = token
        var got = start
        while (true) {
            val fresh = got.cards.filter { seen.add(it.target) }
            val next = after(at, got.continuation, asked)
            if (fresh.isNotEmpty() || next == null) return fresh to next
            at = next
            asked += next
            got = ask(next)
        }
    }

    /** What follows the page at [at]: the page its [continuation] leads to, else the listeners' first after the own ones. */
    private fun after(at: String, continuation: String?, asked: Set<String>): String? {
        val whose = if (at.startsWith(OWN)) OWN else LISTENERS
        // A token that was just used leads back to the same page: that is the end too.
        val next = continuation?.let { whose + it }?.takeIf { it !in asked }
        return next ?: LISTENERS.takeIf { whose == OWN }
    }

    private suspend fun ask(token: String): CardPage {
        val got = when (token) {
            OWN -> page(InnerTube.Filter.Playlists)
            LISTENERS -> page(InnerTube.Filter.Community)
            else -> more(token.substringAfter(':'))
        }
        // Only playlists, should the listeners' answer hold another kind too.
        return if (token.startsWith(LISTENERS)) got.copy(cards = got.cards.filter { it.target is Target.Playlist }) else got
    }

    private companion object {
        /** Whose page a token is for, before YouTube Music's own token; alone, the first page. */
        const val OWN = "own:"
        const val LISTENERS = "listeners:"
    }
}
