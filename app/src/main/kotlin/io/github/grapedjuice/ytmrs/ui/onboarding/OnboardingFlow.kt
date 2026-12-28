package io.github.grapedjuice.ytmrs.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.Cover
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.blockPointers
import io.github.grapedjuice.ytmrs.ui.lines
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** A fixed curated track featured on the Showcase page so new listeners can try Hear immediately. */
internal data class ShowcaseSong(
    val id: String,
    val title: String,
    val artist: String,
    val accent: Color,
) {
    val query: String get() = "$title $artist"
}

/** Curated showcase songs played via YouTube Music (ad-free) when tapped on the Showcase page. */
internal val SHOWCASE_SONGS = listOf(
    ShowcaseSong("blinding_lights", "Blinding Lights", "The Weeknd", Color(0xFFFF3048)),
    ShowcaseSong("midnight_city", "Midnight City", "M83", Color(0xFF7B61FF)),
    ShowcaseSong("levitating", "Levitating", "Dua Lipa", Color(0xFFFF5CA8)),
    ShowcaseSong("starboy", "Starboy", "The Weeknd", Color(0xFF2EA8FF)),
)

private val BaseObsidian = Color(0xFF0C0A0E)
private val HearRed = Color(0xFFFF2D37)
private val CardSurface = Color.White.copy(alpha = 0.06f)
private val CardBorder = Color.White.copy(alpha = 0.11f)
private val MutedText = Color(0xFFB5B0BD)

/**
 * Two-page onboarding experience:
 * 1. Get started — Hear branding, ad-free positioning, and CTA.
 * 2. Showcase — explains ad-free anywhere/anytime listening, lets the user play fixed songs live,
 *    and offers an Import from Spotify button plus Start listening.
 */
@Composable
internal fun OnboardingFlow(
    playerState: PlayerState,
    resolveTrack: suspend (ShowcaseSong) -> Track?,
    onPlayTrack: (Track) -> Unit,
    onTogglePlayPause: () -> Unit,
    onImportSpotify: () -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit,
) {
    val pager = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val resolved = remember { mutableStateMapOf<String, Track>() }
    var loadingId by remember { mutableStateOf<String?>(null) }
    val offlineMsg = stringResource(R.string.onboarding_track_offline)

    // Warm up the showcase tracks once the user reaches the Showcase page.
    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage != 1) return@LaunchedEffect
        val missing = SHOWCASE_SONGS.filter { it.id !in resolved }
        if (missing.isEmpty()) return@LaunchedEffect
        coroutineScope {
            missing.map { song ->
                async {
                    try {
                        resolveTrack(song)?.let { resolved[song.id] = it }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Leave placeholder; tapping retries live.
                    }
                }
            }.awaitAll()
        }
    }

    val onSongClick: (ShowcaseSong) -> Unit = { song ->
        val track = resolved[song.id]
        when {
            track != null && playerState.mediaId == track.id -> onTogglePlayPause()
            track != null -> onPlayTrack(track)
            loadingId == song.id -> Unit
            else -> scope.launch {
                loadingId = song.id
                try {
                    val found = resolveTrack(song)
                    if (found != null) {
                        resolved[song.id] = found
                        onPlayTrack(found)
                    } else {
                        onError(offlineMsg)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onError(offlineMsg)
                } finally {
                    if (loadingId == song.id) loadingId = null
                }
            }
        }
    }

    BackHandler(enabled = pager.currentPage > 0) {
        scope.launch { pager.animateScrollToPage(0) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(BaseObsidian)
            .blockPointers(),
    ) {
        AmbientBackdrop(page = pager.currentPage)

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            TopBar(
                page = pager.currentPage,
                onSkip = onDone,
            )
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { page ->
                if (page == 0) {
                    GetStartedPage(
                        onNext = { scope.launch { pager.animateScrollToPage(1) } },
                    )
                } else {
                    ShowcasePage(
                        playerState = playerState,
                        resolved = resolved,
                        loadingId = loadingId,
                        onSongClick = onSongClick,
                        onImportSpotify = onImportSpotify,
                        onStartListening = onDone,
                    )
                }
            }
        }
    }
}

@Composable
private fun AmbientBackdrop(page: Int) {
    val still = LocalMotion.current.still
    val drift = if (still) {
        0f
    } else {
        rememberInfiniteTransition(label = "onboardingGlow").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(7000, easing = EaseInOut), RepeatMode.Reverse),
            label = "drift",
        ).value
    }
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val primary = if (page == 0) HearRed else HearRed
                val secondary = if (page == 0) Color(0xFF4C2BFF) else Color(0xFF1DB954)
                val topCenter = Offset(size.width * (0.3f + 0.35f * drift), size.height * (0.18f + 0.06f * drift))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.28f), Color.Transparent),
                        center = topCenter,
                        radius = size.width * 0.9f,
                    ),
                    radius = size.width * 0.9f,
                    center = topCenter,
                )
                val bottomCenter = Offset(size.width * (0.85f - 0.3f * drift), size.height * 0.84f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(secondary.copy(alpha = if (page == 0) 0.14f else 0.18f), Color.Transparent),
                        center = bottomCenter,
                        radius = size.width * 0.85f,
                    ),
                    radius = size.width * 0.85f,
                    center = bottomCenter,
                )
            },
    )
}

@Composable
private fun TopBar(page: Int, onSkip: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.onboarding_brand),
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.18.em,
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(2) { i ->
                val active = i == page
                val width by animateDpAsState(if (active) 22.dp else 7.dp, tween(220), label = "dotW")
                Box(
                    Modifier
                        .height(7.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(if (active) HearRed else Color.White.copy(alpha = 0.26f)),
                )
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier
                    .minTouchTarget()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSkip)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.onboarding_skip),
                    color = MutedText,
                    style = tight(14.sp, FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
private fun GetStartedPage(onNext: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))

        // Hear mark emblem with subtle halo
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(152.dp)
                    .clip(RoundedCornerShape(42.dp))
                    .background(
                        Brush.radialGradient(
                            colors = listOf(HearRed.copy(alpha = 0.34f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                Modifier
                    .size(116.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF1D1821), Color(0xFF100D13)),
                        ),
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(30.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_hear_mark_mono),
                    contentDescription = stringResource(R.string.app_name),
                    tint = Color.White,
                    modifier = Modifier.size(66.dp),
                )
            }
        }

        Spacer(Modifier.height(34.dp))

        Text(
            text = stringResource(R.string.onboarding_welcome_title),
            color = Color.White,
            fontSize = 36.sp,
            lineHeight = 1.08.em,
            letterSpacing = (-0.04).em,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(14.dp))

        Text(
            text = stringResource(R.string.onboarding_welcome_body),
            color = MutedText,
            style = lines(16.sp, FontWeight.Normal),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        )

        Spacer(Modifier.height(24.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FeaturePill(stringResource(R.string.onboarding_pill_adfree))
            FeaturePill(stringResource(R.string.onboarding_pill_background))
            FeaturePill(stringResource(R.string.onboarding_pill_offline))
        }

        Spacer(Modifier.weight(1.3f))

        PrimaryButton(
            label = stringResource(R.string.onboarding_get_started),
            icon = null,
            trailingIcon = Icons.ChevronRight,
            background = HearRed,
            contentColor = Color.White,
            onClick = onNext,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ShowcasePage(
    playerState: PlayerState,
    resolved: Map<String, Track>,
    loadingId: String?,
    onSongClick: (ShowcaseSong) -> Unit,
    onImportSpotify: () -> Unit,
    onStartListening: () -> Unit,
) {
    val activeShowcase = SHOWCASE_SONGS.firstOrNull { song ->
        val t = resolved[song.id]
        t != null && t.id == playerState.mediaId
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.onboarding_showcase_title),
                color = Color.White,
                fontSize = 30.sp,
                lineHeight = 1.1.em,
                letterSpacing = (-0.035).em,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.onboarding_showcase_body),
                color = MutedText,
                style = lines(14.5.sp, FontWeight.Normal),
            )

            Spacer(Modifier.height(18.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ValueRow(
                    icon = Icons.Ban,
                    tint = HearRed,
                    title = stringResource(R.string.onboarding_feat_ads_title),
                    body = stringResource(R.string.onboarding_feat_ads_body),
                )
                ValueRow(
                    icon = Icons.Headphones,
                    tint = Color(0xFF4FA8FF),
                    title = stringResource(R.string.onboarding_feat_anywhere_title),
                    body = stringResource(R.string.onboarding_feat_anywhere_body),
                )
                ValueRow(
                    icon = Icons.ListMusic,
                    tint = Color(0xFF1DB954),
                    title = stringResource(R.string.onboarding_feat_spotify_title),
                    body = stringResource(R.string.onboarding_feat_spotify_body),
                )
            }

            Spacer(Modifier.height(22.dp))

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.onboarding_try_heading),
                    color = MutedText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.12.em,
                    modifier = Modifier.weight(1f),
                )
                AnimatedVisibility(
                    visible = activeShowcase != null && playerState.playWhenReady,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_now_playing, activeShowcase?.title.orEmpty()),
                        color = HearRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SHOWCASE_SONGS.forEach { song ->
                    val track = resolved[song.id]
                    val isCurrent = track != null && track.id == playerState.mediaId
                    val isPlaying = isCurrent && playerState.playWhenReady
                    ShowcaseSongRow(
                        song = song,
                        track = track,
                        isCurrent = isCurrent,
                        isPlaying = isPlaying,
                        isLoading = loadingId == song.id,
                        onClick = { onSongClick(song) },
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }

        // Pinned bottom CTAs
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, BaseObsidian.copy(alpha = 0.92f), BaseObsidian),
                    ),
                )
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PrimaryButton(
                label = stringResource(R.string.onboarding_import_spotify),
                icon = Icons.Link,
                trailingIcon = null,
                background = Color(0xFF1DB954),
                contentColor = Color(0xFF0A140D),
                onClick = onImportSpotify,
            )
            PrimaryButton(
                label = stringResource(R.string.onboarding_start_listening),
                icon = null,
                trailingIcon = Icons.ChevronRight,
                background = Color.White,
                contentColor = BaseObsidian,
                onClick = onStartListening,
            )
        }
    }
}

@Composable
private fun FeaturePill(text: String) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.9f),
            style = tight(12.5.sp, FontWeight.SemiBold),
        )
    }
}

@Composable
private fun ValueRow(icon: ImageVector, tint: Color, title: String, body: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, style = tight(14.5.sp, FontWeight.Bold))
            Spacer(Modifier.height(2.dp))
            Text(body, color = MutedText, fontSize = 12.5.sp, lineHeight = 1.3.em)
        }
    }
}

@Composable
private fun ShowcaseSongRow(
    song: ShowcaseSong,
    track: Track?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val bg = if (isCurrent) song.accent.copy(alpha = 0.16f) else CardSurface
    val borderColor = if (isCurrent) song.accent.copy(alpha = 0.65f) else CardBorder
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (track != null && track.thumbs.isNotEmpty()) {
            Cover(track.thumbs, 48.dp, Modifier.size(48.dp), RoundedCornerShape(10.dp))
        } else {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(song.accent.copy(alpha = 0.8f), song.accent.copy(alpha = 0.35f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Disc, contentDescription = null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(22.dp))
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = track?.title ?: song.title,
                color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.95f),
                style = tight(15.sp, FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = track?.artistLine?.takeIf { it.isNotBlank() } ?: song.artist,
                color = MutedText,
                style = tight(13.sp, FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isPlaying) {
            PlayingBars(song.accent, Modifier.padding(end = 10.dp))
        }

        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (isCurrent) song.accent else Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isLoading -> CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                isPlaying -> Icon(
                    Icons.PauseSolid,
                    contentDescription = stringResource(R.string.pause),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                else -> Icon(
                    Icons.PlaySolid,
                    contentDescription = stringResource(R.string.play),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun PlayingBars(color: Color, modifier: Modifier = Modifier) {
    val still = LocalMotion.current.still
    val t = if (still) {
        0.6f
    } else {
        rememberInfiniteTransition(label = "bars").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        ).value
    }
    Row(
        modifier = modifier.height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(0.0f, 0.33f, 0.66f).forEach { offset ->
            val phase = (t + offset) % 1f
            val h = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
            Box(
                Modifier
                    .width(3.dp)
                    .height((5f + 11f * h).dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

@Composable
private fun PrimaryButton(
    label: String,
    icon: ImageVector?,
    trailingIcon: ImageVector?,
    background: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = contentColor, style = tight(15.5.sp, FontWeight.Bold))
        if (trailingIcon != null) {
            Spacer(Modifier.width(6.dp))
            Icon(trailingIcon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
        }
    }
}
