package com.aurora.proxy.media

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    val needsPermission: Boolean = false
)

object AuroraMediaController {
    private val _state = MutableStateFlow(MediaPlayerState())
    val state: StateFlow<MediaPlayerState> = _state.asStateFlow()

    private val lock = Any()
    private var workerProcess: Process? = null
    private var workerWriter: BufferedWriter? = null
    private var lastConfig: AuroraVisualConfig? = null
    private var lastCoverKey: String = ""
    private var cachedCover: ImageBitmap? = null
    @Volatile private var pendingSeekPositionMs: Long = -1L
    @Volatile private var pendingSeekDeadlineMs: Long = 0L

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching { shutdown() }
        })
    }

    fun syncConfig(
        @Suppress("UNUSED_PARAMETER") context: DesktopContext,
        config: AuroraVisualConfig
    ) {
        synchronized(lock) {
            val prev = lastConfig
            lastConfig = config

            if (!config.playerEnabled) {
                shutdownLocked()
                _state.value = MediaPlayerState()
                return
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
                sendCommandLocked("VOLUME ${"%.2f".format(java.util.Locale.US, config.playerVolume.coerceIn(0f, 1f))}")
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

    fun togglePlayPause() {
        synchronized(lock) {
            pendingSeekPositionMs = -1L
            val src = lastConfig?.playerSource ?: "system"
            if (src == "local") sendCommandLocked("LOCAL_TOGGLE")
            else sendCommandLocked("SYS_PLAYPAUSE")
        }
    }

    fun skipNext() {
        synchronized(lock) {
            pendingSeekPositionMs = -1L
            val src = lastConfig?.playerSource ?: "system"
            if (src == "local") sendCommandLocked("LOCAL_SEEK 0.0")
            else sendCommandLocked("SYS_NEXT")
        }
    }

    fun skipPrevious() {
        synchronized(lock) {
            pendingSeekPositionMs = -1L
            val src = lastConfig?.playerSource ?: "system"
            if (src == "local") sendCommandLocked("LOCAL_SEEK 0.0")
            else sendCommandLocked("SYS_PREV")
        }
    }

    fun seekTo(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        synchronized(lock) {
            val src = lastConfig?.playerSource ?: "system"
            val dur = _state.value.durationMs
            if (dur > 0L) {
                val targetMs = (dur * clamped).toLong().coerceIn(0L, dur)
                pendingSeekPositionMs = targetMs
                pendingSeekDeadlineMs = System.currentTimeMillis() + 900L
                _state.update { it.copy(positionMs = targetMs) }
            }
            if (src == "local") {
                sendCommandLocked("LOCAL_SEEK ${"%.4f".format(java.util.Locale.US, clamped)}")
            } else {
                sendCommandLocked("SYS_SEEK ${"%.4f".format(java.util.Locale.US, clamped)}")
            }
        }
    }

    fun openPermissionSettings(@Suppress("UNUSED_PARAMETER") context: DesktopContext) {
        // Windows SMTC does not require special user permissions.
    }

    fun pickLocalMediaFile(onPicked: (path: String, displayName: String) -> Unit) {
        Thread({
            runCatching {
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
                        onPicked(full.absolutePath, cleanName)
                    }
                }
            }
        }, "aurora-media-picker").apply {
            isDaemon = true
            start()
        }
    }

    fun shutdown() {
        synchronized(lock) {
            shutdownLocked()
        }
    }

    private fun shutdownLocked() {
        runCatching { sendCommandLocked("QUIT") }
        runCatching { workerWriter?.close() }
        workerWriter = null
        runCatching { workerProcess?.destroyForcibly() }
        workerProcess = null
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

    private fun handleStateJson(raw: String) {
        runCatching {
            val obj = JSONObject(raw)
            val title = obj.optString("title", "")
            val artist = obj.optString("artist", "")
            val isPlaying = obj.optBoolean("playing", false)
            val posMs = obj.optLong("pos", 0L).coerceAtLeast(0L)
            val durMs = obj.optLong("dur", 0L).coerceAtLeast(0L)
            val src = obj.optString("src", "")
            val hasSession = obj.optBoolean("has", false)
            val coverB64 = obj.optString("cover", "")
            val coverKey = "$title|$artist|$src"

            val bmp: ImageBitmap? = when {
                coverB64.isNotBlank() -> {
                    val decoded = runCatching {
                        val bytes = Base64.getDecoder().decode(coverB64)
                        ImageIO.read(ByteArrayInputStream(bytes))?.toComposeImageBitmap()
                    }.getOrNull()
                    if (decoded != null) {
                        lastCoverKey = coverKey
                        cachedCover = decoded
                    }
                    decoded ?: cachedCover
                }
                coverKey == lastCoverKey && hasSession -> cachedCover
                else -> {
                    lastCoverKey = ""
                    cachedCover = null
                    null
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

            _state.update {
                MediaPlayerState(
                    title = title,
                    artist = artist,
                    isPlaying = isPlaying,
                    positionMs = if (durMs > 0L) finalPosMs.coerceIn(0L, durMs) else finalPosMs,
                    durationMs = durMs,
                    sourceLabel = src,
                    coverBitmap = bmp,
                    hasSession = hasSession,
                    needsPermission = false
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
                        if (${'$'}bytes.Length -gt 0 -and ${'$'}bytes.Length -lt 1500000) {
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
            if (${'$'}thumbMetaCache.Count -gt 30) { ${'$'}thumbMetaCache.Clear() }
            ${'$'}thumbMetaCache[${'$'}key] = ${'$'}res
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
                # Skip explicit Video playback type (PlaybackType.Video == 2)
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
                    # YouTube (16:9 ~1.78 / 4:3 ~1.33) & TikTok/Shorts (9:16 ~0.56) are non-square;
                    # SoundCloud / Spotify / Yandex Music / VK Music / YouTube Music covers are square (~1.0)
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
            # Prefer an actively playing music session first
            foreach (${'$'}s in ${'$'}sessions) {
                ${'$'}pb = ${'$'}s.GetPlaybackInfo()
                if (${'$'}null -ne ${'$'}pb -and ${'$'}pb.PlaybackStatus.value__ -eq 4) {
                    ${'$'}p = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                    if (Is-MusicSession ${'$'}s ${'$'}p) { return ${'$'}s }
                }
            }
            # Fallback to current session if it is music
            ${'$'}cur = ${'$'}smtc.GetCurrentSession()
            if (${'$'}null -ne ${'$'}cur) {
                ${'$'}p = AwaitOp (${'$'}cur.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                if (Is-MusicSession ${'$'}cur ${'$'}p) { return ${'$'}cur }
            }
            foreach (${'$'}s in ${'$'}sessions) {
                ${'$'}p = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                if (Is-MusicSession ${'$'}s ${'$'}p) { return ${'$'}s }
            }
            return ${'$'}null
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

        function Emit-State(${'$'}title, ${'$'}artist, ${'$'}playing, ${'$'}pos, ${'$'}dur, ${'$'}src, ${'$'}has, ${'$'}cover) {
            ${'$'}payload = @{
                title = ${'$'}title
                artist = ${'$'}artist
                playing = [bool]${'$'}playing
                pos = [long]${'$'}pos
                dur = [long]${'$'}dur
                src = ${'$'}src
                has = [bool]${'$'}has
                cover = ${'$'}cover
            } | ConvertTo-Json -Compress
            [Console]::Out.WriteLine("STATE " + ${'$'}payload)
            [Console]::Out.Flush()
        }

        ${'$'}tick = 0
        while (${'$'}running) {
            ${'$'}cmd = ''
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
                } elseif (${'$'}cmd -eq 'SYS_NEXT') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TrySkipNextAsync() }
                } elseif (${'$'}cmd -eq 'SYS_PREV') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) { [void]${'$'}s.TrySkipPreviousAsync() }
                } elseif (${'$'}cmd -like 'SYS_SEEK *') {
                    ${'$'}s = Pick-SmtcSession
                    if (${'$'}null -ne ${'$'}s) {
                        ${'$'}tl = ${'$'}s.GetTimelineProperties()
                        if (${'$'}null -ne ${'$'}tl) {
                            ${'$'}durMs = ${'$'}tl.EndTime.TotalMilliseconds
                            ${'$'}frac = 0.0
                            if (${'$'}durMs -gt 0 -and [double]::TryParse(${'$'}cmd.Substring(9).Trim(), [System.Globalization.CultureInfo]::InvariantCulture, [ref]${'$'}frac)) {
                                ${'$'}clamped = [Math]::Max(0.0, [Math]::Min(1.0, ${'$'}frac))
                                ${'$'}targetTicks = [long](${'$'}durMs * ${'$'}clamped * 10000.0)
                                [void]${'$'}s.TryChangePlaybackPositionAsync(${'$'}targetTicks)
                            }
                        }
                    }
                }
            }

            if (-not ${'$'}running) { break }

            # Pump WPF dispatcher messages for MediaPlayer events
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
                    Emit-State ${'$'}localTitle 'Local Audio' ${'$'}localPlaying ${'$'}posMs ${'$'}durMs 'Local' ${'$'}true ''
                } else {
                    Emit-State '' '' ${'$'}false 0 0 'Local' ${'$'}false ''
                }
            } else {
                ${'$'}s = Pick-SmtcSession
                if (${'$'}null -ne ${'$'}s) {
                    ${'$'}props = AwaitOp (${'$'}s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                    ${'$'}pbInfo = ${'$'}s.GetPlaybackInfo()
                    ${'$'}tl = ${'$'}s.GetTimelineProperties()
                    ${'$'}title = if (${'$'}null -ne ${'$'}props) { '' + ${'$'}props.Title } else { '' }
                    ${'$'}artist = if (${'$'}null -ne ${'$'}props) { '' + ${'$'}props.Artist } else { '' }
                    ${'$'}playing = (${'$'}null -ne ${'$'}pbInfo -and ${'$'}pbInfo.PlaybackStatus.value__ -eq 4)
                    ${'$'}rawPosMs = if (${'$'}null -ne ${'$'}tl) { [long]${'$'}tl.Position.TotalMilliseconds } else { 0 }
                    ${'$'}durMs = if (${'$'}null -ne ${'$'}tl) { [long]${'$'}tl.EndTime.TotalMilliseconds } else { 0 }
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
                        ${'$'}lastCoverKey = ${'$'}coverKey
                    }
                    Emit-State ${'$'}title ${'$'}artist ${'$'}playing ${'$'}posMs ${'$'}durMs ${'$'}srcName (${'$'}title -ne '' -or ${'$'}artist -ne '') ${'$'}coverB64
                } else {
                    Emit-State '' '' ${'$'}false 0 0 '' ${'$'}false ''
                }
            }

            ${'$'}tick++
            Start-Sleep -Milliseconds 250
        }

        try { ${'$'}mp.Stop(); ${'$'}mp.Close() } catch {}
        try { ${'$'}readerPs.Stop(); ${'$'}readerRunspace.Close() } catch {}
    """.trimIndent()
}
