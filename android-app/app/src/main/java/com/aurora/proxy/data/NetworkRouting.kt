package com.aurora.proxy.data

import android.content.Context
import androidx.core.content.edit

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
    private const val KEY_SPLIT_MODE = "split_mode"
    private const val KEY_SPLIT_PACKAGES = "split_packages"
    private const val KEY_BLOCK_ADS = "protection_block_ads"
    private const val KEY_BLOCK_MALWARE = "protection_block_malware"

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
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "app-measurement.com",
        "an.yandex.ru",
        "mc.yandex.ru",
        "adfox.yandex.ru",
        "metrika.yandex.ru",
        "ads.vk.com",
        "target.my.com",
        "top-fwz1.mail.ru",
        "appsflyer.com",
        "adjust.com",
        "applovin.com",
        "applvn.com",
        "unityads.unity3d.com",
        "vungle.com",
        "ironsrc.com",
        "chartboost.com",
        "adcolony.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "an.facebook.com",
        "amplitude.com",
        "mixpanel.com",
        "flurry.com",
        "branch.io",
        "kochava.com",
        "moatads.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adnxs.com",
        "amazon-adsystem.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "fullstory.com",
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
        "2giga.link",
        "malware-check.disconnect.me",
    )
}
