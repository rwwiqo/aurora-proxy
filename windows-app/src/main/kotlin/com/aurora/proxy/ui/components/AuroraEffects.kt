package com.aurora.proxy.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraPalette
import com.aurora.proxy.ui.theme.LocalAuroraConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalWindowActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private class AmbientParticle(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speedY: Float,
    val driftAmp: Float,
    val phase: Float,
    val alpha: Float,
    var angle: Float,
    val spinSpeed: Float,
    val depth: Float,
    val tintVariant: Int
)

private class BreezeLine(
    val x: Float,
    val y: Float,
    val speed: Float,
    val length: Float,
    val alpha: Float
)

private class BokehOrb(
    val x: Float,
    val y: Float,
    val radius: Float,
    val phase: Float,
    val alpha: Float,
    val speed: Float
)

private fun buildPetalPath(): Path = Path().apply {
    moveTo(0f, -1.4f)
    cubicTo(1.45f, -0.55f, 1.15f, 1.25f, 0f, 1.4f)
    cubicTo(-1.15f, 1.25f, -1.45f, -0.55f, 0f, -1.4f)
    close()
}

private fun buildDiamondPath(): Path = Path().apply {
    moveTo(0f, -1f)
    lineTo(0.62f, 0f)
    lineTo(0f, 1f)
    lineTo(-0.62f, 0f)
    close()
}

private fun buildStar4Path(): Path = Path().apply {
    moveTo(0f, -1f)
    quadraticTo(0.14f, -0.14f, 1f, 0f)
    quadraticTo(0.14f, 0.14f, 0f, 1f)
    quadraticTo(-0.14f, 0.14f, -1f, 0f)
    quadraticTo(-0.14f, -0.14f, 0f, -1f)
    close()
}

@Composable
fun AuroraAmbientBackground(
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val isWindowActive = LocalWindowActive.current

    val glowStrengthState = animateFloatAsState(
        targetValue = if (isConnected) 0.42f else 0.20f,
        animationSpec = AuroraMotion.outTween(900),
        label = "glowStrength"
    )
    val connectednessState = animateFloatAsState(
        targetValue = if (isConnected) 1f else 0f,
        animationSpec = AuroraMotion.outTween(1200),
        label = "connectedness"
    )

    val animatedDriftState = if (config.ambientEnabled && isWindowActive) {
        val infinite = rememberInfiniteTransition(label = "auroraBackground")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(22000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "drift"
        )
    } else null

    val count = if (config.ambientEnabled) config.ambientDensity.coerceIn(12, 130) else 0
    val particles = remember(count) {
        val rng = Random(7)
        List(count) { idx ->
            val depth = 0.48f + rng.nextFloat() * 0.87f
            AmbientParticle(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radius = (1.0f + rng.nextFloat() * 2.8f) * (0.72f + 0.36f * depth),
                speedY = (0.011f + rng.nextFloat() * 0.044f) * (0.65f + 0.48f * depth),
                driftAmp = (0.008f + rng.nextFloat() * 0.030f) * (0.70f + 0.35f * depth),
                phase = rng.nextFloat() * (2f * PI).toFloat(),
                alpha = (0.16f + rng.nextFloat() * 0.48f) * (0.68f + 0.36f * depth),
                angle = rng.nextFloat() * 360f,
                spinSpeed = (rng.nextFloat() - 0.5f) * 44f,
                depth = depth,
                tintVariant = idx % 3
            )
        }
    }
    val petal = remember { buildPetalPath() }
    val diamond = remember { buildDiamondPath() }
    val star4 = remember { buildStar4Path() }
    val currentParticleType by rememberUpdatedState(config.particleType)

    // Expanding aurora pulse on connect + inward-contracting cool-down wave on disconnect
    val connectWave = remember { Animatable(0f) }
    val disconnectWave = remember { Animatable(0f) }
    val prevConnectedRef = remember { booleanArrayOf(isConnected) }
    LaunchedEffect(isConnected) {
        val wasConnected = prevConnectedRef[0]
        prevConnectedRef[0] = isConnected
        connectWave.snapTo(0f)
        disconnectWave.snapTo(0f)
        if (isConnected && !wasConnected) {
            try {
                connectWave.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(1150, easing = CubicBezierEasing(0.16f, 0.90f, 0.28f, 1f))
                )
            } finally {
                connectWave.snapTo(0f)
            }
        } else if (!isConnected && wasConnected) {
            try {
                disconnectWave.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(920, easing = CubicBezierEasing(0.20f, 0.86f, 0.30f, 1f))
                )
            } finally {
                disconnectWave.snapTo(0f)
            }
        }
    }

    val breeze = remember {
        val rng = Random(31)
        List(11) {
            BreezeLine(
                x = rng.nextFloat(),
                y = 0.06f + rng.nextFloat() * 0.88f,
                speed = 0.010f + rng.nextFloat() * 0.034f,
                length = 0.07f + rng.nextFloat() * 0.17f,
                alpha = 0.035f + rng.nextFloat() * 0.075f
            )
        }
    }

    val bokeh = remember {
        val rng = Random(53)
        List(6) {
            BokehOrb(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radius = 0.05f + rng.nextFloat() * 0.11f,
                phase = rng.nextFloat() * (2f * PI).toFloat(),
                alpha = 0.045f + rng.nextFloat() * 0.085f,
                speed = 0.3f + rng.nextFloat() * 0.7f
            )
        }
    }

    val tickTimeState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(config.ambientEnabled, count, isWindowActive) {
        if (!config.ambientEnabled || count == 0 || !isWindowActive) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    tickTimeState.floatValue += dt
                    when (currentParticleType) {
                        "fireflies" -> {
                            for (i in particles.indices) {
                                val p = particles[i]
                                p.y -= p.speedY * 0.42f * dt
                                if (p.y < -0.07f) p.y = 1.07f
                            }
                        }
                        "stars" -> {
                            for (i in particles.indices) {
                                val p = particles[i]
                                p.y += p.speedY * 0.08f * dt
                                if (p.y > 1.07f) p.y = -0.07f
                            }
                        }
                        else -> {
                            for (i in particles.indices) {
                                val p = particles[i]
                                p.y += p.speedY * dt
                                p.angle = (p.angle + p.spinSpeed * dt) % 360f
                                if (p.y > 1.07f) p.y = -0.07f
                            }
                        }
                    }
                }
                lastNanos = nanos
            }
        }
    }

    val ribbon1 = remember { Path() }
    val ribbon2 = remember { Path() }
    val ribbon3 = remember { Path() }

    val bgBrush = remember(palette.backgroundTop, palette.backgroundMid, palette.backgroundBottom) {
        Brush.verticalGradient(
            0f to palette.backgroundTop,
            0.52f to palette.backgroundMid,
            1f to palette.backgroundBottom
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val ribbonStroke1 = Stroke(width = 108.dp.toPx(), cap = StrokeCap.Round)
                val ribbonStroke2 = Stroke(width = 132.dp.toPx(), cap = StrokeCap.Round)
                val ribbonStroke3 = Stroke(width = 70.dp.toPx(), cap = StrokeCap.Round)
                val streakH = 1.1.dp.toPx()
                val streakR = CornerRadius(1.dp.toPx())
                val iceFlashStroke = 0.85.dp.toPx()
                val snowSpokeStroke = 0.75.dp.toPx()
                val snowBranchStroke = 0.65.dp.toPx()
                val starArmStroke = 0.9.dp.toPx()
                val meteorStroke = 1.6.dp.toPx()
                val meteorDotR = 1.7.dp.toPx()
                val connectOuterStrokeBase = 18.dp.toPx()
                val connectInnerStrokeBase = 8.dp.toPx()
                val disconnectOuterStrokeBase = 14.dp.toPx()
                val disconnectInnerStrokeBase = 6.dp.toPx()

                // Static size/palette-dependent brushes cached once per resize/palette change
                val vignetteBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to Color.Transparent,
                        0.60f to Color.Transparent,
                        1f to palette.backgroundBottom.copy(alpha = 0.52f)
                    ),
                    center = Offset(w * 0.5f, h * 0.46f),
                    radius = (w * 0.95f).coerceAtLeast(1f)
                )
                val bottomFadeBrush = Brush.verticalGradient(
                    0.74f to Color.Transparent,
                    1f to palette.backgroundBottom.copy(alpha = 0.68f)
                )
                val topSheenBrush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.05f),
                    0.14f to Color.Transparent
                )
                val unitCurtainA = Brush.verticalGradient(
                    0f to palette.auroraA,
                    0.48f to palette.accentGlow.copy(alpha = 0.48f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = 1f
                )
                val unitCurtainB = Brush.verticalGradient(
                    0f to palette.auroraB,
                    0.48f to palette.accentGlow.copy(alpha = 0.45f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = 1f
                )
                val ribbonBrush1 = Brush.verticalGradient(
                    0f to palette.auroraA,
                    0.5f to palette.auroraB.copy(alpha = 0.42f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = (h * 0.42f).coerceAtLeast(1f)
                )
                val ribbonBrush2 = Brush.verticalGradient(
                    0f to palette.auroraB,
                    0.55f to palette.accent.copy(alpha = 0.36f),
                    1f to Color.Transparent,
                    startY = h * 0.05f,
                    endY = (h * 0.55f).coerceAtLeast(h * 0.05f + 1f)
                )
                val ribbonBrush3 = Brush.verticalGradient(
                    0f to palette.accentGlow,
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = (h * 0.32f).coerceAtLeast(1f)
                )
                val centerGlowRadius = (w * 0.82f).coerceAtLeast(1f)
                val centerGlowBrush = Brush.radialGradient(
                    colors = listOf(
                        palette.accent,
                        palette.accentDeep.copy(alpha = 0.36f),
                        Color.Transparent
                    ),
                    center = Offset.Zero,
                    radius = centerGlowRadius
                )
                val bottomGlowRadius = (w * 0.72f).coerceAtLeast(1f)
                val bottomGlowCenter = Offset(w * 1.02f, h * 0.86f)
                val bottomGlowBrush = Brush.radialGradient(
                    colors = listOf(
                        palette.auroraB,
                        Color.Transparent
                    ),
                    center = bottomGlowCenter,
                    radius = bottomGlowRadius
                )

                val particleColor = when (config.particleType) {
                    "sakura" -> Color(0xFFFFB3D4)
                    "snow" -> Color(0xFFF2FDFF)
                    "ice_dust" -> Color(0xFFDDF8FF)
                    "fireflies" -> Color(0xFFFFD86B)
                    "stars" -> Color(0xFFFFF8E7)
                    else -> palette.particleTint
                }
                val fireflyHaloColor = Color(0xFFFFB732)
                val fireflyCoreColor = Color(0xFFFFF7D6)
                val sakuraHighlight = Color(0xFFFFE5F2)
                val starBlue = Color(0xFFD9F0FF)
                val starRose = Color(0xFFFFDFEC)

                onDrawBehind {
                    if (w <= 1f || h <= 1f) return@onDrawBehind
                    val t = tickTimeState.floatValue
                    val glowStrength = glowStrengthState.value
                    val connectedness = connectednessState.value
                    val drift = animatedDriftState?.value ?: 0f

                    val ribbonAlpha = (0.16f + 0.12f * connectedness) * (if (config.liquidGlass) 1f else 0.72f)
                    fun buildRibbon(path: Path, baseY: Float, amp: Float, phase: Float, freq: Float) {
                        path.rewind()
                        var x = -w * 0.18f
                        val endX = w * 1.18f
                        val step = (endX - x) / 20f
                        var i = 0
                        path.moveTo(x, baseY + sin(phase) * amp)
                        while (x < endX) {
                            x += step
                            i++
                            val y = baseY +
                                sin(phase + i * freq) * amp +
                                cos(phase * 0.62f + i * 0.51f) * amp * 0.42f
                            path.lineTo(x, y)
                        }
                    }

                    buildRibbon(ribbon1, h * 0.10f, h * 0.030f, drift, 1.02f)
                    buildRibbon(ribbon2, h * 0.185f, h * 0.042f, drift * 1.18f + 1.7f, 0.72f)
                    buildRibbon(ribbon3, h * 0.06f, h * 0.024f, -drift * 0.82f + 3.4f, 1.34f)

                    drawPath(
                        path = ribbon1,
                        brush = ribbonBrush1,
                        alpha = ribbonAlpha,
                        style = ribbonStroke1,
                        blendMode = BlendMode.Screen
                    )
                    drawPath(
                        path = ribbon2,
                        brush = ribbonBrush2,
                        alpha = ribbonAlpha * 0.82f,
                        style = ribbonStroke2,
                        blendMode = BlendMode.Screen
                    )
                    drawPath(
                        path = ribbon3,
                        brush = ribbonBrush3,
                        alpha = ribbonAlpha * 0.62f,
                        style = ribbonStroke3,
                        blendMode = BlendMode.Screen
                    )

                    // Zero-allocation volumetric aurora light curtains using cached unit vertical gradients
                    val curtainAlpha = (0.048f + 0.055f * connectedness) * (if (config.liquidGlass) 1f else 0.7f)
                    for (cIdx in 0 until 4) {
                        val normX = 0.16f + cIdx * 0.23f + sin(drift * 0.7f + cIdx * 1.45f) * 0.045f
                        val beamW = w * (0.10f + 0.03f * sin(drift * 0.9f + cIdx * 2.1f))
                        val beamH = h * (0.28f + 0.10f * cos(drift * 0.6f + cIdx * 1.7f) + 0.06f * connectedness)
                        val beamX = normX * w - beamW * 0.5f
                        withTransform({
                            translate(beamX, 0f)
                            scale(beamW, beamH, pivot = Offset.Zero)
                        }) {
                            drawRect(
                                brush = if (cIdx % 2 == 0) unitCurtainA else unitCurtainB,
                                topLeft = Offset.Zero,
                                size = Size(1f, 1f),
                                alpha = curtainAlpha,
                                blendMode = BlendMode.Screen
                            )
                        }
                    }

                    if (config.ambientEnabled) {
                        for (i in breeze.indices) {
                            val line = breeze[i]
                            val bx = (((line.x + t * line.speed) % 1.34f) - 0.17f) * w
                            val by = line.y * h + sin(t * 0.55f + line.y * 7.3f) * h * 0.014f
                            val len = line.length * w
                            val ba = line.alpha * (0.75f + 0.30f * connectedness)
                            drawRoundRect(
                                color = Color.White.copy(alpha = ba * 0.32f),
                                topLeft = Offset(bx, by),
                                size = Size(len, streakH),
                                cornerRadius = streakR
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = ba * 0.72f),
                                topLeft = Offset(bx + len * 0.22f, by),
                                size = Size(len * 0.56f, streakH),
                                cornerRadius = streakR
                            )
                        }

                        for (i in bokeh.indices) {
                            val orb = bokeh[i]
                            val ox = orb.x * w + sin(t * 0.21f * orb.speed + orb.phase) * w * 0.045f
                            val oy = orb.y * h + cos(t * 0.17f * orb.speed + orb.phase) * h * 0.034f
                            val r = orb.radius * w * (0.9f + 0.1f * sin(t * 0.6f + orb.phase))
                            val oa = orb.alpha * (0.7f + 0.32f * connectedness)
                            val orbCenter = Offset(ox, oy)
                            val tint = if (i % 2 == 0) palette.auroraB else palette.accentGlow
                            drawCircle(color = tint.copy(alpha = oa * 0.34f), radius = r, center = orbCenter)
                            drawCircle(color = tint.copy(alpha = oa * 0.42f), radius = r * 0.62f, center = orbCenter)
                            drawCircle(color = tint.copy(alpha = oa * 0.30f), radius = r * 0.30f, center = orbCenter)
                        }
                    }

                    val centerX = w * 0.5f + cos(drift * 0.9f) * w * 0.035f
                    val centerY = h * 0.36f + sin(drift * 0.7f) * h * 0.02f
                    withTransform({ translate(centerX, centerY) }) {
                        drawCircle(
                            brush = centerGlowBrush,
                            center = Offset.Zero,
                            radius = centerGlowRadius,
                            alpha = glowStrength
                        )
                    }

                    drawCircle(
                        brush = bottomGlowBrush,
                        center = bottomGlowCenter,
                        radius = bottomGlowRadius,
                        alpha = glowStrength * 0.32f
                    )

                    // Outward aurora ripple on VPN connect
                    val waveP = connectWave.value
                    if (waveP > 0.002f && waveP < 0.998f) {
                        val waveCenter = Offset(w * 0.5f, h * 0.42f)
                        val maxR = maxOf(w, h) * 0.92f
                        val waveR = w * 0.14f + maxR * waveP
                        val waveFade = (1f - waveP) * (1f - waveP)
                        drawCircle(
                            color = palette.accentGlow.copy(alpha = 0.34f * waveFade),
                            radius = waveR,
                            center = waveCenter,
                            style = Stroke(width = (connectOuterStrokeBase * (1f - waveP * 0.55f)).coerceAtLeast(2f)),
                            blendMode = BlendMode.Screen
                        )
                        drawCircle(
                            color = palette.auroraB.copy(alpha = 0.22f * waveFade),
                            radius = (waveR * 0.76f).coerceAtLeast(1f),
                            center = waveCenter,
                            style = Stroke(width = (connectInnerStrokeBase * (1f - waveP * 0.4f)).coerceAtLeast(1.5f)),
                            blendMode = BlendMode.Screen
                        )
                    }

                    // Inward-collapsing cool-down wave on VPN disconnect
                    val discP = disconnectWave.value
                    if (discP > 0.002f && discP < 0.998f) {
                        val waveCenter = Offset(w * 0.5f, h * 0.42f)
                        val maxR = maxOf(w, h) * 0.80f
                        val env = sin(discP * PI.toFloat())
                        val outerR = (maxR * (1f - discP * 0.84f)).coerceAtLeast(w * 0.10f)
                        val innerR = (outerR * 1.18f).coerceAtLeast(w * 0.12f)
                        drawCircle(
                            color = palette.glassBorder.copy(alpha = 0.34f * env),
                            radius = outerR,
                            center = waveCenter,
                            style = Stroke(width = (disconnectOuterStrokeBase * (0.45f + 0.55f * (1f - discP))).coerceAtLeast(2f)),
                            blendMode = BlendMode.Screen
                        )
                        drawCircle(
                            color = palette.accentGlow.copy(alpha = 0.22f * env),
                            radius = innerR,
                            center = waveCenter,
                            style = Stroke(width = (disconnectInnerStrokeBase * (1f - discP * 0.5f)).coerceAtLeast(1.5f)),
                            blendMode = BlendMode.Screen
                        )
                    }

                    if (particles.isNotEmpty()) {
                        val particleType = config.particleType
                        for (i in particles.indices) {
                            val p = particles[i]
                            val driftX = when (particleType) {
                                "fireflies" -> (sin(t * 0.55f + p.phase) + 0.45f * cos(t * 0.31f + p.phase * 1.9f)) * p.driftAmp * 1.35f
                                "stars" -> sin(t * 0.16f + p.phase) * p.driftAmp * 0.18f
                                else -> sin(t * 0.8f + p.phase) * p.driftAmp
                            }
                            val px = (p.x + driftX) * w
                            val py = p.y * h
                            val twinkle = 0.55f + 0.45f * sin(t * 1.3f + p.phase * 2.1f)
                            val r = p.radius * density * 0.5f
                            when (particleType) {
                                "sakura" -> {
                                    val tumble = 0.42f + 0.58f * kotlin.math.abs(cos(t * 1.85f + p.phase))
                                    val pa = (p.alpha * twinkle * 0.92f).coerceIn(0f, 1f)
                                    withTransform({
                                        translate(px, py)
                                        rotate(p.angle, pivot = Offset.Zero)
                                        scale(r * 1.48f * tumble, r * 1.48f, pivot = Offset.Zero)
                                    }) {
                                        drawPath(petal, color = particleColor.copy(alpha = pa))
                                        drawPath(petal, color = sakuraHighlight.copy(alpha = pa * 0.36f))
                                    }
                                }

                                "ice_dust" -> {
                                    val ia = (p.alpha * twinkle * 0.84f).coerceIn(0f, 1f)
                                    withTransform({
                                        translate(px, py)
                                        rotate(p.angle, pivot = Offset.Zero)
                                        scale(r * 1.25f, r * 1.25f, pivot = Offset.Zero)
                                    }) {
                                        drawPath(diamond, color = particleColor.copy(alpha = ia))
                                    }
                                    if (twinkle > 0.86f && p.depth > 0.85f) {
                                        val flash = ((twinkle - 0.86f) / 0.14f) * ia
                                        val arm = r * 2.6f
                                        drawLine(
                                            Color.White.copy(alpha = flash * 0.85f),
                                            Offset(px - arm, py),
                                            Offset(px + arm, py),
                                            strokeWidth = iceFlashStroke,
                                            cap = StrokeCap.Round
                                        )
                                        drawLine(
                                            Color.White.copy(alpha = flash * 0.85f),
                                            Offset(px, py - arm),
                                            Offset(px, py + arm),
                                            strokeWidth = iceFlashStroke,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }

                                "snow" -> {
                                    val sa = (p.alpha * twinkle).coerceIn(0f, 1f)
                                    val center = Offset(px, py)
                                    drawCircle(
                                        color = particleColor.copy(alpha = sa * 0.15f),
                                        radius = r * 3.0f,
                                        center = center
                                    )
                                    drawCircle(
                                        color = particleColor.copy(alpha = sa * 0.32f),
                                        radius = r * 1.7f,
                                        center = center
                                    )
                                    drawCircle(
                                        color = particleColor.copy(alpha = sa),
                                        radius = r * 0.85f,
                                        center = center
                                    )
                                    if (p.radius > 1.95f) {
                                        val arm = r * (2.3f + 0.35f * twinkle)
                                        val rotRad = p.angle * 0.017453292f
                                        val spokeColor = particleColor.copy(alpha = sa * 0.72f)
                                        val branchColor = particleColor.copy(alpha = sa * 0.58f)
                                        val branch = arm * 0.30f
                                        for (spoke in 0 until 6) {
                                            val a = rotRad + spoke * 1.0471976f
                                            val dx = cos(a)
                                            val dy = sin(a)
                                            val tip = Offset(px + dx * arm, py + dy * arm)
                                            drawLine(
                                                color = spokeColor,
                                                start = center,
                                                end = tip,
                                                strokeWidth = snowSpokeStroke,
                                                cap = StrokeCap.Round
                                            )
                                            val bx = px + dx * arm * 0.62f
                                            val by = py + dy * arm * 0.62f
                                            val branchBase = Offset(bx, by)
                                            val ba1 = a + 0.65f
                                            drawLine(
                                                color = branchColor,
                                                start = branchBase,
                                                end = Offset(bx + cos(ba1) * branch, by + sin(ba1) * branch),
                                                strokeWidth = snowBranchStroke,
                                                cap = StrokeCap.Round
                                            )
                                            val ba2 = a - 0.65f
                                            drawLine(
                                                color = branchColor,
                                                start = branchBase,
                                                end = Offset(bx + cos(ba2) * branch, by + sin(ba2) * branch),
                                                strokeWidth = snowBranchStroke,
                                                cap = StrokeCap.Round
                                            )
                                        }
                                    }
                                }

                                "aurora" -> {
                                    val aa = (p.alpha * twinkle).coerceIn(0f, 1f)
                                    val center = Offset(px, py)
                                    val tint = when (p.tintVariant) {
                                        0 -> particleColor
                                        1 -> palette.auroraB
                                        else -> palette.accentGlow
                                    }
                                    drawCircle(color = tint.copy(alpha = aa * 0.14f), radius = r * 3.1f, center = center)
                                    drawCircle(color = tint.copy(alpha = aa * 0.34f), radius = r * 1.75f, center = center)
                                    drawCircle(color = Color.White.copy(alpha = aa * 0.72f), radius = r * 0.62f, center = center)
                                }

                                "fireflies" -> {
                                    val rawPulse = 0.5f + 0.5f * sin(t * (0.95f + p.speedY * 14f) + p.phase * 1.7f)
                                    val pulse = 0.22f + 0.78f * rawPulse * rawPulse
                                    val a = (p.alpha * pulse).coerceIn(0f, 1f)
                                    val center = Offset(px, py)
                                    drawCircle(
                                        color = fireflyHaloColor.copy(alpha = a * 0.14f),
                                        radius = r * 4.4f,
                                        center = center
                                    )
                                    drawCircle(
                                        color = particleColor.copy(alpha = a * 0.36f),
                                        radius = r * 2.15f,
                                        center = center
                                    )
                                    drawCircle(
                                        color = fireflyCoreColor.copy(alpha = (a * 1.15f).coerceAtMost(0.96f)),
                                        radius = r * 0.75f,
                                        center = center
                                    )
                                }

                                "stars" -> {
                                    val rawSpark = 0.5f + 0.5f * sin(t * (1.4f + p.speedY * 22f) + p.phase * 2.7f)
                                    val spark = 0.28f + 0.72f * rawSpark * rawSpark
                                    val a = (p.alpha * spark).coerceIn(0f, 1f)
                                    val center = Offset(px, py)
                                    val starTint = when (p.tintVariant) {
                                        0 -> particleColor
                                        1 -> starBlue
                                        else -> starRose
                                    }
                                    if (p.radius > 2.35f) {
                                        drawCircle(
                                            color = palette.particleTint.copy(alpha = a * 0.20f),
                                            radius = r * 2.5f,
                                            center = center
                                        )
                                        val s = r * (1.9f + 0.48f * spark)
                                        withTransform({
                                            translate(px, py)
                                            scale(s, s, pivot = Offset.Zero)
                                        }) {
                                            drawPath(star4, color = starTint.copy(alpha = (a * 1.05f).coerceAtMost(0.96f)))
                                        }
                                    } else {
                                        drawCircle(
                                            color = starTint.copy(alpha = a * 0.92f),
                                            radius = r * 0.64f,
                                            center = center
                                        )
                                    }
                                }

                                else -> {
                                    val ea = (p.alpha * twinkle).coerceIn(0f, 1f)
                                    val center = Offset(px, py)
                                    drawCircle(color = particleColor.copy(alpha = ea * 0.22f), radius = r * 2.1f, center = center)
                                    drawCircle(color = particleColor.copy(alpha = ea), radius = r, center = center)
                                    if (p.radius > 2.4f) {
                                        val arm = r * 2.2f
                                        drawLine(
                                            particleColor.copy(alpha = ea * 0.58f),
                                            Offset(px - arm, py),
                                            Offset(px + arm, py),
                                            strokeWidth = starArmStroke,
                                            cap = StrokeCap.Round
                                        )
                                        drawLine(
                                            particleColor.copy(alpha = ea * 0.58f),
                                            Offset(px, py - arm),
                                            Offset(px, py + arm),
                                            strokeWidth = starArmStroke,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }
                            }
                        }
                        if (particleType == "stars") {
                            for (slot in 0 until 2) {
                                val period = if (slot == 0) 8.6f else 13.4f
                                val offset = if (slot == 0) 2.2f else 7.9f
                                val duration = 0.72f
                                val elapsed = t + offset
                                val phaseTime = elapsed % period
                                if (phaseTime < duration) {
                                    val cycleIdx = (elapsed / period).toInt()
                                    val progress = phaseTime / duration
                                    val env = sin(progress * PI.toFloat())
                                    val seed = cycleIdx * 37 + slot * 101
                                    val startX = (0.18f + ((seed * 29) % 72) / 100f) * w
                                    val startY = (0.05f + ((seed * 17) % 34) / 100f) * h
                                    val dirX = if (slot == 0) -1f else 1f
                                    val travelX = dirX * w * 0.34f
                                    val travelY = h * 0.19f
                                    val headX = startX + travelX * progress
                                    val headY = startY + travelY * progress
                                    val tailFrac = (0.28f * env).coerceAtLeast(0.04f)
                                    val tailX = headX - travelX * tailFrac
                                    val tailY = headY - travelY * tailFrac
                                    val meteorAlpha = 0.78f * env
                                    val tailBrush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            palette.accentGlow.copy(alpha = meteorAlpha * 0.45f),
                                            Color.White.copy(alpha = meteorAlpha)
                                        ),
                                        start = Offset(tailX, tailY),
                                        end = Offset(headX, headY)
                                    )
                                    drawLine(
                                        brush = tailBrush,
                                        start = Offset(tailX, tailY),
                                        end = Offset(headX, headY),
                                        strokeWidth = meteorStroke,
                                        cap = StrokeCap.Round
                                    )
                                    drawCircle(
                                        color = Color.White.copy(alpha = meteorAlpha),
                                        radius = meteorDotR,
                                        center = Offset(headX, headY)
                                    )
                                }
                            }
                        }
                    }

                    drawRect(vignetteBrush)
                    drawRect(bottomFadeBrush)
                    drawRect(topSheenBrush)
                }
            }
    ) {
        content()
    }
}

private fun rainbowBrush(phase: Float, palette: AuroraPalette): Brush {
    val rad = (phase * PI / 180.0).toFloat()
    val dx = cos(rad) * 1200f
    val dy = sin(rad) * 1200f
    return Brush.linearGradient(
        colors = listOf(
            palette.accentGlow,
            Color(0xFF5CE1FF),
            Color(0xFF8E8BFF),
            Color(0xFFFF6FD8),
            Color(0xFFFFC857),
            palette.accent
        ),
        start = Offset(1200f - dx, 1200f - dy),
        end = Offset(1200f + dx, 1200f + dy)
    )
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    rainbowHighlight: Boolean = false,
    borderWidth: Dp = 1.dp,
    animatedSheen: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val showOutline = config.rainbowBorder

    if (rainbowHighlight && showOutline) {
        val themedBrush = Brush.linearGradient(
            listOf(
                palette.accentGlow.copy(alpha = 0.94f),
                palette.accent.copy(alpha = 0.86f),
                palette.accentDeep.copy(alpha = 0.78f)
            )
        )
        GlassSurface(
            modifier = modifier,
            shape = shape,
            borderWidth = 1.65.dp,
            borderBrush = themedBrush,
            rainbow = true,
            animatedSheen = animatedSheen,
            onClick = onClick,
            content = content
        )
    } else {
        val opacity = config.glassOpacity.coerceIn(0.08f, 0.96f)
        val outlineStrength = if (showOutline) 1f else 0.16f
        val standard = Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = (0.14f + 0.14f * (1f - opacity)) * outlineStrength),
                palette.glassBorder.copy(alpha = (0.24f + 0.22f * opacity) * outlineStrength)
            )
        )
        GlassSurface(
            modifier = modifier,
            shape = shape,
            borderWidth = if (showOutline) borderWidth else 0.5.dp,
            borderBrush = standard,
            rainbow = false,
            animatedSheen = animatedSheen,
            onClick = onClick,
            content = content
        )
    }
}

@Composable
private fun GlassSurface(
    modifier: Modifier,
    shape: Shape,
    borderWidth: Dp,
    borderBrush: Brush,
    rainbow: Boolean,
    animatedSheen: Boolean,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val isWindowActive = LocalWindowActive.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current

    val scaleState = animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "glassScale"
    )

    val sheenState = if (config.liquidGlass && animatedSheen && isWindowActive) {
        val sheenTransition = rememberInfiniteTransition(label = "glassSheen")
        sheenTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(9200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sheen"
        )
    } else null

    val baseOpacity = config.glassOpacity.coerceIn(0.08f, 0.96f)
    val topAlpha = (baseOpacity * 0.96f).coerceIn(0.06f, 0.96f)
    val midAlpha = (baseOpacity * 0.84f).coerceIn(0.05f, 0.92f)
    val botAlpha = (baseOpacity * 0.72f).coerceIn(0.04f, 0.88f)
    val container = remember(palette.glassSurface, palette.surface, palette.backgroundMid, topAlpha, midAlpha, botAlpha) {
        Brush.verticalGradient(
            listOf(
                palette.glassSurface.copy(alpha = topAlpha),
                palette.surface.copy(alpha = midAlpha),
                palette.backgroundMid.copy(alpha = botAlpha)
            )
        )
    }

    val dynamicElevation = if (rainbow) {
        (8f + 10f * baseOpacity).dp
    } else {
        (baseOpacity * 7f).dp
    }
    val liquidGlassModifier = if (config.liquidGlass) {
        val specularStrength = (0.08f + 0.10f * (1f - baseOpacity * 0.5f)).coerceIn(0.06f, 0.18f)
        val innerBorderBrush = remember {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.15f),
                    Color.Transparent,
                    Color.Black.copy(alpha = 0.10f)
                )
            )
        }
        Modifier
            .drawWithCache {
                val topSpecular = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = specularStrength),
                    0.20f to Color.White.copy(alpha = specularStrength * 0.28f),
                    0.55f to Color.Transparent
                )
                val cornerGlow = Brush.radialGradient(
                    colors = listOf(
                        palette.accentGlow.copy(alpha = 0.08f * (0.4f + 0.6f * (1f - baseOpacity))),
                        Color.Transparent
                    ),
                    center = Offset(0f, 0f),
                    radius = 520f
                )
                val bottomInnerShadow = Brush.verticalGradient(
                    0.62f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.16f)
                )
                val sheenColors = listOf(
                    Color.Transparent,
                    Color.White.copy(alpha = 0.085f),
                    Color.Transparent
                )
                onDrawBehind {
                    drawRect(topSpecular)
                    drawRect(cornerGlow)
                    if (sheenState != null) {
                        val sheen = sheenState.value
                        val band = size.width * 0.55f
                        val travel = size.width * 2.4f
                        val startX = -band + sheen * travel
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = sheenColors,
                                start = Offset(startX, size.height),
                                end = Offset(startX + band, 0f)
                            )
                        )
                    }
                    drawRect(bottomInnerShadow)
                }
            }
            .border(0.7.dp, innerBorderBrush, shape)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = dynamicElevation,
                shape = shape,
                clip = false,
                ambientColor = if (rainbow) palette.accent.copy(alpha = 0.48f)
                else Color.Black.copy(alpha = 0.24f * baseOpacity),
                spotColor = if (rainbow) palette.accentGlow.copy(alpha = 0.40f)
                else Color.Black.copy(alpha = 0.30f * baseOpacity)
            )
            .clip(shape)
            .background(container)
            .border(BorderStroke(borderWidth, borderBrush), shape)
            .then(liquidGlassModifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null
                    ) {
                        if (config.hapticsEnabled) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onClick()
                    }
                } else Modifier
            )
    ) {
        content()
    }
}

enum class AuroraGlyph {
    Power, Refresh, Plus, Sliders, ChevronDown, ChevronRight, Check, Close,
    Search, Bolt, Shield, Globe, Apps, Clock, ArrowUpRight, Trash, Lock
}
@Composable
fun AuroraIcon(
    glyph: AuroraGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
    strokeScale: Float = 0.085f
) {
    Canvas(modifier) {
        drawGlyph(glyph, tint, strokeScale)
    }
}

private fun DrawScope.drawGlyph(glyph: AuroraGlyph, tint: Color, strokeScale: Float) {
    val s = size.minDimension
    val sw = s * strokeScale
    fun p(x: Float, y: Float) = Offset(s * x, s * y)
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (glyph) {
        AuroraGlyph.Power -> {
            drawArc(
                color = tint,
                startAngle = -54f,
                sweepAngle = 288f,
                useCenter = false,
                topLeft = Offset(s * 0.17f, s * 0.23f),
                size = Size(s * 0.66f, s * 0.66f),
                style = stroke
            )
            drawLine(tint, p(0.5f, 0.09f), p(0.5f, 0.44f), sw, StrokeCap.Round)
        }

        AuroraGlyph.Refresh -> {
            drawArc(
                color = tint,
                startAngle = 42f,
                sweepAngle = 286f,
                useCenter = false,
                topLeft = Offset(s * 0.18f, s * 0.18f),
                size = Size(s * 0.64f, s * 0.64f),
                style = stroke
            )
            val arrow = Path().apply {
                moveTo(s * 0.72f, s * 0.12f)
                lineTo(s * 0.84f, s * 0.30f)
                lineTo(s * 0.62f, s * 0.34f)
            }
            drawPath(arrow, tint, style = stroke)
        }

        AuroraGlyph.Plus -> {
            drawLine(tint, p(0.5f, 0.22f), p(0.5f, 0.78f), sw, StrokeCap.Round)
            drawLine(tint, p(0.22f, 0.5f), p(0.78f, 0.5f), sw, StrokeCap.Round)
        }

        AuroraGlyph.Sliders -> {
            val knobs = listOf(0.36f to 0.30f, 0.66f to 0.50f, 0.44f to 0.70f)
            knobs.forEach { (kx, y) ->
                drawLine(tint.copy(alpha = 0.55f), p(0.18f, y), p(0.82f, y), sw * 0.72f, StrokeCap.Round)
                drawCircle(tint, sw * 0.95f, p(kx, y))
            }
        }

        AuroraGlyph.ChevronDown -> {
            drawPath(
                Path().apply {
                    moveTo(s * 0.30f, s * 0.42f)
                    lineTo(s * 0.50f, s * 0.63f)
                    lineTo(s * 0.70f, s * 0.42f)
                },
                tint,
                style = stroke
            )
        }

        AuroraGlyph.ChevronRight -> {
            drawPath(
                Path().apply {
                    moveTo(s * 0.42f, s * 0.30f)
                    lineTo(s * 0.62f, s * 0.50f)
                    lineTo(s * 0.42f, s * 0.70f)
                },
                tint,
                style = stroke
            )
        }

        AuroraGlyph.Check -> {
            drawPath(
                Path().apply {
                    moveTo(s * 0.24f, s * 0.53f)
                    lineTo(s * 0.44f, s * 0.72f)
                    lineTo(s * 0.78f, s * 0.29f)
                },
                tint,
                style = stroke
            )
        }

        AuroraGlyph.Close -> {
            drawLine(tint, p(0.28f, 0.28f), p(0.72f, 0.72f), sw, StrokeCap.Round)
            drawLine(tint, p(0.72f, 0.28f), p(0.28f, 0.72f), sw, StrokeCap.Round)
        }

        AuroraGlyph.Search -> {
            drawCircle(tint, s * 0.27f, p(0.44f, 0.44f), style = stroke)
            drawLine(tint, p(0.65f, 0.65f), p(0.83f, 0.83f), sw, StrokeCap.Round)
        }

        AuroraGlyph.Bolt -> {
            val path = Path().apply {
                moveTo(s * 0.56f, s * 0.06f)
                lineTo(s * 0.22f, s * 0.57f)
                lineTo(s * 0.46f, s * 0.57f)
                lineTo(s * 0.41f, s * 0.94f)
                lineTo(s * 0.79f, s * 0.42f)
                lineTo(s * 0.54f, s * 0.42f)
                close()
            }
            drawPath(path, tint)
        }

        AuroraGlyph.Shield -> {
            val path = Path().apply {
                moveTo(s * 0.5f, s * 0.08f)
                lineTo(s * 0.84f, s * 0.22f)
                lineTo(s * 0.79f, s * 0.52f)
                lineTo(s * 0.5f, s * 0.91f)
                lineTo(s * 0.21f, s * 0.52f)
                lineTo(s * 0.16f, s * 0.22f)
                close()
            }
            drawPath(path, tint, style = stroke)
        }

        AuroraGlyph.Globe -> {
            drawCircle(tint, s * 0.34f, p(0.5f, 0.5f), style = stroke)
            drawOval(
                tint,
                topLeft = Offset(s * 0.34f, s * 0.16f),
                size = Size(s * 0.32f, s * 0.68f),
                style = stroke
            )
            drawLine(tint, p(0.16f, 0.5f), p(0.84f, 0.5f), sw * 0.8f, StrokeCap.Round)
        }

        AuroraGlyph.Apps -> {
            val dots = listOf(0.3f, 0.5f, 0.7f)
            for (x in dots) for (y in dots) {
                drawCircle(tint.copy(alpha = 0.9f), sw * 0.82f, p(x, y))
            }
        }

        AuroraGlyph.Clock -> {
            drawCircle(tint, s * 0.35f, p(0.5f, 0.5f), style = stroke)
            drawLine(tint, p(0.5f, 0.5f), p(0.5f, 0.30f), sw, StrokeCap.Round)
            drawLine(tint, p(0.5f, 0.5f), p(0.66f, 0.58f), sw, StrokeCap.Round)
        }

        AuroraGlyph.ArrowUpRight -> {
            drawLine(tint, p(0.28f, 0.72f), p(0.72f, 0.28f), sw, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(s * 0.42f, s * 0.28f)
                    lineTo(s * 0.72f, s * 0.28f)
                    lineTo(s * 0.72f, s * 0.58f)
                },
                tint,
                style = stroke
            )
        }

        AuroraGlyph.Trash -> {
            drawLine(tint, p(0.22f, 0.29f), p(0.78f, 0.29f), sw, StrokeCap.Round)
            drawLine(tint, p(0.42f, 0.20f), p(0.58f, 0.20f), sw * 0.9f, StrokeCap.Round)
            drawRoundRect(
                tint,
                topLeft = Offset(s * 0.30f, s * 0.36f),
                size = Size(s * 0.40f, s * 0.50f),
                cornerRadius = CornerRadius(s * 0.10f),
                style = stroke
            )
            drawLine(tint.copy(alpha = 0.7f), p(0.44f, 0.48f), p(0.44f, 0.74f), sw * 0.7f, StrokeCap.Round)
            drawLine(tint.copy(alpha = 0.7f), p(0.56f, 0.48f), p(0.56f, 0.74f), sw * 0.7f, StrokeCap.Round)
        }

        AuroraGlyph.Lock -> {
            drawRoundRect(
                tint,
                topLeft = Offset(s * 0.28f, s * 0.46f),
                size = Size(s * 0.44f, s * 0.36f),
                cornerRadius = CornerRadius(s * 0.10f),
                style = stroke
            )
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(s * 0.35f, s * 0.24f),
                size = Size(s * 0.30f, s * 0.34f),
                style = stroke
            )
        }
    }
}

@Composable
fun AuroraIconButton(
    glyph: AuroraGlyph,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    tint: Color = LocalAuroraPalette.current.textPrimary,
    highlight: Boolean = false
) {
    val palette = LocalAuroraPalette.current
    LiquidGlassCard(
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        shape = CircleShape,
        rainbowHighlight = highlight,
        onClick = onClick
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AuroraIcon(
                glyph = glyph,
                tint = if (highlight) palette.accentGlow else tint,
                modifier = Modifier.size(size * 0.42f)
            )
        }
    }
}

@Composable
fun AuroraDivider(modifier: Modifier = Modifier) {
    val palette = LocalAuroraPalette.current
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        palette.glassBorder.copy(alpha = 0.45f),
                        Color.Transparent
                    )
                )
            )
    )
}

@Composable
fun AuroraSectionLabel(text: String, modifier: Modifier = Modifier) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = modifier.padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(width = 14.dp, height = 2.dp)
                .background(palette.accent.copy(alpha = 0.65f), RoundedCornerShape(50))
        )
        Text(
            text = text,
            color = palette.textSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.6.sp
        )
    }
}

@Composable
fun PulsingDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 7.dp
) {
    val isWindowActive = LocalWindowActive.current
    val pulseState = if (isWindowActive) {
        val transition = rememberInfiniteTransition(label = "pulseDot")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "pulse"
        )
    } else null
    Canvas(modifier.size(size)) {
        val p1 = pulseState?.value ?: 0f
        val p2 = (p1 + 0.5f) % 1f
        val radius = this.size.minDimension / 2f
        val a1 = (1f - p1) * (1f - p1) * 0.52f
        val a2 = (1f - p2) * (1f - p2) * 0.42f
        drawCircle(color.copy(alpha = a1), radius = radius * (0.95f + p1 * 1.95f))
        drawCircle(color.copy(alpha = a2), radius = radius * (0.95f + p2 * 1.95f))
        drawCircle(color, radius = radius * 0.62f)
        drawCircle(Color.White.copy(alpha = 0.65f), radius = radius * 0.24f)
    }
}

@Composable
fun AuroraProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp
) {
    val palette = LocalAuroraPalette.current
    val isWindowActive = LocalWindowActive.current
    val animatedState = animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = AuroraMotion.outTween(700),
        label = "progress"
    )
    val shimmerState = if (isWindowActive) {
        rememberInfiniteTransition(label = "progressShimmer").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer"
        )
    } else null
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val animated = animatedState.value
        val shimmer = shimmerState?.value ?: 0f
        val r = size.height / 2f
        drawRoundRect(
            color = palette.glassBorder.copy(alpha = 0.28f),
            cornerRadius = CornerRadius(r)
        )
        if (animated > 0.001f) {
            val fillWidth = (size.width * animated).coerceAtLeast(size.height)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(palette.accentDeep, palette.accent, palette.accentGlow)
                ),
                size = Size(fillWidth, size.height),
                cornerRadius = CornerRadius(r)
            )
            val sheenW = (fillWidth * 0.34f).coerceAtLeast(size.height * 2f)
            val sheenX = -sheenW + shimmer * (fillWidth + sheenW)
            val clippedStart = sheenX.coerceIn(0f, fillWidth)
            val clippedEnd = (sheenX + sheenW).coerceIn(0f, fillWidth)
            if (clippedEnd > clippedStart + 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.38f), Color.Transparent),
                        startX = sheenX,
                        endX = sheenX + sheenW
                    ),
                    topLeft = Offset(clippedStart, 0f),
                    size = Size(clippedEnd - clippedStart, size.height),
                    cornerRadius = CornerRadius(r)
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = size.height * 0.24f,
                center = Offset(fillWidth - r, size.height / 2f)
            )
        }
    }
}

@Composable
fun AuroraSegmented(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(palette.glassSurface.copy(alpha = 0.55f))
            .border(
                1.dp,
                palette.glassBorder.copy(alpha = 0.36f),
                RoundedCornerShape(50)
            )
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val background by animateColorAsState(
                targetValue = if (selected) palette.accent.copy(alpha = 0.18f) else Color.Transparent,
                animationSpec = AuroraMotion.smoothTween(280),
                label = "segBg$index"
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) palette.accentGlow else palette.textSecondary,
                animationSpec = AuroraMotion.smoothTween(280),
                label = "segText$index"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(background)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = textColor,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}
