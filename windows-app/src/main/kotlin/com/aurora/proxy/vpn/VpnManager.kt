package com.aurora.proxy.vpn

import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.platform.DesktopContext as Context
import com.aurora.proxy.platform.DesktopPlatform
import java.util.Base64
import com.aurora.proxy.jni.AuroraCore
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

sealed class ServerPingResult {
    data class Reachable(val latencyMs: Int, val isUdpProbe: Boolean = false) : ServerPingResult()
    data class Unreachable(val reason: String) : ServerPingResult()
}

object VpnManager {
    private const val TAG = "VpnManager"
    const val LOCAL_PROXY_PORT = 20808
    private fun isRussian(context: Context): Boolean =
        context.getSharedPreferences("aurora_ui_prefs", Context.MODE_PRIVATE)
            .getString("language", "ru") != "en"

    fun connect(context: Context, profileIndex: Int = -1): Result<String> {
        return try {
            val snapshotJson = AuroraCore.snapshot()
                .getOrElse { return Result.failure(it) }

            val snapshot = JSONObject(snapshotJson)
            if (snapshot.has("error")) {
                return Result.failure(IllegalStateException(snapshot.getString("error")))
            }
            val profiles = snapshot.optJSONArray("profiles")
            if (profiles == null || profiles.length() == 0) {
                return Result.failure(
                    IllegalStateException(
                        if (isRussian(context)) {
                            "Нет сохранённых профилей. Сначала добавьте ключ или подписку."
                        } else {
                            "No saved profiles. Add a key or subscription first."
                        }
                    )
                )
            }

            val resolvedIndex = when {
                profileIndex in 0 until profiles.length() -> profileIndex
                !snapshot.isNull("active") -> snapshot.optInt("active", 0).coerceIn(0, profiles.length() - 1)
                else -> 0
            }

            AuroraCore.activate(resolvedIndex)

            val profile = profiles.getJSONObject(resolvedIndex)
            com.aurora.proxy.data.SubscriptionRepository.saveSelectedServer(
                context = context,
                source = profile.optString("source"),
                name = profile.optString("name"),
                host = profile.optString("host"),
                port = profile.optInt("port")
            )
            val connectionMode = com.aurora.proxy.data.NetworkRouting.loadConnectionMode(context)
            val splitConfig = com.aurora.proxy.data.NetworkRouting.loadSplit(context)
            val protection = com.aurora.proxy.data.NetworkRouting.loadProtection(context)
            val isRu = isRussian(context)
            val configJson = generateSingBoxConfig(profile, splitConfig, protection, connectionMode)
            
            AuroraVpnService.appendLog("Generated config (${connectionMode.value}) for ${profile.optString("name")}: ${configJson.take(240)}...")

            AuroraVpnService.clearError()
            AuroraVpnService.onSessionStarted(context)
            AuroraVpnService.start(
                configJson = configJson,
                serverName = profile.optString("name"),
                serverHost = profile.optString("host"),
                serverPort = profile.optInt("port"),
                serverProtocol = profile.optString("protocol"),
                localPort = LOCAL_PROXY_PORT,
                connectionMode = connectionMode,
                isRu = isRu,
            ).getOrThrow()

            Result.success(if (isRu) "Подключение запущено" else "Connection started")
        } catch (e: Exception) {
            AuroraVpnService.appendLog("Connection failed: ${e.message}")
            Result.failure(e)
        }
    }

    fun disconnect(context: Context): Result<String> {
        return try {
            AuroraVpnService.stop()
            Result.success(if (isRussian(context)) "VPN отключён" else "VPN disconnected")
        } catch (e: Exception) {
            AuroraVpnService.appendLog("Disconnect failed: ${e.message}")
            Result.failure(e)
        }
    }

    fun prepare(context: Context): Boolean {
        return true
    }

    fun pingServer(
        host: String,
        port: Int,
        protocol: String,
        timeoutMs: Int = 3500,
        isRu: Boolean = true
    ): ServerPingResult {
        if (host.isBlank() || host == "0.0.0.0" || host == "unknown" || port !in 1..65535) {
            return ServerPingResult.Unreachable(if (isRu) "Некорректный адрес" else "Invalid address")
        }
        val normalizedProto = protocol.lowercase()
        val isUdpProto = normalizedProto in setOf("hysteria2", "hy2", "hysteria", "hy", "tuic", "wireguard", "wg")

        return try {
            val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
            val dnsStart = System.nanoTime()
            val addr = InetAddress.getByName(cleanHost)
            val dnsElapsed = ((System.nanoTime() - dnsStart) / 1_000_000L).toInt()

            val tcpStart = System.nanoTime()
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(addr, port), timeoutMs)
                }
                val rtt = ((System.nanoTime() - tcpStart) / 1_000_000L).toInt().coerceAtLeast(1)
                ServerPingResult.Reachable(latencyMs = rtt, isUdpProbe = false)
            } catch (e: ConnectException) {
                val rtt = ((System.nanoTime() - tcpStart) / 1_000_000L).toInt().coerceAtLeast(1)
                if (isUdpProto) {

                    ServerPingResult.Reachable(latencyMs = rtt, isUdpProbe = true)
                } else {
                    ServerPingResult.Unreachable(if (isRu) "Порт закрыт" else "Port closed")
                }
            } catch (e: Exception) {
                if (isUdpProto && dnsElapsed in 1 until timeoutMs) {

                    val probePort = if (port != 443) 443 else 80
                    val fallbackStart = System.nanoTime()
                    val fallbackReachable = runCatching {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(addr, probePort), 2000)
                        }
                        true
                    }.getOrElse { ex -> ex is ConnectException }
                    if (fallbackReachable) {
                        val rtt = ((System.nanoTime() - fallbackStart) / 1_000_000L).toInt().coerceAtLeast(1)
                        return ServerPingResult.Reachable(latencyMs = rtt, isUdpProbe = true)
                    }
                }
                ServerPingResult.Unreachable(e.message?.take(40) ?: if (isRu) "Таймаут" else "Timeout")
            }
        } catch (e: Exception) {
            ServerPingResult.Unreachable(if (isRu) "DNS ошибка" else "DNS error")
        }
    }

    private fun generateSingBoxConfig(
        profile: JSONObject,
        splitConfig: com.aurora.proxy.data.SplitConfig = com.aurora.proxy.data.SplitConfig(),
        protection: com.aurora.proxy.data.ProtectionConfig = com.aurora.proxy.data.ProtectionConfig(),
        connectionMode: ConnectionMode = ConnectionMode.default,
    ): String {
        val params = profile.optJSONObject("params") ?: JSONObject()

        val extraOutbounds = mutableListOf<JSONObject>()
        val rawOutbound = params.optJSONObject("singbox_outbound")
        val proxyOutbound = if (rawOutbound != null) {
            val ob = JSONObject(rawOutbound.toString())
            val detourChain = ob.optJSONArray("_detour_chain")
            ob.remove("_detour_chain")
            ob.remove("_name")
            ob.remove("domain_strategy")
            val dr = ob.optString("domain_resolver")
            if (dr.isNotBlank() && dr != "dns-direct" && dr != "dns-remote") {
                ob.remove("domain_resolver")
            }
            if (detourChain != null) {
                for (i in 0 until detourChain.length()) {
                    detourChain.optJSONObject(i)?.let { hop ->
                        val cleanedHop = JSONObject(hop.toString()).apply {
                            remove("domain_strategy")
                            remove("_name")
                            val hopDr = optString("domain_resolver")
                            if (hopDr.isNotBlank() && hopDr != "dns-direct" && hopDr != "dns-remote") {
                                remove("domain_resolver")
                            }
                        }
                        extraOutbounds.add(cleanedHop)
                    }
                }
            }
            ob.apply { put("tag", "proxy") }
        } else {
            buildProxyOutbound(profile)
        }

        val root = JSONObject().apply {
            val protectionEnabled = protection.blockAds || protection.blockMalware
            put("log", JSONObject().apply {
                put("level", if (protectionEnabled) "debug" else "info")
                put("timestamp", true)
            })

            val remoteDnsServer = when {
                protection.blockAds -> "94.140.14.14"
                protection.blockMalware -> "1.1.1.2"
                else -> "1.1.1.1"
            }
            val blockedDomains = buildList {
                if (protection.blockAds) addAll(com.aurora.proxy.data.NetworkRouting.adAndTrackerDomains)
                if (protection.blockMalware) addAll(com.aurora.proxy.data.NetworkRouting.phishingAndMalwareDomains)
            }.distinct()

            val splitProcesses = splitConfig.packages
                .map { it.trim().substringAfterLast('/').substringAfterLast('\\') }
                .filter { it.isNotEmpty() }
                .distinct()
            val hasSplitExclude = splitConfig.mode == com.aurora.proxy.data.SplitMode.EXCLUDE && splitProcesses.isNotEmpty()
            val hasSplitInclude = splitConfig.mode == com.aurora.proxy.data.SplitMode.INCLUDE && splitProcesses.isNotEmpty()
            val localDomainSuffixes = listOf("local", "lan", "home.arpa", "internal", "localhost")

            put("dns", JSONObject().apply {
                put("servers", JSONArray().apply {
                    put(JSONObject().apply {
                        put("tag", "dns-remote")
                        put("type", "tcp")
                        put("server", remoteDnsServer)
                        put("detour", "proxy")
                    })
                    put(JSONObject().apply {
                        put("tag", "dns-direct")
                        put("type", "udp")
                        put("server", "1.1.1.1")
                    })
                    put(JSONObject().apply {
                        put("tag", "dns-local")
                        put("type", "local")
                    })
                })
                put("strategy", "prefer_ipv4")
                put("final", if (hasSplitInclude) "dns-direct" else "dns-remote")
                put("rules", JSONArray().apply {
                    put(JSONObject().apply {
                        put("domain_suffix", JSONArray(localDomainSuffixes))
                        put("server", "dns-local")
                    })
                    if (blockedDomains.isNotEmpty()) {
                        put(JSONObject().apply {
                            put("domain_suffix", JSONArray(blockedDomains))
                            put("action", "reject")
                        })
                    }
                    when {
                        hasSplitInclude -> {
                            put(JSONObject().apply {
                                put("process_name", JSONArray(splitProcesses))
                                put("server", "dns-remote")
                            })
                        }
                        hasSplitExclude -> {
                            put(JSONObject().apply {
                                put("process_name", JSONArray(splitProcesses))
                                put("server", "dns-direct")
                            })
                        }
                    }
                })
            })
            put("inbounds", JSONArray().apply {
                if (connectionMode == ConnectionMode.TUN) {
                    put(buildDesktopTunInbound())
                }
                put(JSONObject().apply {
                    put("type", "mixed")
                    put("tag", "mixed-in")
                    put("listen", "127.0.0.1")
                    put("listen_port", LOCAL_PROXY_PORT)
                    // On Linux we manage GNOME/KDE system proxy directly so it never conflicts
                    // with sing-box or pkexec; in TUN mode system proxy must stay disabled.
                    put("set_system_proxy", connectionMode == ConnectionMode.SYSTEM_PROXY && DesktopPlatform.isWindows)
                })
            })
            val isWireGuardEndpoint = proxyOutbound.optString("type").equals("wireguard", ignoreCase = true)
            if (isWireGuardEndpoint) {
                put("endpoints", JSONArray().apply {
                    put(normalizeWireGuardEndpoint(proxyOutbound))
                })
            }
            put("outbounds", JSONArray().apply {
                if (!isWireGuardEndpoint) {
                    put(proxyOutbound)
                }
                for (hop in extraOutbounds) {
                    put(hop)
                }
                put(JSONObject().apply {
                    put("type", "direct")
                    put("tag", "direct")
                })
            })

            put("route", JSONObject().apply {
                if (hasSplitExclude || hasSplitInclude) {
                    put("find_process", true)
                }
                put("rules", JSONArray().apply {
                    put(JSONObject().apply { put("action", "sniff") })
                    put(JSONObject().apply {
                        put("protocol", "dns")
                        put("action", "hijack-dns")
                    })
                    put(JSONObject().apply {
                        put("ip_is_private", true)
                        put("outbound", "direct")
                    })
                    put(JSONObject().apply {
                        put("domain_suffix", JSONArray(localDomainSuffixes))
                        put("outbound", "direct")
                    })
                    if (blockedDomains.isNotEmpty()) {
                        put(JSONObject().apply {
                            put("domain_suffix", JSONArray(blockedDomains))
                            put("action", "reject")
                        })
                    }
                    when {
                        hasSplitInclude -> {
                            put(JSONObject().apply {
                                put("process_name", JSONArray(splitProcesses))
                                put("action", "resolve")
                                put("server", "dns-remote")
                                put("strategy", "prefer_ipv4")
                            })
                            put(JSONObject().apply {
                                put("ip_is_private", true)
                                put("outbound", "direct")
                            })
                            put(JSONObject().apply {
                                put("process_name", JSONArray(splitProcesses))
                                put("outbound", "proxy")
                            })
                        }
                        hasSplitExclude -> {
                            put(JSONObject().apply {
                                put("process_name", JSONArray(splitProcesses))
                                put("outbound", "direct")
                            })
                            put(JSONObject().apply {
                                put("action", "resolve")
                                put("server", "dns-remote")
                                put("strategy", "prefer_ipv4")
                            })
                            put(JSONObject().apply {
                                put("ip_is_private", true)
                                put("outbound", "direct")
                            })
                        }
                        else -> {
                            put(JSONObject().apply {
                                put("action", "resolve")
                                put("server", "dns-remote")
                                put("strategy", "prefer_ipv4")
                            })
                            put(JSONObject().apply {
                                put("ip_is_private", true)
                                put("outbound", "direct")
                            })
                        }
                    }
                })
                put("final", if (hasSplitInclude) "direct" else "proxy")
                put("auto_detect_interface", true)
                put("default_domain_resolver", "dns-direct")
            })
        }

        return root.toString(2)
    }

    private fun buildDesktopTunInbound(): JSONObject {
        return JSONObject().apply {
            put("type", "tun")
            put("tag", "tun-in")
            put("interface_name", if (DesktopPlatform.isLinux) "aurora0" else "AuroraTUN")
            put("address", JSONArray().apply {
                put("172.19.0.1/30")
                put("fdfe:dcba:9876::1/126")
            })
            put("mtu", 1500)
            put("auto_route", true)
            put("strict_route", true)
            put("stack", "mixed")
        }
    }

    private fun buildProxyOutbound(profile: JSONObject): JSONObject {
        val protocol = profile.optString("protocol")
        val host = profile.optString("host")
        val port = profile.optInt("port")
        val params = profile.optJSONObject("params") ?: JSONObject()
        val source = profile.optString("source")
        val userInfo = extractUserInfo(source)

        return when (protocol.lowercase()) {
            "vless" -> buildVlessOutbound(host, port, userInfo, params)
            "vmess" -> buildVmessOutbound(host, port, userInfo, params)
            "trojan" -> buildTrojanOutbound(host, port, userInfo, params)
            "shadowsocks", "ss" -> buildShadowsocksOutbound(host, port, userInfo, params)
            "hysteria2", "hy2" -> buildHysteria2Outbound(host, port, userInfo, params)
            "hysteria", "hy" -> buildHysteria2Outbound(host, port, userInfo, params)
            "tuic" -> buildTuicOutbound(host, port, userInfo, params)
            "anytls" -> buildAnyTlsOutbound(host, port, userInfo, params)
            "wireguard", "wg" -> buildWireGuardOutbound(host, port, userInfo, params)
            "socks5", "socks" -> buildSocksOutbound(host, port, userInfo)
            else -> throw IllegalArgumentException("Неподдерживаемый протокол: $protocol")
        }
    }

    private fun extractUserInfo(source: String): String {
        val afterScheme = source.substringAfter("://", "")
        if (afterScheme.isEmpty()) return ""
        val authority = afterScheme.substringBefore("#").substringBefore("?")
        if (!authority.contains("@")) return ""
        return urlDecode(authority.substringBeforeLast("@"))
    }

    private fun buildVlessOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val uuid = userInfo.ifBlank { param(params, "uuid") }
        require(uuid.isNotBlank()) { "В профиле VLESS отсутствует UUID" }

        return JSONObject().apply {
            put("type", "vless")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            val flow = param(params, "flow").removeSuffix("-udp443")
            if (flow.isNotBlank() && flow != "none") {
                put("flow", flow)
            }
            put("packet_encoding", param(params, "packetEncoding").ifBlank { "xudp" })
            buildTlsObject(params, host, forceTls = false)?.let { put("tls", it) }
            buildTransportObject(params)?.let { put("transport", it) }
        }
    }

    private fun buildVmessOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val uuid = param(params, "uuid").ifBlank { userInfo }
        require(uuid.isNotBlank()) { "В профиле VMess отсутствует UUID" }

        return JSONObject().apply {
            put("type", "vmess")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("security", param(params, "security_method").ifBlank { "auto" })
            put("alter_id", param(params, "alterId").toIntOrNull() ?: 0)
            buildTlsObject(params, host, forceTls = false)?.let { put("tls", it) }
            buildTransportObject(params)?.let { put("transport", it) }
        }
    }

    private fun buildTrojanOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val password = userInfo.ifBlank { param(params, "password") }
        require(password.isNotBlank()) { "В профиле Trojan отсутствует пароль" }

        return JSONObject().apply {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            buildTlsObject(params, host, forceTls = true)?.let { put("tls", it) }
            buildTransportObject(params)?.let { put("transport", it) }
        }
    }

    private fun buildShadowsocksOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        var method = param(params, "method")
        var password = param(params, "password")

        if ((method.isBlank() || password.isBlank()) && userInfo.isNotBlank()) {
            val decoded = decodeBase64Any(userInfo) ?: userInfo
            val parts = decoded.split(":", limit = 2)
            if (parts.size == 2) {
                method = parts[0]
                password = parts[1]
            }
        }
        require(method.isNotBlank() && password.isNotBlank()) {
            "В профиле Shadowsocks отсутствуют method/password"
        }

        return JSONObject().apply {
            put("type", "shadowsocks")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("method", method)
            put("password", password)
        }
    }

    private fun buildHysteria2Outbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val password = userInfo.ifBlank { param(params, "password") }
        require(password.isNotBlank()) { "В профиле Hysteria2 отсутствует пароль" }

        return JSONObject().apply {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", host)
            val mport = param(params, "mport")
            if (mport.contains("-") || mport.contains(",")) {
                val portsArray = JSONArray()
                for (token in mport.split(",")) {
                    val t = token.trim()
                    if (t.contains("-")) {
                        portsArray.put(t.replace("-", ":"))
                    } else if (t.toIntOrNull() != null) {
                        portsArray.put("$t:$t")
                    }
                }
                if (portsArray.length() > 0) {
                    put("server_ports", portsArray)
                } else {
                    put("server_port", port)
                }
            } else {
                put("server_port", port)
            }
            put("password", password)
            buildTlsObject(params, host, forceTls = true)?.let { put("tls", it) }
            val obfsType = param(params, "obfs")
            if (obfsType.isNotBlank() && obfsType != "none") {
                put("obfs", JSONObject().apply {
                    put("type", obfsType)
                    val obfsPassword = param(params, "obfs-password")
                    if (obfsPassword.isNotBlank()) {
                        put("password", obfsPassword)
                    }
                })
            }
        }
    }

    private fun buildTuicOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val (uuid, password) = if (userInfo.contains(":")) {
            val parts = userInfo.split(":", limit = 2)
            parts[0] to parts[1]
        } else {
            param(params, "uuid").ifBlank { userInfo } to param(params, "password")
        }
        require(uuid.isNotBlank()) { "В профиле TUIC отсутствует UUID" }

        return JSONObject().apply {
            put("type", "tuic")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            if (password.isNotBlank()) put("password", password)
            val cc = param(params, "congestion_control")
            if (cc.isNotBlank()) put("congestion_control", cc)
            val udpRelayMode = param(params, "udp_relay_mode")
            if (udpRelayMode.isNotBlank()) put("udp_relay_mode", udpRelayMode)
            buildTlsObject(params, host, forceTls = true)?.let { put("tls", it) }
        }
    }

    private fun buildAnyTlsOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val password = userInfo.ifBlank { param(params, "password") }
        require(password.isNotBlank()) { "В профиле AnyTLS отсутствует пароль" }

        return JSONObject().apply {
            put("type", "anytls")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            buildTlsObject(params, host, forceTls = true)?.let { put("tls", it) }
        }
    }

    private fun normalizeWireGuardEndpoint(ob: JSONObject): JSONObject {
        if (ob.has("peers")) {
            return JSONObject(ob.toString()).apply {
                put("type", "wireguard")
                put("tag", "proxy")
            }
        }
        val peer = JSONObject().apply {
            put("address", ob.optString("server"))
            put("port", ob.optInt("server_port", 51820))
            val pubKey = ob.optString("peer_public_key").ifBlank { ob.optString("public_key") }
            if (pubKey.isNotBlank()) put("public_key", pubKey)
            val psk = ob.optString("pre_shared_key")
            if (psk.isNotBlank()) put("pre_shared_key", psk)
            ob.optJSONArray("reserved")?.let { put("reserved", it) }
            put("allowed_ips", JSONArray(listOf("0.0.0.0/0", "::/0")))
        }
        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", "proxy")
            val addr = ob.optJSONArray("local_address") ?: ob.optJSONArray("address") ?: JSONArray(listOf("10.0.0.2/32"))
            put("address", addr)
            val privKey = ob.optString("private_key")
            if (privKey.isNotBlank()) put("private_key", privKey)
            val mtu = ob.optInt("mtu", 0)
            if (mtu > 0) put("mtu", mtu)
            put("peers", JSONArray().apply { put(peer) })
        }
    }

    private fun buildWireGuardOutbound(
        host: String,
        port: Int,
        userInfo: String,
        params: JSONObject
    ): JSONObject {
        val privateKey = userInfo.ifBlank { param(params, "privateKey").ifBlank { param(params, "private_key") } }
        val peerPublicKey = param(params, "publickey").ifBlank { param(params, "public_key") }
        val preSharedKey = param(params, "presharedkey").ifBlank { param(params, "pre_shared_key") }
        val addressRaw = param(params, "address").ifBlank { "10.0.0.2/32" }
        val addresses = addressRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", "proxy")
            put("address", JSONArray(addresses))
            put("private_key", privateKey)
            val mtu = param(params, "mtu").toIntOrNull()
            if (mtu != null && mtu > 0) put("mtu", mtu)
            put("peers", JSONArray().apply {
                put(JSONObject().apply {
                    put("address", host)
                    put("port", port)
                    put("public_key", peerPublicKey)
                    if (preSharedKey.isNotBlank()) put("pre_shared_key", preSharedKey)
                    put("allowed_ips", JSONArray(listOf("0.0.0.0/0", "::/0")))
                    val reserved = param(params, "reserved")
                    if (reserved.isNotBlank()) {
                        val nums = reserved.split(",").mapNotNull { it.trim().toIntOrNull() }
                        if (nums.size == 3) put("reserved", JSONArray(nums))
                    }
                })
            })
        }
    }

    private fun buildSocksOutbound(
        host: String,
        port: Int,
        userInfo: String
    ): JSONObject {
        return JSONObject().apply {
            put("type", "socks")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("version", "5")
            if (userInfo.contains(":")) {
                val (user, pass) = userInfo.split(":", limit = 2)
                if (user.isNotBlank()) put("username", user)
                if (pass.isNotBlank()) put("password", pass)
            }
        }
    }

    private fun buildTlsObject(
        params: JSONObject,
        defaultHost: String,
        forceTls: Boolean
    ): JSONObject? {
        val security = param(params, "security").lowercase()
        val enabled = when {
            security == "none" -> false
            security == "tls" || security == "reality" -> true
            else -> forceTls
        }
        if (!enabled) return null

        val sni = param(params, "sni")
            .ifBlank { param(params, "serverName") }
            .ifBlank { param(params, "server_name") }
            .ifBlank { param(params, "peer") }
            .ifBlank { param(params, "host") }
            .ifBlank { if (isIpLiteral(defaultHost)) "" else defaultHost }
        val insecureVal = param(params, "allowInsecure").ifBlank { param(params, "insecure") }
        val insecure = insecureVal == "1" || insecureVal.equals("true", ignoreCase = true)
        val fp = param(params, "fp")
            .let { if (security == "reality" && it.isBlank()) "chrome" else it }
        val alpnRaw = param(params, "alpn")

        return JSONObject().apply {
            put("enabled", true)
            if (sni.isNotBlank()) put("server_name", sni)
            if (insecure) put("insecure", true)
            if (alpnRaw.isNotBlank()) {
                val alpnList = alpnRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (alpnList.isNotEmpty()) {
                    put("alpn", JSONArray(alpnList))
                }
            }
            if (fp.isNotBlank()) {
                put("utls", JSONObject().apply {
                    put("enabled", true)
                    put("fingerprint", fp)
                })
            }
            if (security == "reality") {
                val pbk = param(params, "pbk")
                val sid = param(params, "sid")
                put("reality", JSONObject().apply {
                    put("enabled", true)
                    put("public_key", pbk)
                    if (sid.isNotBlank()) put("short_id", sid)
                })
            }
        }
    }

    private fun buildTransportObject(params: JSONObject): JSONObject? {
        val type = param(params, "type").lowercase()
        val rawPath = param(params, "path")
        val hostHeader = param(params, "host")
        val serviceName = param(params, "serviceName")

        return when (type) {
            "", "tcp", "raw" -> {
                if (param(params, "headerType").lowercase() == "http") {
                    JSONObject().apply {
                        put("type", "http")
                        if (rawPath.isNotBlank()) put("path", rawPath)
                        if (hostHeader.isNotBlank()) {
                            put("host", JSONArray(hostHeader.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
                        }
                    }
                } else {
                    null
                }
            }
            "ws" -> {
                val edMatch = Regex("""([?&])ed=(\d+)""").find(rawPath)
                val maxEarlyData = edMatch?.groupValues?.getOrNull(2)?.toIntOrNull()
                val cleanPath = if (edMatch != null) {
                    rawPath
                        .replace(Regex("""\?ed=\d+&"""), "?")
                        .replace(Regex("""[?&]ed=\d+"""), "")
                        .ifBlank { "/" }
                } else {
                    rawPath
                }
                JSONObject().apply {
                    put("type", "ws")
                    if (cleanPath.isNotBlank()) put("path", cleanPath)
                    if (hostHeader.isNotBlank()) {
                        put("headers", JSONObject().apply {
                            put("Host", hostHeader)
                        })
                    }
                    if (maxEarlyData != null && maxEarlyData > 0) {
                        put("max_early_data", maxEarlyData)
                        put("early_data_header_name", "Sec-WebSocket-Protocol")
                    }
                }
            }
            "grpc" -> JSONObject().apply {
                put("type", "grpc")
                val grpcService = serviceName
                    .ifBlank { param(params, "service_name") }
                    .ifBlank { rawPath.trimStart('/') }
                if (grpcService.isNotBlank()) put("service_name", grpcService)
            }
            "http", "h2" -> JSONObject().apply {
                put("type", "http")
                if (rawPath.isNotBlank()) put("path", rawPath)
                if (hostHeader.isNotBlank()) {
                    put("host", JSONArray(hostHeader.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
                }
            }
            "httpupgrade" -> JSONObject().apply {
                put("type", "httpupgrade")
                if (rawPath.isNotBlank()) put("path", rawPath)
                if (hostHeader.isNotBlank()) put("host", hostHeader)
            }
            "xhttp", "splithttp" -> JSONObject().apply {
                put("type", "xhttp")
                if (rawPath.isNotBlank()) put("path", rawPath)
                if (hostHeader.isNotBlank()) put("host", hostHeader)
                val mode = param(params, "mode")
                if (mode.isNotBlank()) put("mode", mode)
            }
            else -> null
        }
    }

    private fun decodeBase64Any(text: String): String? {
        val compact = text.filterNot { it.isWhitespace() }
        val padded = when (compact.length % 4) {
            2 -> "$compact=="
            3 -> "$compact="
            else -> compact
        }
        return runCatching {
            val bytes = if (padded.contains('-') || padded.contains('_')) {
                Base64.getUrlDecoder().decode(padded)
            } else {
                Base64.getDecoder().decode(padded)
            }
            String(bytes, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun param(params: JSONObject, key: String): String {
        val raw = params.optString(key, "")
        return if (raw.isEmpty()) "" else urlDecode(raw)
    }

    private fun urlDecode(value: String): String {
        return runCatching { java.net.URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8) }.getOrDefault(value)
    }

    private fun isIpLiteral(host: String): Boolean {
        val h = host.trim().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h.contains(':')) return true
        val parts = h.split('.')
        return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }
}
