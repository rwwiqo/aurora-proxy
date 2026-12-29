package com.aurora.proxy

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.jni.AuroraCore
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.screens.HomeScreen
import com.aurora.proxy.ui.screens.SubscriptionScreen
import com.aurora.proxy.ui.screens.UpdateAvailableBanner
import com.aurora.proxy.ui.screens.UpdateAvailableDialog
import com.aurora.proxy.ui.theme.AuroraProxyTheme
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.update.AppUpdateManager
import androidx.compose.runtime.rememberCoroutineScope
import com.aurora.proxy.vpn.AuroraVpnService
import com.aurora.proxy.vpn.VpnManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.RenderingHints
import java.awt.image.BufferedImage

private fun createAppIconBitmap(): BufferedImage {
    val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("aurora-proxy.png")
    if (stream != null) {
        runCatching {
            stream.use { return javax.imageio.ImageIO.read(it) }
        }
    }
    val size = 64
    val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = java.awt.Color(0x09, 0x0D, 0x16)
    g.fillRoundRect(2, 2, size - 4, size - 4, 18, 18)
    g.color = java.awt.Color(0x19, 0xB2, 0xFA)
    g.fillOval(14, 14, size - 28, size - 28)
    g.dispose()
    return img
}

private object SingleInstance {
    private var lockFileChannel: java.nio.channels.FileChannel? = null
    private var fileLock: java.nio.channels.FileLock? = null
    private var serverSocket: java.net.ServerSocket? = null

    fun acquireOrNotifyExisting(): Boolean {
        val dir = DesktopPlatform.dataDir
        val lockFile = java.io.File(dir, "app.lock")
        val portFile = java.io.File(dir, "instance.port")
        return try {
            val ch = java.io.RandomAccessFile(lockFile, "rw").channel
            val lock = ch.tryLock()
            if (lock == null) {
                ch.close()
                notifyExisting(portFile)
                false
            } else {
                lockFileChannel = ch
                fileLock = lock
                val srv = java.net.ServerSocket(0, 4, java.net.InetAddress.getLoopbackAddress())
                serverSocket = srv
                portFile.writeText(srv.localPort.toString(), Charsets.UTF_8)
                true
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun notifyExisting(portFile: java.io.File) {
        runCatching {
            val port = portFile.readText(Charsets.UTF_8).trim().toIntOrNull() ?: return
            java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port).use { sock ->
                sock.soTimeout = 1500
                sock.getOutputStream().write("SHOW\n".toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
            }
        }
    }

    fun startListening(onShow: () -> Unit) {
        val srv = serverSocket ?: return
        Thread({
            while (!srv.isClosed) {
                try {
                    srv.accept().use { client ->
                        val line = client.getInputStream().bufferedReader().readLine()
                        if (line == "SHOW") {
                            onShow()
                        }
                    }
                } catch (_: Exception) {
                    if (srv.isClosed) break
                }
            }
        }, "aurora-single-instance").apply {
            isDaemon = true
            start()
        }
    }
}

fun main(args: Array<String>) {
    if ("--multi-instance" !in args && !SingleInstance.acquireOrNotifyExisting()) {
        return
    }

    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
        runCatching {
            AuroraVpnService.stopBlocking()
        }
        runCatching {
            val logFile = java.io.File(DesktopPlatform.dataDir, "crash.log")
            logFile.writeText(throwable.stackTraceToString(), Charsets.UTF_8)
        }
        runCatching {
            val crashLogPath = java.io.File(DesktopPlatform.dataDir, "crash.log").absolutePath
            javax.swing.JOptionPane.showMessageDialog(
                null,
                "Aurora Proxy error:\n${throwable.message ?: throwable::class.simpleName}\n\nLog: $crashLogPath",
                "Aurora Proxy",
                javax.swing.JOptionPane.ERROR_MESSAGE
            )
        }
    }

    application {
    val context = DesktopContext.instance
    val initialVisualConfig = AuroraVisualConfig.load(context)

    val storagePath = DesktopPlatform.dataDir.absolutePath + "/aurora"
    AuroraCore.init(storagePath)
    AuroraVpnService.cleanupStaleStateOnStartup()
    SubscriptionRepository.deduplicateExistingProfiles()
    SubscriptionRepository.restoreSelectedServer(context)
    AppUpdateManager.init(context)

    val iconPainter = remember { BitmapPainter(createAppIconBitmap().toComposeImageBitmap()) }
    var visualConfig by remember { mutableStateOf(initialVisualConfig) }
    var isWindowVisible by remember { mutableStateOf(true) }
    var hasShownIntro by remember { mutableStateOf(false) }
    var bringToFrontTrigger by remember { mutableIntStateOf(0) }
    val windowState = rememberWindowState(size = DpSize(440.dp, 840.dp))
    val trayState = rememberTrayState()
    val hasSystemTray = remember { runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false) }
    val trayScope = rememberCoroutineScope()
    val isConnected by AuroraVpnService.isConnectedFlow.collectAsState()
    val activeServer by AuroraVpnService.activeServerNameFlow.collectAsState()

    LaunchedEffect(isWindowVisible) {
        if (!isWindowVisible) {
            delay(350)
            System.gc()
        }
    }

    val isRu = visualConfig.language != "en"
    val serverLabel = activeServer?.takeIf { it.isNotBlank() }
        ?: remember(isConnected) {
            runCatching {
                val raw = AuroraCore.snapshot().getOrNull() ?: return@runCatching null
                val obj = org.json.JSONObject(raw)
                val profiles = obj.optJSONArray("profiles") ?: return@runCatching null
                if (profiles.length() == 0) return@runCatching null
                val idx = if (!obj.isNull("active")) obj.optInt("active", 0) else 0
                profiles.optJSONObject(idx.coerceIn(0, profiles.length() - 1))
                    ?.optString("name")
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

    LaunchedEffect(Unit) {
        SingleInstance.startListening {
            javax.swing.SwingUtilities.invokeLater {
                isWindowVisible = true
                windowState.isMinimized = false
                bringToFrontTrigger++
            }
        }
    }

    LaunchedEffect(Unit) {
        if (java.awt.SystemTray.isSupported()) {
            var attached = false
            repeat(25) {
                if (attached) return@repeat
                val icons = java.awt.SystemTray.getSystemTray().trayIcons
                if (icons.isNotEmpty()) {
                    val icon = icons.last()
                    icon.addMouseListener(object : java.awt.event.MouseAdapter() {
                        override fun mouseClicked(e: java.awt.event.MouseEvent) {
                            if (javax.swing.SwingUtilities.isLeftMouseButton(e) && e.clickCount == 1) {
                                isWindowVisible = true
                                windowState.isMinimized = false
                                bringToFrontTrigger++
                            }
                        }
                    })
                    attached = true
                } else {
                    delay(100)
                }
            }
        }
    }

    val statusText = when {
        isConnected && serverLabel != null ->
            if (isRu) "🟢 Подключено: $serverLabel" else "🟢 Connected: $serverLabel"
        isConnected ->
            if (isRu) "🟢 Подключено" else "🟢 Connected"
        serverLabel != null ->
            if (isRu) "⚪ Отключено • $serverLabel" else "⚪ Disconnected • $serverLabel"
        else ->
            if (isRu) "⚪ Отключено" else "⚪ Disconnected"
    }

    if (hasSystemTray) {
    Tray(
        state = trayState,
        icon = iconPainter,
        tooltip = if (isConnected && serverLabel != null) "Aurora Proxy — $serverLabel" else "Aurora Proxy",
        onAction = {
            isWindowVisible = true
            windowState.isMinimized = false
            bringToFrontTrigger++
        },
        menu = {
            Item(statusText, enabled = false, onClick = {})
            Separator()
            if (isConnected) {
                Item(if (isRu) "Переподключить (Reconnect)" else "Reconnect") {
                    trayScope.launch(Dispatchers.IO) {
                        AuroraVpnService.stopBlocking()
                        VpnManager.connect(context)
                    }
                }
                Item(if (isRu) "Отключить (Disconnect)" else "Disconnect") {
                    trayScope.launch(Dispatchers.IO) {
                        VpnManager.disconnect(context)
                    }
                }
            } else {
                Item(if (isRu) "Подключить (Connect)" else "Connect") {
                    trayScope.launch(Dispatchers.IO) {
                        VpnManager.connect(context)
                    }
                }
            }
            Separator()
            Item(
                if (isWindowVisible) {
                    if (isRu) "Свернуть в трей" else "Hide Window"
                } else {
                    if (isRu) "Открыть Aurora Proxy" else "Open Aurora Proxy"
                }
            ) {
                if (isWindowVisible) {
                    isWindowVisible = false
                } else {
                    isWindowVisible = true
                    windowState.isMinimized = false
                    bringToFrontTrigger++
                }
            }
            Item(if (isRu) "Выход" else "Quit") {
                com.aurora.proxy.media.AuroraMediaController.shutdown()
                AuroraVpnService.stopBlocking()
                exitApplication()
            }
        }
    )
    }

    if (isWindowVisible) {
    Window(
        onCloseRequest = {
            if (hasSystemTray) {
                isWindowVisible = false
            } else {
                com.aurora.proxy.media.AuroraMediaController.shutdown()
                AuroraVpnService.stopBlocking()
                exitApplication()
            }
        },
        visible = true,
        state = windowState,
        title = "Aurora Proxy",
        icon = iconPainter
    ) {
        LaunchedEffect(bringToFrontTrigger) {
            if (bringToFrontTrigger > 0) {
                window.isVisible = true
                window.toFront()
                window.requestFocus()
            }
        }
        val toastMsg by DesktopPlatform.toastFlow.collectAsState()

        LaunchedEffect(toastMsg) {
            if (toastMsg != null) {
                delay(2400)
                DesktopPlatform.clearToast()
            }
        }

        AuroraProxyTheme(visualConfig = visualConfig) {
            Surface(color = MaterialTheme.colorScheme.background) {
                var showSubscriptionScreen by remember { mutableStateOf(false) }
                var refreshTrigger by remember { mutableIntStateOf(0) }
                var pendingConnect by remember { mutableStateOf(false) }

                var showIntro by remember { mutableStateOf(!hasShownIntro) }
                var introPopped by remember { mutableStateOf(hasShownIntro) }
                val introScale by animateFloatAsState(
                    targetValue = if (introPopped) 1f else 0.65f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "introScale"
                )
                LaunchedEffect(Unit) {
                    if (!hasShownIntro) {
                        introPopped = true
                        AppUpdateManager.checkForUpdates(context, manual = false)
                        delay(720)
                        showIntro = false
                        hasShownIntro = true
                    }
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
                                    visualConfig = updated
                                },
                                onPendingConnectHandled = { pendingConnect = false },
                                onAddSubscriptionClick = { showSubscriptionScreen = true }
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = showIntro,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(380, easing = FastOutSlowInEasing))
                    ) {
                        val palette = LocalAuroraPalette.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            palette.backgroundTop,
                                            palette.backgroundMid,
                                            palette.backgroundBottom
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
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = "Aurora Proxy",
                                    style = MaterialTheme.typography.headlineMedium,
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

                    AnimatedVisibility(
                        visible = toastMsg != null,
                        enter = fadeIn() + scaleIn(initialScale = 0.92f),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp, start = 20.dp, end = 20.dp)
                    ) {
                        Surface(
                            color = Color(0xEE182032),
                            shape = RoundedCornerShape(14.dp),
                            tonalElevation = 6.dp
                        ) {
                            Text(
                                text = toastMsg.orEmpty(),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }
    }
    }
}
