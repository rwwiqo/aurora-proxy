package com.aurora.proxy.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.aurora.proxy.data.NetworkRouting
import com.aurora.proxy.data.ProtectionConfig
import com.aurora.proxy.data.SplitConfig
import com.aurora.proxy.data.SplitMode
import com.aurora.proxy.ui.components.AuroraGlyph
import com.aurora.proxy.ui.components.AuroraIcon
import com.aurora.proxy.ui.components.AuroraSegmented
import com.aurora.proxy.ui.components.LiquidGlassCard
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.theme.AuroraMotion
import com.aurora.proxy.ui.theme.AuroraPalettes
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import com.aurora.proxy.ui.theme.LocalAuroraConfig
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import com.aurora.proxy.ui.theme.NetworkToggleFlags
import com.aurora.proxy.update.AppUpdateManager
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?
)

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
    onDismiss: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val context = LocalContext.current
    val localView = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var page by remember { mutableIntStateOf(0) }
    var splitConfig by remember { mutableStateOf(NetworkRouting.loadSplit(context)) }
    var protectionConfig by remember { mutableStateOf(NetworkRouting.loadProtection(context)) }

    val refreshRate = remember(localView) {
        val display = localView.display
        val maxSupported = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
        val rate = when {
            maxSupported > 1f -> maxSupported
            display != null && display.refreshRate > 1f -> display.refreshRate
            else -> 60f
        }
        rate.roundToInt()
    }

    fun updateSplit(updated: SplitConfig) {
        splitConfig = updated
        NetworkRouting.saveSplit(context, updated)
        onNetworkFlagsChange(networkFlags.copy(splitTunneling = updated.mode != SplitMode.OFF))
    }

    fun updateProtection(updated: ProtectionConfig) {
        protectionConfig = updated
        NetworkRouting.saveProtection(context, updated)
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

                    else -> SettingsMainPage(
                        visualConfig = visualConfig,
                        recentLogs = recentLogs,
                        refreshRate = refreshRate,
                        splitConfig = splitConfig,
                        protectionConfig = protectionConfig,
                        onVisualConfigChange = onVisualConfigChange,
                        onSplitChange = ::updateSplit,
                        onProtectionChange = ::updateProtection,
                        onOpenSplit = { page = 1 },
                        onOpenAbout = { page = 2 },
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
    splitConfig: SplitConfig,
    protectionConfig: ProtectionConfig,
    onVisualConfigChange: (AuroraVisualConfig) -> Unit,
    onSplitChange: (SplitConfig) -> Unit,
    onProtectionChange: (ProtectionConfig) -> Unit,
    onOpenSplit: () -> Unit,
    onOpenAbout: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    val context = LocalContext.current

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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SurfMascotFace(size = 34.dp)
                Text(
                    text = strings.settingsTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
            }
            TextButton(onClick = onDismiss) {
                Text(strings.done, color = palette.accent)
            }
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                SettingsSwitchRow(
                    title = strings.hapticsTitle,
                    subtitle = strings.hapticsSub,
                    checked = visualConfig.hapticsEnabled,
                    onCheckedChange = {
                        onVisualConfigChange(visualConfig.copy(hapticsEnabled = it))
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
                            AuroraVisualConfig.save(context, visualConfig, sync = true)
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
                            "ice_dust" to strings.particleFrost
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                    AuroraVisualConfig.save(context, visualConfig, sync = true)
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
            }
        }

        SettingsLabel(strings.sectionProtection)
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
                SystemActionRow(
                    title = strings.notifSettingsTitle,
                    subtitle = strings.notifSettingsSub,
                    action = strings.open,
                    onClick = { openNotificationSettings(context) }
                )
                SettingsDivider()
                SystemActionRow(
                    title = strings.backgroundTitle,
                    subtitle = strings.backgroundSub,
                    action = strings.open,
                    onClick = { openAppDetails(context) }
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
        catalog = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(launcherIntent, 0)
                .asSequence()
                .mapNotNull { it.activityInfo?.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != context.packageName }
                .map { info ->
                    val label = runCatching {
                        pm.getApplicationLabel(info).toString()
                    }.getOrDefault(info.packageName)
                    val icon = runCatching {
                        pm.getApplicationIcon(info).toBitmap(112, 112).asImageBitmap()
                    }.getOrNull()
                    InstalledApp(info.packageName, label, icon)
                }
                .sortedBy { it.label.lowercase() }
                .toList()
            SettingsCatalogState(apps = apps, loading = false)
        }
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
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
private fun PageHeader(
    title: String,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                color = palette.textPrimary
            )
        }
        TextButton(onClick = onDone) {
            Text(strings.done, color = palette.accent)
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
private fun SystemActionRow(
    title: String,
    subtitle: String,
    action: String,
    onClick: () -> Unit
) {
    val palette = LocalAuroraPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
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
        Text(
            text = "$action ›",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.accentGlow
        )
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { openAppDetails(context) }
}

private fun openAppDetails(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        "package:${context.packageName}".toUri()
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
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
