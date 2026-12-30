package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import io.github.grapedjuice.ytmrs.player.Offline
import io.github.grapedjuice.ytmrs.player.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/** A song's cover flying from its row ([from], in the root) into the queue badge. */
class Fly(val id: Long, val url: String?, val from: Rect)

enum class Sheet { None, Queue, Menu, Sleep, LyricsOptions, Actions, AddTo, Name, Choice, Confirm, Jam, SongInfo, Related, EditPlaylist, Notes, Custom }

/** One option of a [ChoiceMenu]. */
class Choice(val label: String, val detail: String? = null, val on: Boolean = false)

/** A list to pick one from (a language, a country, a channel). */
class ChoiceMenu(val title: String, val options: List<Choice>, val pick: (Int) -> Unit)

/** A name to type: a new playlist's, or a new one for a playlist. [hint] stands in the empty field; [done] gets the trimmed text. */
class NameAsk(
    val title: String,
    val initial: String,
    val confirm: String,
    val hint: Int = R.string.playlist_name,
    val maxLength: Int = PlaylistOps.MAX_NAME,
    val isUrl: Boolean = false,
    val done: (String) -> Unit,
)

/** A question before something that cannot be undone, or is big: [run] on [confirm]. */
class ConfirmAsk(
    val title: String,
    val body: String,
    val confirm: String,
    /** The other answer, in the place of Cancel, when there are two. Closing the sheet then gives neither. */
    val other: Pair<String, () -> Unit>? = null,
    val run: () -> Unit,
)

/** A text to read in a sheet (what's new in a version). */
class NotesPage(val title: String, val text: String)

/** What the Edit playlist sheet starts with, and what it hands back: [privacy] is null when it is left as it is. */
class EditAsk(
    val title: String,
    val description: String,
    val thumbs: List<Thumb>,
    val done: (title: String, description: String, privacy: io.github.grapedjuice.ytmrs.innertube.Privacy?, cover: CoverChange?) -> Unit,
)

/** Where something stands in a menu: a round button on top (four at most), or a row in one of the groups under them. */
enum class MenuPart {
    Top,

    /** Leads on: its album or artist, its radio. */
    Go,

    /** What is done with it: downloading, sharing, its details. */
    Own,

    /** Gets it out of the way: hiding, deleting. */
    Away;

    companion object {
        /** The groups, in the order they show. */
        val groups = listOf(Go, Own, Away)
    }
}

/** One row of an [ActionMenu], or one of its round buttons. */
class Action(val icon: ImageVector, val label: String, val enabled: Boolean = true, val part: MenuPart, val run: () -> Unit) {
    constructor(icon: ImageVector, label: String, enabled: Boolean = true, run: () -> Unit) : this(icon, label, enabled, MenuPart.Own, run)
}

/**
 * A menu for something that is not a song (an album, a playlist, an artist): its header and rows.
 * [art] is drawn for its picture where there is no cover to load, as its row or page draws it.
 */
class ActionMenu(
    val title: String,
    val subtitle: String,
    val thumbs: List<Thumb>,
    val round: Boolean,
    val actions: List<Action>,
    val art: (@Composable (Modifier) -> Unit)? = null,
)

/** A sheet that is not one of [Sheet]'s: a feature's own, opened with [Ui.openSheet]. */
internal class CustomSheet(val tall: Boolean, val content: @Composable ColumnScope.(dragArea: Modifier) -> Unit)

/**
 * The app's overlays: Now Playing's open amount ([np], 0 closed to 1 open), which sheet is up,
 * and the toast. The actions every screen shares are extensions of it, by subject: playing
 * (UiPlay), cards (UiCards), downloads (UiDownloads), playlists and the library (UiPlaylists),
 * links (UiLinks) and sharing (UiShare). A new feature's go in its own file the same way.
 */
@Stable
class Ui(
    internal val context: Context,
    val player: PlayerController,
    val library: LibraryModel,
    val nav: Nav,
    val lyrics: LyricsModel,
    /** Downloaded songs. */
    val offline: Offline,
    internal val scope: CoroutineScope,
    /** A playlist's or mix's songs as the player would queue them; null when they did not load. */
    internal val tracksOf: suspend (String, (Int) -> Unit) -> List<Track>?,
    /** Every song of a playlist (not only the first page), to download it; null when they did not load. */
    internal val allTracksOf: suspend (String) -> List<Track>?,
    /** Album and artist pages, loaded once and kept: a card's Play loads the page it would open. */
    internal val pages: PageData,
    /** Links, credits and Related. */
    internal val lookup: Lookup,
    /** Changes to the account's playlists and library. */
    val editor: PlaylistEditor,
    internal val motion: () -> Motion,
) {
    val np = OpenAmount(scope)

    /** Any of Now Playing shows: what it keeps going (its clocks, the lyrics) runs only then. */
    internal val npAwake: Boolean by derivedStateOf { np.value > 0f }

    /** On its way, and far enough from both ends that a touch is meant to catch it, not to press what is under the finger. */
    internal val playerCaught: Boolean get() = np.isRunning && np.value in 0.05f..0.95f

    /** The Lyrics screen's coming and going. */
    internal val lyricsFade = LyricsFade(scope)

    /** The Lyrics screen inside Now Playing: 0 the player, 1 the lyrics. */
    val lyr = lyricsFade.amount

    /** The Lyrics screen's controls: 1 shown, 0 gone after a while without a touch. */
    val lyricsBars = Animatable(1f)

    /**
     * How far the dock has hidden for a scroll down, 0 to 1: the nav goes down off the screen
     * and the mini player drops into its place ([DOCK_DROP]). With Reduce motion the nav only
     * fades and the mini player stays.
     */
    val dockHide = Animatable(0f)
    var sheet by mutableStateOf(Sheet.None)
        private set
    var menuTrack by mutableStateOf<Track?>(null)
        private set

    /** The list index of the Up next row [menuTrack]'s menu was opened on; null for a song from anywhere else. */
    var menuQueued by mutableStateOf<Int?>(null)
        private set

    /** Starts picking songs with the one [menuTrack]'s menu is for, in the list it was opened from; null where songs can't be picked. */
    var menuSelect by mutableStateOf<(() -> Unit)?>(null)
        private set

    /** [menuTrack]'s menu was opened in Now Playing, for the song that plays: the player's own actions are in it too. */
    var menuPlayer by mutableStateOf(false)
        private set

    /** A sheet stacked over [sheet] (a song's menu over Up next), or None. */
    var over by mutableStateOf(Sheet.None)
        private set
    var actions by mutableStateOf<ActionMenu?>(null)
        private set

    /** The songs "Add to playlist" is for. */
    var addTracks by mutableStateOf<List<Track>>(emptyList())
        private set

    /** Called once [addTracks] were given a playlist to go in. */
    internal var addDone: () -> Unit = {}
        private set
    var nameAsk by mutableStateOf<NameAsk?>(null)
        private set
    var choice by mutableStateOf<ChoiceMenu?>(null)
        private set
    var confirm by mutableStateOf<ConfirmAsk?>(null)
        private set
    var editAsk by mutableStateOf<EditAsk?>(null)
        private set
    var notes by mutableStateOf<NotesPage?>(null)
        private set

    /** The sheets [openSheet] opened: the last one, and the one before it, which may still be on its way out. */
    internal var customs by mutableStateOf<List<CustomSheet>>(emptyList())
        private set

    /** The song whose info, or Related page, is up. */
    var infoTrack by mutableStateOf<Track?>(null)
        private set

    /** What the pages have under the status bar, for its icons. */
    internal val bar = BarIcons()

    /** A page's floating Play, or a bar or button like it, is up above the mini player (toasts sit higher then). */
    var floatingPlay by mutableStateOf(false)

    /** Songs are being picked on the page shown: its own bar is up in the dock's place. */
    var picking by mutableStateOf(false)

    /** What Back does on the page shown before it leaves it (songs are being picked: stop that); null for nothing. */
    var pageBack by mutableStateOf<(() -> Unit)?>(null)
    internal val toasts = Toasts()
    val toast: ToastMessage? get() = toasts.now

    /** How far over the screen's bottom Now Playing's title block ends, in px: messages go there, above the controls. */
    var npToastRoom by mutableFloatStateOf(0f)

    /** The clip that plays in place of the big cover, or null for the cover as it is. */
    internal var coverClip by mutableStateOf<ShownClip?>(null)

    /** How wide the big cover is in Now Playing, in px; 0 until it has been laid out. */
    internal var coverSide by mutableIntStateOf(0)

    var fly by mutableStateOf<Fly?>(null)
        internal set
    internal var flyIds = 0L

    /** Bumped when the queue badge should give a little hop. */
    var queueBump by mutableLongStateOf(0L)
        internal set

    // On its way out: closed from the moment it is told to, though [np] says so with Reduce
    // motion only once Now Playing has faded out. A Back pressed right after the last one then
    // closes the next thing. [lyricsFade] does the same for the lyrics.
    private var npLeaving by mutableStateOf(false)

    val nowPlayingOpen: Boolean get() = np.targetValue > 0.5f && !npLeaving
    val lyricsOpen: Boolean get() = nowPlayingOpen && lyricsFade.isOpen

    /**
     * With Reduce motion, Now Playing fades in and out in place instead of sliding: 0 hidden,
     * 1 shown. It stays 1 otherwise.
     */
    val npFade = Animatable(1f)

    fun openNowPlaying() {
        val m = motion()
        npLeaving = false
        if (m.still) {
            scope.launch {
                if (np.value < 1f) npFade.snapTo(0f)
                np.snapTo(1f)
                npFade.animateTo(1f, m.fadeTween(220, ColorEase))
            }
            return
        }
        glide(open = true, speed = 0f)
    }

    fun closeNowPlaying() {
        val m = motion()
        if (m.still) {
            npLeaving = true
            scope.launch {
                try {
                    npFade.animateTo(0f, m.fadeTween(220, ColorEase))
                    lyricsFade.shut()
                    np.snapTo(0f)
                    npFade.snapTo(1f)
                } finally {
                    npLeaving = false
                }
            }
            return
        }
        glide(open = false, speed = 0f)
    }

    /**
     * A finger that dragged Now Playing lets go of it: it goes on to open or closed from there, at
     * the finger's [speed] (ways from closed to open a second, up being more than 0). With Reduce
     * motion too: fading would have it vanish from under the finger first.
     */
    internal fun letGoNowPlaying(open: Boolean, speed: Float) = glide(open, speed)

    private fun glide(open: Boolean, speed: Float) {
        npLeaving = false
        scope.launch { npFade.snapTo(1f) }
        val slower = motion().dm.takeIf { it > 0f } ?: 1f
        // Closed from the Lyrics screen, that goes with the rest of it. The next time it opens on the player.
        np.settle(if (open) 1f else 0f, speed, sqrt(NP_STIFFNESS) / slower) { if (!open) lyricsFade.shut() }
    }

    /** Opens the Lyrics screen (and Now Playing under it). With Reduce motion it crossfades. */
    fun openLyrics() {
        if (!nowPlayingOpen) openNowPlaying()
        val m = motion()
        lyricsFade.open(if (m.still) m.fadeTween(250, ColorEase) else m.spring(300f, 0.92f, 0.001f))
    }

    fun closeLyrics() {
        val m = motion()
        lyricsFade.close(if (m.still) m.fadeTween(200, ColorEase) else m.spring(300f, 0.92f, 0.001f))
    }

    /** Opens a page on the shown tab, out of Now Playing or a sheet if one is up. */
    fun go(route: Route, origin: Origin? = null) {
        closeAll()
        if (nowPlayingOpen) closeNowPlaying()
        nav.push(route, origin)
    }

    /** The page of [track]'s first linked artist; false when it has none. */
    fun goToArtist(track: Track): Boolean {
        val a = track.artists.firstOrNull { it.id != null } ?: return false
        go(routeFor(a) ?: return false)
        return true
    }

    fun goToAlbum(track: Track): Boolean {
        val a = track.album?.takeIf { it.id != null } ?: return false
        go(routeFor(a) ?: return false)
        return true
    }

    fun openActions(menu: ActionMenu) {
        actions = menu
        sheet = Sheet.Actions
    }

    /** The flying cover reached the badge: it hops. */
    fun flyLanded(id: Long) {
        if (fly?.id != id) return
        fly = null
        queueBump++
    }

    /** The signed-in account's name: the name others in a jam see when none is typed. */
    var accountName by mutableStateOf<String?>(null)

    /** The code typed in the Jam sheet (kept while the sheet is closed). */
    var jamCode by mutableStateOf("")

    /**
     * Opens the Jam sheet; with [code] (from a link) it is filled in, and joining waits for
     * Join. Already in that room: just the sheet. In another one: it says to leave first.
     */
    fun openJam(code: String? = null) {
        closeAll()
        sheet = Sheet.Jam
        if (code == null) return
        val jam = player.jam
        val s = jam.state.value
        if (s.active && s.code == code) return
        jamCode = code
        jam.clearError()
        if (s.active) toast(context.getString(R.string.jam_leave_before_joining))
    }

    fun show(sheet: Sheet) {
        this.sheet = sheet
    }

    /** A song's info and credits (over Up next when that is up). */
    fun openSongInfo(track: Track) {
        infoTrack = track
        if (sheet == Sheet.Queue) over = Sheet.SongInfo else sheet = Sheet.SongInfo
    }

    /** The Related page of [track]: similar songs, playlists and artists (over Up next when that is up). */
    fun openRelated(track: Track) {
        infoTrack = track
        if (sheet == Sheet.Queue) over = Sheet.Related else sheet = Sheet.Related
    }

    suspend fun credits(track: Track) = lookup.credits(track.id)

    suspend fun related(track: Track) = lookup.related(track.id)

    /**
     * Opens a feature's own sheet, over Up next when that is up: [content] is what [BottomSheet]
     * shows, [tall] for one that reaches nearly to the top.
     */
    fun openSheet(tall: Boolean = false, content: @Composable ColumnScope.(dragArea: Modifier) -> Unit) {
        customs = (customs + CustomSheet(tall, content)).takeLast(2)
        if (sheet == Sheet.Queue) over = Sheet.Custom else sheet = Sheet.Custom
    }

    /** Whether [custom] is up; not from the moment something closes it, though it still slides away. */
    internal fun isUp(custom: CustomSheet): Boolean = (sheet == Sheet.Custom || over == Sheet.Custom) && customs.lastOrNull() === custom

    /** Closes the top sheet: the one stacked over another first. */
    fun closeSheet() {
        if (over != Sheet.None) over = Sheet.None else sheet = Sheet.None
    }

    /** Closes every sheet. */
    fun closeAll() {
        over = Sheet.None
        sheet = Sheet.None
    }

    /**
     * A song's menu. From a row of Up next ([queued], its list index), Play next and Remove act on that row.
     * [select] starts picking songs with this one, where that can be done. Now Playing's own menu
     * ([player]) has what is about the player on top.
     */
    fun openMenu(track: Track, queued: Int? = null, player: Boolean = false, select: (() -> Unit)? = null) {
        menuTrack = track
        menuQueued = queued
        menuSelect = select
        menuPlayer = player
        if (sheet == Sheet.Queue) over = Sheet.Menu else sheet = Sheet.Menu
    }

    fun toast(text: String, undo: (() -> Unit)? = null) {
        toasts.toast(text, undo)
    }

    /** The same with another button than Undo: [label] on it, and what it does. */
    fun toast(text: String, @StringRes label: Int, act: () -> Unit) {
        toasts.toast(text, label, act)
    }

    fun dismissToast(id: Long) {
        toasts.dismiss(id)
    }

    /** Opens "Add to playlist" for [track] (over Up next when that is up). */
    fun addToPlaylist(track: Track) = addToPlaylist(listOf(track))

    /** The same for several songs; [added] runs once a playlist was picked. */
    fun addToPlaylist(tracks: List<Track>, added: () -> Unit = {}) {
        addTracks = tracks
        addDone = added
        if (sheet == Sheet.Queue) over = Sheet.AddTo else sheet = Sheet.AddTo
    }

    /** Asks for a name in a sheet with a text field. */
    fun askName(ask: NameAsk) {
        nameAsk = ask
        if (sheet == Sheet.Queue) over = Sheet.Name else sheet = Sheet.Name
    }

    /** The Edit playlist sheet: picture, name, description and who can see it. */
    fun askEdit(ask: EditAsk) {
        editAsk = ask
        sheet = Sheet.EditPlaylist
    }

    fun openNotes(page: NotesPage) {
        notes = page
        sheet = Sheet.Notes
    }

    /** A list to pick one from (over Up next when that is up). */
    fun openChoice(menu: ChoiceMenu) {
        choice = menu
        if (sheet == Sheet.Queue) over = Sheet.Choice else sheet = Sheet.Choice
    }

    /** Asks before [ask]'s action (over Up next when that is up). */
    fun ask(ask: ConfirmAsk) {
        confirm = ask
        if (sheet == Sheet.Queue) over = Sheet.Confirm else sheet = Sheet.Confirm
    }

    init {
        // As songs finish downloading (online, then), their covers go in the image cache.
        scope.launch {
            offline.ready.first { it }
            var done: Set<String>? = null
            offline.states.collect { states ->
                val now = states.filterValues { it.status == DownloadStatus.Done }.keys
                val before = done
                done = now
                // The song's too, for a music video kept as its song: that is what shows as it plays.
                if (before != null) keepCovers((now - before).flatMap { id -> offline.index[id]?.let { listOfNotNull(it.track, it.song) }.orEmpty() })
            }
        }
    }

    init {
        // A downloaded list's cover, to have it with no network.
        scope.launch { offline.lists.covers.collect(::keepListCover) }
    }

    /** The card whose Play is loading what it plays (its button shows a spinner), or null. */
    var cardBusy by mutableStateOf<Target?>(null)
        internal set

    fun string(id: Int, vararg args: Any): String = context.getString(id, *args)

    fun plural(id: Int, count: Int, vararg args: Any): String = context.resources.getQuantityString(id, count, *args)
}

val LocalUi = staticCompositionLocalOf<Ui> { error("no Ui") }
