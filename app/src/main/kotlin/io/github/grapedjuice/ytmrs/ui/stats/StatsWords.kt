package io.github.grapedjuice.ytmrs.ui.stats

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Insight
import io.github.grapedjuice.ytmrs.player.ListenStats
import io.github.grapedjuice.ytmrs.player.StatsBar
import io.github.grapedjuice.ytmrs.player.StatsMath
import io.github.grapedjuice.ytmrs.player.StatsPeriod
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Ui
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Formatter
import java.util.Locale

/** An [Insight] in words, with what a tap on it leads to. */
class InsightWords(val icon: ImageVector, val title: String, val text: String, val song: Track? = null, val artist: Link? = null)

/** The statistics' times, dates and findings in the phone's own way of writing them. */
class StatsWords(private val ui: Ui, private val context: Context, private val locale: Locale, private val today: Long) {
    private val hour24 = DateFormat.is24HourFormat(context)
    private val clock = pattern(if (hour24) "Hm" else "hma")
    private val hours = pattern(if (hour24) "Hm" else "ha")
    private val dayAndMonth = pattern("MMMMd")
    private val withYear = pattern("MMMMdyyyy")
    private val shortDay = pattern("MMMd")

    private fun pattern(skeleton: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    private fun string(id: Int, vararg args: Any): String = ui.string(id, *args)

    fun number(n: Int): String = NumberFormat.getIntegerInstance(locale).format(n)

    /** "3 hr 12 min": to the nearest minute, and without the zero ones. */
    fun time(ms: Long): String {
        val min = (ms + StatsMath.MINUTE_MS / 2) / StatsMath.MINUTE_MS
        val h = (min / 60).toInt()
        val m = (min % 60).toInt()
        return when {
            min == 0L -> string(if (ms > 0) R.string.stats_under_minute else R.string.duration_min, 0)
            h == 0 -> string(R.string.duration_min, m)
            m == 0 -> string(R.string.stats_hours, number(h))
            else -> string(R.string.stats_hours_minutes, number(h), m)
        }
    }

    fun date(day: Long): String {
        val d = LocalDate.ofEpochDay(day)
        return (if (d.year == LocalDate.ofEpochDay(today).year) dayAndMonth else withYear).format(d)
    }

    /** "December 17 – 23". */
    fun range(from: Long, to: Long): String {
        val noon = StatsMath.DAY_MS / 2
        val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        return DateUtils.formatDateRange(context, Formatter(StringBuilder(), locale), from * StatsMath.DAY_MS + noon, to * StatsMath.DAY_MS + noon, flags, "UTC").toString()
    }

    /** "12 plays · 48 min". */
    fun playsAndTime(plays: Int, ms: Long): String = ui.plural(R.plurals.plays_times, plays, plays) + " · " + time(ms)

    /** How the period compares with the one before, or null when they are about the same. */
    fun change(s: ListenStats): String? {
        val c = s.change ?: return null
        val percent = percentChange(c)
        if (percent == 0) return null
        return when (s.period) {
            StatsPeriod.Week -> string(if (c > 1) R.string.stats_more_week else R.string.stats_less_week, percent)
            StatsPeriod.Month -> string(if (c > 1) R.string.stats_more_month else R.string.stats_less_month, percent)
            StatsPeriod.Year -> string(if (c > 1) R.string.stats_more_year else R.string.stats_less_year, percent)
            StatsPeriod.All -> null
        }
    }

    fun byHour(ms: List<Long>): List<ChartBar> = ms.mapIndexed { h, v ->
        val name = hours.format(LocalTime.of(h, 0))
        ChartBar(v, name, if (h % 6 == 0) name else "")
    }

    fun byWeekday(ms: List<Long>): List<ChartBar> = ms.mapIndexed { i, v ->
        val d = DayOfWeek.of(i + 1)
        ChartBar(v, d.getDisplayName(TextStyle.FULL_STANDALONE, locale), d.getDisplayName(TextStyle.SHORT_STANDALONE, locale))
    }

    /** What the chart over time counts by, for its title. */
    fun barsTitle(bars: List<StatsBar>): Int = when (span(bars)) {
        Span.Day -> R.string.stats_by_day
        Span.Month -> R.string.stats_by_month
        Span.Year -> R.string.stats_by_year
    }

    private enum class Span { Day, Month, Year }

    private fun span(bars: List<StatsBar>): Span {
        val longest = bars.maxOfOrNull { it.to - it.from + 1 } ?: 1
        return if (longest <= 1) Span.Day else if (longest <= 31) Span.Month else Span.Year
    }

    fun overTime(bars: List<StatsBar>): List<ChartBar> {
        val span = span(bars)
        val month = pattern("LLLLyyyy")
        return bars.mapIndexed { i, b ->
            val d = LocalDate.ofEpochDay(b.from)
            when (span) {
                Span.Day -> if (bars.size <= 7) {
                    ChartBar(b.heardMs, "${d.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale)}, ${dayAndMonth.format(d)}", d.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale))
                } else {
                    // A date a week, counted back from today.
                    ChartBar(b.heardMs, dayAndMonth.format(d), if ((bars.size - 1 - i) % 7 == 0) shortDay.format(d) else "")
                }
                Span.Month -> ChartBar(b.heardMs, month.format(d), d.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale))
                Span.Year -> ChartBar(b.heardMs, d.year.toString(), d.year.toString())
            }
        }
    }

    private fun percent(share: Double): Int = Math.round(share * 100).toInt()

    private fun times(ratio: Double): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(ratio)

    fun of(i: Insight): InsightWords = when (i) {
        is Insight.SongOfTheDay -> InsightWords(
            Icons.Repeat, string(R.string.ins_song_day),
            if (i.inARow >= 3) string(R.string.ins_song_day_row, i.song.title, i.plays, date(i.day), i.inARow) else string(R.string.ins_song_day_body, i.song.title, i.plays, date(i.day)),
            song = i.song,
        )
        is Insight.Comeback -> InsightWords(Icons.Refresh, string(R.string.ins_comeback), string(R.string.ins_comeback_body, i.song.title, i.daysAway, i.playsSince), song = i.song)
        is Insight.TopSongFound -> InsightWords(Icons.Heart, string(R.string.ins_found), string(R.string.ins_found_body, i.song.title, date(i.firstDay), i.playsSince), song = i.song)
        is Insight.SongStreak -> InsightWords(Icons.Fill, string(R.string.ins_song_streak), string(R.string.ins_song_streak_body, i.song.title, i.days), song = i.song)
        is Insight.LoveHate -> InsightWords(Icons.SkipForward, string(R.string.ins_love_hate), string(R.string.ins_love_hate_body, i.song.title, i.skips, i.plays), song = i.song)
        is Insight.AlwaysFinish -> InsightWords(Icons.CircleCheck, string(R.string.ins_finish), string(R.string.ins_finish_body, i.artist.name, percent(i.finished)), artist = i.artist)
        is Insight.Weekends -> if (i.ratio >= 1) {
            InsightWords(Icons.Headphones, string(R.string.ins_weekends), string(R.string.ins_weekends_body, times(i.ratio)))
        } else {
            InsightWords(Icons.Headphones, string(R.string.ins_weekdays), string(R.string.ins_weekdays_body, times(1 / i.ratio)))
        }
        is Insight.BiggestDay -> InsightWords(Icons.Stats, string(R.string.ins_big_day), string(R.string.ins_big_day_body, time(i.heardMs), date(i.day)))
        is Insight.LongestSession -> InsightWords(Icons.History, string(R.string.ins_session), string(R.string.ins_session_body, time(i.heardMs), date(i.day)))
        is Insight.LateNights -> InsightWords(Icons.Moon, string(R.string.ins_late), string(R.string.ins_late_body, i.nights, clock.format(LocalTime.of(i.latestMinute / 60, i.latestMinute % 60))))
        is Insight.NightArtist -> InsightWords(Icons.Moon, string(R.string.ins_night), string(R.string.ins_night_body, i.artist.name, percent(i.share)), artist = i.artist)
        is Insight.NewToYou -> InsightWords(
            Icons.Plus, string(R.string.ins_new),
            string(R.string.ins_new_body, percent(i.share)) + if (i.newArtists > 0) ", " + ui.plural(R.plurals.ins_new_artists, i.newArtists, i.newArtists) else "",
        )
        is Insight.BestFind -> InsightWords(Icons.User, string(R.string.ins_find), string(R.string.ins_find_body, i.artist.name, date(i.firstDay), i.plays), artist = i.artist)
    }
}

@Composable
internal fun rememberStatsWords(today: Long): StatsWords {
    val ui = LocalUi.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(ui, context, locale, today) { StatsWords(ui, context, locale, today) }
}
