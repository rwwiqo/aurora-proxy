package com.aurora.proxy.data

import android.content.Context
import androidx.core.content.edit

enum class ConnectionMode(val value: String) {
    TUN("tun"),
    PROXY("proxy");

    companion object {
        val default: ConnectionMode = TUN

        fun from(value: String?): ConnectionMode =
            entries.firstOrNull { it.value == value } ?: default
    }
}

enum class SplitMode(val value: String) {
    OFF("off"),
    EXCLUDE("exclude"),
    INCLUDE("include");
    companion object {
        fun from(value: String?): SplitMode =
            entries.firstOrNull { it.value == value } ?: OFF
    }
}

data class SplitConfig(
    val mode: SplitMode = SplitMode.OFF,
    val packages: Set<String> = emptySet(),
)

data class ProtectionConfig(
    val blockAds: Boolean = false,
    val blockMalware: Boolean = false,
)

object NetworkRouting {

    private const val PREFS_NAME = "aurora_routing_prefs"
    private const val KEY_CONNECTION_MODE = "connection_mode"
    private const val KEY_SPLIT_MODE = "split_mode"
    private const val KEY_SPLIT_PACKAGES = "split_packages"
    private const val KEY_BLOCK_ADS = "protection_block_ads"
    private const val KEY_BLOCK_MALWARE = "protection_block_malware"
    private const val KEY_BLOCKED_TOTAL = "protection_blocked_total"

    fun loadConnectionMode(context: Context): ConnectionMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONNECTION_MODE, null)
        return ConnectionMode.from(raw)
    }

    fun saveConnectionMode(context: Context, mode: ConnectionMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_CONNECTION_MODE, mode.value)
        }
    }

    fun loadBlockedTotal(context: Context): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_BLOCKED_TOTAL, 0L)
            .coerceAtLeast(0L)
    }

    fun saveBlockedTotal(context: Context, total: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit(commit = false) {
            putLong(KEY_BLOCKED_TOTAL, total.coerceAtLeast(0L))
        }
    }

    fun loadSplit(context: Context): SplitConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = SplitMode.from(prefs.getString(KEY_SPLIT_MODE, null))
        val packages = prefs.getStringSet(KEY_SPLIT_PACKAGES, emptySet()).orEmpty().toSet()
        return SplitConfig(mode = mode, packages = packages)
    }

    fun saveSplit(context: Context, config: SplitConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_SPLIT_MODE, config.mode.value)
            putStringSet(KEY_SPLIT_PACKAGES, config.packages.toSet())
        }
    }

    fun loadProtection(context: Context): ProtectionConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ProtectionConfig(
            blockAds = prefs.getBoolean(KEY_BLOCK_ADS, false),
            blockMalware = prefs.getBoolean(KEY_BLOCK_MALWARE, false),
        )
    }

    fun saveProtection(context: Context, config: ProtectionConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            putBoolean(KEY_BLOCK_ADS, config.blockAds)
            putBoolean(KEY_BLOCK_MALWARE, config.blockMalware)
        }
    }

    val adAndTrackerDomains: List<String> = listOf(
        // Google / YouTube Ads & Analytics
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.ru",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "securepubads.g.doubleclick.net",
        "google-analytics.com",
        "googletagmanager.com",
        "app-measurement.com",
        "fundingchoicesmessages.google.com",
        "imasdk.googleapis.com",
        "admob.com",
        // Yandex / VK / Mail.ru / RuNet Ads & Telemetry
        "an.yandex.ru",
        "mc.yandex.ru",
        "adfox.yandex.ru",
        "metrika.yandex.ru",
        "bs.yandex.ru",
        "awaps.yandex.ru",
        "yandexadexchange.net",
        "appmetrica.yandex.net",
        "ads.vk.com",
        "target.my.com",
        "mytracker.ru",
        "top-fwz1.mail.ru",
        "ad.mail.ru",
        "r.mail.ru",
        "rs.mail.ru",
        "radar.imgsmail.ru",
        "counter.yadro.ru",
        "tns-counter.ru",
        "adfox.ru",
        "begun.ru",
        "adriver.ru",
        "mgid.com",
        "marketgid.com",
        "recreativ.ru",
        "smi2.ru",
        "lentainform.com",
        "directadvert.ru",
        // Mobile Ad SDKs & Attribution
        "appsflyer.com",
        "adjust.com",
        "applovin.com",
        "applvn.com",
        "unityads.unity3d.com",
        "vungle.com",
        "ironsrc.com",
        "chartboost.com",
        "adcolony.com",
        "mopub.com",
        "inmobi.com",
        "startappservice.com",
        "pangle-global.com",
        "pangolin-sdk-toutiao.com",
        "branch.io",
        "kochava.com",
        "singular.net",
        "tenjin.com",
        "tapjoy.com",
        "fyber.com",
        "smaato.net",
        // Social & Platform Trackers
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "log-va.tiktokv.com",
        "mon-va.tiktokv.com",
        "an.facebook.com",
        "ads.instagram.com",
        "ads.twitter.com",
        "analytics.twitter.com",
        "ads.pinterest.com",
        "ct.pinterest.com",
        "ads.linkedin.com",
        "px.ads.linkedin.com",
        "ads.reddit.com",
        "events.redditmedia.com",
        "ads.snapchat.com",
        "tr.snapchat.com",
        // Microsoft / Apple / Xiaomi Telemetry
        "bat.bing.com",
        "clarity.ms",
        "browser.events.data.microsoft.com",
        "vortex.data.microsoft.com",
        "telemetry.microsoft.com",
        "events.data.microsoft.com",
        "ad.xiaomi.com",
        "tracking.miui.com",
        "metrics.icloud.com",
        // Global Ad Exchanges, Programmatic & Popups
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "moatads.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adnxs.com",
        "amazon-adsystem.com",
        "casalemedia.com",
        "indexww.com",
        "smartadserver.com",
        "lijit.com",
        "sharethrough.com",
        "triplelift.com",
        "33across.com",
        "spotxchange.com",
        "teads.tv",
        "yieldmo.com",
        "mediavine.com",
        "adthrive.com",
        "ezoic.net",
        "bidswitch.net",
        "tapad.com",
        "bluekai.com",
        "demdex.net",
        "krxd.net",
        "rlcdn.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "adsterra.com",
        "trafficjunky.com",
        "revcontent.com",
        // Analytics & Session Trackers
        "amplitude.com",
        "mixpanel.com",
        "flurry.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "fullstory.com",
        "segment.io",
        "segment.com",
        "bugsnag.com",
        "onesignal.com",
        "braze.com",
        "clevertap.com",
        "bam.nr-data.net",
        "addthis.com",
        "sharethis.com",
    )

    val phishingAndMalwareDomains: List<String> = listOf(
        "coinhive.com",
        "coin-hive.com",
        "cryptoloot.pro",
        "authedmine.com",
        "minero.cc",
        "webminepool.com",
        "jsecoin.com",
        "monerominer.rocks",
        "ppoi.org",
        "cnhv.co",
        "coinimp.com",
        "minr.pw",
        "deepminer.net",
        "browsermine.com",
        "crypto-loot.com",
        "webminerpool.com",
        "2giga.link",
        "malware-check.disconnect.me",
        "phishing.eset.com",
        "amtso.org",
    )
}
