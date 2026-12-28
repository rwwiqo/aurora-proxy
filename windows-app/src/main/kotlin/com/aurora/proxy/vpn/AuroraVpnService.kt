package com.aurora.proxy.vpn

import com.aurora.proxy.platform.DesktopPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    @Volatile
    private var activePort: Int = VpnManager.LOCAL_PROXY_PORT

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
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching {
                disableSystemProxy(notify = true)
                singBoxProcess?.destroyForcibly()
            }
        })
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
            var nextTotal = 0L
            _blockedTotalFlow.update {
                nextTotal = it + 1L
                nextTotal
            }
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
    ): Result<Unit> {
        sessionGeneration.incrementAndGet()
        synchronized(lock) {
            val hadPrevious = isConnected || singBoxProcess != null
            stopInternal(notifyProxy = false)
            killOrphanedSingBoxIfNeeded(localPort)
            clearError()
            activePort = localPort
            _activeServerNameFlow.value = serverName.takeIf { it.isNotBlank() } ?: serverHost

            fun failEarly(msg: String): Result<Unit> {
                _lastErrorFlow.value = msg
                if (hadPrevious && DesktopPlatform.isWindows) notifyWindowsProxyChanged()
                return Result.failure(IllegalStateException(msg))
            }

            val singBoxExe = resolveSingBoxExecutable()
                ?: run {
                    val binName = if (DesktopPlatform.isWindows) "sing-box.exe" else "sing-box"
                    val msg = "Не найден $binName. Положите его в ${DesktopPlatform.binDir.absolutePath} или установите в PATH"
                    appendLog("ERROR: $msg")
                    return failEarly(msg)
                }

            val configFile = File(DesktopPlatform.dataDir, "sing-box-config.json")
            configFile.writeText(configJson, Charsets.UTF_8)

            appendLog("Starting sing-box ($serverProtocol: $serverName @ $serverHost:$serverPort)")

            val checkExit = runCatching {
                val checkProc = ProcessBuilder(singBoxExe.absolutePath, "check", "-c", configFile.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                val checkOut = checkProc.inputStream.bufferedReader().readText()
                val finished = checkProc.waitFor(5, TimeUnit.SECONDS)
                if (!finished) {
                    checkProc.destroyForcibly()
                    val err = "sing-box check timed out"
                    appendLog("CONFIG ERROR: $err")
                    return failEarly(err)
                }
                val code = checkProc.exitValue()
                if (code != 0) {
                    val err = checkOut.lines().lastOrNull { it.isNotBlank() } ?: "sing-box check failed ($code)"
                    appendLog("CONFIG ERROR: $err")
                    return failEarly(err)
                }
                code
            }
            if (checkExit.isFailure) {
                val ex = checkExit.exceptionOrNull()!!
                _lastErrorFlow.value = ex.message
                if (hadPrevious && DesktopPlatform.isWindows) notifyWindowsProxyChanged()
                return Result.failure(ex)
            }

            return try {
                val pb = ProcessBuilder(singBoxExe.absolutePath, "run", "-c", configFile.absolutePath)
                    .directory(DesktopPlatform.binDir)
                    .redirectErrorStream(true)
                pb.environment().apply {
                    put("GOGC", "50")
                    put("GOMEMLIMIT", "128MiB")
                }
                val proc = pb.start()
                singBoxProcess = proc

                Thread({
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).useLines { lines ->
                            lines.forEach { line ->
                                if (line.isNotBlank()) {
                                    appendLog(line)
                                }
                            }
                        }
                    }
                    synchronized(lock) {
                        if (singBoxProcess === proc) {
                            val code = runCatching { proc.exitValue() }.getOrNull()
                            if (isConnected && code != null && code != 0) {
                                _lastErrorFlow.value = "sing-box exited with code $code"
                            }
                            disableSystemProxy(notify = true)
                            isConnected = false
                            _isConnectedFlow.value = false
                            singBoxProcess = null
                        }
                    }
                }, "aurora-singbox-logger").apply {
                    isDaemon = true
                    start()
                }

                val ready = waitForProxyReady(proc, localPort, timeoutMs = 3500L)
                if (!proc.isAlive) {
                    val exit = proc.exitValue()
                    val msg = _recentLogsFlow.value.lastOrNull() ?: "sing-box failed to start (code $exit)"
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

                if (DesktopPlatform.isLinux) {
                    enableLinuxSystemProxy(localPort)
                }
                isConnected = true
                _isConnectedFlow.value = true
                appendLog("Connected via System Proxy (127.0.0.1:$localPort)")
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
                stopInternal(notifyProxy = true)
            }
        }
    }

    fun stopBlocking() {
        sessionGeneration.incrementAndGet()
        isConnected = false
        _isConnectedFlow.value = false
        synchronized(lock) {
            stopInternal(notifyProxy = true)
        }
    }

    private fun stopInternal(notifyProxy: Boolean = true) {
        val proc = singBoxProcess
        singBoxProcess = null
        val hadProcess = proc != null
        val wasConnected = isConnected
        isConnected = false
        _isConnectedFlow.value = false
        if (proc != null) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(400, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                    proc.waitFor(300, TimeUnit.MILLISECONDS)
                }
            }
            appendLog("Disconnected")
        }
        if (hadProcess || wasConnected) {
            disableSystemProxy(notify = notifyProxy)
        }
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

    private fun killOrphanedSingBoxIfNeeded(port: Int) {
        if (!isPortListening(port)) return
        val binName = if (DesktopPlatform.isWindows) "sing-box.exe" else "sing-box"
        val expectedExe = File(DesktopPlatform.binDir, binName).absolutePath
        runCatching {
            ProcessHandle.allProcesses().forEach { handle ->
                val cmd = handle.info().command().orElse("")
                if (cmd.equals(expectedExe, ignoreCase = DesktopPlatform.isWindows) ||
                    (!DesktopPlatform.isWindows && File(cmd).name == "sing-box")
                ) {
                    appendLog("Stopping stale sing-box process (pid=${handle.pid()})")
                    handle.destroyForcibly()
                    runCatching { handle.onExit().get(1, TimeUnit.SECONDS) }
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
            val code = conn.responseCode
            conn.disconnect()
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
                val extracted = runCatching {
                    val tmp = File(DesktopPlatform.binDir, "$binName.tmp")
                    resourceStream.use { input ->
                        tmp.outputStream().use { output ->
                            input.copyTo(output, 16384)
                        }
                    }
                    if (bundled.exists()) bundled.delete()
                    if (!tmp.renameTo(bundled)) {
                        tmp.copyTo(bundled, overwrite = true)
                        tmp.delete()
                    }
                    if (!DesktopPlatform.isWindows) bundled.setExecutable(true)
                    stamp.writeText(expectedVer, Charsets.UTF_8)
                    true
                }.getOrDefault(false)
                if (extracted && bundled.exists()) return bundled
            }
        }
        if (bundled.exists()) {
            if (!DesktopPlatform.isWindows && !bundled.canExecute()) bundled.setExecutable(true)
            return bundled
        }

        val local = File(binName)
        if (local.exists()) {
            if (!DesktopPlatform.isWindows && !local.canExecute()) local.setExecutable(true)
            return local
        }

        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            val candidate = File(dir, binName)
            if (candidate.exists() && candidate.canExecute()) return candidate
        }
        return null
    }

    private fun disableSystemProxy(notify: Boolean = true) {
        if (DesktopPlatform.isWindows) {
            disableWindowsSystemProxy(notify)
        } else if (DesktopPlatform.isLinux) {
            disableLinuxSystemProxy()
        }
    }

    private fun enableLinuxSystemProxy(port: Int) {
        val portStr = port.toString()
        runCatching {
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy", "mode", "manual")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.http", "host", "127.0.0.1")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.http", "port", portStr)
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.https", "host", "127.0.0.1")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.https", "port", portStr)
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.socks", "host", "127.0.0.1")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy.socks", "port", portStr)
                .start().waitFor(2, TimeUnit.SECONDS)
        }
        runCatching {
            ProcessBuilder("kwriteconfig6", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "1")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("kwriteconfig6", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpProxy", "http://127.0.0.1:$portStr")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("kwriteconfig6", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "httpsProxy", "http://127.0.0.1:$portStr")
                .start().waitFor(2, TimeUnit.SECONDS)
            ProcessBuilder("kwriteconfig6", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "socksProxy", "socks://127.0.0.1:$portStr")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
    }

    private fun disableLinuxSystemProxy() {
        runCatching {
            ProcessBuilder("gsettings", "set", "org.gnome.system.proxy", "mode", "none")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
        runCatching {
            ProcessBuilder("kwriteconfig6", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "0")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
        runCatching {
            ProcessBuilder("kwriteconfig5", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", "ProxyType", "0")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
    }

    private fun disableWindowsSystemProxy(notify: Boolean = true) {
        runCatching {
            val key = """HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings"""
            ProcessBuilder("reg", "add", key, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
        if (notify) {
            notifyWindowsProxyChanged()
        }
    }

    private fun notifyWindowsProxyChanged() {
        proxyNotifyExecutor.execute {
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
                ).start().waitFor(3, TimeUnit.SECONDS)
            }
        }
    }
}
