package com.aurora.proxy.ui.screens

import com.aurora.proxy.platform.DesktopContext as Context
import com.aurora.proxy.platform.DesktopPlatform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import com.aurora.proxy.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.data.NetworkRouting
import com.aurora.proxy.data.ProtectionConfig
import com.aurora.proxy.data.SplitConfig
import com.aurora.proxy.data.SplitMode
import com.aurora.proxy.media.AuroraMediaController
import com.aurora.proxy.ui.components.AuroraGlyph
import com.aurora.proxy.ui.components.AuroraIcon
import com.aurora.proxy.ui.components.AuroraSegmented
import com.aurora.proxy.ui.components.LiquidGlassCard
import com.aurora.proxy.ui.components.MusicNoteIcon
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraPalettes
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import com.aurora.proxy.ui.theme.NetworkToggleFlags
import com.aurora.proxy.update.AppUpdateManager
import com.aurora.proxy.vpn.NetworkDiagnostics
import com.aurora.proxy.vpn.NetworkDiagnosticsReport
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.filechooser.FileSystemView
import kotlin.math.roundToInt

private data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?
)

@Volatile
private var cachedInstalledApps: List<InstalledApp>? = null

private fun extractExeIcon(exePath: String): ImageBitmap? {
    if (!DesktopPlatform.isWindows || exePath.isBlank()) return null
    val file = File(exePath)
    if (!file.exists()) return null
    return runCatching {
        val fsv = FileSystemView.getFileSystemView()
        val swingIcon = runCatching { fsv.getSystemIcon(file, 32, 32) }.getOrNull()
            ?: fsv.getSystemIcon(file)
            ?: return null
        val w = swingIcon.iconWidth.coerceAtLeast(16)
        val h = swingIcon.iconHeight.coerceAtLeast(16)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        swingIcon.paintIcon(null, g, 0, 0)
        g.dispose()
        img.toComposeImageBitmap()
    }.getOrNull()
}

private fun decodeIconFile(file: File): ImageBitmap? {
    if (!file.isFile || file.length() <= 0L || file.length() > 4_000_000L) return null
    val lower = file.name.lowercase()
    if (lower.endsWith(".svg")) {
        return runCatching {
            val dim = 64
            org.jetbrains.skia.Data.makeFromBytes(file.readBytes()).use { data ->
                val svg = org.jetbrains.skia.svg.SVGDOM(data)
                svg.setContainerSize(dim.toFloat(), dim.toFloat())
                org.jetbrains.skia.Surface.makeRasterN32Premul(dim, dim).use { surface ->
                    svg.render(surface.canvas)
                    surface.makeImageSnapshot().use { snap ->
                        snap.toComposeImageBitmap()
                    }
                }
            }
        }.getOrNull()
    }
    return runCatching {
        org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).use { img ->
            img.toComposeImageBitmap()
        }
    }.getOrNull()
}

private fun loadLinuxAppIcon(iconName: String): ImageBitmap? {
    val clean = iconName.trim()
    if (clean.isBlank()) return null
    if (clean.startsWith("/")) {
        return decodeIconFile(File(clean))
    }
    val home = System.getProperty("user.home").orEmpty()
    val themeBases = listOf(
        File(home, ".local/share/icons/hicolor"),
        File(home, ".local/share/flatpak/exports/share/icons/hicolor"),
        File("/var/lib/flatpak/exports/share/icons/hicolor"),
        File("/usr/local/share/icons/hicolor"),
        File("/usr/share/icons/hicolor"),
        File("/usr/share/icons/Papirus"),
        File("/usr/share/icons/Adwaita"),
        File("/usr/share/icons/breeze"),
        File("/usr/share/icons/breeze-dark")
    )
    val sizes = listOf("64x64", "48x48", "128x128", "256x256", "32x32", "scalable")
    val categories = listOf("apps", "categories", "places", "mimetypes")
    val exts = listOf(".png", ".svg", ".webp", ".jpg")
    for (base in themeBases) {
        if (!base.isDirectory) continue
        for (sz in sizes) {
            for (cat in categories) {
                val dir = File(base, "$sz/$cat")
                if (!dir.isDirectory) continue
                for (ext in exts) {
                    val f = File(dir, if (clean.endsWith(ext, ignoreCase = true)) clean else "$clean$ext")
                    if (f.isFile) {
                        decodeIconFile(f)?.let { return it }
                    }
                }
            }
        }
        // Breeze/Papirus also use <theme>/apps/<size>/<icon>
        for (sz in listOf("64", "48", "32")) {
            val dir = File(base, "apps/$sz")
            if (!dir.isDirectory) continue
            for (ext in exts) {
                val f = File(dir, if (clean.endsWith(ext, ignoreCase = true)) clean else "$clean$ext")
                if (f.isFile) {
                    decodeIconFile(f)?.let { return it }
                }
            }
        }
    }
    val pixmaps = listOf(File("/usr/share/pixmaps"), File(home, ".local/share/icons"))
    for (dir in pixmaps) {
        if (!dir.isDirectory) continue
        for (ext in exts) {
            val f = File(dir, if (clean.endsWith(ext, ignoreCase = true)) clean else "$clean$ext")
            if (f.isFile) {
                decodeIconFile(f)?.let { return it }
            }
        }
    }
    return null
}

private data class SettingsCatalogState(
    val apps: List<InstalledApp> = emptyList(),
    val loading: Boolean = true
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    visualConfig: AuroraVisualConfig,
    networkFlags: NetworkToggleFlags,
    recentLogs: List<String>,
    onVisualConfigChange: (AuroraVisualConfig) -> Unit,
    onNetworkFlagsChange: (NetworkToggleFlags) -> Unit,
    onDismiss: () -> Unit,
    initialPage: Int = 0,
    onProtectionChanged: (ProtectionConfig) -> Unit = {},
    onConnectionModeChanged: (ConnectionMode) -> Unit = {}
) {
    val palette = LocalAuroraPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var page by remember(initialPage) { mutableIntStateOf(initialPage) }
    var connectionMode by remember { mutableStateOf(NetworkRouting.loadConnectionMode(context)) }
    var splitConfig by remember { mutableStateOf(NetworkRouting.loadSplit(context)) }
    var protectionConfig by remember { mutableStateOf(NetworkRouting.loadProtection(context)) }

    val refreshRate = remember {
        runCatching {
            java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .defaultScreenDevice.displayMode.refreshRate
                .takeIf { it > 1 } ?: 60
        }.getOrDefault(60)
    }

    fun updateConnectionMode(updated: ConnectionMode) {
        connectionMode = updated
        NetworkRouting.saveConnectionMode(context, updated)
        onConnectionModeChanged(updated)
    }

    fun updateSplit(updated: SplitConfig) {
        splitConfig = updated
        NetworkRouting.saveSplit(context, updated)
        onNetworkFlagsChange(networkFlags.copy(splitTunneling = updated.mode != SplitMode.OFF))
    }

    fun updateProtection(updated: ProtectionConfig) {
        protectionConfig = updated
        NetworkRouting.saveProtection(context, updated)
        onProtectionChanged(updated)
    }

    val sheetAlpha = (0.76f + 0.22f * visualConfig.glassOpacity).coerceIn(0.78f, 0.98f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.backgroundBottom.copy(alpha = sheetAlpha),
        contentColor = palette.textPrimary
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
        ) {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    val forward = targetState > initialState
                    (slideInHorizontally(AuroraMotion.smoothTween(300)) { if (forward) it / 3 else -it / 3 } +
                        fadeIn(AuroraMotion.smoothTween(260)))
                        .togetherWith(
                            slideOutHorizontally(AuroraMotion.smoothTween(260)) { if (forward) -it / 4 else it / 4 } +
                                fadeOut(AuroraMotion.smoothTween(200))
                        )
                },
                label = "settingsPageTransition"
            ) { currentPage ->
                when (currentPage) {
                    1 -> SplitTunnelPage(
                        config = splitConfig,
                        onConfigChange = ::updateSplit,
                        onBack = { page = 0 },
                        onDone = onDismiss
                    )

                    2 -> AboutPage(
                        onBack = { page = 0 },
                        onDone = onDismiss
                    )

                    3 -> PlayerSettingsPage(
                        visualConfig = visualConfig,
                        onVisualConfigChange = onVisualConfigChange,
                        onBack = { page = 0 },
                        onDone = onDismiss
                    )

                    4 -> DiagnosticsPage(
                        onBack = { page = 0 },
                        onDone = onDismiss
                    )

                    else -> SettingsMainPage(
                        visualConfig = visualConfig,
                        recentLogs = recentLogs,
                        refreshRate = refreshRate,
                        connectionMode = connectionMode,
                        splitConfig = splitConfig,
                        protectionConfig = protectionConfig,
                        onVisualConfigChange = onVisualConfigChange,
                        onConnectionModeChange = ::updateConnectionMode,
                        onSplitChange = ::updateSplit,
                        onProtectionChange = ::updateProtection,
                        onOpenSplit = { page = 1 },
                        onOpenAbout = { page = 2 },
                        onOpenPlayer = { page = 3 },
                        onOpenDiagnostics = { page = 4 },
                        onDismiss = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsMainPage(
    visualConfig: AuroraVisualConfig,
    recentLogs: List<String>,
    refreshRate: Int,
    connectionMode: ConnectionMode,
    splitConfig: SplitConfig,
    protectionConfig: ProtectionConfig,
    onVisualConfigChange: (AuroraVisualConfig) -> Unit,
    onConnectionModeChange: (ConnectionMode) -> Unit,
    onSplitChange: (SplitConfig) -> Unit,
    onProtectionChange: (ProtectionConfig) -> Unit,
    onOpenSplit: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current
    val latestVisualConfig by rememberUpdatedState(visualConfig)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SurfMascotFace(size = 34.dp)
                Text(
                    text = strings.settingsTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = palette.textPrimary
                )
            }
            DoneCheckButton(onClick = onDismiss)
        }

        LiquidGlassCard(shape = RoundedCornerShape(20.dp)) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.language,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (visualConfig.isRussian) "RU" else "EN",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accentGlow
                    )
                }
                AuroraSegmented(
                    items = listOf(strings.languageRu, strings.languageEn),
                    selectedIndex = if (visualConfig.isRussian) 0 else 1,
                    onSelect = { index ->
                        onVisualConfigChange(
                            visualConfig.copy(
                                language = if (index == 0) AuroraVisualConfig.LANGUAGE_RU
                                else AuroraVisualConfig.LANGUAGE_EN
                            )
                        )
                    }
                )
            }
        }

        SettingsLabel(strings.sectionLook)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AuroraPalettes.all.forEach { preset ->
                val selected = visualConfig.themeId == preset.id
                LiquidGlassCard(
                    shape = RoundedCornerShape(18.dp),
                    rainbowHighlight = selected,
                    onClick = {
                        onVisualConfigChange(visualConfig.copy(themeId = preset.id))
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(preset.swatchBrush)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = Color.White.copy(alpha = if (selected) 0.9f else 0.45f),
                                    shape = CircleShape
                                )
                        )
                        Text(
                            text = preset.colorName(strings.isRu),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }

        SettingsLabel(strings.sectionEffects)
        LiquidGlassCard(shape = RoundedCornerShape(24.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SettingsSwitchRow(
                    title = strings.mascotTitle,
                    subtitle = strings.mascotSub,
                    checked = visualConfig.showMascot,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(showMascot = it))
                    }
                )
                SettingsDivider()
                val minOpacity = 0.08f
                val maxOpacity = 0.96f
                val transparency = ((maxOpacity - visualConfig.glassOpacity) / (maxOpacity - minOpacity))
                    .coerceIn(0f, 1f)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.glassTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "${(transparency * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentGlow
                        )
                    }
                    Text(
                        text = strings.glassSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Slider(
                        value = transparency,
                        onValueChange = { newTransparency ->
                            val newOpacity = (maxOpacity - newTransparency * (maxOpacity - minOpacity))
                                .coerceIn(minOpacity, maxOpacity)
                            onVisualConfigChange(
                                visualConfig.copy(glassOpacity = newOpacity, liquidGlass = true)
                            )
                        },
                        onValueChangeFinished = {
                            AuroraVisualConfig.save(context, latestVisualConfig, sync = true)
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = palette.glassBorder.copy(alpha = 0.25f)
                        )
                    )
                }
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.rainbowTitle,
                    subtitle = strings.rainbowSub,
                    checked = visualConfig.rainbowBorder,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(rainbowBorder = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.particlesTitle,
                    subtitle = strings.particlesSub(refreshRate),
                    checked = visualConfig.ambientEnabled,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(ambientEnabled = it))
                    }
                )

                AnimatedVisibility(
                    visible = visualConfig.ambientEnabled,
                    enter = expandVertically(AuroraMotion.smoothTween(300)) + fadeIn(AuroraMotion.smoothTween(260)),
                    exit = shrinkVertically(AuroraMotion.smoothTween(240)) + fadeOut(AuroraMotion.smoothTween(200))
                ) {
                    Column {
                        val particleOptions = listOf(
                            "aurora" to strings.particleAurora,
                            "snow" to strings.particleSnow,
                            "sakura" to strings.particleSakura,
                            "ice_dust" to strings.particleFrost,
                            "fireflies" to strings.particleFireflies,
                            "stars" to strings.particleStars
                        )
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            particleOptions.forEach { (id, label) ->
                                FilterChip(
                                    selected = visualConfig.particleType == id,
                                    onClick = {
                                        onVisualConfigChange(visualConfig.copy(particleType = id))
                                    },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                        selectedLabelColor = palette.accentGlow
                                    )
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.density}: ${visualConfig.ambientDensity}",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                                modifier = Modifier.width(112.dp)
                            )
                            Slider(
                                value = visualConfig.ambientDensity.toFloat(),
                                onValueChange = {
                                    onVisualConfigChange(visualConfig.copy(ambientDensity = it.toInt()))
                                },
                                onValueChangeFinished = {
                                    AuroraVisualConfig.save(context, latestVisualConfig, sync = true)
                                },
                                valueRange = 15f..120f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = palette.glassBorder.copy(alpha = 0.25f)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        SettingsLabel(strings.sectionNetwork)
        LiquidGlassCard(shape = RoundedCornerShape(24.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = strings.connectionModeTitle,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    AuroraSegmented(
                        items = listOf(strings.connectionModeProxy, strings.connectionModeTun),
                        selectedIndex = if (connectionMode == ConnectionMode.TUN) 1 else 0,
                        onSelect = { index ->
                            onConnectionModeChange(
                                if (index == 1) ConnectionMode.TUN else ConnectionMode.SYSTEM_PROXY
                            )
                        }
                    )
                    Text(
                        text = when {
                            connectionMode == ConnectionMode.TUN && DesktopPlatform.isLinux -> strings.connectionModeTunHintLinux
                            connectionMode == ConnectionMode.TUN -> strings.connectionModeTunHintWindows
                            else -> strings.connectionModeProxyHint
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    val vpnConnected by com.aurora.proxy.vpn.AuroraVpnService.isConnectedFlow.collectAsState()
                    if (vpnConnected) {
                        Text(
                            text = strings.connectionModeReconnectHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentGlow
                        )
                    }
                }
                SettingsDivider()
                NetworkEntryRow(
                    title = strings.splitTunnelTitle,
                    subtitle = when (splitConfig.mode) {
                        SplitMode.OFF -> strings.splitTunnelSub
                        SplitMode.INCLUDE -> strings.modeSelectedHint
                        SplitMode.EXCLUDE -> strings.modeAllHint
                    },
                    selectedCount = splitConfig.packages.size,
                    checked = splitConfig.mode != SplitMode.OFF,
                    onCheckedChange = { enabled ->
                        onSplitChange(
                            splitConfig.copy(
                                mode = if (enabled) {
                                    if (splitConfig.mode == SplitMode.OFF) SplitMode.EXCLUDE else splitConfig.mode
                                } else SplitMode.OFF
                            )
                        )
                    },
                    onOpen = onOpenSplit
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.autoConnectTitle,
                    subtitle = strings.autoConnectSub,
                    checked = visualConfig.autoConnectOnLaunch,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(autoConnectOnLaunch = it))
                    }
                )
                SettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDiagnostics() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = strings.diagTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = strings.diagSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                    Text(
                        text = "›",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.accentGlow
                    )
                }
            }
        }

        SettingsLabel(strings.sectionProtection)
        val blockedSession by com.aurora.proxy.vpn.AuroraVpnService.blockedSessionFlow.collectAsState()
        val blockedTotal by com.aurora.proxy.vpn.AuroraVpnService.blockedTotalFlow.collectAsState()
        val protectionOn = protectionConfig.blockAds || protectionConfig.blockMalware
        LiquidGlassCard(shape = RoundedCornerShape(24.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SettingsSwitchRow(
                    title = strings.blockAdsTitle,
                    subtitle = strings.blockAdsSub,
                    checked = protectionConfig.blockAds,
                    onCheckedChange = {
                        onProtectionChange(protectionConfig.copy(blockAds = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.blockMalwareTitle,
                    subtitle = strings.blockMalwareSub,
                    checked = protectionConfig.blockMalware,
                    onCheckedChange = {
                        onProtectionChange(protectionConfig.copy(blockMalware = it))
                    }
                )
                if (protectionOn || blockedTotal > 0L) {
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (protectionOn) palette.accentGlow else palette.textSecondary.copy(alpha = 0.55f)
                                )
                        )
                        Text(
                            text = when {
                                blockedSession > 0L -> strings.blockedStats(blockedSession, blockedTotal)
                                protectionOn && blockedTotal > 0L -> strings.blockedStats(0L, blockedTotal)
                                protectionOn -> strings.blockedActiveZero
                                else -> strings.blockedTotalOnly(blockedTotal)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (protectionOn) palette.accentGlow else palette.textSecondary
                        )
                    }
                }
            }
        }
        Text(
            text = strings.protectionFootnote,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
        )

        SettingsLabel(strings.sectionSystem)
        LiquidGlassCard(shape = RoundedCornerShape(20.dp)) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = strings.displayTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = strings.displaySub,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                    Text(
                        text = strings.displayValue(refreshRate),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentGlow
                    )
                }
                SettingsDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = strings.hotkeysTitle,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    val shortcuts = listOf(
                        "Ctrl+K" to strings.hotkeysConnect,
                        "Ctrl+R" to strings.hotkeysReconnect,
                        "Ctrl+D" to strings.hotkeysDiag,
                        "Ctrl+," to strings.hotkeysSettings,
                        "Ctrl+H" to strings.hotkeysHide
                    )
                    shortcuts.forEach { (keys, label) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = keys,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentGlow
                                )
                            }
                        }
                    }
                }
            }
        }

        LiquidGlassCard(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.clickable { onOpenPlayer() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    MusicNoteIcon(color = palette.accentGlow, size = 16.dp)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = strings.playerTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        BetaBadge()
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (visualConfig.playerEnabled) palette.accent.copy(alpha = 0.22f)
                                    else palette.glassBorder.copy(alpha = 0.16f)
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (visualConfig.playerEnabled) strings.playerOnBadge else strings.playerOffBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (visualConfig.playerEnabled) palette.accentGlow else palette.textSecondary
                            )
                        }
                    }
                    Text(
                        text = strings.playerSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Text(
                    text = "›",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.accentGlow
                )
            }
        }

        val updateState by AppUpdateManager.state.collectAsState()
        LiquidGlassCard(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.clickable { onOpenAbout() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                InfoBadgeIcon(size = 26.dp, tint = palette.accentGlow)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.aboutTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        if (updateState.availableRelease != null) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentGlow)
                            )
                        }
                    }
                    Text(
                        text = "${strings.aboutSub} · v${updateState.currentVersionName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Text(
                    text = "›",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.accentGlow
                )
            }
        }

        if (recentLogs.isNotEmpty()) {
            var logsExpanded by remember { mutableStateOf(false) }
            LiquidGlassCard(shape = RoundedCornerShape(18.dp)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { logsExpanded = !logsExpanded }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.logsTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "${recentLogs.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Text(
                            text = if (logsExpanded) "⌄" else "›",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.accentGlow
                        )
                    }
                    AnimatedVisibility(
                        visible = logsExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(
                                color = palette.glassBorder.copy(alpha = 0.25f),
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                            Text(
                                text = recentLogs.takeLast(12).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PlayerSettingsPage(
    visualConfig: AuroraVisualConfig,
    onVisualConfigChange: (AuroraVisualConfig) -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current
    val latestPlayerVisualConfig by rememberUpdatedState(visualConfig)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHeader(
            title = strings.playerTitle,
            onBack = onBack,
            onDone = onDone,
            badge = { BetaBadge() }
        )

        LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SettingsSwitchRow(
                    title = strings.playerEnableTitle,
                    subtitle = strings.playerEnableSub,
                    checked = visualConfig.playerEnabled,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerEnabled = it))
                    }
                )
            }
        }

        SettingsLabel(strings.playerSourceSection)
        LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AuroraSegmented(
                    items = listOf(strings.playerModeSystem, strings.playerModeLocal),
                    selectedIndex = if (visualConfig.playerSource == "local") 1 else 0,
                    onSelect = { idx ->
                        onVisualConfigChange(
                            visualConfig.copy(playerSource = if (idx == 1) "local" else "system")
                        )
                    }
                )

                if (visualConfig.playerSource != "local") {
                    Text(
                        text = strings.playerSystemHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.accent.copy(alpha = 0.18f))
                            .border(1.dp, palette.accentGlow.copy(alpha = 0.42f), RoundedCornerShape(14.dp))
                            .clickable {
                                AuroraMediaController.pickLocalMediaFile { path, name ->
                                    val updated = visualConfig.copy(
                                        playerEnabled = true,
                                        playerSource = "local",
                                        playerLocalPath = path,
                                        playerLocalName = name
                                    )
                                    AuroraVisualConfig.save(context, updated, sync = true)
                                    onVisualConfigChange(updated)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.playerPickFile,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentGlow
                        )
                    }
                    Text(
                        text = visualConfig.playerLocalName.ifBlank { strings.playerNoFileSelected },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = palette.textSecondary
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = strings.playerLoopTitle,
                        subtitle = strings.playerLoopSub,
                        checked = visualConfig.playerLoopLocal,
                        onCheckedChange = {
                            onVisualConfigChange(visualConfig.copy(playerLoopLocal = it))
                        }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${strings.playerVolumeTitle}: ${(visualConfig.playerVolume * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                            modifier = Modifier.width(120.dp)
                        )
                        Slider(
                            value = visualConfig.playerVolume,
                            onValueChange = {
                                onVisualConfigChange(visualConfig.copy(playerVolume = it))
                            },
                            onValueChangeFinished = {
                                AuroraVisualConfig.save(context, latestPlayerVisualConfig, sync = true)
                            },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = palette.accent,
                                inactiveTrackColor = palette.glassBorder.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        SettingsLabel(strings.playerVisualSection)
        LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SettingsSwitchRow(
                    title = strings.playerAutoHideTitle,
                    subtitle = strings.playerAutoHideSub,
                    checked = visualConfig.playerAutoHide,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerAutoHide = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.playerCompactTitle,
                    subtitle = strings.playerCompactSub,
                    checked = visualConfig.playerCompact,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerCompact = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.playerShowCoverTitle,
                    subtitle = strings.playerShowCoverSub,
                    checked = visualConfig.playerShowCover,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerShowCover = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.playerShowProgressTitle,
                    subtitle = strings.playerShowProgressSub,
                    checked = visualConfig.playerShowProgress,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerShowProgress = it))
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = strings.playerGlowTitle,
                    subtitle = strings.playerGlowSub,
                    checked = visualConfig.playerShowGlow,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(playerShowGlow = it))
                    }
                )
            }
        }

        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun SplitTunnelPage(
    config: SplitConfig,
    onConfigChange: (SplitConfig) -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current

    var query by remember { mutableStateOf("") }
    var catalog by remember { mutableStateOf(SettingsCatalogState()) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            cachedInstalledApps ?: DesktopPlatform.loadInstalledWindowsApps().map { entry ->
                InstalledApp(
                    packageName = entry.exeName,
                    label = entry.label,
                    icon = if (DesktopPlatform.isLinux) loadLinuxAppIcon(entry.iconName) else extractExeIcon(entry.exePath)
                )
            }.also { if (it.isNotEmpty()) cachedInstalledApps = it }
        }
        val known = loaded.mapTo(HashSet()) { it.packageName }
        val extras = config.packages
            .filter { it.isNotBlank() && it !in known }
            .map { InstalledApp(packageName = it, label = it.removeSuffix(".exe"), icon = null) }
        val combined = (loaded + extras).sortedWith(
            compareByDescending<InstalledApp> { it.packageName in config.packages }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
        )
        catalog = SettingsCatalogState(apps = combined, loading = false)
    }

    val filtered = remember(catalog.apps, query) {
        val q = query.trim()
        if (q.isEmpty()) catalog.apps
        else catalog.apps.filter {
            it.label.contains(q, ignoreCase = true) ||
                it.packageName.contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
            .navigationBarsPadding()
    ) {
        PageHeader(
            title = strings.splitTunnelTitle,
            onBack = onBack,
            onDone = onDone
        )

        Text(
            text = strings.splitTunnelSheetSub,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )

        AuroraSegmented(
            items = listOf(strings.modeAll, strings.modeSelected),
            selectedIndex = if (config.mode == SplitMode.INCLUDE) 1 else 0,
            onSelect = { index ->
                onConfigChange(
                    config.copy(
                        mode = if (index == 1) SplitMode.INCLUDE else SplitMode.EXCLUDE
                    )
                )
            }
        )

        Text(
            text = if (config.mode == SplitMode.INCLUDE) strings.modeSelectedHint else strings.modeAllHint,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(strings.searchApps) },
            leadingIcon = {
                AuroraIcon(
                    glyph = AuroraGlyph.Search,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            },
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.selectedApps(config.packages.size),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.accentGlow
            )
            Text(
                text = if (config.mode == SplitMode.INCLUDE) strings.viaVpn else strings.direct,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary
            )
        }

        if (catalog.loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 42.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = palette.accent
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = strings.loadingApps,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        } else if (filtered.isEmpty()) {
            EmptyCatalog(text = strings.noAppsFound)
        } else {
            val splitListNestedScroll = remember {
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .nestedScroll(splitListNestedScroll),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = filtered,
                    key = { it.packageName },
                    contentType = { "app_row" }
                ) { app ->
                    AppRow(
                        app = app,
                        selected = app.packageName in config.packages,
                        onToggle = {
                            val updated = if (app.packageName in config.packages) {
                                config.packages - app.packageName
                            } else {
                                config.packages + app.packageName
                            }
                            val nextMode = if (config.mode == SplitMode.OFF && updated.isNotEmpty()) {
                                SplitMode.EXCLUDE
                            } else {
                                config.mode
                            }
                            onConfigChange(config.copy(mode = nextMode, packages = updated))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BetaBadge(modifier: Modifier = Modifier) {
    val palette = LocalAuroraPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(palette.accentGlow.copy(alpha = 0.16f))
            .border(0.8.dp, palette.accentGlow.copy(alpha = 0.42f), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "beta",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.accentGlow,
            letterSpacing = 0.4.sp
        )
    }
}

@Composable
private fun PageHeader(
    title: String,
    onBack: () -> Unit,
    onDone: () -> Unit,
    badge: (@Composable () -> Unit)? = null
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Text("‹", fontSize = 26.sp, color = palette.accentGlow)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = palette.textPrimary
            )
            if (badge != null) {
                badge()
            }
        }
        DoneCheckButton(onClick = onDone)
    }
}

@Composable
internal fun DoneCheckButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(18.dp)) {
            val w = size.width
            val h = size.height
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.16f, h * 0.52f)
                lineTo(w * 0.42f, h * 0.78f)
                lineTo(w * 0.86f, h * 0.24f)
            }
            drawPath(
                path = path,
                color = palette.accent,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 2.2.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
private fun SettingsLabel(text: String) {
    val palette = LocalAuroraPalette.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = palette.textSecondary,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp)
    )
}

@Composable
private fun SettingsDivider() {
    val palette = LocalAuroraPalette.current
    HorizontalDivider(color = palette.glassBorder.copy(alpha = 0.16f))
}

@Composable
private fun AuroraSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAuroraPalette.current
    val config = LocalAuroraConfig.current
    val haptics = LocalHapticFeedback.current

    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
        label = "switchThumb"
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) palette.accentGlow.copy(alpha = 0.55f) else palette.glassBorder.copy(alpha = 0.38f),
        animationSpec = AuroraMotion.smoothTween(240),
        label = "switchBorder"
    )
    val trackStart by animateColorAsState(
        targetValue = if (checked) palette.accent else palette.backgroundTop.copy(alpha = 0.55f),
        animationSpec = AuroraMotion.smoothTween(240),
        label = "switchStart"
    )
    val trackEnd by animateColorAsState(
        targetValue = if (checked) palette.accentDeep else palette.surface.copy(alpha = 0.65f),
        animationSpec = AuroraMotion.smoothTween(240),
        label = "switchEnd"
    )

    Box(
        modifier = modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(trackStart, trackEnd)))
            .border(1.dp, trackBorder, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (config.hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .size(24.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
        AuroraSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun AppsGridMiniIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(13.dp)) {
        val gap = size.width * 0.18f
        val cell = (size.width - gap) / 2f
        val r = CornerRadius(cell * 0.32f, cell * 0.32f)
        for (row in 0..1) {
            for (col in 0..1) {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(col * (cell + gap), row * (cell + gap)),
                    size = Size(cell, cell),
                    cornerRadius = r
                )
            }
        }
    }
}

@Composable
private fun NetworkEntryRow(
    title: String,
    subtitle: String,
    selectedCount: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onOpen: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.accent.copy(alpha = 0.16f))
                        .clickable(onClick = onOpen)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    AppsGridMiniIcon(tint = palette.accentGlow)
                    Text(
                        text = selectedCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentGlow,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
        AuroraSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
        AuroraIcon(
            glyph = AuroraGlyph.ChevronRight,
            tint = palette.textSecondary,
            modifier = Modifier
                .size(18.dp)
                .clickable(onClick = onOpen)
        )
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    selected: Boolean,
    onToggle: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) palette.accent.copy(alpha = 0.10f) else palette.glassSurface.copy(alpha = 0.4f))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (app.icon != null) {
            Image(
                bitmap = app.icon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = app.label.take(1).uppercase(),
                    fontWeight = FontWeight.Bold,
                    color = palette.accentGlow
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        AuroraSwitch(
            checked = selected,
            onCheckedChange = { onToggle() }
        )
    }
}

@Composable
private fun EmptyCatalog(text: String) {
    val palette = LocalAuroraPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 36.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary
        )
    }
}

@Composable
private fun DiagnosticsPage(
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isRunning by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<NetworkDiagnosticsReport?>(null) }

    fun runCheck() {
        isRunning = true
        scope.launch {
            val res = runCatching { NetworkDiagnostics.run(context, strings.isRu) }.getOrNull()
            report = res
            isRunning = false
        }
    }

    LaunchedEffect(Unit) {
        runCheck()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHeader(
            title = strings.diagTitle,
            onBack = onBack,
            onDone = onDone
        )

        if (isRunning && report == null) {
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = palette.accentGlow
                    )
                    Text(
                        text = strings.diagRunning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary
                    )
                }
            }
        }

        val r = report
        if (r != null) {
            val modeText = if (r.connectionMode == ConnectionMode.TUN) {
                strings.connectionModeTun
            } else {
                strings.connectionModeProxy
            }
            val okColor = Color(0xFF22E58A)
            val warnColor = Color(0xFFF5B749)
            val errColor = Color(0xFFFF6B7A)

            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (r.isConnected) okColor else palette.textSecondary)
                            )
                            Text(
                                text = if (r.isConnected) {
                                    r.serverName ?: strings.vpnConnected
                                } else {
                                    strings.statusOffline
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.accent.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = modeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.accentGlow
                            )
                        }
                    }

                    SettingsDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = strings.diagActiveIp,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary
                            )
                            if (r.ipChanged != null) {
                                val badgeColor = if (r.ipChanged) okColor else warnColor
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(badgeColor.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (r.ipChanged) strings.diagIpMasked else strings.diagIpSame,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = badgeColor
                                    )
                                }
                            }
                        }
                        Text(
                            text = r.tunnelIp?.ip ?: strings.diagUnavailable,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        val locParts = listOfNotNull(r.tunnelIp?.country, r.tunnelIp?.city, r.tunnelIp?.isp)
                        if (locParts.isNotEmpty()) {
                            Text(
                                text = locParts.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                    }

                    if (r.directIp != null) {
                        SettingsDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = strings.diagDirectIp,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            Text(
                                text = r.directIp.ip,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                        }
                    }

                    SettingsDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.diagDnsTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (r.dnsCheckOk) okColor else errColor)
                            )
                            Text(
                                text = r.dnsResolvedSummary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                        }
                    }
                }
            }

            SettingsLabel(strings.diagProbesTitle)
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    r.probes.forEachIndexed { idx, probe ->
                        if (idx > 0) SettingsDivider()
                        val latencyColor = when {
                            !probe.ok -> errColor
                            (probe.latencyMs ?: 999) < 160 -> okColor
                            (probe.latencyMs ?: 999) < 350 -> warnColor
                            else -> errColor
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (probe.ok) latencyColor else errColor)
                                )
                                Text(
                                    text = probe.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary
                                )
                            }
                            Text(
                                text = if (probe.ok && probe.latencyMs != null) {
                                    strings.ms(probe.latencyMs)
                                } else {
                                    probe.detail
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = latencyColor
                            )
                        }
                    }
                }
            }

            SettingsLabel(strings.diagEnvTitle)
            LiquidGlassCard(shape = RoundedCornerShape(18.dp)) {
                Text(
                    text = "${r.platformSummary} · ${r.timestamp}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassCard(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !isRunning) { runCheck() }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isRunning) strings.diagRunning else strings.diagRun,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentGlow
                        )
                    }
                }
                LiquidGlassCard(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            DesktopPlatform.copyToClipboard(r.formatText(strings.isRu))
                            DesktopPlatform.showToast(strings.diagCopied)
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.diagCopyReport,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}
