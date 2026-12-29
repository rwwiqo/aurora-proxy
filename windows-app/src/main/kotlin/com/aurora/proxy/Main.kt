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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.data.NetworkRouting
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.jni.AuroraCore
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import com.aurora.proxy.platform.DesktopTray
import com.aurora.proxy.platform.TrayCallbacks
import com.aurora.proxy.platform.TraySnapshot
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.screens.HomeScreen
import com.aurora.proxy.ui.screens.SubscriptionScreen
import com.aurora.proxy.ui.screens.UpdateAvailableBanner
import com.aurora.proxy.ui.screens.UpdateAvailableDialog
import com.aurora.proxy.ui.theme.AuroraProxyTheme
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalWindowActive
import com.aurora.proxy.update.AppUpdateManager
import com.aurora.proxy.vpn.AuroraVpnService
import com.aurora.proxy.vpn.VpnManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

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
            java.net.Socket().use { sock ->
                sock.connect(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 1000)
                sock.soTimeout = 1500
                sock.getOutputStream().write("SHOW\n".toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
            }
        }
    }

    fun release() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { fileLock?.release() }
        fileLock = null
        runCatching { lockFileChannel?.close() }
        lockFileChannel = null
        runCatching { java.io.File(DesktopPlatform.dataDir, "instance.port").delete() }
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

private val appShutdownOnce = AtomicBoolean(false)

private fun performCleanShutdown() {
    if (!appShutdownOnce.compareAndSet(false, true)) return
    runCatching { DesktopTray.stopLinuxNative() }
    runCatching { com.aurora.proxy.media.AuroraMediaController.shutdown() }
    runCatching { AuroraVpnService.stopBlocking(syncProxyNotify = true) }
    runCatching { SingleInstance.release() }
}

fun main(args: Array<String>) {
    if ("--multi-instance" !in args && !SingleInstance.acquireOrNotifyExisting()) {
        return
    }

    Runtime.getRuntime().addShutdownHook(Thread({
        performCleanShutdown()
    }, "aurora-app-shutdown"))

    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
        performCleanShutdown()
        runCatching {
            val logFile = java.io.File(DesktopPlatform.dataDir, "crash.log")
            logFile.writeText(throwable.stackTraceToString(), Charsets.UTF_8)
        }
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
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
    }

    application {
        val context = DesktopContext.instance
        val initialVisualConfig = AuroraVisualConfig.load(context)

        val storagePath = remember { DesktopPlatform.dataDir.absolutePath + "/aurora" }
        remember {
            AuroraCore.init(storagePath)
            AppUpdateManager.init(context)
            true
        }

        val baseIcon = remember { DesktopTray.loadBaseAppIcon() }
        val windowIconPainter = remember(baseIcon) { BitmapPainter(baseIcon.toComposeImageBitmap()) }
        val connectedTrayPainter = remember(baseIcon) {
            BitmapPainter(DesktopTray.renderTrayIcon(baseIcon, connected = true, size = 64).toComposeImageBitmap())
        }
        val disconnectedTrayPainter = remember(baseIcon) {
            BitmapPainter(DesktopTray.renderTrayIcon(baseIcon, connected = false, size = 64).toComposeImageBitmap())
        }

        var visualConfig by remember { mutableStateOf(initialVisualConfig) }
        var isWindowVisible by remember { mutableStateOf(true) }
        var hasShownIntro by remember { mutableStateOf(false) }
        var autoConnectAttempted by remember { mutableStateOf(false) }
        var bringToFrontTrigger by remember { mutableIntStateOf(0) }
        var openSettingsTrigger by remember { mutableIntStateOf(0) }
        var openDiagnosticsTrigger by remember { mutableIntStateOf(0) }
        var homeRefreshTrigger by remember { mutableIntStateOf(0) }
        var trayRefreshTick by remember { mutableIntStateOf(0) }

        val windowState = rememberWindowState(size = DpSize(440.dp, 840.dp))
        val trayState = rememberTrayState()
        val trayScope = rememberCoroutineScope()
        val isConnected by AuroraVpnService.isConnectedFlow.collectAsState()
        val activeServer by AuroraVpnService.activeServerNameFlow.collectAsState()
        val isRu = visualConfig.language != "en"

        var connectionMode by remember { mutableStateOf(NetworkRouting.loadConnectionMode(context)) }
        var useLinuxNativeTray by remember { mutableStateOf(false) }
        var linuxTrayHostAvailable by remember { mutableStateOf(false) }
        val hasAwtTray = remember { runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false) }

        var quickServers by remember { mutableStateOf<List<com.aurora.proxy.platform.TrayServerEntry>>(emptyList()) }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                AuroraVpnService.cleanupStaleStateOnStartup()
                val changed = SubscriptionRepository.deduplicateExistingProfiles()
                SubscriptionRepository.restoreSelectedServer(context)
                if (changed) {
                    javax.swing.SwingUtilities.invokeLater {
                        homeRefreshTrigger++
                        trayRefreshTick++
                    }
                }
            }
        }
        LaunchedEffect(isConnected, activeServer, homeRefreshTrigger, trayRefreshTick) {
            connectionMode = NetworkRouting.loadConnectionMode(context)
            quickServers = withContext(Dispatchers.IO) {
                DesktopTray.loadQuickServers(context, limit = 10)
            }
        }
        val serverLabel = activeServer?.takeIf { it.isNotBlank() }
            ?: quickServers.firstOrNull { it.active }?.name
            ?: quickServers.firstOrNull()?.name

        val traySnapshot = remember(
            isConnected,
            serverLabel,
            connectionMode,
            quickServers,
            isWindowVisible,
            isRu
        ) {
            TraySnapshot(
                connected = isConnected,
                activeServerName = serverLabel,
                connectionMode = connectionMode,
                servers = quickServers,
                isWindowVisible = isWindowVisible,
                isRu = isRu
            )
        }

        fun showWindow() {
            javax.swing.SwingUtilities.invokeLater {
                isWindowVisible = true
                windowState.isMinimized = false
                bringToFrontTrigger++
            }
        }

        fun toggleWindowVisibility() {
            javax.swing.SwingUtilities.invokeLater {
                if (isWindowVisible && !windowState.isMinimized) {
                    isWindowVisible = false
                } else {
                    isWindowVisible = true
                    windowState.isMinimized = false
                    bringToFrontTrigger++
                }
            }
        }

        fun quitApp() {
            performCleanShutdown()
            exitApplication()
        }

        fun hideToTrayOrQuit() {
            if (!DesktopPlatform.isLinux) {
                if (hasAwtTray) {
                    isWindowVisible = false
                } else {
                    quitApp()
                }
                return
            }
            if (hasAwtTray && !useLinuxNativeTray) {
                isWindowVisible = false
                return
            }
            if (!useLinuxNativeTray) {
                quitApp()
                return
            }
            trayScope.launch(Dispatchers.IO) {
                val hasHost = DesktopTray.hasLinuxTrayHost(forceRefresh = true)
                javax.swing.SwingUtilities.invokeLater {
                    linuxTrayHostAvailable = hasHost
                    if (hasHost || hasAwtTray) {
                        isWindowVisible = false
                    } else {
                        quitApp()
                    }
                }
            }
        }

        fun tryHideToTray() {
            if (!DesktopPlatform.isLinux) {
                if (hasAwtTray) isWindowVisible = false
                return
            }
            if (hasAwtTray && !useLinuxNativeTray) {
                isWindowVisible = false
                return
            }
            if (!useLinuxNativeTray) return
            trayScope.launch(Dispatchers.IO) {
                val hasHost = DesktopTray.hasLinuxTrayHost(forceRefresh = true)
                javax.swing.SwingUtilities.invokeLater {
                    linuxTrayHostAvailable = hasHost
                    if (hasHost || hasAwtTray) {
                        isWindowVisible = false
                    }
                }
            }
        }

        fun connectVpn(profileIndex: Int = -1) {
            trayScope.launch(Dispatchers.IO) {
                val res = VpnManager.connect(context, profileIndex)
                if (res.isFailure) {
                    val msg = res.exceptionOrNull()?.message
                    if (!msg.isNullOrBlank()) DesktopPlatform.showToast(msg)
                }
                javax.swing.SwingUtilities.invokeLater { trayRefreshTick++ }
            }
        }

        fun disconnectVpn() {
            trayScope.launch(Dispatchers.IO) {
                VpnManager.disconnect(context)
                javax.swing.SwingUtilities.invokeLater { trayRefreshTick++ }
            }
        }

        fun reconnectVpn(profileIndex: Int = -1) {
            trayScope.launch(Dispatchers.IO) {
                AuroraVpnService.stopBlocking()
                val res = VpnManager.connect(context, profileIndex)
                if (res.isFailure) {
                    val msg = res.exceptionOrNull()?.message
                    if (!msg.isNullOrBlank()) DesktopPlatform.showToast(msg)
                }
                javax.swing.SwingUtilities.invokeLater { trayRefreshTick++ }
            }
        }

        fun toggleVpn() {
            if (AuroraVpnService.isConnected) {
                disconnectVpn()
            } else {
                connectVpn()
            }
        }

        fun selectServerFromTray(index: Int) {
            trayScope.launch(Dispatchers.IO) {
                AuroraCore.activate(index)
                AuroraCore.saveProfiles()
                if (AuroraVpnService.isConnected) {
                    AuroraVpnService.stopBlocking()
                }
                val res = VpnManager.connect(context, index)
                if (res.isFailure) {
                    val msg = res.exceptionOrNull()?.message
                    if (!msg.isNullOrBlank()) DesktopPlatform.showToast(msg)
                }
                javax.swing.SwingUtilities.invokeLater {
                    homeRefreshTrigger++
                    trayRefreshTick++
                }
            }
        }

        fun setModeFromTray(mode: ConnectionMode) {
            connectionMode = mode
            NetworkRouting.saveConnectionMode(context, mode)
            if (AuroraVpnService.isConnected) {
                reconnectVpn()
            } else {
                trayRefreshTick++
            }
        }

        fun openDiagnosticsFromTray() {
            javax.swing.SwingUtilities.invokeLater {
                isWindowVisible = true
                windowState.isMinimized = false
                bringToFrontTrigger++
                openDiagnosticsTrigger++
            }
        }

        // Start native StatusNotifierItem (SNI) tray on Linux — works across Hyprland/Waybar,
        // Quickshell, AGS, Sway, KDE Plasma, GNOME AppIndicator, XFCE, Cinnamon, i3/Polybar.
        DisposableEffect(Unit) {
            if (DesktopPlatform.isLinux) {
                val started = DesktopTray.startLinuxNative(
                    snapshot = traySnapshot,
                    baseIcon = baseIcon,
                    callbacks = object : TrayCallbacks {
                        override fun onToggleWindow() = toggleWindowVisibility()
                        override fun onToggleVpn() = toggleVpn()
                        override fun onConnect() = connectVpn()
                        override fun onReconnect() = reconnectVpn()
                        override fun onDisconnect() = disconnectVpn()
                        override fun onSelectServer(index: Int) = selectServerFromTray(index)
                        override fun onSetMode(mode: ConnectionMode) = setModeFromTray(mode)
                        override fun onOpenDiagnostics() = openDiagnosticsFromTray()
                        override fun onQuit() {
                            javax.swing.SwingUtilities.invokeLater { quitApp() }
                        }
                    }
                )
                useLinuxNativeTray = started
            }
            onDispose {
                DesktopTray.stopLinuxNative()
            }
        }

        // Sync Linux SNI tray icon, tooltip, and menu on IO thread (never block UI composition)
        LaunchedEffect(useLinuxNativeTray) {
            if (useLinuxNativeTray) {
                linuxTrayHostAvailable = withContext(Dispatchers.IO) {
                    DesktopTray.hasLinuxTrayHost(forceRefresh = true)
                }
            }
        }
        LaunchedEffect(useLinuxNativeTray, traySnapshot) {
            if (useLinuxNativeTray) {
                withContext(Dispatchers.IO) {
                    DesktopTray.updateLinuxNative(traySnapshot, baseIcon)
                }
            }
        }

        LaunchedEffect(Unit) {
            SingleInstance.startListening {
                showWindow()
            }
        }

        // Left-click (show/hide) & middle-click (toggle VPN) for AWT/Windows tray
        val useAwtTray = !useLinuxNativeTray && hasAwtTray
        LaunchedEffect(useAwtTray) {
            if (useAwtTray) {
                var attached = false
                repeat(25) {
                    if (attached) return@repeat
                    val icons = java.awt.SystemTray.getSystemTray().trayIcons
                    if (icons.isNotEmpty()) {
                        val icon = icons.last()
                        icon.addMouseListener(object : java.awt.event.MouseAdapter() {
                            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                                when {
                                    javax.swing.SwingUtilities.isLeftMouseButton(e) && e.clickCount == 1 -> {
                                        toggleWindowVisibility()
                                    }
                                    javax.swing.SwingUtilities.isMiddleMouseButton(e) && e.clickCount == 1 -> {
                                        toggleVpn()
                                    }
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

        if (useAwtTray) {
            Tray(
                state = trayState,
                icon = if (isConnected) connectedTrayPainter else disconnectedTrayPainter,
                tooltip = traySnapshot.tooltipTitle,
                onAction = { toggleWindowVisibility() },
                menu = {
                    Item(traySnapshot.statusText, enabled = false, onClick = {})
                    Separator()
                    if (isConnected) {
                        Item(if (isRu) "Переподключить (Reconnect)" else "Reconnect") {
                            reconnectVpn()
                        }
                        Item(if (isRu) "Отключить (Disconnect)" else "Disconnect") {
                            disconnectVpn()
                        }
                    } else {
                        Item(if (isRu) "Подключить (Connect)" else "Connect") {
                            connectVpn()
                        }
                    }
                    if (quickServers.isNotEmpty()) {
                        Menu(if (isRu) "Серверы" else "Servers") {
                            quickServers.forEach { srv ->
                                val mark = if (srv.active) "✓ " else "   "
                                val star = if (srv.isFavorite) "★ " else ""
                                Item("$mark$star${srv.name}") {
                                    selectServerFromTray(srv.index)
                                }
                            }
                        }
                    }
                    Menu(if (isRu) "Режим подключения" else "Connection mode") {
                        val proxyMark = if (connectionMode == ConnectionMode.SYSTEM_PROXY) "✓ " else "   "
                        val tunMark = if (connectionMode == ConnectionMode.TUN) "✓ " else "   "
                        Item("$proxyMark${if (isRu) "Системный прокси" else "System Proxy"}") {
                            setModeFromTray(ConnectionMode.SYSTEM_PROXY)
                        }
                        Item("$tunMark${if (isRu) "Системный туннель (TUN)" else "System Tunnel (TUN)"}") {
                            setModeFromTray(ConnectionMode.TUN)
                        }
                    }
                    Item(if (isRu) "Диагностика сети" else "Network Diagnostics") {
                        openDiagnosticsFromTray()
                    }
                    Separator()
                    Item(
                        if (isWindowVisible) {
                            if (isRu) "Свернуть в трей" else "Hide to Tray"
                        } else {
                            if (isRu) "Открыть Aurora Proxy" else "Open Aurora Proxy"
                        }
                    ) {
                        toggleWindowVisibility()
                    }
                    Item(if (isRu) "Выход" else "Quit") {
                        quitApp()
                    }
                }
            )
        }

        // Keep Window in composition with visible = isWindowVisible so hiding to the native
        // Linux SNI tray (e.g. Super+Q on Hyprland) never empties the Compose application and
        // never terminates the process or interrupts the active VPN connection.
        Window(
            onCloseRequest = {
                hideToTrayOrQuit()
            },
            visible = isWindowVisible,
                state = windowState,
                title = "Aurora Proxy",
                icon = windowIconPainter,
                onPreviewKeyEvent = { event ->
                    if (event.type == KeyEventType.KeyDown && event.isCtrlPressed) {
                        when {
                            event.key == Key.K || (event.isShiftPressed && event.key == Key.C) -> {
                                toggleVpn()
                                true
                            }
                            event.key == Key.R -> {
                                if (AuroraVpnService.isConnected) reconnectVpn() else connectVpn()
                                true
                            }
                            event.key == Key.D -> {
                                openDiagnosticsTrigger++
                                true
                            }
                            event.key == Key.Comma -> {
                                openSettingsTrigger++
                                true
                            }
                            event.key == Key.H -> {
                                if (linuxTrayHostAvailable || hasAwtTray || useLinuxNativeTray) {
                                    tryHideToTray()
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
            ) {
                LaunchedEffect(bringToFrontTrigger) {
                    if (bringToFrontTrigger > 0) {
                        runCatching {
                            window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
                            window.isVisible = true
                            val wasAlwaysOnTop = window.isAlwaysOnTop
                            window.isAlwaysOnTop = true
                            window.toFront()
                            window.requestFocus()
                            window.isAlwaysOnTop = wasAlwaysOnTop
                        }
                    }
                }
                val toastMsg by DesktopPlatform.toastFlow.collectAsState()

                LaunchedEffect(toastMsg) {
                    if (toastMsg != null) {
                        delay(2400)
                        DesktopPlatform.clearToast()
                    }
                }

                CompositionLocalProvider(
                    LocalWindowActive provides (isWindowVisible && !windowState.isMinimized)
                ) {
                AuroraProxyTheme(visualConfig = visualConfig) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        var showSubscriptionScreen by remember { mutableStateOf(false) }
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
                                            homeRefreshTrigger++
                                            trayRefreshTick++
                                            pendingConnect = connectNow
                                            showSubscriptionScreen = false
                                        },
                                        onChanged = {
                                            homeRefreshTrigger++
                                            trayRefreshTick++
                                        }
                                    )
                                } else {
                                    HomeScreen(
                                        refreshTrigger = homeRefreshTrigger,
                                        pendingConnect = pendingConnect,
                                        openSettingsTrigger = openSettingsTrigger,
                                        openDiagnosticsTrigger = openDiagnosticsTrigger,
                                        visualConfig = visualConfig,
                                        onVisualConfigChange = { updated ->
                                            visualConfig = updated
                                        },
                                        onPendingConnectHandled = { pendingConnect = false },
                                        onAddSubscriptionClick = { showSubscriptionScreen = true },
                                        autoConnectAlreadyAttempted = autoConnectAttempted,
                                        onAutoConnectAttempted = { autoConnectAttempted = true },
                                        onServersChanged = { trayRefreshTick++ }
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
