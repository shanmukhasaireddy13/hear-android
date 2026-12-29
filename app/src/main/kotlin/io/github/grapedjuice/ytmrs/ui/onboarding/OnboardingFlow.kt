package io.github.grapedjuice.ytmrs.ui.onboarding

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.random.Random

/** A fixed curated track featured on the Showcase screen so new listeners can try Hear immediately. */
internal data class ShowcaseSong(
    val id: String,
    val title: String,
    val artist: String,
) {
    val query: String get() = "$title $artist"
}

/** Curated showcase songs played ad-free via YouTube Music when tapped. */
internal val SHOWCASE_SONGS = listOf(
    ShowcaseSong("blinding_lights", "Blinding Lights", "The Weeknd"),
    ShowcaseSong("midnight_city", "Midnight City", "M83"),
    ShowcaseSong("levitating", "Levitating", "Dua Lipa"),
    ShowcaseSong("starboy", "Starboy", "The Weeknd"),
)

private val CanvasBlack = Color(0xFF0A0A0C)
private val CardFill = Color(0xFF141418)
private val CardHairline = Color.White.copy(alpha = 0.08f)
private val DividerLine = Color.White.copy(alpha = 0.08f)
private val FocalRed = Color(0xFFD6303E)
private val SubheadText = Color.White.copy(alpha = 0.65f)
private val MetaText = Color.White.copy(alpha = 0.46f)
private val ButtonRadius = RoundedCornerShape(14.dp)

/**
 * Two-step editorial onboarding:
 * 1. Welcome — bottom-weighted, left-aligned layout with a cropped Now Playing preview melting
 *    into deep charcoal with subtle film grain and a single decisive CTA.
 * 2. Setup / Try Hear — real interactive sample playback (triggers notification permission on first
 *    play) plus Import from Spotify and Start listening.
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
    var step by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val resolved = remember { mutableStateMapOf<String, Track>() }
    var loadingId by remember { mutableStateOf<String?>(null) }
    val offlineMsg = stringResource(R.string.onboarding_track_offline)
    val grainBrush = remember { filmGrainBrush() }

    // Warm up the showcase tracks once the user moves into the live sample step.
    LaunchedEffect(step) {
        if (step != 1) return@LaunchedEffect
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

    BackHandler(enabled = step > 0) { step = 0 }

    Box(
        Modifier
            .fillMaxSize()
            .background(CanvasBlack)
            .drawBehind {
                // Single subtle focal glow strictly behind the hero preview on the welcome screen.
                if (step == 0) {
                    val center = Offset(size.width * 0.56f, size.height * 0.28f)
                    val radius = size.width * 0.78f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(FocalRed.copy(alpha = 0.14f), Color.Transparent),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
                // Subtle ~2.5% monochromatic film grain to eliminate dark gradient banding.
                drawRect(brush = grainBrush)
            }
            .blockPointers(),
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = targetState > initialState
                (fadeIn(tween(260)) + slideInHorizontally(tween(280)) { if (forward) it / 8 else -it / 8 })
                    .togetherWith(fadeOut(tween(200)) + slideOutHorizontally(tween(240)) { if (forward) -it / 8 else it / 8 })
            },
            label = "onboardingStep",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            if (current == 0) {
                WelcomeScreen(onGetStarted = { step = 1 })
            } else {
                ShowcaseScreen(
                    playerState = playerState,
                    resolved = resolved,
                    loadingId = loadingId,
                    onBack = { step = 0 },
                    onSkip = onDone,
                    onSongClick = onSongClick,
                    onImportSpotify = onImportSpotify,
                    onStartListening = onDone,
                )
            }
        }
    }
}

@Composable
private fun WelcomeScreen(onGetStarted: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        // Hero region owns the upper ~60% of the screen and melts cleanly into #0A0A0C.
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.64f)
                .align(Alignment.TopCenter),
        ) {
            PlayerHeroMockup(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 48.dp),
            )
            // Seamless vertical fade into the base charcoal surface.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to CanvasBlack.copy(alpha = 0.25f),
                            0.22f to Color.Transparent,
                            0.58f to Color.Transparent,
                            0.84f to CanvasBlack.copy(alpha = 0.88f),
                            1.0f to CanvasBlack,
                        ),
                    ),
            )
        }

        // Plain wordmark in the top-left: no box, no glyph, no carousel dots, no Skip clutter.
        Text(
            text = stringResource(R.string.onboarding_brand),
            color = Color.White.copy(alpha = 0.82f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.18.em,
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 24.dp, top = 18.dp)
                .align(Alignment.TopStart),
        )

        // Bottom-weighted, left-aligned editorial stack.
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = stringResource(R.string.onboarding_welcome_title),
                color = Color.White,
                fontSize = 35.sp,
                lineHeight = 1.06.em,
                letterSpacing = (-0.03).em,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.onboarding_welcome_body),
                color = SubheadText,
                style = lines(15.sp, FontWeight.Normal),
                modifier = Modifier.padding(end = 16.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.onboarding_welcome_meta),
                color = MetaText,
                style = tight(12.5.sp, FontWeight.Medium),
            )
            Spacer(Modifier.height(26.dp))
            ActionButton(
                label = stringResource(R.string.onboarding_get_started),
                background = Color.White,
                contentColor = CanvasBlack,
                onClick = onGetStarted,
            )
        }
    }
}

/** Cropped product mockup of Hear's Now Playing card sitting directly on the welcome canvas. */
@Composable
private fun PlayerHeroMockup(modifier: Modifier = Modifier) {
    val still = LocalMotion.current.still
    val progress = if (still) {
        0.38f
    } else {
        rememberInfiniteTransition(label = "mockupProgress").animateFloat(
            initialValue = 0.28f,
            targetValue = 0.56f,
            animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse),
            label = "prog",
        ).value
    }

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        // Quiet secondary card peeking behind to suggest a real queue/library.
        Box(
            Modifier
                .width(268.dp)
                .height(340.dp)
                .offset(x = (-34).dp, y = 26.dp)
                .rotate(-8f)
                .alpha(0.38f)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF101014))
                .border(1.dp, CardHairline, RoundedCornerShape(26.dp)),
        )

        // Primary foreground Now Playing card.
        Column(
            Modifier
                .width(292.dp)
                .offset(x = 18.dp, y = 4.dp)
                .rotate(-3f)
                .clip(RoundedCornerShape(26.dp))
                .background(CardFill)
                .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(26.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(
                    Icons.ChevronDown,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.onboarding_preview_source),
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.16.em,
                )
                Spacer(Modifier.size(18.dp))
            }

            Spacer(Modifier.height(14.dp))

            // Editorial geometric record sleeve artwork.
            VinylSleeveArt(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp)),
            )

            Spacer(Modifier.height(16.dp))

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.onboarding_preview_title),
                        color = Color.White,
                        style = tight(18.sp, FontWeight.Bold, (-0.02).em),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.onboarding_preview_artist),
                        color = Color.White.copy(alpha = 0.56f),
                        style = tight(13.sp, FontWeight.Normal),
                        maxLines = 1,
                    )
                }
                Icon(
                    Icons.HeartFilled,
                    contentDescription = null,
                    tint = FocalRed,
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(Modifier.height(14.dp))

            // Crisp progress bar.
            Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.CenterStart) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                )
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                    drawCircle(
                        color = Color.White,
                        radius = 4.dp.toPx(),
                        center = Offset(size.width * progress, size.height / 2f),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("1:24", color = Color.White.copy(alpha = 0.42f), fontSize = 10.sp)
                Text("4:03", color = Color.White.copy(alpha = 0.42f), fontSize = 10.sp)
            }

            Spacer(Modifier.height(12.dp))

            // Transport row using Hear's real vector icons.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(Icons.ShuffleL, contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(16.dp))
                Icon(Icons.SkipBack, contentDescription = null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(22.dp))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.PauseSolid, contentDescription = null, tint = CanvasBlack, modifier = Modifier.size(20.dp))
                }
                Icon(Icons.SkipForward, contentDescription = null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(22.dp))
                Icon(Icons.Repeat, contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Minimalist dark vinyl sleeve artwork drawn procedurally so it stays crisp on every density. */
@Composable
private fun VinylSleeveArt(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF2B1419), Color(0xFF161318), Color(0xFF0E0E12)),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        // Subtle architectural horizon glow.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFCE2E3B).copy(alpha = 0.55f), Color.Transparent),
                center = Offset(size.width * 0.68f, size.height * 0.34f),
                radius = size.width * 0.62f,
            ),
            radius = size.width * 0.62f,
            center = Offset(size.width * 0.68f, size.height * 0.34f),
        )
        // Crisp minimalist vinyl groove arcs.
        val center = Offset(size.width * 0.5f, size.height * 0.58f)
        for (i in 1..6) {
            drawCircle(
                color = Color.White.copy(alpha = 0.055f),
                radius = size.width * (0.14f + i * 0.058f),
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        // Vinyl center label.
        drawCircle(color = Color(0xFF0E0E12), radius = size.width * 0.12f, center = center)
        drawCircle(color = Color(0xFFD6303E).copy(alpha = 0.85f), radius = size.width * 0.055f, center = center)
        drawCircle(color = Color(0xFF0E0E12), radius = size.width * 0.016f, center = center)
        // Subtle matte frame edge.
        drawRoundRect(
            color = Color.White.copy(alpha = 0.07f),
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(16.dp.toPx()),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@Composable
private fun ShowcaseScreen(
    playerState: PlayerState,
    resolved: Map<String, Track>,
    loadingId: String?,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onSongClick: (ShowcaseSong) -> Unit,
    onImportSpotify: () -> Unit,
    onStartListening: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Minimal top row: back arrow and quiet Skip.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier
                    .minTouchTarget()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.ArrowLeft,
                    contentDescription = stringResource(R.string.onboarding_back),
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Box(
                Modifier
                    .minTouchTarget()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSkip)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.onboarding_skip),
                    color = MetaText,
                    style = tight(14.sp, FontWeight.Medium),
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.onboarding_showcase_title),
                color = Color.White,
                fontSize = 32.sp,
                lineHeight = 1.08.em,
                letterSpacing = (-0.03).em,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.onboarding_showcase_body),
                color = SubheadText,
                style = lines(15.sp, FontWeight.Normal),
            )

            Spacer(Modifier.height(30.dp))

            Text(
                text = stringResource(R.string.onboarding_try_heading),
                color = MetaText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.14.em,
            )
            Spacer(Modifier.height(10.dp))

            // Flat, hairline-divided editorial track list.
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(DividerLine))
            SHOWCASE_SONGS.forEach { song ->
                val track = resolved[song.id]
                val isCurrent = track != null && track.id == playerState.mediaId
                val isPlaying = isCurrent && playerState.playWhenReady
                ShowcaseTrackRow(
                    song = song,
                    track = track,
                    isCurrent = isCurrent,
                    isPlaying = isPlaying,
                    isLoading = loadingId == song.id,
                    onClick = { onSongClick(song) },
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(DividerLine))
            }

            Spacer(Modifier.height(24.dp))
        }

        // Bottom CTAs: calm 14dp corners, crisp white primary, quiet bordered secondary, no chevrons.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ActionButton(
                label = stringResource(R.string.onboarding_start_listening),
                background = Color.White,
                contentColor = CanvasBlack,
                onClick = onStartListening,
            )
            ActionButton(
                label = stringResource(R.string.onboarding_import_spotify),
                background = CardFill,
                contentColor = Color.White,
                borderColor = Color.White.copy(alpha = 0.14f),
                leadingIcon = Icons.Link,
                onClick = onImportSpotify,
            )
        }
    }
}

@Composable
private fun ShowcaseTrackRow(
    song: ShowcaseSong,
    track: Track?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (track != null && track.thumbs.isNotEmpty()) {
            Cover(track.thumbs, 48.dp, Modifier.size(48.dp), RoundedCornerShape(8.dp))
        } else {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1A1A1F)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Disc,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Spacer(Modifier.width(14.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = track?.title ?: song.title,
                color = if (isCurrent) FocalRed else Color.White,
                style = tight(15.5.sp, FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = track?.artistLine?.takeIf { it.isNotBlank() } ?: song.artist,
                color = SubheadText,
                style = tight(13.sp, FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isPlaying) {
            LevelBars(FocalRed, Modifier.padding(end = 14.dp))
        }

        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (isCurrent) Color.White.copy(alpha = 0.12f) else Color.Transparent),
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
                    tint = FocalRed,
                    modifier = Modifier.size(16.dp),
                )
                else -> Icon(
                    Icons.PlaySolid,
                    contentDescription = stringResource(R.string.play),
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun LevelBars(color: Color, modifier: Modifier = Modifier) {
    val still = LocalMotion.current.still
    val t = if (still) {
        0.55f
    } else {
        rememberInfiniteTransition(label = "bars").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        ).value
    }
    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(0.0f, 0.35f, 0.7f).forEach { offset ->
            val phase = (t + offset) % 1f
            val h = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
            Box(
                Modifier
                    .width(2.5.dp)
                    .height((4f + 10f * h).dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

@Composable
private fun ActionButton(
    label: String,
    background: Color,
    contentColor: Color,
    borderColor: Color? = null,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(ButtonRadius)
            .background(background)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, ButtonRadius) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = contentColor.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = contentColor, style = tight(15.5.sp, FontWeight.Bold, (-0.01).em))
    }
}

/** Generates a tiny tileable monochromatic noise texture (~2.7% alpha) to soften dark gradients. */
private fun filmGrainBrush(): ShaderBrush {
    val size = 128
    val pixels = IntArray(size * size)
    val rng = Random(42)
    for (i in pixels.indices) {
        val v = rng.nextInt(256)
        // ~2.7% alpha monochromatic grain (7/255).
        pixels[i] = (7 shl 24) or (v shl 16) or (v shl 8) or v
    }
    val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    return ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
}
