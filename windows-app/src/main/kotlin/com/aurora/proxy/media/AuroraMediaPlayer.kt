package com.aurora.proxy.media

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import org.json.JSONObject
import java.awt.FileDialog
import java.awt.Frame
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Base64
import javax.imageio.ImageIO

@Immutable
data class MediaPlayerState(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val sourceLabel: String = "",
    val coverBitmap: ImageBitmap? = null,
    val hasSession: Boolean = false,
    val needsPermission: Boolean = false,
    val volume: Float = 0.85f,
    val sleepTimerRemainingSec: Int = 0
)

object AuroraMediaController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MediaPlayerState())
    val state: StateFlow<MediaPlayerState> = _state.asStateFlow()

    private val lock = Any()
    private var workerProcess: Process? = null
    private var workerWriter: BufferedWriter? = null
    private var linuxPollJob: Job? = null
    private var linuxVolumeJob: Job? = null
    @Volatile private var pendingLinuxVolume: Float = -1f
    @Volatile private var activeLinuxPlayer: String? = null
    @Volatile private var playerctlAvailable: Boolean? = null
    @Volatile private var linuxVolumeBackend: Int = 0 // 0 = unknown, 1 = wpctl, 2 = pactl, -1 = none
    private val inFlightArtKeys = HashSet<String>()
    private val failedArtUrls = HashMap<String, Long>()
    private var sleepTimerJob: Job? = null
    private var lastConfig: AuroraVisualConfig? = null
    private var localVolume: Float = 0.85f
    private var lastReportedVolume: Float = 0.85f

    private val coverCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > 16
        }
    }

    @Volatile private var pendingSeekPositionMs: Long = -1L
    @Volatile private var pendingSeekDeadlineMs: Long = 0L
    @Volatile private var sleepTimerDeadlineMs: Long = 0L
    @Volatile private var lastVolumeSetAtMs: Long = 0L
    @Volatile private var lastTrackKey: String = ""

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching { shutdown() }
        })
    }

    fun syncConfig(
        @Suppress("UNUSED_PARAMETER") context: DesktopContext,
        config: AuroraVisualConfig
    ) {
        scope.launch {
            synchronized(lock) {
                val prev = lastConfig
                lastConfig = config
                if (prev == null || prev.playerVolume != config.playerVolume || prev.playerSource != config.playerSource) {
                    localVolume = config.playerVolume.coerceIn(0f, 1f)
                }

                if (!config.playerEnabled) {
                    cancelSleepTimerLocked()
                    shutdownLocked()
                    _state.value = MediaPlayerState()
                    return@launch
                }

                if (DesktopPlatform.isLinux) {
                    ensureLinuxPollingLocked()
                    return@launch
                }

                ensureWorkerRunningLocked()

                val modeChanged = prev == null || prev.playerSource != config.playerSource
                val filterChanged = prev == null || prev.playerAppFilter != config.playerAppFilter
                val fileChanged = prev == null || prev.playerLocalPath != config.playerLocalPath
                val volChanged = prev == null || kotlin.math.abs(prev.playerVolume - config.playerVolume) > 0.01f
                val loopChanged = prev == null || prev.playerLoopLocal != config.playerLoopLocal

                if (modeChanged) {
                    sendCommandLocked("MODE ${config.playerSource}")
                }
                if (filterChanged) {
                    sendCommandLocked("FILTER ${config.playerAppFilter}")
                }
                if (volChanged) {
                    sendCommandLocked("VOLUME ${"%.2f".format(java.util.Locale.US, localVolume)}")
                    if (config.playerSource == "local") {
                        lastReportedVolume = localVolume
                        _state.update { it.copy(volume = localVolume) }
                    }
                }
                if (loopChanged) {
                    sendCommandLocked("LOOP ${if (config.playerLoopLocal) 1 else 0}")
                }
                if (config.playerSource == "local" && (fileChanged || modeChanged)) {
                    if (config.playerLocalPath.isNotBlank() && File(config.playerLocalPath).exists()) {
                        val b64 = Base64.getEncoder().encodeToString(config.playerLocalPath.toByteArray(Charsets.UTF_8))
                        sendCommandLocked("LOAD_B64 $b64")
                    } else {
                        sendCommandLocked("LOCAL_STOP")
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        _state.update { if (it.hasSession) it.copy(isPlaying = !it.isPlaying) else it }
        scope.launch {
            if (DesktopPlatform.isLinux) {
                pendingSeekPositionMs = -1L
                runPlayerctl("play-pause")
                delay(150L)
                pollLinuxMpris(readVolume = false)
                return@launch
            }
            synchronized(lock) {
                pendingSeekPositionMs = -1L
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") sendCommandLocked("LOCAL_TOGGLE")
                else sendCommandLocked("SYS_PLAYPAUSE")
            }
        }
    }

    private fun pausePlaybackLocked() {
        if (DesktopPlatform.isLinux) {
            scope.launch { runPlayerctl("pause") }
            return
        }
        val src = lastConfig?.playerSource ?: "system"
        if (src == "local") sendCommandLocked("LOCAL_PAUSE")
        else sendCommandLocked("SYS_PAUSE")
    }

    fun skipNext() {
        scope.launch {
            if (DesktopPlatform.isLinux) {
                pendingSeekPositionMs = -1L
                runPlayerctl("next")
                delay(150L)
                pollLinuxMpris(readVolume = false)
                return@launch
            }
            synchronized(lock) {
                pendingSeekPositionMs = -1L
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") sendCommandLocked("LOCAL_SEEK 0.0")
                else sendCommandLocked("SYS_NEXT")
            }
        }
    }

    fun skipPrevious() {
        scope.launch {
            if (DesktopPlatform.isLinux) {
                pendingSeekPositionMs = -1L
                runPlayerctl("previous")
                delay(150L)
                pollLinuxMpris(readVolume = false)
                return@launch
            }
            synchronized(lock) {
                pendingSeekPositionMs = -1L
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") sendCommandLocked("LOCAL_SEEK 0.0")
                else sendCommandLocked("SYS_PREV")
            }
        }
    }

    fun seekTo(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val dur = _state.value.durationMs
        val targetMs = if (dur > 0L) (dur * clamped).toLong().coerceIn(0L, dur) else -1L
        if (targetMs >= 0L) {
            pendingSeekPositionMs = targetMs
            pendingSeekDeadlineMs = System.currentTimeMillis() + 1800L
            _state.update { it.copy(positionMs = targetMs) }
        }
        scope.launch {
            if (DesktopPlatform.isLinux) {
                if (targetMs >= 0L) {
                    val secs = "%.3f".format(java.util.Locale.US, targetMs / 1000.0)
                    runPlayerctl("position", secs)
                }
                return@launch
            }
            synchronized(lock) {
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") {
                    sendCommandLocked("LOCAL_SEEK ${"%.4f".format(java.util.Locale.US, clamped)}")
                } else {
                    sendCommandLocked("SYS_SEEK ${"%.4f".format(java.util.Locale.US, clamped)}")
                }
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val st = _state.value
        if (st.durationMs <= 0L) return
        val targetMs = (st.positionMs + deltaMs).coerceIn(0L, st.durationMs)
        seekToMs(targetMs)
    }

    fun seekToMs(positionMs: Long) {
        val rawTarget = positionMs.coerceAtLeast(0L)
        val dur = _state.value.durationMs
        val targetMs = if (dur > 0L) rawTarget.coerceIn(0L, dur) else rawTarget
        pendingSeekPositionMs = targetMs
        pendingSeekDeadlineMs = System.currentTimeMillis() + 1800L
        _state.update { it.copy(positionMs = targetMs) }
        scope.launch {
            if (DesktopPlatform.isLinux) {
                val secs = "%.3f".format(java.util.Locale.US, targetMs / 1000.0)
                runPlayerctl("position", secs)
                return@launch
            }
            synchronized(lock) {
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") {
                    sendCommandLocked("LOCAL_SEEK_MS $targetMs")
                } else {
                    sendCommandLocked("SYS_SEEK_MS $targetMs")
                }
            }
        }
    }

    fun setVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        lastReportedVolume = clamped
        lastVolumeSetAtMs = System.currentTimeMillis()
        _state.update { it.copy(volume = clamped) }
        scope.launch {
            if (DesktopPlatform.isLinux) {
                scheduleLinuxVolumeApply(clamped)
                return@launch
            }
            synchronized(lock) {
                val src = lastConfig?.playerSource ?: "system"
                if (src == "local") {
                    localVolume = clamped
                    sendCommandLocked("VOLUME ${"%.2f".format(java.util.Locale.US, clamped)}")
                } else {
                    sendCommandLocked("SYS_VOLUME ${"%.2f".format(java.util.Locale.US, clamped)}")
                }
            }
        }
    }

    fun cycleSleepTimer() {
        scope.launch {
            synchronized(lock) {
                val curSec = currentSleepRemainingSec()
                val nextMin = when {
                    curSec <= 0 -> 15
                    curSec <= 15 * 60 -> 30
                    curSec <= 30 * 60 -> 60
                    else -> 0
                }
                if (nextMin == 0) {
                    cancelSleepTimerLocked()
                } else {
                    sleepTimerDeadlineMs = System.currentTimeMillis() + nextMin * 60_000L
                    _state.update { it.copy(sleepTimerRemainingSec = nextMin * 60) }
                    ensureSleepTimerJobLocked()
                }
            }
        }
    }

    private fun currentSleepRemainingSec(): Int {
        val deadline = sleepTimerDeadlineMs
        if (deadline <= 0L) return 0
        val remMs = deadline - System.currentTimeMillis()
        return if (remMs > 0L) ((remMs + 999L) / 1000L).toInt() else 0
    }

    private fun cancelSleepTimerLocked() {
        sleepTimerDeadlineMs = 0L
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update { it.copy(sleepTimerRemainingSec = 0) }
    }

    private fun ensureSleepTimerJobLocked() {
        sleepTimerJob?.cancel()
        sleepTimerJob = scope.launch {
            while (isActive) {
                val rem = currentSleepRemainingSec()
                if (rem <= 0) {
                    synchronized(lock) {
                        if (sleepTimerDeadlineMs > 0L) {
                            sleepTimerDeadlineMs = 0L
                            pausePlaybackLocked()
                            _state.update { it.copy(sleepTimerRemainingSec = 0) }
                        }
                    }
                    break
                } else {
                    _state.update { it.copy(sleepTimerRemainingSec = rem) }
                }
                delay(1000L)
            }
        }
    }

    fun openPermissionSettings(@Suppress("UNUSED_PARAMETER") context: DesktopContext) {
        // Windows SMTC does not require special user permissions.
    }

    fun pickLocalMediaFile(onPicked: (path: String, displayName: String) -> Unit) {
        Thread({
            runCatching {
                if (DesktopPlatform.isLinux) {
                    val nativeResult = runLinuxFilePicker()
                    if (nativeResult != null) {
                        if (nativeResult.isNotBlank()) {
                            val full = File(nativeResult)
                            if (full.exists()) {
                                val cleanName = full.nameWithoutExtension
                                javax.swing.SwingUtilities.invokeLater {
                                    onPicked(full.absolutePath, cleanName)
                                }
                            }
                        }
                        // User picked a file OR explicitly cancelled the native dialog; don't pop up a second AWT dialog.
                        return@runCatching
                    }
                }
                val dialog = FileDialog(null as Frame?, "Aurora Proxy — Select Audio / MP4", FileDialog.LOAD).apply {
                    setFilenameFilter { _, name ->
                        val lower = name.lowercase()
                        lower.endsWith(".mp3") || lower.endsWith(".mp4") || lower.endsWith(".m4a") ||
                            lower.endsWith(".wav") || lower.endsWith(".aac") || lower.endsWith(".wma")
                    }
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                dialog.dispose()
                if (!dir.isNullOrBlank() && !file.isNullOrBlank()) {
                    val full = File(dir, file)
                    if (full.exists()) {
                        val cleanName = full.nameWithoutExtension
                        javax.swing.SwingUtilities.invokeLater {
                            onPicked(full.absolutePath, cleanName)
                        }
                    }
                }
            }
        }, "aurora-media-picker").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Runs native Linux file picker (`zenity` or `kdialog`) without a short timeout.
     * Returns:
     * - non-empty path if user selected a file
     * - empty string if the dialog ran and user cancelled
     * - null if neither zenity nor kdialog is installed
     */
    private fun runLinuxFilePicker(): String? {
        val candidates = listOf(
            listOf(
                "zenity", "--file-selection",
                "--title=Aurora Proxy — Select Audio / MP4",
                "--file-filter=Audio | *.mp3 *.mp4 *.m4a *.wav *.flac *.ogg *.opus *.aac"
            ),
            listOf(
                "kdialog", "--getopenfilename", System.getProperty("user.home", "."),
                "*.mp3 *.mp4 *.m4a *.wav *.flac *.ogg *.opus *.aac | Audio"
            )
        )
        for (cmd in candidates) {
            try {
                val proc = ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
                val code = proc.waitFor()
                return if (code == 0) out else ""
            } catch (_: java.io.IOException) {
                // Binary not found — try next picker
            }
        }
        return null
    }

    fun shutdown() {
        synchronized(lock) {
            cancelSleepTimerLocked()
            shutdownLocked()
        }
    }

    private fun shutdownLocked() {
        linuxPollJob?.cancel()
        linuxPollJob = null
        linuxVolumeJob?.cancel()
        linuxVolumeJob = null
        activeLinuxPlayer = null
        runCatching { sendCommandLocked("QUIT") }
        runCatching { workerWriter?.close() }
        workerWriter = null
        runCatching { workerProcess?.destroyForcibly() }
        workerProcess = null
    }

    private fun ensureLinuxPollingLocked() {
        if (linuxPollJob?.isActive == true) return
        linuxPollJob = scope.launch {
            var tick = 0
            while (isActive) {
                pollLinuxMpris(readVolume = (tick % 3 == 0))
                tick++
                val delayMs = when {
                    playerctlAvailable == false -> 5000L
                    _state.value.isPlaying -> 450L
                    else -> 1200L
                }
                delay(delayMs)
            }
        }
    }

    private fun scheduleLinuxVolumeApply(fraction: Float) {
        pendingLinuxVolume = fraction
        synchronized(lock) {
            if (linuxVolumeJob?.isActive == true) return
            linuxVolumeJob = scope.launch {
                while (isActive) {
                    val target = pendingLinuxVolume
                    if (target < 0f) break
                    pendingLinuxVolume = -1f
                    setLinuxSystemVolume(target)
                    delay(75L)
                }
            }
        }
    }

    private fun runCmdOutput(vararg cmd: String, timeoutMs: Long = 1800L): String? {
        return try {
            val proc = ProcessBuilder(*cmd)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val outFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { proc.inputStream.bufferedReader(Charsets.UTF_8).readText() }.getOrDefault("")
            }
            if (!proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                outFuture.cancel(true)
                return null
            }
            val out = runCatching { outFuture.get(300, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault("")
            if (proc.exitValue() == 0) out else null
        } catch (_: Exception) {
            null
        }
    }

    private fun runCmdOutputChecked(vararg cmd: String, timeoutMs: Long = 1800L): Pair<Boolean, String?> {
        return try {
            val proc = ProcessBuilder(*cmd)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val outFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { proc.inputStream.bufferedReader(Charsets.UTF_8).readText() }.getOrDefault("")
            }
            if (!proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                outFuture.cancel(true)
                return true to null
            }
            val out = runCatching { outFuture.get(300, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault("")
            true to (if (proc.exitValue() == 0) out else null)
        } catch (_: java.io.IOException) {
            false to null
        } catch (_: Exception) {
            true to null
        }
    }

    private fun runPlayerctl(vararg args: String) {
        val player = activeLinuxPlayer
        val cmd = if (!player.isNullOrBlank()) {
            arrayOf("playerctl", "-p", player, *args)
        } else {
            arrayOf("playerctl", *args)
        }
        runCmdOutput(*cmd)
    }

    private fun readLinuxSystemVolume(): Float {
        if (linuxVolumeBackend == 0 || linuxVolumeBackend == 1) {
            val (exists, wpRaw) = runCmdOutputChecked("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@")
            if (exists) {
                linuxVolumeBackend = 1
                val wp = wpRaw?.trim()
                if (!wp.isNullOrBlank()) {
                    if (wp.contains("MUTED", ignoreCase = true)) return 0f
                    val match = Regex("""Volume:\s*([0-9]+(?:\.[0-9]+)?)""").find(wp)
                    val v = match?.groupValues?.getOrNull(1)?.toFloatOrNull()
                    if (v != null) return v.coerceIn(0f, 1f)
                }
                return -1f
            }
        }
        if (linuxVolumeBackend == 0 || linuxVolumeBackend == 2) {
            val (exists, pa) = runCmdOutputChecked("pactl", "get-sink-volume", "@DEFAULT_SINK@")
            if (exists) {
                linuxVolumeBackend = 2
                if (!pa.isNullOrBlank()) {
                    val match = Regex("""(\d+)%""").find(pa)
                    val pct = match?.groupValues?.getOrNull(1)?.toIntOrNull()
                    if (pct != null) return (pct / 100f).coerceIn(0f, 1f)
                }
                return -1f
            }
            if (linuxVolumeBackend == 0) linuxVolumeBackend = -1
        }
        return -1f
    }

    private fun setLinuxSystemVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val wpVal = "%.2f".format(java.util.Locale.US, clamped)
        if (linuxVolumeBackend == 0 || linuxVolumeBackend == 1) {
            val (exists, out) = runCmdOutputChecked("wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", wpVal)
            if (exists) {
                linuxVolumeBackend = 1
                if (clamped > 0.01f) {
                    runCmdOutput("wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "0")
                }
                if (out != null) return
            }
        }
        if (linuxVolumeBackend == 0 || linuxVolumeBackend == 2) {
            val pct = (clamped * 100f).toInt().coerceIn(0, 100)
            val (exists, _) = runCmdOutputChecked("pactl", "set-sink-volume", "@DEFAULT_SINK@", "${pct}%")
            if (exists) {
                linuxVolumeBackend = 2
                if (clamped > 0.01f) {
                    runCmdOutput("pactl", "set-sink-mute", "@DEFAULT_SINK@", "0")
                }
            }
        }
    }

    private fun isLinuxMusicPlayer(playerName: String, title: String, artist: String): Boolean {
        val filter = lastConfig?.playerAppFilter?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        if (filter == "all") return true
        if (filter.isNotEmpty() && filter != "auto" && filter != "music") {
            val p = playerName.lowercase(java.util.Locale.ROOT)
            val friendly = friendlyLinuxPlayerName(playerName).lowercase(java.util.Locale.ROOT)
            return p.contains(filter) || friendly.contains(filter)
        }
        val p = playerName.lowercase(java.util.Locale.ROOT)
        if (p.contains("vlc") || p.contains("mpv") || p.contains("celluloid") || p.contains("totem") || p.contains("haruna")) {
            return false
        }
        val t = title.lowercase(java.util.Locale.ROOT)
        val a = artist.lowercase(java.util.Locale.ROOT)
        if (t.contains("tiktok") || a.contains("tiktok") || a == "youtube" || a == "twitch") return false
        if (t.contains(" - youtube") && !t.contains("youtube music")) return false
        return true
    }

    private fun friendlyLinuxPlayerName(raw: String): String {
        val low = raw.lowercase(java.util.Locale.ROOT)
        return when {
            low.contains("spotify") -> "Spotify"
            low.contains("yandex") -> "Yandex Music"
            low.contains("firefox") -> "Firefox"
            low.contains("chromium") || low.contains("chrome") -> "Chrome"
            low.contains("brave") -> "Brave"
            low.contains("opera") -> "Opera"
            low.contains("vivaldi") -> "Vivaldi"
            low.contains("telegram") -> "Telegram"
            low.contains("strawberry") -> "Strawberry"
            low.contains("rhythmbox") -> "Rhythmbox"
            low.contains("elisa") -> "Elisa"
            else -> raw.substringBefore('.').replaceFirstChar { it.uppercase() }.ifBlank { "Music" }
        }
    }

    private fun loadLinuxArt(artUrl: String): ImageBitmap? {
        if (artUrl.isBlank()) return null
        return runCatching {
            val bytes = when {
                artUrl.startsWith("file://", ignoreCase = true) -> {
                    val f = runCatching { File(java.net.URI(artUrl)) }.getOrElse {
                        val decoded = java.net.URLDecoder.decode(artUrl.removePrefix("file://"), "UTF-8")
                        File(decoded)
                    }
                    if (f.exists() && f.length() in 1..4_500_000) f.readBytes() else null
                }
                artUrl.startsWith("http://", ignoreCase = true) || artUrl.startsWith("https://", ignoreCase = true) -> {
                    val conn = (java.net.URL(artUrl).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "AuroraProxy/1.0")
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { it.readNBytes(4_500_000) }
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
                else -> {
                    val f = File(artUrl)
                    if (f.exists() && f.length() in 1..4_500_000) f.readBytes() else null
                }
            }
            if (bytes != null && bytes.isNotEmpty()) decodeCoverBytes(bytes) else null
        }.getOrNull()
    }

    private fun requestLinuxArtAsync(coverKey: String, artUrl: String) {
        if (artUrl.isBlank()) return
        val now = System.currentTimeMillis()
        val shouldStart = synchronized(lock) {
            if (coverCache.containsKey(coverKey)) return@synchronized false
            if (coverKey in inFlightArtKeys) return@synchronized false
            val failedAt = failedArtUrls[artUrl]
            if (failedAt != null && now - failedAt < 30_000L) return@synchronized false
            inFlightArtKeys.add(coverKey)
            true
        }
        if (!shouldStart) return
        scope.launch {
            val loaded = loadLinuxArt(artUrl)
            synchronized(lock) {
                inFlightArtKeys.remove(coverKey)
                if (loaded != null) {
                    coverCache[coverKey] = loaded
                    failedArtUrls.remove(artUrl)
                } else {
                    if (failedArtUrls.size > 64) failedArtUrls.clear()
                    failedArtUrls[artUrl] = System.currentTimeMillis()
                }
            }
            if (loaded != null && lastTrackKey == coverKey) {
                _state.update { it.copy(coverBitmap = loaded) }
            }
        }
    }

    private fun pollLinuxMpris(readVolume: Boolean) {
        val nowMs = System.currentTimeMillis()
        val sysVol = if (readVolume) readLinuxSystemVolume() else -1f
        val finalVol = if (nowMs - lastVolumeSetAtMs < 600L) {
            lastReportedVolume
        } else if (sysVol in 0f..1f) {
            lastReportedVolume = sysVol
            sysVol
        } else {
            lastReportedVolume
        }

        val (hasPlayerctl, listRaw) = runCmdOutputChecked("playerctl", "--list-all")
        playerctlAvailable = hasPlayerctl
        val players = listRaw
            ?.lines()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        if (players.isEmpty()) {
            activeLinuxPlayer = null
            _state.update {
                MediaPlayerState(
                    hasSession = false,
                    needsPermission = false,
                    volume = finalVol,
                    sleepTimerRemainingSec = currentSleepRemainingSec()
                )
            }
            return
        }

        data class LinuxSession(
            val player: String,
            val status: String,
            val title: String,
            val artist: String,
            val album: String,
            val durMs: Long,
            val posMs: Long,
            val artUrl: String
        )

        val fmt = "{{status}}\t{{xesam:title}}\t{{xesam:artist}}\t{{xesam:album}}\t{{mpris:length}}\t{{position}}\t{{mpris:artUrl}}"
        val candidates = players.mapNotNull { player ->
            val raw = runCmdOutput("playerctl", "-p", player, "metadata", "--format", fmt)
                ?.trimEnd('\r', '\n')
                ?: return@mapNotNull null
            val parts = raw.split('\t')
            val status = parts.getOrNull(0).orEmpty().trim()
            val title = parts.getOrNull(1).orEmpty().trim()
            val artist = parts.getOrNull(2).orEmpty().trim()
            val album = parts.getOrNull(3).orEmpty().trim()
            val durUs = parts.getOrNull(4)?.trim()?.toLongOrNull() ?: 0L
            val posUs = parts.getOrNull(5)?.trim()?.toLongOrNull() ?: 0L
            val artUrl = parts.getOrNull(6).orEmpty().trim()
            if (!isLinuxMusicPlayer(player, title, artist)) return@mapNotNull null
            LinuxSession(
                player = player,
                status = status,
                title = title,
                artist = artist,
                album = album,
                durMs = (durUs / 1000L).coerceAtLeast(0L),
                posMs = (posUs / 1000L).coerceAtLeast(0L),
                artUrl = artUrl
            )
        }

        val chosen = candidates.firstOrNull { it.status.equals("Playing", ignoreCase = true) && (it.title.isNotBlank() || it.artist.isNotBlank()) }
            ?: candidates.firstOrNull { it.status.equals("Playing", ignoreCase = true) }
            ?: candidates.firstOrNull { it.title.isNotBlank() || it.artist.isNotBlank() }
            ?: candidates.firstOrNull()

        if (chosen == null) {
            activeLinuxPlayer = null
            _state.update {
                MediaPlayerState(
                    hasSession = false,
                    needsPermission = false,
                    volume = finalVol,
                    sleepTimerRemainingSec = currentSleepRemainingSec()
                )
            }
            return
        }

        activeLinuxPlayer = chosen.player
        val srcName = friendlyLinuxPlayerName(chosen.player)
        val coverKey = "${chosen.title}|${chosen.artist}|$srcName"
        if (coverKey != lastTrackKey) {
            lastTrackKey = coverKey
            pendingSeekPositionMs = -1L
        }

        val cachedCover = synchronized(lock) { coverCache[coverKey] }
        val bmp = if (cachedCover != null) {
            cachedCover
        } else if (chosen.artUrl.isNotBlank()) {
            val isRemote = chosen.artUrl.startsWith("http://", ignoreCase = true) ||
                chosen.artUrl.startsWith("https://", ignoreCase = true)
            if (isRemote) {
                requestLinuxArtAsync(coverKey, chosen.artUrl)
                null
            } else {
                loadLinuxArt(chosen.artUrl)?.also { loaded ->
                    synchronized(lock) { coverCache[coverKey] = loaded }
                }
            }
        } else null

        val finalPosMs = if (pendingSeekPositionMs >= 0L && nowMs < pendingSeekDeadlineMs) {
            if (kotlin.math.abs(chosen.posMs - pendingSeekPositionMs) < 1800L) {
                pendingSeekPositionMs = -1L
                chosen.posMs
            } else {
                pendingSeekPositionMs
            }
        } else {
            pendingSeekPositionMs = -1L
            chosen.posMs
        }

        val hasSession = chosen.title.isNotBlank() || chosen.artist.isNotBlank()
        _state.update {
            MediaPlayerState(
                title = chosen.title,
                artist = chosen.artist,
                album = chosen.album,
                isPlaying = chosen.status.equals("Playing", ignoreCase = true),
                positionMs = if (chosen.durMs > 0L) finalPosMs.coerceIn(0L, chosen.durMs) else finalPosMs,
                durationMs = chosen.durMs,
                sourceLabel = srcName,
                coverBitmap = bmp,
                hasSession = hasSession,
                needsPermission = false,
                volume = finalVol,
                sleepTimerRemainingSec = currentSleepRemainingSec()
            )
        }
    }

    private fun sendCommandLocked(cmd: String) {
        val w = workerWriter ?: return
        runCatching {
            w.write(cmd)
            w.newLine()
            w.flush()
        }
    }

    private fun ensureWorkerRunningLocked() {
        val existing = workerProcess
        if (existing != null && existing.isAlive) return

        val scriptFile = File(DesktopPlatform.dataDir, "aurora-media-bridge.ps1")
        scriptFile.writeText(MEDIA_BRIDGE_PS1, Charsets.UTF_8)

        val pb = ProcessBuilder(
            "powershell.exe",
            "-STA",
            "-NoProfile",
            "-NonInteractive",
            "-WindowStyle", "Hidden",
            "-ExecutionPolicy", "Bypass",
            "-File", scriptFile.absolutePath
        ).redirectErrorStream(true)

        val proc = runCatching { pb.start() }.getOrNull() ?: return
        workerProcess = proc
        workerWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

        Thread({
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).useLines { lines ->
                    lines.forEach { line ->
                        if (line.startsWith("STATE ")) {
                            handleStateJson(line.removePrefix("STATE ").trim())
                        }
                    }
                }
            }
        }, "aurora-media-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun decodeCoverBytes(bytes: ByteArray): ImageBitmap? {
        // Skiko natively decodes WebP, PNG, JPEG, GIF, BMP, ICO — fixes WebP covers from browsers/Spotify/Yandex
        val skia = runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
        if (skia != null) return skia
        return runCatching { ImageIO.read(ByteArrayInputStream(bytes))?.toComposeImageBitmap() }.getOrNull()
    }

    private fun handleStateJson(raw: String) {
        runCatching {
            val obj = JSONObject(raw)
            val title = obj.optString("title", "")
            val artist = obj.optString("artist", "")
            val album = obj.optString("album", "")
            val isPlaying = obj.optBoolean("playing", false)
            val posMs = obj.optLong("pos", 0L).coerceAtLeast(0L)
            val durMs = obj.optLong("dur", 0L).coerceAtLeast(0L)
            val src = obj.optString("src", "")
            val hasSession = obj.optBoolean("has", false)
            val coverB64 = obj.optString("cover", "")
            val reportedVol = obj.optDouble("vol", -1.0).toFloat()
            val coverKey = "$title|$artist|$src"
            if (coverKey != lastTrackKey) {
                lastTrackKey = coverKey
                pendingSeekPositionMs = -1L
            }

            val bmp: ImageBitmap? = synchronized(lock) {
                when {
                    !hasSession -> null
                    coverB64.isNotBlank() -> {
                        val decoded = runCatching {
                            val bytes = Base64.getDecoder().decode(coverB64)
                            decodeCoverBytes(bytes)
                        }.getOrNull()
                        if (decoded != null) {
                            coverCache[coverKey] = decoded
                        }
                        decoded ?: coverCache[coverKey]
                    }
                    else -> coverCache[coverKey]
                }
            }

            val nowMs = System.currentTimeMillis()
            val finalPosMs = if (pendingSeekPositionMs >= 0L && nowMs < pendingSeekDeadlineMs) {
                if (kotlin.math.abs(posMs - pendingSeekPositionMs) < 1800L) {
                    pendingSeekPositionMs = -1L
                    posMs
                } else {
                    pendingSeekPositionMs
                }
            } else {
                pendingSeekPositionMs = -1L
                posMs
            }

            val finalVol = if (nowMs - lastVolumeSetAtMs < 600L) {
                lastReportedVolume
            } else if (reportedVol in 0f..1f) {
                lastReportedVolume = reportedVol
                reportedVol
            } else {
                lastReportedVolume
            }

            _state.update {
                MediaPlayerState(
                    title = title,
                    artist = artist,
                    album = album,
                    isPlaying = isPlaying,
                    positionMs = if (durMs > 0L) finalPosMs.coerceIn(0L, durMs) else finalPosMs,
                    durationMs = durMs,
                    sourceLabel = src,
                    coverBitmap = bmp,
                    hasSession = hasSession,
                    needsPermission = false,
                    volume = finalVol,
                    sleepTimerRemainingSec = currentSleepRemainingSec()
                )
            }
        }
    }

    private val MEDIA_BRIDGE_PS1 = """
        [Console]::InputEncoding = [System.Text.Encoding]::UTF8
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
        ${'$'}ErrorActionPreference = 'SilentlyContinue'

        Add-Type -AssemblyName System.Runtime.WindowsRuntime
        Add-Type -AssemblyName System.Drawing
        Add-Type -AssemblyName PresentationCore
        Add-Type -AssemblyName WindowsBase

        try {
            Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;

public static class AuroraWinAudio {
    [Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceEnumerator {
        int NotImpl1();
        [PreserveSig]
        int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice ppDevice);
    }

    [Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDevice {
        [PreserveSig]
        int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
    }

    [Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioEndpointVolume {
        int RegisterControlChangeNotify(IntPtr pNotify);
        int UnregisterControlChangeNotify(IntPtr pNotify);
        int GetChannelCount(out uint pnChannelCount);
        int SetMasterVolumeLevel(float fLevelDB, ref Guid pguidEventContext);
        int SetMasterVolumeLevelScalar(float fLevel, ref Guid pguidEventContext);
        int GetMasterVolumeLevel(out float pfLevelDB);
        int GetMasterVolumeLevelScalar(out float pfLevel);
    }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    class MMDeviceEnumeratorComObject {}

    private static IAudioEndpointVolume GetEndpoint() {
        var enumerator = (IMMDeviceEnumerator)(new MMDeviceEnumeratorComObject());
        IMMDevice device;
        enumerator.GetDefaultAudioEndpoint(0, 1, out device);
        if (device == null) return null;
        Guid iid = typeof(IAudioEndpointVolume).GUID;
        object obj;
        device.Activate(ref iid, 23, IntPtr.Zero, out obj);
        return obj as IAudioEndpointVolume;
    }

    public static float GetVolume() {
        try {
            var ep = GetEndpoint();
            if (ep == null) return -1f;
            float v;
            ep.GetMasterVolumeLevelScalar(out v);
            return v;
        } catch { return -1f; }
    }

    public static void SetVolume(float level) {
        try {
            var ep = GetEndpoint();
            if (ep == null) return;
            Guid ctx = Guid.Empty;
            float clamped = Math.Max(0f, Math.Min(1f, level));
            ep.SetMasterVolumeLevelScalar(clamped, ref ctx);
        } catch {}
    }
}
"@
        } catch {}

        ${'$'}asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
            ${'$'}_.Name -eq 'AsTask' -and ${'$'}_.GetParameters().Count -eq 1 -and ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
        })[0]
        ${'$'}asStreamMethod = ([System.IO.WindowsRuntimeStreamExtensions].GetMethods() | Where-Object {
            ${'$'}_.Name -eq 'AsStream' -and ${'$'}_.GetParameters().Count -eq 1
        })[0]
        function AwaitOp(${'$'}op, ${'$'}resultType) {
            if (${'$'}null -eq ${'$'}op) { return ${'$'}null }
            ${'$'}m = ${'$'}asTaskGeneric.MakeGenericMethod(${'$'}resultType)
            ${'$'}t = ${'$'}m.Invoke(${'$'}null, @(${'$'}op))
            if (${'$'}t.Wait(1800)) { return ${'$'}t.Result }
            return ${'$'}null
        }

        [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType=WindowsRuntime] | Out-Null
        [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties, Windows.Media.Control, ContentType=WindowsRuntime] | Out-Null
        [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType=WindowsRuntime] | Out-Null

        ${'$'}smtc = AwaitOp ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
        ${'$'}mp = New-Object System.Windows.Media.MediaPlayer
        ${'$'}mp.Volume = 0.85

        ${'$'}mode = 'system'
        ${'$'}filter = 'auto'
        ${'$'}loopLocal = ${'$'}true
        ${'$'}localPath = ''
        ${'$'}localTitle = ''
        ${'$'}localPlaying = ${'$'}false
        ${'$'}lastCoverKey = ''
        ${'$'}thumbMetaCache = @{}
        ${'$'}running = ${'$'}true

        ${'$'}cmdQueue = [System.Collections.Concurrent.ConcurrentQueue[string]]::new()
        ${'$'}readerRunspace = [runspacefactory]::CreateRunspace()
        ${'$'}readerRunspace.Open()
        ${'$'}readerPs = [powershell]::Create()
        ${'$'}readerPs.Runspace = ${'$'}readerRunspace
        [void]${'$'}readerPs.AddScript({
            param(${'$'}q)
            while (${'$'}true) {
                ${'$'}line = [Console]::In.ReadLine()
                if (${'$'}null -eq ${'$'}line) {
                    ${'$'}q.Enqueue('QUIT')
                    break
                }
                ${'$'}q.Enqueue(${'$'}line)
            }
        }).AddArgument(${'$'}cmdQueue)
        ${'$'}readerAsync = ${'$'}readerPs.BeginInvoke()

        function Is-BrowserApp(${'$'}aid) {
            return (${'$'}aid -like '*firefox*' -or ${'$'}aid -like '*308046b0af4a39cb*' -or ${'$'}aid -like '*mozilla*' -or
                ${'$'}aid -like '*chrome*' -or ${'$'}aid -like '*msedge*' -or ${'$'}aid -like '*edge*' -or
                ${'$'}aid -like '*opera*' -or ${'$'}aid -like '*brave*' -or ${'$'}aid -like '*vivaldi*' -or
                ${'$'}aid -like '*yandex*browser*')
        }

        function Get-ThumbInfo(${'$'}key, ${'$'}thumbRef) {
            if (${'$'}thumbMetaCache.ContainsKey(${'$'}key)) {
                return ${'$'}thumbMetaCache[${'$'}key]
            }
            ${'$'}res = @{ b64 = ''; ratio = 1.0; hasImg = ${'$'}false }
            if (${'$'}null -ne ${'$'}thumbRef -and ${'$'}null -ne ${'$'}asStreamMethod) {
                try {
                    ${'$'}stream = AwaitOp (${'$'}thumbRef.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
                    if (${'$'}null -ne ${'$'}stream) {
                        ${'$'}netStream = ${'$'}asStreamMethod.Invoke(${'$'}null, @(${'$'}stream))
                        ${'$'}ms = New-Object System.IO.MemoryStream
                        ${'$'}netStream.CopyTo(${'$'}ms)
                        ${'$'}bytes = ${'$'}ms.ToArray()
                        if (${'$'}bytes.Length -gt 0 -and ${'$'}bytes.Length -lt 4500000) {
                            ${'$'}ms.Position = 0
                            try {
                                ${'$'}img = [System.Drawing.Image]::FromStream(${'$'}ms)
                                if (${'$'}img.Height -gt 0) {
                                    ${'$'}res.ratio = [double]${'$'}img.Width / [double]${'$'}img.Height
                                    ${'$'}res.hasImg = ${'$'}true
                                }
                                ${'$'}img.Dispose()
                            } catch {}
                            ${'$'}res.b64 = [Convert]::ToBase64String(${'$'}bytes)
                        }
                        ${'$'}ms.Dispose()
                        ${'$'}netStream.Dispose()
                    }
                } catch {}
            }
            if (${'$'}res.b64 -ne '') {
                if (${'$'}thumbMetaCache.Count -gt 30) { ${'$'}thumbMetaCache.Clear() }
                ${'$'}thumbMetaCache[${'$'}key] = ${'$'}res
            }
            return ${'$'}res
        }

        function Has-VideoBrowserWindow(${'$'}trackTitle) {
            try {
                ${'$'}procs = Get-Process firefox,chrome,msedge,opera,brave,vivaldi,browser -ErrorAction SilentlyContinue
                ${'$'}tNorm = ('' + ${'$'}trackTitle).Trim().ToLowerInvariant()
                ${'$'}prefix = if (${'$'}tNorm.Length -gt 12) { ${'$'}tNorm.Substring(0, 12) } else { ${'$'}tNorm }
                foreach (${'$'}pr in ${'$'}procs) {
                    ${'$'}wt = ('' + ${'$'}pr.MainWindowTitle).ToLowerInvariant()
                    if (${'$'}wt -eq '') { continue }
                    if (${'$'}prefix -ne '' -and ${'$'}wt.Contains(${'$'}prefix)) {
                        if ((${'$'}wt -like '*- youtube*' -and ${'$'}wt -notlike '*youtube music*') -or
                            ${'$'}wt -like '*tiktok*' -or ${'$'}wt -like '*twitch*' -or ${'$'}wt -like '*rutube*' -or
                            ${'$'}wt -like '*vk видео*' -or ${'$'}wt -like '*vk video*' -or ${'$'}wt -like '*кинопоиск*' -or
                            ${'$'}wt -like '*kinopoisk*' -or ${'$'}wt -like '*#shorts*') {
                            return ${'$'}true
                        }
                    }
                }
            } catch {}
            return ${'$'}false
        }

        function Is-MusicSession(${'$'}s, ${'$'}props) {
            if (${'$'}null -eq ${'$'}s) { return ${'$'}false }
            try {
                ${'$'}pb = ${'$'}s.GetPlaybackInfo()
                if (${'$'}null -ne ${'$'}pb -and ${'$'}null -ne ${'$'}pb.PlaybackType -and ${'$'}pb.PlaybackType.value__ -eq 2) {
                    return ${'$'}false
                }
            } catch {}
            ${'$'}aid = ('' + ${'$'}s.SourceAppUserModelId).ToLowerInvariant()
            if (${'$'}aid -like '*tiktok*' -or ${'$'}aid -like '*vlc*' -or ${'$'}aid -like '*mpc-*' -or
                ${'$'}aid -like '*potplayer*' -or ${'$'}aid -like '*video*' -or ${'$'}aid -like '*twitch*' -or
                ${'$'}aid -like '*netflix*' -or ${'$'}aid -like '*kinopoisk*') {
                return ${'$'}false
            }
            if (${'$'}null -ne ${'$'}props) {
                ${'$'}t = ('' + ${'$'}props.Title).ToLowerInvariant()
                ${'$'}a = ('' + ${'$'}props.Artist).ToLowerInvariant()
                if (${'$'}t -like '*tiktok*' -or ${'$'}a -like '*tiktok*') { return ${'$'}false }
                if (${'$'}t -like '* - youtube*' -and ${'$'}t -notlike '*youtube music*') { return ${'$'}false }
                if (${'$'}a -eq 'youtube' -or ${'$'}a -eq 'tiktok' -or ${'$'}a -eq 'twitch') { return ${'$'}false }

                if (Is-BrowserApp ${'$'}aid) {
                    if (Has-VideoBrowserWindow ${'$'}props.Title) { return ${'$'}false }
                    ${'$'}tKey = "${'$'}aid|" + ('' + ${'$'}props.Title) + "|" + ('' + ${'$'}props.Artist)
                    ${'$'}info = Get-ThumbInfo ${'$'}tKey ${'$'}props.Thumbnail
                    if (${'$'}info.hasImg -and (${'$'}info.ratio -gt 1.22 -or ${'$'}info.ratio -lt 0.82)) {
                        return ${'$'}false
                    }
                }
            }
            return ${'$'}true
        }

        function Pick-SmtcSession {
            if (${'$'}null -eq ${'$'}smtc) { return ${'$'}null }
            ${'$'}sessions = ${'$'}smtc.GetSessions()
            if (${'$'}null -eq ${'$'}sessions -or ${'$'}sessions.Count -eq 0) { return ${'$'}null }
            ${'$'}playingFallback = ${'$'}null
            foreach (${'$'}s in ${'$'}sessions) {
                ${'$'}pb = ${'$'}s.GetPlaybackInfo()
                if (${'$'}null -ne ${'$'}pb -and ${'$'}pb.PlaybackStatus.value__ -eq 4) {
                    ${'$'}p = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                    if (Is-MusicSession ${'$'}s ${'$'}p) {
                        if (${'$'}null -ne ${'$'}p -and (('' + ${'$'}p.Title).Trim() -ne '' -or ('' + ${'$'}p.Artist).Trim() -ne '')) {
                            return ${'$'}s
                        }
                        if (${'$'}null -eq ${'$'}playingFallback) { ${'$'}playingFallback = ${'$'}s }
                    }
                }
            }
            if (${'$'}null -ne ${'$'}playingFallback) { return ${'$'}playingFallback }
            ${'$'}cur = ${'$'}smtc.GetCurrentSession()
            if (${'$'}null -ne ${'$'}cur) {
                ${'$'}p = AwaitOp (${'$'}cur.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                if (Is-MusicSession ${'$'}cur ${'$'}p) { return ${'$'}cur }
            }
            ${'$'}anyFallback = ${'$'}null
            foreach (${'$'}s in ${'$'}sessions) {
                ${'$'}p = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                if (Is-MusicSession ${'$'}s ${'$'}p) {
                    if (${'$'}null -ne ${'$'}p -and (('' + ${'$'}p.Title).Trim() -ne '' -or ('' + ${'$'}p.Artist).Trim() -ne '')) {
                        return ${'$'}s
                    }
                    if (${'$'}null -eq ${'$'}anyFallback) { ${'$'}anyFallback = ${'$'}s }
                }
            }
            return ${'$'}anyFallback
        }

        function Read-ThumbBase64(${'$'}key, ${'$'}thumbRef) {
            ${'$'}info = Get-ThumbInfo ${'$'}key ${'$'}thumbRef
            return ${'$'}info.b64
        }

        function Friendly-AppName(${'$'}appId) {
            ${'$'}low = ('' + ${'$'}appId).ToLowerInvariant()
            if (${'$'}low -like '*spotify*') { return 'Spotify' }
            if (${'$'}low -like '*yandex*') { return 'Yandex Music' }
            if (${'$'}low -like '*soundcloud*') { return 'SoundCloud' }
            if (${'$'}low -like '*chrome*') { return 'Chrome' }
            if (${'$'}low -like '*msedge*' -or ${'$'}low -like '*edge*') { return 'Edge' }
            if (${'$'}low -like '*firefox*' -or ${'$'}low -like '*308046b0af4a39cb*' -or ${'$'}low -like '*mozilla*') { return 'Firefox' }
            if (${'$'}low -like '*opera*') { return 'Opera' }
            if (${'$'}low -like '*telegram*') { return 'Telegram' }
            if (${'$'}low -like '*vk*') { return 'VK Music' }
            return 'Music'
        }

        function Emit-State(${'$'}title, ${'$'}artist, ${'$'}album, ${'$'}playing, ${'$'}pos, ${'$'}dur, ${'$'}src, ${'$'}has, ${'$'}cover, ${'$'}vol) {
            ${'$'}payload = @{
                title = ${'$'}title
                artist = ${'$'}artist
                album = ${'$'}album
                playing = [bool]${'$'}playing
                pos = [long]${'$'}pos
                dur = [long]${'$'}dur
                src = ${'$'}src
                has = [bool]${'$'}has
                cover = ${'$'}cover
                vol = [double]${'$'}vol
            } | ConvertTo-Json -Compress
            [Console]::Out.WriteLine("STATE " + ${'$'}payload)
            [Console]::Out.Flush()
        }

        ${'$'}tick = 0
        while (${'$'}running) {
            ${'$'}cmd = ${'$'}null
            while (${'$'}cmdQueue.TryDequeue([ref]${'$'}cmd)) {
                if (${'$'}cmd -eq 'QUIT') {
                    ${'$'}running = ${'$'}false
                    break
                } elseif (${'$'}cmd -like 'MODE *') {
                    ${'$'}newMode = ${'$'}cmd.Substring(5).Trim()
                    if (${'$'}newMode -ne ${'$'}mode) {
                        ${'$'}mode = ${'$'}newMode
                        if (${'$'}mode -ne 'local' -and ${'$'}localPlaying) {
                            ${'$'}mp.Pause()
                            ${'$'}localPlaying = ${'$'}false
                        }
                        ${'$'}lastCoverKey = ''
                    }
                } elseif (${'$'}cmd -like 'FILTER *') {
                    ${'$'}filter = ${'$'}cmd.Substring(7).Trim()
                    ${'$'}lastCoverKey = ''
                } elseif (${'$'}cmd -like 'VOLUME *') {
                    ${'$'}v = 0.85
                    if ([double]::TryParse(${'$'}cmd.Substring(7).Trim(), [System.Globalization.CultureInfo]::InvariantCulture, [ref]${'$'}v)) {
                        ${'$'}mp.Volume = [Math]::Max(0.0, [Math]::Min(1.0, ${'$'}v))
                    }
                } elseif (${'$'}cmd -like 'SYS_VOLUME *') {
                    ${'$'}v = 0.85
                    if ([double]::TryParse(${'$'}cmd.Substring(11).Trim(), [System.Globalization.CultureInfo]::InvariantCulture, [ref]${'$'}v)) {
                        try { [AuroraWinAudio]::SetVolume([float]${'$'}v) } catch {}
                    }
                } elseif (${'$'}cmd -like 'LOOP *') {
                    ${'$'}loopLocal = (${'$'}cmd.Substring(5).Trim() -eq '1')
                } elseif (${'$'}cmd -like 'LOAD_B64 *') {
                    try {
                        ${'$'}p = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(${'$'}cmd.Substring(9).Trim()))
                        if (Test-Path -LiteralPath ${'$'}p) {
                            ${'$'}localPath = ${'$'}p
                            ${'$'}localTitle = [System.IO.Path]::GetFileNameWithoutExtension(${'$'}p)
                            ${'$'}mp.Stop()
                            ${'$'}mp.Open((New-Object System.Uri(${'$'}p)))
                            ${'$'}localPlaying = ${'$'}false
                        }
                    } catch {}
                } elseif (${'$'}cmd -eq 'LOCAL_STOP') {
                    ${'$'}mp.Stop()
                    ${'$'}mp.Close()
                    ${'$'}localPath = ''
                    ${'$'}localTitle = ''
                    ${'$'}localPlaying = ${'$'}false
                } elseif (${'$'}cmd -eq 'LOCAL_PAUSE') {
                    if (${'$'}localPath -ne '' -and ${'$'}localPlaying) {
                        ${'$'}mp.Pause()
                        ${'$'}localPlaying = ${'$'}false
                    }
                } elseif (${'$'}cmd -eq 'LOCAL_TOGGLE') {
                    if (${'$'}localPath -ne '') {
                        if (${'$'}localPlaying) {
                            ${'$'}mp.Pause()
                            ${'$'}localPlaying = ${'$'}false
                        } else {
                            ${'$'}mp.Play()
                            ${'$'}localPlaying = ${'$'}true
                        }
                    }
                } elseif (${'$'}cmd -like 'LOCAL_SEEK_MS *') {
                    if (${'$'}localPath -ne '') {
                        ${'$'}ms = 0L
                        if ([long]::TryParse(${'$'}cmd.Substring(14).Trim(), [ref]${'$'}ms)) {
                            ${'$'}clampedMs = [Math]::Max(0L, ${'$'}ms)
                            if (${'$'}mp.NaturalDuration.HasTimeSpan) {
                                ${'$'}maxMs = [long]${'$'}mp.NaturalDuration.TimeSpan.TotalMilliseconds
                                if (${'$'}maxMs -gt 0) { ${'$'}clampedMs = [Math]::Min(${'$'}clampedMs, ${'$'}maxMs) }
                            }
                            ${'$'}mp.Position = [TimeSpan]::FromMilliseconds(${'$'}clampedMs)
                        }
                    }
                } elseif (${'$'}cmd -like 'LOCAL_SEEK *') {
                    if (${'$'}localPath -ne '' -and ${'$'}mp.NaturalDuration.HasTimeSpan) {
                        ${'$'}frac = 0.0
                        if ([double]::TryParse(${'$'}cmd.Substring(11).Trim(), [System.Globalization.CultureInfo]::InvariantCulture, [ref]${'$'}frac)) {
                            ${'$'}totalMs = ${'$'}mp.NaturalDuration.TimeSpan.TotalMilliseconds
                            ${'$'}mp.Position = [TimeSpan]::FromMilliseconds(${'$'}totalMs * [Math]::Max(0.0, [Math]::Min(1.0, ${'$'}frac)))
                        }
                    }
                } elseif (${'$'}cmd -eq 'SYS_PLAYPAUSE') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TryTogglePlayPauseAsync() }
                } elseif (${'$'}cmd -eq 'SYS_PAUSE') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TryPauseAsync() }
                } elseif (${'$'}cmd -eq 'SYS_NEXT') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TrySkipNextAsync() }
                } elseif (${'$'}cmd -eq 'SYS_PREV') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TrySkipPreviousAsync() }
                } elseif (${'$'}cmd -like 'SYS_SEEK_MS *') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) {
                        ${'$'}ms = 0L
                        if ([long]::TryParse(${'$'}cmd.Substring(12).Trim(), [ref]${'$'}ms)) {
                            ${'$'}clampedMs = [Math]::Max(0L, ${'$'}ms)
                            ${'$'}rawTicks = [long](${'$'}clampedMs * 10000L)
                            ${'$'}targetTicks = ${'$'}rawTicks
                            ${'$'}baseTicks = 0L
                            ${'$'}tl = ${'$'}s.GetTimelineProperties()
                            if (${'$'}null -ne ${'$'}tl) {
                                ${'$'}baseTicks = ${'$'}tl.StartTime.Ticks
                                if (${'$'}baseTicks -gt 0) { ${'$'}targetTicks += ${'$'}baseTicks }
                                ${'$'}minT = ${'$'}tl.MinSeekTime.Ticks
                                ${'$'}maxT = ${'$'}tl.MaxSeekTime.Ticks
                                if (${'$'}maxT -gt ${'$'}minT) {
                                    if (${'$'}targetTicks -lt ${'$'}minT) { ${'$'}targetTicks = ${'$'}minT }
                                    if (${'$'}targetTicks -gt ${'$'}maxT) { ${'$'}targetTicks = ${'$'}maxT }
                                } else {
                                    ${'$'}endTicks = ${'$'}tl.EndTime.Ticks
                                    if (${'$'}endTicks -gt 0 -and ${'$'}targetTicks -gt ${'$'}endTicks) { ${'$'}targetTicks = ${'$'}endTicks }
                                }
                            }
                            ${'$'}ok = AwaitOp (${'$'}s.TryChangePlaybackPositionAsync(${'$'}targetTicks)) ([bool])
                            if (-not ${'$'}ok -and ${'$'}baseTicks -gt 0) {
                                [void](AwaitOp (${'$'}s.TryChangePlaybackPositionAsync(${'$'}rawTicks)) ([bool]))
                            }
                        }
                    }
                } elseif (${'$'}cmd -like 'SYS_SEEK *') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) {
                        ${'$'}tl = ${'$'}s.GetTimelineProperties()
                        if (${'$'}null -ne ${'$'}tl) {
                            ${'$'}startTicks = ${'$'}tl.StartTime.Ticks
                            ${'$'}endTicks = ${'$'}tl.EndTime.Ticks
                            ${'$'}spanTicks = ${'$'}endTicks - ${'$'}startTicks
                            if (${'$'}spanTicks -le 0) {
                                ${'$'}startTicks = ${'$'}tl.MinSeekTime.Ticks
                                ${'$'}endTicks = ${'$'}tl.MaxSeekTime.Ticks
                                ${'$'}spanTicks = ${'$'}endTicks - ${'$'}startTicks
                            }
                            ${'$'}frac = 0.0
                            if (${'$'}spanTicks -gt 0 -and [double]::TryParse(${'$'}cmd.Substring(9).Trim(), [System.Globalization.CultureInfo]::InvariantCulture, [ref]${'$'}frac)) {
                                ${'$'}clamped = [Math]::Max(0.0, [Math]::Min(1.0, ${'$'}frac))
                                ${'$'}offsetTicks = [long]([double]${'$'}spanTicks * ${'$'}clamped)
                                ${'$'}targetTicks = ${'$'}startTicks + ${'$'}offsetTicks
                                ${'$'}minT = ${'$'}tl.MinSeekTime.Ticks
                                ${'$'}maxT = ${'$'}tl.MaxSeekTime.Ticks
                                if (${'$'}maxT -gt ${'$'}minT) {
                                    if (${'$'}targetTicks -lt ${'$'}minT) { ${'$'}targetTicks = ${'$'}minT }
                                    if (${'$'}targetTicks -gt ${'$'}maxT) { ${'$'}targetTicks = ${'$'}maxT }
                                }
                                ${'$'}ok = AwaitOp (${'$'}s.TryChangePlaybackPositionAsync(${'$'}targetTicks)) ([bool])
                                if (-not ${'$'}ok -and ${'$'}startTicks -gt 0) {
                                    [void](AwaitOp (${'$'}s.TryChangePlaybackPositionAsync(${'$'}offsetTicks)) ([bool]))
                                }
                            }
                        }
                    }
                }
            }

            if (-not ${'$'}running) { break }

            try {
                [System.Windows.Threading.Dispatcher]::CurrentDispatcher.Invoke(
                    [System.Windows.Threading.DispatcherPriority]::Background,
                    [Action]{}
                )
            } catch {}

            if (${'$'}mode -eq 'local') {
                if (${'$'}localPath -ne '') {
                    ${'$'}durMs = 0
                    if (${'$'}mp.NaturalDuration.HasTimeSpan) {
                        ${'$'}durMs = [long]${'$'}mp.NaturalDuration.TimeSpan.TotalMilliseconds
                    }
                    ${'$'}posMs = [long]${'$'}mp.Position.TotalMilliseconds
                    if (${'$'}localPlaying -and ${'$'}durMs -gt 500 -and ${'$'}posMs -ge (${'$'}durMs - 250)) {
                        if (${'$'}loopLocal) {
                            ${'$'}mp.Position = [TimeSpan]::Zero
                            ${'$'}mp.Play()
                            ${'$'}posMs = 0
                        } else {
                            ${'$'}mp.Pause()
                            ${'$'}localPlaying = ${'$'}false
                        }
                    }
                    Emit-State ${'$'}localTitle 'Local Audio' '' ${'$'}localPlaying ${'$'}posMs ${'$'}durMs 'Local' ${'$'}true '' ${'$'}mp.Volume
                } else {
                    Emit-State '' '' '' ${'$'}false 0 0 'Local' ${'$'}false '' ${'$'}mp.Volume
                }
            } else {
                ${'$'}sysVol = -1.0
                if ((${'$'}tick % 2) -eq 0) {
                    try { ${'$'}sysVol = [AuroraWinAudio]::GetVolume() } catch { ${'$'}sysVol = -1.0 }
                }
                ${'$'}s = Pick-SmtcSession
                if (${'$'}null -ne ${'$'}s) {
                    ${'$'}props = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                    ${'$'}pbInfo = ${'$'}s.GetPlaybackInfo()
                    ${'$'}tl = ${'$'}s.GetTimelineProperties()
                    ${'$'}title = if (${'$'}null -ne ${'$'}props) { '' + ${'$'}props.Title } else { '' }
                    ${'$'}artist = if (${'$'}null -ne ${'$'}props) { '' + ${'$'}props.Artist } else { '' }
                    ${'$'}album = if (${'$'}null -ne ${'$'}props) { '' + ${'$'}props.AlbumTitle } else { '' }
                    ${'$'}playing = (${'$'}null -ne ${'$'}pbInfo -and ${'$'}pbInfo.PlaybackStatus.value__ -eq 4)
                    ${'$'}rawPosMs = if (${'$'}null -ne ${'$'}tl) { [long]((${'$'}tl.Position - ${'$'}tl.StartTime).TotalMilliseconds) } else { 0 }
                    ${'$'}durMs = if (${'$'}null -ne ${'$'}tl) { [long]((${'$'}tl.EndTime - ${'$'}tl.StartTime).TotalMilliseconds) } else { 0 }
                    ${'$'}posMs = ${'$'}rawPosMs
                    if (${'$'}playing -and ${'$'}null -ne ${'$'}tl -and ${'$'}tl.LastUpdatedTime.Year -gt 1970) {
                        ${'$'}elapsedMs = ([DateTimeOffset]::UtcNow - ${'$'}tl.LastUpdatedTime).TotalMilliseconds
                        if (${'$'}elapsedMs -gt 0) {
                            ${'$'}rate = 1.0
                            if (${'$'}null -ne ${'$'}pbInfo -and ${'$'}null -ne ${'$'}pbInfo.PlaybackRate -and ${'$'}pbInfo.PlaybackRate -gt 0) {
                                ${'$'}rate = [double]${'$'}pbInfo.PlaybackRate
                            }
                            ${'$'}posMs = [long](${'$'}rawPosMs + (${'$'}elapsedMs * ${'$'}rate))
                        }
                    }
                    if (${'$'}durMs -gt 0) {
                        if (${'$'}posMs -lt 0) { ${'$'}posMs = 0 }
                        if (${'$'}posMs -gt ${'$'}durMs) { ${'$'}posMs = ${'$'}durMs }
                    }
                    ${'$'}srcName = Friendly-AppName ${'$'}s.SourceAppUserModelId
                    ${'$'}rawAid = ('' + ${'$'}s.SourceAppUserModelId).ToLowerInvariant()
                    ${'$'}coverKey = "${'$'}title|${'$'}artist|${'$'}srcName"
                    ${'$'}coverB64 = ''
                    if (${'$'}coverKey -ne ${'$'}lastCoverKey -and ${'$'}null -ne ${'$'}props -and ${'$'}null -ne ${'$'}props.Thumbnail) {
                        ${'$'}coverB64 = Read-ThumbBase64 ("${'$'}rawAid|" + ${'$'}title + "|" + ${'$'}artist) ${'$'}props.Thumbnail
                        if (${'$'}coverB64 -ne '') {
                            ${'$'}lastCoverKey = ${'$'}coverKey
                        }
                    }
                    Emit-State ${'$'}title ${'$'}artist ${'$'}album ${'$'}playing ${'$'}posMs ${'$'}durMs ${'$'}srcName (${'$'}title -ne '' -or ${'$'}artist -ne '') ${'$'}coverB64 ${'$'}sysVol
                } else {
                    Emit-State '' '' '' ${'$'}false 0 0 '' ${'$'}false '' ${'$'}sysVol
                }
            }

            ${'$'}tick++
            Start-Sleep -Milliseconds 250
        }

        try { ${'$'}mp.Stop(); ${'$'}mp.Close() } catch {}
        try { ${'$'}readerPs.Stop(); ${'$'}readerRunspace.Close() } catch {}
    """.trimIndent()
}
