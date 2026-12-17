package com.aurora.proxy.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MediaPlayerState())
    val state: StateFlow<MediaPlayerState> = _state.asStateFlow()

    private val lock = Any()
    private var appContext: Context? = null
    private var lastConfig: AuroraVisualConfig? = null
    private var pollJob: Job? = null
    private var localPlayer: MediaPlayer? = null
    private var localPrepared: Boolean = false
    private var localLoadedUri: String = ""
    private var lastCoverKey: String = ""
    private var cachedCover: ImageBitmap? = null
    private var isInForeground: Boolean = true
    private var lastBrowserSessionKey: String = ""
    private var lastBrowserIsMusic: Boolean = true

    // Optimistic seek tracking so a stale PlaybackState poll doesn't snap the seekbar back
    private var pendingSeekPositionMs: Long = -1L
    private var pendingSeekDeadlineMs: Long = 0L
    private var pendingSeekLastUpdateTime: Long = -1L

    fun syncConfig(context: Context, config: AuroraVisualConfig) {
        val ctx = context.applicationContext
        scope.launch {
            synchronized(lock) {
                appContext = ctx
                val prev = lastConfig
                lastConfig = config

                if (!config.playerEnabled) {
                    stopPollingLocked()
                    releaseLocalLocked()
                    clearPendingSeekLocked()
                    _state.value = MediaPlayerState()
                    return@launch
                }

                if (config.playerSource == "local") {
                    val uriChanged = prev == null ||
                        prev.playerLocalPath != config.playerLocalPath ||
                        prev.playerSource != "local"
                    if (uriChanged) {
                        loadLocalLocked(ctx, config)
                    } else {
                        localPlayer?.let { mp ->
                            runCatching {
                                mp.isLooping = config.playerLoopLocal
                                val v = config.playerVolume.coerceIn(0f, 1f)
                                mp.setVolume(v, v)
                            }
                        }
                        updateLocalStateLocked(config)
                    }
                } else {
                    releaseLocalLocked()
                    updateSystemStateLocked(config)
                }

                if (isInForeground) {
                    ensurePollingLocked()
                }
            }
        }
    }

    fun setForeground(inForeground: Boolean) {
        scope.launch {
            synchronized(lock) {
                if (isInForeground == inForeground) return@launch
                isInForeground = inForeground
                val cfg = lastConfig
                if (!inForeground) {
                    stopPollingLocked()
                } else if (cfg != null && cfg.playerEnabled) {
                    if (cfg.playerSource == "local") {
                        updateLocalStateLocked(cfg)
                    } else {
                        updateSystemStateLocked(cfg)
                    }
                    ensurePollingLocked()
                }
            }
        }
    }

    fun togglePlayPause() {
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (cfg.playerSource == "local") {
                    val mp = localPlayer ?: run {
                        val ctx = appContext ?: return@launch
                        loadLocalLocked(ctx, cfg)
                        localPlayer
                    } ?: return@launch
                    if (!localPrepared) return@launch
                    runCatching {
                        if (mp.isPlaying) mp.pause() else mp.start()
                    }
                    updateLocalStateLocked(cfg)
                } else {
                    val ctrl = pickSystemControllerLocked() ?: return@launch
                    val playing = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
                    clearPendingSeekLocked()
                    runCatching {
                        if (playing) ctrl.transportControls.pause()
                        else ctrl.transportControls.play()
                    }
                    scheduleQuickRefreshLocked()
                }
            }
        }
    }

    fun skipNext() {
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                clearPendingSeekLocked()
                if (cfg.playerSource == "local") {
                    if (localPrepared) {
                        runCatching { localPlayer?.seekTo(0) }
                        updateLocalStateLocked(cfg)
                    }
                } else {
                    val ctrl = pickSystemControllerLocked() ?: return@launch
                    runCatching { ctrl.transportControls.skipToNext() }
                    scheduleQuickRefreshLocked()
                }
            }
        }
    }

    fun skipPrevious() {
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                clearPendingSeekLocked()
                if (cfg.playerSource == "local") {
                    if (localPrepared) {
                        runCatching { localPlayer?.seekTo(0) }
                        updateLocalStateLocked(cfg)
                    }
                } else {
                    val ctrl = pickSystemControllerLocked() ?: return@launch
                    runCatching { ctrl.transportControls.skipToPrevious() }
                    scheduleQuickRefreshLocked()
                }
            }
        }
    }

    fun seekTo(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (cfg.playerSource == "local") {
                    if (!localPrepared) return@launch
                    val mp = localPlayer ?: return@launch
                    val dur = runCatching { mp.duration }.getOrDefault(0)
                    if (dur > 0) {
                        val target = (dur * clamped).toInt().coerceIn(0, dur)
                        runCatching { mp.seekTo(target) }
                        updateLocalStateLocked(cfg)
                    }
                } else {
                    val ctrl = pickSystemControllerLocked() ?: return@launch
                    val dur = (ctrl.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                        .coerceAtLeast(0L)
                    if (dur > 0L) {
                        val target = (dur * clamped).toLong().coerceIn(0L, dur)
                        pendingSeekPositionMs = target
                        pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + 900L
                        pendingSeekLastUpdateTime = ctrl.playbackState?.lastPositionUpdateTime ?: -1L
                        runCatching { ctrl.transportControls.seekTo(target) }
                        _state.update { it.copy(positionMs = target) }
                    }
                }
            }
        }
    }

    fun hasNotificationAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry)?.packageName == context.packageName
        }
    }

    fun openPermissionSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun clearPendingSeekLocked() {
        pendingSeekPositionMs = -1L
        pendingSeekDeadlineMs = 0L
        pendingSeekLastUpdateTime = -1L
    }

    private fun loadLocalLocked(ctx: Context, cfg: AuroraVisualConfig) {
        releaseLocalLocked()
        val uriStr = cfg.playerLocalPath.trim()
        if (uriStr.isBlank()) {
            _state.value = MediaPlayerState(sourceLabel = "Local", hasSession = false)
            return
        }
        val mp = MediaPlayer()
        val loaded = runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(ctx, Uri.parse(uriStr))
            mp.isLooping = cfg.playerLoopLocal
            val v = cfg.playerVolume.coerceIn(0f, 1f)
            mp.setVolume(v, v)
            mp.setOnCompletionListener {
                scope.launch {
                    synchronized(lock) {
                        val currentCfg = lastConfig ?: return@launch
                        if (currentCfg.playerSource == "local") {
                            updateLocalStateLocked(currentCfg)
                        }
                    }
                }
            }
            mp.prepare()
            true
        }.getOrDefault(false)

        if (loaded) {
            localPlayer = mp
            localPrepared = true
            localLoadedUri = uriStr
            updateLocalStateLocked(cfg)
        } else {
            runCatching { mp.release() }
            _state.value = MediaPlayerState(sourceLabel = "Local", hasSession = false)
        }
    }

    private fun releaseLocalLocked() {
        runCatching {
            localPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        localPlayer = null
        localPrepared = false
        localLoadedUri = ""
    }

    private fun scheduleQuickRefreshLocked() {
        scope.launch {
            delay(160L)
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (isInForeground && cfg.playerEnabled && cfg.playerSource != "local") {
                    updateSystemStateLocked(cfg)
                }
            }
        }
    }

    private fun ensurePollingLocked() {
        if (!isInForeground || pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                var fastPoll = false
                synchronized(lock) {
                    val cfg = lastConfig
                    if (isInForeground && cfg != null && cfg.playerEnabled) {
                        if (cfg.playerSource == "local") {
                            updateLocalStateLocked(cfg)
                        } else {
                            updateSystemStateLocked(cfg)
                        }
                        fastPoll = _state.value.isPlaying
                    }
                }
                delay(if (fastPoll) 500L else 1500L)
            }
        }
    }

    private fun stopPollingLocked() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun updateLocalStateLocked(cfg: AuroraVisualConfig) {
        val mp = localPlayer
        if (mp == null || !localPrepared) {
            _state.update {
                MediaPlayerState(
                    title = cfg.playerLocalName,
                    artist = "",
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    sourceLabel = "Local",
                    coverBitmap = null,
                    hasSession = cfg.playerLocalPath.isNotBlank(),
                    needsPermission = false
                )
            }
            return
        }
        val playing = runCatching { mp.isPlaying }.getOrDefault(false)
        val dur = runCatching { mp.duration.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
            .coerceAtLeast(0L)
            .let { if (dur > 0L) it.coerceIn(0L, dur) else it }
        _state.update {
            MediaPlayerState(
                title = cfg.playerLocalName.ifBlank { "Audio" },
                artist = "Local Audio",
                isPlaying = playing,
                positionMs = pos,
                durationMs = dur,
                sourceLabel = "Local",
                coverBitmap = null,
                hasSession = true,
                needsPermission = false
            )
        }
    }

    private fun updateSystemStateLocked(cfg: AuroraVisualConfig) {
        val ctx = appContext ?: return
        if (!hasNotificationAccess(ctx)) {
            clearPendingSeekLocked()
            _state.update {
                MediaPlayerState(
                    hasSession = false,
                    needsPermission = true
                )
            }
            return
        }
        val ctrl = pickSystemControllerLocked()
        if (ctrl == null) {
            clearPendingSeekLocked()
            _state.update {
                MediaPlayerState(
                    hasSession = false,
                    needsPermission = false
                )
            }
            return
        }
        val meta = ctrl.metadata
        val pb = ctrl.playbackState
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val dur = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val playing = pb?.state == PlaybackState.STATE_PLAYING
        val now = SystemClock.elapsedRealtime()

        // If a seek was just dispatched, hold optimistic position briefly until remote PlaybackState catches up
        if (pendingSeekPositionMs >= 0L) {
            val pbUpdateTime = pb?.lastPositionUpdateTime ?: -1L
            if (now >= pendingSeekDeadlineMs ||
                (pbUpdateTime > 0L && pbUpdateTime != pendingSeekLastUpdateTime)
            ) {
                clearPendingSeekLocked()
            }
        }

        val pos = if (pendingSeekPositionMs >= 0L) {
            pendingSeekPositionMs
        } else {
            val rawPos = pb?.position ?: PlaybackState.PLAYBACK_POSITION_UNKNOWN
            val livePos = when {
                rawPos < 0L -> 0L
                playing && pb.lastPositionUpdateTime > 0L -> {
                    val elapsed = (now - pb.lastPositionUpdateTime).coerceAtLeast(0L)
                    val speed = pb.playbackSpeed.takeIf { it > 0f } ?: 1f
                    (rawPos + (elapsed * speed).toLong()).coerceAtLeast(0L)
                }
                else -> rawPos
            }
            if (dur > 0L) livePos.coerceIn(0L, dur) else livePos
        }

        val src = friendlyPackageName(ctrl.packageName)
        val coverKey = "$title|$artist|$src"
        val bmp = if (coverKey == lastCoverKey && cachedCover != null) {
            cachedCover
        } else {
            val rawBmp = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val converted = rawBmp?.takeIf { !it.isRecycled }?.asImageBitmap()
            lastCoverKey = coverKey
            cachedCover = converted
            converted
        }

        _state.update {
            MediaPlayerState(
                title = title,
                artist = artist,
                album = album,
                isPlaying = playing,
                positionMs = pos,
                durationMs = dur,
                sourceLabel = src,
                coverBitmap = bmp,
                hasSession = title.isNotBlank() || artist.isNotBlank(),
                needsPermission = false
            )
        }
    }

    private fun hasMetadata(ctrl: MediaController): Boolean {
        val meta = ctrl.metadata ?: return false
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        return !title.isNullOrBlank() || !artist.isNullOrBlank()
    }

    private fun isMusicSession(ctrl: MediaController): Boolean {
        val pkg = ctrl.packageName.lowercase()
        // Explicitly allow YouTube Music while excluding standard YouTube & modded YouTube apps
        if (pkg.contains("youtube.music") || pkg.contains("apps.youtube.music")) return true
        val videoBlacklist = listOf(
            "musically", "tiktok", "trill",
            "youtube", "revanced", "vanced", "newpipe", "libretube",
            "instagram", "facebook.katana", "snapchat",
            "netflix", "twitch", "kinopoisk", "vimeo", "rutube", "vkvideo", "vk.video", "kick",
            "mxtech", "videolan", "videoplayer", "gallery", "photos"
        )
        if (videoBlacklist.any { pkg.contains(it) }) return false

        // For web browsers, reject non-square video thumbnails (YouTube 16:9, TikTok/Shorts 9:16)
        // and explicit video site titles, while allowing square album art (SoundCloud, Yandex Music, VK, Spotify Web)
        val browserTokens = listOf(
            "chrome", "firefox", "mozilla", "opera", "edge", "brave", "vivaldi",
            "sbrowser", "browser", "duckduckgo", "kiwi"
        )
        if (browserTokens.any { pkg.contains(it) }) {
            val meta = ctrl.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().lowercase()
            val artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().lowercase()
            if ((title.contains("youtube") && !title.contains("youtube music")) ||
                title.contains("tiktok") || title.contains("#shorts") ||
                artist == "youtube" || artist == "tiktok" || artist == "twitch"
            ) {
                return false
            }
            val sessionKey = "$pkg|$title|$artist"
            if (sessionKey == lastBrowserSessionKey) {
                return lastBrowserIsMusic
            }
            val thumb = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val ok = if (thumb != null && !thumb.isRecycled && thumb.height > 0) {
                val ratio = thumb.width.toFloat() / thumb.height.toFloat()
                ratio in 0.82f..1.22f
            } else {
                true
            }
            lastBrowserSessionKey = sessionKey
            lastBrowserIsMusic = ok
            return ok
        }
        return true
    }

    private fun pickSystemControllerLocked(): MediaController? {
        val ctx = appContext ?: return null
        if (!hasNotificationAccess(ctx)) return null
        val manager = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val comp = ComponentName(ctx, AuroraMediaListenerService::class.java)
        val list = runCatching { manager.getActiveSessions(comp) }.getOrNull().orEmpty()
            .filter { isMusicSession(it) }
        if (list.isEmpty()) return null

        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: list.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PAUSED && hasMetadata(it)
            }
            ?: list.firstOrNull { hasMetadata(it) }
            ?: list.firstOrNull()
    }

    private fun friendlyPackageName(pkg: String): String {
        val low = pkg.lowercase()
        return when {
            low.contains("spotify") -> "Spotify"
            low.contains("yandex") -> "Yandex Music"
            low.contains("soundcloud") -> "SoundCloud"
            low.contains("youtube.music") -> "YouTube Music"
            low.contains("youtube") -> "YouTube"
            low.contains("vk") -> "VK Music"
            low.contains("telegram") -> "Telegram"
            low.contains("apple") -> "Apple Music"
            low.contains("deezer") -> "Deezer"
            low.contains("zvuk") -> "Zvuk"
            else -> "Media"
        }
    }
}
