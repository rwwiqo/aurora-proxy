package com.aurora.proxy.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdateConfig {
    const val UPDATE_FEED_URL = "https://api.github.com/repos/rwwiqo/aurora-proxy/releases/latest"
    const val RELEASES_URL = "https://github.com/rwwiqo/aurora-proxy/releases"
    const val SUPPORT_EMAIL = "rwwiqo@gmail.com"
}
@Immutable
data class AppReleaseInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)
sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: AppReleaseInfo) : UpdateStatus
    data class Downloading(val release: AppReleaseInfo, val progress: Float) : UpdateStatus
    data class NeedsInstallPermission(val release: AppReleaseInfo, val apkFile: File) : UpdateStatus
    data class ReadyToInstall(val release: AppReleaseInfo, val apkFile: File) : UpdateStatus
    data class Error(val message: String) : UpdateStatus
}

@Immutable
data class UpdateUiState(
    val currentVersionName: String = "1.1.1",
    val currentVersionCode: Long = 12L,
    val status: UpdateStatus = UpdateStatus.Idle,
    val availableRelease: AppReleaseInfo? = null,
    val bannerDismissed: Boolean = false,
    val showUpdateDialog: Boolean = false
)

object AppUpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private var initialized = false

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val (name, code) = readInstalledVersion(context)
        _state.update {
            it.copy(currentVersionName = name, currentVersionCode = code)
        }
    }

    fun checkForUpdates(context: Context, manual: Boolean) {
        init(context)
        val appContext = context.applicationContext
        val current = _state.value
        if (current.status is UpdateStatus.Checking || current.status is UpdateStatus.Downloading) {
            return
        }

        if (manual) {
            _state.update { it.copy(status = UpdateStatus.Checking) }
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            val result = runCatching { fetchLatestRelease(AppUpdateConfig.UPDATE_FEED_URL) }
            result.onSuccess { remote ->
                val installed = _state.value
                val isNewer = isRemoteNewer(
                    remoteCode = remote.versionCode,
                    remoteName = remote.versionName,
                    localCode = installed.currentVersionCode,
                    localName = installed.currentVersionName
                )
                if (isNewer && remote.apkUrl.isNotBlank()) {
                    _state.update {
                        it.copy(
                            status = UpdateStatus.Available(remote),
                            availableRelease = remote,
                            bannerDismissed = false,
                            showUpdateDialog = manual
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            status = if (manual) UpdateStatus.UpToDate else UpdateStatus.Idle,
                            availableRelease = null
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (manual) {
                    val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Не удалось проверить обновления"
                    _state.update { it.copy(status = UpdateStatus.Error(msg)) }
                }
            }
        }
    }

    fun openUpdateDialog() {
        if (_state.value.availableRelease != null) {
            _state.update { it.copy(showUpdateDialog = true) }
        }
    }

    fun dismissUpdateDialog() {
        _state.update { it.copy(showUpdateDialog = false) }
    }

    fun dismissBanner() {
        _state.update { it.copy(bannerDismissed = true) }
    }

    fun startDownloadAndInstall(context: Context) {
        val appContext = context.applicationContext
        val currentState = _state.value

        val existingReady = when (val st = currentState.status) {
            is UpdateStatus.NeedsInstallPermission -> st.release to st.apkFile
            is UpdateStatus.ReadyToInstall -> st.release to st.apkFile
            else -> null
        }
        if (existingReady != null && existingReady.second.exists() && existingReady.second.length() > 0L) {
            scope.launch {
                launchInstallerOrAskPermission(appContext, existingReady.first, existingReady.second)
            }
            return
        }

        val release = currentState.availableRelease ?: return
        if (currentState.status is UpdateStatus.Downloading) return

        _state.update {
            it.copy(
                status = UpdateStatus.Downloading(release, 0f),
                showUpdateDialog = true
            )
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            val downloadResult = runCatching {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                // Clean old cached APKs so stale versions are never reused
                updatesDir.listFiles()?.forEach { old -> runCatching { old.delete() } }
                val targetFile = File(updatesDir, "aurora-proxy-${release.versionName}.apk")
                val partFile = File(updatesDir, "aurora-proxy-${release.versionName}.apk.part")
                downloadFileWithProgress(release.apkUrl, partFile) { progress ->
                    _state.update {
                        it.copy(status = UpdateStatus.Downloading(release, progress))
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                targetFile
            }

            downloadResult.onSuccess { apkFile ->
                launchInstallerOrAskPermission(appContext, release, apkFile)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Ошибка загрузки обновления"
                _state.update { it.copy(status = UpdateStatus.Error(msg)) }
            }
        }
    }

    private suspend fun launchInstallerOrAskPermission(
        appContext: Context,
        release: AppReleaseInfo,
        apkFile: File
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) {
            _state.update {
                it.copy(status = UpdateStatus.NeedsInstallPermission(release, apkFile))
            }
            withContext(Dispatchers.Main) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${appContext.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { appContext.startActivity(intent) }
            }
            return
        }

        _state.update {
            it.copy(status = UpdateStatus.ReadyToInstall(release, apkFile))
        }

        // Prefer Android PackageInstaller.Session so installation happens in-app
        // without kicking the user out to an external file installer
        val sessionResult = runCatching {
            installViaPackageInstaller(appContext, apkFile)
        }
        if (sessionResult.isFailure) {
            withContext(Dispatchers.Main) {
                val contentUri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { appContext.startActivity(installIntent) }
                    .onFailure { err ->
                        _state.update {
                            it.copy(status = UpdateStatus.Error(err.localizedMessage ?: "Не удалось открыть установщик"))
                        }
                    }
            }
        }
    }

    private fun installViaPackageInstaller(appContext: Context, apkFile: File) {
        val installer = appContext.packageManager.packageInstaller
        val params = android.content.pm.PackageInstaller.SessionParams(
            android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL
        ).apply {
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            java.io.BufferedInputStream(apkFile.inputStream(), 128 * 1024).use { input ->
                session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                    session.fsync(output)
                }
            }
            val callbackIntent = Intent(appContext, UpdateInstallReceiver::class.java).apply {
                action = ACTION_INSTALL_COMMIT
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
            } else {
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = android.app.PendingIntent.getBroadcast(
                appContext,
                sessionId,
                callbackIntent,
                flags
            )
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            runCatching { session.abandon() }
            throw t
        } finally {
            runCatching { session.close() }
        }
    }

    internal const val ACTION_INSTALL_COMMIT = "com.aurora.proxy.action.INSTALL_COMMIT"

    internal fun onInstallError(message: String) {
        _state.update { it.copy(status = UpdateStatus.Error(message)) }
    }

    private fun cleanMarkdown(raw: String): String =
        raw.lines()
            .map { line ->
                line.trim()
                    .replace(Regex("^#{1,6}\\s*"), "")
                    .replace("**", "")
                    .replace("`", "")
                    .replace(Regex("^-\\s+"), "• ")
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")

    private fun readInstalledVersion(context: Context): Pair<String, Long> {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val versionName = info.versionName ?: "1.1.1"
            val versionCode = PackageInfoCompat.getLongVersionCode(info)
            versionName to versionCode
        }.getOrElse { "1.1.1" to 12L }
    }

    private fun fetchLatestRelease(feedUrl: String): AppReleaseInfo {
        val rawJson = httpGetText(feedUrl)
        val obj = JSONObject(rawJson)

        if (obj.has("apkUrl") || obj.has("apk_url")) {
            val versionName = obj.optString("versionName", obj.optString("version_name", ""))
                .trim()
                .removePrefix("v")
                .removePrefix("V")
            val versionCode = obj.optLong("versionCode", obj.optLong("version_code", 0L))
            val apkUrl = obj.optString("apkUrl", obj.optString("apk_url", "")).trim()
            val changelog = obj.optString("changelog", obj.optString("notes", "")).trim()
            return AppReleaseInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                changelog = changelog
            )
        }

        val tagName = obj.optString("tag_name", "").trim()
        val cleanVersion = tagName.removePrefix("v").removePrefix("V")
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets")
        var apkUrl = ""
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                    apkUrl = downloadUrl
                    break
                }
            }
        }
        return AppReleaseInfo(
            versionCode = 0L,
            versionName = cleanVersion,
            apkUrl = apkUrl,
            changelog = cleanMarkdown(body)
        )
    }

    private fun httpGetText(urlString: String): String {
        val conn = openFollowingRedirects(urlString, isBinary = false)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadFileWithProgress(
        urlString: String,
        target: File,
        onProgress: (Float) -> Unit
    ) {
        val conn = openFollowingRedirects(urlString, isBinary = true)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            var lastNotifyTime = 0L
            var lastReportedProgress = -1f
            java.io.BufferedInputStream(conn.inputStream, 128 * 1024).use { input ->
                java.io.BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val progress = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifyTime >= 120L || progress - lastReportedProgress >= 0.01f) {
                                lastNotifyTime = now
                                lastReportedProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded <= 0L) {
                throw IllegalStateException("Пустой файл обновления")
            }
            onProgress(1f)
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(initialUrl: String, isBinary: Boolean = false): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(8) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = if (isBinary) 45_000 else 20_000
                useCaches = false
                setRequestProperty("User-Agent", "AuroraProxy-Android")
                if (isBinary) {
                    setRequestProperty("Accept", "application/octet-stream, */*")
                    setRequestProperty("Accept-Encoding", "identity")
                } else {
                    setRequestProperty("Accept", "application/vnd.github+json, application/json")
                }
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Пустой редирект ($code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Слишком много редиректов")
    }

    private fun isRemoteNewer(
        remoteCode: Long,
        remoteName: String,
        localCode: Long,
        localName: String
    ): Boolean {
        if (remoteCode > 0L && remoteCode > localCode) return true
        if (remoteName.isBlank()) return false
        return compareSemVer(remoteName, localName) > 0
    }

    private fun compareSemVer(a: String, b: String): Int {
        val partsA = a.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val partsB = b.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
