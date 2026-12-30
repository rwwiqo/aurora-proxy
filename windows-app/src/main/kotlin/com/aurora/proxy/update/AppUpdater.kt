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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.TimeUnit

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

    private const val FALLBACK_STATUS_FILE = "last-update-fallback.txt"
    private val LINUX_BINARY_NAMES = listOf("aurora-proxy", "Aurora Proxy")

    fun init(@Suppress("UNUSED_PARAMETER") context: DesktopContext = DesktopContext.instance) {
        if (initialized) return
        initialized = true
        val pendingFallback = readAndClearPendingFallbackMessage()
        _state.update {
            it.copy(
                currentVersionName = "1.1.1",
                currentVersionCode = 12L,
                status = if (pendingFallback != null) UpdateStatus.Error(pendingFallback) else it.status
            )
        }
        if (pendingFallback != null) {
            DesktopPlatform.showToast(pendingFallback)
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
                        ?: localized("Не удалось проверить обновления", "Failed to check for updates")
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
            activeJob?.cancel()
            activeJob = scope.launch {
                launchInstaller(existingReady.first, existingReady.second)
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
                val updatesDir = File(DesktopPlatform.dataDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { old -> runCatching { old.deleteRecursively() } }
                val ext = resolveAssetExtension(release.apkUrl)
                val targetFile = File(updatesDir, "aurora-proxy-${release.versionName}.$ext")
                val partFile = File(updatesDir, "aurora-proxy-${release.versionName}.$ext.part")
                try {
                    downloadFileWithProgress(release.apkUrl, partFile) { progress ->
                        _state.update {
                            it.copy(status = UpdateStatus.Downloading(release, progress))
                        }
                    }
                    moveFileAtomically(partFile, targetFile)
                } catch (e: Throwable) {
                    runCatching { partFile.delete() }
                    throw e
                }
                targetFile
            }

            downloadResult.onSuccess { installerFile ->
                launchInstaller(release, installerFile)
            }.onFailure { err ->
                val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: localized("Ошибка загрузки обновления", "Failed to download update")
                _state.update { it.copy(status = UpdateStatus.Error(msg)) }
            }
        }
    }

    private fun resolveAssetExtension(url: String): String {
        val cleanPath = url.substringBefore('?').substringBefore('#')
        return when {
            cleanPath.endsWith(".tar.gz", ignoreCase = true) -> "tar.gz"
            cleanPath.endsWith(".tgz", ignoreCase = true) -> "tar.gz"
            cleanPath.endsWith(".AppImage", ignoreCase = true) -> "AppImage"
            cleanPath.endsWith(".deb", ignoreCase = true) -> "deb"
            cleanPath.endsWith(".rpm", ignoreCase = true) -> "rpm"
            cleanPath.endsWith(".msi", ignoreCase = true) -> "msi"
            DesktopPlatform.isLinux -> "tar.gz"
            else -> "exe"
        }
    }

    private fun moveFileAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            try {
                Files.move(
                    source.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                if (target.exists()) target.delete()
                if (!source.renameTo(target)) {
                    source.copyTo(target, overwrite = true)
                    source.delete()
                }
            }
        }
    }

    private fun launchInstaller(release: AppReleaseInfo, installerFile: File) {
        _state.update { it.copy(status = UpdateStatus.ReadyToInstall(release, installerFile)) }
        runCatching {
            if (DesktopPlatform.isLinux) {
                launchLinuxInstaller(installerFile)
                return
            }

            // Stop sing-box & system proxy so installer can cleanly replace all files without locks
            runCatching { com.aurora.proxy.vpn.AuroraVpnService.stopBlocking() }
            if (installerFile.name.endsWith(".msi", ignoreCase = true)) {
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
                it.copy(
                    status = UpdateStatus.Error(
                        err.localizedMessage ?: localized("Не удалось открыть установщик", "Failed to launch installer")
                    )
                )
            }
        }
    }

    private data class LinuxInstallLocation(
        val installDir: File,
        val currentBinary: File
    )

    private data class ExtractedLinuxApp(
        val payloadRoot: File,
        val binaryFile: File
    )

    private fun launchLinuxInstaller(installerFile: File) {
        val lowerName = installerFile.name.lowercase(Locale.ROOT)
        when {
            lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") -> {
                launchLinuxTarGzUpdate(installerFile)
            }
            lowerName.endsWith(".appimage") -> {
                val runningAppImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)
                if (runningAppImage != null && runningAppImage.isFile && runningAppImage.parentFile?.let(::isDirectoryWritable) == true) {
                    runCatching { com.aurora.proxy.platform.DesktopTray.stopLinuxNative() }
                    runCatching { com.aurora.proxy.vpn.AuroraVpnService.stopBlocking() }
                    installerFile.setExecutable(true, false)
                    val updatesDir = installerFile.parentFile ?: File(DesktopPlatform.dataDir, "updates").apply { mkdirs() }
                    val scriptFile = File(updatesDir, "apply-appimage-update.sh")
                    val currentPid = ProcessHandle.current().pid()
                    val d = '$'
                    scriptFile.writeText(
                        """
                        #!/bin/sh
                        PID=$currentPid
                        SRC=${shQuote(installerFile.absolutePath)}
                        DST=${shQuote(runningAppImage.absolutePath)}
                        SELF=${shQuote(scriptFile.absolutePath)}
                        i=0
                        while [ "${d}i" -lt 60 ]; do
                            if ! kill -0 "${d}PID" 2>/dev/null; then break; fi
                            sleep 0.25
                            i=${d}((i + 1))
                        done
                        sleep 0.3
                        if cp -f "${d}SRC" "${d}DST.new" && chmod +x "${d}DST.new" && mv -f "${d}DST.new" "${d}DST"; then
                            rm -f "${d}SRC" "${d}SELF"
                            nohup "${d}DST" >/dev/null 2>&1 &
                        else
                            rm -f "${d}DST.new" "${d}SELF"
                            nohup "${d}DST" >/dev/null 2>&1 &
                        fi
                        """.trimIndent() + "\n",
                        Charsets.UTF_8
                    )
                    scriptFile.setExecutable(true, false)
                    launchDetachedLinuxScript(scriptFile, updatesDir)
                    scope.launch {
                        kotlinx.coroutines.delay(250)
                        kotlin.system.exitProcess(0)
                    }
                } else {
                    installerFile.setExecutable(true, false)
                    fallbackOpenLinuxUpdateFolder(
                        installerFile = installerFile,
                        message = localized(
                            "AppImage скачан. Запустите его или замените текущий файл из открытой папки.",
                            "AppImage downloaded. Run it or replace your existing file from the opened folder."
                        )
                    )
                }
            }
            else -> {
                fallbackOpenLinuxUpdateFolder(
                    installerFile = installerFile,
                    message = localized(
                        "Обновление скачано. Установите пакет вручную из открытой папки.",
                        "Update downloaded. Install the package manually from the opened folder."
                    )
                )
            }
        }
    }

    private fun launchLinuxTarGzUpdate(archiveFile: File) {
        val installLocation = detectLinuxInstallDir()
        if (installLocation == null) {
            fallbackOpenLinuxUpdateFolder(
                installerFile = archiveFile,
                message = localized(
                    "Не удалось определить каталог установки Aurora Proxy. Архив скачан — распакуйте его вручную.",
                    "Could not detect Aurora Proxy install directory. Archive downloaded — extract it manually."
                )
            )
            return
        }

        if (isManagedByPacman(installLocation.installDir, installLocation.currentBinary)) {
            fallbackOpenLinuxUpdateFolder(
                installerFile = archiveFile,
                message = localized(
                    "Aurora Proxy установлен через pacman. Обновите пакет через pacman/AUR или используйте скачанный архив.",
                    "Aurora Proxy is managed by pacman. Update via pacman/AUR or use the downloaded archive."
                )
            )
            return
        }

        val writable = isDirectoryWritable(installLocation.installDir)
        if (!writable && findExecutableInPath("pkexec") == null) {
            fallbackOpenLinuxUpdateFolder(
                installerFile = archiveFile,
                message = localized(
                    "Каталог ${installLocation.installDir.absolutePath} требует прав root, но pkexec не найден. Обновите вручную из скачанного архива.",
                    "Directory ${installLocation.installDir.absolutePath} requires root permissions, but pkexec was not found. Update manually from the downloaded archive."
                )
            )
            return
        }

        val updatesDir = archiveFile.parentFile ?: File(DesktopPlatform.dataDir, "updates").apply { mkdirs() }
        val extractDir = File(updatesDir, "extracted-${System.currentTimeMillis()}").apply { mkdirs() }

        val extractError = extractTarGz(archiveFile, extractDir)
        if (extractError != null) {
            runCatching { extractDir.deleteRecursively() }
            fallbackOpenLinuxUpdateFolder(
                installerFile = archiveFile,
                message = localized(
                    "Не удалось распаковать архив обновления ($extractError). Откройте папку со скачанным файлом.",
                    "Failed to extract update archive ($extractError). Open the folder with the downloaded file."
                )
            )
            return
        }

        val extractedApp = findExtractedLinuxApp(extractDir)
        if (extractedApp == null) {
            runCatching { extractDir.deleteRecursively() }
            fallbackOpenLinuxUpdateFolder(
                installerFile = archiveFile,
                message = localized(
                    "В архиве не найден исполняемый файл Aurora Proxy. Проверьте скачанный архив вручную.",
                    "Aurora Proxy executable was not found in the archive. Please inspect the downloaded archive manually."
                )
            )
            return
        }

        extractedApp.binaryFile.setExecutable(true)

        // Stop tray, sing-box & system proxy cleanly before replacing files and exiting
        runCatching { com.aurora.proxy.platform.DesktopTray.stopLinuxNative() }
        runCatching { com.aurora.proxy.vpn.AuroraVpnService.stopBlocking() }

        val currentPid = ProcessHandle.current().pid()
        val newLaunchBinary = File(File(installLocation.installDir, "bin"), extractedApp.binaryFile.name)
        val fallbackFile = File(updatesDir, FALLBACK_STATUS_FILE)
        val fallbackMessage = localized(
            "Автоматическое обновление отменено или не удалось. Используйте скачанный архив в открытой папке.",
            "Automatic update was cancelled or failed. Use the downloaded archive in the opened folder."
        )

        val scriptFile = generateLinuxUpdaterScript(
            updatesDir = updatesDir,
            extractDir = extractDir,
            payloadRoot = extractedApp.payloadRoot,
            installDir = installLocation.installDir,
            newLaunchBinary = newLaunchBinary,
            oldLaunchBinary = installLocation.currentBinary,
            currentPid = currentPid,
            needsElevation = !writable,
            fallbackFile = fallbackFile,
            fallbackMessage = fallbackMessage
        )

        launchDetachedLinuxScript(scriptFile, updatesDir)

        scope.launch {
            kotlinx.coroutines.delay(250)
            kotlin.system.exitProcess(0)
        }
    }

    private fun detectLinuxInstallDir(): LinuxInstallLocation? {
        val candidates = LinkedHashSet<File>()

        // 1. jpackage bundled runtime: <installDir>/lib/runtime
        val javaHome = System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let(::File)
        if (javaHome != null && javaHome.name == "runtime" && javaHome.parentFile?.name == "lib") {
            javaHome.parentFile?.parentFile?.let { candidates.add(it) }
        }

        // 2. jpackage app JAR location: <installDir>/lib/app/*.jar
        runCatching {
            val codeLoc = AppUpdateManager::class.java.protectionDomain?.codeSource?.location?.toURI()
            if (codeLoc != null) {
                val jarFile = File(codeLoc)
                val appDir = if (jarFile.isFile) jarFile.parentFile else jarFile
                if (appDir?.name == "app" && appDir.parentFile?.name == "lib") {
                    appDir.parentFile?.parentFile?.let { candidates.add(it) }
                }
            }
        }

        // 3. Running process executable: <installDir>/bin/<binary>
        val procPaths = buildList {
            runCatching { File("/proc/self/exe").canonicalFile }.getOrNull()?.let { add(it) }
            ProcessHandle.current().info().command().orElse("")
                .takeIf { it.isNotBlank() }
                ?.let { add(File(it)) }
        }
        for (exe in procPaths) {
            if (exe.parentFile?.name == "bin") {
                val root = exe.parentFile?.parentFile
                if (root != null && !isSystemRootPrefix(root)) {
                    candidates.add(root)
                }
            }
        }

        // 4. Standard system install location (/opt/aurora-proxy), e.g. launched via /usr/bin/aurora-proxy
        val optDir = File("/opt/aurora-proxy")
        if (optDir.isDirectory) {
            candidates.add(optDir)
        }

        for (dir in candidates) {
            val canonicalDir = runCatching { dir.canonicalFile }.getOrElse { dir }
            if (isSystemRootPrefix(canonicalDir)) continue
            val binary = findLinuxBinaryInInstallDir(canonicalDir)
            if (binary != null && File(canonicalDir, "lib").isDirectory) {
                return LinuxInstallLocation(canonicalDir, binary)
            }
        }
        return null
    }

    private fun isSystemRootPrefix(dir: File): Boolean {
        val path = dir.absolutePath.trimEnd('/')
        return path.isEmpty() || path == "/" || path == "/usr" || path == "/usr/local" || path == "/bin"
    }

    private fun findLinuxBinaryInInstallDir(dir: File): File? {
        val binDir = File(dir, "bin")
        if (!binDir.isDirectory) return null
        for (name in LINUX_BINARY_NAMES) {
            val f = File(binDir, name)
            if (f.isFile && f.length() > 0L) return f
        }
        return null
    }

    private fun isManagedByPacman(installDir: File, binaryFile: File): Boolean {
        val pacman = findExecutableInPath("pacman") ?: return false
        val targets = buildList {
            add(binaryFile.absolutePath)
            add(installDir.absolutePath)
            if (installDir.absolutePath == "/opt/aurora-proxy") {
                add("/usr/bin/aurora-proxy")
            }
        }
        for (target in targets) {
            val owned = runCatching {
                val proc = ProcessBuilder(pacman, "-Qo", target)
                    .redirectErrorStream(true)
                    .start()
                val finished = proc.waitFor(3, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    false
                } else {
                    proc.exitValue() == 0
                }
            }.getOrDefault(false)
            if (owned) return true
        }
        return false
    }

    private fun isDirectoryWritable(dir: File): Boolean {
        if (!dir.isDirectory || !Files.isWritable(dir.toPath())) return false
        return runCatching {
            val probe = File(dir, ".aurora-write-probe-${ProcessHandle.current().pid()}")
            val created = probe.createNewFile()
            if (created) probe.delete()
            created
        }.getOrDefault(false)
    }

    private fun extractTarGz(archiveFile: File, targetDir: File): String? {
        return runCatching {
            val proc = ProcessBuilder("tar", "-xzf", archiveFile.absolutePath, "-C", targetDir.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
            val finished = proc.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching "tar timeout"
            }
            if (proc.exitValue() != 0) {
                return@runCatching output.lineSequence().firstOrNull()?.take(160) ?: "exit ${proc.exitValue()}"
            }
            null
        }.getOrElse { err ->
            err.localizedMessage ?: "tar failed"
        }
    }

    private fun findExtractedLinuxApp(extractDir: File): ExtractedLinuxApp? {
        findLinuxBinaryInInstallDir(extractDir)?.let { bin ->
            return ExtractedLinuxApp(extractDir, bin)
        }
        val children = extractDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        for (child in children) {
            findLinuxBinaryInInstallDir(child)?.let { bin ->
                return ExtractedLinuxApp(child, bin)
            }
        }
        return null
    }

    private fun buildLinuxSwapBody(srcVar: String, dstVar: String, launchBinVar: String): String = """
        BACKUP="${dstVar}/.aurora-update-backup-${'$'}${'$'}"
        rm -rf "${'$'}BACKUP"
        mkdir -p "${'$'}BACKUP"

        for entry in "${srcVar}"/*; do
            [ -e "${'$'}entry" ] || continue
            name="${'$'}(basename "${'$'}entry")"
            if [ -e "${dstVar}/${'$'}name" ]; then
                mv "${dstVar}/${'$'}name" "${'$'}BACKUP/${'$'}name"
            fi
        done

        if cp -a "${srcVar}/." "${dstVar}/"; then
            chmod +x "${launchBinVar}" 2>/dev/null || true
            rm -rf "${'$'}BACKUP"
        else
            for entry in "${'$'}BACKUP"/*; do
                [ -e "${'$'}entry" ] || continue
                name="${'$'}(basename "${'$'}entry")"
                rm -rf "${dstVar}/${'$'}name"
                mv "${'$'}BACKUP/${'$'}name" "${dstVar}/${'$'}name"
            done
            rm -rf "${'$'}BACKUP"
            exit 1
        fi
    """.trimIndent()

    private fun generateLinuxUpdaterScript(
        updatesDir: File,
        extractDir: File,
        payloadRoot: File,
        installDir: File,
        newLaunchBinary: File,
        oldLaunchBinary: File,
        currentPid: Long,
        needsElevation: Boolean,
        fallbackFile: File,
        fallbackMessage: String
    ): File {
        val scriptFile = File(updatesDir, "apply-update.sh")
        val privScriptFile = File(updatesDir, "apply-update-root.sh")
        val d = '$'

        val applyStep = if (needsElevation) {
            val privContent = buildString {
                appendLine("#!/bin/sh")
                appendLine("set -eu")
                appendLine("SRC=${shQuote(payloadRoot.absolutePath)}")
                appendLine("DST=${shQuote(installDir.absolutePath)}")
                appendLine("LAUNCH_BIN=${shQuote(newLaunchBinary.absolutePath)}")
                appendLine(buildLinuxSwapBody("${d}SRC", "${d}DST", "${d}LAUNCH_BIN"))
            }
            privScriptFile.writeText(privContent, Charsets.UTF_8)
            privScriptFile.setExecutable(true, false)
            """
                if pkexec /bin/sh ${shQuote(privScriptFile.absolutePath)}; then
                    UPDATE_OK=1
                else
                    UPDATE_OK=0
                fi
                rm -f ${shQuote(privScriptFile.absolutePath)}
            """.trimIndent()
        } else {
            """
                if (
                    set -eu
                    ${buildLinuxSwapBody("${d}SRC", "${d}DST", "${d}LAUNCH_BIN").replace("\n", "\n                    ")}
                ); then
                    UPDATE_OK=1
                else
                    UPDATE_OK=0
                fi
            """.trimIndent()
        }

        val applyStepIndented = applyStep.replace("\n", "\n            ")

        val scriptContent = """
            #!/bin/sh
            PID=$currentPid
            SRC=${shQuote(payloadRoot.absolutePath)}
            DST=${shQuote(installDir.absolutePath)}
            LAUNCH_BIN=${shQuote(newLaunchBinary.absolutePath)}
            OLD_BIN=${shQuote(oldLaunchBinary.absolutePath)}
            EXTRACT_DIR=${shQuote(extractDir.absolutePath)}
            UPDATES_DIR=${shQuote(updatesDir.absolutePath)}
            FALLBACK_FILE=${shQuote(fallbackFile.absolutePath)}
            FALLBACK_MSG=${shQuote(fallbackMessage)}
            SELF_SCRIPT=${shQuote(scriptFile.absolutePath)}

            # Wait for current Aurora Proxy JVM to exit (up to ~15s)
            i=0
            while [ "${d}i" -lt 60 ]; do
                if ! kill -0 "${d}PID" 2>/dev/null; then
                    break
                fi
                sleep 0.25
                i=${d}((i + 1))
            done
            sleep 0.3

            UPDATE_OK=0
            $applyStepIndented

            rm -rf "${d}EXTRACT_DIR"

            if [ "${d}UPDATE_OK" -eq 1 ]; then
                rm -f "${d}FALLBACK_FILE"
                rm -f "${d}SELF_SCRIPT"
                if [ -x "${d}LAUNCH_BIN" ]; then
                    nohup "${d}LAUNCH_BIN" >/dev/null 2>&1 &
                elif [ -x "${d}OLD_BIN" ]; then
                    nohup "${d}OLD_BIN" >/dev/null 2>&1 &
                fi
            else
                printf '%s\n' "${d}FALLBACK_MSG" > "${d}FALLBACK_FILE" 2>/dev/null || true
                if command -v notify-send >/dev/null 2>&1; then
                    notify-send "Aurora Proxy" "${d}FALLBACK_MSG" 2>/dev/null || true
                fi
                if command -v xdg-open >/dev/null 2>&1; then
                    nohup xdg-open "${d}UPDATES_DIR" >/dev/null 2>&1 &
                fi
                rm -f "${d}SELF_SCRIPT"
                if [ -x "${d}OLD_BIN" ]; then
                    nohup "${d}OLD_BIN" >/dev/null 2>&1 &
                fi
            fi
        """.trimIndent() + "\n"

        scriptFile.writeText(scriptContent, Charsets.UTF_8)
        scriptFile.setExecutable(true, false)
        return scriptFile
    }

    private fun launchDetachedLinuxScript(scriptFile: File, workingDir: File) {
        val devNull = File("/dev/null")
        val cmd = if (findExecutableInPath("setsid") != null) {
            listOf("setsid", "/bin/sh", scriptFile.absolutePath)
        } else if (findExecutableInPath("nohup") != null) {
            listOf("nohup", "/bin/sh", scriptFile.absolutePath)
        } else {
            listOf("/bin/sh", scriptFile.absolutePath)
        }
        ProcessBuilder(cmd)
            .directory(workingDir)
            .redirectInput(ProcessBuilder.Redirect.from(devNull))
            .redirectOutput(ProcessBuilder.Redirect.to(devNull))
            .redirectError(ProcessBuilder.Redirect.to(devNull))
            .start()
    }

    private fun fallbackOpenLinuxUpdateFolder(installerFile: File, message: String) {
        val folderUri = installerFile.parentFile?.toURI()?.toString() ?: AppUpdateConfig.RELEASES_URL
        val opened = DesktopPlatform.openUrl(folderUri)
        if (!opened) {
            DesktopPlatform.openUrl(AppUpdateConfig.RELEASES_URL)
        }
        DesktopPlatform.showToast(message)
        _state.update { it.copy(status = UpdateStatus.Error(message)) }
    }

    private fun readAndClearPendingFallbackMessage(): String? {
        if (!DesktopPlatform.isLinux) return null
        val file = File(File(DesktopPlatform.dataDir, "updates"), FALLBACK_STATUS_FILE)
        if (!file.isFile) return null
        return runCatching {
            val text = file.readText(Charsets.UTF_8).trim()
            file.delete()
            text.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun findExecutableInPath(name: String): String? {
        val pathEnv = System.getenv("PATH") ?: return null
        for (entry in pathEnv.split(File.pathSeparatorChar)) {
            if (entry.isBlank()) continue
            val candidate = File(entry, name)
            if (candidate.isFile && candidate.canExecute()) {
                return candidate.absolutePath
            }
        }
        return null
    }

    private fun shQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    private fun localized(ru: String, en: String): String =
        if (DesktopPlatform.isRussianLocale()) ru else en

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

        if (obj.has("apkUrl") || obj.has("apk_url") || obj.has("windowsUrl") || obj.has("linuxUrl")) {
            val versionName = obj.optString("versionName", obj.optString("version_name", ""))
                .trim().removePrefix("v").removePrefix("V")
            val versionCode = obj.optLong("versionCode", obj.optLong("version_code", 0L))
            val url = if (DesktopPlatform.isLinux) {
                obj.optString("linuxUrl", obj.optString("apkUrl", obj.optString("apk_url", ""))).trim()
            } else {
                obj.optString("windowsUrl", obj.optString("apkUrl", obj.optString("apk_url", ""))).trim()
            }
            val changelog = obj.optString("changelog", obj.optString("notes", "")).trim()
            return AppReleaseInfo(versionCode, versionName, url, changelog)
        }

        val tagName = obj.optString("tag_name", "").trim()
        val cleanVersion = tagName.removePrefix("v").removePrefix("V")
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets")
        val installerUrl = selectReleaseAssetUrl(assets)
        return AppReleaseInfo(
            versionCode = 0L,
            versionName = cleanVersion,
            apkUrl = installerUrl,
            changelog = cleanMarkdown(body)
        )
    }

    private fun selectReleaseAssetUrl(assets: org.json.JSONArray?): String {
        if (assets == null) return ""
        val hostArch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
        val isArm64 = hostArch.contains("aarch64") || hostArch.contains("arm64")

        var bestUrl = ""
        var bestScore = -1
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val lower = name.lowercase(Locale.ROOT)
            val downloadUrl = asset.optString("browser_download_url", "").trim()
            if (downloadUrl.isBlank()) continue

            val score = if (DesktopPlatform.isLinux) {
                val runningAppImage = !System.getenv("APPIMAGE").isNullOrBlank()
                val isTarGz = lower.endsWith(".tar.gz") || lower.endsWith(".tgz")
                val hasLinux = lower.contains("linux")
                val matchesArch = if (isArm64) {
                    lower.contains("arm64") || lower.contains("aarch64")
                } else {
                    lower.contains("x86_64") || lower.contains("amd64") || lower.contains("x64")
                }
                val mismatchesArch = if (isArm64) {
                    lower.contains("x86_64") || lower.contains("amd64") || lower.contains("x64")
                } else {
                    lower.contains("arm64") || lower.contains("aarch64")
                }
                when {
                    runningAppImage && lower.endsWith(".appimage") && matchesArch -> 110
                    runningAppImage && lower.endsWith(".appimage") && !mismatchesArch -> 105
                    isTarGz && hasLinux && matchesArch -> 100
                    isTarGz && hasLinux && !mismatchesArch -> 90
                    isTarGz && !mismatchesArch -> 80
                    lower.endsWith(".appimage") && !mismatchesArch -> 50
                    lower.endsWith(".deb") && !mismatchesArch -> 30
                    lower.endsWith(".rpm") && !mismatchesArch -> 20
                    else -> -1
                }
            } else {
                when {
                    lower.endsWith(".msi") -> 100
                    lower.endsWith(".exe") -> 80
                    else -> -1
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestUrl = downloadUrl
            }
        }
        return bestUrl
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
            if (downloaded <= 0L) {
                throw IllegalStateException(localized("Пустой файл обновления", "Downloaded update file is empty"))
            }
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
                if (location.isNullOrBlank()) {
                    throw IllegalStateException(localized("Пустой редирект ($code)", "Empty redirect ($code)"))
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException(localized("Слишком много редиректов", "Too many redirects"))
    }

    private fun isRemoteNewer(remoteCode: Long, remoteName: String, localCode: Long, localName: String): Boolean {
        if (remoteCode > 0L && remoteCode > localCode) return true
        if (remoteName.isBlank()) return false
        return compareSemVer(remoteName, localName) > 0
    }

    private fun compareSemVer(a: String, b: String): Int {
        val coreA = a.substringBefore('-').substringBefore('+')
        val coreB = b.substringBefore('-').substringBefore('+')
        val partsA = coreA.split('.', '_').mapNotNull { it.toIntOrNull() }
        val partsB = coreB.split('.', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        val preA = a.substringAfter('-', "")
        val preB = b.substringAfter('-', "")
        return when {
            preA.isEmpty() && preB.isNotEmpty() -> 1
            preA.isNotEmpty() && preB.isEmpty() -> -1
            else -> preA.compareTo(preB)
        }
    }
}
