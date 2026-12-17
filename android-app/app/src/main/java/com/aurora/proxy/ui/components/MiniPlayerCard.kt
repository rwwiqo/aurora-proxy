package com.aurora.proxy.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.aurora.proxy.media.MediaPlayerState
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun MiniPlayerCard(
    state: MediaPlayerState,
    config: AuroraVisualConfig,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onGrantPermission: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onSeek: (Float) -> Unit = {},
    onExpand: (() -> Unit)? = null
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val islandMode = config.playerCompact
    var islandExpanded by remember(islandMode) { mutableStateOf(false) }

    LaunchedEffect(state.hasSession, state.needsPermission) {
        if (!state.hasSession || state.needsPermission) {
            islandExpanded = false
        }
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(state.hasSession, state.title, state.artist) {
        isScrubbing = false
    }

    val progressTarget = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = tween(durationMillis = 420, easing = LinearEasing),
        label = "playerProgress"
    )
    val displayedProgress = if (isScrubbing) scrubFraction else animatedProgress
    val displayedPositionMs = if (isScrubbing && state.durationMs > 0L) {
        (state.durationMs * scrubFraction).toLong().coerceIn(0L, state.durationMs)
    } else {
        state.positionMs
    }

    val isCollapsedPill = islandMode && !islandExpanded
    val layoutMode = when {
        isCollapsedPill -> 0
        islandMode && islandExpanded && state.hasSession && !state.needsPermission -> 1
        else -> 2
    }
    val animatedCorner by animateDpAsState(
        targetValue = if (isCollapsedPill) 26.dp else 20.dp,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
        label = "playerCorner"
    )
    val playBgColor by animateColorAsState(
        targetValue = palette.accent.copy(alpha = if (state.isPlaying) 0.30f else 0.16f),
        animationSpec = tween(260),
        label = "playBgColor"
    )
    val playBorderColor by animateColorAsState(
        targetValue = palette.accentGlow.copy(alpha = if (state.isPlaying) 0.62f else 0.38f),
        animationSpec = tween(260),
        label = "playBorderColor"
    )

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        LiquidGlassCard(
            shape = RoundedCornerShape(animatedCorner),
            rainbowHighlight = config.playerShowGlow && state.isPlaying,
            onClick = when {
                state.needsPermission -> onGrantPermission
                !state.hasSession -> onOpenPlayerSettings
                islandMode -> ({ islandExpanded = !islandExpanded })
                else -> onExpand
            }
        ) {
            AnimatedContent(
                targetState = layoutMode,
                contentAlignment = Alignment.Center,
                transitionSpec = {
                    (fadeIn(tween(240, delayMillis = 50)) +
                        scaleIn(tween(280, easing = AuroraMotion.smooth), initialScale = 0.96f))
                        .togetherWith(
                            fadeOut(tween(150)) +
                                scaleOut(tween(160), targetScale = 0.97f)
                        )
                        .using(
                            SizeTransform(clip = true) { _, _ ->
                                spring(dampingRatio = 0.88f, stiffness = 420f)
                            }
                        )
                },
                label = "playerLayoutMorph"
            ) { mode ->
                when (mode) {
                    0 -> {
                        Row(
                            modifier = Modifier
                                .widthIn(min = 190.dp, max = 300.dp)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (config.playerShowCover) {
                                CoverBox(
                                    state = state,
                                    size = 24.dp,
                                    corner = 12.dp
                                )
                            }
                            val pillText = when {
                                state.needsPermission -> strings.playerGrantAccess
                                !state.hasSession -> if (config.playerSource == "local" && config.playerLocalPath.isBlank()) {
                                    strings.playerNoFileSelected
                                } else strings.playerNothingPlaying
                                else -> state.title.ifBlank { strings.playerTitle }
                            }
                            AnimatedContent(
                                targetState = pillText,
                                transitionSpec = {
                                    fadeIn(tween(220)).togetherWith(fadeOut(tween(150)))
                                },
                                label = "pillTitleFade",
                                modifier = Modifier.weight(1f, fill = false)
                            ) { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    color = if (state.needsPermission) palette.accentGlow else palette.textPrimary,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            EqualizerBars(
                                isPlaying = state.isPlaying,
                                color = palette.accentGlow,
                                barCount = 5,
                                modifier = Modifier.size(width = 20.dp, height = 14.dp)
                            )
                        }
                    }

                    1 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (config.playerShowCover) {
                                    CoverBox(state = state, size = 42.dp, corner = 11.dp)
                                }
                                AnimatedContent(
                                    targetState = state.title to listOf(state.artist, state.sourceLabel)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    transitionSpec = {
                                        fadeIn(tween(260)).togetherWith(fadeOut(tween(160)))
                                    },
                                    label = "islandTrackFade",
                                    modifier = Modifier.weight(1f)
                                ) { (trackTitle, subtitle) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = trackTitle.ifBlank { strings.playerTitle },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            color = palette.textPrimary,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        if (subtitle.isNotBlank()) {
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.textSecondary
                                            )
                                        }
                                    }
                                }
                                EqualizerBars(
                                    isPlaying = state.isPlaying,
                                    color = palette.accentGlow,
                                    barCount = 6,
                                    modifier = Modifier.size(width = 24.dp, height = 16.dp)
                                )
                            }

                            AnimatedVisibility(
                                visible = config.playerShowProgress && state.durationMs > 0L,
                                enter = expandVertically(AuroraMotion.smoothTween(240)) + fadeIn(tween(200)),
                                exit = shrinkVertically(AuroraMotion.smoothTween(180)) + fadeOut(tween(150))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = formatDurationMs(displayedPositionMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                    PlayerSeekBar(
                                        progress = displayedProgress,
                                        isScrubbing = isScrubbing,
                                        trackHeight = 3.dp,
                                        touchHeight = 20.dp,
                                        onScrubStart = { frac ->
                                            isScrubbing = true
                                            scrubFraction = frac
                                        },
                                        onScrubChange = { frac ->
                                            scrubFraction = frac
                                        },
                                        onScrubEnd = { frac ->
                                            isScrubbing = false
                                            onSeek(frac)
                                        },
                                        onTapSeek = { frac ->
                                            onSeek(frac)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    val remaining = (state.durationMs - displayedPositionMs).coerceAtLeast(0L)
                                    Text(
                                        text = "-${formatDurationMs(remaining)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PlayerTransportButton(size = 34.dp, onClick = onPrevious) {
                                        SkipIcon(color = palette.accentGlow, forward = false, size = 15.dp)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(playBgColor)
                                            .border(1.dp, playBorderColor, CircleShape)
                                            .clickable(onClick = onPlayPause),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AnimatedContent(
                                            targetState = state.isPlaying,
                                            transitionSpec = {
                                                (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.72f))
                                                    .togetherWith(fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.72f))
                                            },
                                            label = "playIconMorph"
                                        ) { playing ->
                                            PlayPauseIcon(
                                                isPlaying = playing,
                                                color = palette.accentGlow,
                                                size = 16.dp
                                            )
                                        }
                                    }
                                    PlayerTransportButton(size = 34.dp, onClick = onNext) {
                                        SkipIcon(color = palette.accentGlow, forward = true, size = 15.dp)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (config.playerShowCover) {
                                    CoverBox(state = state, size = 38.dp, corner = 10.dp)
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp)
                                ) {
                                    when {
                                        state.needsPermission -> {
                                            Text(
                                                text = strings.playerGrantAccess,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.accentGlow
                                            )
                                            Text(
                                                text = strings.playerTitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.textSecondary
                                            )
                                        }

                                        !state.hasSession -> {
                                            Text(
                                                text = if (config.playerSource == "local" && config.playerLocalPath.isBlank()) {
                                                    strings.playerNoFileSelected
                                                } else {
                                                    strings.playerNothingPlaying
                                                },
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.textPrimary
                                            )
                                            Text(
                                                text = if (config.playerSource == "local") {
                                                    strings.playerPickFile
                                                } else {
                                                    strings.playerStartMusicHint
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = palette.textSecondary
                                            )
                                        }

                                        else -> {
                                            AnimatedContent(
                                                targetState = state.title to listOf(state.artist, state.sourceLabel)
                                                    .filter { it.isNotBlank() }
                                                    .joinToString(" · "),
                                                transitionSpec = {
                                                    fadeIn(tween(260)).togetherWith(fadeOut(tween(160)))
                                                },
                                                label = "cardTrackFade"
                                            ) { (trackTitle, subtitle) ->
                                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                    Text(
                                                        text = trackTitle.ifBlank { strings.playerTitle },
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        color = palette.textPrimary,
                                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    )
                                                    if (subtitle.isNotBlank()) {
                                                        Text(
                                                            text = subtitle,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = palette.textSecondary
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!state.needsPermission) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        PlayerTransportButton(size = 30.dp, onClick = onPrevious) {
                                            SkipIcon(color = palette.textSecondary, forward = false, size = 13.dp)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(playBgColor)
                                                .border(1.dp, playBorderColor, CircleShape)
                                                .clickable(onClick = onPlayPause),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            AnimatedContent(
                                                targetState = state.isPlaying,
                                                transitionSpec = {
                                                    (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.72f))
                                                        .togetherWith(fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.72f))
                                                },
                                                label = "cardPlayMorph"
                                            ) { playing ->
                                                PlayPauseIcon(
                                                    isPlaying = playing,
                                                    color = palette.accentGlow,
                                                    size = 14.dp
                                                )
                                            }
                                        }
                                        PlayerTransportButton(size = 30.dp, onClick = onNext) {
                                            SkipIcon(color = palette.textSecondary, forward = true, size = 13.dp)
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = config.playerShowProgress && state.hasSession && state.durationMs > 0L,
                                enter = expandVertically(AuroraMotion.smoothTween(240)) + fadeIn(tween(200)),
                                exit = shrinkVertically(AuroraMotion.smoothTween(180)) + fadeOut(tween(150))
                            ) {
                                PlayerSeekBar(
                                    progress = displayedProgress,
                                    isScrubbing = isScrubbing,
                                    trackHeight = 2.5.dp,
                                    touchHeight = 14.dp,
                                    onScrubStart = { frac ->
                                        isScrubbing = true
                                        scrubFraction = frac
                                    },
                                    onScrubChange = { frac ->
                                        scrubFraction = frac
                                    },
                                    onScrubEnd = { frac ->
                                        isScrubbing = false
                                        onSeek(frac)
                                    },
                                    onTapSeek = { frac ->
                                        onSeek(frac)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp)
                                        .padding(bottom = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverBox(
    state: MediaPlayerState,
    size: Dp,
    corner: Dp
) {
    val palette = LocalAuroraPalette.current
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(palette.accent.copy(alpha = 0.14f))
            .border(1.dp, palette.glassBorder.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = state.coverBitmap,
            transitionSpec = {
                fadeIn(tween(280)).togetherWith(fadeOut(tween(180)))
            },
            label = "coverCrossfade"
        ) { bmp ->
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size)
                )
            } else {
                Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
                    MusicNoteIcon(
                        color = palette.accentGlow,
                        size = size * 0.48f
                    )
                }
            }
        }
    }
}

@Composable
fun ExpandedPlayerOverlay(
    visible: Boolean,
    state: MediaPlayerState,
    config: AuroraVisualConfig,
    onDismiss: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 100.dp.toPx() }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible) {
        if (!visible) dragOffsetPx = 0f
    }

    val animatedDragOffset by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 500f),
        label = "expandedPlayerDrag"
    )

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible, state.hasSession, state.title, state.artist) {
        isScrubbing = false
    }

    val progressTarget = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = tween(durationMillis = 420, easing = LinearEasing),
        label = "expandedPlayerProgress"
    )
    val displayedProgress = if (isScrubbing) scrubFraction else animatedProgress
    val displayedPositionMs = if (isScrubbing && state.durationMs > 0L) {
        (state.durationMs * scrubFraction).toLong().coerceIn(0L, state.durationMs)
    } else {
        state.positionMs
    }

    val coverScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0.92f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 320f),
        label = "expandedCoverScale"
    )
    val playBgColor by animateColorAsState(
        targetValue = palette.accent.copy(alpha = if (state.isPlaying) 0.34f else 0.20f),
        animationSpec = tween(260),
        label = "expandedPlayBg"
    )
    val playBorderColor by animateColorAsState(
        targetValue = palette.accentGlow.copy(alpha = if (state.isPlaying) 0.72f else 0.42f),
        animationSpec = tween(260),
        label = "expandedPlayBorder"
    )
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(220))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
                initialOffsetY = { it }
            ) + fadeIn(tween(200)),
            exit = slideOutVertically(
                animationSpec = tween(240, easing = AuroraMotion.smooth),
                targetOffsetY = { it }
            ) + fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .offset { IntOffset(0, animatedDragOffset.roundToInt().coerceAtLeast(0)) }
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (dragOffsetPx > dismissThresholdPx) {
                                    dragOffsetPx = 0f
                                    currentOnDismiss()
                                } else {
                                    dragOffsetPx = 0f
                                }
                            },
                            onDragCancel = { dragOffsetPx = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                            }
                        )
                    },
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                rainbowHighlight = config.playerShowGlow && state.isPlaying
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp)
                        .padding(top = 12.dp, bottom = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(palette.textSecondary.copy(alpha = 0.42f))
                    )

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.accent.copy(alpha = 0.14f))
                                .border(1.dp, palette.glassBorder.copy(alpha = 0.28f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            EqualizerBars(
                                isPlaying = state.isPlaying,
                                color = palette.accentGlow,
                                barCount = 3,
                                modifier = Modifier.size(width = 12.dp, height = 10.dp)
                            )
                            Text(
                                text = state.sourceLabel.ifBlank { strings.playerTitle },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.accentGlow,
                                maxLines = 1
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(palette.surface.copy(alpha = 0.45f))
                                    .clickable {
                                        onDismiss()
                                        onOpenSettings()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "⚙",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(palette.surface.copy(alpha = 0.45f))
                                    .clickable(onClick = onDismiss),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "✕",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Box(
                        modifier = Modifier.size(176.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(176.dp)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            palette.accent.copy(alpha = if (state.isPlaying) 0.30f else 0.14f),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                )
                        )
                        Box(modifier = Modifier.scale(coverScale)) {
                            CoverBox(
                                state = state,
                                size = 152.dp,
                                corner = 22.dp
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    AnimatedContent(
                        targetState = Triple(state.title, state.artist, state.album),
                        transitionSpec = {
                            fadeIn(tween(260)).togetherWith(fadeOut(tween(160)))
                        },
                        label = "expandedTrackMeta"
                    ) { (trackTitle, artist, album) ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = trackTitle.ifBlank { strings.playerTitle },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            if (artist.isNotBlank()) {
                                Text(
                                    text = artist,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.accentGlow.copy(alpha = 0.90f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                            if (album.isNotBlank()) {
                                Text(
                                    text = album,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    if (state.durationMs > 0L) {
                        Spacer(Modifier.height(18.dp))
                        PlayerSeekBar(
                            progress = displayedProgress,
                            isScrubbing = isScrubbing,
                            trackHeight = 4.5.dp,
                            touchHeight = 28.dp,
                            alwaysShowThumb = true,
                            onScrubStart = { frac ->
                                isScrubbing = true
                                scrubFraction = frac
                            },
                            onScrubChange = { frac ->
                                scrubFraction = frac
                            },
                            onScrubEnd = { frac ->
                                isScrubbing = false
                                onSeek(frac)
                            },
                            onTapSeek = { frac ->
                                onSeek(frac)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatDurationMs(displayedPositionMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                            Text(
                                text = formatDurationMs(state.durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayerTransportButton(size = 48.dp, onClick = onPrevious) {
                            SkipIcon(color = palette.textPrimary, forward = false, size = 20.dp)
                        }
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(CircleShape)
                                .background(playBgColor)
                                .border(1.2.dp, playBorderColor, CircleShape)
                                .clickable(onClick = onPlayPause),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = state.isPlaying,
                                transitionSpec = {
                                    (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.72f))
                                        .togetherWith(fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.72f))
                                },
                                label = "expandedPlayMorph"
                            ) { playing ->
                                PlayPauseIcon(
                                    isPlaying = playing,
                                    color = palette.accentGlow,
                                    size = 24.dp
                                )
                            }
                        }
                        PlayerTransportButton(size = 48.dp, onClick = onNext) {
                            SkipIcon(color = palette.textPrimary, forward = true, size = 20.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerSeekBar(
    progress: Float,
    isScrubbing: Boolean,
    trackHeight: Dp,
    touchHeight: Dp,
    onScrubStart: (Float) -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onTapSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    alwaysShowThumb: Boolean = false
) {
    val palette = LocalAuroraPalette.current
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    var currentDragFrac by remember { mutableFloatStateOf(progress) }
    val latestOnTap by rememberUpdatedState(onTapSeek)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnChange by rememberUpdatedState(onScrubChange)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)

    Box(
        modifier = modifier
            .height(touchHeight)
            .onSizeChanged { size ->
                if (size.width > 0) barWidthPx = size.width.toFloat()
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                    latestOnTap(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                        currentDragFrac = frac
                        latestOnStart(frac)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                        currentDragFrac = frac
                        latestOnChange(frac)
                    },
                    onDragEnd = {
                        latestOnEnd(currentDragFrac)
                    },
                    onDragCancel = {
                        latestOnEnd(currentDragFrac)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val visualHeight by animateDpAsState(
            targetValue = if (isScrubbing) trackHeight + 1.5.dp else trackHeight,
            animationSpec = tween(140),
            label = "seekHeight"
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(touchHeight)
        ) {
            val hPx = visualHeight.toPx()
            val yTop = (size.height - hPx) / 2f
            val corner = CornerRadius(hPx / 2f, hPx / 2f)
            val clamped = progress.coerceIn(0f, 1f)

            drawRoundRect(
                color = palette.glassBorder.copy(alpha = 0.24f),
                topLeft = Offset(0f, yTop),
                size = Size(size.width, hPx),
                cornerRadius = corner
            )

            val fillWidth = (size.width * clamped).coerceAtLeast(if (clamped > 0f) hPx else 0f)
            if (fillWidth > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(palette.accent, palette.accentGlow)),
                    topLeft = Offset(0f, yTop),
                    size = Size(fillWidth, hPx),
                    cornerRadius = corner
                )
            }

            if (isScrubbing || alwaysShowThumb) {
                val baseRadius = if (isScrubbing) (hPx * 1.15f).coerceAtLeast(6.dp.toPx()) else 5.dp.toPx()
                val cx = (size.width * clamped).coerceIn(baseRadius, (size.width - baseRadius).coerceAtLeast(baseRadius))
                drawCircle(
                    color = palette.accentGlow,
                    radius = baseRadius,
                    center = Offset(cx, size.height / 2f)
                )
            }
        }
    }
}

@Composable
private fun EqualizerBars(
    isPlaying: Boolean,
    color: Color,
    barCount: Int,
    modifier: Modifier = Modifier
) {
    val activity by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 360),
        label = "eqActivity"
    )
    val phase = if (isPlaying || activity > 0.01f) {
        val infinite = rememberInfiniteTransition(label = "eq")
        val anim by infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "eqPhase"
        )
        anim
    } else {
        0f
    }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val gap = w / (barCount * 2f)
        val barW = ((w - gap * (barCount - 1)) / barCount).coerceAtLeast(1.5.dp.toPx())
        val radius = CornerRadius(barW / 2f, barW / 2f)
        for (i in 0 until barCount) {
            val rest = 0.26f + (i % 2) * 0.12f
            val active = 0.28f + 0.72f * (sin(phase + i * 1.15f) * 0.5f + 0.5f)
            val frac = rest + (active - rest) * activity
            val barH = (h * frac).coerceAtLeast(barW)
            val x = i * (barW + gap)
            val y = (h - barH) / 2f
            drawRoundRect(
                color = color.copy(alpha = 0.55f + 0.37f * activity),
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = radius
            )
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "$mins:${secs.toString().padStart(2, '0')}"
}

@Composable
private fun PlayerTransportButton(
    size: Dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun MusicNoteIcon(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.6.dp.toPx()

        val stem = Path().apply {
            moveTo(w * 0.36f, h * 0.72f)
            lineTo(w * 0.36f, h * 0.22f)
            lineTo(w * 0.82f, h * 0.14f)
            lineTo(w * 0.82f, h * 0.62f)
        }
        drawPath(
            path = stem,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawCircle(color = color, radius = w * 0.14f, center = Offset(w * 0.26f, h * 0.76f))
        drawCircle(color = color, radius = w * 0.14f, center = Offset(w * 0.72f, h * 0.66f))
    }
}

@Composable
private fun PlayPauseIcon(
    isPlaying: Boolean,
    color: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (isPlaying) {
            val barW = w * 0.24f
            val r = CornerRadius(barW / 2f, barW / 2f)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.18f, h * 0.14f),
                size = Size(barW, h * 0.72f),
                cornerRadius = r
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.58f, h * 0.14f),
                size = Size(barW, h * 0.72f),
                cornerRadius = r
            )
        } else {
            val tri = Path().apply {
                moveTo(w * 0.24f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.50f)
                lineTo(w * 0.24f, h * 0.86f)
                close()
            }
            drawPath(path = tri, color = color)
        }
    }
}

@Composable
private fun SkipIcon(
    color: Color,
    forward: Boolean,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.14f
        val r = CornerRadius(barW / 2f, barW / 2f)
        if (forward) {
            val tri = Path().apply {
                moveTo(w * 0.14f, h * 0.18f)
                lineTo(w * 0.68f, h * 0.50f)
                lineTo(w * 0.14f, h * 0.82f)
                close()
            }
            drawPath(path = tri, color = color)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.74f, h * 0.18f),
                size = Size(barW, h * 0.64f),
                cornerRadius = r
            )
        } else {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, h * 0.18f),
                size = Size(barW, h * 0.64f),
                cornerRadius = r
            )
            val tri = Path().apply {
                moveTo(w * 0.86f, h * 0.18f)
                lineTo(w * 0.32f, h * 0.50f)
                lineTo(w * 0.86f, h * 0.82f)
                close()
            }
            drawPath(path = tri, color = color)
        }
    }
}
