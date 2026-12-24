package com.aurora.proxy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aurora.proxy.ui.components.LiquidGlassCard
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.LocalAuroraConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import com.aurora.proxy.update.AppUpdateConfig
import com.aurora.proxy.update.AppUpdateManager
import com.aurora.proxy.update.UpdateStatus

@Composable
fun InfoBadgeIcon(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalAuroraPalette.current.accentGlow
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = (size.toPx() * 0.085f).coerceAtLeast(1.8f)
        val r = (this.size.minDimension - stroke) / 2f
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        drawCircle(
            color = tint.copy(alpha = 0.16f),
            radius = r,
            center = c
        )
        drawCircle(
            color = tint,
            radius = r,
            center = c,
            style = Stroke(width = stroke)
        )
        drawCircle(
            color = tint,
            radius = stroke * 0.72f,
            center = Offset(c.x, c.y - r * 0.36f)
        )
        drawLine(
            color = tint,
            start = Offset(c.x, c.y - r * 0.04f),
            end = Offset(c.x, c.y + r * 0.44f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun AboutPage(
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val config = LocalAuroraConfig.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val updateState by AppUpdateManager.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surface.copy(alpha = 0.7f))
                    .border(1.dp, palette.glassBorder.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .clickable { onBack() }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "← ${strings.settingsTitle}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary
                )
            }
            Text(
                text = strings.aboutTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )
            DoneCheckButton(onClick = onDone)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 4.dp),
            contentAlignment = Alignment.Center
        ) {

            Canvas(modifier = Modifier.size(260.dp)) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.accent.copy(alpha = 0.30f),
                            palette.auroraB.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = size.minDimension * 0.50f
                    ),
                    radius = size.minDimension * 0.50f,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SurfMascotFace(
                    size = 196.dp,
                    isConnected = true
                )

                Text(
                    text = "Aurora Proxy",
                    style = TextStyle(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                palette.accentGlow,
                                palette.accent,
                                palette.textPrimary
                            )
                        ),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.SansSerif,
                        letterSpacing = 1.2.sp
                    ),
                    textAlign = TextAlign.Center
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.accent.copy(alpha = 0.16f))
                        .border(1.dp, palette.accentGlow.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
                        .clickable {
                            if (config.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateConfig.RELEASES_URL))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "v${updateState.currentVersionName} ↗",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentGlow
                    )
                }
            }
        }

        LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val isChecking = updateState.status is UpdateStatus.Checking
                val isDownloading = updateState.status is UpdateStatus.Downloading

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    palette.accent.copy(alpha = 0.28f),
                                    palette.accentDeep.copy(alpha = 0.45f)
                                )
                            )
                        )
                        .border(
                            width = 1.dp,
                            color = palette.accentGlow.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .clickable(enabled = !isChecking && !isDownloading) {
                            if (config.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (updateState.availableRelease != null) {
                                AppUpdateManager.openUpdateDialog()
                            } else {
                                AppUpdateManager.checkForUpdates(context, manual = true)
                            }
                        }
                        .padding(vertical = 13.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.accentGlow
                            )
                            Text(
                                text = strings.checkingUpdates,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                        } else {
                            val label = if (updateState.availableRelease != null) {
                                "${strings.updateInstall} v${updateState.availableRelease!!.versionName}"
                            } else {
                                strings.checkUpdates
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                        }
                    }
                }

                when (val st = updateState.status) {
                    is UpdateStatus.UpToDate -> {
                        Text(
                            text = "✓ ${strings.upToDate}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accentGlow,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is UpdateStatus.Available -> {
                        Text(
                            text = "✨ ${strings.updateAvailableBanner(st.release.versionName)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accentGlow,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is UpdateStatus.Downloading -> {
                        val pct = (st.progress * 100f).toInt().coerceIn(0, 100)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { st.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = palette.accentGlow,
                                trackColor = palette.surface
                            )
                            Text(
                                text = strings.updateDownloading(pct),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = st.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF8FA3),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> Unit
                }
            }
        }

        LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.supportTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(
                    text = strings.supportSub,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surface.copy(alpha = 0.65f))
                        .border(1.dp, palette.glassBorder.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .clickable {
                            copyEmailToClipboard(context, AppUpdateConfig.SUPPORT_EMAIL, strings.emailCopied)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = AppUpdateConfig.SUPPORT_EMAIL,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentGlow
                    )
                    Text(
                        text = "📋",
                        fontSize = 15.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.accent.copy(alpha = 0.20f))
                        .border(1.dp, palette.accentGlow.copy(alpha = 0.50f), RoundedCornerShape(16.dp))
                        .clickable {
                            if (config.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            openSupportEmail(context, strings.emailCopied)
                        }
                        .padding(vertical = 12.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✉ ${strings.suggestIdeaBtn}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun UpdateAvailableBanner(
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val updateState by AppUpdateManager.state.collectAsState()
    val release = updateState.availableRelease
    val visible = release != null && !updateState.bannerDismissed

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(AuroraMotion.smoothTween(340)) { -it } + fadeIn(tween(240)),
        exit = slideOutVertically(AuroraMotion.smoothTween(260)) { -it } + fadeOut(tween(200)),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        if (release != null) {
            val pulse = rememberInfiniteTransition(label = "updateDotPulse")
            val dotAlphaState = pulse.animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dotAlpha"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                palette.surface.copy(alpha = 0.94f),
                                palette.accentDeep.copy(alpha = 0.88f)
                            )
                        )
                    )
                    .border(
                        width = 1.2.dp,
                        color = palette.accentGlow.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .clickable { AppUpdateManager.openUpdateDialog() }
                    .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .graphicsLayer { alpha = dotAlphaState.value }
                        .clip(CircleShape)
                        .background(palette.accentGlow)
                )
                Text(
                    text = strings.updateAvailableBanner(release.versionName),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { AppUpdateManager.dismissBanner() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✕",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun UpdateAvailableDialog() {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current
    val updateState by AppUpdateManager.state.collectAsState()
    val release = updateState.availableRelease
    if (!updateState.showUpdateDialog || release == null) return
    val status = updateState.status
    val isDownloading = status is UpdateStatus.Downloading

    Dialog(
        onDismissRequest = {
            if (!isDownloading) AppUpdateManager.dismissUpdateDialog()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(palette.backgroundBottom.copy(alpha = 0.96f))
                .border(
                    width = 1.2.dp,
                    brush = Brush.linearGradient(
                        listOf(palette.accentGlow.copy(alpha = 0.7f), palette.glassBorder.copy(alpha = 0.3f))
                    ),
                    shape = RoundedCornerShape(28.dp)
                )
                .padding(22.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SurfMascotFace(size = 76.dp, isConnected = true)

                Text(
                    text = strings.updateAvailableTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.accent.copy(alpha = 0.16f))
                        .border(1.dp, palette.accentGlow.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "v${updateState.currentVersionName}  →  v${release.versionName}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentGlow
                    )
                }

                if (release.changelog.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surface.copy(alpha = 0.62f))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = release.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }

                when (status) {
                    is UpdateStatus.Downloading -> {
                        val pct = (status.progress * 100f).toInt().coerceIn(0, 100)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LinearProgressIndicator(
                                progress = { status.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = palette.accentGlow,
                                trackColor = palette.surface
                            )
                            Text(
                                text = strings.updateDownloading(pct),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.accentGlow,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    is UpdateStatus.NeedsInstallPermission -> {
                        Text(
                            text = strings.updateNeedsPermission,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accentGlow,
                            textAlign = TextAlign.Center
                        )
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Text(
                            text = "✓ ${strings.updateReady}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accentGlow,
                            textAlign = TextAlign.Center
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF8FA3),
                            textAlign = TextAlign.Center
                        )
                    }
                    else -> Unit
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surface.copy(alpha = 0.75f))
                            .border(1.dp, palette.glassBorder.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                            .clickable(enabled = !isDownloading) {
                                AppUpdateManager.dismissUpdateDialog()
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.updateLater,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textSecondary
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1.25f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(palette.accent, palette.accentDeep)
                                )
                            )
                            .clickable(enabled = !isDownloading) {
                                AppUpdateManager.startDownloadAndInstall(context)
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.updateInstall,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.backgroundTop
                        )
                    }
                }
            }
        }
    }
}

private fun openSupportEmail(context: Context, copiedToast: String) {
    val subject = Uri.encode("Aurora Proxy — идея / обратная связь")
    val mailIntent = Intent(
        Intent.ACTION_SENDTO,
        Uri.parse("mailto:${AppUpdateConfig.SUPPORT_EMAIL}?subject=$subject")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    runCatching {
        context.startActivity(mailIntent)
    }.onFailure {
        copyEmailToClipboard(context, AppUpdateConfig.SUPPORT_EMAIL, copiedToast)
    }
}

private fun copyEmailToClipboard(context: Context, email: String, toastMessage: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("Support Email", email))
    Toast.makeText(context, "$toastMessage: $email", Toast.LENGTH_SHORT).show()
}
