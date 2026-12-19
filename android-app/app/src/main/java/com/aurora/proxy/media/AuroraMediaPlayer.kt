package com.aurora.proxy.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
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
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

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
    private var appContext: Context? = null
    private var lastConfig: AuroraVisualConfig? = null
    private var pollJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var localPlayer: MediaPlayer? = null
    private var localPrepared: Boolean = false
    private var localLoadedUri: String = ""
    private var localCoverBitmap: ImageBitmap? = null
    private var localVolume: Float = 0.85f

    private var activeCoverKey: String = ""
    private var pendingAsyncCoverKey: String = ""
    private val coverCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > 16
        }
    }

    private var isInForeground: Boolean = true
    private var lastBrowserSessionKey: String = ""
    private var lastBrowserIsMusic: Boolean = true

    // Optimistic seek tracking so a stale PlaybackState poll doesn't snap the seekbar back
    private var pendingSeekPositionMs: Long = -1L
    private var pendingSeekDeadlineMs: Long = 0L
    private var pendingSeekLastUpdateTime: Long = -1L

    @Volatile
    private var sleepTimerDeadlineMs: Long = 0L

    fun syncConfig(context: Context, config: AuroraVisualConfig) {
        val ctx = context.applicationContext
        scope.launch {
            synchronized(lock) {
                appContext = ctx
                val prev = lastConfig
                lastConfig = config
                if (prev == null || prev.playerVolume != config.playerVolume || prev.playerSource != config.playerSource) {
                    localVolume = config.playerVolume.coerceIn(0f, 1f)
                }

                if (!config.playerEnabled) {
                    stopPollingLocked()
                    cancelSleepTimerLocked()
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
                                mp.setVolume(localVolume, localVolume)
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
                    _state.update { it.copy(isPlaying = !playing) }
                    scheduleQuickRefreshLocked()
                }
            }
        }
    }

    private fun pausePlaybackLocked() {
        val cfg = lastConfig ?: return
        if (cfg.playerSource == "local") {
            val mp = localPlayer ?: return
            if (localPrepared) {
                runCatching { if (mp.isPlaying) mp.pause() }
                updateLocalStateLocked(cfg)
            }
        } else {
            val ctrl = pickSystemControllerLocked() ?: return
            val playing = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
            if (playing) {
                runCatching { ctrl.transportControls.pause() }
                scheduleQuickRefreshLocked()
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
                        pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + 1800L
                        pendingSeekLastUpdateTime = ctrl.playbackState?.lastPositionUpdateTime ?: -1L
                        runCatching { ctrl.transportControls.seekTo(target) }
                        _state.update { it.copy(positionMs = target) }
                    }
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
        val targetMs = positionMs.coerceAtLeast(0L)
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (cfg.playerSource == "local") {
                    if (!localPrepared) return@launch
                    val mp = localPlayer ?: return@launch
                    val dur = runCatching { mp.duration }.getOrDefault(0)
                    val clamped = if (dur > 0) targetMs.toInt().coerceIn(0, dur) else targetMs.toInt()
                    runCatching { mp.seekTo(clamped) }
                    updateLocalStateLocked(cfg)
                } else {
                    val ctrl = pickSystemControllerLocked() ?: return@launch
                    val dur = (ctrl.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                        .coerceAtLeast(0L)
                    val clamped = if (dur > 0L) targetMs.coerceIn(0L, dur) else targetMs
                    pendingSeekPositionMs = clamped
                    pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + 1800L
                    pendingSeekLastUpdateTime = ctrl.playbackState?.lastPositionUpdateTime ?: -1L
                    runCatching { ctrl.transportControls.seekTo(clamped) }
                    _state.update { it.copy(positionMs = clamped) }
                }
            }
        }
    }

    fun setVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        scope.launch {
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (cfg.playerSource == "local") {
                    localVolume = clamped
                    localPlayer?.let { mp ->
                        runCatching { mp.setVolume(clamped, clamped) }
                    }
                } else {
                    val ctx = appContext ?: return@launch
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@launch
                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val target = (clamped * maxVol).roundToInt().coerceIn(0, maxVol)
                    runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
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
                    sleepTimerDeadlineMs = SystemClock.elapsedRealtime() + nextMin * 60_000L
                    _state.update { it.copy(sleepTimerRemainingSec = nextMin * 60) }
                    ensureSleepTimerJobLocked()
                }
            }
        }
    }

    private fun currentSleepRemainingSec(): Int {
        val deadline = sleepTimerDeadlineMs
        if (deadline <= 0L) return 0
        val remMs = deadline - SystemClock.elapsedRealtime()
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

    private fun readSystemVolumeLocked(ctx: Context): Float {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return _state.value.volume
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVol <= 0) return _state.value.volume
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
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
            _state.value = MediaPlayerState(
                sourceLabel = "Local",
                hasSession = false,
                volume = localVolume,
                sleepTimerRemainingSec = currentSleepRemainingSec()
            )
            return
        }
        val mp = MediaPlayer()
        val parsedUri = Uri.parse(uriStr)
        val loaded = runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(ctx, parsedUri)
            mp.isLooping = cfg.playerLoopLocal
            mp.setVolume(localVolume, localVolume)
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
            mp.setOnErrorListener { _, _, _ ->
                scope.launch {
                    synchronized(lock) {
                        releaseLocalLocked()
                        val currentCfg = lastConfig ?: return@launch
                        if (currentCfg.playerSource == "local") {
                            updateLocalStateLocked(currentCfg)
                        }
                    }
                }
                true
            }
            mp.prepare()
            true
        }.getOrDefault(false)

        if (loaded) {
            localPlayer = mp
            localPrepared = true
            localLoadedUri = uriStr
            localCoverBitmap = extractLocalCoverArt(ctx, parsedUri)
            updateLocalStateLocked(cfg)
        } else {
            runCatching { mp.release() }
            _state.value = MediaPlayerState(
                sourceLabel = "Local",
                hasSession = false,
                volume = localVolume,
                sleepTimerRemainingSec = currentSleepRemainingSec()
            )
        }
    }

    private fun extractLocalCoverArt(ctx: Context, uri: Uri): ImageBitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, uri)
            val pic = retriever.embeddedPicture ?: return null
            decodeSampledBitmap(pic, maxSize = 384)?.asImageBitmap()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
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
        localCoverBitmap = null
    }

    private fun scheduleQuickRefreshLocked() {
        scope.launch {
            delay(180L)
            synchronized(lock) {
                val cfg = lastConfig ?: return@launch
                if (isInForeground && cfg.playerEnabled && cfg.playerSource != "local") {
                    updateSystemStateLocked(cfg)
                }
            }
            delay(320L)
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
        val sleepSec = currentSleepRemainingSec()
        if (mp == null || !localPrepared) {
            _state.update {
                MediaPlayerState(
                    title = cfg.playerLocalName,
                    artist = "",
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    sourceLabel = "Local",
                    coverBitmap = localCoverBitmap,
                    hasSession = cfg.playerLocalPath.isNotBlank(),
                    needsPermission = false,
                    volume = localVolume,
                    sleepTimerRemainingSec = sleepSec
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
                coverBitmap = localCoverBitmap,
                hasSession = true,
                needsPermission = false,
                volume = localVolume,
                sleepTimerRemainingSec = sleepSec
            )
        }
    }

    private fun updateSystemStateLocked(cfg: AuroraVisualConfig) {
        val ctx = appContext ?: return
        val sleepSec = currentSleepRemainingSec()
        val sysVol = readSystemVolumeLocked(ctx)
        if (!hasNotificationAccess(ctx)) {
            clearPendingSeekLocked()
            _state.update {
                MediaPlayerState(
                    hasSession = false,
                    needsPermission = true,
                    volume = sysVol,
                    sleepTimerRemainingSec = sleepSec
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
                    needsPermission = false,
                    volume = sysVol,
                    sleepTimerRemainingSec = sleepSec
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

        val src = friendlyPackageName(ctrl.packageName)
        val hasMeta = title.isNotBlank() || artist.isNotBlank()
        val coverKey = "$title|$artist|$src"
        if (coverKey != activeCoverKey) {
            clearPendingSeekLocked()
            activeCoverKey = coverKey
        }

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

        val bmp = if (hasMeta) resolveSystemCoverLocked(ctx, ctrl, meta, coverKey) else null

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
                hasSession = hasMeta,
                needsPermission = false,
                volume = sysVol,
                sleepTimerRemainingSec = sleepSec
            )
        }
    }

    private fun safeCopyCoverBitmap(src: Bitmap): ImageBitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return runCatching {
            val maxDim = 384
            val scaled = if (src.width > maxDim || src.height > maxDim) {
                val scale = maxDim.toFloat() / maxOf(src.width, src.height).toFloat()
                val nw = (src.width * scale).roundToInt().coerceAtLeast(1)
                val nh = (src.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(src, nw, nh, true)
            } else {
                src.copy(Bitmap.Config.ARGB_8888, false)
            }
            scaled?.asImageBitmap()
        }.getOrNull()
    }

    private fun resolveSystemCoverLocked(
        ctx: Context,
        ctrl: MediaController,
        meta: MediaMetadata?,
        coverKey: String
    ): ImageBitmap? {
        coverCache[coverKey]?.let { return it }

        // 1. Inline bitmap from MediaMetadata (copied to prevent framework recycling crashes)
        val inlineBmp = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (inlineBmp != null && !inlineBmp.isRecycled) {
            val img = safeCopyCoverBitmap(inlineBmp)
            if (img != null) {
                coverCache[coverKey] = img
                return img
            }
        }

        // 2. Art URI from MediaMetadata (content://, file://, http://, https://)
        val artUri = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.takeIf { it.isNotBlank() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ART_URI)?.takeIf { it.isNotBlank() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)?.takeIf { it.isNotBlank() }

        if (artUri != null) {
            val requestKey = "$coverKey|$artUri"
            if (pendingAsyncCoverKey != requestKey) {
                pendingAsyncCoverKey = requestKey
                scope.launch(Dispatchers.IO) {
                    val decoded = loadArtFromUri(ctx, artUri)?.asImageBitmap()
                    synchronized(lock) {
                        if (decoded != null) {
                            coverCache[coverKey] = decoded
                            if (activeCoverKey == coverKey) {
                                _state.update { it.copy(coverBitmap = decoded) }
                            }
                        } else if (pendingAsyncCoverKey == requestKey) {
                            // Clear failed key so a later poll can retry after network/VPN settles
                            pendingAsyncCoverKey = ""
                        }
                    }
                }
            }
        }

        // 3. Fallback: active notification large icon for the same player package
        val notifBmp = AuroraMediaListenerService.findNotificationCover(ctx, ctrl.packageName)
        if (notifBmp != null && !notifBmp.isRecycled) {
            val img = safeCopyCoverBitmap(notifBmp)
            if (img != null) {
                coverCache[coverKey] = img
                return img
            }
        }

        return null
    }

    private fun loadArtFromUri(ctx: Context, rawUri: String): Bitmap? {
        return runCatching {
            val trimmed = rawUri.trim()
            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "AuroraProxy/1.0")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val bytes = conn.inputStream.use { readBoundedBytes(it, maxBytes = 4_500_000) }
                        ?: return@runCatching null
                    decodeSampledBitmap(bytes, maxSize = 384)
                } finally {
                    conn.disconnect()
                }
            } else {
                val uri = Uri.parse(trimmed)
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
                    readBoundedBytes(input, maxBytes = 4_500_000)
                } ?: return@runCatching null
                decodeSampledBitmap(bytes, maxSize = 384)
            }
        }.getOrNull()
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return if (total > 0) out.toByteArray() else null
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (w / sample > maxSize * 2 || h / sample > maxSize * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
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
        if (pkg.contains("tiktok") || pkg.contains("musically") || pkg.contains("trill") ||
            pkg.contains("instagram") || pkg.contains("vlc") || pkg.contains("mxtech") ||
            pkg.contains("netflix") || pkg.contains("twitch") || pkg.contains("kinopoisk") ||
            pkg.contains("rutube") || pkg.contains("vkvideo") ||
            pkg == "com.google.android.youtube" || pkg == "com.google.android.apps.youtube.kids"
        ) {
            return false
        }
        val meta = ctrl.metadata
        if (meta != null) {
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().lowercase()
            val artist = (meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().lowercase()
            if (title.contains("tiktok") || artist.contains("tiktok") || artist == "youtube" || artist == "twitch") {
                return false
            }
            val isBrowser = pkg.contains("chrome") || pkg.contains("firefox") || pkg.contains("mozilla") ||
                pkg.contains("opera") || pkg.contains("edge") || pkg.contains("brave") ||
                pkg.contains("vivaldi") || pkg.contains("yandex.browser") || pkg.contains("sbrowser")
            if (isBrowser) {
                if (title.contains(" - youtube") && !title.contains("youtube music")) return false
                val key = "$pkg|$title|$artist"
                if (key == lastBrowserSessionKey) {
                    if (!lastBrowserIsMusic) return false
                } else {
                    val bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                        ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                    val isMusic = if (bmp != null && !bmp.isRecycled && bmp.height > 0) {
                        val ratio = bmp.width.toFloat() / bmp.height.toFloat()
                        ratio in 0.82f..1.22f
                    } else {
                        true
                    }
                    lastBrowserSessionKey = key
                    lastBrowserIsMusic = isMusic
                    if (!isMusic) return false
                }
            }
        }
        return true
    }

    private fun pickSystemControllerLocked(): MediaController? {
        val ctx = appContext ?: return null
        val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val component = ComponentName(ctx, AuroraMediaListenerService::class.java)
        val sessions = runCatching { msm.getActiveSessions(component) }.getOrDefault(emptyList())
        if (sessions.isEmpty()) return null
        val musicSessions = sessions.filter { isMusicSession(it) }
        if (musicSessions.isEmpty()) return null

        return musicSessions.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING && hasMetadata(it)
        }
            ?: musicSessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: musicSessions.firstOrNull { hasMetadata(it) }
            ?: musicSessions.firstOrNull()
    }

    private fun friendlyPackageName(pkg: String): String {
        val p = pkg.lowercase()
        return when {
            p.contains("spotify") -> "Spotify"
            p.contains("yandex") && p.contains("music") -> "Yandex Music"
            p.contains("soundcloud") -> "SoundCloud"
            p.contains("youtube") && p.contains("music") -> "YT Music"
            p.contains("youtube") -> "YouTube"
            p.contains("vk") -> "VK Music"
            p.contains("apple") -> "Apple Music"
            p.contains("telegram") -> "Telegram"
            p.contains("chrome") -> "Chrome"
            p.contains("firefox") -> "Firefox"
            p.contains("aimp") -> "AIMP"
            p.contains("poweramp") -> "Poweramp"
            else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "Music" }
        }
    }
}
