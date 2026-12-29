package com.aurora.proxy.data

import com.aurora.proxy.platform.DesktopContext as Context
import com.aurora.proxy.platform.DesktopPlatform
import java.util.Base64
import com.aurora.proxy.jni.AuroraCore
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

data class ImportSummary(
    val addedCount: Int,
    val totalParsed: Int,
    val skippedErrors: Int,
    val firstError: String?,
    val isUrlSubscription: Boolean
)

data class SubscriptionUserInfo(
    val uploadBytes: Long?,
    val downloadBytes: Long?,
    val totalBytes: Long?,
    val expireEpochSeconds: Long?
)

data class SubscriptionEntry(
    val url: String,
    val title: String,
    val userInfoRaw: String?,
    val sources: Set<String>,
    val updatedAtMs: Long
) {
    val userInfo: SubscriptionUserInfo?
        get() = userInfoRaw?.let { SubscriptionRepository.parseUserInfo(it) }
}

object SubscriptionRepository {
    private const val PREFS_NAME = "aurora_prefs"
    private const val KEY_SUB_URLS = "subscription_urls"
    private const val KEY_SUB_ENTRIES = "subscription_entries"
    private const val KEY_MANUAL_SOURCES = "manual_profile_sources"
    private const val KEY_SUB_USERINFO = "subscription_userinfo"
    private const val KEY_SELECTED_SERVER_SOURCE = "selected_server_source"
    private const val KEY_SELECTED_SERVER_NAME = "selected_server_name"
    private const val KEY_SELECTED_SERVER_HOST_PORT = "selected_server_host_port"
    private const val KEY_FAVORITE_SOURCES = "favorite_server_sources"

    private const val ROLE_WORDS_PATTERN =
        "main|primary|default|reserve|reserved|secondary|backup|fallback|cascade|cascad|relay|bridge|chain|основной|резерв|резервный|бэкап"

    private val PRIMARY_ROLE_WORDS = setOf("main", "primary", "default", "основной")

    private val TRAILING_ROLE_PAREN_REGEX = Regex(
        """\s*[\[(]\s*($ROLE_WORDS_PATTERN)(?:[\s_-]*\d+)?\s*[)\]]\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_ROLE_SEP_REGEX = Regex(
        """(?:\s*[-_|/]+\s*|\s+)($ROLE_WORDS_PATTERN)(?:[\s_-]*\d+)?\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun cleanServerNameAndPriority(rawName: String): Pair<String, Int> {
        var current = rawName.trim()
        var bestPriority = 1
        while (true) {
            val match = TRAILING_ROLE_PAREN_REGEX.find(current)
                ?: TRAILING_ROLE_SEP_REGEX.find(current)
                ?: break
            val roleWord = match.groupValues[1].lowercase()
            val rolePriority = if (roleWord in PRIMARY_ROLE_WORDS) 0 else 2
            bestPriority = if (bestPriority == 2 || rolePriority == 2) 2 else 0
            val candidate = current.substring(0, match.range.first).trim()
            if (candidate.isEmpty()) break
            current = candidate
        }

        return current to bestPriority
    }

    fun cleanServerName(rawName: String): String = cleanServerNameAndPriority(rawName).first

    fun deduplicateExistingProfiles(): Boolean {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return false
        val snapshot = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return false
        val profiles = snapshot.optJSONArray("profiles") ?: return false
        if (profiles.length() <= 1) return false
        val activeIndex = if (snapshot.isNull("active")) -1 else snapshot.optInt("active", -1)
        val activeCleanKey = if (activeIndex in 0 until profiles.length()) {
            cleanServerName(profiles.getJSONObject(activeIndex).optString("name")).lowercase()
        } else {
            null
        }

        val bestByKey = LinkedHashMap<String, Pair<Int, Int>>()
        val toRemove = mutableListOf<Int>()

        for (i in 0 until profiles.length()) {
            val rawName = profiles.optJSONObject(i)?.optString("name").orEmpty()
            if (rawName.isBlank()) continue
            val (cleanName, priority) = cleanServerNameAndPriority(rawName)
            val key = cleanName.lowercase()
            val existing = bestByKey[key]
            if (existing == null) {
                bestByKey[key] = i to priority
            } else if (priority < existing.second) {
                toRemove.add(existing.first)
                bestByKey[key] = i to priority
            } else {
                toRemove.add(i)
            }
        }

        if (toRemove.isEmpty()) return false

        for (idx in toRemove.sortedDescending()) {
            AuroraCore.removeProfile(idx)
        }

        if (activeCleanKey != null) {
            val updatedSnapshot = AuroraCore.snapshot().getOrNull()
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            val updatedProfiles = updatedSnapshot?.optJSONArray("profiles")
            if (updatedProfiles != null) {
                for (i in 0 until updatedProfiles.length()) {
                    val key = cleanServerName(updatedProfiles.optJSONObject(i)?.optString("name").orEmpty()).lowercase()
                    if (key == activeCleanKey) {
                        AuroraCore.activate(i)
                        break
                    }
                }
            }
        }

        AuroraCore.saveProfiles()
        return true
    }

    fun parseUserInfo(raw: String): SubscriptionUserInfo? = parseUserInfoHeader(raw)

    fun getSubscriptionEntries(context: Context): List<SubscriptionEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SUB_ENTRIES, null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val url = obj.optString("url").trim()
                        if (url.isEmpty()) continue
                        val title = obj.optString("title").trim().ifEmpty { deriveTitleFromUrl(url) }
                        val userInfoRaw = obj.optString("userInfoRaw").takeIf { it.isNotBlank() }
                        val sourcesArr = obj.optJSONArray("sources")
                        val sources = buildSet {
                            if (sourcesArr != null) {
                                for (j in 0 until sourcesArr.length()) {
                                    val s = sourcesArr.optString(j)
                                    if (s.isNotEmpty()) add(s)
                                }
                            }
                        }
                        val updatedAt = obj.optLong("updatedAtMs", 0L)
                        add(SubscriptionEntry(url, title, userInfoRaw, sources, updatedAt))
                    }
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }

        val legacyUrls = getSavedSubscriptionUrls(context)
        if (legacyUrls.isEmpty()) return emptyList()
        val legacyInfo = prefs.getString(KEY_SUB_USERINFO, null)
        return legacyUrls.mapIndexed { idx, url ->
            SubscriptionEntry(
                url = url,
                title = deriveTitleFromUrl(url),
                userInfoRaw = if (idx == 0) legacyInfo else null,
                sources = emptySet(),
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    private fun saveSubscriptionEntries(context: Context, entries: List<SubscriptionEntry>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonArr = JSONArray().apply {
            entries.forEach { entry ->
                put(
                    JSONObject().apply {
                        put("url", entry.url)
                        put("title", entry.title)
                        put("userInfoRaw", entry.userInfoRaw ?: "")
                        put("sources", JSONArray(entry.sources.toList()))
                        put("updatedAtMs", entry.updatedAtMs)
                    }
                )
            }
        }
        val urlsArr = JSONArray(entries.map { it.url })
        prefs.edit()
            .putString(KEY_SUB_ENTRIES, jsonArr.toString())
            .putString(KEY_SUB_URLS, urlsArr.toString())
            .apply()
    }

    fun getSourceToSubscriptionMap(context: Context): Map<String, SubscriptionEntry> {
        val map = LinkedHashMap<String, SubscriptionEntry>()
        for (entry in getSubscriptionEntries(context)) {
            for (src in entry.sources) {
                map[src] = entry
            }
        }
        return map
    }

    fun getSavedSubscriptionUrls(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SUB_URLS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i).trim()
                    if (u.isNotEmpty()) add(u)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveSubscriptionUrl(context: Context, url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        val current = getSavedSubscriptionUrls(context).toMutableList()
        if (trimmed !in current) {
            current.add(trimmed)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SUB_URLS, JSONArray(current).toString()).apply()
        }
    }

    fun clearSavedSubscriptionUrls(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_SUB_URLS)
            .remove(KEY_SUB_ENTRIES)
            .remove(KEY_SUB_USERINFO)
            .apply()
    }

    fun removeSubscription(context: Context, url: String) {
        val entries = getSubscriptionEntries(context).toMutableList()
        val target = entries.firstOrNull { it.url == url } ?: return
        entries.removeAll { it.url == url }

        val keepSources = buildSet {
            addAll(getManualSources(context))
            entries.forEach { addAll(it.sources) }
        }
        val toRemove = target.sources - keepSources
        if (toRemove.isNotEmpty()) {
            removeProfilesBySources(toRemove)
            AuroraCore.saveProfiles()
            if (restoreSelectedServer(context) == null) {
                ensureActiveProfileSelected(preferredName = getActiveProfileName())
            }
        }

        saveSubscriptionEntries(context, entries)
        val latestInfo = entries.lastOrNull { !it.userInfoRaw.isNullOrBlank() }?.userInfoRaw
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (latestInfo != null) putString(KEY_SUB_USERINFO, latestInfo)
                else remove(KEY_SUB_USERINFO)
            }
            .apply()
    }

    fun getSubscriptionUserInfo(context: Context): SubscriptionUserInfo? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SUB_USERINFO, null) ?: return null
        return parseUserInfoHeader(raw)
    }

    fun importInput(context: Context, input: String): Result<ImportSummary> {
        return runCatching {
            val trimmed = input.trim()
            val isUrl = trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)

            var fetchedSub: FetchedSubscription? = null
            val rawPayload = if (isUrl) {
                val fetched = fetchSubscriptionText(context, trimmed)
                fetchedSub = fetched
                saveSubscriptionUrl(context, trimmed)
                fetched.userInfoHeader?.let { header ->
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_SUB_USERINFO, header)
                        .apply()
                }
                fetched.body
            } else {
                trimmed
            }

            removeDummyErrorProfiles()

            if (isUrl) {
                val existingEntries = getSubscriptionEntries(context)
                val oldEntry = existingEntries.firstOrNull { it.url == trimmed }
                if (oldEntry != null && oldEntry.sources.isNotEmpty()) {
                    val otherSources = buildSet {
                        addAll(getManualSources(context))
                        existingEntries.filter { it.url != trimmed }.forEach { addAll(it.sources) }
                    }
                    removeProfilesBySources(oldEntry.sources - otherSources)
                }
            }

            val beforeSources = currentSourcesSet()
            val summary = parseAndImportPayload(
                rawPayload = rawPayload,
                isUrlSubscription = isUrl
            )
            val afterSources = currentSourcesSet()
            val newlyAdded = afterSources - beforeSources

            if (isUrl && fetchedSub != null) {
                val entries = getSubscriptionEntries(context).toMutableList()
                val title = deriveTitle(trimmed, fetchedSub.profileTitle)
                val newEntry = SubscriptionEntry(
                    url = trimmed,
                    title = title,
                    userInfoRaw = fetchedSub.userInfoHeader,
                    sources = newlyAdded,
                    updatedAtMs = System.currentTimeMillis()
                )
                val idx = entries.indexOfFirst { it.url == trimmed }
                if (idx >= 0) entries[idx] = newEntry else entries.add(newEntry)
                saveSubscriptionEntries(context, entries)
            } else if (!isUrl && newlyAdded.isNotEmpty()) {

                addManualSources(context, newlyAdded)
            }

            validateNotAllDummy()
            deduplicateExistingProfiles()
            AuroraCore.saveProfiles().getOrThrow()
            ensureActiveProfileSelected(preferredName = null)
            summary
        }
    }

    fun refreshSingleSubscription(context: Context, url: String): Result<ImportSummary> {
        return importInput(context, url)
    }

    fun refreshAllSubscriptions(context: Context): Result<ImportSummary> {
        return runCatching {
            val existingEntries = getSubscriptionEntries(context)
            val urls = if (existingEntries.isNotEmpty()) {
                existingEntries.map { it.url }
            } else {
                getSavedSubscriptionUrls(context)
            }
            if (urls.isEmpty()) {
                throw IllegalStateException("Нет сохранённой ссылки на подписку. Добавьте её через «+ Подписка».")
            }

            val fetchedList = urls.map { url ->
                url to fetchSubscriptionText(context, url)
            }

            val preferredName = getActiveProfileName()
            val manualSources = getManualSources(context)

            removeSubscriptionProfiles(manualSources)

            var totalAdded = 0
            var totalParsed = 0
            var totalErrors = 0
            var firstErr: String? = null
            val updatedEntries = mutableListOf<SubscriptionEntry>()
            for ((url, fetched) in fetchedList) {
                fetched.userInfoHeader?.let { header ->
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_SUB_USERINFO, header)
                        .apply()
                }
                val beforeSources = currentSourcesSet()
                val res = parseAndImportPayload(fetched.body, isUrlSubscription = true)
                val afterSources = currentSourcesSet()
                val subSources = afterSources - beforeSources

                updatedEntries.add(
                    SubscriptionEntry(
                        url = url,
                        title = deriveTitle(url, fetched.profileTitle),
                        userInfoRaw = fetched.userInfoHeader,
                        sources = subSources,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                totalAdded += res.addedCount
                totalParsed += res.totalParsed
                totalErrors += res.skippedErrors
                if (firstErr == null && res.firstError != null) {
                    firstErr = res.firstError
                }
            }

            saveSubscriptionEntries(context, updatedEntries)
            validateNotAllDummy()
            deduplicateExistingProfiles()
            AuroraCore.saveProfiles().getOrThrow()
            if (restoreSelectedServer(context) == null) {
                ensureActiveProfileSelected(preferredName = preferredName)
            }

            ImportSummary(
                addedCount = totalAdded,
                totalParsed = totalParsed,
                skippedErrors = totalErrors,
                firstError = firstErr,
                isUrlSubscription = true
            )
        }
    }

    private fun parseAndImportPayload(
        rawPayload: String,
        isUrlSubscription: Boolean
    ): ImportSummary {
        val cleaned = rawPayload.trim().trimStart('\uFEFF')
        val decodedPayload = (tryDecodeBase64(cleaned) ?: cleaned).trim().trimStart('\uFEFF')

        return when {
            looksLikeJson(decodedPayload) -> {
                val jsonResult = runCatching { importSingBoxJsonProfiles(decodedPayload) }
                val count = jsonResult.getOrDefault(0)
                if (count > 0) {
                    ImportSummary(
                        addedCount = count,
                        totalParsed = count,
                        skippedErrors = 0,
                        firstError = null,
                        isUrlSubscription = isUrlSubscription
                    )
                } else {
                    val extracted = extractProxyUrisFromText(decodedPayload)
                    if (extracted.isNotBlank()) {
                        importUriSubscription(extracted, isUrlSubscription)
                    } else {
                        jsonResult.getOrThrow()
                        ImportSummary(0, 0, 0, null, isUrlSubscription)
                    }
                }
            }
            looksLikeClashYaml(decodedPayload) -> {
                val count = importClashYamlProfiles(decodedPayload)
                ImportSummary(
                    addedCount = count,
                    totalParsed = count,
                    skippedErrors = 0,
                    firstError = null,
                    isUrlSubscription = isUrlSubscription
                )
            }
            decodedPayload.startsWith("<") && decodedPayload.contains("<html", ignoreCase = true) -> {
                val extracted = extractProxyUrisFromText(decodedPayload)
                if (extracted.isNotBlank()) {
                    importUriSubscription(extracted, isUrlSubscription)
                } else {
                    importUriSubscription(decodedPayload, isUrlSubscription)
                }
            }
            else -> {
                importUriSubscription(decodedPayload, isUrlSubscription)
            }
        }
    }

    private fun extractProxyUrisFromText(text: String): String {
        val uriRegex = Regex(
            """(?<![a-zA-Z0-9+.-])(?:vless|vmess|trojan|ss|shadowsocks|hysteria2|hy2|hysteria|tuic|wireguard|wg|anytls|socks5|socks)://[^\s"'<>]+""",
            RegexOption.IGNORE_CASE
        )
        return uriRegex.findAll(text)
            .map { it.value.trimEnd(',', ';', ')', ']', '}') }
            .distinct()
            .joinToString("\n")
    }

    private fun importUriSubscription(payload: String, isUrlSubscription: Boolean): ImportSummary {
        val slashBeforeQueryOrHash = Regex("""(:[0-9]{1,5})/(?=[?#]|$)""")
        val schemePrefix = Regex("""^(?:vless|vmess|trojan|ss|shadowsocks|hysteria2|hy2|hysteria|tuic|wireguard|wg|anytls|socks5|socks)://""", RegexOption.IGNORE_CASE)
        val schemeSplit = Regex("""(?<!^)(?<![a-zA-Z0-9+.-])(?=(?:vless|vmess|trojan|ss|shadowsocks|hysteria2|hy2|hysteria|tuic|wireguard|wg|anytls|socks5|socks)://)""", RegexOption.IGNORE_CASE)

        val joinedLines = mutableListOf<String>()
        for (rawLine in payload.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
            if (!schemePrefix.containsMatchIn(line) && joinedLines.isNotEmpty() && !line.contains("://")) {
                joinedLines[joinedLines.lastIndex] = joinedLines.last() + line
            } else {
                joinedLines.add(line)
            }
        }

        val normalized = joinedLines
            .asSequence()
            .flatMap { line ->
                line.split(schemeSplit).asSequence()
                    .map { it.trim().trimEnd(',', ';') }
                    .filter { it.isNotEmpty() }
            }
            .map { line -> line.replace(slashBeforeQueryOrHash, "$1") }
            .joinToString("\n")

        val beforeCount = currentProfileCount()
        val importJson = AuroraCore.import(normalized).getOrThrow()
        val parsed = JSONObject(importJson)
        if (parsed.has("error")) {
            throw IllegalStateException(parsed.getString("error"))
        }

        val totalParsed = parsed.optInt("imported", 0)
        val errors = parsed.optJSONArray("errors")
        val errorCount = errors?.length() ?: 0
        val firstError = if (errors != null && errorCount > 0) {
            errors.optString(0).take(220)
        } else {
            null
        }

        if (totalParsed <= 0) {
            throw IllegalArgumentException(
                firstError ?: "Не удалось распознать ключ или подписку"
            )
        }

        val afterCount = currentProfileCount()
        val addedCount = (afterCount - beforeCount).coerceAtLeast(0)

        return ImportSummary(
            addedCount = if (addedCount > 0) addedCount else totalParsed,
            totalParsed = totalParsed,
            skippedErrors = errorCount,
            firstError = firstError,
            isUrlSubscription = isUrlSubscription
        )
    }

    private fun looksLikeJson(text: String): Boolean {
        val t = text.trimStart()
        return t.startsWith("{") || t.startsWith("[")
    }

    private fun looksLikeClashYaml(text: String): Boolean {
        return text.lines().any { it.trimStart().startsWith("proxies:") } &&
            !text.trimStart().startsWith("{")
    }

    private data class ExtractedProxyProfile(
        val name: String,
        val rawType: String,
        val host: String,
        val port: Int,
        val singBoxOutbound: JSONObject,
        val priority: Int = 1
    )

    private fun importSingBoxJsonProfiles(jsonText: String): Int {
        val (extracted, debugHint) = extractJsonProfiles(jsonText)
        if (extracted.isEmpty()) {
            val hintSuffix = if (debugHint.isNotBlank()) " ($debugHint)" else ""
            throw IllegalArgumentException("В JSON подписки не найдены прокси-серверы$hintSuffix")
        }

        val existingSources = currentSourcesSet().toMutableSet()
        var addedCount = 0
        for (index in extracted.indices) {
            val item = extracted[index]
            val configHash = sha256Short(item.singBoxOutbound.toString())
            val sourceKey = "singbox://${item.rawType}@${item.host}:${item.port}#${item.name}#$configHash"
            if (sourceKey in existingSources) {
                continue
            }
            existingSources.add(sourceKey)

            val params = JSONObject().apply {
                put("singbox_type", item.rawType)
                put("singbox_outbound", item.singBoxOutbound)
            }

            val profileJson = JSONObject().apply {
                put("id", "sb-${System.currentTimeMillis()}-$index")
                put("name", item.name)
                put("protocol", mapSingBoxTypeToRustProtocol(item.rawType))
                put("host", item.host)
                put("port", item.port)
                put("params", params)
                put("source", sourceKey)
            }

            val resStr = AuroraCore.addProfile(profileJson.toString()).getOrThrow()
            val resObj = JSONObject(resStr)
            if (resObj.has("error")) {
                throw IllegalStateException(resObj.getString("error"))
            }
            addedCount++
        }

        return if (addedCount > 0) addedCount else extracted.size
    }

    private fun extractJsonProfiles(jsonText: String): Pair<List<ExtractedProxyProfile>, String> {
        val nonProxySingBoxTypes = setOf("direct", "block", "dns", "selector", "urltest")
        val nonProxyXrayProtocols = setOf("freedom", "blackhole", "dns", "loopback")
        val genericTags = setOf("proxy", "select", "auto", "urltest", "default", "config", "out")
        val roleTags = setOf(
            "main", "primary", "default",
            "reserve", "reserved", "secondary",
            "backup", "fallback",
            "cascade", "cascad", "relay", "bridge", "chain",
            "vless", "vmess", "trojan", "ss", "shadowsocks", "hy2", "hysteria2", "tuic", "wireguard",
            "node", "server", "out"
        )
        val roleTagRegex = Regex("""^(main|reserve|reserved|backup|cascade|cascad|fallback|relay|node|server|out)[-_ ]?\d*$""", RegexOption.IGNORE_CASE)
        val result = mutableListOf<ExtractedProxyProfile>()
        var debugHint = ""

        fun isRoleTag(tag: String?): Boolean {
            if (tag.isNullOrBlank()) return false
            val lower = tag.trim().lowercase()
            return lower in roleTags || roleTagRegex.matches(lower)
        }

        fun resolveNameAndPriority(
            topLevelName: String?,
            obTag: String?,
            rawType: String,
            host: String,
            port: Int,
            singleProxy: Boolean
        ): Pair<String, Int> {
            val tagPriority = if (obTag != null && isRoleTag(obTag)) {
                val lowerTag = obTag.trim().lowercase()
                if (lowerTag in PRIMARY_ROLE_WORDS) 0 else 2
            } else {
                null
            }

            val rawResolved = when {
                singleProxy && !topLevelName.isNullOrBlank() -> topLevelName
                !topLevelName.isNullOrBlank() && isRoleTag(obTag) -> topLevelName
                !obTag.isNullOrBlank() -> obTag
                !topLevelName.isNullOrBlank() -> topLevelName
                else -> "${rawType.uppercase()} $host:$port"
            }

            val (cleanName, namePriority) = cleanServerNameAndPriority(rawResolved)
            val finalPriority = tagPriority ?: namePriority
            return cleanName to finalPriority
        }

        fun extractFromConfigObject(obj: JSONObject) {

            for (wrapperKey in listOf("data", "profiles", "configs", "servers", "proxies", "nodes")) {
                val arr = obj.optJSONArray(wrapperKey)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { extractFromConfigObject(it) }
                    }
                    if (result.isNotEmpty()) return
                }
                val nestedObj = obj.optJSONObject(wrapperKey)
                if (nestedObj != null) {
                    extractFromConfigObject(nestedObj)
                    if (result.isNotEmpty()) return
                }
            }

            val topLevelName = listOf(
                "remarks", "remark", "name", "title", "description",
                "label", "country", "location", "ps", "node_name", "server_name", "profile_name", "tag"
            ).firstNotNullOfOrNull { key ->
                obj.optString(key).trim().takeIf {
                    it.isNotEmpty() && it.lowercase() !in genericTags
                }
            }

            val endpoints = obj.optJSONArray("endpoints")
            if (endpoints != null) {
                for (i in 0 until endpoints.length()) {
                    val ep = endpoints.optJSONObject(i) ?: continue
                    if (ep.optString("type").lowercase() == "wireguard") {
                        val converted = convertSingBoxWireGuardEndpoint(ep) ?: continue
                        val host = converted.optString("server", "unknown")
                        val port = converted.optInt("server_port", 51820).coerceIn(1, 65535)
                        val obTag = ep.optString("tag").trim().takeIf {
                            it.isNotEmpty() && it.lowercase() !in genericTags
                        }
                        val (name, priority) = resolveNameAndPriority(topLevelName, obTag, "wireguard", host, port, endpoints.length() == 1)
                        result.add(
                            ExtractedProxyProfile(
                                name = name,
                                rawType = "wireguard",
                                host = host,
                                port = port,
                                singBoxOutbound = converted,
                                priority = priority
                            )
                        )
                    }
                }
            }

            val outbounds = obj.optJSONArray("outbounds")
            if (outbounds != null) {
                val singBoxOutbounds = mutableListOf<JSONObject>()
                val xrayOutbounds = mutableListOf<JSONObject>()
                val outboundsByTag = HashMap<String, JSONObject>()
                val selectorMembers = HashSet<String>()
                val detourTargets = HashSet<String>()

                for (i in 0 until outbounds.length()) {
                    val ob = outbounds.optJSONObject(i) ?: continue
                    val tag = ob.optString("tag").trim()
                    if (tag.isNotEmpty()) {
                        outboundsByTag[tag] = ob
                    }
                    val detour = ob.optString("detour").trim()
                    if (detour.isNotEmpty()) {
                        detourTargets.add(detour)
                    }
                    val sbType = ob.optString("type").lowercase()
                    val xrayProto = ob.optString("protocol").lowercase()
                    if (sbType == "selector" || sbType == "urltest") {
                        ob.optJSONArray("outbounds")?.let { members ->
                            for (m in 0 until members.length()) {
                                val mTag = members.optString(m).trim()
                                if (mTag.isNotEmpty()) selectorMembers.add(mTag)
                            }
                        }
                    }
                    when {
                        sbType.isNotBlank() && sbType !in nonProxySingBoxTypes -> singBoxOutbounds.add(ob)
                        xrayProto.isNotBlank() && xrayProto !in nonProxyXrayProtocols -> xrayOutbounds.add(ob)
                    }
                }

                if (debugHint.isBlank() && singBoxOutbounds.isEmpty() && xrayOutbounds.isEmpty()) {
                    val firstObKeys = outbounds.optJSONObject(0)?.keys()?.asSequence()?.toList()?.joinToString(",")
                    debugHint = "keys=${obj.keys().asSequence().toList().joinToString(",")}; ob0=$firstObKeys"
                }

                val filteredSingBoxOutbounds = singBoxOutbounds.filter { ob ->
                    val tag = ob.optString("tag").trim()
                    val isPureRelayHop = tag.isNotEmpty() &&
                        tag in detourTargets &&
                        selectorMembers.isNotEmpty() &&
                        tag !in selectorMembers
                    !isPureRelayHop
                }

                for (ob in filteredSingBoxOutbounds) {
                    val rawType = ob.optString("type", "vless")
                    val host = extractHostFromSingBoxOutbound(ob)
                    val port = extractPortFromSingBoxOutbound(ob)
                    val obTag = ob.optString("tag").trim().takeIf {
                        it.isNotEmpty() && it.lowercase() !in genericTags
                    }
                    val (name, priority) = resolveNameAndPriority(
                        topLevelName,
                        obTag,
                        rawType,
                        host,
                        port,
                        filteredSingBoxOutbounds.size == 1
                    )

                    val cloned = JSONObject(ob.toString())
                    val detourTag = cloned.optString("detour").trim()
                    if (detourTag.isNotEmpty() && detourTag != "direct") {
                        val detourChain = collectDetourChain(detourTag, outboundsByTag)
                        if (detourChain.isNotEmpty()) {
                            cloned.put("_detour_chain", JSONArray(detourChain))
                        } else {
                            cloned.remove("detour")
                        }
                    }

                    result.add(
                        ExtractedProxyProfile(
                            name = name,
                            rawType = rawType,
                            host = host,
                            port = port,
                            singBoxOutbound = cloned,
                            priority = priority
                        )
                    )
                }

                for (ob in xrayOutbounds) {
                    val converted = convertXrayOutboundToSingBox(ob) ?: continue
                    val rawType = converted.optString("type", "vless")
                    val host = converted.optString("server", "unknown")
                    val port = converted.optInt("server_port", 443).coerceIn(1, 65535)
                    val obTag = ob.optString("tag").trim().takeIf {
                        it.isNotEmpty() && it.lowercase() !in genericTags
                    }
                    val (name, priority) = resolveNameAndPriority(topLevelName, obTag, rawType, host, port, xrayOutbounds.size == 1)
                    result.add(
                        ExtractedProxyProfile(
                            name = name,
                            rawType = rawType,
                            host = host,
                            port = port,
                            singBoxOutbound = converted,
                            priority = priority
                        )
                    )
                }
            } else if (obj.has("type") && (obj.has("server") || obj.has("peers"))) {
                val rawType = obj.optString("type", "vless")
                val host = extractHostFromSingBoxOutbound(obj)
                val port = extractPortFromSingBoxOutbound(obj)
                val name = obj.optString("tag").trim().ifBlank { "${rawType.uppercase()} $host:$port" }
                result.add(
                    ExtractedProxyProfile(
                        name = name,
                        rawType = rawType,
                        host = host,
                        port = port,
                        singBoxOutbound = obj
                    )
                )
            } else if (obj.has("protocol") && obj.has("settings")) {
                val converted = convertXrayOutboundToSingBox(obj)
                if (converted != null) {
                    val rawType = converted.optString("type", "vless")
                    val host = converted.optString("server", "unknown")
                    val port = converted.optInt("server_port", 443).coerceIn(1, 65535)
                    val name = obj.optString("remarks").trim()
                        .ifBlank { obj.optString("tag").trim() }
                        .ifBlank { "${rawType.uppercase()} $host:$port" }
                    result.add(
                        ExtractedProxyProfile(
                            name = name,
                            rawType = rawType,
                            host = host,
                            port = port,
                            singBoxOutbound = converted
                        )
                    )
                }
            } else if (debugHint.isBlank()) {
                debugHint = "objKeys=${obj.keys().asSequence().toList().joinToString(",")}"
            }
        }

        val trimmed = jsonText.trimStart()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { extractFromConfigObject(it) }
            }
        } else if (trimmed.startsWith("{")) {
            extractFromConfigObject(JSONObject(trimmed))
        }

        val deduplicated = LinkedHashMap<String, ExtractedProxyProfile>()
        for (item in result) {
            val key = item.name.lowercase()
            val existing = deduplicated[key]
            if (existing == null || item.priority < existing.priority) {
                deduplicated[key] = item
            }
        }

        return deduplicated.values.toList() to debugHint
    }

    private fun collectDetourChain(
        startTag: String,
        outboundsByTag: Map<String, JSONObject>
    ): List<JSONObject> {
        val chain = mutableListOf<JSONObject>()
        val visited = HashSet<String>()
        var currentTag: String? = startTag
        while (!currentTag.isNullOrBlank() && currentTag !in visited && currentTag != "direct" && currentTag != "block") {
            visited.add(currentTag)
            val ob = outboundsByTag[currentTag] ?: break
            chain.add(JSONObject(ob.toString()))
            currentTag = ob.optString("detour").trim().takeIf { it.isNotEmpty() }
        }
        return chain
    }

    private fun extractHostFromSingBoxOutbound(ob: JSONObject): String {
        val directHost = ob.optString("server").ifBlank { ob.optString("server_address") }
        if (directHost.isNotBlank()) return directHost
        val peer = ob.optJSONArray("peers")?.optJSONObject(0)
        if (peer != null) {
            val addr = peer.optString("address").ifBlank { peer.optString("server") }
            if (addr.isNotBlank()) return addr
        }
        return "unknown"
    }

    private fun extractPortFromSingBoxOutbound(ob: JSONObject): Int {
        val p = ob.optInt("server_port", 0)
        if (p in 1..65535) return p
        val peer = ob.optJSONArray("peers")?.optJSONObject(0)
        if (peer != null) {
            val pp = peer.optInt("port", 0)
            if (pp in 1..65535) return pp
        }
        val ports = ob.optString("server_ports")
        if (ports.isNotBlank()) {
            val first = ports.substringBefore(":").substringBefore("-").trim().toIntOrNull()
            if (first != null && first in 1..65535) return first
        }
        return 443
    }

    private fun convertSingBoxWireGuardEndpoint(ep: JSONObject): JSONObject? {
        val peer = ep.optJSONArray("peers")?.optJSONObject(0) ?: return null
        val server = peer.optString("address").takeIf { it.isNotBlank() } ?: return null
        val port = peer.optInt("port", 51820).coerceIn(1, 65535)
        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", "proxy")
            put("server", server)
            put("server_port", port)
            ep.optJSONArray("address")?.let { put("local_address", it) }
            ep.optString("private_key").takeIf { it.isNotBlank() }?.let { put("private_key", it) }
            peer.optString("public_key").takeIf { it.isNotBlank() }?.let { put("peer_public_key", it) }
            peer.optString("pre_shared_key").takeIf { it.isNotBlank() }?.let { put("pre_shared_key", it) }
            peer.optJSONArray("reserved")?.let { put("reserved", it) }
            ep.optInt("mtu", 0).takeIf { it > 0 }?.let { put("mtu", it) }
        }
    }

    private fun convertXrayOutboundToSingBox(ob: JSONObject): JSONObject? {
        val protocol = ob.optString("protocol").lowercase()
        val settings = ob.optJSONObject("settings") ?: return null
        val stream = ob.optJSONObject("streamSettings")

        return when (protocol) {
            "vless" -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val server = vnext.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = vnext.optInt("port", 443)
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: return null
                val uuid = user.optString("id").takeIf { it.isNotBlank() } ?: return null
                val flow = user.optString("flow").removeSuffix("-udp443")

                JSONObject().apply {
                    put("type", "vless")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("uuid", uuid)
                    if (flow.isNotBlank() && flow != "none") put("flow", flow)
                    put("packet_encoding", "xudp")
                    buildSingBoxTlsFromXrayStream(stream, server, forceTls = false)?.let { put("tls", it) }
                    buildSingBoxTransportFromXrayStream(stream)?.let { put("transport", it) }
                }
            }
            "vmess" -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val server = vnext.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = vnext.optInt("port", 443)
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: return null
                val uuid = user.optString("id").takeIf { it.isNotBlank() } ?: return null

                JSONObject().apply {
                    put("type", "vmess")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("uuid", uuid)
                    put("security", user.optString("security").ifBlank { "auto" })
                    put("alter_id", user.optInt("alterId", 0))
                    buildSingBoxTlsFromXrayStream(stream, server, forceTls = false)?.let { put("tls", it) }
                    buildSingBoxTransportFromXrayStream(stream)?.let { put("transport", it) }
                }
            }
            "trojan" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                val server = srv.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = srv.optInt("port", 443)
                val password = srv.optString("password").takeIf { it.isNotBlank() } ?: return null

                JSONObject().apply {
                    put("type", "trojan")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("password", password)
                    buildSingBoxTlsFromXrayStream(stream, server, forceTls = true)?.let { put("tls", it) }
                    buildSingBoxTransportFromXrayStream(stream)?.let { put("transport", it) }
                }
            }
            "shadowsocks" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                val server = srv.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = srv.optInt("port", 443)
                val method = srv.optString("method").takeIf { it.isNotBlank() } ?: return null
                val password = srv.optString("password").takeIf { it.isNotBlank() } ?: return null

                JSONObject().apply {
                    put("type", "shadowsocks")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("method", method)
                    put("password", password)
                }
            }
            "socks" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                val server = srv.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = srv.optInt("port", 1080)
                val user = srv.optJSONArray("users")?.optJSONObject(0)

                JSONObject().apply {
                    put("type", "socks")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("version", "5")
                    if (user != null) {
                        val u = user.optString("user")
                        val p = user.optString("pass")
                        if (u.isNotBlank()) put("username", u)
                        if (p.isNotBlank()) put("password", p)
                    }
                }
            }
            else -> null
        }
    }

    private fun buildSingBoxTlsFromXrayStream(
        stream: JSONObject?,
        defaultServer: String,
        forceTls: Boolean
    ): JSONObject? {
        val security = stream?.optString("security")?.lowercase().orEmpty()
        val enabled = when (security) {
            "none", "" -> forceTls
            "tls", "reality" -> true
            else -> false
        }
        if (!enabled) return null

        if (security == "reality") {
            val rel = stream?.optJSONObject("realitySettings") ?: return null
            val sni = rel.optString("serverName").ifBlank { defaultServer }
            val fp = rel.optString("fingerprint").ifBlank { "chrome" }
            val pbk = rel.optString("publicKey")
            val sid = rel.optString("shortId")
            return JSONObject().apply {
                put("enabled", true)
                if (sni.isNotBlank()) put("server_name", sni)
                put("utls", JSONObject().apply {
                    put("enabled", true)
                    put("fingerprint", fp)
                })
                put("reality", JSONObject().apply {
                    put("enabled", true)
                    put("public_key", pbk)
                    if (sid.isNotBlank()) put("short_id", sid)
                })
            }
        }

        val tls = stream?.optJSONObject("tlsSettings")
        val sni = tls?.optString("serverName").orEmpty().ifBlank { defaultServer }
        val insecure = tls?.optBoolean("allowInsecure", false) == true
        val fp = tls?.optString("fingerprint").orEmpty()
        val alpn = tls?.optJSONArray("alpn")

        return JSONObject().apply {
            put("enabled", true)
            if (sni.isNotBlank()) put("server_name", sni)
            if (insecure) put("insecure", true)
            if (alpn != null && alpn.length() > 0) put("alpn", alpn)
            if (fp.isNotBlank()) {
                put("utls", JSONObject().apply {
                    put("enabled", true)
                    put("fingerprint", fp)
                })
            }
        }
    }

    private fun buildSingBoxTransportFromXrayStream(stream: JSONObject?): JSONObject? {
        val network = stream?.optString("network")?.lowercase().orEmpty()
        return when (network) {
            "", "tcp", "raw" -> {
                val header = stream?.optJSONObject("tcpSettings")?.optJSONObject("header")
                if (header?.optString("type")?.lowercase() == "http") {
                    val req = header.optJSONObject("request")
                    val path = req?.optJSONArray("path")?.optString(0).orEmpty()
                    val hosts = req?.optJSONObject("headers")?.optJSONArray("Host")
                    JSONObject().apply {
                        put("type", "http")
                        if (path.isNotBlank()) put("path", path)
                        if (hosts != null && hosts.length() > 0) put("host", hosts)
                    }
                } else {
                    null
                }
            }
            "ws" -> {
                val ws = stream?.optJSONObject("wsSettings")
                val path = ws?.optString("path").orEmpty()
                val host = ws?.optString("host").orEmpty()
                    .ifBlank { ws?.optJSONObject("headers")?.optString("Host").orEmpty() }
                JSONObject().apply {
                    put("type", "ws")
                    if (path.isNotBlank()) put("path", path)
                    if (host.isNotBlank()) {
                        put("headers", JSONObject().apply { put("Host", host) })
                    }
                }
            }
            "grpc" -> {
                val grpc = stream?.optJSONObject("grpcSettings")
                val serviceName = grpc?.optString("serviceName").orEmpty()
                JSONObject().apply {
                    put("type", "grpc")
                    if (serviceName.isNotBlank()) put("service_name", serviceName)
                }
            }
            "http", "h2" -> {
                val http = stream?.optJSONObject("httpSettings")
                val path = http?.optString("path").orEmpty()
                val host = http?.optJSONArray("host")
                JSONObject().apply {
                    put("type", "http")
                    if (path.isNotBlank()) put("path", path)
                    if (host != null && host.length() > 0) put("host", host)
                }
            }
            "httpupgrade" -> {
                val hu = stream?.optJSONObject("httpupgradeSettings")
                val path = hu?.optString("path").orEmpty()
                val host = hu?.optString("host").orEmpty()
                JSONObject().apply {
                    put("type", "httpupgrade")
                    if (path.isNotBlank()) put("path", path)
                    if (host.isNotBlank()) put("host", host)
                }
            }
            "xhttp", "splithttp" -> {
                val xh = stream?.optJSONObject("xhttpSettings")
                    ?: stream?.optJSONObject("splithttpSettings")
                val path = xh?.optString("path").orEmpty()
                val host = xh?.optString("host").orEmpty()
                val mode = xh?.optString("mode").orEmpty()
                JSONObject().apply {
                    put("type", "xhttp")
                    if (path.isNotBlank()) put("path", path)
                    if (host.isNotBlank()) put("host", host)
                    if (mode.isNotBlank()) put("mode", mode)
                }
            }
            else -> null
        }
    }

    private fun importClashYamlProfiles(yamlText: String): Int {
        val items = parseClashProxies(yamlText)
        if (items.isEmpty()) {
            throw IllegalArgumentException("В YAML подписки не найдены прокси-серверы")
        }

        val deduplicatedItems = LinkedHashMap<String, Triple<JSONObject, String, Int>>()
        for (ob in items) {
            val rawType = ob.optString("type", "vless")
            val rawName = ob.optString("_name").ifBlank { "${rawType.uppercase()} ${ob.optString("server")}" }
            ob.remove("_name")
            val (cleanName, priority) = cleanServerNameAndPriority(rawName)
            val key = cleanName.lowercase()
            val existing = deduplicatedItems[key]
            if (existing == null || priority < existing.third) {
                deduplicatedItems[key] = Triple(ob, cleanName, priority)
            }
        }

        val existingSources = currentSourcesSet().toMutableSet()
        var addedCount = 0
        for ((index, entry) in deduplicatedItems.values.withIndex()) {
            val (ob, name, _) = entry
            val rawType = ob.optString("type", "vless")
            val host = ob.optString("server", "unknown")
            val port = ob.optInt("server_port", 443).coerceIn(1, 65535)
            val sourceKey = "clash://$rawType@$host:$port#$name#${sha256Short(ob.toString())}"
            if (sourceKey in existingSources) continue
            existingSources.add(sourceKey)

            val params = JSONObject().apply {
                put("singbox_type", rawType)
                put("singbox_outbound", ob)
            }
            val profileJson = JSONObject().apply {
                put("id", "cl-${System.currentTimeMillis()}-$index")
                put("name", name)
                put("protocol", mapSingBoxTypeToRustProtocol(rawType))
                put("host", host)
                put("port", port)
                put("params", params)
                put("source", sourceKey)
            }
            val resStr = AuroraCore.addProfile(profileJson.toString()).getOrThrow()
            val resObj = JSONObject(resStr)
            if (resObj.has("error")) throw IllegalStateException(resObj.getString("error"))
            addedCount++
        }
        return if (addedCount > 0) addedCount else items.size
    }

    private fun parseClashProxies(yaml: String): List<JSONObject> {
        val lines = yaml.lines()
        val result = mutableListOf<JSONObject>()
        var inProxies = false
        val currentMap = linkedMapOf<String, String>()

        fun flushCurrent() {
            if (currentMap.isEmpty()) return
            clashMapToSingBoxOutbound(currentMap)?.let { result.add(it) }
            currentMap.clear()
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd()
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (!inProxies) {
                if (trimmed == "proxies:") {
                    inProxies = true
                }
                continue
            }

            if (!rawLine.startsWith(" ") && !rawLine.startsWith("\t") && !trimmed.startsWith("-")) {
                break
            }

            if (trimmed.startsWith("- {") && trimmed.endsWith("}")) {
                flushCurrent()
                val inner = trimmed.removePrefix("- {").removeSuffix("}")
                val map = linkedMapOf<String, String>()
                for (part in inner.split(",")) {
                    val idx = part.indexOf(':')
                    if (idx > 0) {
                        val k = part.substring(0, idx).trim().trim('"', '\'')
                        val v = part.substring(idx + 1).trim().trim('"', '\'')
                        map[k] = v
                    }
                }
                clashMapToSingBoxOutbound(map)?.let { result.add(it) }
                continue
            }

            if (trimmed.startsWith("- ")) {
                flushCurrent()
                val rest = trimmed.removePrefix("- ").trim()
                val idx = rest.indexOf(':')
                if (idx > 0) {
                    val k = rest.substring(0, idx).trim().trim('"', '\'')
                    val v = rest.substring(idx + 1).trim().trim('"', '\'')
                    currentMap[k] = v
                }
            } else {
                val idx = trimmed.indexOf(':')
                if (idx > 0) {
                    val k = trimmed.substring(0, idx).trim().trim('"', '\'')
                    val v = trimmed.substring(idx + 1).trim().trim('"', '\'')
                    currentMap[k] = v
                }
            }
        }
        flushCurrent()
        return result
    }

    private fun clashMapToSingBoxOutbound(m: Map<String, String>): JSONObject? {
        val rawType = m["type"]?.lowercase() ?: return null
        val server = m["server"]?.takeIf { it.isNotBlank() } ?: return null
        val port = m["port"]?.toIntOrNull()?.coerceIn(1, 65535) ?: return null
        val name = m["name"].orEmpty()

        val sbType = when (rawType) {
            "ss" -> "shadowsocks"
            "hy2" -> "hysteria2"
            "socks5" -> "socks"
            else -> rawType
        }
        if (sbType !in setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic", "socks")) {
            return null
        }

        return JSONObject().apply {
            put("type", sbType)
            put("tag", "proxy")
            put("_name", name)
            put("server", server)
            put("server_port", port)

            when (sbType) {
                "vless" -> {
                    put("uuid", m["uuid"].orEmpty())
                    m["flow"]?.takeIf { it.isNotBlank() }?.let { put("flow", it.removeSuffix("-udp443")) }
                    put("packet_encoding", "xudp")
                }
                "vmess" -> {
                    put("uuid", m["uuid"].orEmpty())
                    put("security", m["cipher"]?.ifBlank { "auto" } ?: "auto")
                    put("alter_id", m["alterId"]?.toIntOrNull() ?: 0)
                }
                "trojan" -> {
                    put("password", m["password"].orEmpty())
                }
                "shadowsocks" -> {
                    put("method", m["cipher"].orEmpty())
                    put("password", m["password"].orEmpty())
                }
                "hysteria2" -> {
                    put("password", m["password"].orEmpty())
                }
                "tuic" -> {
                    put("uuid", m["uuid"].orEmpty())
                    put("password", m["password"].orEmpty())
                }
                "socks" -> {
                    put("version", "5")
                    m["username"]?.takeIf { it.isNotBlank() }?.let { put("username", it) }
                    m["password"]?.takeIf { it.isNotBlank() }?.let { put("password", it) }
                }
            }

            val tlsEnabled = m["tls"] == "true" || sbType in setOf("trojan", "hysteria2", "tuic")
            val pbk = m["public-key"].orEmpty()
            if (tlsEnabled || pbk.isNotEmpty()) {
                put("tls", JSONObject().apply {
                    put("enabled", true)
                    val sni = m["servername"].orEmpty().ifBlank { m["sni"].orEmpty() }.ifBlank { server }
                    put("server_name", sni)
                    if (m["skip-cert-verify"] == "true") put("insecure", true)
                    val fp = m["client-fingerprint"].orEmpty().ifBlank { if (pbk.isNotEmpty()) "chrome" else "" }
                    if (fp.isNotEmpty()) {
                        put("utls", JSONObject().apply {
                            put("enabled", true)
                            put("fingerprint", fp)
                        })
                    }
                    if (pbk.isNotEmpty()) {
                        put("reality", JSONObject().apply {
                            put("enabled", true)
                            put("public_key", pbk)
                            m["short-id"]?.takeIf { it.isNotBlank() }?.let { put("short_id", it) }
                        })
                    }
                })
            }

            when (m["network"]?.lowercase()) {
                "ws" -> put("transport", JSONObject().apply {
                    put("type", "ws")
                    m["path"]?.takeIf { it.isNotBlank() }?.let { put("path", it) }
                })
                "grpc" -> put("transport", JSONObject().apply {
                    put("type", "grpc")
                    m["grpc-service-name"]?.takeIf { it.isNotBlank() }?.let { put("service_name", it) }
                })
            }
        }
    }

    private fun mapSingBoxTypeToRustProtocol(rawType: String): String {
        return when (rawType.lowercase()) {
            "vless" -> "Vless"
            "vmess" -> "Vmess"
            "trojan" -> "Trojan"
            "shadowsocks", "ss" -> "Shadowsocks"
            "hysteria2", "hy2" -> "Hysteria2"
            "hysteria", "hy" -> "Hysteria"
            "tuic" -> "Tuic"
            "wireguard", "wg" -> "WireGuard"
            "anytls" -> "AnyTls"
            "socks", "socks5" -> "Socks5"
            else -> "Vless"
        }
    }

    private fun validateNotAllDummy() {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return
        val snapshot = JSONObject(snapshotJson)
        val profiles = snapshot.optJSONArray("profiles") ?: return
        if (profiles.length() == 0) return

        var allDummy = true
        val names = mutableListOf<String>()
        for (i in 0 until profiles.length()) {
            val p = profiles.getJSONObject(i)
            val host = p.optString("host")
            if (host != "0.0.0.0" && host != "127.0.0.1") {
                allDummy = false
            } else {
                names.add(p.optString("name"))
            }
        }
        if (allDummy && names.isNotEmpty()) {
            removeDummyErrorProfiles()
            AuroraCore.saveProfiles()
            throw IllegalStateException(
                "Панель вернула ошибку вместо серверов: ${names.joinToString(" / ")}"
            )
        }
    }

    fun saveSelectedServer(
        context: Context,
        source: String,
        name: String,
        host: String,
        port: Int
    ) {
        val cleanName = cleanServerName(name).ifBlank { name.trim() }
        val hostPort = if (host.isNotBlank() && port > 0) "$host:$port" else ""
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_SERVER_SOURCE, source)
            .putString(KEY_SELECTED_SERVER_NAME, cleanName)
            .putString(KEY_SELECTED_SERVER_HOST_PORT, hostPort)
            .commit()
    }

    fun clearSelectedServer(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SELECTED_SERVER_SOURCE)
            .remove(KEY_SELECTED_SERVER_NAME)
            .remove(KEY_SELECTED_SERVER_HOST_PORT)
            .commit()
    }

    fun getFavoriteSources(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FAVORITE_SOURCES, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (s.isNotEmpty()) add(s)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun toggleFavoriteSource(context: Context, source: String): Set<String> {
        if (source.isBlank()) return getFavoriteSources(context)
        val updated = getFavoriteSources(context).toMutableSet()
        if (!updated.remove(source)) {
            updated.add(source)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FAVORITE_SOURCES, JSONArray(updated.toList()).toString())
            .apply()
        return updated
    }

    fun clearFavoriteSources(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_FAVORITE_SOURCES)
            .apply()
    }

    fun restoreSelectedServer(context: Context): Int? {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return null
        val snapshot = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return null
        val profiles = snapshot.optJSONArray("profiles") ?: return null
        if (profiles.length() == 0) return null

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedSource = prefs.getString(KEY_SELECTED_SERVER_SOURCE, null).orEmpty()
        val savedName = prefs.getString(KEY_SELECTED_SERVER_NAME, null).orEmpty()
        val savedHostPort = prefs.getString(KEY_SELECTED_SERVER_HOST_PORT, null).orEmpty()

        var matchedIndex = -1
        if (savedSource.isNotEmpty() || savedName.isNotEmpty() || savedHostPort.isNotEmpty()) {
            if (savedSource.isNotEmpty()) {
                for (i in 0 until profiles.length()) {
                    if (profiles.getJSONObject(i).optString("source") == savedSource) {
                        matchedIndex = i
                        break
                    }
                }
            }

            if (matchedIndex < 0 && savedHostPort.isNotEmpty() && savedName.isNotEmpty()) {
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    val hp = "${p.optString("host")}:${p.optInt("port")}"
                    val cn = cleanServerName(p.optString("name")).ifBlank { p.optString("name").trim() }
                    if (hp == savedHostPort && cn.equals(savedName, ignoreCase = true)) {
                        matchedIndex = i
                        break
                    }
                }
            }

            if (matchedIndex < 0 && savedName.isNotEmpty()) {
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    val cn = cleanServerName(p.optString("name")).ifBlank { p.optString("name").trim() }
                    if (cn.equals(savedName, ignoreCase = true)) {
                        matchedIndex = i
                        break
                    }
                }
            }

            if (matchedIndex < 0 && savedHostPort.isNotEmpty()) {
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    val hp = "${p.optString("host")}:${p.optInt("port")}"
                    if (hp == savedHostPort) {
                        matchedIndex = i
                        break
                    }
                }
            }
        }

        return when {
            matchedIndex in 0 until profiles.length() -> {
                AuroraCore.activate(matchedIndex)
                matchedIndex
            }
            !snapshot.isNull("active") -> {
                val active = snapshot.optInt("active", 0).coerceIn(0, profiles.length() - 1)
                active
            }
            else -> {
                AuroraCore.activate(0)
                0
            }
        }
    }

    private fun ensureActiveProfileSelected(preferredName: String?) {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return
        val snapshot = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return
        val profiles = snapshot.optJSONArray("profiles") ?: return
        if (profiles.length() == 0) return

        if (preferredName != null) {
            for (i in 0 until profiles.length()) {
                if (profiles.getJSONObject(i).optString("name") == preferredName) {
                    AuroraCore.activate(i)
                    return
                }
            }
        }
        if (snapshot.isNull("active")) {
            AuroraCore.activate(0)
        }
    }

    private fun getActiveProfileName(): String? {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return null
        val snapshot = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return null
        if (snapshot.isNull("active")) return null
        val activeIdx = snapshot.optInt("active", -1)
        val profiles = snapshot.optJSONArray("profiles") ?: return null
        return if (activeIdx in 0 until profiles.length()) {
            profiles.getJSONObject(activeIdx).optString("name").takeIf { it.isNotBlank() }
        } else null
    }

    private fun currentProfileCount(): Int {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return 0
        return runCatching { JSONObject(snapshotJson).optJSONArray("profiles")?.length() ?: 0 }
            .getOrDefault(0)
    }

    private fun currentSourcesSet(): Set<String> {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return emptySet()
        val arr = runCatching { JSONObject(snapshotJson).optJSONArray("profiles") }.getOrNull()
            ?: return emptySet()
        return buildSet {
            for (i in 0 until arr.length()) {
                add(arr.getJSONObject(i).optString("source"))
            }
        }
    }

    private fun getManualSources(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MANUAL_SOURCES, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }.getOrDefault(emptySet())
    }

    private fun addManualSources(context: Context, sources: Set<String>) {
        val combined = getManualSources(context) + sources
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MANUAL_SOURCES, JSONArray(combined.toList()).toString())
            .apply()
    }

    private fun removeSubscriptionProfiles(manualSources: Set<String>) {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return
        val profiles = runCatching { JSONObject(snapshotJson).optJSONArray("profiles") }.getOrNull()
            ?: return
        for (i in profiles.length() - 1 downTo 0) {
            val source = profiles.optJSONObject(i)?.optString("source").orEmpty()
            if (source !in manualSources) {
                AuroraCore.removeProfile(i)
            }
        }
    }

    private fun removeDummyErrorProfiles() {
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return
        val snapshot = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return
        val profiles = snapshot.optJSONArray("profiles") ?: return
        for (i in profiles.length() - 1 downTo 0) {
            val p = profiles.optJSONObject(i) ?: continue
            val host = p.optString("host")
            val port = p.optInt("port", -1)
            if (host == "0.0.0.0" && port <= 1) {
                AuroraCore.removeProfile(i)
            }
        }
    }

    private fun tryDecodeBase64(text: String): String? {
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.length < 8 || compact.contains("://") || compact.startsWith("{") || compact.startsWith("[")) {
            return null
        }
        val isUrlSafe = compact.contains('-') || compact.contains('_')
        val padded = when (compact.length % 4) {
            2 -> "$compact=="
            3 -> "$compact="
            else -> compact
        }
        val bytes = runCatching {
            if (isUrlSafe) Base64.getUrlDecoder().decode(padded) else Base64.getDecoder().decode(padded)
        }.getOrNull() ?: return null
        val decoded = runCatching { String(bytes, StandardCharsets.UTF_8) }.getOrNull() ?: return null
        val trimmed = decoded.trimStart { it.isWhitespace() || it == '\uFEFF' }
        return if (
            decoded.contains("://") ||
            trimmed.startsWith("{") ||
            trimmed.startsWith("[") ||
            trimmed.contains("proxies:")
        ) {
            decoded
        } else {
            null
        }
    }

    private fun removeProfilesBySources(sourcesToRemove: Set<String>) {
        if (sourcesToRemove.isEmpty()) return
        val snapshotJson = AuroraCore.snapshot().getOrNull() ?: return
        val profiles = runCatching { JSONObject(snapshotJson).optJSONArray("profiles") }.getOrNull()
            ?: return
        for (i in profiles.length() - 1 downTo 0) {
            val source = profiles.optJSONObject(i)?.optString("source").orEmpty()
            if (source in sourcesToRemove) {
                AuroraCore.removeProfile(i)
            }
        }
    }

    private fun deriveTitleFromUrl(urlString: String): String {
        return runCatching { URL(urlString).host.ifBlank { urlString } }.getOrDefault(urlString)
    }

    private fun deriveTitle(urlString: String, profileTitleHeader: String?): String {
        val raw = profileTitleHeader?.trim().orEmpty()
        if (raw.startsWith("base64:", ignoreCase = true)) {
            val encoded = raw.substringAfter(":").filterNot { it.isWhitespace() }
            val padded = when (encoded.length % 4) {
                2 -> "$encoded=="
                3 -> "$encoded="
                else -> encoded
            }
            val decoded = runCatching {
                val bytes = if (padded.contains('-') || padded.contains('_')) {
                    Base64.getUrlDecoder().decode(padded)
                } else {
                    Base64.getDecoder().decode(padded)
                }
                String(bytes, StandardCharsets.UTF_8).trim()
            }.getOrNull()
            if (!decoded.isNullOrBlank()) return decoded
        } else if (raw.isNotBlank()) {
            return raw
        }
        return deriveTitleFromUrl(urlString)
    }

    private data class FetchedSubscription(
        val body: String,
        val userInfoHeader: String?,
        val profileTitle: String?
    )

    private fun fetchSubscriptionText(context: Context, urlString: String): FetchedSubscription {
        val hwid = getDeviceHwid(context)
        val osVersion = System.getProperty("os.version") ?: if (DesktopPlatform.isLinux) "6" else "11"
        val deviceModel = if (DesktopPlatform.isLinux) "Linux Desktop" else "Windows Desktop"
        val userAgents = listOf(
            "v2rayNG/1.8.38",
            "Happ/2.5.0",
            "sing-box/1.11.0",
            "clash-verge-rev/2.0.0"
        )
        var lastError: Throwable? = null
        var fallbackHtml: FetchedSubscription? = null

        val proxies = buildList<Proxy?> {
            add(null)
            if (com.aurora.proxy.vpn.AuroraVpnService.isConnected) {
                add(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", com.aurora.proxy.vpn.VpnManager.LOCAL_PROXY_PORT)))
            }
        }

        for (proxy in proxies) {
            for (ua in userAgents) {
                try {
                    val res = fetchSubscriptionWithUserAgent(urlString, ua, hwid, osVersion, deviceModel, proxy)
                    val trimmed = res.body.trim()
                    if (trimmed.isEmpty()) {
                        continue
                    }
                    val isHtml = trimmed.startsWith("<") && trimmed.contains("<html", ignoreCase = true)
                    if (isHtml && extractProxyUrisFromText(trimmed).isBlank()) {
                        fallbackHtml = res
                        continue
                    }
                    return res
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }
        return fallbackHtml ?: throw (lastError ?: IllegalStateException("Не удалось загрузить подписку"))
    }

    private fun fetchSubscriptionWithUserAgent(
        urlString: String,
        userAgent: String,
        hwid: String,
        osVersion: String,
        deviceModel: String,
        proxy: Proxy? = null
    ): FetchedSubscription {
        var currentUrl = urlString
        repeat(6) {
            val urlObj = URL(currentUrl)
            val connection = ((if (proxy != null) urlObj.openConnection(proxy) else urlObj.openConnection()) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 15_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("x-hwid", hwid)
                setRequestProperty("x-device-os", if (DesktopPlatform.isLinux) "Linux" else "Windows")
                setRequestProperty("x-ver-os", osVersion)
                setRequestProperty("x-device-model", deviceModel)
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("Пустой редирект ($code)")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    return@repeat
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Сервер подписки вернул HTTP $code")
                }
                val userInfo = connection.getHeaderField("Subscription-Userinfo")
                val profileTitle = connection.getHeaderField("Profile-Title")
                val body = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                return FetchedSubscription(
                    body = body,
                    userInfoHeader = userInfo,
                    profileTitle = profileTitle
                )
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Слишком много редиректов при загрузке подписки")
    }

        private fun getDeviceHwid(context: Context): String {
        val androidId = DesktopPlatform.machineId().trim()
        if (androidId.isNotEmpty()) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("aurora-proxy:$androidId".toByteArray(StandardCharsets.UTF_8))
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("device_hwid", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_hwid", it).apply()
        }
    }

    private fun parseUserInfoHeader(raw: String): SubscriptionUserInfo? {
        val map = raw.split(";").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                part.substring(0, idx).trim().lowercase() to
                    part.substring(idx + 1).trim().toLongOrNull()
            } else null
        }.toMap()
        if (map.isEmpty()) return null
        return SubscriptionUserInfo(
            uploadBytes = map["upload"],
            downloadBytes = map["download"],
            totalBytes = map["total"],
            expireEpochSeconds = map["expire"]
        )
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
