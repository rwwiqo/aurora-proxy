package com.aurora.proxy.vpn

import com.aurora.proxy.data.ConnectionMode
import com.aurora.proxy.data.NetworkRouting
import com.aurora.proxy.platform.DesktopContext
import com.aurora.proxy.platform.DesktopPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

data class EndpointProbe(
    val name: String,
    val ok: Boolean,
    val latencyMs: Int?,
    val detail: String
)

data class IpLocationInfo(
    val ip: String,
    val country: String?,
    val city: String?,
    val isp: String?
)

data class NetworkDiagnosticsReport(
    val timestamp: String,
    val isConnected: Boolean,
    val serverName: String?,
    val connectionMode: ConnectionMode,
    val tunnelIp: IpLocationInfo?,
    val directIp: IpLocationInfo?,
    val ipChanged: Boolean?,
    val dnsCheckOk: Boolean,
    val dnsResolvedSummary: String,
    val probes: List<EndpointProbe>,
    val platformSummary: String
) {
    fun formatText(isRu: Boolean): String = buildString {
        appendLine("Aurora Proxy — ${if (isRu) "Диагностика сети" else "Network Diagnostics"} ($timestamp)")
        appendLine("Platform: $platformSummary")
        appendLine(
            "Status: ${if (isConnected) "Connected" else "Disconnected"} | Mode: ${connectionMode.value}" +
                (serverName?.let { " | Server: $it" } ?: "")
        )
        if (tunnelIp != null) {
            val loc = listOfNotNull(tunnelIp.country, tunnelIp.city).joinToString(", ")
            appendLine("Active IP: ${tunnelIp.ip}" + (if (loc.isNotBlank()) " ($loc)" else "") + (tunnelIp.isp?.let { " · $it" } ?: ""))
        } else {
            appendLine("Active IP: unavailable")
        }
        if (directIp != null) {
            appendLine("Direct IP: ${directIp.ip} (masked: ${ipChanged == true})")
        }
        appendLine("DNS: ${if (dnsCheckOk) "OK" else "FAIL"} ($dnsResolvedSummary)")
        for (p in probes) {
            val lat = p.latencyMs?.let { "${it}ms" } ?: p.detail
            appendLine("Probe ${p.name}: ${if (p.ok) "OK" else "FAIL"} ($lat)")
        }
    }.trim()
}

object NetworkDiagnostics {

    suspend fun run(context: DesktopContext, isRu: Boolean): NetworkDiagnosticsReport = withContext(Dispatchers.IO) {
        val connected = AuroraVpnService.isConnected
        val mode = if (connected) AuroraVpnService.currentConnectionMode else NetworkRouting.loadConnectionMode(context)
        val serverName = AuroraVpnService.activeServerNameFlow.value

        val activeProxy: Proxy? = if (connected && mode == ConnectionMode.SYSTEM_PROXY) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", VpnManager.LOCAL_PROXY_PORT))
        } else {
            null
        }

        coroutineScope {
            val tunnelIpJob = async { fetchIpInfo(activeProxy) }
            val directIpJob = async {
                if (connected && mode == ConnectionMode.SYSTEM_PROXY) {
                    fetchIpInfo(Proxy.NO_PROXY)
                } else {
                    null
                }
            }
            val cfProbeJob = async { probeEndpoint("Cloudflare", "https://cp.cloudflare.com/generate_204", activeProxy, isRu) }
            val googleProbeJob = async { probeEndpoint("Google", "https://www.gstatic.com/generate_204", activeProxy, isRu) }
            val ghProbeJob = async { probeEndpoint("GitHub", "https://api.github.com/zen", activeProxy, isRu) }
            val dnsJob = async { runDnsCheck(isRu) }

            val tunnelIp = tunnelIpJob.await()
            val directIp = directIpJob.await()
            val ipChanged = if (tunnelIp != null && directIp != null) {
                tunnelIp.ip != directIp.ip
            } else {
                null
            }
            val (dnsOk, dnsSummary) = dnsJob.await()
            val probes = listOf(cfProbeJob.await(), googleProbeJob.await(), ghProbeJob.await())

            val osName = System.getProperty("os.name").orEmpty()
            val osArch = System.getProperty("os.arch").orEmpty()
            val session = if (DesktopPlatform.isLinux) {
                listOfNotNull(
                    System.getenv("XDG_CURRENT_DESKTOP")?.takeIf { it.isNotBlank() },
                    System.getenv("XDG_SESSION_TYPE")?.takeIf { it.isNotBlank() }
                ).joinToString(" / ").ifBlank { "Linux" }
            } else {
                osName
            }
            val ts = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))

            NetworkDiagnosticsReport(
                timestamp = ts,
                isConnected = connected,
                serverName = serverName,
                connectionMode = mode,
                tunnelIp = tunnelIp,
                directIp = directIp,
                ipChanged = ipChanged,
                dnsCheckOk = dnsOk,
                dnsResolvedSummary = dnsSummary,
                probes = probes,
                platformSummary = "$osName ($osArch) · $session"
            )
        }
    }

    private fun fetchIpInfo(proxy: Proxy?): IpLocationInfo? {
        // Primary: ipwho.is (HTTPS, JSON, includes country/city/ISP)
        runCatching {
            val text = httpGet("https://ipwho.is/", proxy, timeoutMs = 5500)
            val obj = JSONObject(text)
            if (obj.optBoolean("success", true)) {
                val ip = obj.optString("ip").trim()
                if (ip.isNotEmpty()) {
                    val conn = obj.optJSONObject("connection")
                    return IpLocationInfo(
                        ip = ip,
                        country = obj.optString("country").takeIf { it.isNotBlank() },
                        city = obj.optString("city").takeIf { it.isNotBlank() },
                        isp = conn?.optString("isp")?.takeIf { it.isNotBlank() }
                            ?: conn?.optString("org")?.takeIf { it.isNotBlank() }
                    )
                }
            }
        }
        // Fallback: api.ipify.org
        runCatching {
            val ip = httpGet("https://api.ipify.org", proxy, timeoutMs = 4500).trim()
            if (ip.isNotEmpty() && ip.length <= 64) {
                return IpLocationInfo(ip = ip, country = null, city = null, isp = null)
            }
        }
        return null
    }

    private fun probeEndpoint(name: String, url: String, proxy: Proxy?, isRu: Boolean): EndpointProbe {
        val start = System.nanoTime()
        return try {
            val conn = openConnection(url, proxy, timeoutMs = 5500)
            try {
                val code = conn.responseCode
                val elapsed = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
                if (code in 200..399) {
                    EndpointProbe(name = name, ok = true, latencyMs = elapsed, detail = "HTTP $code")
                } else {
                    EndpointProbe(name = name, ok = false, latencyMs = elapsed, detail = "HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val msg = e.message?.take(36) ?: if (isRu) "Таймаут" else "Timeout"
            EndpointProbe(name = name, ok = false, latencyMs = null, detail = msg)
        }
    }

    private fun runDnsCheck(isRu: Boolean): Pair<Boolean, String> {
        return try {
            val start = System.nanoTime()
            val addrs = InetAddress.getAllByName("one.one.one.one")
            val elapsed = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
            val ip = addrs.firstOrNull()?.hostAddress ?: "—"
            val ok = addrs.isNotEmpty()
            val label = if (isRu) "Резолв OK ($ip · ${elapsed} мс)" else "Resolve OK ($ip · ${elapsed} ms)"
            ok to label
        } catch (e: Exception) {
            val msg = e.message?.take(36) ?: if (isRu) "Ошибка DNS" else "DNS error"
            false to msg
        }
    }

    private fun httpGet(url: String, proxy: Proxy?, timeoutMs: Int): String {
        val conn = openConnection(url, proxy, timeoutMs)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(url: String, proxy: Proxy?, timeoutMs: Int): HttpURLConnection {
        val u = URI(url).toURL()
        val effectiveProxy = proxy ?: Proxy.NO_PROXY
        val conn = u.openConnection(effectiveProxy) as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "AuroraProxy-Diagnostics/1.1")
        return conn
    }
}
