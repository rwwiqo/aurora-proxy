package com.aurora.proxy.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.aurora.proxy.platform.DesktopPlatform
import com.aurora.proxy.platform.LocalContext
import java.util.concurrent.TimeUnit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.ui.components.AuroraAmbientBackground
import com.aurora.proxy.ui.components.LiquidGlassCard
import com.aurora.proxy.ui.components.SurfMascotFace
import com.aurora.proxy.ui.theme.LocalAuroraPalette
import com.aurora.proxy.ui.theme.LocalStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SubscriptionScreen(
    onBack: () -> Unit,
    onSaved: (connectNow: Boolean) -> Unit,
    onChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalAuroraPalette.current
    val strings = LocalStrings.current

    var inputText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var refreshingUrl by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }
    var savedSubs by remember { mutableStateOf(SubscriptionRepository.getSubscriptionEntries(context)) }

    fun submit(rawOverride: String? = null) {
        val trimmed = (rawOverride ?: inputText).trim()
        if (trimmed.isEmpty()) {
            errorMessage = strings.needInput
            successMessage = null
            return
        }

        isLoading = true
        errorMessage = null
        successMessage = null

        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    SubscriptionRepository.importInput(context, trimmed)
                }
            } finally {
                isLoading = false
            }

            result.onSuccess { summary ->
                savedSubs = withContext(Dispatchers.IO) {
                    SubscriptionRepository.getSubscriptionEntries(context)
                }
                inputText = ""
                successMessage = buildString {
                    append(strings.importedProfiles(summary.addedCount))
                    if (summary.skippedErrors > 0) {
                        append(" · ")
                        append(strings.skippedProfiles(summary.skippedErrors))
                    }
                }
                onSaved(false)
            }.onFailure { err ->
                errorMessage = (err.message ?: strings.connectFailed).take(350)
            }
        }
    }

    fun importFromClipboard() {
        if (isLoading) return
        scope.launch {
            val clipText = withContext(Dispatchers.IO) {
                readClipboardTextSafe()
            }
            if (clipText.isEmpty()) {
                errorMessage = strings.clipboardEmpty
                successMessage = null
                return@launch
            }
            inputText = clipText
            submit(rawOverride = clipText)
        }
    }

    fun refreshOne(url: String) {
        if (isLoading || refreshingUrl != null) return
        refreshingUrl = url
        errorMessage = null
        successMessage = null
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    SubscriptionRepository.refreshSingleSubscription(context, url)
                }
            } finally {
                refreshingUrl = null
            }
            result.onSuccess { summary ->
                savedSubs = withContext(Dispatchers.IO) {
                    SubscriptionRepository.getSubscriptionEntries(context)
                }
                onChanged()
                successMessage = strings.subscriptionUpdated(summary.totalParsed)
            }.onFailure { err ->
                errorMessage = (err.message ?: strings.refreshError).take(350)
            }
        }
    }

    AuroraAmbientBackground(isConnected = false) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack, enabled = !isLoading) {
                    Text("← ${strings.back}", color = palette.accentGlow)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SurfMascotFace(size = 34.dp)
                    Text(
                        text = strings.addSubTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
            }

            Text(
                text = strings.addSubSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )

            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = {
                            inputText = it
                            if (errorMessage != null) errorMessage = null
                        },
                        label = { Text(strings.pasteHint) },
                        placeholder = { Text(strings.keyPlaceholder) },
                        isError = errorMessage != null,
                        enabled = !isLoading,
                        minLines = 4,
                        maxLines = 8,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.accent,
                            unfocusedBorderColor = palette.glassBorder,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = strings.supportedFormats,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
            }

            AnimatedVisibility(
                visible = errorMessage != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = successMessage != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = successMessage.orEmpty(),
                        color = palette.accentGlow,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { importFromClipboard() },
                    enabled = !isLoading,
                    border = BorderStroke(1.dp, palette.glassBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = palette.textPrimary
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(strings.pasteFromClipboard)
                }

                Button(
                    onClick = { submit() },
                    enabled = !isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.backgroundTop
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.backgroundTop
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (isLoading) strings.loading else strings.save)
                }
            }

            if (savedSubs.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.savedSubs(savedSubs.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    SubscriptionRepository.clearSavedSubscriptionUrls(context)
                                }
                                savedSubs = emptyList()
                                onChanged()
                            }
                        },
                        enabled = !isLoading && refreshingUrl == null
                    ) {
                        Text(strings.forget, color = MaterialTheme.colorScheme.error)
                    }
                }

                savedSubs.forEach { entry ->
                    val isThisRefreshing = refreshingUrl == entry.url
                    val info = entry.userInfo
                    val subMeta = buildString {
                        if (entry.sources.isNotEmpty()) {
                            append(strings.profileCount(entry.sources.size))
                        }
                        if (info != null) {
                            val used = (info.uploadBytes ?: 0L) + (info.downloadBytes ?: 0L)
                            val total = info.totalBytes ?: 0L
                            if (total > 0L) {
                                if (isNotEmpty()) append(" · ")
                                val usedGb = used / (1024.0 * 1024.0 * 1024.0)
                                val totalGb = total / (1024.0 * 1024.0 * 1024.0)
                                append(String.format(java.util.Locale.US, "%.1f / %.1f %s", usedGb, totalGb, strings.gb))
                            }
                        }
                    }

                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (subMeta.isNotEmpty()) {
                                    Text(
                                        text = subMeta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accentGlow,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = entry.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { refreshOne(entry.url) },
                                    enabled = !isLoading && refreshingUrl == null
                                ) {
                                    if (isThisRefreshing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = palette.accentGlow
                                        )
                                    } else {
                                        Text("↻", color = palette.accentGlow)
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            refreshingUrl = entry.url
                                            try {
                                                savedSubs = withContext(Dispatchers.IO) {
                                                    SubscriptionRepository.removeSubscription(context, entry.url)
                                                    SubscriptionRepository.getSubscriptionEntries(context)
                                                }
                                                onChanged()
                                            } finally {
                                                refreshingUrl = null
                                            }
                                        }
                                    },
                                    enabled = !isLoading && refreshingUrl == null
                                ) {
                                    Text("✕", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun readClipboardTextSafe(): String {
    val awtText = DesktopPlatform.readFromClipboard()?.trim().orEmpty()
    if (awtText.isNotEmpty()) return awtText
    if (!DesktopPlatform.isLinux) return ""

    val commands = buildList {
        if (!System.getenv("WAYLAND_DISPLAY").isNullOrBlank()) {
            add(listOf("wl-paste", "--no-newline"))
        }
        add(listOf("xclip", "-o", "-selection", "clipboard"))
        add(listOf("xsel", "-ob"))
    }
    for (cmd in commands) {
        val output = runCatching {
            val proc = ProcessBuilder(cmd).redirectErrorStream(false).start()
            val text = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            val finished = proc.waitFor(1500, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                ""
            } else if (proc.exitValue() == 0) {
                text
            } else {
                ""
            }
        }.getOrDefault("")
        if (output.isNotEmpty()) return output
    }
    return ""
}
