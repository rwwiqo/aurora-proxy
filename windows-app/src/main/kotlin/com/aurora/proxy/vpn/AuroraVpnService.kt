package com.aurora.proxy.vpn

import com.aurora.proxy.platform.DesktopPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.HttpURLConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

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

    @Volatile
    private var singBoxProcess: Process? = null

    @Volatile
    private var activePort: Int = VpnManager.LOCAL_PROXY_PORT

    private val lock = Any()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val ansiRegex = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching {
                disableWindowsSystemProxy()
                singBoxProcess?.destroyForcibly()
            }
        })
    }

    fun clearError() {
        _lastErrorFlow.value = null
    }

    fun appendLog(message: String) {
        val clean = ansiRegex.replace(message, "")
        val line = "[${timeFmt.format(Date())}] $clean"
        val current = _recentLogsFlow.value
        _recentLogsFlow.value = (current + line).takeLast(MAX_LOG_LINES)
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
        synchronized(lock) {
            stopInternal()
            clearError()
            activePort = localPort
            _activeServerNameFlow.value = serverName.takeIf { it.isNotBlank() } ?: serverHost

            val singBoxExe = resolveSingBoxExecutable()
                ?: run {
                    val msg = "Не найден sing-box.exe. Положите его в ${DesktopPlatform.binDir.absolutePath}"
                    _lastErrorFlow.value = msg
                    appendLog("ERROR: $msg")
                    return Result.failure(IllegalStateException(msg))
                }

            val configFile = File(DesktopPlatform.dataDir, "sing-box-config.json")
            configFile.writeText(configJson, Charsets.UTF_8)

            appendLog("Starting sing-box ($serverProtocol: $serverName @ $serverHost:$serverPort)")

            val checkExit = runCatching {
                val checkProc = ProcessBuilder(singBoxExe.absolutePath, "check", "-c", configFile.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                val checkOut = checkProc.inputStream.bufferedReader().readText()
                val code = checkProc.waitFor()
                if (code != 0) {
                    val err = checkOut.lines().lastOrNull { it.isNotBlank() } ?: "sing-box check failed ($code)"
                    _lastErrorFlow.value = err
                    appendLog("CONFIG ERROR: $err")
                    return Result.failure(IllegalStateException(err))
                }
                code
            }
            if (checkExit.isFailure) {
                val ex = checkExit.exceptionOrNull()!!
                _lastErrorFlow.value = ex.message
                return Result.failure(ex)
            }

            return try {
                val pb = ProcessBuilder(singBoxExe.absolutePath, "run", "-c", configFile.absolutePath)
                    .directory(DesktopPlatform.binDir)
                    .redirectErrorStream(true)
                pb.environment().apply {
                    put("GOGC", "30")
                    put("GOMEMLIMIT", "32MiB")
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
                            disableWindowsSystemProxy()
                            isConnected = false
                            _isConnectedFlow.value = false
                            singBoxProcess = null
                        }
                    }
                }, "aurora-singbox-logger").apply {
                    isDaemon = true
                    start()
                }

                Thread.sleep(350)
                if (!proc.isAlive) {
                    val exit = proc.exitValue()
                    val msg = _recentLogsFlow.value.lastOrNull() ?: "sing-box failed to start (code $exit)"
                    _lastErrorFlow.value = msg
                    return Result.failure(IllegalStateException(msg))
                }

                enableWindowsSystemProxy("127.0.0.1:$localPort")
                isConnected = true
                _isConnectedFlow.value = true
                appendLog("Connected via Windows System Proxy (127.0.0.1:$localPort)")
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
        synchronized(lock) {
            stopInternal()
        }
    }

    private fun stopInternal() {
        disableWindowsSystemProxy()
        val proc = singBoxProcess
        singBoxProcess = null
        if (proc != null) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
            appendLog("Disconnected")
        }
        isConnected = false
        _isConnectedFlow.value = false
    }

    fun testActiveProxyLatency(isRu: Boolean): Result<Int> {
        if (!isConnected) {
            return Result.failure(IllegalStateException(if (isRu) "VPN не подключён" else "VPN not connected"))
        }
        return try {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", activePort))
            val start = System.nanoTime()
            val conn = (URL("https://cp.cloudflare.com/generate_204").openConnection(proxy) as HttpURLConnection).apply {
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
        val bundled = File(DesktopPlatform.binDir, "sing-box.exe")
        val stamp = File(DesktopPlatform.binDir, "sing-box.ver")
        val expectedVer = "0.3.0"
        val needExtract = !bundled.exists() || !stamp.exists() ||
            runCatching { stamp.readText(Charsets.UTF_8).trim() }.getOrNull() != expectedVer
        if (needExtract) {
            val resourceStream = AuroraVpnService::class.java.getResourceAsStream("/native/sing-box.exe")
            if (resourceStream != null) {
                resourceStream.use { input ->
                    bundled.outputStream().use { output ->
                        input.copyTo(output, 8192)
                    }
                }
                runCatching { stamp.writeText(expectedVer, Charsets.UTF_8) }
                return bundled
            }
        }
        if (bundled.exists()) return bundled

        val local = File("sing-box.exe")
        if (local.exists()) return local

        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            val candidate = File(dir, "sing-box.exe")
            if (candidate.exists()) return candidate
        }
        return null
    }

    private fun enableWindowsSystemProxy(proxyServer: String) {
        runCatching {
            val key = """HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings"""
            ProcessBuilder("reg", "add", key, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "1", "/f").start().waitFor()
            ProcessBuilder("reg", "add", key, "/v", "ProxyServer", "/t", "REG_SZ", "/d", proxyServer, "/f").start().waitFor()
            ProcessBuilder(
                "reg", "add", key, "/v", "ProxyOverride", "/t", "REG_SZ",
                "/d", "localhost;127.*;10.*;172.16.*;192.168.*;<local>", "/f"
            ).start().waitFor()
        }
    }

    private fun disableWindowsSystemProxy() {
        runCatching {
            val key = """HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings"""
            ProcessBuilder("reg", "add", key, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f").start().waitFor()
        }
    }
}
