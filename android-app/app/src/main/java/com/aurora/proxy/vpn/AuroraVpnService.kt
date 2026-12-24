package com.aurora.proxy.vpn

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.ProxyInfo
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.system.ErrnoException
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import com.aurora.proxy.MainActivity
import com.aurora.proxy.R
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.jni.AuroraCore
import com.aurora.proxy.ui.theme.AuroraPalettes
import com.aurora.proxy.ui.theme.AuroraVisualConfig
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.Executors
import java.net.NetworkInterface as JavaNetworkInterface

class AuroraVpnService : VpnService(), PlatformInterface {
    companion object {
        private const val TAG = "AuroraVpn"
        private const val CHANNEL_ID = "aurora_vpn_channel"
        private const val NOTIFICATION_ID = 1
        private const val MAX_LOG_LINES = 30
        private const val STATE_PREFS = "aurora_vpn_state"
        private const val KEY_LAST_CONFIG = "last_config"
        private const val KEY_SERVER_NAME = "server_name"
        private const val KEY_SERVER_HOST = "server_host"
        private const val KEY_SERVER_PORT = "server_port"
        private const val KEY_SERVER_PROTOCOL = "server_protocol"

        const val ACTION_REFRESH_NOTIFICATION = "REFRESH_NOTIFICATION"
        const val ACTION_PAUSE_15M = "PAUSE_15M"
        const val ACTION_SWITCH_SERVER = "SWITCH_SERVER"
        const val ACTION_RESUME_FROM_PAUSE = "RESUME_FROM_PAUSE"

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        var isConnecting: Boolean = false
            private set

        @Volatile
        var activeServerName: String = ""
            private set

        private val _isConnectedFlow = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

        private val _lastErrorFlow = MutableStateFlow<String?>(null)
        val lastErrorFlow: StateFlow<String?> = _lastErrorFlow.asStateFlow()

        private val _recentLogsFlow = MutableStateFlow<List<String>>(emptyList())
        val recentLogsFlow: StateFlow<List<String>> = _recentLogsFlow.asStateFlow()

        private val _blockedSessionFlow = MutableStateFlow(0L)
        val blockedSessionFlow: StateFlow<Long> = _blockedSessionFlow.asStateFlow()

        private val _blockedTotalFlow = MutableStateFlow(0L)
        val blockedTotalFlow: StateFlow<Long> = _blockedTotalFlow.asStateFlow()

        @Volatile
        private var blockedAppContext: Context? = null

        @Volatile
        private var blockedInitialized: Boolean = false

        @Volatile
        private var isLibboxSetup: Boolean = false

        fun initBlockedCounter(context: Context) {
            val appCtx = context.applicationContext
            blockedAppContext = appCtx
            if (!blockedInitialized) {
                blockedInitialized = true
                _blockedTotalFlow.value = com.aurora.proxy.data.NetworkRouting.loadBlockedTotal(appCtx)
            }
        }

        fun onSessionStarted(context: Context) {
            initBlockedCounter(context)
            _blockedSessionFlow.value = 0L
        }

        fun clearError() {
            _lastErrorFlow.value = null
        }

        fun appendLog(line: String) {
            val clean = line.trim()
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
                blockedAppContext?.let { ctx ->
                    com.aurora.proxy.data.NetworkRouting.saveBlockedTotal(ctx, nextTotal)
                }
            }
            if (clean.contains(" DEBUG ") || clean.startsWith("DEBUG")) {
                return
            }
            _recentLogsFlow.update { (it + clean).takeLast(MAX_LOG_LINES) }
        }

        fun clearLogs() {
            _recentLogsFlow.value = emptyList()
        }

        fun stop() {
            isConnected = false
            isConnecting = false
            _isConnectedFlow.value = false
        }

        fun testActiveProxyLatency(
            url: String = "https://www.gstatic.com/generate_204",
            timeoutMs: Int = 5000,
            isRu: Boolean = true
        ): Result<Int> {
            if (!isConnected) {
                return Result.failure(
                    IllegalStateException(if (isRu) "VPN не подключён" else "VPN is not connected")
                )
            }
            return runCatching {
                val client = Libbox.newStandaloneCommandClient()
                val res = client.urlTestOutbound("proxy", url, timeoutMs)
                val err = res.error
                if (!err.isNullOrBlank()) {
                    throw IllegalStateException(err)
                }
                val delay = res.delay
                if (delay <= 0) {
                    throw IllegalStateException(
                        if (isRu) "Сервер не ответил (delay=$delay)"
                        else "Server did not respond (delay=$delay)"
                    )
                }
                delay
            }
        }
    }

    private var tunFd: ParcelFileDescriptor? = null
    private var commandServer: CommandServer? = null
    private val serviceLock = Any()

    private val connectivityManager by lazy {
        getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
    }
    private val powerManager by lazy {
        getSystemService(POWER_SERVICE) as? PowerManager
    }
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val dnsExecutor = ThreadPoolExecutor(
        2,
        8,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64),
        ThreadPoolExecutor.CallerRunsPolicy()
    ).apply { allowCoreThreadTimeOut(true) }
    private val serviceExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "aurora-vpn-worker").apply { isDaemon = true }
    }
    private val sessionGeneration = AtomicLong(0L)
    private val localeRu: Locale = Locale.forLanguageTag("ru")

    @Volatile
    private var underlyingNetwork: Network? = null

    @Volatile
    private var defaultInterfaceListener: InterfaceUpdateListener? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastReportedIfaceName: String? = null
    private var lastReportedIfaceIndex: Int = -1

    @Volatile
    private var notifServerName: String = "Aurora Proxy"

    @Volatile
    private var notifHost: String = ""

    @Volatile
    private var notifPort: Int = 0

    @Volatile
    private var notifProtocol: String = ""

    @Volatile
    private var notifPingMs: Int = -1

    @Volatile
    private var notifIp: String = ""

    @Volatile
    private var connectedSinceMs: Long = 0L

    @Volatile
    private var txSpeedBps: Long = 0L

    @Volatile
    private var rxSpeedBps: Long = 0L

    private var statsExecutor: ScheduledExecutorService? = null
    private var statsFuture: ScheduledFuture<*>? = null
    private var lastSampleTx: Long = -1L
    private var lastSampleRx: Long = -1L
    private var lastSampleTimeMs: Long = 0L

    @Volatile
    private var cachedMascotBitmap: Bitmap? = null

    private val statsLock = Any()
    @Volatile
    private var isDestroyed = false
    @Volatile
    private var lastNotificationKey: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.i(TAG, "VpnService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_NOTIFICATION) {
            if (isConnected || isConnecting) {
                lastNotificationKey = null
                updateNotification()
                return START_STICKY
            } else {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        if (intent?.action == ACTION_SWITCH_SERVER) {
            Thread {
                runCatching {
                    val storagePath = filesDir.absolutePath + "/aurora"
                    AuroraCore.init(storagePath)
                    SubscriptionRepository.restoreSelectedServer(this)
                    val snap = AuroraCore.snapshot().getOrNull() ?: return@runCatching
                    val obj = JSONObject(snap)
                    val profiles = obj.optJSONArray("profiles") ?: return@runCatching
                    if (profiles.length() <= 1) return@runCatching
                    val current = if (obj.isNull("active")) 0 else obj.optInt("active", 0)
                    val nextIndex = (current + 1) % profiles.length()
                    VpnManager.connect(this, nextIndex)
                }
            }.start()
            return START_STICKY
        }

        if (intent?.action == ACTION_PAUSE_15M) {
            val gen = sessionGeneration.incrementAndGet()
            isConnected = false
            isConnecting = false
            _isConnectedFlow.value = false
            AuroraTileService.requestSync(this)
            stopStatsTicker()
            scheduleResumeAfterPause()
            serviceExecutor.execute {
                stopTunnel()
                if (sessionGeneration.get() == gen) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }

        if (intent?.action == "STOP") {
            val gen = sessionGeneration.incrementAndGet()
            cancelScheduledResume()
            isConnected = false
            isConnecting = false
            _isConnectedFlow.value = false
            AuroraTileService.requestSync(this)
            stopStatsTicker()
            clearSavedSession()
            serviceExecutor.execute {
                stopTunnel()
                if (sessionGeneration.get() == gen) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }

        cancelScheduledResume()
        val gen = sessionGeneration.incrementAndGet()

        var configJson = intent?.getStringExtra("config_json")
        if (configJson != null) {
            notifServerName = intent?.getStringExtra("server_name")
                ?.takeIf { it.isNotBlank() } ?: "Aurora Proxy"
            activeServerName = notifServerName
            notifHost = intent?.getStringExtra("server_host").orEmpty()
            notifPort = intent?.getIntExtra("server_port", 0) ?: 0
            notifProtocol = intent?.getStringExtra("server_protocol").orEmpty()
            saveSession(configJson)
        } else {
            configJson = loadSavedSession()
            if (configJson == null) {
                startForegroundCompat()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            activeServerName = notifServerName
        }

        isConnected = false
        isConnecting = true
        _isConnectedFlow.value = false
        AuroraTileService.requestSync(this)
        stopStatsTicker()
        lastNotificationKey = null
        notifPingMs = -1
        notifIp = ""
        txSpeedBps = 0L
        rxSpeedBps = 0L
        connectedSinceMs = System.currentTimeMillis()

        startForegroundCompat()
        _lastErrorFlow.value = null
        clearLogs()

        val targetConfig = configJson
        serviceExecutor.execute {
            synchronized(serviceLock) {
                if (sessionGeneration.get() != gen) return@synchronized
                try {
                    val hadPrevious = commandServer != null || tunFd != null
                    closeResourcesLocked()
                    if (hadPrevious) {
                        runCatching { Thread.sleep(180) }
                        if (sessionGeneration.get() != gen) return@synchronized
                    }

                    if (!isLibboxSetup) {
                        val options = SetupOptions().apply {
                            basePath = filesDir.absolutePath
                            workingPath = filesDir.absolutePath
                            tempPath = cacheDir.absolutePath
                            fixAndroidStack = true
                            logMaxLines = 300
                        }
                        Libbox.setup(options)
                        isLibboxSetup = true
                    }

                    refreshPhysicalNetwork()

                    val server = Libbox.newCommandServer(
                        AuroraCommandServerHandler { handleExternalServiceStop() },
                        this as PlatformInterface
                    )
                    server.start()
                    commandServer = server

                    val overrides = OverrideOptions().apply {
                        autoRedirect = false
                    }
                    server.startOrReloadService(targetConfig, overrides)

                    if (sessionGeneration.get() != gen) {
                        closeResourcesLocked()
                        return@synchronized
                    }

                    isConnected = true
                    isConnecting = false
                    activeServerName = notifServerName
                    connectedSinceMs = System.currentTimeMillis()
                    _isConnectedFlow.value = true
                    AuroraTileService.requestSync(this@AuroraVpnService)
                    lastNotificationKey = null
                    Log.i(TAG, "VPN started successfully")
                    startStatsTicker()
                    updateNotification()

                    val hostToCheck = notifHost
                    val portToCheck = notifPort
                    val protoToCheck = notifProtocol
                    if (hostToCheck.isNotBlank() && portToCheck in 1..65535) {
                        Thread {
                            val resolved = runCatching {
                                InetAddress.getByName(hostToCheck).hostAddress
                            }.getOrNull()
                            if (sessionGeneration.get() != gen) return@Thread
                            if (!resolved.isNullOrBlank()) {
                                notifIp = resolved
                                updateNotification()
                            }
                            val result = VpnManager.pingServer(
                                hostToCheck,
                                portToCheck,
                                protoToCheck,
                                isRu = isNotificationRussian()
                            )
                            if (sessionGeneration.get() != gen) return@Thread
                            if (result is ServerPingResult.Reachable) {
                                notifPingMs = result.latencyMs
                                updateNotification()
                            }
                        }.start()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start VPN", e)
                    if (sessionGeneration.get() == gen) {
                        _lastErrorFlow.value = e.message ?: "Не удалось запустить VPN"
                        clearSavedSession()
                        closeResourcesLocked()
                        isConnected = false
                        isConnecting = false
                        _isConnectedFlow.value = false
                        AuroraTileService.requestSync(this@AuroraVpnService)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }

        return START_STICKY
    }

    override fun onRevoke() {
        super.onRevoke()
        val gen = sessionGeneration.incrementAndGet()
        isConnected = false
        isConnecting = false
        _isConnectedFlow.value = false
        AuroraTileService.requestSync(this)
        stopStatsTicker()
        clearSavedSession()
        serviceExecutor.execute {
            stopTunnel()
            if (sessionGeneration.get() == gen) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isDestroyed = true
        sessionGeneration.incrementAndGet()
        isConnected = false
        isConnecting = false
        _isConnectedFlow.value = false
        AuroraTileService.requestSync(this)
        stopStatsTicker()
        dnsExecutor.shutdownNow()
        serviceExecutor.execute {
            stopTunnel()
        }
        serviceExecutor.shutdown()
        Log.i(TAG, "VpnService destroyed")
    }

    private fun handleExternalServiceStop() {
        val gen = sessionGeneration.incrementAndGet()
        isConnected = false
        isConnecting = false
        _isConnectedFlow.value = false
        AuroraTileService.requestSync(this)
        stopStatsTicker()
        clearSavedSession()
        if (!serviceExecutor.isShutdown) {
            serviceExecutor.execute {
                stopTunnel()
                if (sessionGeneration.get() == gen) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun stopTunnel() {
        stopStatsTicker()
        synchronized(serviceLock) {
            isConnected = false
            isConnecting = false
            _isConnectedFlow.value = false
            closeResourcesLocked()
        }
    }

    private fun closeResourcesLocked() {
        unregisterNetworkCallback()
        defaultInterfaceListener = null
        lastReportedIfaceName = null
        lastReportedIfaceIndex = -1

        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
                .onFailure { Log.e(TAG, "Error closing libbox service", it) }
            runCatching { server.close() }
                .onFailure { Log.e(TAG, "Error closing command server", it) }
        }

        val fd = tunFd
        tunFd = null
        if (fd != null) {
            runCatching { fd.close() }
                .onFailure { Log.e(TAG, "Error closing TUN fd", it) }
        }
    }

    override fun openTun(tunOptions: TunOptions): Int {
        val builder = Builder()
            .setSession("Aurora Proxy")

        val mtu = tunOptions.mtu
        if (mtu > 0) {
            builder.setMtu(mtu)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val inet4Address = tunOptions.inet4Address
        while (inet4Address.hasNext()) {
            val address = inet4Address.next()
            builder.addAddress(address.address(), address.prefix())
        }

        val inet6Address = tunOptions.inet6Address
        while (inet6Address.hasNext()) {
            val address = inet6Address.next()
            builder.addAddress(address.address(), address.prefix())
        }

        val includePackages = readStringIterator(tunOptions.includePackage)
        if (includePackages.isNotEmpty()) {
            for (pkg in includePackages) {
                runCatching { builder.addAllowedApplication(pkg) }
            }
        } else {
            runCatching { builder.addDisallowedApplication(packageName) }
            val excludePackages = readStringIterator(tunOptions.excludePackage)
            for (pkg in excludePackages) {
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }

        if (tunOptions.autoRoute) {

            val dnsServerAddress = tunOptions.dnsServerAddress
            while (dnsServerAddress.hasNext()) {
                val dnsAddr = dnsServerAddress.next()
                runCatching { builder.addDnsServer(dnsAddr) }
                    .onFailure { Log.w(TAG, "Failed to add DNS server $dnsAddr", it) }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var v4Count = 0
                val inet4RouteAddress = tunOptions.inet4RouteAddress
                while (inet4RouteAddress.hasNext()) {
                    val route = inet4RouteAddress.next()
                    builder.addRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                    v4Count++
                }
                if (v4Count == 0) {
                    val inet4RouteRange = tunOptions.inet4RouteRange
                    while (inet4RouteRange.hasNext()) {
                        val route = inet4RouteRange.next()
                        builder.addRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                        v4Count++
                    }
                }
                if (v4Count == 0) {
                    builder.addRoute("0.0.0.0", 0)
                }

                val inet4RouteExcludeAddress = tunOptions.inet4RouteExcludeAddress
                while (inet4RouteExcludeAddress.hasNext()) {
                    val route = inet4RouteExcludeAddress.next()
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                }

                var v6Count = 0
                val inet6RouteAddress = tunOptions.inet6RouteAddress
                while (inet6RouteAddress.hasNext()) {
                    val route = inet6RouteAddress.next()
                    builder.addRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                    v6Count++
                }
                if (v6Count == 0) {
                    val inet6RouteRange = tunOptions.inet6RouteRange
                    while (inet6RouteRange.hasNext()) {
                        val route = inet6RouteRange.next()
                        builder.addRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                    }
                }

                val inet6RouteExcludeAddress = tunOptions.inet6RouteExcludeAddress
                while (inet6RouteExcludeAddress.hasNext()) {
                    val route = inet6RouteExcludeAddress.next()
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(route.address()), route.prefix()))
                }
            } else {
                var v4Count = 0
                val inet4RouteRange = tunOptions.inet4RouteRange
                while (inet4RouteRange.hasNext()) {
                    val address = inet4RouteRange.next()
                    builder.addRoute(address.address(), address.prefix())
                    v4Count++
                }
                if (v4Count == 0) {
                    builder.addRoute("0.0.0.0", 0)
                }

                val inet6RouteRange = tunOptions.inet6RouteRange
                while (inet6RouteRange.hasNext()) {
                    val address = inet6RouteRange.next()
                    builder.addRoute(address.address(), address.prefix())
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && tunOptions.isHTTPProxyEnabled) {
            val bypass = readStringIterator(tunOptions.httpProxyBypassDomain)
            builder.setHttpProxy(
                ProxyInfo.buildDirectProxy(
                    tunOptions.httpProxyServer,
                    tunOptions.httpProxyServerPort,
                    bypass
                )
            )
        }

        val fd = builder.establish()
            ?: throw IllegalStateException("VpnService.Builder.establish() вернул null — проверьте разрешение VPN")
        tunFd = fd

        val rawFd = fd.fd
        Log.i(TAG, "TUN established: fd=$rawFd, mtu=$mtu")
        return rawFd
    }

    override fun autoDetectInterfaceControl(fd: Int) {
        val protected = protect(fd)
        if (!protected) {
            Log.w(TAG, "protect($fd) returned false!")
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        defaultInterfaceListener = listener
        lastReportedIfaceName = null
        lastReportedIfaceIndex = -1

        registerNetworkCallback()
        notifyDefaultInterfaceChanged(force = true)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        defaultInterfaceListener = null
        unregisterNetworkCallback()
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val list = mutableListOf<NetworkInterface>()
        val networkInfoByIface = collectAndroidLinkPropertiesByName()

        val sysIfaces = runCatching {
            Collections.list(JavaNetworkInterface.getNetworkInterfaces())
        }.getOrDefault(emptyList())

        for (iface in sysIfaces) {
            val name = iface.name ?: continue
            if (name.startsWith("tun") || runCatching { iface.isLoopback }.getOrDefault(false)) {
                continue
            }
            val isUp = runCatching { iface.isUp }.getOrDefault(false)
            if (!isUp) continue

            val addrStrings = iface.interfaceAddresses.mapNotNull { ia ->
                val host = ia.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                "$host/${ia.networkPrefixLength}"
            }
            if (addrStrings.isEmpty()) continue

            val linkInfo = networkInfoByIface[name]
            val caps = linkInfo?.second
            val lp = linkInfo?.first

            val ifaceType = when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> Libbox.InterfaceTypeWIFI
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> Libbox.InterfaceTypeCellular
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }
            val metered = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) } ?: false
            val dnsList = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()

            var flags = 1
            if (runCatching { iface.supportsMulticast() }.getOrDefault(false)) flags = flags or 16
            if (runCatching { iface.isPointToPoint }.getOrDefault(false)) flags = flags or 8
            flags = flags or 32
            list.add(
                NetworkInterface().apply {
                    index = iface.index
                    mtu = runCatching { iface.mtu }.getOrDefault(1500).coerceAtLeast(1280)
                    setName(name)
                    addresses = ListStringIterator(addrStrings)
                    setFlags(flags)
                    type = ifaceType
                    dnsServer = ListStringIterator(dnsList)
                    setMetered(metered)
                }
            )
        }

        return ListNetworkInterfaceIterator(list)
    }

    override fun localDNSTransport(): LocalDNSTransport {
        return AuroraLocalDnsTransport()
    }

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun clearDNSCache() {}

    override fun cancelNotification(tag: String?, id: Int) {}

    override fun checkPlatformShell() {}

    override fun createBridge(options: BridgeOptions?): BridgeSession? {
        throw UnsupportedOperationException("Bridge not supported")
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String?,
        sourcePort: Int,
        destinationAddress: String?,
        destinationPort: Int
    ): ConnectionOwner {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !sourceAddress.isNullOrBlank() &&
            !destinationAddress.isNullOrBlank()
        ) {
            val foundUid = runCatching {
                val src = InetAddress.getByName(sourceAddress)
                val dst = InetAddress.getByName(destinationAddress)
                connectivityManager.getConnectionOwnerUid(
                    ipProtocol,
                    java.net.InetSocketAddress(src, sourcePort),
                    java.net.InetSocketAddress(dst, destinationPort)
                )
            }.getOrDefault(android.os.Process.INVALID_UID)
            if (foundUid != android.os.Process.INVALID_UID) {
                val pkg = packageManager.getPackagesForUid(foundUid)?.firstOrNull().orEmpty()
                return ConnectionOwner().apply {
                    userId = foundUid
                    if (pkg.isNotEmpty()) {
                        processPath = pkg
                    }
                }
            }
        }
        throw UnsupportedOperationException("Connection owner not found")
    }

    override fun includeAllNetworks(): Boolean = false

    override fun lookupSFTPServer(): String? = null

    override fun lookupUser(username: String?): PlatformUser? {
        throw UnsupportedOperationException("lookupUser not supported")
    }

    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int
    ): ShellSession? {
        throw UnsupportedOperationException("Shell session not supported")
    }

    override fun readSystemSSHHostKey(): String? = null

    override fun readWIFIState(): WIFIState? = null

    override fun registerMyInterface(name: String?) {}

    override fun sendNotification(notification: io.nekohasekai.libbox.Notification) {

    }

    override fun startNeighborMonitor(listener: NeighborUpdateListener?) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) {}

    override fun tailscaleHostname(): String? = null

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true
    override fun usePlatformBridge(): Boolean = false
    override fun usePlatformShell(): Boolean = false

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshPhysicalNetwork()
                notifyDefaultInterfaceChanged(force = false)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                refreshPhysicalNetwork()
                notifyDefaultInterfaceChanged(force = false)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                refreshPhysicalNetwork()
                notifyDefaultInterfaceChanged(force = false)
            }

            override fun onLost(network: Network) {
                refreshPhysicalNetwork()
                notifyDefaultInterfaceChanged(force = false)
            }
        }

        networkCallback = cb
        runCatching {
            connectivityManager.registerNetworkCallback(request, cb)
        }.onFailure { e ->
            Log.w(TAG, "Failed to register network callback", e)
            networkCallback = null
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            connectivityManager.unregisterNetworkCallback(cb)
        }
    }

    @Suppress("DEPRECATION")
    private fun findBestPhysicalNetwork(): Network? {
        val candidates = connectivityManager.allNetworks.mapNotNull { net ->
            val caps = connectivityManager.getNetworkCapabilities(net) ?: return@mapNotNull null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            ) {
                return@mapNotNull null
            }
            val lp = connectivityManager.getLinkProperties(net)
            if (lp?.interfaceName.isNullOrBlank()) return@mapNotNull null
            val score =
                (if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 100 else 0) +
                    when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 30
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 20
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 10
                        else -> 1
                    }
            net to score
        }
        return candidates.maxByOrNull { it.second }?.first
    }

    private fun refreshPhysicalNetwork(): Network? {
        val best = findBestPhysicalNetwork()
        underlyingNetwork = best
        return best
    }

    private fun notifyDefaultInterfaceChanged(force: Boolean) {
        val listener = defaultInterfaceListener ?: return
        val net = underlyingNetwork ?: refreshPhysicalNetwork()
        if (net == null) {
            if (force || lastReportedIfaceName != "") {
                lastReportedIfaceName = ""
                lastReportedIfaceIndex = -1
                listener.updateDefaultInterface("", -1, false, false)
            }
            return
        }

        val lp = connectivityManager.getLinkProperties(net)
        val caps = connectivityManager.getNetworkCapabilities(net)
        val ifaceName = lp?.interfaceName.orEmpty()
        if (ifaceName.isEmpty()) return

        val ifaceIndex = runCatching {
            JavaNetworkInterface.getByName(ifaceName)?.index ?: -1
        }.getOrDefault(-1)
        val isExpensive = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) } ?: false

        if (force || ifaceName != lastReportedIfaceName || ifaceIndex != lastReportedIfaceIndex) {
            val hadPrevious = lastReportedIfaceName != null && lastReportedIfaceName != ifaceName
            lastReportedIfaceName = ifaceName
            lastReportedIfaceIndex = ifaceIndex
            Log.i(TAG, "Default physical interface: $ifaceName (idx=$ifaceIndex, metered=$isExpensive)")
            listener.updateDefaultInterface(ifaceName, ifaceIndex, isExpensive, false)
            if (hadPrevious && isConnected) {
                runCatching { commandServer?.resetNetwork() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun collectAndroidLinkPropertiesByName(): Map<String, Pair<LinkProperties, NetworkCapabilities?>> {
        val map = HashMap<String, Pair<LinkProperties, NetworkCapabilities?>>()
        for (net in connectivityManager.allNetworks) {
            val caps = connectivityManager.getNetworkCapabilities(net)
            if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == false) continue
            val lp = connectivityManager.getLinkProperties(net) ?: continue
            val name = lp.interfaceName ?: continue
            map[name] = lp to caps
        }
        return map
    }

    private inner class AuroraLocalDnsTransport : LocalDNSTransport {
        override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        override fun exchange(ctx: ExchangeContext, message: ByteArray) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                ctx.errorCode(1)
                return
            }
            val net = underlyingNetwork ?: refreshPhysicalNetwork()
            if (net == null) {
                ctx.errorCode(1)
                return
            }
            exchangeApi29(ctx, net, message)
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun exchangeApi29(ctx: ExchangeContext, network: Network, message: ByteArray) {
            try {
                DnsResolver.getInstance().rawQuery(
                    network,
                    message,
                    DnsResolver.FLAG_EMPTY,
                    dnsExecutor,
                    null,
                    object : DnsResolver.Callback<ByteArray> {
                        override fun onAnswer(answer: ByteArray, rcode: Int) {
                            ctx.rawSuccess(answer)
                        }

                        override fun onError(error: DnsResolver.DnsException) {
                            val cause = error.cause
                            if (cause is ErrnoException) {
                                ctx.errnoCode(cause.errno)
                            } else {
                                ctx.errorCode(1)
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "Local DNS rawQuery failed", e)
                ctx.errorCode(1)
            }
        }

        override fun lookup(ctx: ExchangeContext, network: String, domain: String) {
            dnsExecutor.execute {
                try {
                    val physical = underlyingNetwork ?: refreshPhysicalNetwork()
                    val addrs = if (physical != null) {
                        physical.getAllByName(domain)
                    } else {
                        InetAddress.getAllByName(domain)
                    }
                    val filtered = when (network) {
                        "ip4" -> addrs.filterIsInstance<Inet4Address>()
                        "ip6" -> addrs.filterIsInstance<Inet6Address>()
                        else -> addrs.toList()
                    }
                    val ips = filtered.mapNotNull { it.hostAddress }.filter { it.isNotBlank() }
                    if (ips.isEmpty()) {
                        ctx.errorCode(3)
                    } else {
                        ctx.success(ips.joinToString("\n"))
                    }
                } catch (e: Exception) {
                    val cause = e.cause
                    if (cause is ErrnoException) {
                        ctx.errnoCode(cause.errno)
                    } else {
                        ctx.errorCode(1)
                    }
                }
            }
        }
    }

    private fun readStringIterator(iterator: StringIterator?): List<String> {
        if (iterator == null) return emptyList()
        val list = mutableListOf<String>()
        while (iterator.hasNext()) {
            val v = iterator.next()
            if (!v.isNullOrBlank()) list.add(v)
        }
        return list
    }

    private class ListStringIterator(private val items: List<String>) : StringIterator {
        private var index = 0
        override fun hasNext(): Boolean = index < items.size
        override fun len(): Int = items.size
        override fun next(): String = items[index++]
    }

    private class ListNetworkInterfaceIterator(private val items: List<NetworkInterface>) : NetworkInterfaceIterator {
        private var index = 0
        override fun hasNext(): Boolean = index < items.size
        override fun next(): NetworkInterface = items[index++]
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Aurora Proxy VPN",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Aurora Proxy VPN tunnel"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            }

            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun isNotificationRussian(): Boolean {
        val language = getSharedPreferences("aurora_ui_prefs", Context.MODE_PRIVATE)
            .getString("language", "ru")
        return language != "en"
    }

    private fun saveSession(configJson: String) {
        getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_CONFIG, configJson)
            .putString(KEY_SERVER_NAME, notifServerName)
            .putString(KEY_SERVER_HOST, notifHost)
            .putInt(KEY_SERVER_PORT, notifPort)
            .putString(KEY_SERVER_PROTOCOL, notifProtocol)
            .apply()
    }

    private fun loadSavedSession(): String? {
        val prefs = getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        val config = prefs.getString(KEY_LAST_CONFIG, null)
        if (config.isNullOrBlank()) return null
        notifServerName = prefs.getString(KEY_SERVER_NAME, null)
            ?.takeIf { it.isNotBlank() } ?: "Aurora Proxy"
        notifHost = prefs.getString(KEY_SERVER_HOST, "").orEmpty()
        notifPort = prefs.getInt(KEY_SERVER_PORT, 0)
        notifProtocol = prefs.getString(KEY_SERVER_PROTOCOL, "").orEmpty()
        return config
    }

    private fun clearSavedSession() {
        getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    private fun startForegroundCompat() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val started = runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }.isSuccess
            if (!started) {
                runCatching { startForeground(NOTIFICATION_ID, notification) }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        runCatching {
            val ru = isNotificationRussian()
            val statsLine = if (isConnected) {
                "${formatDuration(ru)} · ↑ ${formatSpeed(txSpeedBps, ru)}  ↓ ${formatSpeed(rxSpeedBps, ru)}"
            } else {
                if (ru) "Устанавливаем защищённый туннель…" else "Establishing secure tunnel…"
            }
            val key = "$isConnected|$ru|$notifServerName|$notifIp|$notifPingMs|$statsLine"
            if (key == lastNotificationKey) return
            lastNotificationKey = key
            notificationManager.notify(NOTIFICATION_ID, createNotification())
        }
    }

    private fun startStatsTicker() {
        synchronized(statsLock) {
            stopStatsTickerLocked()
            if (isDestroyed) return
            lastSampleTx = TrafficStats.getTotalTxBytes()
            lastSampleRx = TrafficStats.getTotalRxBytes()
            lastSampleTimeMs = SystemClock.elapsedRealtime()
            val exec = Executors.newSingleThreadScheduledExecutor()
            statsExecutor = exec
            statsFuture = exec.scheduleWithFixedDelay({
                if (!isConnected || isDestroyed) return@scheduleWithFixedDelay

                if (powerManager?.isInteractive == false) return@scheduleWithFixedDelay
                val nowMs = SystemClock.elapsedRealtime()
                val curTx = TrafficStats.getTotalTxBytes()
                val curRx = TrafficStats.getTotalRxBytes()
                val dtMs = (nowMs - lastSampleTimeMs).coerceAtLeast(500L)
                txSpeedBps = if (curTx >= 0 && lastSampleTx >= 0 && curTx >= lastSampleTx) {
                    ((curTx - lastSampleTx) * 1000L) / dtMs
                } else {
                    0L
                }
                rxSpeedBps = if (curRx >= 0 && lastSampleRx >= 0 && curRx >= lastSampleRx) {
                    ((curRx - lastSampleRx) * 1000L) / dtMs
                } else {
                    0L
                }
                lastSampleTx = curTx
                lastSampleRx = curRx
                lastSampleTimeMs = nowMs
                updateNotification()
            }, 4L, 4L, TimeUnit.SECONDS)
        }
    }

    private fun stopStatsTicker() {
        synchronized(statsLock) {
            stopStatsTickerLocked()
        }
    }

    private fun stopStatsTickerLocked() {
        statsFuture?.cancel(true)
        statsFuture = null
        statsExecutor?.shutdownNow()
        statsExecutor = null
        txSpeedBps = 0L
        rxSpeedBps = 0L
    }

    private fun formatDuration(ru: Boolean): String {
        if (!isConnected || connectedSinceMs <= 0L) {
            return if (ru) "Подключение…" else "Connecting…"
        }
        val elapsedSec = ((System.currentTimeMillis() - connectedSinceMs) / 1000L).coerceAtLeast(0L)
        val totalMin = elapsedSec / 60L
        return when {
            totalMin < 1L -> if (ru) "<1 мин" else "<1 min"
            totalMin < 60L -> if (ru) "$totalMin мин" else "$totalMin min"
            else -> {
                val hours = totalMin / 60L
                val remMin = totalMin % 60L
                if (ru) "$hours ч $remMin мин" else "${hours}h ${remMin}m"
            }
        }
    }

    private fun formatSpeed(bps: Long, ru: Boolean): String {
        val locale = if (ru) localeRu else Locale.US
        return when {
            bps >= 1024L * 1024L -> {
                val mb = bps / (1024.0 * 1024.0)
                String.format(locale, "%.1f %s", mb, if (ru) "МБ/с" else "MB/s")
            }
            bps >= 1024L -> {
                val kb = bps / 1024.0
                String.format(locale, "%.1f %s", kb, if (ru) "КБ/с" else "KB/s")
            }
            else -> "$bps ${if (ru) "Б/с" else "B/s"}"
        }
    }

    private fun createNotification(): Notification {
        val ru = isNotificationRussian()
        val palette = AuroraPalettes.byId(AuroraVisualConfig.getThemeId(this))
        val accentArgb = palette.accent.toArgb()

        val status = when {
            isConnected -> if (ru) "Защищено" else "Protected"
            else -> if (ru) "Подключение…" else "Connecting…"
        }
        val statsLine = if (isConnected) {
            "${formatDuration(ru)} · ↑ ${formatSpeed(txSpeedBps, ru)}  ↓ ${formatSpeed(rxSpeedBps, ru)}"
        } else {
            if (ru) "Устанавливаем защищённый туннель…" else "Establishing secure tunnel…"
        }
        val detailLine = buildString {
            val address = when {
                notifIp.isNotBlank() -> notifIp
                notifHost.isNotBlank() -> notifHost
                else -> "Aurora Proxy"
            }
            append(address)
            if (notifPort > 0) append(":").append(notifPort)
            if (notifProtocol.isNotBlank()) {
                append(" · ")
                append(notifProtocol.uppercase())
            }
            if (notifPingMs >= 0) {
                append(" · ")
                append(if (ru) "$notifPingMs мс" else "$notifPingMs ms")
            }
        }

        val pauseLabel = if (ru) "Пауза 15 мин" else "Pause 15m"
        val switchLabel = if (ru) "Переключить" else "Switch"
        val disconnectLabel = if (ru) "Отключить" else "Disconnect"

        val mascotBitmap = cachedMascotBitmap?.takeIf { !it.isRecycled }
            ?: createMascotBitmap().also { cachedMascotBitmap = it }

        val pauseAction = Notification.Action.Builder(
            null,
            pauseLabel,
            pausePendingIntent()
        ).build()
        val switchAction = Notification.Action.Builder(
            null,
            switchLabel,
            switchServerPendingIntent()
        ).build()
        val disconnectAction = Notification.Action.Builder(
            null,
            disconnectLabel,
            disconnectPendingIntent()
        ).build()

        val builder = baseNotificationBuilder(accentArgb)
            .setLargeIcon(Icon.createWithBitmap(mascotBitmap))
            .setContentTitle(notifServerName)
            .setContentText(statsLine)
            .setStyle(Notification.BigTextStyle().bigText("$statsLine\n$status · $detailLine"))
            .addAction(pauseAction)
            .addAction(switchAction)
            .addAction(disconnectAction)

        if (isConnected && connectedSinceMs > 0L) {
            builder
                .setShowWhen(true)
                .setWhen(connectedSinceMs)
                .setUsesChronometer(true)
        } else {
            builder.setShowWhen(false)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            val shortChip = if (notifPingMs >= 0) {
                "${notifPingMs}ms"
            } else {
                if (isConnected) "VPN" else "…"
            }
            runCatching {
                builder.javaClass
                    .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
            }
            runCatching {
                builder.setShortCriticalText(shortChip)
            }
        }

        return builder.build()
    }

    private fun createMascotBitmap(): Bitmap {
        val size = 144
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size * 0.56f
        val r = size * 0.40f

        val hatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF19B2FA.toInt()
            style = Paint.Style.FILL
        }
        val hatPath = Path().apply {
            moveTo(cx - r * 0.54f, cy - r * 0.65f)
            quadTo(cx, cy - r * 1.48f, cx + r * 0.54f, cy - r * 0.65f)
            close()
        }
        canvas.drawPath(hatPath, hatPaint)
        canvas.drawCircle(cx + r * 0.16f, cy - r * 1.06f, r * 0.17f, hatPaint)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - r * 0.25f,
                cy - r * 0.28f,
                r * 1.35f,
                intArrayOf(0xFF5AD6FF.toInt(), 0xFF19B2FA.toInt(), 0xFF0985DE.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r, bodyPaint)

        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val eyeW = r * 0.27f
        val eyeH = r * 0.60f
        val eyeR = eyeW / 2f
        canvas.withRotation(-12f, cx, cy) {
            val leftX = cx - r * 0.28f
            val rightX = cx + r * 0.28f
            drawRoundRect(
                RectF(leftX - eyeW / 2f, cy - eyeH / 2f, leftX + eyeW / 2f, cy + eyeH / 2f),
                eyeR,
                eyeR,
                eyePaint
            )
            drawRoundRect(
                RectF(rightX - eyeW / 2f, cy - eyeH / 2f, rightX + eyeW / 2f, cy + eyeH / 2f),
                eyeR,
                eyeR,
                eyePaint
            )
        }
        return bitmap
    }

    private fun pausePendingIntent(): PendingIntent {
        val intent = Intent(this, AuroraVpnService::class.java).apply {
            action = ACTION_PAUSE_15M
        }
        return PendingIntent.getService(
            this,
            12,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun switchServerPendingIntent(): PendingIntent {
        val intent = Intent(this, AuroraVpnService::class.java).apply {
            action = ACTION_SWITCH_SERVER
        }
        return PendingIntent.getService(
            this,
            13,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun resumeFromPausePendingIntent(): PendingIntent {
        val intent = Intent(this, AuroraVpnService::class.java).apply {
            action = ACTION_RESUME_FROM_PAUSE
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                14,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                14,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private fun scheduleResumeAfterPause() {
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 15L * 60L * 1000L,
                resumeFromPausePendingIntent()
            )
        }
    }

    private fun cancelScheduledResume() {
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(resumeFromPausePendingIntent())
        }
    }

    private fun baseNotificationBuilder(accentArgb: Int): Notification.Builder {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        builder
            .setSmallIcon(R.drawable.ic_stat_aurora)
            .setContentIntent(openPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(accentArgb)
            .setColorized(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder
    }

    private fun openPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun disconnectPendingIntent(): PendingIntent {
        val intent = Intent(this, AuroraVpnService::class.java).apply {
            action = "STOP"
        }
        return PendingIntent.getService(
            this,
            11,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class AuroraCommandServerHandler(
    private val onServiceStop: () -> Unit = { AuroraVpnService.stop() }
) : CommandServerHandler {

    companion object {
        private const val TAG = "AuroraCommandServerHandler"
    }

    override fun serviceReload() {
        Log.i(TAG, "Service reload requested")
    }

    override fun serviceStop() {
        Log.i(TAG, "Service stop requested")
        onServiceStop()
    }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        Log.d(TAG, "System proxy: $enabled")
    }

    override fun getSystemProxyStatus(): SystemProxyStatus? = null

    override fun connectSSHAgent(): Int = -1

    override fun writeDebugMessage(message: String?) {
        if (!message.isNullOrBlank()) {
            Log.d(TAG, "libbox: $message")
            AuroraVpnService.appendLog(message)
        }
    }

    override fun triggerNativeCrash() {
        throw UnsupportedOperationException("Native crash triggered by libbox")
    }
}
