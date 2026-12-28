package com.aurora.proxy.update

import androidx.compose.runtime.Immutable
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val currentVersionName: String = "1.0.0",
    val currentVersionCode: Long = 10L,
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

    fun init(@Suppress("UNUSED_PARAMETER") context: DesktopContext = DesktopContext.instance) {
        if (initialized) return
        initialized = true
        _state.update {
            it.copy(
                currentVersionName = "1.0.0",
                currentVersionCode = 10L
            )
        }
    }

    fun checkForUpdates(
        @Suppress("UNUSED_PARAMETER") context: DesktopContext = DesktopContext.instance,
        manual: Boolean = false
    ) {
        val silent = !manual
        init()
        val feedUrl = AppUpdateConfig.UPDATE_FEED_URL.trim()
        if (feedUrl.isBlank()) {
            if (!silent) {
                _state.update { it.copy(status = UpdateStatus.UpToDate) }
            }
            return
        }
        val currentStatus = _state.value.status
        if (currentStatus is UpdateStatus.Checking || currentStatus is UpdateStatus.Downloading) return

        _state.update { it.copy(status = UpdateStatus.Checking) }

        activeJob?.cancel()
        activeJob = scope.launch {
            val result = runCatching { fetchLatestRelease(feedUrl) }
            result.onSuccess { release ->
                val cur = _state.value
                val newer = isRemoteNewer(
                    remoteCode = release.versionCode,
                    remoteName = release.versionName,
                    localCode = cur.currentVersionCode,
                    localName = cur.currentVersionName
                )
                if (newer && release.apkUrl.isNotBlank()) {
                    _state.update {
                        it.copy(
                            status = UpdateStatus.Available(release),
                            availableRelease = release,
                            bannerDismissed = false
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            status = if (silent) UpdateStatus.Idle else UpdateStatus.UpToDate,
                            availableRelease = null
                        )
                    }
                }
            }.onFailure { err ->
                if (silent) {
                    _state.update { it.copy(status = UpdateStatus.Idle) }
                } else {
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

    fun startDownloadAndInstall(@Suppress("UNUSED_PARAMETER") context: DesktopContext = DesktopContext.instance) {
        val currentState = _state.value
        val existingReady = when (val st = currentState.status) {
            is UpdateStatus.NeedsInstallPermission -> st.release to st.apkFile
            is UpdateStatus.ReadyToInstall -> st.release to st.apkFile
            else -> null
        }
        if (existingReady != null && existingReady.second.exists() && existingReady.second.length() > 0L) {
            launchInstaller(existingReady.first, existingReady.second)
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
                val updatesDir = File(DesktopPlatform.dataDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { old -> runCatching { old.delete() } }
                val ext = when {
                    release.apkUrl.endsWith(".AppImage", ignoreCase = true) -> "AppImage"
                    release.apkUrl.endsWith(".deb", ignoreCase = true) -> "deb"
                    release.apkUrl.endsWith(".rpm", ignoreCase = true) -> "rpm"
                    release.apkUrl.endsWith(".msi", ignoreCase = true) -> "msi"
                    else -> "exe"
                }
                val targetFile = File(updatesDir, "aurora-proxy-${release.versionName}.$ext")
                val partFile = File(updatesDir, "aurora-proxy-${release.versionName}.$ext.part")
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

            downloadResult.onSuccess { installerFile ->
                launchInstaller(release, installerFile)
            }.onFailure { err ->
                val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Ошибка загрузки обновления"
                _state.update { it.copy(status = UpdateStatus.Error(msg)) }
            }
        }
    }

    private fun launchInstaller(release: AppReleaseInfo, installerFile: File) {
        _state.update { it.copy(status = UpdateStatus.ReadyToInstall(release, installerFile)) }
        runCatching {
            // Stop sing-box & system proxy so installer can cleanly replace all files without locks
            runCatching { com.aurora.proxy.vpn.AuroraVpnService.stopBlocking() }
            if (DesktopPlatform.isLinux) {
                if (installerFile.name.endsWith(".AppImage", ignoreCase = true)) {
                    installerFile.setExecutable(true)
                    ProcessBuilder(installerFile.absolutePath).start()
                } else {
                    DesktopPlatform.openUrl(installerFile.parentFile.toURI().toString())
                }
            } else if (installerFile.name.endsWith(".msi", ignoreCase = true)) {
                val currentPid = ProcessHandle.current().pid()
                val currentExe = ProcessHandle.current().info().command().orElse("")
                val appExePath = if (currentExe.endsWith("Aurora Proxy.exe", ignoreCase = true) && File(currentExe).exists()) {
                    currentExe
                } else {
                    val localAppData = System.getenv("LOCALAPPDATA") ?: ""
                    File(localAppData, "Aurora Proxy\\Aurora Proxy.exe").absolutePath
                }

                val msiEsc = installerFile.absolutePath.replace("'", "''")
                val exeEsc = appExePath.replace("'", "''")
                val scriptFile = File(installerFile.parentFile, "apply-update.ps1")
                val d = '$'
                val scriptContent = """
                    ${d}ErrorActionPreference = 'SilentlyContinue'
                    try { Wait-Process -Id $currentPid -Timeout 12 } catch {}
                    Start-Sleep -Milliseconds 300
                    ${d}p = Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/i', '$msiEsc', '/qn', '/norestart') -WindowStyle Hidden -PassThru -Wait
                    if (${d}p.ExitCode -ne 0) {
                        Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/i', '$msiEsc') -Wait
                    }
                    if (Test-Path '$exeEsc') {
                        Start-Process -FilePath '$exeEsc'
                    }
                    Remove-Item -LiteralPath ${d}MyInvocation.MyCommand.Path -Force
                """.trimIndent()
                scriptFile.writeText(scriptContent, Charsets.UTF_8)

                ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass",
                    "-File", scriptFile.absolutePath
                ).start()
            } else {
                ProcessBuilder(installerFile.absolutePath).start()
            }
            scope.launch {
                kotlinx.coroutines.delay(250)
                kotlin.system.exitProcess(0)
            }
        }.onFailure { err ->
            _state.update {
                it.copy(status = UpdateStatus.Error(err.localizedMessage ?: "Не удалось открыть установщик"))
            }
        }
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

    private fun fetchLatestRelease(feedUrl: String): AppReleaseInfo {
        val rawJson = httpGetText(feedUrl)
        val obj = JSONObject(rawJson)

        if (obj.has("apkUrl") || obj.has("apk_url") || obj.has("windowsUrl")) {
            val versionName = obj.optString("versionName", obj.optString("version_name", ""))
                .trim().removePrefix("v").removePrefix("V")
            val versionCode = obj.optLong("versionCode", obj.optLong("version_code", 0L))
            val url = obj.optString("windowsUrl", obj.optString("apkUrl", obj.optString("apk_url", ""))).trim()
            val changelog = obj.optString("changelog", obj.optString("notes", "")).trim()
            return AppReleaseInfo(versionCode, versionName, url, changelog)
        }

        val tagName = obj.optString("tag_name", "").trim()
        val cleanVersion = tagName.removePrefix("v").removePrefix("V")
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets")
        var installerUrl = ""
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                val matches = if (DesktopPlatform.isLinux) {
                    name.endsWith(".AppImage", ignoreCase = true) || name.endsWith(".deb", ignoreCase = true)
                } else {
                    name.endsWith(".exe", ignoreCase = true) || name.endsWith(".msi", ignoreCase = true)
                }
                if (matches && downloadUrl.isNotBlank()) {
                    installerUrl = downloadUrl
                    break
                }
            }
        }
        return AppReleaseInfo(
            versionCode = 0L,
            versionName = cleanVersion,
            apkUrl = installerUrl,
            changelog = cleanMarkdown(body)
        )
    }

    private fun httpGetText(urlString: String): String {
        val conn = openFollowingRedirects(urlString, isBinary = false)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFileWithProgress(urlString: String, target: File, onProgress: (Float) -> Unit) {
        val conn = openFollowingRedirects(urlString, isBinary = true)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            var lastNotifyTime = 0L
            var lastReportedProgress = -1f
            java.io.BufferedInputStream(conn.inputStream, 128 * 1024).use { input ->
                java.io.BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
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
            if (downloaded <= 0L) throw IllegalStateException("Пустой файл обновления")
            onProgress(1f)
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
                setRequestProperty("User-Agent", if (DesktopPlatform.isLinux) "AuroraProxy-Linux" else "AuroraProxy-Windows")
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
                if (location.isNullOrBlank()) throw IllegalStateException("Пустой редирект ($code)")
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Слишком много редиректов")
    }

    private fun isRemoteNewer(remoteCode: Long, remoteName: String, localCode: Long, localName: String): Boolean {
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
