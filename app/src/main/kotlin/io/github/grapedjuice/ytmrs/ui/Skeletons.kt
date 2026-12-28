package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R

/**
 * What stands in a page's place while it loads: blocks where its things will be, in the page's
 * own layout, so nothing moves when they arrive. They pulse slowly, together; with Reduce motion
 * they are still. Read out as "Loading".
 */
@Composable
internal fun Skeleton(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val label = stringResource(R.string.loading)
    Column(modifier.fillMaxWidth().pulse().clearAndSetSemantics { contentDescription = label }, content = content)
}

/** The skeleton's pulse: read as it is drawn, so a frame of it lays out nothing. */
@Composable
internal fun Modifier.pulse(): Modifier {
    val motion = LocalMotion.current
    if (motion.still) return this
    val a = rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.55f, 1f, infiniteRepeatable(tween(motion.move(1200).coerceAtLeast(300), easing = EaseInOut), RepeatMode.Reverse), label = "pulse",
    )
    return graphicsLayer {
        alpha = a.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** One block of a skeleton. */
@Composable
internal fun Bone(modifier: Modifier, shape: Shape = Ytm.corners.thumb(8)) = Box(modifier.background(if (LocalSpec.current.style == LookStyle.Material) Ytm.placeholder else Ytm.ov2, shape))

/** How wide the two lines of each row are, of the row: uneven, so they read as titles. */
private val TITLES = floatArrayOf(0.68f, 0.46f, 0.58f, 0.74f, 0.52f)
private val LINES = floatArrayOf(0.34f, 0.44f, 0.27f, 0.38f, 0.31f)

/** A title and the line under it, as the [i]th row has them. */
@Composable
internal fun LineBones(i: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Bone(Modifier.fillMaxWidth(TITLES[i % TITLES.size]).height(12.dp))
        Spacer(Modifier.height(7.dp))
        Bone(Modifier.fillMaxWidth(LINES[i % LINES.size]).height(10.dp))
    }
}

/** [rows] rows [height] tall with a [lead] wide cover (of [shape]), as song rows and the Library's are. */
@Composable
internal fun RowBones(rows: Int, height: Dp = 64.dp, lead: Dp = 48.dp, shape: Shape = Ytm.corners.thumb(12)) {
    repeat(rows) { i ->
        Row(Modifier.fillMaxWidth().height(height).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Bone(Modifier.size(lead), shape)
            Spacer(Modifier.width(12.dp))
            LineBones(i, Modifier.weight(1f))
        }
    }
}

/** [rows] song rows led by their number, as an album's and an artist's top songs are. */
@Composable
internal fun NumberedBones(rows: Int) {
    repeat(rows) { i ->
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { Bone(Modifier.size(12.dp)) }
            Spacer(Modifier.width(12.dp))
            LineBones(i, Modifier.weight(1f))
        }
    }
}

/** A heading as tall as [SectionTitle], [share] of the row wide. */
@Composable
internal fun TitleBone(modifier: Modifier = Modifier, share: Float = 0.4f) {
    Box(modifier.fillMaxWidth().height(32.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
        Bone(Modifier.fillMaxWidth(share).height(20.dp))
    }
}

/** A row of [CardItem]s ([lines]: with a title and a line under each), the last one past the edge as the row's is. */
@Composable
internal fun CardBones(width: Dp = 144.dp, height: Dp = width, round: Boolean = false, lines: Boolean = true) {
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(4) { i ->
                Column(Modifier.width(width), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
                    Bone(Modifier.size(width, height), if (round) CircleShape else Ytm.corners.card(20))
                    if (lines) {
                        Spacer(Modifier.height(13.dp))
                        Bone(Modifier.fillMaxWidth(TITLES[i % TITLES.size] + 0.1f).height(12.dp))
                        Spacer(Modifier.height(7.dp))
                        Bone(Modifier.fillMaxWidth(LINES[i % LINES.size] + 0.1f).height(10.dp))
                    }
                }
            }
        }
    }
}

/** Two columns of square tiles, as the Library's grid and the pages of cards have them. */
@Composable
internal fun GridBones(rows: Int = 3, round: Boolean = false) {
    repeat(rows) { r ->
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) { c ->
                Column(Modifier.weight(1f)) {
                    Bone(Modifier.fillMaxWidth().aspectRatio(1f), if (round) CircleShape else Ytm.corners.card(20))
                    Spacer(Modifier.height(13.dp))
                    LineBones(r * 2 + c)
                }
            }
        }
    }
}

/**
 * A skeleton as an item of its page's list, for the list to take out once the page is there: its
 * gray fades out where it stood, under what comes in ([rememberArrival]).
 */
internal fun LazyListScope.skeletonItem(key: Any = "loading", skeleton: @Composable () -> Unit) = item(key = key) {
    Box(Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = LocalMotion.current.fadeTween<Float>(280, EaseOut))) { skeleton() }
}

/**
 * The entrance of what a skeleton stood for: [Entrance.Page], once, when [ready] turns true on
 * a page that showed its skeleton. What was there when the page opened just shows, and coming
 * back to the page plays nothing.
 */
@Composable
internal fun rememberArrival(ready: Boolean, by: Entrance = Entrance.Page): Cascade {
    val waited = rememberSaveable { !ready }
    return rememberCascade(if (ready && waited) true else null, by)
}

/** How many of a page's rows rise in: about a tall screen's worth. The rest are not on screen yet. */
private const val ARRIVING_ROWS = 14

/** Row [i] of a page that comes in with [arrival]; null for one that is just there. */
internal fun Modifier.arrive(arrival: Cascade?, i: Int): Modifier = if (arrival != null && i < ARRIVING_ROWS) cascade(arrival, i) else this

/** A skeleton that fades out before what it stood for comes in. */
@Stable
internal class StandIn {
    /** From the first moment of loading until it has faded out. */
    var showing by mutableStateOf(false)
        internal set
    val alpha = Animatable(1f)
}

@Composable
internal fun rememberStandIn(loading: Boolean): StandIn {
    val motion by rememberUpdatedState(LocalMotion.current)
    val s = remember { StandIn() }
    if (loading) s.showing = true
    LaunchedEffect(loading) {
        if (loading) {
            s.alpha.snapTo(1f)
        } else if (s.showing) {
            s.alpha.animateTo(0f, motion.fadeTween(160, EaseOut))
            s.showing = false
        }
    }
    return s
}

/** Search's results: rows under the chips, whichever kind is on its way. */
@Composable
internal fun SearchSkeleton(standIn: StandIn) = Skeleton(Modifier.graphicsLayer { alpha = standIn.alpha.value }) { RowBones(6) }

/** An album's songs ([numbered]), or a playlist's, under the page's header. */
@Composable
internal fun SongsSkeleton(numbered: Boolean) = Skeleton { if (numbered) NumberedBones(6) else RowBones(6) }

/** An artist's page under the photo: the latest release, a column of Top songs, then a row of cards. */
@Composable
internal fun ArtistSkeleton() = Skeleton {
    Bone(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp).fillMaxWidth().height(124.dp), Ytm.corners.panel(24))
    TitleBone(Modifier.padding(top = 28.dp, bottom = 10.dp))
    RowBones(TOP_COLUMN, height = 58.dp)
    TitleBone(Modifier.padding(top = 24.dp, bottom = 10.dp), share = 0.28f)
    CardBones()
}

/** Search's Moods & genres: the heading, the group's name and its first eight tiles. */
@Composable
internal fun MoodsSkeleton() = Skeleton {
    TitleBone(Modifier.padding(top = 16.dp, bottom = 10.dp), share = 0.46f)
    Bone(Modifier.padding(start = 16.dp, top = 7.dp, bottom = 11.dp).size(width = 110.dp, height = 10.dp))
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) { Bone(Modifier.weight(1f).height(76.dp), Ytm.corners.thumb(14)) }
            }
        }
    }
}

/** Search's row of charts. */
@Composable
internal fun ChartRowSkeleton() = Skeleton {
    TitleBone(Modifier.padding(top = 10.dp, bottom = 10.dp), share = 0.26f)
    CardBones(150.dp, lines = false)
}

/** [shelves] rows of cards under their headings, as the pages behind a mood or a More have them. */
@Composable
internal fun ShelvesSkeleton(shelves: Int = 3, top: Dp = 24.dp) = Skeleton {
    repeat(shelves) { i ->
        TitleBone(Modifier.padding(top = if (i == 0) top else 24.dp, bottom = 10.dp), share = if (i % 2 == 0) 0.42f else 0.3f)
        CardBones()
    }
}

/** A page of cards in two columns. */
@Composable
internal fun GridSkeleton(rows: Int = 3) = Skeleton { GridBones(rows) }

/** The charts: their playlists, then the top songs. */
@Composable
internal fun ChartsSkeleton() = Skeleton {
    CardBones()
    TitleBone(Modifier.padding(top = 24.dp, bottom = 10.dp))
    NumberedBones(6)
}

/** History: two days and their songs. */
@Composable
internal fun HistorySkeleton() = Skeleton {
    TitleBone(Modifier.padding(top = 14.dp, bottom = 6.dp), share = 0.2f)
    RowBones(4)
    TitleBone(Modifier.padding(top = 14.dp, bottom = 6.dp), share = 0.28f)
    RowBones(4)
}

/** A rounded box of a page, with the shape of what is in it; under a small heading when it is [titled], as the groups of Settings are. */
@Composable
internal fun PanelBones(titled: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    if (titled) Bone(Modifier.padding(start = 22.dp, top = 4.dp, bottom = 11.dp).size(width = 92.dp, height = 9.dp))
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().background(Ytm.surface, Ytm.corners.panel(24)).padding(14.dp),
        content = content,
    )
}

/** The Library's lists: songs ([songs]), rows with larger covers, or the [grid]; [round] for artists. */
@Composable
internal fun LibrarySkeleton(songs: Boolean, grid: Boolean, round: Boolean) = Skeleton {
    when {
        songs -> RowBones(7)
        grid -> GridBones(round = round)
        else -> RowBones(6, height = 72.dp, lead = 56.dp, shape = if (round) CircleShape else Ytm.corners.thumb(14))
    }
}
