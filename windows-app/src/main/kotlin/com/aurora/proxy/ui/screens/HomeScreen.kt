package com.aurora.proxy.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import com.aurora.proxy.platform.LocalContext
import com.aurora.proxy.platform.DesktopPlatform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurora.proxy.data.SubscriptionEntry
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.data.SubscriptionUserInfo
import com.aurora.proxy.jni.AuroraCore
import com.aurora.proxy.media.AuroraMediaController
import com.aurora.proxy.ui.components.AuroraAmbientBackground
import com.aurora.proxy.ui.components.AuroraGlyph
import com.aurora.proxy.ui.components.AuroraIcon
import androidx.compose.ui.graphics.drawscope.withTransform
import com.aurora.proxy.ui.components.ExpandedPlayerOverlay
import com.aurora.proxy.ui.components.LiquidGlassCard
import com.aurora.proxy.ui.components.MiniPlayerCard
import com.aurora.proxy.ui.components.PulsingDot
import com.aurora.proxy.ui.components.SurfMascotButton
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import com.aurora.proxy.ui.theme.LocalWindowActive
import com.aurora.proxy.vpn.AuroraVpnService
import com.aurora.proxy.vpn.ServerPingResult
import com.aurora.proxy.vpn.VpnManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ProfileItem(
    val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val source: String = ""
)

private data class SnapshotState(
    val profiles: List<ProfileItem> = emptyList(),
    val activeIndex: Int? = null,
    val error: String? = null
)

private sealed interface PingUiState {
    data object Checking : PingUiState
    data class Ok(val ms: Int, val isUdp: Boolean) : PingUiState
    data class Error(val message: String) : PingUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    refreshTrigger: Int = 0,
    pendingConnect: Boolean = false,
    openSettingsTrigger: Int = 0,
    openDiagnosticsTrigger: Int = 0,
    visualConfig: AuroraVisualConfig = AuroraVisualConfig(),
    onVisualConfigChange: (AuroraVisualConfig) -> Unit = {},
    onPendingConnectHandled: () -> Unit = {},
    onAddSubscriptionClick: () -> Unit = {},
    autoConnectAlreadyAttempted: Boolean = false,
    onAutoConnectAttempted: () -> Unit = {},
    onServersChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var isLoading by remember { mutableStateOf(true) }
    var isRefreshingSub by remember { mutableStateOf(false) }
    var isPingingAll by remember { mutableStateOf(false) }
    var isPickingBest by remember { mutableStateOf(false) }
    var isTestingTunnel by remember { mutableStateOf(false) }
    var isConnectingLocal by remember { mutableStateOf(false) }
    var autoConnectAttempted by remember(autoConnectAlreadyAttempted) { mutableStateOf(autoConnectAlreadyAttempted) }
    var tunnelTestStatus by remember { mutableStateOf<String?>(null) }
    var tunnelTestIsError by remember { mutableStateOf(false) }

    var showServerSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showExpandedPlayer by remember { mutableStateOf(false) }
    var settingsInitialPage by remember { mutableStateOf(0) }
    val mediaState by AuroraMediaController.state.collectAsState()

    LaunchedEffect(openSettingsTrigger) {
        if (openSettingsTrigger > 0) {
            if (showSettingsSheet && settingsInitialPage == 0) {
                showSettingsSheet = false
            } else {
                settingsInitialPage = 0
                showSettingsSheet = true
            }
        }
    }

    LaunchedEffect(openDiagnosticsTrigger) {
        if (openDiagnosticsTrigger > 0) {
            settingsInitialPage = 4
            showSettingsSheet = true
        }
    }

    LaunchedEffect(visualConfig.playerEnabled, visualConfig.playerCompact, mediaState.hasSession, mediaState.needsPermission) {
        if (!visualConfig.playerEnabled || visualConfig.playerCompact || !mediaState.hasSession || mediaState.needsPermission) {
            showExpandedPlayer = false
        }
    }

    LaunchedEffect(
        visualConfig.playerEnabled,
        visualConfig.playerSource,
        visualConfig.playerAppFilter,
        visualConfig.playerLocalPath,
        visualConfig.playerLocalName,
        visualConfig.playerLoopLocal,
        visualConfig.playerVolume
    ) {
        AuroraMediaController.syncConfig(context, visualConfig)
    }
    val lastToggleAtMs = remember { longArrayOf(0L) }
    var serverSearchQuery by remember { mutableStateOf("") }
    var selectedSubFilter by remember { mutableStateOf<String?>(null) }

    var snapshotState by remember { mutableStateOf(SnapshotState()) }
    var savedSubUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var savedSubs by remember { mutableStateOf<List<SubscriptionEntry>>(emptyList()) }
    var sourceToSub by remember { mutableStateOf<Map<String, SubscriptionEntry>>(emptyMap()) }
    var favoriteSources by remember { mutableStateOf(SubscriptionRepository.getFavoriteSources(context)) }
    var subUserInfo by remember { mutableStateOf<SubscriptionUserInfo?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var topBannerMessage by remember { mutableStateOf<String?>(null) }
    var pointerTarget by remember { mutableStateOf<Offset?>(null) }
    var screenSize by remember { mutableStateOf(IntSize.Zero) }
    var realIpInfo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var vpnIpInfo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isResolvingIp by remember { mutableStateOf(false) }
    val pingResults = remember { mutableStateMapOf<String, PingUiState>() }

    LaunchedEffect(topBannerMessage) {
        if (topBannerMessage != null) {
            delay(2600L)
            topBannerMessage = null
        }
    }

    var networkFlags by remember {
        mutableStateOf(AuroraVisualConfig.getNetworkFlags(context))
    }
    var protectionConfig by remember {
        mutableStateOf(com.aurora.proxy.data.NetworkRouting.loadProtection(context))
    }

    val isVpnConnected by AuroraVpnService.isConnectedFlow.collectAsState()
    val blockedSession by AuroraVpnService.blockedSessionFlow.collectAsState()
    val blockedTotal by AuroraVpnService.blockedTotalFlow.collectAsState()
    val serviceError by AuroraVpnService.lastErrorFlow.collectAsState()
    val recentLogs by AuroraVpnService.recentLogsFlow.collectAsState()

    fun reloadSnapshot(deduplicate: Boolean = false) {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                if (deduplicate) {
                    SubscriptionRepository.deduplicateExistingProfiles()
                }
                val snapResult = AuroraCore.snapshot()
                snapResult.map { json ->
                    val parsed = parseSnapshot(json, strings)
                    val urls = SubscriptionRepository.getSavedSubscriptionUrls(context)
                    val subs = SubscriptionRepository.getSubscriptionEntries(context)
                    val map = SubscriptionRepository.getSourceToSubscriptionMap(context)
                    val favs = SubscriptionRepository.getFavoriteSources(context)
                    val userInfo = SubscriptionRepository.getSubscriptionUserInfo(context)
                    arrayOf<Any?>(parsed, urls, subs, map, userInfo, favs)
                }
            }
            loaded
                .onSuccess { data ->
                    @Suppress("UNCHECKED_CAST")
                    snapshotState = data[0] as SnapshotState
                    @Suppress("UNCHECKED_CAST")
                    savedSubUrls = data[1] as List<String>
                    @Suppress("UNCHECKED_CAST")
                    savedSubs = data[2] as List<SubscriptionEntry>
                    @Suppress("UNCHECKED_CAST")
                    sourceToSub = data[3] as Map<String, SubscriptionEntry>
                    subUserInfo = data[4] as SubscriptionUserInfo?
                    @Suppress("UNCHECKED_CAST")
                    favoriteSources = data[5] as Set<String>
                    isLoading = false
                }
                .onFailure { error ->
                    snapshotState = SnapshotState(error = error.message ?: strings.coreReadError)
                    isLoading = false
                }
        }
    }

    fun startVpnConnection(profileIndex: Int = -1) {
        actionError = null
        AuroraVpnService.clearError()
        tunnelTestStatus = null
        isConnectingLocal = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                VpnManager.connect(context, profileIndex)
            }
            res.onFailure { err ->
                isConnectingLocal = false
                actionError = err.message ?: strings.connectFailed
            }
        }
    }

    fun requestConnect(profileIndex: Int = -1) {
        if (snapshotState.profiles.isEmpty()) {
            scope.launch {
                val res = snackbarHostState.showSnackbar(
                    message = strings.noServersSnack,
                    actionLabel = strings.add,
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    onAddSubscriptionClick()
                }
            }
            return
        }
        startVpnConnection(profileIndex)
    }

    fun pingSingle(profile: ProfileItem) {
        pingResults[profile.id] = PingUiState.Checking
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                VpnManager.pingServer(profile.host, profile.port, profile.protocol, isRu = strings.isRu)
            }
            pingResults[profile.id] = when (res) {
                is ServerPingResult.Reachable -> PingUiState.Ok(res.latencyMs, res.isUdpProbe)
                is ServerPingResult.Unreachable -> PingUiState.Error(res.reason)
            }
        }
    }

    fun pingAllServers() {
        val items = snapshotState.profiles
        if (items.isEmpty() || isPingingAll || isPickingBest) return
        isPingingAll = true
        for (p in items) {
            pingResults[p.id] = PingUiState.Checking
        }

        scope.launch {
            try {
                val semaphore = Semaphore(6)
                supervisorScope {
                    items.map { profile ->
                        async(Dispatchers.IO) {
                            val res = semaphore.withPermit {
                                VpnManager.pingServer(profile.host, profile.port, profile.protocol, isRu = strings.isRu)
                            }
                            withContext(Dispatchers.Main) {
                                pingResults[profile.id] = when (res) {
                                    is ServerPingResult.Reachable -> PingUiState.Ok(res.latencyMs, res.isUdpProbe)
                                    is ServerPingResult.Unreachable -> PingUiState.Error(res.reason)
                                }
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                isPingingAll = false
            }
        }
    }

    fun pickBestServer(candidates: List<Pair<Int, ProfileItem>>) {
        val list = if (candidates.isNotEmpty()) candidates else snapshotState.profiles.mapIndexed { i, p -> i to p }
        if (list.isEmpty() || isPickingBest || isPingingAll) return
        isPickingBest = true
        actionError = null
        for ((_, p) in list) {
            pingResults[p.id] = PingUiState.Checking
        }

        scope.launch {
            val measured = try {
                val semaphore = Semaphore(6)
                supervisorScope {
                    list.map { (idx, profile) ->
                        async(Dispatchers.IO) {
                            val res = semaphore.withPermit {
                                VpnManager.pingServer(profile.host, profile.port, profile.protocol, isRu = strings.isRu)
                            }
                            withContext(Dispatchers.Main) {
                                pingResults[profile.id] = when (res) {
                                    is ServerPingResult.Reachable -> PingUiState.Ok(res.latencyMs, res.isUdpProbe)
                                    is ServerPingResult.Unreachable -> PingUiState.Error(res.reason)
                                }
                            }
                            Triple(idx, profile, res)
                        }
                    }.awaitAll()
                }
            } finally {
                isPickingBest = false
            }

            val best = measured
                .mapNotNull { (idx, profile, res) ->
                    (res as? ServerPingResult.Reachable)?.let { Triple(idx, profile, it.latencyMs) }
                }
                .minByOrNull { it.third }

            if (best != null) {
                val (_, bestProfile, bestMs) = best
                val currentIdx = snapshotState.profiles.indexOfFirst { it.id == bestProfile.id }
                if (currentIdx !in snapshotState.profiles.indices) return@launch
                val wasSelected = snapshotState.activeIndex == currentIdx
                withContext(Dispatchers.IO) {
                    AuroraCore.activate(currentIdx)
                    SubscriptionRepository.saveSelectedServer(
                        context = context,
                        source = bestProfile.source,
                        name = bestProfile.name,
                        host = bestProfile.host,
                        port = bestProfile.port
                    )
                    AuroraCore.saveProfiles()
                }
                snapshotState = snapshotState.copy(activeIndex = currentIdx)
                onServersChanged()
                showServerSheet = false
                topBannerMessage = strings.bestServerPicked(bestProfile.name, bestMs)
                if ((isVpnConnected || isConnectingLocal) && !wasSelected) {
                    requestConnect(currentIdx)
                }
            } else {
                actionError = strings.noReachableServers
            }
        }
    }

    fun refreshSubscription() {
        if (isRefreshingSub) return
        if (savedSubUrls.isEmpty() && savedSubs.isEmpty()) {
            if (showServerSheet) {
                actionError = strings.noSubUrlSnack
            } else {
                scope.launch {
                    val res = snackbarHostState.showSnackbar(
                        message = strings.noSubUrlSnack,
                        actionLabel = strings.add,
                        duration = SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        onAddSubscriptionClick()
                    }
                }
            }
            return
        }

        val wasConnected = isVpnConnected || isConnectingLocal
        if (wasConnected) {
            VpnManager.disconnect(context)
            isConnectingLocal = false
            tunnelTestStatus = null
        }

        isRefreshingSub = true
        actionError = null

        scope.launch {
            val result = try {
                if (wasConnected) {
                    delay(450L)
                }
                withContext(Dispatchers.IO) {
                    SubscriptionRepository.refreshAllSubscriptions(context)
                }
            } finally {
                isRefreshingSub = false
            }

            result.onSuccess { summary ->
                pingResults.clear()
                reloadSnapshot()
                onServersChanged()
                val msg = buildString {
                    append(strings.subscriptionUpdated(summary.totalParsed))
                    if (summary.skippedErrors > 0) {
                        append(" (${strings.skippedProfiles(summary.skippedErrors)})")
                    }
                    if (wasConnected) {
                        append(" · ")
                        append(strings.tapToConnect)
                    }
                }
                topBannerMessage = msg
            }.onFailure { err ->
                actionError = err.message ?: strings.refreshError
            }
        }
    }

    fun runTunnelTest() {
        if (!isVpnConnected || isTestingTunnel) return
        isTestingTunnel = true
        tunnelTestStatus = strings.tunnelTesting
        tunnelTestIsError = false
        scope.launch {
            val res = try {
                withContext(Dispatchers.IO) {
                    AuroraVpnService.testActiveProxyLatency(isRu = strings.isRu)
                }
            } finally {
                isTestingTunnel = false
            }
            res.onSuccess { delayMs ->
                tunnelTestStatus = strings.tunnelOk(delayMs)
                tunnelTestIsError = false
            }.onFailure { err ->
                tunnelTestStatus = strings.tunnelError(err.message?.take(100) ?: strings.errorShort)
                tunnelTestIsError = true
            }
        }
    }

    LaunchedEffect(refreshTrigger) {
        reloadSnapshot(deduplicate = refreshTrigger > 0)
    }

    LaunchedEffect(pendingConnect, isLoading) {
        if (pendingConnect && !isLoading) {
            onPendingConnectHandled()
            autoConnectAttempted = true
            onAutoConnectAttempted()
            if (snapshotState.profiles.isNotEmpty()) {
                requestConnect(snapshotState.activeIndex ?: 0)
            }
        }
    }

    LaunchedEffect(isLoading, visualConfig.autoConnectOnLaunch) {
        if (!isLoading && !autoConnectAttempted && visualConfig.autoConnectOnLaunch && !pendingConnect) {
            autoConnectAttempted = true
            onAutoConnectAttempted()
            if (!isVpnConnected && !isConnectingLocal && snapshotState.profiles.isNotEmpty()) {
                requestConnect(snapshotState.activeIndex ?: 0)
            }
        }
    }

    LaunchedEffect(isVpnConnected) {
        if (isVpnConnected) {
            isConnectingLocal = false
            actionError = null
            AuroraVpnService.clearError()
            tunnelTestStatus = null
            tunnelTestIsError = false
        }
    }

    LaunchedEffect(serviceError) {
        if (serviceError != null) {
            isConnectingLocal = false
        }
    }

    LaunchedEffect(isConnectingLocal) {
        if (isConnectingLocal) {
            delay(20000)
            if (isConnectingLocal) {
                isConnectingLocal = false
                if (!isVpnConnected) {
                    actionError = strings.connectTimeout
                }
            }
        }
    }

    val displayIndex = when {
        snapshotState.activeIndex != null && snapshotState.activeIndex in snapshotState.profiles.indices ->
            snapshotState.activeIndex!!
        snapshotState.profiles.isNotEmpty() -> 0
        else -> null
    }
    val displayProfile = displayIndex?.let { snapshotState.profiles[it] }

    val statusColor by animateColorAsState(
        targetValue = when {
            isVpnConnected -> palette.accentGlow
            isConnectingLocal -> palette.accent
            else -> palette.textSecondary
        },
        animationSpec = tween(520),
        label = "statusColor"
    )
    val statusDotColor by animateColorAsState(
        targetValue = if (isVpnConnected) palette.accent else palette.textSecondary,
        animationSpec = tween(520),
        label = "statusDot"
    )



    LaunchedEffect(Unit) {
        val fetched = withContext(Dispatchers.IO) { fetchPublicIpAndFlag(useVpnProxy = false) }
        if (fetched != null) {
            realIpInfo = fetched
        }
    }

    LaunchedEffect(isVpnConnected, displayProfile?.id) {
        if (isVpnConnected) {
            isResolvingIp = true
            vpnIpInfo = null
            var resolved: Pair<String, String>? = null
            for (attempt in 0..2) {
                delay(if (attempt == 0) 550L else 1100L)
                resolved = withContext(Dispatchers.IO) { fetchPublicIpAndFlag(useVpnProxy = true) }
                if (resolved != null) break
            }

            if (resolved == null && displayProfile != null && displayProfile.host.isNotBlank()) {
                resolved = withContext(Dispatchers.IO) {
                    fetchServerHostIpAndFlag(displayProfile.host)
                }
            }
            if (resolved != null) {
                vpnIpInfo = resolved
            }
            isResolvingIp = false
        } else {
            vpnIpInfo = null
            isResolvingIp = true
            delay(250L)
            val fetched = withContext(Dispatchers.IO) { fetchPublicIpAndFlag(useVpnProxy = false) }
            if (fetched != null) {
                realIpInfo = fetched
            }
            isResolvingIp = false
        }
    }

    AuroraAmbientBackground(isConnected = isVpnConnected) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { screenSize = it }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val active = event.changes.firstOrNull { it.pressed }
                            if (active != null && screenSize.width > 0 && screenSize.height > 0) {
                                val nx = ((active.position.x / screenSize.width) - 0.5f) * 2f
                                val ny = ((active.position.y / screenSize.height) - 0.5f) * 2f
                                pointerTarget = Offset(nx.coerceIn(-1f, 1f), ny.coerceIn(-1f, 1f))
                            } else {
                                pointerTarget = null
                            }
                        }
                    }
                }
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = palette.surface.copy(alpha = 0.96f),
                            contentColor = palette.textPrimary,
                            actionColor = palette.accentGlow,
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ThemeStarBadge(
                            size = 40.dp,
                            accent = palette.accent,
                            accentGlow = palette.accentGlow,
                            isActive = isVpnConnected || isConnectingLocal
                        )
                        Column {
                            Text(
                                text = "Aurora Proxy",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isVpnConnected || isConnectingLocal) {
                                    PulsingDot(
                                        color = statusDotColor,
                                        size = 8.dp
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(statusDotColor)
                                    )
                                }
                                AnimatedContent(
                                    targetState = when {
                                        isVpnConnected -> strings.statusProtected
                                        isConnectingLocal -> strings.statusConnecting
                                        else -> strings.statusOffline
                                    },
                                    transitionSpec = {
                                        (fadeIn(AuroraMotion.smoothTween(260)) +
                                            slideInVertically(AuroraMotion.smoothTween(260)) { it / 2 })
                                            .togetherWith(
                                                fadeOut(AuroraMotion.smoothTween(180)) +
                                                    slideOutVertically(AuroraMotion.smoothTween(180)) { -it / 2 }
                                            )
                                    },
                                    label = "headerStatus"
                                ) { statusLabel ->
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusColor
                                    )
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassCard(
                            shape = CircleShape,
                            onClick = { refreshSubscription() }
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isRefreshingSub) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.accent
                                    )
                                } else {
                                    AuroraIcon(
                                        glyph = AuroraGlyph.Refresh,
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }

                        LiquidGlassCard(
                            shape = CircleShape,
                            onClick = onAddSubscriptionClick
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                AuroraIcon(
                                    glyph = AuroraGlyph.Plus,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        LiquidGlassCard(
                            shape = CircleShape,
                            onClick = { showSettingsSheet = true }
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                AuroraIcon(
                                    glyph = AuroraGlyph.Sliders,
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                if (isLoading) {
                    CircularProgressIndicator(color = palette.accent)
                } else {
                    SurfMascotButton(
                        isConnected = isVpnConnected,
                        isConnecting = isConnectingLocal,
                        pointerTarget = pointerTarget,
                        onClick = {

                            val now = System.currentTimeMillis()
                            if (now - lastToggleAtMs[0] < 700L || isConnectingLocal) return@SurfMascotButton
                            lastToggleAtMs[0] = now
                            if (isVpnConnected) {
                                actionError = null
                                AuroraVpnService.clearError()
                                scope.launch(Dispatchers.IO) {
                                    VpnManager.disconnect(context)
                                }
                            } else {
                                requestConnect(displayIndex ?: 0)
                            }
                        }
                    )

                    Spacer(Modifier.height(10.dp))

                    AnimatedContent(
                        targetState = when {
                            isVpnConnected -> strings.vpnConnected
                            isConnectingLocal -> strings.vpnConnecting
                            else -> strings.tapToConnect
                        },
                        transitionSpec = {
                            (fadeIn(AuroraMotion.smoothTween(300)) +
                                slideInVertically(AuroraMotion.smoothTween(300)) { it / 3 })
                                .togetherWith(
                                    fadeOut(AuroraMotion.smoothTween(220)) +
                                        slideOutVertically(AuroraMotion.smoothTween(220)) { -it / 3 }
                                )
                        },
                        label = "vpnTitle"
                    ) { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isVpnConnected || isConnectingLocal) palette.accentGlow else palette.textPrimary
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    AnimatedContent(
                        targetState = when {
                            isVpnConnected -> strings.encryptedHint
                            isConnectingLocal -> strings.statusConnecting
                            else -> strings.statusOffline
                        },
                        transitionSpec = {
                            fadeIn(AuroraMotion.smoothTween(280)).togetherWith(fadeOut(AuroraMotion.smoothTween(200)))
                        },
                        label = "vpnSubtitle"
                    ) { subtitle ->
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = palette.textSecondary
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    val open2ip: () -> Unit = {
                        val url = if (strings.isRu) "https://2ip.ru" else "https://2ip.io"
                        DesktopPlatform.openUrl(url)
                    }

                    val activeIpPair: Pair<String, String>? = when {
                        isVpnConnected -> vpnIpInfo ?: displayProfile?.host?.takeIf { it.isNotBlank() }?.let { "🛡️" to it } ?: realIpInfo
                        else -> realIpInfo ?: displayProfile?.host?.takeIf { it.isNotBlank() }?.let { "🌐" to it }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            LiquidGlassCard(
                                shape = RoundedCornerShape(50),
                                onClick = open2ip
                            ) {
                                Text(
                                    text = "IPv6",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    color = palette.accentGlow,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }

                            if (activeIpPair != null) {
                                val toggleHideIp: () -> Unit = {
                                    val updated = visualConfig.copy(hideIp = !visualConfig.hideIp)
                                    AuroraVisualConfig.save(context, updated, sync = true)
                                    onVisualConfigChange(updated)
                                }
                                LiquidGlassCard(
                                    shape = RoundedCornerShape(50),
                                    rainbowHighlight = isVpnConnected && vpnIpInfo != null,
                                    onClick = toggleHideIp
                                ) {
                                    Box(
                                        modifier = Modifier.animateContentSize(
                                            animationSpec = AuroraMotion.smoothTween(260)
                                        ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AnimatedContent(
                                            targetState = visualConfig.hideIp,
                                            transitionSpec = {
                                                (fadeIn(AuroraMotion.smoothTween(240)) +
                                                    scaleIn(AuroraMotion.smoothTween(240), initialScale = 0.88f))
                                                    .togetherWith(
                                                        fadeOut(AuroraMotion.smoothTween(180)) +
                                                            scaleOut(AuroraMotion.smoothTween(180), targetScale = 0.88f)
                                                    )
                                            },
                                            label = "ipVisibilityToggle"
                                        ) { isHidden ->
                                            if (isHidden) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    IpEyeIcon(
                                                        color = palette.accentGlow,
                                                        pupilColor = palette.accent
                                                    )
                                                }
                                            } else {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if (isResolvingIp && isVpnConnected && vpnIpInfo == null) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(12.dp),
                                                            strokeWidth = 1.8.dp,
                                                            color = palette.accentGlow
                                                        )
                                                    }
                                                    AnimatedContent(
                                                        targetState = activeIpPair,
                                                        transitionSpec = {
                                                            (fadeIn(AuroraMotion.smoothTween(340)) +
                                                                slideInVertically(AuroraMotion.smoothTween(340)) {
                                                                    if (isVpnConnected) it / 2 else -it / 2
                                                                } +
                                                                scaleIn(AuroraMotion.smoothTween(340), initialScale = 0.92f))
                                                                .togetherWith(
                                                                    fadeOut(AuroraMotion.smoothTween(220)) +
                                                                        slideOutVertically(AuroraMotion.smoothTween(220)) {
                                                                            if (isVpnConnected) -it / 2 else it / 2
                                                                        }
                                                                )
                                                        },
                                                        label = "ipTransition"
                                                    ) { (flag, ip) ->
                                                        Text(
                                                            text = "$flag $ip",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = palette.textPrimary,
                                                            modifier = Modifier.widthIn(max = 165.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            LiquidGlassCard(
                                shape = RoundedCornerShape(50),
                                onClick = open2ip
                            ) {
                                Text(
                                    text = "2ip",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    color = palette.accentGlow,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    subUserInfo?.let { info ->
                        formatUserInfoSummary(info, strings)?.let { summaryText ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                    }

                    val showBlockedBadge = (protectionConfig.blockAds || protectionConfig.blockMalware) &&
                        (isVpnConnected || blockedTotal > 0L)
                    AnimatedVisibility(
                        visible = showBlockedBadge,
                        enter = fadeIn(AuroraMotion.smoothTween(260)) + expandVertically(AuroraMotion.smoothTween(260)),
                        exit = fadeOut(AuroraMotion.smoothTween(200)) + shrinkVertically(AuroraMotion.smoothTween(200))
                    ) {
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            AuroraIcon(
                                glyph = AuroraGlyph.Shield,
                                tint = palette.accentGlow.copy(alpha = 0.82f),
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = strings.blockedHomeBadge(blockedSession, blockedTotal),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary.copy(alpha = 0.88f)
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                val showMiniPlayer = visualConfig.playerEnabled && (
                    !visualConfig.playerAutoHide ||
                        visualConfig.playerSource == "local" ||
                        mediaState.hasSession ||
                        mediaState.needsPermission
                )
                AnimatedVisibility(
                    visible = showMiniPlayer,
                    enter = expandVertically(AuroraMotion.smoothTween(280)) + fadeIn(AuroraMotion.smoothTween(240)),
                    exit = shrinkVertically(AuroraMotion.smoothTween(220)) + fadeOut(AuroraMotion.smoothTween(180))
                ) {
                    MiniPlayerCard(
                        state = mediaState,
                        config = visualConfig,
                        onPlayPause = { AuroraMediaController.togglePlayPause() },
                        onNext = { AuroraMediaController.skipNext() },
                        onPrevious = { AuroraMediaController.skipPrevious() },
                        onSeek = { fraction -> AuroraMediaController.seekTo(fraction) },
                        onExpand = {
                            if (mediaState.hasSession && !mediaState.needsPermission && !visualConfig.playerCompact) {
                                showExpandedPlayer = true
                            }
                        },
                        onGrantPermission = { AuroraMediaController.openPermissionSettings(context) },
                        onOpenPlayerSettings = {
                            settingsInitialPage = 3
                            showSettingsSheet = true
                        },
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                val displayedError = actionError ?: serviceError ?: snapshotState.error
                LaunchedEffect(displayedError) {
                    if (displayedError != null) {
                        delay(6500)
                        actionError = null
                        AuroraVpnService.clearError()
                    }
                }
                if (displayedError != null) {
                    LiquidGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        shape = RoundedCornerShape(16.dp),
                        onClick = {
                            actionError = null
                            AuroraVpnService.clearError()
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = displayedError,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "✕",
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 10.dp)
                            )
                        }
                    }
                }

                if (displayProfile == null) {
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        onClick = onAddSubscriptionClick
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SurfMascotFace(size = 38.dp)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = strings.noServers,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = strings.noServersHint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                            Text(
                                text = "+ ${strings.add}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.accent
                            )
                        }
                    }
                } else {
                    val pingState = pingResults[displayProfile.id]
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        rainbowHighlight = isVpnConnected,
                        onClick = { showServerSheet = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            AnimatedContent(
                                targetState = displayProfile,
                                transitionSpec = {
                                    (fadeIn(AuroraMotion.smoothTween(260)) +
                                        slideInVertically(AuroraMotion.smoothTween(260)) { it / 4 })
                                        .togetherWith(
                                            fadeOut(AuroraMotion.smoothTween(180)) +
                                                slideOutVertically(AuroraMotion.smoothTween(180)) { -it / 4 }
                                        )
                                },
                                modifier = Modifier.weight(1f),
                                label = "selectedServerInfo"
                            ) { activeProfile ->
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = palette.accent.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = activeProfile.protocol.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.accentGlow,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = if (isVpnConnected) strings.activeServer else strings.selectedServer,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary
                                        )
                                    }
                                    Text(
                                        text = activeProfile.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${activeProfile.host}:${activeProfile.port}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(Modifier.width(10.dp))

                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PingBadge(
                                    state = pingState,
                                    onClick = { pingSingle(displayProfile) }
                                )
                                Text(
                                    text = "${strings.allServersCount(snapshotState.profiles.size)} ▾",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentGlow
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = topBannerMessage != null,
                enter = slideInVertically(tween(280)) { -it } + fadeIn(tween(240)),
                exit = slideOutVertically(tween(240)) { -it } + fadeOut(tween(200)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accent,
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = topBannerMessage.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.backgroundTop,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    )
                }
            }

            ExpandedPlayerOverlay(
                visible = showExpandedPlayer,
                state = mediaState,
                config = visualConfig,
                onDismiss = { showExpandedPlayer = false },
                onPlayPause = { AuroraMediaController.togglePlayPause() },
                onNext = { AuroraMediaController.skipNext() },
                onPrevious = { AuroraMediaController.skipPrevious() },
                onSeek = { fraction -> AuroraMediaController.seekTo(fraction) },
                onSeekBy = { deltaMs -> AuroraMediaController.seekBy(deltaMs) },
                onVolumeChange = { frac -> AuroraMediaController.setVolume(frac) },
                onCycleSleepTimer = { AuroraMediaController.cycleSleepTimer() },
                onOpenSettings = {
                    settingsInitialPage = 3
                    showSettingsSheet = true
                }
            )
        }
    }

    if (showServerSheet) {
        val serverSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val serverSheetAlpha = (0.76f + 0.22f * visualConfig.glassOpacity).coerceIn(0.78f, 0.98f)
        val serverListNestedScroll = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource
                ): Offset = available.copy(x = 0f)

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity
                ): Velocity = available.copy(x = 0f)
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showServerSheet = false },
            sheetState = serverSheetState,
            containerColor = palette.backgroundBottom.copy(alpha = serverSheetAlpha),
            contentColor = palette.textPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.serverCount(snapshotState.profiles.size),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Row {
                        TextButton(onClick = {
                            showServerSheet = false
                            onAddSubscriptionClick()
                        }) {
                            Text("+ ${strings.addKey}", color = palette.accent)
                        }
                        if (snapshotState.profiles.isNotEmpty()) {
                            TextButton(
                                enabled = !isRefreshingSub,
                                onClick = {
                                    if (isVpnConnected || isConnectingLocal) {
                                        VpnManager.disconnect(context)
                                        isConnectingLocal = false
                                    }
                                    val countToClear = snapshotState.profiles.size
                                    favoriteSources = emptySet()
                                    pingResults.clear()
                                    showServerSheet = false
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            for (i in countToClear - 1 downTo 0) {
                                                AuroraCore.removeProfile(i)
                                            }
                                            AuroraCore.saveProfiles()
                                            SubscriptionRepository.clearSelectedServer(context)
                                            SubscriptionRepository.clearFavoriteSources(context)
                                        }
                                        reloadSnapshot()
                                        onServersChanged()
                                    }
                                }
                            ) {
                                Text(strings.clear, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                val sheetError = actionError
                if (sheetError != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = sheetError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "✕",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clickable { actionError = null }
                            )
                        }
                    }
                } else if (topBannerMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.accent.copy(alpha = 0.20f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = topBannerMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentGlow,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = serverSearchQuery,
                    onValueChange = { serverSearchQuery = it },
                    placeholder = { Text(strings.searchServers) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.glassBorder,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                val filteredIndexed = remember(
                    snapshotState.profiles,
                    selectedSubFilter,
                    sourceToSub,
                    favoriteSources,
                    serverSearchQuery
                ) {
                    val q = serverSearchQuery.trim()
                    snapshotState.profiles.mapIndexed { idx, p -> idx to p }
                        .filter { (_, p) ->
                            val matchesSub = when (selectedSubFilter) {
                                null -> true
                                "__favorites__" -> p.source in favoriteSources
                                "__manual__" -> p.source !in sourceToSub
                                else -> sourceToSub[p.source]?.url == selectedSubFilter
                            }
                            val matchesQuery = q.isEmpty() ||
                                p.name.contains(q, ignoreCase = true) ||
                                p.protocol.contains(q, ignoreCase = true) ||
                                p.host.contains(q, ignoreCase = true)
                            matchesSub && matchesQuery
                        }
                        .sortedByDescending { (_, p) -> p.source in favoriteSources }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pingAllServers() },
                        enabled = snapshotState.profiles.isNotEmpty() && !isPingingAll && !isPickingBest && !isRefreshingSub,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isPingingAll) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isPingingAll) strings.pinging else "⚡ ${strings.pingAll}")
                    }

                    OutlinedButton(
                        onClick = { refreshSubscription() },
                        enabled = !isRefreshingSub,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isRefreshingSub) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = palette.accentGlow
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isRefreshingSub) strings.refreshing else "↻ ${strings.refresh}")
                    }
                }

                OutlinedButton(
                    onClick = { pickBestServer(filteredIndexed) },
                    enabled = snapshotState.profiles.isNotEmpty() && !isPickingBest && !isPingingAll && !isRefreshingSub,
                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = palette.accent.copy(alpha = 0.14f),
                        contentColor = palette.accentGlow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isPickingBest) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.accentGlow
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = if (isPickingBest) strings.pickingBest else "✦ ${strings.pickBest}",
                        fontWeight = FontWeight.SemiBold
                    )
                }

                val favCount = snapshotState.profiles.count { it.source in favoriteSources }
                if (savedSubs.isNotEmpty() || favCount > 0) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = selectedSubFilter == null,
                            onClick = { selectedSubFilter = null },
                            label = { Text(strings.all) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accentGlow
                            )
                        )
                        if (favCount > 0) {
                            FilterChip(
                                selected = selectedSubFilter == "__favorites__",
                                onClick = { selectedSubFilter = "__favorites__" },
                                label = { Text("★ ${strings.favoritesChip} ($favCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = palette.accentGlow
                                )
                            )
                        }
                        savedSubs.forEach { sub ->
                            FilterChip(
                                selected = selectedSubFilter == sub.url,
                                onClick = { selectedSubFilter = sub.url },
                                label = { Text("${sub.title} (${sub.sources.size})") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = palette.accentGlow
                                )
                            )
                        }
                        val manualCount = snapshotState.profiles.count { it.source !in sourceToSub }
                        if (manualCount > 0) {
                            FilterChip(
                                selected = selectedSubFilter == "__manual__",
                                onClick = { selectedSubFilter = "__manual__" },
                                label = { Text("${strings.manualKeys} ($manualCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = palette.accentGlow
                                )
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .nestedScroll(serverListNestedScroll),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(
                        items = filteredIndexed,
                        key = { _, pair -> "${pair.second.id}_${pair.first}" },
                        contentType = { _, _ -> "server_item" }
                    ) { _, pair ->
                        val originalIndex = pair.first
                        val profile = pair.second
                        val isSelected = snapshotState.activeIndex == originalIndex
                        val isFavorite = profile.source in favoriteSources
                        val pingState = pingResults[profile.id]

                        LiquidGlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            rainbowHighlight = isSelected,
                            animatedSheen = false,
                            onClick = {
                                val wasSelected = isSelected
                                snapshotState = snapshotState.copy(activeIndex = originalIndex)
                                showServerSheet = false
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        AuroraCore.activate(originalIndex)
                                        SubscriptionRepository.saveSelectedServer(
                                            context = context,
                                            source = profile.source,
                                            name = profile.name,
                                            host = profile.host,
                                            port = profile.port
                                        )
                                        AuroraCore.saveProfiles()
                                    }
                                    onServersChanged()
                                    if ((isVpnConnected || isConnectingLocal) && !wasSelected) {
                                        requestConnect(originalIndex)
                                    }
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 8.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            val src = profile.source
                                            val updated = if (src in favoriteSources) favoriteSources - src else favoriteSources + src
                                            favoriteSources = updated
                                            if (selectedSubFilter == "__favorites__" &&
                                                snapshotState.profiles.none { it.source in updated }
                                            ) {
                                                selectedSubFilter = null
                                            }
                                            scope.launch(Dispatchers.IO) {
                                                SubscriptionRepository.toggleFavoriteSource(context, src)
                                                withContext(Dispatchers.Main) {
                                                    onServersChanged()
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isFavorite) "★" else "☆",
                                        fontSize = 16.sp,
                                        color = if (isFavorite) Color(0xFFF2C94C) else palette.textSecondary.copy(alpha = 0.65f)
                                    )
                                }

                                Spacer(Modifier.width(4.dp))

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (isSelected) "✓ ${profile.name}" else profile.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) palette.accentGlow else palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${profile.protocol.uppercase()} • ${profile.host}:${profile.port}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(Modifier.width(8.dp))

                                PingBadge(
                                    state = pingState,
                                    onClick = { pingSingle(profile) }
                                )

                                TextButton(
                                    enabled = !isRefreshingSub,
                                    onClick = {
                                        if ((isVpnConnected || isConnectingLocal) && isSelected) {
                                            VpnManager.disconnect(context)
                                            isConnectingLocal = false
                                        }
                                        pingResults.remove(profile.id)
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                if (isSelected) {
                                                    SubscriptionRepository.clearSelectedServer(context)
                                                }
                                                AuroraCore.removeProfile(originalIndex)
                                                AuroraCore.saveProfiles()
                                            }
                                            reloadSnapshot()
                                            onServersChanged()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Text("✕", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showSettingsSheet) {
        SettingsSheet(
            visualConfig = visualConfig,
            networkFlags = networkFlags,
            recentLogs = recentLogs,
            initialPage = settingsInitialPage,
            onVisualConfigChange = { updated ->
                val isSliderDrag = updated.glassOpacity != visualConfig.glassOpacity ||
                    updated.ambientDensity != visualConfig.ambientDensity ||
                    updated.playerVolume != visualConfig.playerVolume
                AuroraVisualConfig.save(context, updated, sync = !isSliderDrag)
                onVisualConfigChange(updated)

            },
            onNetworkFlagsChange = { updated ->
                networkFlags = updated
                AuroraVisualConfig.saveNetworkFlags(context, updated)
            },
            onProtectionChanged = { updated ->
                protectionConfig = updated
                if (isVpnConnected && displayIndex != null) {
                    requestConnect(displayIndex)
                }
            },
            onConnectionModeChanged = {
                onServersChanged()
            },
            onDismiss = {
                showSettingsSheet = false
                settingsInitialPage = 0
            }
        )
    }
}

@Composable
private fun PingBadge(
    state: PingUiState?,
    onClick: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val (label, bgColor, textColor) = when (state) {
        null -> Triple(
            strings.ping,
            palette.accent.copy(alpha = 0.14f),
            palette.accentGlow
        )
        PingUiState.Checking -> Triple(
            strings.pingChecking,
            palette.accent.copy(alpha = 0.14f),
            palette.accentGlow
        )
        is PingUiState.Ok -> {
            val color = when {
                state.ms < 150 -> Color(0xFF4AE67C)
                state.ms < 350 -> Color(0xFFF59E0B)
                else -> MaterialTheme.colorScheme.error
            }
            Triple(
                if (state.isUdp) strings.pingUdp(state.ms) else strings.ms(state.ms),
                color.copy(alpha = 0.16f),
                color
            )
        }
        is PingUiState.Error -> Triple(
            state.message,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bgColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (state is PingUiState.Checking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                    color = textColor
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatUserInfoSummary(
    info: SubscriptionUserInfo,
    strings: com.aurora.proxy.ui.theme.AuroraStrings
): String? {
    val parts = mutableListOf<String>()
    val used = (info.uploadBytes ?: 0L) + (info.downloadBytes ?: 0L)
    val total = info.totalBytes
    if (total != null && total > 0L) {
        parts.add(strings.trafficOf(formatBytes(used, strings), formatBytes(total, strings)))
    } else if (used > 0L) {
        parts.add(strings.usedOf(formatBytes(used, strings)))
    }
    val expire = info.expireEpochSeconds
    if (expire != null && expire > 0L) {
        val dateStr = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(expire * 1000L))
        parts.add(strings.untilDate(dateStr))
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

private fun formatBytes(bytes: Long, strings: com.aurora.proxy.ui.theme.AuroraStrings): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return String.format(Locale.US, "%.1f ${strings.gb}", gb)
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.0f ${strings.mb}", mb)
}

private fun parseSnapshot(json: String, strings: com.aurora.proxy.ui.theme.AuroraStrings): SnapshotState {
    return runCatching {
        val obj = JSONObject(json)
        if (obj.has("error")) {
            return SnapshotState(error = obj.getString("error"))
        }

        val activeIndex = if (obj.isNull("active")) null else obj.optInt("active")
        val profilesArr = obj.optJSONArray("profiles")
        val list = buildList {
            if (profilesArr != null) {
                for (i in 0 until profilesArr.length()) {
                    val p = profilesArr.getJSONObject(i)
                    val singBoxType = p.optJSONObject("params")?.optString("singbox_type").orEmpty()
                    val displayProtocol = singBoxType.ifBlank { p.optString("protocol", "") }
                    add(
                        ProfileItem(
                            id = p.optString("id", i.toString()),
                            name = SubscriptionRepository.cleanServerName(
                                p.optString("name", "Server #${i + 1}")
                            ),
                            protocol = displayProtocol,
                            host = p.optString("host", ""),
                            port = p.optInt("port", 0),
                            source = p.optString("source", "")
                        )
                    )
                }
            }
        }
        SnapshotState(profiles = list, activeIndex = activeIndex)
    }.getOrElse { err ->
        SnapshotState(error = err.message ?: strings.invalidCoreJson)
    }
}

@Composable
private fun ThemeStarBadge(
    size: androidx.compose.ui.unit.Dp,
    accent: Color,
    accentGlow: Color,
    isActive: Boolean = false
) {
    val isWindowActive = LocalWindowActive.current
    val infinite = if (isWindowActive) rememberInfiniteTransition(label = "brandStar") else null
    val pulseState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "brandPulse"
    )
    val tiltState = infinite?.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(5200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "brandTilt"
    )
    val starPath = remember { Path() }
    val miniStarPath = remember { Path() }

    Canvas(modifier = Modifier.size(size)) {
        if (this.size.minDimension <= 1f) return@Canvas
        val pulse = pulseState?.value ?: 0f
        val tilt = tiltState?.value ?: 0f
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val outer = this.size.minDimension * (0.43f + 0.03f * pulse)
        val inner = outer * 0.34f

        val haloAlpha = (if (isActive) 0.36f else 0.24f) + 0.14f * pulse
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = haloAlpha), Color.Transparent),
                center = Offset(cx, cy),
                radius = outer * (1.28f + 0.14f * pulse)
            ),
            radius = outer * (1.28f + 0.14f * pulse),
            center = Offset(cx, cy)
        )

        withTransform({
            rotate(tilt, pivot = Offset(cx, cy))
        }) {
            starPath.rewind()
            starPath.moveTo(cx, cy - outer)
            starPath.quadraticTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + outer, cy)
            starPath.quadraticTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + outer)
            starPath.quadraticTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - outer, cy)
            starPath.quadraticTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - outer)
            starPath.close()
            drawPath(
                path = starPath,
                brush = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.92f), accentGlow, accent))
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.50f + 0.30f * pulse),
                radius = outer * 0.14f,
                center = Offset(cx, cy)
            )
        }

        val sx = cx + outer * 0.72f
        val sy = cy - outer * 0.68f
        val sr = outer * (0.14f + 0.08f * (1f - pulse))
        val si = sr * 0.30f
        miniStarPath.rewind()
        miniStarPath.moveTo(sx, sy - sr)
        miniStarPath.quadraticTo(sx + si * 0.4f, sy - si * 0.4f, sx + sr, sy)
        miniStarPath.quadraticTo(sx + si * 0.4f, sy + si * 0.4f, sx, sy + sr)
        miniStarPath.quadraticTo(sx - si * 0.4f, sy + si * 0.4f, sx - sr, sy)
        miniStarPath.quadraticTo(sx - si * 0.4f, sy - si * 0.4f, sx, sy - sr)
        miniStarPath.close()
        drawPath(
            path = miniStarPath,
            color = accentGlow.copy(alpha = 0.45f + 0.45f * (1f - pulse))
        )
    }
}

@Composable
private fun IpEyeIcon(
    color: Color,
    @Suppress("UNUSED_PARAMETER") pupilColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(width = 18.dp, height = 14.dp)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val strokePx = 1.6.dp.toPx()

        val eyePath = Path().apply {
            moveTo(w * 0.08f, cy)
            quadraticTo(cx, h * 0.06f, w * 0.92f, cy)
            quadraticTo(cx, h * 0.94f, w * 0.08f, cy)
            close()
        }
        drawPath(
            path = eyePath,
            color = color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = strokePx,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round
            )
        )
        drawCircle(
            color = color,
            radius = h * 0.19f,
            center = Offset(cx, cy)
        )
    }
}

private fun fetchPublicIpAndFlag(useVpnProxy: Boolean = false): Pair<String, String>? {
    val proxy = if (useVpnProxy) {
        Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", VpnManager.LOCAL_PROXY_PORT))
    } else {
        Proxy.NO_PROXY
    }

    val primary = runCatching {
        val conn = (URL("https://ipwho.is/").openConnection(proxy) as HttpURLConnection).apply {
            connectTimeout = 4500
            readTimeout = 4500
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (!json.optBoolean("success", true)) return@runCatching null
            val ip = json.optString("ip").trim()
            if (ip.isEmpty()) return@runCatching null
            val code = json.optString("country_code").trim()
            val flag = if (code.length == 2) countryCodeToFlag(code) else "🌐"
            flag to ip
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
    if (primary != null) return primary

    return runCatching {
        val conn = (URL("https://ipinfo.io/json").openConnection(proxy) as HttpURLConnection).apply {
            connectTimeout = 4500
            readTimeout = 4500
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val ip = json.optString("ip").trim()
            if (ip.isEmpty()) return@runCatching null
            val code = json.optString("country").trim()
            val flag = if (code.length == 2) countryCodeToFlag(code) else "🌐"
            flag to ip
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

private fun fetchServerHostIpAndFlag(host: String): Pair<String, String>? {
    return runCatching {
        val resolvedIp = InetAddress.getByName(host).hostAddress ?: return@runCatching null
        val conn = (URL("https://ipwho.is/$resolvedIp").openConnection() as HttpURLConnection).apply {
            connectTimeout = 3500
            readTimeout = 3500
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching "🛡️" to resolvedIp
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val code = json.optString("country_code").trim()
            val flag = if (code.length == 2) countryCodeToFlag(code) else "🛡️"
            flag to resolvedIp
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

private fun countryCodeToFlag(code: String): String {
    val upper = code.uppercase(Locale.US)
    if (upper.length != 2) return "🌐"
    val first = Character.codePointAt(upper, 0) - 0x41 + 0x1F1E6
    val second = Character.codePointAt(upper, 1) - 0x41 + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}
