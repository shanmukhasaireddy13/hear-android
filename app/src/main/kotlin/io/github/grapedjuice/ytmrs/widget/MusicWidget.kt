package io.github.grapedjuice.ytmrs.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import io.github.grapedjuice.ytmrs.MainActivity
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayingNow
import io.github.grapedjuice.ytmrs.player.PlayingNowStore
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.savedStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.grapedjuice.ytmrs.player.R as PlayerR

/**
 * The home screen widgets: the song with its cover, tinted from it, and the buttons to control
 * it. The two kinds are one widget that starts out in two sizes ([WidgetLook]). The launcher
 * keeps both by class name.
 */
abstract class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle?) = redraw(context)

    /** Draws while the broadcast is held open, so the process is not ended half way. */
    private fun redraw(context: Context) {
        val pending = goAsync()
        Widgets.refresh(context).invokeOnCompletion { pending.finish() }
    }
}

/** 4 x 1: cover, title and artist, Play and Next, and how far the song is. */
class StripWidget : MusicWidget()

/** 4 x 2: a larger cover with the title, artist and album, and Like, Previous, Play and Next. */
class CardWidget : MusicWidget()

/** Draws the widgets on the home screen, and follows the song for them while it plays. */
internal object Widgets {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var drawing: Job? = null
    private var following: Job? = null

    /** Whether the launcher's list was last given previews in the wallpaper's colors; null until this process has seen to them. */
    @Volatile private var previewed: Boolean? = null

    /**
     * Draws every widget there is with what plays now. Called on the main thread whenever that
     * changes; with no widget on the home screen it costs little more than one question to the system. The job
     * is done once they are drawn.
     */
    fun refresh(context: Context): Job {
        val app = context.applicationContext
        // Only the last of several changes needs drawing.
        drawing?.cancel()
        following?.cancel()
        val job = scope.launch {
            val widgets = placed(app)
            if (widgets.isNotEmpty()) draw(app, widgets)
            preview(app)
        }
        drawing = job
        following = scope.launch {
            job.join()
            follow(app, placed(app))
        }
        return job
    }

    private fun placed(context: Context): List<Pair<Int, Boolean>> {
        val manager = AppWidgetManager.getInstance(context) ?: return emptyList()
        return listOf(StripWidget::class.java to false, CardWidget::class.java to true)
            .flatMap { (kind, card) -> manager.getAppWidgetIds(ComponentName(context, kind)).map { it to card } }
    }

    /** Draws [widgets] (each with whether it was picked as the card): at once, then again when the cover had to be loaded. */
    private suspend fun draw(context: Context, widgets: List<Pair<Int, Boolean>>) {
        val store = PlayingNowStore.get(context)
        val now = store.read()
        val url = now?.cover
        val ready = WidgetArts.ready(url)
        // The new song's words show at once; the cover before it stays until its own is there.
        push(context, widgets, now, ready ?: WidgetArts.meanwhile(url))
        if (url == null || ready != null) return
        val art = WidgetArts.load(context, url)
        push(context, widgets, store.now.value ?: now, art)
    }

    private fun push(context: Context, widgets: List<Pair<Int, Boolean>>, now: PlayingNow?, art: WidgetArt?) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val material = material(context)
        val glass = savedStyle(context) == LookStyle.Glass
        for ((id, card) in widgets) manager.updateAppWidget(id, if (now == null) empty(context, material) else views(context, now, art, look(context, manager, id, card), material, glass))
    }

    /** Whether the widgets have the wallpaper's colors instead of the cover's: in the Material You look, from Android 12 on. */
    private fun material(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && savedStyle(context) == LookStyle.Material

    private fun strip(material: Boolean): Int = if (material) R.layout.widget_strip_material else R.layout.widget_strip

    private fun card(material: Boolean): Int = if (material) R.layout.widget_card_material else R.layout.widget_card

    /**
     * The previews in the launcher's list of widgets, on Android 15 and later: in the wallpaper's
     * colors in the Material You look, else as the layouts are. Once per process and look, as the
     * system only takes a few an hour; one it does not take leaves the preview before it.
     */
    private fun preview(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val material = material(context)
        if (previewed == material) return
        previewed = material
        val manager = AppWidgetManager.getInstance(context) ?: return
        for ((kind, large) in listOf(StripWidget::class.java to false, CardWidget::class.java to true)) {
            val name = ComponentName(context, kind)
            try {
                if (material) {
                    val sample = RemoteViews(context.packageName, if (large) card(true) else strip(true))
                    wallpaper(sample, WidgetLook(card = large, like = large, next = true), cover = false, liked = false)
                    manager.setWidgetPreview(name, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, sample)
                } else {
                    manager.removeWidgetPreview(name, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
                }
            } catch (e: RuntimeException) {
                // Only a picture in a list: a phone that will not have it keeps the one before.
                Log.w("aeri", "no widget preview: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The look for the size the launcher gives the widget in the way the phone is held now. */
    private fun look(context: Context, manager: AppWidgetManager, id: Int, card: Boolean): WidgetLook {
        val options = manager.getAppWidgetOptions(id)
        val wide = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return WidgetLook.of(
            options.getInt(if (wide) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
            options.getInt(if (wide) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
            card,
            context.resources.configuration.fontScale,
        )
    }

    /** Nothing has played yet: the app's name, and a tap opens it. */
    private fun empty(context: Context, material: Boolean): RemoteViews =
        RemoteViews(context.packageName, if (material) R.layout.widget_empty_material else R.layout.widget_empty).apply {
            setOnClickPendingIntent(android.R.id.background, open(context))
            if (material && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) wallpaperBase(this, cover = false)
        }

    /** The parts every widget has in the wallpaper's colors. The launcher looks them up itself, so they follow the wallpaper and the phone's dark theme. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun wallpaperBase(v: RemoteViews, cover: Boolean) {
        v.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_shape_material)
        v.setColor(R.id.widget_title, "setTextColor", R.color.widget_material_text)
        v.setColor(R.id.widget_artist, "setTextColor", R.color.widget_material_text)
        // The note in a cover's place is white by itself; a cover keeps its colors.
        if (cover) v.setInt(R.id.widget_cover, "setColorFilter", Color.TRANSPARENT) else v.setColor(R.id.widget_cover, "setColorFilter", R.color.widget_material_text)
    }

    /** Puts the wallpaper's colors over the cover's on a widget with a song. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun wallpaper(v: RemoteViews, look: WidgetLook, cover: Boolean, liked: Boolean) {
        wallpaperBase(v, cover)
        v.setViewVisibility(R.id.widget_back, View.GONE)
        v.setViewVisibility(R.id.widget_shade, View.GONE)
        v.setColor(R.id.widget_play_back, "setColorFilter", R.color.widget_material_accent)
        v.setColor(R.id.widget_play_icon, "setColorFilter", R.color.widget_material_on_accent)
        v.setColor(R.id.widget_next_icon, "setColorFilter", R.color.widget_material_text)
        if (look.card) {
            v.setColor(R.id.widget_album, "setTextColor", R.color.widget_material_text)
            v.setColor(R.id.widget_previous_icon, "setColorFilter", R.color.widget_material_text)
            v.setColor(R.id.widget_like_icon, "setColorFilter", if (liked) R.color.widget_material_accent else R.color.widget_material_text)
        } else {
            v.setInt(R.id.widget_track, "setBackgroundResource", R.drawable.widget_track_material)
            v.setColor(R.id.widget_progress, "setColorFilter", R.color.widget_material_accent)
        }
    }

    private fun views(context: Context, now: PlayingNow, art: WidgetArt?, look: WidgetLook, material: Boolean, glass: Boolean): RemoteViews {
        val colors = art?.colors ?: WidgetColors.plain
        val v = RemoteViews(context.packageName, if (look.card) card(material) else strip(material))
        v.setInt(R.id.widget_back, "setColorFilter", if (glass) colors.calm else colors.back)
        v.setOnClickPendingIntent(android.R.id.background, open(context))
        if (art != null) v.setImageViewBitmap(R.id.widget_cover, if (look.card) art.card else art.strip) else v.setImageViewResource(R.id.widget_cover, R.drawable.widget_no_cover)
        v.setTextViewText(R.id.widget_title, now.title)
        v.setTextViewText(R.id.widget_artist, now.artist)
        v.setViewVisibility(R.id.widget_artist, if (now.artist.isEmpty()) View.GONE else View.VISIBLE)

        v.setInt(R.id.widget_play_back, "setColorFilter", colors.accent)
        v.setInt(R.id.widget_play_icon, "setColorFilter", colors.onAccent)
        v.setImageViewResource(R.id.widget_play_icon, if (now.playing) R.drawable.widget_pause else R.drawable.widget_play)
        v.setContentDescription(R.id.widget_play, context.getString(if (now.playing) R.string.pause else R.string.play))
        v.setOnClickPendingIntent(R.id.widget_play, WidgetCommands.press(context, WidgetCommand.Toggle))

        v.setViewVisibility(R.id.widget_next, if (look.next) View.VISIBLE else View.GONE)
        v.setInt(R.id.widget_next_icon, "setImageAlpha", if (now.hasNext) 255 else 90)
        v.setOnClickPendingIntent(R.id.widget_next, WidgetCommands.press(context, WidgetCommand.Next))

        if (look.card) {
            v.setTextViewText(R.id.widget_album, now.album)
            v.setViewVisibility(R.id.widget_album, if (now.album.isEmpty() || !look.album) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.widget_previous, WidgetCommands.press(context, WidgetCommand.Previous))
            v.setViewVisibility(R.id.widget_like, if (look.like) View.VISIBLE else View.GONE)
            v.setImageViewResource(R.id.widget_like_icon, if (now.liked) PlayerR.drawable.ic_ctl_like_on else PlayerR.drawable.ic_ctl_like)
            v.setInt(R.id.widget_like_icon, "setColorFilter", if (now.liked) colors.accent else Color.WHITE)
            v.setContentDescription(R.id.widget_like, context.getString(if (now.liked) PlayerR.string.ctl_unlike else PlayerR.string.ctl_like))
            v.setOnClickPendingIntent(R.id.widget_like, WidgetCommands.press(context, if (now.liked) WidgetCommand.Unlike else WidgetCommand.Like))
        } else {
            v.setInt(R.id.widget_progress, "setColorFilter", colors.accent)
            v.setInt(R.id.widget_progress, "setImageLevel", level(now))
        }
        if (material && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) wallpaper(v, look, cover = art != null, liked = now.liked)
        return v
    }

    /** How far the song is, in the 10000 steps a clipped drawable has. */
    private fun level(now: PlayingNow): Int = (now.progress(SystemClock.elapsedRealtime()) * 10_000).toInt()

    /** Moves the strips' line while the song plays and the screen is on. Runs until the music stops or something else changes ([refresh]). */
    private suspend fun follow(context: Context, widgets: List<Pair<Int, Boolean>>) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val strips = widgets.filter { (id, card) -> !look(context, manager, id, card).card }.map { it.first }.toIntArray()
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val store = PlayingNowStore.get(context)
        if (strips.isEmpty()) return
        // The layout they were drawn with, or the launcher would start over with an empty one.
        val layout = strip(material(context))
        while (true) {
            val now = store.now.value ?: return
            if (!now.moving || now.durationMs <= 0) return
            delay(FOLLOW_MS)
            if (!power.isInteractive) continue
            val line = RemoteViews(context.packageName, layout)
            line.setInt(R.id.widget_progress, "setImageLevel", level(store.now.value ?: return))
            manager.partiallyUpdateAppWidget(strips, line)
        }
    }

    private fun open(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        // As its icon opens it.
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private const val FOLLOW_MS = 5_000L
}
