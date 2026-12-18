package com.aurora.proxy.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import com.aurora.proxy.ui.theme.AuroraPalette
import com.aurora.proxy.ui.theme.LocalAuroraConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private data class Spark(
    val angle: Float,
    val speed: Float,
    val length: Float,
    val size: Float
)

private data class SnowflakeBurstItem(
    val angle: Float,
    val speed: Float,
    val size: Float,
    val spin: Float,
    val delayFraction: Float
)

private data class DustMote(
    val angleRad: Float,
    val distance: Float,
    val size: Float,
    val orbitTurns: Int,
    val bobCycles: Int,
    val twinkleCycles: Int,
    val spinTurns: Int,
    val phase: Float,
    val sparkle: Boolean
)

private fun randomLookTarget(rng: Random): Pair<Float, Float> {
    val roll = rng.nextFloat()
    return when {
        roll < 0.46f -> 0f to 0f
        roll < 0.64f -> -1f to 0.05f
        roll < 0.82f -> 1f to 0.05f
        roll < 0.92f -> 0.2f to -0.55f
        else -> -0.15f to 0.6f
    }
}

@Composable
fun SurfMascotButton(
    isConnected: Boolean,
    isConnecting: Boolean = false,
    pointerTarget: Offset? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScaleState = animateFloatAsState(
        targetValue = if (isPressed) 0.91f else 1f,
        animationSpec = spring(dampingRatio = 0.50f, stiffness = 620f),
        label = "pressScale"
    )

    val infinite = rememberInfiniteTransition(label = "surfik")

    val breatheState = infinite.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val orbitSpeed = animateFloatAsState(
        targetValue = if (isConnecting) 360f / 1.4f else 360f / 9.2f,
        animationSpec = tween(520, easing = FastOutSlowInEasing),
        label = "orbitSpeed"
    )
    val orbitState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    orbitState.floatValue = (orbitState.floatValue + orbitSpeed.value * dt) % 360f
                }
                last = now
            }
        }
    }

    val dustCycleState = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(26000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dustCycle"
    )

    val waveState = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave"
    )

    var idleLookX by remember { mutableFloatStateOf(0f) }
    var idleLookY by remember { mutableFloatStateOf(0f) }
    val targetLookX = pointerTarget?.x?.coerceIn(-1f, 1f) ?: idleLookX
    val targetLookY = pointerTarget?.y?.coerceIn(-1f, 1f) ?: idleLookY
    val lookXState = animateFloatAsState(
        targetValue = targetLookX,
        animationSpec = spring(
            dampingRatio = if (pointerTarget != null) 0.72f else 0.8f,
            stiffness = if (pointerTarget != null) 420f else 150f
        ),
        label = "lookX"
    )
    val lookYState = animateFloatAsState(
        targetValue = targetLookY,
        animationSpec = spring(
            dampingRatio = if (pointerTarget != null) 0.72f else 0.8f,
            stiffness = if (pointerTarget != null) 420f else 150f
        ),
        label = "lookY"
    )

    LaunchedEffect(isConnected, config.showMascot) {
        if (!config.showMascot) return@LaunchedEffect
        val rng = Random(System.nanoTime())
        while (true) {
            delay(1900L + rng.nextLong(0, 2100))
            val (x, y) = randomLookTarget(rng)
            idleLookX = x
            idleLookY = y
            delay(800L + rng.nextLong(0, 900))
        }
    }

    val blinkAmountState = remember { mutableFloatStateOf(1f) }
    val winkSideState = remember { mutableIntStateOf(0) }
    LaunchedEffect(isConnected, config.showMascot) {
        if (!config.showMascot) return@LaunchedEffect
        val rng = Random(System.nanoTime() xor 0x5EED)
        while (true) {
            delay(2400L + rng.nextLong(0, 3800))
            blinkAmountState.floatValue = 0.06f
            delay(92)
            blinkAmountState.floatValue = 1f
            if (rng.nextFloat() < 0.26f) {
                delay(150)
                blinkAmountState.floatValue = 0.06f
                delay(80)
                blinkAmountState.floatValue = 1f
            }
            if (isConnected && rng.nextFloat() < 0.18f) {
                winkSideState.intValue = if (rng.nextBoolean()) 1 else -1
                delay(170)
                winkSideState.intValue = 0
            }
        }
    }

    val celebrate = remember { Animatable(0f) }
    val snowBurst = remember { Animatable(0f) }
    val spinAngle = remember { Animatable(0f) }
    val wobbleAngle = remember { Animatable(0f) }
    val squintAmount = remember { Animatable(0f) }
    val leftArmLift = remember { Animatable(0f) }
    val rightArmLift = remember { Animatable(0f) }
    val leftArmAngle = remember { Animatable(0f) }
    val rightArmAngle = remember { Animatable(0f) }
    val armsInward = remember { Animatable(0f) }
    val blushBoost = remember { Animatable(0f) }
    val jellyX = remember { Animatable(1f) }
    val jellyY = remember { Animatable(1f) }
    var wasConnected by remember { mutableIntStateOf(if (isConnected) 1 else 0) }
    val trickJobRef = remember { arrayOfNulls<Job>(1) }

    var shapeMode by remember { mutableIntStateOf(0) }
    val shapeMorph = remember { Animatable(0f) }

    suspend fun resetGestureState() = coroutineScope {
        launch { leftArmLift.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 280f)) }
        launch { rightArmLift.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 280f)) }
        launch { leftArmAngle.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 280f)) }
        launch { rightArmAngle.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 280f)) }
        launch { armsInward.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 280f)) }
        launch { blushBoost.animateTo(0f, tween(260, easing = FastOutSlowInEasing)) }
        launch { squintAmount.animateTo(0f, tween(220, easing = FastOutSlowInEasing)) }
        launch { wobbleAngle.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = 320f)) }
    }

    suspend fun triggerWhooshSpin(direction: Float = 1f) = coroutineScope {
        val squintJob = launch {
            squintAmount.animateTo(1f, tween(110))
            delay(330)
            squintAmount.animateTo(0f, tween(240, easing = FastOutSlowInEasing))
        }
        val armJob = launch {
            launch { leftArmAngle.animateTo(-22f * direction, tween(140, easing = FastOutSlowInEasing)) }
            launch { rightArmAngle.animateTo(22f * direction, tween(140, easing = FastOutSlowInEasing)) }
            delay(360)
            launch { leftArmAngle.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 320f)) }
            launch { rightArmAngle.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 320f)) }
        }
        spinAngle.snapTo(0f)
        spinAngle.animateTo(
            targetValue = 360f * direction,
            animationSpec = tween(480, easing = CubicBezierEasing(0.18f, 0.9f, 0.28f, 1f))
        )
        spinAngle.snapTo(0f)
        wobbleAngle.snapTo(-11f * direction)
        wobbleAngle.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 380f)
        )
        squintJob.join()
        armJob.join()
    }

    suspend fun triggerSleepyTwirl(direction: Float = -1f) = coroutineScope {
        val cozyJob = launch {
            squintAmount.animateTo(0.85f, tween(150, easing = FastOutSlowInEasing))
            launch {
                jellyX.animateTo(1.10f, tween(130, easing = FastOutSlowInEasing))
                jellyX.animateTo(0.95f, tween(160, easing = FastOutSlowInEasing))
                jellyX.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 280f))
            }
            launch {
                jellyY.animateTo(0.90f, tween(130, easing = FastOutSlowInEasing))
                jellyY.animateTo(1.06f, tween(160, easing = FastOutSlowInEasing))
                jellyY.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 280f))
            }
            launch {
                leftArmLift.animateTo(-0.22f, tween(200, easing = FastOutSlowInEasing))
                delay(280)
                leftArmLift.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 260f))
            }
            launch {
                rightArmLift.animateTo(-0.22f, tween(200, easing = FastOutSlowInEasing))
                delay(280)
                rightArmLift.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 260f))
            }
            delay(460)
            squintAmount.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        }
        wobbleAngle.animateTo(12f * direction, tween(120, easing = FastOutSlowInEasing))
        spinAngle.snapTo(0f)
        spinAngle.animateTo(
            targetValue = 360f * direction,
            animationSpec = tween(580, easing = CubicBezierEasing(0.22f, 0.85f, 0.30f, 1f))
        )
        spinAngle.snapTo(0f)
        wobbleAngle.animateTo(-8f * direction, tween(130, easing = FastOutSlowInEasing))
        wobbleAngle.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = 0.58f, stiffness = 320f)
        )
        cozyJob.join()
    }

    suspend fun triggerJellyBounce() = coroutineScope {
        launch {
            jellyX.animateTo(1.12f, tween(110, easing = FastOutSlowInEasing))
            jellyX.animateTo(0.93f, tween(130, easing = FastOutSlowInEasing))
            jellyX.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 340f))
        }
        launch {
            jellyY.animateTo(0.89f, tween(110, easing = FastOutSlowInEasing))
            jellyY.animateTo(1.09f, tween(130, easing = FastOutSlowInEasing))
            jellyY.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 340f))
        }
    }

    suspend fun playExpressiveGesture(gestureId: Int) = coroutineScope {
        try {
            when (gestureId) {
                0 -> {
                    launch { squintAmount.animateTo(0.92f, tween(180)) }
                    launch { rightArmLift.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 280f)) }
                    repeat(3) {
                        rightArmAngle.animateTo(30f, tween(210, easing = FastOutSlowInEasing))
                        rightArmAngle.animateTo(-14f, tween(210, easing = FastOutSlowInEasing))
                    }
                }
                1 -> {

                    launch { squintAmount.animateTo(1f, tween(160)) }
                    launch { triggerJellyBounce() }
                    launch { leftArmLift.animateTo(1.05f, spring(dampingRatio = 0.55f, stiffness = 260f)) }
                    launch { rightArmLift.animateTo(1.05f, spring(dampingRatio = 0.55f, stiffness = 260f)) }
                    repeat(2) {
                        launch { leftArmAngle.animateTo(-26f, tween(190, easing = FastOutSlowInEasing)) }
                        rightArmAngle.animateTo(26f, tween(190, easing = FastOutSlowInEasing))
                        launch { leftArmAngle.animateTo(-8f, tween(190, easing = FastOutSlowInEasing)) }
                        rightArmAngle.animateTo(8f, tween(190, easing = FastOutSlowInEasing))
                    }
                    delay(260)
                }
                2 -> {

                    launch { blushBoost.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
                    launch { armsInward.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 240f)) }
                    launch { leftArmLift.animateTo(0.42f, spring(dampingRatio = 0.65f, stiffness = 240f)) }
                    launch { rightArmLift.animateTo(0.42f, spring(dampingRatio = 0.65f, stiffness = 240f)) }
                    launch { leftArmAngle.animateTo(24f, tween(220, easing = FastOutSlowInEasing)) }
                    launch { rightArmAngle.animateTo(-24f, tween(220, easing = FastOutSlowInEasing)) }
                    repeat(2) {
                        wobbleAngle.animateTo(7f, tween(280, easing = FastOutSlowInEasing))
                        wobbleAngle.animateTo(-7f, tween(280, easing = FastOutSlowInEasing))
                    }
                    wobbleAngle.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 280f))
                }
                else -> {

                    val side = if (Random.nextBoolean()) 1f else -1f
                    idleLookX = 0.85f * side
                    idleLookY = -0.2f
                    launch {
                        wobbleAngle.animateTo(13f * side, spring(dampingRatio = 0.64f, stiffness = 240f))
                    }
                    if (side > 0f) {
                        launch { rightArmLift.animateTo(0.75f, spring(dampingRatio = 0.62f, stiffness = 260f)) }
                        launch { rightArmAngle.animateTo(22f, tween(220, easing = FastOutSlowInEasing)) }
                    } else {
                        launch { leftArmLift.animateTo(0.75f, spring(dampingRatio = 0.62f, stiffness = 260f)) }
                        launch { leftArmAngle.animateTo(-22f, tween(220, easing = FastOutSlowInEasing)) }
                    }
                    delay(340)
                    winkSideState.intValue = if (side > 0f) 1 else -1
                    delay(240)
                    winkSideState.intValue = 0
                    delay(460)
                    idleLookX = 0f
                    idleLookY = 0f
                }
            }
        } finally {
            resetGestureState()
        }
    }

    suspend fun triggerShapeMorph(
        targetMode: Int,
        holdMs: Long = 2200L,
        gestureId: Int? = null
    ) = coroutineScope {
        shapeMode = targetMode
        val chosenGesture = gestureId ?: Random.nextInt(4)
        val gestureJob = launch {
            playExpressiveGesture(chosenGesture)
        }
        shapeMorph.animateTo(1f, spring(dampingRatio = 0.66f, stiffness = 210f))
        delay(holdMs)

        launch { squintAmount.animateTo(0f, tween(260, easing = FastOutSlowInEasing)) }
        shapeMorph.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 200f))
        gestureJob.join()
    }

    suspend fun triggerSnowBurst() {
        snowBurst.snapTo(0f)
        snowBurst.animateTo(1f, tween(980, easing = CubicBezierEasing(0.16f, 0.88f, 0.30f, 1f)))
        snowBurst.snapTo(0f)
    }

    suspend fun settlePose() = coroutineScope {
        val soft = spring<Float>(dampingRatio = 0.8f, stiffness = 420f)
        launch {
            val v = spinAngle.value
            if (abs(v) > 0.5f) {
                val target = kotlin.math.round(v / 360f) * 360f
                spinAngle.animateTo(target, soft)
            }
            spinAngle.snapTo(0f)
        }
        launch { wobbleAngle.animateTo(0f, soft) }
        launch { jellyX.animateTo(1f, soft) }
        launch { jellyY.animateTo(1f, soft) }
        launch { squintAmount.animateTo(0f, soft) }
        launch { leftArmLift.animateTo(0f, soft) }
        launch { rightArmLift.animateTo(0f, soft) }
        launch { leftArmAngle.animateTo(0f, soft) }
        launch { rightArmAngle.animateTo(0f, soft) }
        launch { armsInward.animateTo(0f, soft) }
        launch { blushBoost.animateTo(0f, soft) }
    }

    fun startPriorityTrick(block: suspend CoroutineScope.() -> Unit) {
        val previous = trickJobRef[0]
        previous?.cancel()
        trickJobRef[0] = scope.launch {
            try {
                previous?.join()
                settlePose()
                block()
            } catch (_: CancellationException) {

            }
        }
    }

    fun startIdleTrickIfFree(block: suspend CoroutineScope.() -> Unit) {
        val current = trickJobRef[0]
        if (current != null && current.isActive) return
        trickJobRef[0] = scope.launch {
            try {
                block()
            } catch (_: CancellationException) {

            }
        }
    }

    val fxJobs = remember { arrayOfNulls<Job>(2) }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            wasConnected = 1
            if (config.hapticsEnabled) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            fxJobs[0]?.cancel()
            fxJobs[0] = scope.launch {
                celebrate.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
                celebrate.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
            }
            if (config.showMascot) {
                startPriorityTrick {
                    resetGestureState()
                    val rng = Random(System.nanoTime())
                    val roll = rng.nextFloat()
                    when {
                        roll < 0.34f -> {

                            launch { triggerJellyBounce() }
                            triggerShapeMorph(
                                targetMode = 1,
                                holdMs = 1950L,
                                gestureId = if (rng.nextBoolean()) 0 else 1
                            )
                        }
                        roll < 0.64f -> {

                            launch { triggerJellyBounce() }
                            triggerShapeMorph(
                                targetMode = 2,
                                holdMs = 1900L,
                                gestureId = if (rng.nextBoolean()) 1 else 0
                            )
                        }
                        roll < 0.84f -> {

                            launch { triggerJellyBounce() }
                            triggerShapeMorph(targetMode = 3, holdMs = 1800L)
                        }
                        else -> {

                            triggerWhooshSpin(1f)
                            triggerShapeMorph(targetMode = 4, holdMs = 1550L)
                        }
                    }
                }
            }
        } else if (wasConnected == 1) {
            wasConnected = 0
            if (config.hapticsEnabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }

            fxJobs[1]?.cancel()
            fxJobs[1] = scope.launch { triggerSnowBurst() }
            fxJobs[0]?.cancel()
            fxJobs[0] = scope.launch {
                celebrate.animateTo(0.75f, tween(340, easing = FastOutSlowInEasing))
                celebrate.animateTo(0f, tween(320, easing = FastOutSlowInEasing))
            }
            startPriorityTrick {
                resetGestureState()
                val rng = Random(System.nanoTime() xor 0xD15C)
                val direction = if (rng.nextBoolean()) -1f else 1f

                if (rng.nextFloat() < 0.65f) {
                    triggerWhooshSpin(direction)
                } else {
                    triggerSleepyTwirl(direction)
                }
                if (shapeMorph.value > 0.01f) {
                    shapeMorph.animateTo(
                        0f,
                        tween(440, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
                    )
                }
            }
        }
    }

    LaunchedEffect(config.showMascot, isConnected) {
        if (!config.showMascot) {
            trickJobRef[0]?.cancel()
            shapeMorph.animateTo(0f, tween(260))
            return@LaunchedEffect
        }
        val rng = Random(System.nanoTime() xor 0xBADA)
        while (true) {
            delay(5400L + rng.nextLong(0, 3600))
            if (!isPressed && !isConnecting) {
                startIdleTrickIfFree {
                    val roll = rng.nextFloat()
                    when {
                        roll < 0.20f -> {

                            triggerWhooshSpin(if (rng.nextBoolean()) 1f else -1f)
                        }
                        roll < 0.36f -> {

                            playExpressiveGesture(rng.nextInt(4))
                        }
                        roll < 0.54f -> {

                            triggerShapeMorph(targetMode = 1, holdMs = 2300L)
                        }
                        roll < 0.72f -> {

                            triggerShapeMorph(targetMode = 2, holdMs = 2200L)
                        }
                        roll < 0.84f -> {

                            triggerShapeMorph(targetMode = 3, holdMs = 2100L)
                        }
                        roll < 0.93f -> {

                            triggerShapeMorph(targetMode = 4, holdMs = 2000L)
                        }
                        else -> {

                            launch { triggerJellyBounce() }
                            triggerShapeMorph(targetMode = 5, holdMs = 1950L)
                        }
                    }
                }
            }
        }
    }

    val pressBurst = remember { Animatable(0f) }
    LaunchedEffect(isPressed) {
        if (isPressed) {
            pressBurst.snapTo(0f)
            pressBurst.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        }
    }

    val sparks = remember {
        val rng = Random(19)
        List(18) {
            Spark(
                angle = rng.nextFloat() * 360f,
                speed = 0.55f + rng.nextFloat() * 0.9f,
                length = 0.05f + rng.nextFloat() * 0.13f,
                size = 1.1f + rng.nextFloat() * 2.4f
            )
        }
    }

    val disconnectFlakes = remember {
        val rng = Random(77)
        List(14) { i ->
            SnowflakeBurstItem(
                angle = (i * (360f / 14f)) + (rng.nextFloat() - 0.5f) * 18f,
                speed = 0.65f + rng.nextFloat() * 0.75f,
                size = 4.5f + rng.nextFloat() * 5.2f,
                spin = (if (rng.nextBoolean()) 1f else -1f) * (60f + rng.nextFloat() * 110f),
                delayFraction = rng.nextFloat() * 0.14f
            )
        }
    }

    val dust = remember {
        val rng = Random(41)
        val turnChoices = intArrayOf(-2, -1, 1, 2)
        List(16) { idx ->
            DustMote(
                angleRad = ((idx.toFloat() / 16f) * 2f * PI.toFloat()) + (rng.nextFloat() - 0.5f) * 0.25f,
                distance = 1.18f + rng.nextFloat() * 0.28f,
                size = 1.1f + rng.nextFloat() * 1.8f,
                orbitTurns = turnChoices[idx % turnChoices.size],
                bobCycles = 2 + (idx % 3),
                twinkleCycles = 2 + (idx % 4),
                spinTurns = if (idx % 2 == 0) 2 else -2,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                sparkle = rng.nextFloat() < 0.44f
            )
        }
    }

    val orbGlowState = animateColorAsState(
        targetValue = if (isConnected) palette.accentGlow else palette.accent.copy(alpha = 0.55f),
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "orbGlow"
    )

    val smoothEase = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val connectednessState = animateFloatAsState(
        targetValue = if (isConnected) 1f else 0f,
        animationSpec = tween(520, easing = smoothEase),
        label = "connectedness"
    )
    val connectingnessState = animateFloatAsState(
        targetValue = if (isConnecting) 1f else 0f,
        animationSpec = tween(380, easing = smoothEase),
        label = "connectingness"
    )

    val shapePath = remember { Path() }
    val haloPath = remember { Path() }
    val orbitSegmentPath = remember { Path() }
    val wavePath = remember { Path() }
    val haloMeasure = remember { PathMeasure() }

    Box(
        modifier = modifier.size(252.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(252.dp)) {
            val pressScale = pressScaleState.value
            val breathe = breatheState.value
            val orbit = orbitState.value
            val dustCycle = dustCycleState.value
            val wave = waveState.value
            val lookX = lookXState.value
            val lookY = lookYState.value
            val orbGlow = orbGlowState.value
            val connectedness = connectednessState.value
            val connectingness = connectingnessState.value
            val blinkAmount = blinkAmountState.floatValue
            val winkSide = winkSideState.intValue

            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val sphereRadius = size.minDimension * 0.365f
            val bob = breathe * 2.4.dp.toPx()
            val sphereCenter = Offset(cx, cy + bob)
            val totalRotation = spinAngle.value + wobbleAngle.value
            val isSpinning = abs(spinAngle.value) > 1f && abs(spinAngle.value) < 359f
            val effScaleX = pressScale * jellyX.value
            val effScaleY = pressScale * jellyY.value

            drawMascotHalo(
                center = sphereCenter,
                radius = sphereRadius,
                palette = palette,
                isConnected = isConnected,
                isConnecting = isConnecting,
                wave = wave,
                orbit = orbit,
                celebrate = celebrate.value,
                pressBurst = pressBurst.value,
                connectedness = connectedness,
                shapeMode = shapeMode,
                shapeMorph = shapeMorph.value,
                totalRotation = totalRotation,
                scaleX = effScaleX,
                scaleY = effScaleY,
                haloPath = haloPath,
                orbitSegmentPath = orbitSegmentPath,
                wavePath = wavePath,
                pathMeasure = haloMeasure
            )

            drawMascotDust(
                center = sphereCenter,
                radius = sphereRadius,
                palette = palette,
                particleType = config.particleType,
                cycle = dustCycle,
                connectedness = connectedness,
                shapeMorph = shapeMorph.value,
                dust = dust
            )

            if (isSpinning) {
                val blurR = sphereRadius * (1.07f + 0.04f * shapeMorph.value)
                rotate(totalRotation, pivot = sphereCenter) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                palette.accentGlow.copy(alpha = 0.55f),
                                palette.accent.copy(alpha = 0.35f),
                                Color.Transparent
                            ),
                            center = sphereCenter
                        ),
                        startAngle = 20f,
                        sweepAngle = 140f,
                        useCenter = false,
                        topLeft = Offset(sphereCenter.x - blurR, sphereCenter.y - blurR),
                        size = Size(blurR * 2f, blurR * 2f),
                        style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            withTransform({
                scale(
                    scaleX = effScaleX,
                    scaleY = effScaleY,
                    pivot = sphereCenter
                )
                rotate(totalRotation, pivot = sphereCenter)
            }) {

                if (config.showMascot) {
                    drawMascotArms(
                        center = sphereCenter,
                        radius = sphereRadius,
                        palette = palette,
                        connectedness = connectedness,
                        breathe = breathe,
                        leftLift = leftArmLift.value,
                        rightLift = rightArmLift.value,
                        leftAngleExtra = leftArmAngle.value,
                        rightAngleExtra = rightArmAngle.value,
                        inward = armsInward.value,
                        shapeMorph = shapeMorph.value
                    )
                }

                drawMascotSphere(
                    center = sphereCenter,
                    radius = sphereRadius,
                    palette = palette,
                    glassOpacity = config.glassOpacity,
                    orbGlow = orbGlow,
                    celebrate = celebrate.value,
                    connectedness = connectedness,
                    shapeMode = shapeMode,
                    shapeMorph = shapeMorph.value,
                    shapePath = shapePath
                )

                if (config.showMascot && shapeMorph.value > 0.05f) {
                    drawMorphCrownDecor(
                        center = sphereCenter,
                        radius = sphereRadius,
                        palette = palette,
                        shapeMode = shapeMode,
                        morph = shapeMorph.value,
                        phase = orbit
                    )
                }

                if (config.showMascot) {
                    drawSurfikFace(
                        center = sphereCenter,
                        radius = sphereRadius,
                        palette = palette,
                        isConnected = isConnected,
                        connectedness = connectedness,
                        connectingness = connectingness,
                        breathe = breathe,
                        lookX = lookX,
                        lookY = lookY,
                        blink = blinkAmount,
                        winkSide = winkSide,
                        squint = squintAmount.value,
                        blushBoost = blushBoost.value,
                        celebrate = celebrate.value
                    )
                } else {
                    drawPowerGlyph(
                        center = sphereCenter,
                        radius = sphereRadius,
                        tint = if (isConnected) palette.backgroundTop else palette.accent,
                        glow = palette.accentGlow
                    )
                }
            }

            drawCelebrationSparks(
                center = sphereCenter,
                radius = sphereRadius,
                progress = celebrate.value,
                sparks = sparks,
                palette = palette
            )

            if (snowBurst.value > 0.001f) {
                drawSnowflakeBurst(
                    center = sphereCenter,
                    radius = sphereRadius,
                    progress = snowBurst.value,
                    flakes = disconnectFlakes,
                    palette = palette
                )
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (config.liquidGlass) 0.5f else 0.28f),
                        Color.Transparent
                    ),
                    center = Offset(
                        sphereCenter.x - sphereRadius * 0.36f,
                        sphereCenter.y - sphereRadius * 0.44f
                    ),
                    radius = sphereRadius * (0.44f + 0.03f * breathe)
                ),
                center = Offset(
                    sphereCenter.x - sphereRadius * 0.36f,
                    sphereCenter.y - sphereRadius * 0.44f
                ),
                radius = sphereRadius * (0.44f + 0.03f * breathe)
            )
        }

        Box(
            modifier = Modifier
                .size(182.dp)
                .graphicsLayer {
                    val s = pressScaleState.value
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                        if (config.hapticsEnabled) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        if (config.showMascot) {
                            scope.launch { triggerJellyBounce() }
                        }
                        onClick()
                    }
                )
        )
    }
}

private fun DrawScope.drawMascotHalo(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    isConnected: Boolean,
    isConnecting: Boolean,
    wave: Float,
    orbit: Float,
    celebrate: Float,
    pressBurst: Float,
    connectedness: Float,
    shapeMode: Int,
    shapeMorph: Float,
    totalRotation: Float,
    scaleX: Float,
    scaleY: Float,
    haloPath: Path,
    orbitSegmentPath: Path,
    wavePath: Path,
    pathMeasure: PathMeasure
) {

    if (isConnected || isConnecting || connectedness > 0.01f) {
        val active = (0.58f + 0.42f * connectedness).coerceAtMost(1f)
        repeat(2) { index ->
            val p = (wave + index * 0.5f) % 1f
            val ringRadius = radius + p * radius * 0.62f
            val alpha = (1f - p) * 0.42f * active
            withTransform({ rotate(totalRotation, pivot = center) }) {
                buildMascotShapePath(wavePath, center, ringRadius, shapeMode, shapeMorph)
                drawPath(
                    path = wavePath,
                    color = palette.accentGlow.copy(alpha = alpha),
                    style = Stroke(
                        width = (2.6f - p * 1.4f).dp.toPx(),
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }

    if (pressBurst > 0.001f) {
        val p = pressBurst
        withTransform({ rotate(totalRotation, pivot = center) }) {
            buildMascotShapePath(wavePath, center, radius * (1f + p * 0.38f), shapeMode, shapeMorph)
            drawPath(
                path = wavePath,
                color = palette.accentGlow.copy(alpha = (1f - p) * 0.5f),
                style = Stroke(
                    width = (3.2f * (1f - p)).dp.toPx(),
                    join = StrokeJoin.Round
                )
            )
        }
    }

    if (celebrate > 0.001f) {
        val p = celebrate
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.accentGlow.copy(alpha = 0.34f * p),
                    Color.Transparent
                ),
                center = center,
                radius = radius * (1.4f + p * 0.7f)
            ),
            radius = radius * (1.4f + p * 0.7f),
            center = center
        )
    }

    val ringRadius = radius + 9.5.dp.toPx()
    withTransform({
        scale(scaleX = scaleX, scaleY = scaleY, pivot = center)
        rotate(totalRotation, pivot = center)
    }) {
        buildMascotShapePath(haloPath, center, ringRadius, shapeMode, shapeMorph)

        drawPath(
            path = haloPath,
            color = lerp(
                palette.glassBorder.copy(alpha = 0.16f),
                palette.accentGlow.copy(alpha = 0.28f),
                connectedness
            ),
            style = Stroke(width = 1.25.dp.toPx(), join = StrokeJoin.Round)
        )

        pathMeasure.setPath(haloPath, forceClosed = true)
        val totalLen = pathMeasure.length
        if (totalLen > 1f) {
            val sweepFraction = if (isConnecting) 0.78f else 0.42f
            val startDist = ((orbit % 360f) / 360f) * totalLen
            val sweepLen = totalLen * sweepFraction
            val endDist = startDist + sweepLen

            orbitSegmentPath.rewind()
            if (endDist <= totalLen) {
                pathMeasure.getSegment(startDist, endDist, orbitSegmentPath, startWithMoveTo = true)
            } else {
                pathMeasure.getSegment(startDist, totalLen, orbitSegmentPath, startWithMoveTo = true)
                pathMeasure.getSegment(0f, endDist - totalLen, orbitSegmentPath, startWithMoveTo = true)
            }

            val glowStroke = Stroke(
                width = if (isConnected) 3.1.dp.toPx() else 2.2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )

            val headAngleRad = (orbit - 90f) * (PI / 180.0)
            val tailAngleRad = (orbit - 90f + sweepFraction * 360f) * (PI / 180.0)
            val tailPos = Offset(
                center.x + cos(headAngleRad).toFloat() * ringRadius,
                center.y + sin(headAngleRad).toFloat() * ringRadius
            )
            val headPos = Offset(
                center.x + cos(tailAngleRad).toFloat() * ringRadius,
                center.y + sin(tailAngleRad).toFloat() * ringRadius
            )
            drawPath(
                path = orbitSegmentPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        palette.accent.copy(alpha = if (isConnected) 0.18f else 0.08f),
                        palette.accent.copy(alpha = if (isConnected) 0.72f else 0.34f),
                        palette.accentGlow.copy(alpha = if (isConnected) 0.96f else 0.56f)
                    ),
                    start = tailPos,
                    end = headPos
                ),
                style = glowStroke
            )
        }
    }
}

private fun DrawScope.drawMascotDust(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    particleType: String,
    cycle: Float,
    connectedness: Float,
    shapeMorph: Float,
    dust: List<DustMote>
) {
    val conn = connectedness.coerceIn(0f, 1f)
    val twoPi = (2.0 * PI).toFloat()
    val morphClearance = 1f + 0.075f * shapeMorph.coerceIn(0f, 1f)

    dust.forEach { mote ->
        val angle = mote.angleRad + cycle * twoPi * mote.orbitTurns
        val radialBob = 1f + 0.042f * sin(cycle * twoPi * mote.bobCycles + mote.phase)
        val dist = radius * mote.distance * morphClearance * radialBob
        val pos = Offset(
            center.x + cos(angle) * dist,
            center.y + sin(angle) * dist * 0.95f
        )
        val twinkle = (0.35f + 0.65f * (0.5f + 0.5f * sin(cycle * twoPi * mote.twinkleCycles + mote.phase)))
            .coerceIn(0f, 1f)
        val alpha = (0.20f + 0.26f * conn + 0.30f * twinkle * (0.42f + 0.58f * conn)).coerceIn(0f, 1f)
        val color = if (mote.sparkle) palette.accentGlow else Color.White
        val size = mote.size.dp.toPx() * (0.88f + 0.22f * conn)
        val spinDeg = cycle * 360f * mote.spinTurns + mote.phase * 57.3f

        when (particleType) {
            "snow" -> {

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFEAFBFF).copy(alpha = alpha * 0.28f),
                            Color.Transparent
                        ),
                        center = pos,
                        radius = size * 2.4f
                    ),
                    radius = size * 2.4f,
                    center = pos
                )
                val arm = size * 1.45f
                for (k in 0..2) {
                    val a = ((k * 60f + spinDeg) * PI / 180.0).toFloat()
                    val dx = cos(a) * arm
                    val dy = sin(a) * arm
                    drawLine(
                        color = Color(0xFFF4FDFF).copy(alpha = alpha * 0.92f),
                        start = Offset(pos.x - dx, pos.y - dy),
                        end = Offset(pos.x + dx, pos.y + dy),
                        strokeWidth = (size * 0.30f).coerceAtLeast(1.1f),
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(
                    color = Color.White.copy(alpha = alpha * 0.9f),
                    radius = size * 0.28f,
                    center = pos
                )
            }
            "sakura" -> {
                withTransform({ rotate(spinDeg, pivot = pos) }) {
                    drawOval(
                        color = Color(0xFFFFB7D9).copy(alpha = alpha * 0.88f),
                        topLeft = Offset(pos.x - size * 1.0f, pos.y - size * 0.54f),
                        size = Size(size * 2.0f, size * 1.08f)
                    )
                    drawCircle(
                        color = Color(0xFFFFE5F1).copy(alpha = alpha * 0.55f),
                        radius = size * 0.35f,
                        center = Offset(pos.x - size * 0.25f, pos.y)
                    )
                }
            }
            "ice_dust" -> {
                withTransform({ rotate(spinDeg * 0.5f, pivot = pos) }) {
                    drawMiniFourPointSparkle(
                        center = pos,
                        size = size * 1.35f,
                        color = Color(0xFFDDF8FF).copy(alpha = alpha * 0.88f)
                    )
                }
            }
            "fireflies" -> {
                val pulse = 0.3f + 0.7f * twinkle * twinkle
                val fa = (alpha * pulse).coerceIn(0f, 1f)
                drawCircle(
                    color = Color(0xFFFFB732).copy(alpha = fa * 0.22f),
                    radius = size * 2.8f,
                    center = pos
                )
                drawCircle(
                    color = Color(0xFFFFD86B).copy(alpha = fa * 0.52f),
                    radius = size * 1.45f,
                    center = pos
                )
                drawCircle(
                    color = Color(0xFFFFF7D6).copy(alpha = (fa * 1.1f).coerceAtMost(0.96f)),
                    radius = size * 0.58f,
                    center = pos
                )
            }
            "stars" -> {
                if (mote.sparkle) {
                    drawCircle(
                        color = palette.particleTint.copy(alpha = alpha * 0.24f),
                        radius = size * 2.0f,
                        center = pos
                    )
                    drawMiniFourPointSparkle(
                        center = pos,
                        size = size * 1.55f,
                        color = Color(0xFFFFF8E7).copy(alpha = (alpha * 1.05f).coerceAtMost(0.96f))
                    )
                } else {
                    drawCircle(
                        color = Color(0xFFFFF8E7).copy(alpha = alpha * 0.88f),
                        radius = size * 0.52f,
                        center = pos
                    )
                }
            }
            else -> {
                if (mote.sparkle) {
                    drawMiniFourPointSparkle(
                        center = pos,
                        size = size * 1.4f,
                        color = color.copy(alpha = alpha * 0.92f)
                    )
                } else {
                    drawCircle(color = color.copy(alpha = alpha), radius = size * 0.58f, center = pos)
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = alpha * 0.32f), Color.Transparent),
                        center = pos,
                        radius = size * 2.2f
                    ),
                    radius = size * 2.2f,
                    center = pos
                )
            }
        }
    }
}

private fun buildMascotShapePath(
    path: Path,
    center: Offset,
    radius: Float,
    shapeMode: Int,
    morph: Float
) {
    path.rewind()
    if (morph <= 0.008f) {
        path.addOval(
            androidx.compose.ui.geometry.Rect(
                center.x - radius,
                center.y - radius,
                center.x + radius,
                center.y + radius
            )
        )
        return
    }

    val steps = 120
    val m = morph.coerceIn(0f, 1f)
    for (i in 0 until steps) {
        val theta = (i.toFloat() / steps) * (2f * PI).toFloat() - (PI / 2f).toFloat()
        val a = theta + (PI / 2f).toFloat()
        val targetScale = when (shapeMode) {
            1 -> {

                0.88f + 0.21f * cos(5f * a) + 0.03f * cos(10f * a)
            }
            2 -> {

                val c4 = cos(4f * a)
                val peak = ((c4 + 1f) * 0.5f).toDouble().pow(1.45).toFloat()
                0.70f + 0.46f * peak
            }
            3 -> {
                val n = 3.6
                val ca = abs(cos(a.toDouble())).pow(n)
                val sa = abs(sin(a.toDouble())).pow(n)
                val superR = (ca + sa).pow(-1.0 / n).toFloat()
                (superR * 0.90f).coerceIn(0.84f, 1.12f)
            }
            4 -> {

                0.93f + 0.11f * cos(6f * a)
            }
            else -> {

                0.90f + 0.14f * abs(cos(3f * a))
            }
        }
        val r = lerpFloat(1f, targetScale, m) * radius
        val x = center.x + cos(theta) * r
        val y = center.y + sin(theta) * r
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

private fun DrawScope.drawMascotArms(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    connectedness: Float,
    breathe: Float,
    leftLift: Float,
    rightLift: Float,
    leftAngleExtra: Float,
    rightAngleExtra: Float,
    inward: Float,
    shapeMorph: Float
) {
    val conn = connectedness.coerceIn(0f, 1f)
    val armW = radius * 0.20f
    val armH = radius * 0.44f
    val strokeColor = lerp(
        palette.glassBorder.copy(alpha = 0.65f),
        palette.accentGlow.copy(alpha = 0.92f),
        conn
    )
    val fillColor = lerp(
        palette.surface.copy(alpha = 0.58f),
        palette.accent.copy(alpha = 0.24f),
        conn
    )
    val xSpread = radius * (1.16f + 0.05f * shapeMorph - 0.18f * inward.coerceIn(0f, 1f))

    val leftBase = Offset(
        center.x - xSpread,
        center.y + radius * 0.18f - leftLift * radius * 0.34f + breathe * radius * 0.025f
    )
    val leftAngle = 14f - breathe * 3.5f + leftAngleExtra
    withTransform({ rotate(leftAngle, pivot = leftBase) }) {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(leftBase.x - armW / 2f, leftBase.y - armH / 2f),
            size = Size(armW, armH),
            cornerRadius = CornerRadius(armW / 2f, armW / 2f)
        )
        drawRoundRect(
            color = strokeColor,
            topLeft = Offset(leftBase.x - armW / 2f, leftBase.y - armH / 2f),
            size = Size(armW, armH),
            cornerRadius = CornerRadius(armW / 2f, armW / 2f),
            style = Stroke(width = 1.8.dp.toPx())
        )
    }

    val rightBase = Offset(
        center.x + xSpread,
        center.y + radius * 0.18f - rightLift * radius * 0.34f - breathe * radius * 0.025f
    )
    val rightAngle = -14f + breathe * 3.5f + rightAngleExtra
    withTransform({ rotate(rightAngle, pivot = rightBase) }) {
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(rightBase.x - armW / 2f, rightBase.y - armH / 2f),
            size = Size(armW, armH),
            cornerRadius = CornerRadius(armW / 2f, armW / 2f)
        )
        drawRoundRect(
            color = strokeColor,
            topLeft = Offset(rightBase.x - armW / 2f, rightBase.y - armH / 2f),
            size = Size(armW, armH),
            cornerRadius = CornerRadius(armW / 2f, armW / 2f),
            style = Stroke(width = 1.8.dp.toPx())
        )
    }
}

private fun DrawScope.drawDetailedSnowflake(
    center: Offset,
    arm: Float,
    color: Color,
    rotationDeg: Float,
    strokeWidth: Float
) {
    val branch = arm * 0.36f
    for (k in 0..5) {
        val a = ((k * 60f + rotationDeg) * PI / 180.0).toFloat()
        val dx = cos(a) * arm
        val dy = sin(a) * arm
        drawLine(
            color = color,
            start = center,
            end = Offset(center.x + dx, center.y + dy),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        val base = Offset(center.x + dx * 0.62f, center.y + dy * 0.62f)
        for (sign in listOf(-1f, 1f)) {
            val ba = a + sign * (42f * PI / 180.0).toFloat()
            drawLine(
                color = color.copy(alpha = color.alpha * 0.85f),
                start = base,
                end = Offset(base.x + cos(ba) * branch, base.y + sin(ba) * branch),
                strokeWidth = strokeWidth * 0.78f,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun DrawScope.drawMiniFourPointSparkle(
    center: Offset,
    size: Float,
    color: Color
) {
    val inner = size * 0.28f
    val p = Path().apply {
        moveTo(center.x, center.y - size)
        quadraticTo(center.x + inner * 0.4f, center.y - inner * 0.4f, center.x + size, center.y)
        quadraticTo(center.x + inner * 0.4f, center.y + inner * 0.4f, center.x, center.y + size)
        quadraticTo(center.x - inner * 0.4f, center.y + inner * 0.4f, center.x - size, center.y)
        quadraticTo(center.x - inner * 0.4f, center.y - inner * 0.4f, center.x, center.y - size)
        close()
    }
    drawPath(path = p, color = color)
}

private fun DrawScope.drawMorphCrownDecor(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    shapeMode: Int,
    morph: Float,
    phase: Float
) {
    val m = morph.coerceIn(0f, 1f)
    when (shapeMode) {
        1 -> {

            val flakes = listOf(
                Triple(Offset(-0.18f, -1.24f), 0.145f, 1f),
                Triple(Offset(0.04f, -1.44f), 0.095f, -1.3f),
                Triple(Offset(0.22f, -1.20f), 0.115f, 0.85f)
            )
            flakes.forEachIndexed { idx, (rel, scale, spinDir) ->
                val floatY = sin((phase * 0.06f + idx * 1.4f)) * radius * 0.035f
                val pos = Offset(
                    center.x + rel.x * radius,
                    center.y + rel.y * radius * (0.86f + 0.14f * m) + floatY
                )
                drawDetailedSnowflake(
                    center = pos,
                    arm = radius * scale * m,
                    color = palette.accentGlow.copy(alpha = 0.92f * m),
                    rotationDeg = phase * 0.35f * spinDir + idx * 24f,
                    strokeWidth = (1.6f * m).dp.toPx().coerceAtLeast(1f)
                )
            }
        }
        2 -> {

            val s1 = Offset(center.x - radius * 0.82f, center.y - radius * 0.82f)
            val s2 = Offset(center.x + radius * 0.88f, center.y - radius * 0.72f)
            val twinkle = 0.75f + 0.25f * sin(phase * 0.12f)
            drawMiniFourPointSparkle(s1, radius * 0.16f * m * twinkle, palette.accentGlow.copy(alpha = 0.92f * m))
            drawMiniFourPointSparkle(s2, radius * 0.11f * m * (1.5f - twinkle * 0.5f), Color.White.copy(alpha = 0.88f * m))
        }
        3 -> {

            val floatA = sin(phase * 0.05f) * radius * 0.03f
            val p1 = Offset(center.x - radius * 0.92f, center.y - radius * 0.86f + floatA)
            val p2 = Offset(center.x + radius * 0.94f, center.y - radius * 0.78f - floatA)
            drawCircle(
                color = palette.accentGlow.copy(alpha = 0.78f * m),
                radius = radius * 0.052f * m,
                center = p1
            )
            drawMiniFourPointSparkle(
                center = p2,
                size = radius * 0.105f * m,
                color = Color.White.copy(alpha = 0.82f * m)
            )
        }
    }
}

private fun DrawScope.drawSnowflakeBurst(
    center: Offset,
    radius: Float,
    progress: Float,
    flakes: List<SnowflakeBurstItem>,
    palette: AuroraPalette
) {
    val p = progress.coerceIn(0f, 1f)
    flakes.forEachIndexed { idx, flake ->
        val localP = ((p - flake.delayFraction) / (1f - flake.delayFraction)).coerceIn(0f, 1f)
        if (localP <= 0.001f) return@forEachIndexed
        val fade = when {
            localP < 0.22f -> localP / 0.22f
            else -> (1f - (localP - 0.22f) / 0.78f).coerceIn(0f, 1f)
        }
        val dist = radius * (0.68f + localP * (0.85f + flake.speed * 0.75f))
        val angleRad = (flake.angle * PI / 180.0).toFloat()
        val pos = Offset(
            center.x + cos(angleRad) * dist,
            center.y + sin(angleRad) * dist + localP * radius * 0.14f
        )
        val tint = if (idx % 2 == 0) palette.accentGlow else Color(0xFFEAFBFF)
        drawDetailedSnowflake(
            center = pos,
            arm = flake.size.dp.toPx() * (0.7f + 0.45f * fade),
            color = tint.copy(alpha = fade * 0.92f),
            rotationDeg = localP * flake.spin,
            strokeWidth = 1.35.dp.toPx()
        )
    }
}

private fun DrawScope.drawMascotSphere(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    glassOpacity: Float,
    orbGlow: Color,
    celebrate: Float,
    connectedness: Float,
    shapeMode: Int = 0,
    shapeMorph: Float = 0f,
    shapePath: Path = Path()
) {
    val bounce = 1f + celebrate * 0.045f
    val r = radius * bounce
    val conn = connectedness.coerceIn(0f, 1f)

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                lerp(Color.Black.copy(alpha = 0.30f), palette.accent.copy(alpha = 0.36f), conn),
                Color.Transparent
            ),
            center = Offset(center.x, center.y + r * 0.62f),
            radius = r * 1.25f
        ),
        radius = r * 1.25f,
        center = Offset(center.x, center.y + r * 0.62f)
    )

    val glassInner = palette.glassSurface.copy(alpha = (0.55f + 0.40f * glassOpacity).coerceIn(0.45f, 0.96f))
    val body = Brush.radialGradient(
        0f to lerp(glassInner, palette.accentGlow, conn),
        0.34f to lerp(palette.surface.copy(alpha = 0.92f), orbGlow, conn),
        0.72f to lerp(palette.surface.copy(alpha = 0.96f), palette.accent, conn),
        1f to lerp(palette.backgroundTop, palette.accentDeep, conn),
        center = Offset(center.x - r * (0.32f + 0.02f * conn), center.y - r * 0.40f),
        radius = r * 1.88f
    )

    buildMascotShapePath(shapePath, center, r, shapeMode, shapeMorph)
    drawPath(path = shapePath, brush = body)
    drawPath(
        path = shapePath,
        color = lerp(
            palette.glassBorder.copy(alpha = 0.62f),
            Color.White.copy(alpha = 0.44f),
            conn
        ),
        style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round)
    )

    drawArc(
        color = Color.White.copy(alpha = 0.32f),
        startAngle = 202f,
        sweepAngle = 76f,
        useCenter = false,
        topLeft = Offset(center.x - r * 0.72f, center.y - r * 0.78f),
        size = Size(r * 1.44f, r * 1.44f),
        style = Stroke(width = (r * 0.10f), cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawSurfikFace(
    center: Offset,
    radius: Float,
    palette: AuroraPalette,
    isConnected: Boolean,
    connectedness: Float,
    connectingness: Float,
    breathe: Float,
    lookX: Float,
    lookY: Float,
    blink: Float,
    winkSide: Int,
    squint: Float = 0f,
    blushBoost: Float = 0f,
    celebrate: Float
) {
    val unit = radius
    val conn = connectedness.coerceIn(0f, 1f)
    val connc = connectingness.coerceIn(0f, 1f)
    val sq = squint.coerceIn(0f, 1f)
    val faceY = center.y + sin(breathe * 0.8f) * unit * 0.012f
    val eyeOffsetX = unit * 0.21f
    val eyeWidth = unit * 0.132f
    val eyeHeight = unit * 0.305f
    val eyeColor = lerp(palette.textPrimary, Color(0xFF161618), conn)

    if (conn > 0.01f) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.accentGlow.copy(alpha = 0.14f * conn),
                    Color.Transparent
                ),
                center = Offset(center.x, faceY),
                radius = unit * 0.58f
            ),
            radius = unit * 0.58f,
            center = Offset(center.x, faceY)
        )
    }

    val blinkScale = blink.coerceIn(0.06f, 1f)
    val lookShiftX = lookX * unit * 0.055f
    val lookShiftY = lookY * unit * 0.032f
    val eyePulse = 1f + celebrate * 0.03f

    listOf(-1, 1).forEach { side ->
        val c = Offset(
            center.x + side * eyeOffsetX + lookShiftX,
            faceY - unit * 0.02f + lookShiftY
        )
        if (sq > 0.35f) {

            val arcW = eyeWidth * 1.15f
            val arcH = eyeWidth * 0.72f * sq
            val p = Path().apply {
                moveTo(c.x - arcW * 0.6f, c.y + arcH * 0.25f)
                quadraticTo(c.x, c.y - arcH * 1.1f, c.x + arcW * 0.6f, c.y + arcH * 0.25f)
            }
            drawPath(
                path = p,
                color = eyeColor,
                style = Stroke(width = unit * 0.052f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        } else {
            val isWinking = winkSide == side
            val hScale = if (isWinking) 0.14f else blinkScale
            val h = eyeHeight * hScale * eyePulse
            val w = eyeWidth * (1f + (1f - blinkScale) * 0.22f) * eyePulse

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        lerp(Color.White.copy(alpha = 0.99f), Color(0xFFF5F5F7), conn),
                        eyeColor
                    ),
                    startY = c.y - h / 2f,
                    endY = c.y + h / 2f
                ),
                topLeft = Offset(c.x - w / 2f, c.y - h / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2f, w / 2f)
            )
            if (hScale > 0.35f) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = w * 0.15f,
                    center = Offset(c.x - w * 0.12f, c.y - h * 0.24f)
                )
            }
        }
    }

    val blushAlpha = (lerpFloat(0.20f, 0.42f, conn) + 0.36f * blushBoost.coerceIn(0f, 1f)).coerceAtMost(0.85f)
    val blushColor = lerp(palette.accentGlow, Color(0xFFFF9EC4), 0.65f + 0.25f * blushBoost.coerceIn(0f, 1f))
    val blushR = unit * (0.095f + 0.032f * blushBoost.coerceIn(0f, 1f))
    listOf(-1, 1).forEach { side ->
        val bc = Offset(center.x + side * unit * 0.32f, faceY + unit * 0.135f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(blushColor.copy(alpha = blushAlpha), Color.Transparent),
                center = bc,
                radius = blushR
            ),
            radius = blushR,
            center = bc
        )
    }

    val mouthY = faceY + unit * 0.19f
    val halfW = unit * (0.105f + 0.025f * conn)
    val hump = unit * (0.042f + 0.020f * conn)
    val smilePath = Path().apply {
        moveTo(center.x - halfW, mouthY)
        cubicTo(
            center.x - halfW * 0.62f, mouthY + hump,
            center.x - halfW * 0.32f, mouthY + hump,
            center.x, mouthY
        )
        cubicTo(
            center.x + halfW * 0.32f, mouthY + hump,
            center.x + halfW * 0.62f, mouthY + hump,
            center.x + halfW, mouthY
        )
    }
    drawPath(
        path = smilePath,
        color = eyeColor.copy(alpha = 0.88f),
        style = Stroke(width = unit * 0.030f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    if (connc > 0.01f && !isConnected) {
        val ringR = unit * 0.44f
        rotate(breathe * 180f, pivot = center) {
            drawArc(
                color = palette.accentGlow.copy(alpha = 0.65f * connc),
                startAngle = 0f,
                sweepAngle = 220f,
                useCenter = false,
                topLeft = Offset(center.x - ringR, faceY - ringR),
                size = Size(ringR * 2f, ringR * 2f),
                style = Stroke(width = unit * 0.04f, cap = StrokeCap.Round)
            )
        }
    }
}
private fun DrawScope.drawPowerGlyph(
    center: Offset,
    radius: Float,
    tint: Color,
    glow: Color
) {
    val r = radius * 0.34f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(glow.copy(alpha = 0.35f), Color.Transparent),
            center = center,
            radius = r * 1.9f
        ),
        radius = r * 1.9f,
        center = center
    )
    drawArc(
        color = tint,
        startAngle = -55f,
        sweepAngle = 290f,
        useCenter = false,
        topLeft = Offset(center.x - r, center.y - r),
        size = Size(r * 2, r * 2),
        style = Stroke(width = radius * 0.085f, cap = StrokeCap.Round)
    )
    drawLine(
        color = tint,
        start = Offset(center.x, center.y - r - radius * 0.07f),
        end = Offset(center.x, center.y + radius * 0.02f),
        strokeWidth = radius * 0.085f,
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawCelebrationSparks(
    center: Offset,
    radius: Float,
    progress: Float,
    sparks: List<Spark>,
    palette: AuroraPalette
) {
    if (progress <= 0.001f) return
    val p = progress
    val fade = if (p < 0.55f) p / 0.55f else (1f - p) / 0.45f
    sparks.forEachIndexed { index, spark ->
        val bloom = 0.6f + 0.4f * p
        val distance = radius * (0.55f + p * (0.9f + spark.speed * 0.8f))
        val angle = (spark.angle + p * 70f * (if (index % 2 == 0) 1f else -1f)) * (PI / 180.0).toFloat()
        val pos = Offset(
            center.x + cos(angle) * distance,
            center.y + sin(angle) * distance
        )
        val color = when (index % 3) {
            0 -> palette.accentGlow
            1 -> Color(0xFFFFE38F)
            else -> Color(0xFFFF7BD1)
        }
        drawCircle(
            color = color.copy(alpha = (fade * 0.9f * bloom).coerceIn(0f, 1f)),
            radius = spark.size.dp.toPx() * (0.7f + p * 0.8f),
            center = pos
        )
        drawLine(
            color = color.copy(alpha = (fade * 0.5f).coerceIn(0f, 1f)),
            start = pos,
            end = Offset(
                pos.x - cos(angle) * radius * spark.length,
                pos.y - sin(angle) * radius * spark.length
            ),
            strokeWidth = 1.6.dp.toPx() * (1f - p * 0.4f),
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun SurfMascotFace(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    isConnected: Boolean = false
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val infinite = rememberInfiniteTransition(label = "miniSurfik")
    val breatheState = infinite.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(4600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "miniBreathe"
    )
    val ringState = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(13000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "miniRing"
    )

    val blinkState = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(isConnected) {
        val rng = Random(System.nanoTime())
        while (true) {
            delay(2800L + rng.nextLong(0, 3200))
            blinkState.floatValue = 0.06f
            delay(95)
            blinkState.floatValue = 1f
        }
    }

    val connectednessState = animateFloatAsState(
        targetValue = if (isConnected) 1f else 0f,
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "miniConn"
    )
    val glowState = animateColorAsState(
        targetValue = if (isConnected) palette.accentGlow else palette.accent.copy(alpha = 0.6f),
        animationSpec = tween(640, easing = FastOutSlowInEasing),
        label = "miniGlow"
    )

    Canvas(modifier = modifier.size(size)) {
        val breathe = breatheState.value
        val ring = ringState.value
        val blink = blinkState.floatValue
        val connectedness = connectednessState.value
        val glow = glowState.value

        val w = this.size.width
        val h = this.size.height
        val center = Offset(w / 2f, h / 2f + breathe * 0.35f.dp.toPx())
        val radius = this.size.minDimension * 0.36f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.accent.copy(alpha = 0.16f + 0.14f * connectedness),
                    Color.Transparent
                ),
                center = center,
                radius = radius * 1.7f
            ),
            radius = radius * 1.7f,
            center = center
        )

        drawMascotSphere(
            center = center,
            radius = radius,
            palette = palette,
            glassOpacity = config.glassOpacity,
            orbGlow = glow,
            celebrate = 0f,
            connectedness = connectedness
        )

        drawSurfikFace(
            center = center,
            radius = radius,
            palette = palette,
            isConnected = isConnected,
            connectedness = connectedness,
            connectingness = 0f,
            breathe = breathe,
            lookX = sin(breathe * 0.7f) * 0.35f,
            lookY = 0.06f,
            blink = blink,
            winkSide = 0,
            celebrate = 0f
        )

        val ringRadius = radius + 2.4.dp.toPx()
        rotate(ring, pivot = center) {
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.accentGlow.copy(alpha = if (isConnected) 0.85f else 0.38f),
                        palette.accent.copy(alpha = if (isConnected) 0.6f else 0.22f),
                        Color.Transparent
                    ),
                    center = center
                ),
                startAngle = 0f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}
