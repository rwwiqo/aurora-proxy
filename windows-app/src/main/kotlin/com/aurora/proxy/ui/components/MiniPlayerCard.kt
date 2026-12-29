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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import com.aurora.proxy.media.MediaPlayerState
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraPalette
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings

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

    LaunchedEffect(state.hasSession, state.title, state.artist, state.durationMs <= 0L) {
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
                                        onScrubCancel = {
                                            isScrubbing = false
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
                        val cardSwipeThresholdPx = with(LocalDensity.current) { 44.dp.toPx() }
                        var cardSwipeX by remember { mutableFloatStateOf(0f) }
                        val animatedCardSwipeX by animateFloatAsState(
                            targetValue = cardSwipeX,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
                            label = "cardSwipeX"
                        )
                        val latestNext by rememberUpdatedState(onNext)
                        val latestPrev by rememberUpdatedState(onPrevious)

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .offset { IntOffset(animatedCardSwipeX.roundToInt(), 0) }
                                    .pointerInput(state.hasSession) {
                                        if (!state.hasSession) return@pointerInput
                                        detectHorizontalDragGestures(
                                            onDragEnd = {
                                                if (cardSwipeX < -cardSwipeThresholdPx) {
                                                    latestNext()
                                                } else if (cardSwipeX > cardSwipeThresholdPx) {
                                                    latestPrev()
                                                }
                                                cardSwipeX = 0f
                                            },
                                            onDragCancel = { cardSwipeX = 0f },
                                            onHorizontalDrag = { change, dragAmount ->
                                                change.consume()
                                                cardSwipeX = (cardSwipeX + dragAmount * 0.65f)
                                                    .coerceIn(-cardSwipeThresholdPx * 1.4f, cardSwipeThresholdPx * 1.4f)
                                            }
                                        )
                                    }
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

                                if (state.hasSession && !state.needsPermission) {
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
                                    onScrubCancel = {
                                        isScrubbing = false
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
    val rimBrush = remember(palette.accentGlow, palette.glassBorder) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.44f),
                palette.accentGlow.copy(alpha = 0.30f),
                palette.glassBorder.copy(alpha = 0.16f)
            )
        )
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        palette.accent.copy(alpha = 0.22f),
                        palette.accentDeep.copy(alpha = 0.14f)
                    )
                )
            )
            .border(1.dp, rimBrush, shape),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = state.coverBitmap,
            transitionSpec = {
                (fadeIn(tween(300)) + scaleIn(tween(300, easing = AuroraMotion.smooth), initialScale = 0.94f))
                    .togetherWith(fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 1.03f))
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
    modifier: Modifier = Modifier,
    onSeekBy: (Long) -> Unit = {},
    onVolumeChange: (Float) -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onCycleSleepTimer: () -> Unit = {}
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 100.dp.toPx() }
    val coverSwipeThresholdPx = with(density) { 52.dp.toPx() }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var coverSwipePx by remember { mutableFloatStateOf(0f) }
    var vinylMode by remember { mutableStateOf(false) }
    var vinylAngle by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible) {
        if (!visible) {
            dragOffsetPx = 0f
            coverSwipePx = 0f
        }
    }

    LaunchedEffect(visible, vinylMode, state.isPlaying) {
        if (!visible || !vinylMode || !state.isPlaying) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    vinylAngle = (vinylAngle + 34f * dt) % 360f
                }
                lastNanos = nanos
            }
        }
    }

    val animatedDragOffset by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 500f),
        label = "expandedPlayerDrag"
    )
    val animatedCoverSwipe by animateFloatAsState(
        targetValue = coverSwipePx,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "expandedCoverSwipe"
    )
    val coverCorner by animateDpAsState(
        targetValue = if (vinylMode) 79.dp else 24.dp,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f),
        label = "expandedCoverCorner"
    )
    val safeCoverCorner = coverCorner.coerceAtLeast(0.dp)

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var isScrubbingVol by remember { mutableStateOf(false) }
    var volScrubFraction by remember { mutableFloatStateOf(state.volume) }

    LaunchedEffect(visible, state.hasSession, state.title, state.artist, state.durationMs <= 0L) {
        isScrubbing = false
        if (!visible) {
            isScrubbingVol = false
        }
    }

    val displayedVolume = if (isScrubbingVol) volScrubFraction else state.volume
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnPrevious by rememberUpdatedState(onPrevious)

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
        targetValue = if (state.isPlaying) 1f else 0.93f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 320f),
        label = "expandedCoverScale"
    )
    val playBorderColor by animateColorAsState(
        targetValue = palette.accentGlow.copy(alpha = if (state.isPlaying) 0.85f else 0.45f),
        animationSpec = tween(260),
        label = "expandedPlayBorder"
    )
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(220))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.66f))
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
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                            }
                        )
                    },
                shape = sheetShape,
                rainbowHighlight = config.playerShowGlow && state.isPlaying
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(sheetShape)
                ) {
                    // Ambient aurora backdrop + themed floating particles inside the player sheet
                    PlayerAuroraBackdrop(
                        visible = visible,
                        isPlaying = state.isPlaying,
                        palette = palette,
                        modifier = Modifier.matchParentSize()
                    )
                    if (config.ambientEnabled) {
                        PlayerAmbientParticles(
                            visible = visible,
                            particleType = config.particleType,
                            palette = palette,
                            modifier = Modifier.matchParentSize()
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 22.dp)
                            .padding(top = 10.dp, bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Drag handle (vertical drag handled by parent card gesture)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentGlow.copy(alpha = 0.42f))
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        // Top header bar: source pill on left, Settings + Close on right
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.accent.copy(alpha = 0.16f))
                                    .border(1.dp, palette.glassBorder.copy(alpha = 0.34f), RoundedCornerShape(50))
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
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentGlow,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Settings (clean monochrome vector gear blending naturally with theme)
                                PlayerTransportButton(
                                    size = 32.dp,
                                    onClick = {
                                        onDismiss()
                                        onOpenSettings()
                                    },
                                    modifier = Modifier
                                        .background(palette.surface.copy(alpha = 0.46f), CircleShape)
                                        .border(1.dp, palette.glassBorder.copy(alpha = 0.22f), CircleShape)
                                ) {
                                    PlayerSettingsIcon(
                                        color = palette.textPrimary.copy(alpha = 0.82f),
                                        size = 15.dp
                                    )
                                }

                                // Dismiss
                                PlayerTransportButton(
                                    size = 32.dp,
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .background(palette.surface.copy(alpha = 0.46f), CircleShape)
                                        .border(1.dp, palette.glassBorder.copy(alpha = 0.22f), CircleShape)
                                ) {
                                    PlayerCloseIcon(
                                        color = palette.textPrimary.copy(alpha = 0.78f),
                                        size = 12.dp
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        // Main center stage: Cover Showcase
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                                    Box(
                                        modifier = Modifier
                                            .size(210.dp)
                                            .pointerInput(Unit) {
                                                detectHorizontalDragGestures(
                                                    onDragEnd = {
                                                        if (coverSwipePx < -coverSwipeThresholdPx) {
                                                            latestOnNext()
                                                        } else if (coverSwipePx > coverSwipeThresholdPx) {
                                                            latestOnPrevious()
                                                        }
                                                        coverSwipePx = 0f
                                                    },
                                                    onDragCancel = { coverSwipePx = 0f },
                                                    onHorizontalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        coverSwipePx = (coverSwipePx + dragAmount * 0.72f)
                                                            .coerceIn(-coverSwipeThresholdPx * 1.6f, coverSwipeThresholdPx * 1.6f)
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        // Multi-layered aurora halo behind cover
                                        Box(
                                            modifier = Modifier
                                                .size(204.dp)
                                                .background(
                                                    Brush.radialGradient(
                                                        colors = listOf(
                                                            palette.accent.copy(alpha = if (state.isPlaying) 0.36f else 0.16f),
                                                            palette.auroraB.copy(alpha = if (state.isPlaying) 0.14f else 0.05f),
                                                            Color.Transparent
                                                        )
                                                    ),
                                                    shape = CircleShape
                                                )
                                        )
                                        AudioWaveRing(
                                            isPlaying = visible && state.isPlaying,
                                            accentColor = palette.accent,
                                            glowColor = palette.accentGlow,
                                            modifier = Modifier.size(208.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .offset { IntOffset(animatedCoverSwipe.roundToInt(), 0) }
                                                .scale(coverScale)
                                                .graphicsLayer {
                                                    rotationZ = if (vinylMode) vinylAngle else 0f
                                                }
                                                .clip(RoundedCornerShape(safeCoverCorner))
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = { vinylMode = !vinylMode }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CoverBox(
                                                state = state,
                                                size = 158.dp,
                                                corner = safeCoverCorner
                                            )
                                            if (vinylMode) {
                                                Canvas(modifier = Modifier.size(158.dp)) {
                                                    val c = Offset(size.width / 2f, size.height / 2f)
                                                    val r = size.minDimension / 2f
                                                    drawCircle(
                                                        color = Color.White.copy(alpha = 0.14f),
                                                        radius = r * 0.89f,
                                                        center = c,
                                                        style = Stroke(width = 1.dp.toPx())
                                                    )
                                                    drawCircle(
                                                        color = Color.White.copy(alpha = 0.10f),
                                                        radius = r * 0.74f,
                                                        center = c,
                                                        style = Stroke(width = 0.8.dp.toPx())
                                                    )
                                                    drawCircle(
                                                        color = Color.White.copy(alpha = 0.08f),
                                                        radius = r * 0.58f,
                                                        center = c,
                                                        style = Stroke(width = 0.8.dp.toPx())
                                                    )
                                                    // Subtle vinyl sheen arc
                                                    drawArc(
                                                        color = Color.White.copy(alpha = 0.16f),
                                                        startAngle = -55f,
                                                        sweepAngle = 38f,
                                                        useCenter = false,
                                                        topLeft = Offset(c.x - r * 0.82f, c.y - r * 0.82f),
                                                        size = Size(r * 1.64f, r * 1.64f),
                                                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                                                    )
                                                    drawCircle(
                                                        color = palette.backgroundTop.copy(alpha = 0.88f),
                                                        radius = r * 0.19f,
                                                        center = c
                                                    )
                                                    drawCircle(
                                                        color = palette.accentGlow.copy(alpha = 0.72f),
                                                        radius = r * 0.19f,
                                                        center = c,
                                                        style = Stroke(width = 1.5.dp.toPx())
                                                    )
                                                    drawCircle(
                                                        color = palette.backgroundTop,
                                                        radius = r * 0.07f,
                                                        center = c
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))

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
                                                    color = palette.accentGlow.copy(alpha = 0.92f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                            if (album.isNotBlank()) {
                                                Text(
                                                    text = album,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary.copy(alpha = 0.85f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                        }

                        if (state.durationMs > 0L) {
                            Spacer(Modifier.height(14.dp))
                            PlayerSeekBar(
                                progress = displayedProgress,
                                isScrubbing = isScrubbing,
                                trackHeight = 4.5.dp,
                                touchHeight = 26.dp,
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
                                onScrubCancel = {
                                    isScrubbing = false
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

                        Spacer(Modifier.height(14.dp))

                        // Frosted glass transport dock
                        val canSeekStep = state.durationMs > 0L
                        val playOrbBrush = if (state.isPlaying) {
                            Brush.radialGradient(
                                colors = listOf(
                                    palette.accentGlow.copy(alpha = 0.95f),
                                    palette.accent.copy(alpha = 0.88f),
                                    palette.accentDeep.copy(alpha = 0.90f)
                                )
                            )
                        } else {
                            Brush.radialGradient(
                                colors = listOf(
                                    palette.accent.copy(alpha = 0.36f),
                                    palette.surface.copy(alpha = 0.72f)
                                )
                            )
                        }

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.surface.copy(alpha = 0.44f))
                                .border(1.dp, palette.glassBorder.copy(alpha = 0.28f), RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.backgroundTop.copy(alpha = if (canSeekStep) 0.42f else 0.18f))
                                    .clickable(enabled = canSeekStep) { onSeekBy(-10_000L) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "-10",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canSeekStep) palette.textPrimary else palette.textSecondary.copy(alpha = 0.4f)
                                )
                            }
                            PlayerTransportButton(size = 44.dp, onClick = onPrevious) {
                                SkipIcon(color = palette.textPrimary, forward = false, size = 20.dp)
                            }
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .background(playOrbBrush)
                                    .border(1.3.dp, playBorderColor, CircleShape)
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
                                        color = if (playing) palette.backgroundTop else palette.accentGlow,
                                        size = 24.dp
                                    )
                                }
                            }
                            PlayerTransportButton(size = 44.dp, onClick = onNext) {
                                SkipIcon(color = palette.textPrimary, forward = true, size = 20.dp)
                            }
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.backgroundTop.copy(alpha = if (canSeekStep) 0.42f else 0.18f))
                                    .clickable(enabled = canSeekStep) { onSeekBy(10_000L) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "+10",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canSeekStep) palette.textPrimary else palette.textSecondary.copy(alpha = 0.4f)
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // Frosted glass volume capsule
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .background(palette.surface.copy(alpha = 0.34f))
                                .border(1.dp, palette.glassBorder.copy(alpha = 0.22f), RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            VolumeIcon(
                                level = displayedVolume,
                                color = palette.accentGlow.copy(alpha = 0.85f),
                                size = 17.dp
                            )
                            PlayerSeekBar(
                                progress = displayedVolume,
                                isScrubbing = isScrubbingVol,
                                trackHeight = 3.5.dp,
                                touchHeight = 24.dp,
                                alwaysShowThumb = true,
                                onScrubStart = { frac ->
                                    isScrubbingVol = true
                                    volScrubFraction = frac
                                    onVolumeChange(frac)
                                },
                                onScrubChange = { frac ->
                                    volScrubFraction = frac
                                    onVolumeChange(frac)
                                },
                                onScrubEnd = { frac ->
                                    isScrubbingVol = false
                                    onVolumeChange(frac)
                                },
                                onScrubCancel = {
                                    isScrubbingVol = false
                                },
                                onTapSeek = { frac ->
                                    volScrubFraction = frac
                                    onVolumeChange(frac)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(displayedVolume * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                modifier = Modifier.width(34.dp),
                                textAlign = TextAlign.End
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerAuroraBackdrop(
    visible: Boolean,
    isPlaying: Boolean,
    palette: AuroraPalette,
    modifier: Modifier = Modifier
) {
    val phaseState = remember { mutableFloatStateOf(0f) }
    val glowAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.24f else 0.12f,
        animationSpec = tween(700),
        label = "playerAuroraGlow"
    )
    LaunchedEffect(visible, isPlaying) {
        if (!visible) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speed = if (isPlaying) 0.55f else 0.22f
                    phaseState.floatValue = (phaseState.floatValue + dt * speed) % (2f * PI.toFloat() * 100f)
                }
                lastNanos = nanos
            }
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = phaseState.floatValue

        val cx1 = w * (0.20f + 0.08f * sin(t))
        val cy1 = h * (0.18f + 0.06f * cos(t * 0.8f))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.auroraA.copy(alpha = glowAlpha),
                    Color.Transparent
                ),
                center = Offset(cx1, cy1),
                radius = w * 0.68f
            ),
            radius = w * 0.68f,
            center = Offset(cx1, cy1)
        )

        val cx2 = w * (0.82f + 0.07f * cos(t * 0.9f))
        val cy2 = h * (0.72f + 0.07f * sin(t * 0.7f))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.auroraB.copy(alpha = glowAlpha * 0.85f),
                    Color.Transparent
                ),
                center = Offset(cx2, cy2),
                radius = w * 0.62f
            ),
            radius = w * 0.62f,
            center = Offset(cx2, cy2)
        )

        // Subtle specular top glass highlight
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = h * 0.16f
            ),
            size = Size(w, h * 0.16f)
        )
    }
}

private class PlayerSparkParticle(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speedY: Float,
    val drift: Float,
    val phase: Float,
    val alpha: Float
)

@Composable
private fun PlayerAmbientParticles(
    visible: Boolean,
    particleType: String,
    palette: AuroraPalette,
    modifier: Modifier = Modifier
) {
    val particles = remember {
        val rng = Random(91)
        List(26) {
            PlayerSparkParticle(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radius = 1.2f + rng.nextFloat() * 2.2f,
                speedY = 0.014f + rng.nextFloat() * 0.036f,
                drift = 0.012f + rng.nextFloat() * 0.028f,
                phase = rng.nextFloat() * (2f * PI).toFloat(),
                alpha = 0.16f + rng.nextFloat() * 0.36f
            )
        }
    }
    val starPath = remember {
        Path().apply {
            moveTo(0f, -1f)
            quadraticTo(0.16f, -0.16f, 1f, 0f)
            quadraticTo(0.16f, 0.16f, 0f, 1f)
            quadraticTo(-0.16f, 0.16f, -1f, 0f)
            quadraticTo(-0.16f, -0.16f, 0f, -1f)
            close()
        }
    }
    val currentType by rememberUpdatedState(particleType)
    val timeState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    timeState.floatValue += dt
                    when (currentType) {
                        "fireflies" -> {
                            for (p in particles) {
                                p.y -= p.speedY * 0.45f * dt
                                if (p.y < -0.06f) p.y = 1.06f
                            }
                        }
                        "stars" -> {
                            for (p in particles) {
                                p.y += p.speedY * 0.08f * dt
                                if (p.y > 1.06f) p.y = -0.06f
                            }
                        }
                        else -> {
                            for (p in particles) {
                                p.y += p.speedY * 0.75f * dt
                                if (p.y > 1.06f) p.y = -0.06f
                            }
                        }
                    }
                }
                lastNanos = nanos
            }
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = timeState.floatValue
        val pType = particleType
        val tint = when (pType) {
            "sakura" -> Color(0xFFFFB3D4)
            "snow" -> Color(0xFFF2FDFF)
            "ice_dust" -> Color(0xFFDDF8FF)
            "fireflies" -> Color(0xFFFFD86B)
            "stars" -> Color(0xFFFFF8E7)
            else -> palette.particleTint
        }

        for (p in particles) {
            val px = (p.x + sin(t * 0.75f + p.phase) * p.drift) * w
            val py = p.y * h
            val pulse = 0.45f + 0.55f * sin(t * 1.4f + p.phase * 1.9f)
            val a = (p.alpha * pulse).coerceIn(0f, 0.85f)
            val r = p.radius.dp.toPx() * 0.55f
            val center = Offset(px, py)
            when (pType) {
                "fireflies" -> {
                    drawCircle(color = Color(0xFFFFB732).copy(alpha = a * 0.22f), radius = r * 3.4f, center = center)
                    drawCircle(color = tint.copy(alpha = a * 0.55f), radius = r * 1.6f, center = center)
                    drawCircle(color = Color(0xFFFFF7D6).copy(alpha = a), radius = r * 0.65f, center = center)
                }
                "stars", "ice_dust" -> {
                    if (p.radius > 2.2f) {
                        withTransform({
                            translate(px, py)
                            scale(r * 2.1f, r * 2.1f, pivot = Offset.Zero)
                        }) {
                            drawPath(starPath, color = tint.copy(alpha = a * 0.95f))
                        }
                    } else {
                        drawCircle(color = tint.copy(alpha = a * 0.85f), radius = r * 0.75f, center = center)
                    }
                }
                else -> {
                    drawCircle(color = tint.copy(alpha = a * 0.26f), radius = r * 2.4f, center = center)
                    drawCircle(color = tint.copy(alpha = a * 0.85f), radius = r * 0.85f, center = center)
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
    @Suppress("UNUSED_PARAMETER")
    onTapSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    alwaysShowThumb: Boolean = false,
    onScrubCancel: () -> Unit = {}
) {
    val palette = LocalAuroraPalette.current
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    var currentDragFrac by remember { mutableFloatStateOf(progress) }
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnChange by rememberUpdatedState(onScrubChange)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)
    val latestOnCancel by rememberUpdatedState(onScrubCancel)

    Box(
        modifier = modifier
            .height(touchHeight)
            .onSizeChanged { size ->
                if (size.width > 0) barWidthPx = size.width.toFloat()
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startFrac = (down.position.x / barWidthPx).coerceIn(0f, 1f)
                    currentDragFrac = startFrac
                    latestOnStart(startFrac)
                    var completed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                completed = true
                                break
                            }
                            val nextFrac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            if (nextFrac != currentDragFrac) {
                                currentDragFrac = nextFrac
                                latestOnChange(nextFrac)
                            }
                            change.consume()
                        }
                    } finally {
                        if (completed) {
                            latestOnEnd(currentDragFrac)
                        } else {
                            latestOnCancel()
                        }
                    }
                }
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
                    brush = Brush.horizontalGradient(listOf(palette.accentDeep, palette.accent, palette.accentGlow)),
                    topLeft = Offset(0f, yTop),
                    size = Size(fillWidth, hPx),
                    cornerRadius = corner
                )
            }

            if (isScrubbing || alwaysShowThumb) {
                val baseRadius = if (isScrubbing) (hPx * 1.15f).coerceAtLeast(6.dp.toPx()) else 5.dp.toPx()
                val cx = (size.width * clamped).coerceIn(baseRadius, (size.width - baseRadius).coerceAtLeast(baseRadius))
                drawCircle(
                    color = palette.accentGlow.copy(alpha = if (isScrubbing) 0.34f else 0.22f),
                    radius = baseRadius * 1.75f,
                    center = Offset(cx, size.height / 2f)
                )
                drawCircle(
                    color = Color.White,
                    radius = baseRadius,
                    center = Offset(cx, size.height / 2f)
                )
            } else if (clamped > 0.01f && size.width > hPx) {
                val tipX = (size.width * clamped).coerceIn(hPx / 2f, size.width - hPx / 2f)
                drawCircle(
                    color = palette.accentGlow.copy(alpha = 0.38f),
                    radius = hPx * 1.35f,
                    center = Offset(tipX, size.height / 2f)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.90f),
                    radius = hPx * 0.58f,
                    center = Offset(tipX, size.height / 2f)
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
        if (w <= 0f || h <= 0f) return@Canvas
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
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 560f),
        label = "transportScale"
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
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

@Composable
private fun PlayerSettingsIcon(
    color: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension / 2f
        val stroke = (r * 0.24f).coerceAtLeast(1.4.dp.toPx())
        // Clean 8-tooth geometric gear drawn purely with crisp lines & circles
        val innerToothR = r * 0.60f
        val outerToothR = r * 0.90f
        for (i in 0 until 8) {
            val angle = (i * 45.0 * PI / 180.0).toFloat()
            val dx = cos(angle)
            val dy = sin(angle)
            drawLine(
                color = color,
                start = Offset(cx + dx * innerToothR, cy + dy * innerToothR),
                end = Offset(cx + dx * outerToothR, cy + dy * outerToothR),
                strokeWidth = stroke * 1.15f,
                cap = StrokeCap.Round
            )
        }
        drawCircle(
            color = color,
            radius = r * 0.52f,
            center = Offset(cx, cy),
            style = Stroke(width = stroke)
        )
        drawCircle(
            color = color.copy(alpha = 0.85f),
            radius = r * 0.18f,
            center = Offset(cx, cy)
        )
    }
}

@Composable
private fun PlayerCloseIcon(
    color: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val pad = this.size.minDimension * 0.16f
        val end = this.size.minDimension - pad
        val sw = 1.75.dp.toPx()
        drawLine(color, Offset(pad, pad), Offset(end, end), sw, StrokeCap.Round)
        drawLine(color, Offset(end, pad), Offset(pad, end), sw, StrokeCap.Round)
    }
}

@Composable
private fun AudioWaveRing(
    isPlaying: Boolean,
    accentColor: Color,
    glowColor: Color,
    modifier: Modifier = Modifier
) {
    val phaseState = remember { mutableFloatStateOf(0f) }
    val intensityState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(460),
        label = "waveRingIntensity"
    )
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    phaseState.floatValue = (phaseState.floatValue + dt * 2.4f) % (2f * PI.toFloat() * 100f)
                }
                lastNanos = nanos
            }
        }
    }

    if (intensityState.value <= 0.01f) return

    Canvas(modifier = modifier) {
        val intensity = intensityState.value
        val c = Offset(size.width / 2f, size.height / 2f)
        val innerR = size.minDimension * 0.402f
        val maxBar = size.minDimension * 0.092f
        val phase = phaseState.floatValue
        val count = 48
        val step = (2.0 * PI / count).toFloat()
        val strokeW = 1.9.dp.toPx()

        // Subtle luminous base halo ring
        drawCircle(
            color = glowColor.copy(alpha = 0.14f * intensity),
            radius = innerR,
            center = c,
            style = Stroke(width = 1.2.dp.toPx())
        )

        for (i in 0 until count) {
            val angle = i * step
            val w1 = sin(phase * 1.45f + i * 0.44f)
            val w2 = cos(phase * 0.85f - i * 0.72f)
            val w3 = sin(phase * 2.1f + i * 0.22f)
            val wave = (w1 * 0.46f + w2 * 0.34f + w3 * 0.20f) * 0.5f + 0.5f
            val amp = (0.22f + 0.78f * wave * wave) * intensity
            val len = maxBar * amp
            val dx = cos(angle)
            val dy = sin(angle)
            val barColor = if (i % 3 == 0) glowColor else accentColor
            val endX = c.x + dx * (innerR + len)
            val endY = c.y + dy * (innerR + len)
            drawLine(
                color = barColor.copy(alpha = (0.24f + 0.58f * amp) * intensity),
                start = Offset(c.x + dx * innerR, c.y + dy * innerR),
                end = Offset(endX, endY),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
            if (amp > 0.62f) {
                drawCircle(
                    color = Color.White.copy(alpha = (amp - 0.55f) * 0.85f * intensity),
                    radius = 1.15.dp.toPx(),
                    center = Offset(endX, endY)
                )
            }
        }
    }
}

@Composable
private fun VolumeIcon(
    level: Float,
    color: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val speaker = Path().apply {
            moveTo(w * 0.10f, h * 0.38f)
            lineTo(w * 0.30f, h * 0.38f)
            lineTo(w * 0.52f, h * 0.18f)
            lineTo(w * 0.52f, h * 0.82f)
            lineTo(w * 0.30f, h * 0.62f)
            lineTo(w * 0.10f, h * 0.62f)
            close()
        }
        drawPath(path = speaker, color = color)
        val stroke = (w * 0.095f).coerceAtLeast(1.4f)
        if (level <= 0.01f) {
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = Offset(w * 0.66f, h * 0.34f),
                end = Offset(w * 0.90f, h * 0.66f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = Offset(w * 0.90f, h * 0.34f),
                end = Offset(w * 0.66f, h * 0.66f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        } else {
            val cy = h * 0.50f
            drawArc(
                color = color.copy(alpha = 0.85f),
                startAngle = -42f,
                sweepAngle = 84f,
                useCenter = false,
                topLeft = Offset(w * 0.44f, cy - h * 0.22f),
                size = Size(w * 0.28f, h * 0.44f),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (level >= 0.45f) {
                drawArc(
                    color = color.copy(alpha = 0.72f),
                    startAngle = -46f,
                    sweepAngle = 92f,
                    useCenter = false,
                    topLeft = Offset(w * 0.46f, cy - h * 0.36f),
                    size = Size(w * 0.46f, h * 0.72f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
    }
}
