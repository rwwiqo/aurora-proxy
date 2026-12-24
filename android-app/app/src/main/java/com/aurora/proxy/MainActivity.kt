package com.aurora.proxy

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.graphics.drawable.toDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.aurora.proxy.jni.AuroraCore
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.screens.HomeScreen
import com.aurora.proxy.ui.screens.SubscriptionScreen
import com.aurora.proxy.ui.screens.UpdateAvailableBanner
import com.aurora.proxy.ui.screens.UpdateAvailableDialog
import com.aurora.proxy.ui.theme.AuroraPalettes
import com.aurora.proxy.ui.theme.AuroraProxyTheme
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.update.AppUpdateManager
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_CONNECT = "auto_connect"
    }

    private var tileAutoConnectState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_AUTO_CONNECT, false) == true) {
            tileAutoConnectState.value = true
            intent?.removeExtra(EXTRA_AUTO_CONNECT)
        }

        val initialVisualConfig = AuroraVisualConfig.load(this)
        applyWindowThemeBackground(initialVisualConfig.themeId)
        enableHighRefreshRate()

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        requestNotificationPermissionIfNeeded()

        val storagePath = filesDir.absolutePath + "/aurora"
        AuroraCore.init(storagePath)
        com.aurora.proxy.data.SubscriptionRepository.deduplicateExistingProfiles()
        com.aurora.proxy.data.SubscriptionRepository.restoreSelectedServer(this)
        AppUpdateManager.init(this)

        setContent {
            var visualConfig by remember { mutableStateOf(initialVisualConfig) }

            AuroraProxyTheme(visualConfig = visualConfig) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    var showSubscriptionScreen by remember { mutableStateOf(false) }
                    var refreshTrigger by remember { mutableIntStateOf(0) }
                    var pendingConnect by remember { mutableStateOf(false) }

                    val tileAutoConnect by tileAutoConnectState
                    LaunchedEffect(tileAutoConnect) {
                        if (tileAutoConnect) {
                            tileAutoConnectState.value = false
                            showSubscriptionScreen = false
                            pendingConnect = true
                        }
                    }

                    var showIntro by remember { mutableStateOf(true) }
                    var introPopped by remember { mutableStateOf(false) }
                    val introScale by animateFloatAsState(
                        targetValue = if (introPopped) 1f else 0.65f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "introScale"
                    )
                    LaunchedEffect(Unit) {
                        introPopped = true
                        AppUpdateManager.checkForUpdates(this@MainActivity, manual = false)
                        delay(720)
                        showIntro = false
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = showSubscriptionScreen,
                            transitionSpec = {
                                if (targetState) {
                                    (slideInHorizontally(
                                        animationSpec = tween(340, easing = FastOutSlowInEasing),
                                        initialOffsetX = { it / 3 }
                                    ) + fadeIn(tween(280))).togetherWith(
                                        slideOutHorizontally(
                                            animationSpec = tween(320, easing = FastOutSlowInEasing),
                                            targetOffsetX = { -it / 5 }
                                        ) + fadeOut(tween(220))
                                    )
                                } else {
                                    (slideInHorizontally(
                                        animationSpec = tween(340, easing = FastOutSlowInEasing),
                                        initialOffsetX = { -it / 4 }
                                    ) + fadeIn(tween(280))).togetherWith(
                                        slideOutHorizontally(
                                            animationSpec = tween(320, easing = FastOutSlowInEasing),
                                            targetOffsetX = { it / 3 }
                                        ) + fadeOut(tween(220))
                                    )
                                }
                            },
                            label = "screenTransition"
                        ) { isSubScreen ->
                            if (isSubScreen) {
                                BackHandler {
                                    showSubscriptionScreen = false
                                }
                                SubscriptionScreen(
                                    onBack = { showSubscriptionScreen = false },
                                    onSaved = { connectNow ->
                                        refreshTrigger++
                                        pendingConnect = connectNow
                                        showSubscriptionScreen = false
                                    },
                                    onChanged = {
                                        refreshTrigger++
                                    }
                                )
                            } else {
                                HomeScreen(
                                    refreshTrigger = refreshTrigger,
                                    pendingConnect = pendingConnect,
                                    visualConfig = visualConfig,
                                    onVisualConfigChange = { updated ->
                                        if (updated.themeId != visualConfig.themeId) {
                                            applyWindowThemeBackground(updated.themeId)
                                        }
                                        visualConfig = updated
                                    },
                                    onPendingConnectHandled = { pendingConnect = false },
                                    onAddSubscriptionClick = { showSubscriptionScreen = true }
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = showIntro,
                            enter = fadeIn(tween(180)) + scaleIn(tween(260), initialScale = 0.85f),
                            exit = fadeOut(tween(360, easing = FastOutSlowInEasing))
                        ) {
                            val palette = LocalAuroraPalette.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                palette.backgroundTop,
                                                palette.backgroundMid,
                                                palette.backgroundBottom
                                            )
                                        )
                                    )
                                    .background(
                                        Brush.radialGradient(
                                            colors = listOf(
                                                palette.accent.copy(alpha = 0.18f),
                                                Color.Transparent
                                            )
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.scale(introScale)
                                ) {
                                    SurfMascotFace(size = 96.dp, isConnected = true)
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        text = "Aurora Proxy",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.textPrimary
                                    )
                                }
                            }
                        }

                        UpdateAvailableBanner(
                            modifier = Modifier.align(Alignment.TopCenter)
                        )

                        UpdateAvailableDialog()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_CONNECT, false)) {
            tileAutoConnectState.value = true
            intent.removeExtra(EXTRA_AUTO_CONNECT)
        }
    }

    override fun onStart() {
        super.onStart()
        com.aurora.proxy.media.AuroraMediaController.setForeground(true)
    }

    override fun onStop() {
        super.onStop()
        com.aurora.proxy.media.AuroraMediaController.setForeground(false)
    }

    private fun applyWindowThemeBackground(themeId: String) {
        val bgArgb = AuroraPalettes.byId(themeId).backgroundTop.toArgb()
        window.setBackgroundDrawable(bgArgb.toDrawable())
        window.decorView.setBackgroundColor(bgArgb)
    }

    private fun enableHighRefreshRate() {
        runCatching {
            val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val activeMode = currentDisplay.mode ?: return
            val bestMode = currentDisplay.supportedModes
                .filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate } ?: return
            if (bestMode.refreshRate > activeMode.refreshRate + 1f) {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = bestMode.modeId
                window.attributes = attrs
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
    }
}
