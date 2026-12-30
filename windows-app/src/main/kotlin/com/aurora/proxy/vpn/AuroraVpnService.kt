package com.aurora.proxy.vpn

import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.platform.DesktopPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object AuroraVpnService {
    private const val MAX_LOG_LINES = 60

    @Volatile
    var isConnected: Boolean = false
        private set

    private val _isConnectedFlow = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    private val _lastErrorFlow = MutableStateFlow<String?>(null)
    val lastErrorFlow: StateFlow<String?> = _lastErrorFlow.asStateFlow()

    private val _recentLogsFlow = MutableStateFlow<List<String>>(emptyList())
    val recentLogsFlow: StateFlow<List<String>> = _recentLogsFlow.asStateFlow()

    private val _activeServerNameFlow = MutableStateFlow<String?>(null)
    val activeServerNameFlow: StateFlow<String?> = _activeServerNameFlow.asStateFlow()

    private val _blockedSessionFlow = MutableStateFlow(0L)
    val blockedSessionFlow: StateFlow<Long> = _blockedSessionFlow.asStateFlow()

    private val _blockedTotalFlow = MutableStateFlow(
        com.aurora.proxy.data.NetworkRouting.loadBlockedTotal()
    )
    val blockedTotalFlow: StateFlow<Long> = _blockedTotalFlow.asStateFlow()

    fun initBlockedCounter(@Suppress("UNUSED_PARAMETER") context: com.aurora.proxy.platform.DesktopContext = com.aurora.proxy.platform.DesktopContext.instance) {
        // Already loaded eagerly from AppPrefs on desktop
    }

    fun onSessionStarted(@Suppress("UNUSED_PARAMETER") context: com.aurora.proxy.platform.DesktopContext = com.aurora.proxy.platform.DesktopContext.instance) {
        _blockedSessionFlow.value = 0L
    }

    @Volatile
    private var singBoxProcess: Process? = null

    private val intentionalStops: MutableSet<Process> =
        Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))

    @Volatile
    private var activePort: Int = VpnManager.LOCAL_PROXY_PORT

    @Volatile
    private var activeConnectionMode: ConnectionMode = ConnectionMode.default

    val currentConnectionMode: ConnectionMode
        get() = activeConnectionMode

    @Volatile
    private var systemProxyApplied: Boolean = false

    private val configFile: File
        get() = File(DesktopPlatform.dataDir, "sing-box-config.json")

    private val proxyFlagFile: File
        get() = File(DesktopPlatform.dataDir, "proxy-active.flag")

    private val lock = Any()
    private val sessionGeneration = AtomicLong(0L)
    private val stopExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "aurora-vpn-stop").apply { isDaemon = true }
    }
    private val proxyNotifyExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "aurora-proxy-notify").apply { isDaemon = true }
    }
    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val ansiRegex = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")

    init {
        Runtime.getRuntime().addShutdownHook(Thread({
            runCatching {
                stopBlocking(syncProxyNotify = true)
            }
        }, "aurora-vpn-shutdown"))
    }

    fun cleanupStaleStateOnStartup() {
        synchronized(lock) {
            if (proxyFlagFile.exists()) {
                appendLog("Detected unclean previous exit; resetting system proxy")
                disableSystemProxy(notify = true, sync = false)
                runCatching { proxyFlagFile.delete() }
            }
            killOrphanedSingBoxIfNeeded(VpnManager.LOCAL_PROXY_PORT, forceScan = true)
        }
    }

    fun clearError() {
        _lastErrorFlow.value = null
    }

    fun appendLog(message: String) {
        val clean = ansiRegex.replace(message, "").trim()
        if (clean.isEmpty()) return
        if (clean.contains("=> reject", ignoreCase = true) ||
            clean.contains("dns: rejected", ignoreCase = true)
        ) {
            _blockedSessionFlow.update { it + 1L }
            val nextTotal = _blockedTotalFlow.updateAndGet { it + 1L }
            com.aurora.proxy.data.NetworkRouting.saveBlockedTotal(total = nextTotal)
        }
        if (clean.contains(" DEBUG ") || clean.startsWith("DEBUG")) {
            return
        }
        val line = "[${LocalTime.now().format(timeFmt)}] $clean"
        _recentLogsFlow.update { (it + line).takeLast(MAX_LOG_LINES) }
    }

    fun appendLog(tag: String, message: String, @Suppress("UNUSED_PARAMETER") err: Throwable? = null) {
        appendLog("[$tag] $message")
    }

    fun start(
        configJson: String,
        serverName: String,
        serverHost: String,
        serverPort: Int,
        serverProtocol: String,
        localPort: Int = VpnManager.LOCAL_PROXY_PORT,
        connectionMode: ConnectionMode = ConnectionMode.default,
        isRu: Boolean = true,
    ): Result<Unit> {
        sessionGeneration.incrementAndGet()
        synchronized(lock) {
            val hadPrevious = isConnected || singBoxProcess != null
            stopInternal(notifyProxy = false)
            killOrphanedSingBoxIfNeeded(localPort, forceScan = false)
            clearError()
            activePort = localPort
            activeConnectionMode = connectionMode
            _activeServerNameFlow.value = serverName.takeIf { it.isNotBlank() } ?: serverHost

            fun failEarly(msg: String): Result<Unit> {
                _lastErrorFlow.value = msg
                if (hadPrevious && DesktopPlatform.isWindows) notifyWindowsProxyChanged(sync = false)
                return Result.failure(IllegalStateException(msg))
            }

            if (connectionMode == ConnectionMode.TUN && (systemProxyApplied || proxyFlagFile.exists())) {
                disableSystemProxy(notify = true, sync = false)
                runCatching { proxyFlagFile.delete() }
                systemProxyApplied = false
            }

            val singBoxExe = resolveSingBoxExecutable()
                ?: run {
                    val binName = if (DesktopPlatform.isWindows) "sing-box.exe" else "sing-box"
                    val msg = if (isRu) {
                        "Не найден $binName. Положите его в ${DesktopPlatform.binDir.absolutePath} или установите в PATH"
                    } else {
                        "$binName not found. Place it in ${DesktopPlatform.binDir.absolutePath} or install it in PATH"
                    }
                    appendLog("ERROR: $msg")
                    return failEarly(msg)
                }

            val cfgFile = configFile
            cfgFile.writeText(configJson, Charsets.UTF_8)

            appendLog("Starting sing-box [${connectionMode.value}] ($serverProtocol: $serverName @ $serverHost:$serverPort)")

            if (connectionMode == ConnectionMode.TUN && DesktopPlatform.isWindows && !isWindowsAdmin()) {
                val msg = if (isRu) {
                    "Режим туннеля (TUN) на Windows требует запуска Aurora Proxy от имени администратора. Запустите от администратора или выберите «Системный прокси» в настройках."
                } else {
                    "System Tunnel (TUN) mode on Windows requires running Aurora Proxy as Administrator. Run as Administrator or switch to System Proxy in Settings."
                }
                appendLog("ERROR: $msg")
                return failEarly(msg)
            }

            return try {
                var launchedViaPkexec = false
                val pb = if (connectionMode == ConnectionMode.TUN && DesktopPlatform.isLinux) {
                    prepareLinuxTunProcessBuilder(singBoxExe, cfgFile, isRu).getOrElse { err ->
                        val msg = err.message ?: "Failed to prepare Linux TUN"
                        appendLog("ERROR: $msg")
                        return failEarly(msg)
                    }.also { (builder, viaPkexec) ->
                        launchedViaPkexec = viaPkexec
                    }.first
                } else {
                    buildDirectSingBoxProcessBuilder(singBoxExe, cfgFile)
                }

                val proc = pb.start()
                singBoxProcess = proc

                Thread({
                    val wasIntentional: () -> Boolean = { intentionalStops.contains(proc) }
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).useLines { lines ->
                            lines.forEach { line ->
                                if (line.isNotBlank()) {
                                    appendLog(line)
                                }
                            }
                        }
                    }
                    val intentional = wasIntentional()
                    intentionalStops.remove(proc)
                    // Wait briefly for the process to be reaped after stdout EOF so exitValue() does not throw.
                    runCatching { proc.waitFor(2, TimeUnit.SECONDS) }
                    synchronized(lock) {
                        if (singBoxProcess === proc) {
                            val code = runCatching { proc.exitValue() }.getOrNull()
                            if (isConnected && !intentional && code != null && code != 0) {
                                val detail = _recentLogsFlow.value
                                    .lastOrNull {
                                        it.contains("FATAL", ignoreCase = true) ||
                                            it.contains("ERROR", ignoreCase = true)
                                    }
                                    ?: "sing-box exited with code $code"
                                _lastErrorFlow.value = detail
                            }
                            if (systemProxyApplied || activeConnectionMode == ConnectionMode.SYSTEM_PROXY || proxyFlagFile.exists()) {
                                disableSystemProxy(notify = true, sync = false)
                                runCatching { proxyFlagFile.delete() }
                                systemProxyApplied = false
                            }
                            isConnected = false
                            _isConnectedFlow.value = false
                            singBoxProcess = null
                        }
                    }
                }, "aurora-singbox-logger").apply {
                    isDaemon = true
                    start()
                }

                val readyTimeoutMs = if (launchedViaPkexec) 45_000L else 5_000L
                val ready = waitForProxyReady(proc, localPort, timeoutMs = readyTimeoutMs)
                if (!proc.isAlive) {
                    val exit = proc.exitValue()
                    val msg = if (launchedViaPkexec && (exit == 126 || exit == 127)) {
                        if (isRu) {
                            "Запрос прав администратора (pkexec) отменён. Выберите «Системный прокси» в настройках, чтобы работать без root."
                        } else {
                            "Administrator prompt (pkexec) was cancelled. Switch to System Proxy in Settings to connect without root."
                        }
                    } else {
                        _recentLogsFlow.value.lastOrNull() ?: "sing-box failed to start (code $exit)"
                    }
                    stopInternal()
                    _lastErrorFlow.value = msg
                    return Result.failure(IllegalStateException(msg))
                }
                if (!ready) {
                    val msg = "sing-box did not open port 127.0.0.1:$localPort in time"
                    stopInternal()
                    _lastErrorFlow.value = msg
                    appendLog("ERROR: $msg")
                    return Result.failure(IllegalStateException(msg))
                }

                if (connectionMode == ConnectionMode.SYSTEM_PROXY) {
                    // Write flag before applying system proxy so crash recovery always cleans up even if killed mid-setup.
                    runCatching { proxyFlagFile.writeText(localPort.toString(), Charsets.UTF_8) }
                    systemProxyApplied = true
                    if (DesktopPlatform.isLinux) {
                        enableLinuxSystemProxy(localPort)
                    }
                }
                isConnected = true
                _isConnectedFlow.value = true
                if (connectionMode == ConnectionMode.TUN) {
                    appendLog("Connected via System Tunnel (TUN)")
                } else {
                    appendLog("Connected via System Proxy (127.0.0.1:$localPort)")
                }
                Result.success(Unit)
            } catch (e: Exception) {
                stopInternal()
                _lastErrorFlow.value = e.message ?: "Failed to start sing-box"
                appendLog("ERROR: ${e.message}")
                Result.failure(e)
            }
        }
    }

    fun stop() {
        val targetGen = sessionGeneration.incrementAndGet()
        isConnected = false
        _isConnectedFlow.value = false
        stopExecutor.execute {
            synchronized(lock) {
                if (sessionGeneration.get() != targetGen) return@synchronized
                stopInternal(notifyProxy = true, syncProxyNotify = false)
            }
        }
    }

    fun stopBlocking(syncProxyNotify: Boolean = false) {
        sessionGeneration.incrementAndGet()
        isConnected = false
        _isConnectedFlow.value = false
        synchronized(lock) {
            stopInternal(notifyProxy = true, syncProxyNotify = syncProxyNotify)
        }
    }

    private fun stopInternal(notifyProxy: Boolean = true, syncProxyNotify: Boolean = false) {
        val proc = singBoxProcess
        if (proc != null) {
            intentionalStops.add(proc)
        }
        singBoxProcess = null
        val hadProcess = proc != null
        val wasConnected = isConnected
        isConnected = false
        _isConnectedFlow.value = false
        if (proc != null) {
            // Closing stdin first wakes the pkexec watchdog wrapper so root-owned sing-box exits cleanly.
            runCatching { proc.outputStream.close() }
            runCatching {
                proc.destroy()
                if (!proc.waitFor(2500, TimeUnit.MILLISECONDS)) {
                    runCatching {
                        proc.toHandle().descendants().forEach { child ->
                            runCatching { child.destroyForcibly() }
                        }
                    }
                    proc.destroyForcibly()
                    proc.waitFor(500, TimeUnit.MILLISECONDS)
                }
            }
            appendLog("Disconnected")
        }
        val shouldResetProxy = systemProxyApplied ||
            proxyFlagFile.exists() ||
            ((hadProcess || wasConnected) && activeConnectionMode == ConnectionMode.SYSTEM_PROXY)
        if (shouldResetProxy) {
            disableSystemProxy(notify = notifyProxy, sync = syncProxyNotify)
            runCatching { proxyFlagFile.delete() }
            systemProxyApplied = false
        }
    }

    private fun buildDirectSingBoxProcessBuilder(singBoxExe: File, cfgFile: File): ProcessBuilder {
        val pb = ProcessBuilder(singBoxExe.absolutePath, "run", "-c", cfgFile.absolutePath)
            .directory(DesktopPlatform.binDir)
            .redirectErrorStream(true)
        pb.environment().apply {
            put("GOGC", "50")
            put("GOMEMLIMIT", "128MiB")
        }
        return pb
    }

    private fun prepareLinuxTunProcessBuilder(
        singBoxExe: File,
        cfgFile: File,
        isRu: Boolean
    ): Result<Pair<ProcessBuilder, Boolean>> {
        if (isLinuxRoot() || hasLinuxTunCapabilities(singBoxExe)) {
            appendLog("Linux TUN: running sing-box directly (root or capabilities present)")
            return Result.success(buildDirectSingBoxProcessBuilder(singBoxExe, cfgFile) to false)
        }

        if (!isCommandAvailable("pkexec")) {
            val msg = if (isRu) {
                "Для режима TUN на Linux требуется pkexec (polkit) или права cap_net_admin для sing-box. Установите polkit или выберите «Системный прокси»."
            } else {
                "Linux TUN mode requires pkexec (polkit) or cap_net_admin capability on sing-box. Install polkit or switch to System Proxy."
            }
            return Result.failure(IllegalStateException(msg))
        }

        // Prefer granting Linux capabilities once to our bundled sing-box binary (plus a polkit rule
        // for systemd-resolved DNS changes so polkit doesn't prompt 5x on connect/disconnect).
        val setcapPath = findLinuxTool("setcap")
        if (isBundledSingBox(singBoxExe) && setcapPath != null) {
            appendLog("Linux TUN: requesting one-time capability grant via pkexec setcap")
            val setupScript = """
                "${'$'}1" "cap_net_admin,cap_net_raw,cap_net_bind_service+ep" "${'$'}2" || exit ${'$'}?
                if [ -d /etc/polkit-1/rules.d ] && [ ! -f /etc/polkit-1/rules.d/49-aurora-resolved.rules ]; then
                  cat > /etc/polkit-1/rules.d/49-aurora-resolved.rules <<'POLKIT_EOF'
polkit.addRule(function(action, subject) {
    if (action.id.indexOf("org.freedesktop.resolve1.") === 0 &&
        (subject.isInGroup("wheel") || subject.isInGroup("sudo")) &&
        subject.local && subject.active) {
        return polkit.Result.YES;
    }
});
POLKIT_EOF
                fi
            """.trimIndent()
            val capResult = runCatching {
                val capProc = ProcessBuilder(
                    "pkexec",
                    "sh",
                    "-c",
                    setupScript,
                    "_",
                    setcapPath,
                    singBoxExe.absolutePath
                ).redirectErrorStream(true).start()
                val out = capProc.inputStream.bufferedReader().readText().trim()
                val finished = capProc.waitFor(60, TimeUnit.SECONDS)
                if (!finished) {
                    capProc.destroyForcibly()
                    -1 to "pkexec setcap timed out"
                } else {
                    capProc.exitValue() to out
                }
            }.getOrElse { -1 to (it.message ?: "setcap error") }

            val (code, out) = capResult
            if (code == 126 || code == 127) {
                val msg = if (isRu) {
                    "Запрос прав администратора (pkexec) отменён. Выберите «Системный прокси» в настройках, чтобы работать без root."
                } else {
                    "Administrator prompt (pkexec) was cancelled. Switch to System Proxy in Settings to connect without root."
                }
                return Result.failure(IllegalStateException(msg))
            }
            if (code == 0 && hasLinuxTunCapabilities(singBoxExe)) {
                appendLog("Linux TUN: capabilities granted to bundled sing-box")
                return Result.success(buildDirectSingBoxProcessBuilder(singBoxExe, cfgFile) to false)
            }
            if (out.isNotBlank()) {
                appendLog("Linux TUN: setcap fallback ($code): ${out.lines().lastOrNull().orEmpty()}")
            }
        }

        // Fallback: launch sing-box via pkexec wrapped in a POSIX sh stdin-EOF watchdog so
        // disconnecting or crashing Aurora Proxy always terminates the root sing-box process cleanly.
        appendLog("Linux TUN: launching sing-box via pkexec watchdog")
        val watchdogScript = """
            env GOGC=50 GOMEMLIMIT=128MiB "${'$'}1" run -c "${'$'}2" &
            pid=${'$'}!
            (
              while IFS= read -r _line; do :; done
              kill -TERM "${'$'}pid" 2>/dev/null
              i=0
              while kill -0 "${'$'}pid" 2>/dev/null && [ "${'$'}i" -lt 15 ]; do
                sleep 0.1
                i=${'$'}((i + 1))
              done
              kill -KILL "${'$'}pid" 2>/dev/null
            ) &
            watcher=${'$'}!
            trap 'kill -TERM "${'$'}pid" 2>/dev/null' TERM INT HUP
            wait "${'$'}pid"
            rc=${'$'}?
            kill "${'$'}watcher" 2>/dev/null
            exit "${'$'}rc"
        """.trimIndent()

        val pb = ProcessBuilder(
            "pkexec",
            "sh",
            "-c",
            watchdogScript,
            "_",
            singBoxExe.absolutePath,
            cfgFile.absolutePath
        ).directory(DesktopPlatform.binDir)
            .redirectErrorStream(true)
        return Result.success(pb to true)
    }

    private fun isBundledSingBox(exe: File): Boolean {
        return runCatching {
            exe.canonicalFile.parentFile == DesktopPlatform.binDir.canonicalFile
        }.getOrDefault(false)
    }

    private fun isLinuxRoot(): Boolean {
        if (!DesktopPlatform.isLinux) return false
        return runCatching {
            val proc = ProcessBuilder("id", "-u").redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching false
            }
            out == "0"
        }.getOrDefault(false)
    }

    private fun hasLinuxTunCapabilities(exe: File): Boolean {
        if (!DesktopPlatform.isLinux) return false
        val getcap = findLinuxTool("getcap") ?: return false
        return runCatching {
            val proc = ProcessBuilder(getcap, exe.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching false
            }
            out.contains("cap_net_admin") && out.contains("ep")
        }.getOrDefault(false)
    }

    private fun findLinuxTool(name: String): String? {
        val candidates = listOf(
            "/usr/sbin/$name",
            "/sbin/$name",
            "/usr/bin/$name",
            "/bin/$name"
        )
        candidates.firstOrNull { File(it).canExecute() }?.let { return it }
        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val f = File(dir, name)
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return null
    }

    private fun isCommandAvailable(name: String): Boolean {
        if (DesktopPlatform.isLinux) {
            return findLinuxTool(name) != null
        }
        val pathEnv = System.getenv("PATH").orEmpty()
        return pathEnv.split(File.pathSeparatorChar).any { dir ->
            dir.isNotBlank() && File(dir, name).exists()
        }
    }

    private fun isWindowsAdmin(): Boolean {
        if (!DesktopPlatform.isWindows) return false
        return runCatching {
            val proc = ProcessBuilder("net", "session")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val finished = proc.waitFor(2, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        }.getOrDefault(false)
    }

    private fun waitForProxyReady(proc: Process, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (!proc.isAlive) return false
            if (isPortListening(port)) return true
            Thread.sleep(50)
        }
        return proc.isAlive && isPortListening(port)
    }

    private fun isPortListening(port: Int): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 150)
            }
            true
        }.getOrDefault(false)
    }

    private fun killOrphanedSingBoxIfNeeded(port: Int, forceScan: Boolean = false) {
        val portBusy = isPortListening(port)
        if (!forceScan && !portBusy) return
        val binName = if (DesktopPlatform.isWindows) "sing-box.exe" else "sing-box"
        val expectedExeFile = File(DesktopPlatform.binDir, binName)
        val expectedExe = expectedExeFile.absolutePath
        val expectedExeCanonical = runCatching { expectedExeFile.canonicalPath }.getOrDefault(expectedExe)
        val expectedCfg = configFile.absolutePath
        val expectedCfgCanonical = runCatching { configFile.canonicalPath }.getOrDefault(expectedCfg)
        val selfPid = ProcessHandle.current().pid()
        val activePid = runCatching { singBoxProcess?.pid() }.getOrNull()
        runCatching {
            ProcessHandle.allProcesses().forEach { handle ->
                val pid = handle.pid()
                if (pid == selfPid || (activePid != null && pid == activePid)) return@forEach
                val info = handle.info()
                val cmd = info.command().orElse("")
                val cmdLine = info.commandLine().orElse("")
                val isOurBinary = cmd.equals(expectedExe, ignoreCase = DesktopPlatform.isWindows) ||
                    cmd.equals(expectedExeCanonical, ignoreCase = DesktopPlatform.isWindows)
                val isOurConfig = cmdLine.contains(expectedCfg, ignoreCase = DesktopPlatform.isWindows) ||
                    cmdLine.contains(expectedCfgCanonical, ignoreCase = DesktopPlatform.isWindows)
                val isFallbackPortHolder = portBusy && !DesktopPlatform.isWindows && File(cmd).name == "sing-box"
                if (isOurBinary || isOurConfig || isFallbackPortHolder) {
                    appendLog("Stopping stale sing-box process (pid=$pid)")
                    handle.destroy()
                    val exited = runCatching { handle.onExit().get(800, TimeUnit.MILLISECONDS); true }.getOrDefault(false)
                    if (!exited && handle.isAlive) {
                        handle.destroyForcibly()
                        runCatching { handle.onExit().get(500, TimeUnit.MILLISECONDS) }
                    }
                }
            }
        }
    }

    fun testActiveProxyLatency(isRu: Boolean): Result<Int> {
        if (!isConnected) {
            return Result.failure(IllegalStateException(if (isRu) "VPN не подключён" else "VPN not connected"))
        }
        return try {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", activePort))
            val start = System.nanoTime()
            val conn = (URI.create("https://cp.cloudflare.com/generate_204").toURL().openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                instanceFollowRedirects = false
            }
            val code = try {
                conn.responseCode
            } finally {
                conn.disconnect()
            }
            val ms = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
            if (code in 200..399) {
                Result.success(ms)
            } else {
                Result.failure(IllegalStateException("HTTP $code"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveSingBoxExecutable(): File? {
        val binName = if (DesktopPlatform.isWindows) "sing-box.exe" else "sing-box"
        val bundled = File(DesktopPlatform.binDir, binName)
        val stamp = File(DesktopPlatform.binDir, "sing-box.ver")
        val expectedVer = "1.14.11"
        val needExtract = !bundled.exists() || !stamp.exists() ||
            runCatching { stamp.readText(Charsets.UTF_8).trim() }.getOrNull() != expectedVer
        if (needExtract) {
            val resourceStream = AuroraVpnService::class.java.getResourceAsStream("/native/$binName")
            if (resourceStream != null) {
                val tmp = File(DesktopPlatform.binDir, "$binName.tmp")
                val extracted = runCatching {
                    DesktopPlatform.binDir.mkdirs()
                    resourceStream.use { input ->
                        tmp.outputStream().use { output ->
                            input.copyTo(output, 16384)
                        }
                    }
                    if (!DesktopPlatform.isWindows) tmp.setExecutable(true, false)
                    try {
                        java.nio.file.Files.move(
                            tmp.toPath(),
                            bundled.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: Exception) {
                        java.nio.file.Files.move(
                            tmp.toPath(),
                            bundled.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                    if (!DesktopPlatform.isWindows) bundled.setExecutable(true, false)
                    stamp.writeText(expectedVer, Charsets.UTF_8)
                    true
                }.onFailure {
                    runCatching { tmp.delete() }
                }.getOrDefault(false)
                if (extracted && bundled.exists()) return bundled
            }
        }
        if (bundled.exists()) {
            if (!DesktopPlatform.isWindows && !bundled.canExecute()) bundled.setExecutable(true, false)
            return bundled
        }

        val local = File(binName)
        if (local.exists()) {
            if (!DesktopPlatform.isWindows && !local.canExecute()) local.setExecutable(true)
            return local
        }

        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, binName)
            if (candidate.exists() && candidate.canExecute()) return candidate
        }
        return null
    }

    private fun disableSystemProxy(notify: Boolean = true, sync: Boolean = false) {
        if (DesktopPlatform.isWindows) {
            disableWindowsSystemProxy(notify = notify, sync = sync)
        } else if (DesktopPlatform.isLinux) {
            disableLinuxSystemProxy()
        }
    }

    private fun runQuiet(vararg cmd: String, timeoutSec: Long = 2L): Boolean {
        return runCatching {
            val p = ProcessBuilder(*cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                false
            } else {
                p.exitValue() == 0
            }
        }.getOrDefault(false)
    }

    private fun hasGsettingsProxySchema(): Boolean {
        if (!isCommandAvailable("gsettings")) return false
        return runCatching {
            val p = ProcessBuilder("gsettings", "writable", "org.gnome.system.proxy", "mode")
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
            if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                false
            } else {
                p.exitValue() == 0 && out.equals("true", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    private fun enableLinuxSystemProxy(port: Int) {
        val portStr = port.toString()
        val ignoreHostsGsettings = "['localhost', '127.0.0.0/8', '::1', '10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']"
        val ignoreHostsKde = "localhost,127.0.0.0/8,::1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16"

        if (hasGsettingsProxySchema()) {
            runQuiet("gsettings", "set", "org.gnome.system.proxy", "ignore-hosts", ignoreHostsGsettings)
            runQuiet("gsettings", "set", "org.gnome.system.proxy", "use-same-proxy", "false")
            runQuiet("gsettings", "set", "org.gnome.system.proxy.http", "enabled", "true")
            runQuiet("gsettings", "set", "org.gnome.system.proxy.http", "host", "127.0.0.1")
            runQuiet("gsettings", "set", "org.gnome.system.proxy.http", "port", portStr)
            runQuiet("gsettings", "set", "org.gnome.system.proxy.https", "host", "127.0.0.1")
            runQuiet("gsettings", "set", "org.gnome.system.proxy.https", "port", portStr)
            runQuiet("gsettings", "set", "org.gnome.system.proxy.socks", "host", "127.0.0.1")
            runQuiet("gsettings", "set", "org.gnome.system.proxy.socks", "port", portStr)
            runQuiet("gsettings", "set", "org.gnome.system.proxy", "mode", "manual")
        }

        val kdeWriter = listOf("kwriteconfig6", "kwriteconfig5").firstOrNull { isCommandAvailable(it) }
        if (kdeWriter != null) {
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "1")
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpProxy", "http://127.0.0.1:$portStr")
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpsProxy", "http://127.0.0.1:$portStr")
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "socksProxy", "socks://127.0.0.1:$portStr")
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "NoProxyFor", ignoreHostsKde)
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ReversedException", "false")
            if (isCommandAvailable("dbus-send")) {
                runQuiet(
                    "dbus-send",
                    "--type=signal",
                    "/KIO/Scheduler",
                    "org.kde.KIO.Scheduler.reparseSlaveConfiguration",
                    "string:"
                )
            }
        }
    }

    private fun disableLinuxSystemProxy() {
        if (hasGsettingsProxySchema()) {
            runQuiet("gsettings", "set", "org.gnome.system.proxy", "mode", "none")
        }
        val kdeWriter = listOf("kwriteconfig6", "kwriteconfig5").firstOrNull { isCommandAvailable(it) }
        if (kdeWriter != null) {
            runQuiet(kdeWriter, "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "0")
            if (isCommandAvailable("dbus-send")) {
                runQuiet(
                    "dbus-send",
                    "--type=signal",
                    "/KIO/Scheduler",
                    "org.kde.KIO.Scheduler.reparseSlaveConfiguration",
                    "string:"
                )
            }
        }
    }

    private fun disableWindowsSystemProxy(notify: Boolean = true, sync: Boolean = false) {
        runCatching {
            val key = """HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings"""
            ProcessBuilder("reg", "add", key, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().waitFor(2, TimeUnit.SECONDS)
        }
        if (notify) {
            notifyWindowsProxyChanged(sync = sync)
        }
    }

    private fun notifyWindowsProxyChanged(sync: Boolean = false) {
        val task = Runnable {
            runCatching {
                val script = """
                    Add-Type -TypeDefinition 'using System; using System.Runtime.InteropServices; public class WinInet { [DllImport("wininet.dll", SetLastError=true)] public static extern bool InternetSetOption(IntPtr hInternet, int dwOption, IntPtr lpBuffer, int dwBufferLength); }';
                    [WinInet]::InternetSetOption([IntPtr]::Zero, 39, [IntPtr]::Zero, 0) | Out-Null;
                    [WinInet]::InternetSetOption([IntPtr]::Zero, 37, [IntPtr]::Zero, 0) | Out-Null
                """.trimIndent().replace("\n", " ")
                ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-WindowStyle",
                    "Hidden",
                    "-Command",
                    script
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start().waitFor(3, TimeUnit.SECONDS)
            }
        }
        if (sync) {
            task.run()
        } else {
            proxyNotifyExecutor.execute(task)
        }
    }
}
