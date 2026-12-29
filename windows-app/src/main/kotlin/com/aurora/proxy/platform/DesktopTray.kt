package com.aurora.proxy.platform

import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.jni.AuroraCore
import org.json.JSONArray
import org.json.JSONObject
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class TrayServerEntry(
    val index: Int,
    val name: String,
    val active: Boolean,
    val isFavorite: Boolean
)

data class TraySnapshot(
    val connected: Boolean,
    val activeServerName: String?,
    val connectionMode: ConnectionMode,
    val servers: List<TrayServerEntry>,
    val isWindowVisible: Boolean,
    val isRu: Boolean
) {
    val modeShort: String
        get() = if (connectionMode == ConnectionMode.TUN) "TUN" else "Proxy"

    val statusText: String
        get() = when {
            connected && activeServerName != null ->
                if (isRu) "● Подключено: $activeServerName"
                else "● Connected: $activeServerName"
            connected ->
                if (isRu) "● Подключено"
                else "● Connected"
            activeServerName != null ->
                if (isRu) "○ Отключено · $activeServerName"
                else "○ Disconnected · $activeServerName"
            else ->
                if (isRu) "○ Отключено"
                else "○ Disconnected"
        }

    val tooltipTitle: String
        get() = when {
            connected && activeServerName != null -> "Aurora Proxy — $activeServerName"
            connected -> "Aurora Proxy — ${if (isRu) "Подключено" else "Connected"}"
            else -> "Aurora Proxy — ${if (isRu) "Отключено" else "Disconnected"}"
        }

    val tooltipDesc: String
        get() = if (isRu) {
            "ЛКМ: открыть/скрыть · СКМ: вкл/выкл VPN"
        } else {
            "Left-click: show/hide · Middle-click: toggle VPN"
        }

    fun toNativeJson(): String {
        val serversArr = JSONArray()
        for (srv in servers) {
            val prefix = if (srv.isFavorite) "★ " else ""
            serversArr.put(JSONObject().apply {
                put("index", srv.index)
                put("name", prefix + srv.name)
                put("active", srv.active)
            })
        }
        return JSONObject().apply {
            put("connected", connected)
            put("status_label", statusText)
            put("tooltip", tooltipTitle)
            put("tooltip_desc", tooltipDesc)
            put("connect_label", if (isRu) "Подключить" else "Connect")
            put("reconnect_label", if (isRu) "Переподключить" else "Reconnect")
            put("disconnect_label", if (isRu) "Отключить" else "Disconnect")
            put("servers_label", if (isRu) "Серверы" else "Servers")
            put("servers", serversArr)
            put("mode_label", if (isRu) "Режим подключения" else "Connection mode")
            put("mode_proxy_label", if (isRu) "Системный прокси" else "System Proxy")
            put("mode_tun_label", if (isRu) "Системный туннель (TUN)" else "System Tunnel (TUN)")
            put("mode_is_tun", connectionMode == ConnectionMode.TUN)
            put("diagnostics_label", if (isRu) "Диагностика сети" else "Network Diagnostics")
            put(
                "toggle_window_label",
                if (isWindowVisible) {
                    if (isRu) "Свернуть в трей" else "Hide to Tray"
                } else {
                    if (isRu) "Открыть Aurora Proxy" else "Open Aurora Proxy"
                }
            )
            put("quit_label", if (isRu) "Выход" else "Quit")
        }.toString()
    }
}

interface TrayCallbacks {
    fun onToggleWindow()
    fun onToggleVpn()
    fun onConnect()
    fun onReconnect()
    fun onDisconnect()
    fun onSelectServer(index: Int)
    fun onSetMode(mode: ConnectionMode)
    fun onOpenDiagnostics()
    fun onQuit()
}

object DesktopTray {
    private val linuxNativeRunning = AtomicBoolean(false)
    private var linuxPollThread: Thread? = null

    @Volatile
    private var lastWatcherCheckMs: Long = 0L

    @Volatile
    private var cachedWatcherPresent: Boolean = false

    val isLinuxNativeActive: Boolean
        get() = linuxNativeRunning.get()

    fun loadBaseAppIcon(): BufferedImage {
        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("aurora-proxy.png")
            ?: DesktopTray::class.java.classLoader?.getResourceAsStream("aurora-proxy.png")
        if (stream != null) {
            val loaded = runCatching { stream.use { javax.imageio.ImageIO.read(it) } }.getOrNull()
            if (loaded != null) return loaded
        }
        val size = 64
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0x09, 0x0D, 0x16)
        g.fillRoundRect(2, 2, size - 4, size - 4, 18, 18)
        g.color = Color(0x19, 0xB2, 0xFA)
        g.fillOval(14, 14, size - 28, size - 28)
        g.dispose()
        return img
    }

    /**
     * Renders a crisp tray icon with a subtle connection status indicator dot in the bottom-right corner.
     */
    fun renderTrayIcon(baseIcon: BufferedImage, connected: Boolean, size: Int = 64): BufferedImage {
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(baseIcon, 0, 0, size, size, null)

        val dotSize = (size * 0.34).toInt().coerceAtLeast(10)
        val margin = (size * 0.04).toInt().coerceAtLeast(1)
        val dx = size - dotSize - margin
        val dy = size - dotSize - margin

        // Dark halo for contrast on both light and dark panels (Waybar, Plasma, Windows taskbar)
        g.color = Color(0x0B, 0x10, 0x1B, 235)
        g.fillOval(dx - 2, dy - 2, dotSize + 4, dotSize + 4)

        g.color = if (connected) Color(0x22, 0xE5, 0x8A) else Color(0x88, 0x99, 0xB0)
        g.fillOval(dx, dy, dotSize, dotSize)

        if (connected) {
            g.color = Color(0xA6, 0xFF, 0xD2, 190)
            g.stroke = BasicStroke(1.2f)
            g.drawOval(dx + 1, dy + 1, dotSize - 2, dotSize - 2)
        }
        g.dispose()
        return out
    }

    /**
     * Converts BufferedImage to network byte order ARGB32 bytes expected by StatusNotifierItem (ksni).
     */
    fun toArgb32Bytes(image: BufferedImage): ByteArray {
        val w = image.width
        val h = image.height
        val pixels = IntArray(w * h)
        image.getRGB(0, 0, w, h, pixels, 0, w)
        val bytes = ByteArray(w * h * 4)
        var offset = 0
        for (argb in pixels) {
            bytes[offset++] = ((argb ushr 24) and 0xFF).toByte()
            bytes[offset++] = ((argb ushr 16) and 0xFF).toByte()
            bytes[offset++] = ((argb ushr 8) and 0xFF).toByte()
            bytes[offset++] = (argb and 0xFF).toByte()
        }
        return bytes
    }

    /**
     * Loads up to [limit] servers for the tray quick-switch menu: favorites first, active always included.
     */
    fun loadQuickServers(context: DesktopContext, limit: Int = 10): List<TrayServerEntry> {
        return runCatching {
            val raw = AuroraCore.snapshot().getOrNull() ?: return emptyList()
            val obj = JSONObject(raw)
            val profiles = obj.optJSONArray("profiles") ?: return emptyList()
            if (profiles.length() == 0) return emptyList()

            val activeIdx = if (obj.isNull("active")) -1 else obj.optInt("active", -1)
            val favorites = SubscriptionRepository.getFavoriteSources(context)
            val all = ArrayList<TrayServerEntry>(profiles.length())

            for (i in 0 until profiles.length()) {
                val p = profiles.optJSONObject(i) ?: continue
                val rawName = p.optString("name").ifBlank { p.optString("host") }
                val cleanName = SubscriptionRepository.cleanServerName(rawName).ifBlank { rawName }
                val source = p.optString("source")
                all.add(
                    TrayServerEntry(
                        index = i,
                        name = cleanName.take(42),
                        active = (i == activeIdx),
                        isFavorite = source.isNotEmpty() && source in favorites
                    )
                )
            }

            val prioritized = all.sortedWith(
                compareByDescending<TrayServerEntry> { it.isFavorite }
                    .thenByDescending { it.active }
                    .thenBy { it.index }
            )
            val trimmed = prioritized.take(limit).toMutableList()
            val activeEntry = all.firstOrNull { it.active }
            if (activeEntry != null && trimmed.none { it.index == activeEntry.index }) {
                if (trimmed.size >= limit) trimmed.removeAt(trimmed.lastIndex)
                trimmed.add(0, activeEntry)
            }
            trimmed
        }.getOrDefault(emptyList())
    }

    fun startLinuxNative(
        snapshot: TraySnapshot,
        baseIcon: BufferedImage,
        callbacks: TrayCallbacks
    ): Boolean {
        if (!DesktopPlatform.isLinux) return false
        val iconImg = renderTrayIcon(baseIcon, snapshot.connected, size = 64)
        val started = AuroraCore.trayStart(
            stateJson = snapshot.toNativeJson(),
            iconArgb = toArgb32Bytes(iconImg),
            width = iconImg.width,
            height = iconImg.height
        )
        if (!started) return false

        if (linuxNativeRunning.compareAndSet(false, true)) {
            linuxPollThread = Thread({
                while (linuxNativeRunning.get()) {
                    val raw = AuroraCore.trayPollEvent(1500) ?: continue
                    dispatchNativeEvent(raw, callbacks)
                }
            }, "aurora-linux-tray").apply {
                isDaemon = true
                start()
            }
        }
        return true
    }

    fun updateLinuxNative(snapshot: TraySnapshot, baseIcon: BufferedImage) {
        if (!linuxNativeRunning.get()) return
        val iconImg = renderTrayIcon(baseIcon, snapshot.connected, size = 64)
        AuroraCore.trayUpdate(
            stateJson = snapshot.toNativeJson(),
            iconArgb = toArgb32Bytes(iconImg),
            width = iconImg.width,
            height = iconImg.height
        )
    }

    fun stopLinuxNative() {
        if (linuxNativeRunning.compareAndSet(true, false)) {
            AuroraCore.trayStop()
            linuxPollThread?.interrupt()
            linuxPollThread = null
        }
    }

    /**
     * Checks whether any StatusNotifierWatcher (Waybar, Quickshell, AGS, KDE Plasma, GNOME AppIndicator,
     * XFCE, Swaybar, Polybar, etc.) is currently active on the Linux session D-Bus.
     * Invokes D-Bus utilities directly via ProcessBuilder (shell-agnostic: works under bash/zsh/fish/nu/sh).
     */
    fun hasLinuxTrayHost(forceRefresh: Boolean = false): Boolean {
        if (!DesktopPlatform.isLinux) return false
        val now = System.currentTimeMillis()
        if (!forceRefresh && now - lastWatcherCheckMs < 4000L) {
            return cachedWatcherPresent
        }
        val detected = checkDbusNameOwner("org.kde.StatusNotifierWatcher") ||
            checkDbusNameOwner("org.freedesktop.StatusNotifierWatcher")
        cachedWatcherPresent = detected
        lastWatcherCheckMs = now
        return detected
    }

    private fun checkDbusNameOwner(busName: String): Boolean {
        // 1. busctl (systemd — present on Arch, Fedora, Ubuntu, NixOS, openSUSE)
        if (runDbusCheck(listOf("busctl", "--user", "status", busName))) return true
        // 2. dbus-send (dbus package — present on virtually all Linux distros)
        if (runDbusOutputContains(
                listOf(
                    "dbus-send", "--session", "--dest=org.freedesktop.DBus", "--type=method_call",
                    "--print-reply", "/org/freedesktop/DBus", "org.freedesktop.DBus.NameHasOwner",
                    "string:$busName"
                ),
                "boolean true"
            )
        ) return true
        // 3. gdbus (GLib — present on GNOME/XFCE/GTK setups)
        if (runDbusOutputContains(
                listOf(
                    "gdbus", "call", "--session", "--dest", "org.freedesktop.DBus",
                    "--object-path", "/org/freedesktop/DBus",
                    "--method", "org.freedesktop.DBus.NameHasOwner", busName
                ),
                "true"
            )
        ) return true
        return false
    }

    private fun runDbusCheck(cmd: List<String>): Boolean {
        return runCatching {
            val proc = ProcessBuilder(cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val finished = proc.waitFor(1200, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return false
            }
            proc.exitValue() == 0
        }.getOrDefault(false)
    }

    private fun runDbusOutputContains(cmd: List<String>, needle: String): Boolean {
        return runCatching {
            val proc = ProcessBuilder(cmd)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val outFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { proc.inputStream.bufferedReader(Charsets.UTF_8).readText() }.getOrDefault("")
            }
            val finished = proc.waitFor(1200, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                outFuture.cancel(true)
                return false
            }
            val out = runCatching { outFuture.get(300, TimeUnit.MILLISECONDS) }.getOrDefault("")
            proc.exitValue() == 0 && out.contains(needle, ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun dispatchNativeEvent(rawJson: String, callbacks: TrayCallbacks) {
        runCatching {
            val obj = JSONObject(rawJson)
            when (obj.optString("type")) {
                "toggle_window" -> callbacks.onToggleWindow()
                "toggle_vpn" -> callbacks.onToggleVpn()
                "connect" -> callbacks.onConnect()
                "reconnect" -> callbacks.onReconnect()
                "disconnect" -> callbacks.onDisconnect()
                "select_server" -> {
                    val idx = obj.optInt("index", -1)
                    if (idx >= 0) callbacks.onSelectServer(idx)
                }
                "set_mode" -> {
                    val mode = if (obj.optString("mode") == "tun") {
                        ConnectionMode.TUN
                    } else {
                        ConnectionMode.SYSTEM_PROXY
                    }
                    callbacks.onSetMode(mode)
                }
                "diagnostics" -> callbacks.onOpenDiagnostics()
                "quit" -> callbacks.onQuit()
            }
        }
    }
}
