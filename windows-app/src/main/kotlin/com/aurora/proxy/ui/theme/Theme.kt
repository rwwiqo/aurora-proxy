package com.aurora.proxy.ui.theme

import com.aurora.proxy.platform.DesktopContext as Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.aurora.proxy.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class AuroraPalette(
    val id: String,
    val colorNameRu: String,
    val colorNameEn: String,
    val accent: Color,
    val accentGlow: Color,
    val accentDeep: Color,
    val backgroundTop: Color,
    val backgroundMid: Color,
    val backgroundBottom: Color,
    val surface: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val particleTint: Color,
    val auroraA: Color,
    val auroraB: Color
) {
    fun colorName(isRu: Boolean): String = if (isRu) colorNameRu else colorNameEn

    val swatchBrush: Brush
        get() = Brush.linearGradient(
            listOf(accentGlow, accent, accentDeep)
        )
}

object AuroraPalettes {

    val AuroraGreen = AuroraPalette(
        id = "aurora-green",
        colorNameRu = "Зелёный",
        colorNameEn = "Green",
        accent = Color(0xFF22F57A),
        accentGlow = Color(0xFF98FFC2),
        accentDeep = Color(0xFF0D8E46),
        backgroundTop = Color(0xFF05180D),
        backgroundMid = Color(0xFF082615),
        backgroundBottom = Color(0xFF0C361E),
        surface = Color(0xFF0E301C),
        glassSurface = Color(0x99113B24),
        glassBorder = Color(0x668EFFBC),
        textPrimary = Color(0xFFF2FFF7),
        textSecondary = Color(0xFF96CFAF),
        particleTint = Color(0xFF74FFB0),
        auroraA = Color(0xFF18EE72),
        auroraB = Color(0xFF26D6A8)
    )

    val Crimson = AuroraPalette(
        id = "crimson",
        colorNameRu = "Красный",
        colorNameEn = "Red",
        accent = Color(0xFFD92B3A),
        accentGlow = Color(0xFFFF7A85),
        accentDeep = Color(0xFF8F1220),
        backgroundTop = Color(0xFF1A0608),
        backgroundMid = Color(0xFF280A0E),
        backgroundBottom = Color(0xFF360F14),
        surface = Color(0xFF2E0F14),
        glassSurface = Color(0x99381218),
        glassBorder = Color(0x66FF7E8A),
        textPrimary = Color(0xFFFFF4F5),
        textSecondary = Color(0xFFD6A0A6),
        particleTint = Color(0xFFFF9CA4),
        auroraA = Color(0xFFD42434),
        auroraB = Color(0xFFE84A3C)
    )

    val SakuraBloom = AuroraPalette(
        id = "sakura",
        colorNameRu = "Розовый",
        colorNameEn = "Pink",
        accent = Color(0xFFFF7FBC),
        accentGlow = Color(0xFFFFC2E0),
        accentDeep = Color(0xFFC43A7E),
        backgroundTop = Color(0xFF1B0814),
        backgroundMid = Color(0xFF271020),
        backgroundBottom = Color(0xFF33172B),
        surface = Color(0xFF301727),
        glassSurface = Color(0x99341A2C),
        glassBorder = Color(0x66FFADD5),
        textPrimary = Color(0xFFFFF4F9),
        textSecondary = Color(0xFFD2A6BB),
        particleTint = Color(0xFFFFCBE4),
        auroraA = Color(0xFFFF7FBC),
        auroraB = Color(0xFFC18CFF)
    )

    val VioletNebula = AuroraPalette(
        id = "nebula",
        colorNameRu = "Фиолетовый",
        colorNameEn = "Violet",
        accent = Color(0xFFB49BFF),
        accentGlow = Color(0xFFE0D4FF),
        accentDeep = Color(0xFF7752FF),
        backgroundTop = Color(0xFF0B0719),
        backgroundMid = Color(0xFF160D2E),
        backgroundBottom = Color(0xFF1E1542),
        surface = Color(0xFF201943),
        glassSurface = Color(0x99251C52),
        glassBorder = Color(0x66C8B6FF),
        textPrimary = Color(0xFFF6F2FF),
        textSecondary = Color(0xFFB3A8D6),
        particleTint = Color(0xFFD6C6FF),
        auroraA = Color(0xFFA98CFF),
        auroraB = Color(0xFF57D2FF)
    )

    val Sunset = AuroraPalette(
        id = "sunset",
        colorNameRu = "Оранжевый",
        colorNameEn = "Orange",
        accent = Color(0xFFFF9860),
        accentGlow = Color(0xFFFFD2A6),
        accentDeep = Color(0xFFD25C25),
        backgroundTop = Color(0xFF1B0B06),
        backgroundMid = Color(0xFF2A150D),
        backgroundBottom = Color(0xFF372018),
        surface = Color(0xFF2E1B16),
        glassSurface = Color(0x99361F18),
        glassBorder = Color(0x66FFC19A),
        textPrimary = Color(0xFFFFF6F0),
        textSecondary = Color(0xFFD5B2A1),
        particleTint = Color(0xFFFFCFA2),
        auroraA = Color(0xFFFF8A55),
        auroraB = Color(0xFFFF6499)
    )

    val AmberGold = AuroraPalette(
        id = "amber",
        colorNameRu = "Жёлтый",
        colorNameEn = "Yellow",
        accent = Color(0xFFF2C94C),
        accentGlow = Color(0xFFFFE699),
        accentDeep = Color(0xFFAD7E16),
        backgroundTop = Color(0xFF171205),
        backgroundMid = Color(0xFF241C08),
        backgroundBottom = Color(0xFF33270C),
        surface = Color(0xFF2B210B),
        glassSurface = Color(0x9935290E),
        glassBorder = Color(0x66FFE08A),
        textPrimary = Color(0xFFFFFBF0),
        textSecondary = Color(0xFFD6C8A3),
        particleTint = Color(0xFFFFE082),
        auroraA = Color(0xFFE8BC3A),
        auroraB = Color(0xFFF59E42)
    )

    val Cobalt = AuroraPalette(
        id = "cobalt",
        colorNameRu = "Синий",
        colorNameEn = "Blue",
        accent = Color(0xFF7EB2FF),
        accentGlow = Color(0xFFC6DBFF),
        accentDeep = Color(0xFF3B6FE0),
        backgroundTop = Color(0xFF061020),
        backgroundMid = Color(0xFF0C1B38),
        backgroundBottom = Color(0xFF12274C),
        surface = Color(0xFF132747),
        glassSurface = Color(0x99152C52),
        glassBorder = Color(0x6696C3FF),
        textPrimary = Color(0xFFF2F7FF),
        textSecondary = Color(0xFFA0B8D8),
        particleTint = Color(0xFFB6D2FF),
        auroraA = Color(0xFF6E9DFF),
        auroraB = Color(0xFF4FDFFF)
    )

    val all: List<AuroraPalette> = listOf(
        AuroraGreen,
        Crimson,
        SakuraBloom,
        VioletNebula,
        Sunset,
        AmberGold,
        Cobalt
    )

    fun byId(id: String): AuroraPalette = all.firstOrNull { it.id == id } ?: Cobalt
}

@Immutable
data class AuroraVisualConfig(
    val themeId: String = AuroraPalettes.Cobalt.id,
    val ambientEnabled: Boolean = true,
    val particleType: String = "snow",
    val ambientDensity: Int = 55,
    val liquidGlass: Boolean = true,
    val glassOpacity: Float = 0.55f,
    val rainbowBorder: Boolean = true,
    val showMascot: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val language: String = LANGUAGE_RU,
    val hideIp: Boolean = false,
    val autoConnectOnLaunch: Boolean = false,
    val playerEnabled: Boolean = false,
    val playerSource: String = "system",
    val playerAppFilter: String = "auto",
    val playerLocalPath: String = "",
    val playerLocalName: String = "",
    val playerShowCover: Boolean = true,
    val playerShowProgress: Boolean = true,
    val playerCompact: Boolean = false,
    val playerShowGlow: Boolean = true,
    val playerAutoHide: Boolean = true,
    val playerLoopLocal: Boolean = true,
    val playerVolume: Float = 0.85f
) {
    val isRussian: Boolean get() = language != LANGUAGE_EN

    fun toRustConfigJson(): String {
        val palette = AuroraPalettes.byId(themeId)
        fun Color.toRgbArray(): JSONArray = JSONArray().apply {
            put((red * 255).toInt().coerceIn(0, 255))
            put((green * 255).toInt().coerceIn(0, 255))
            put((blue * 255).toInt().coerceIn(0, 255))
        }

        val themeObj = JSONObject().apply {
            put("id", palette.id)
            put(
                "palette",
                JSONObject().apply {
                    put("name", palette.id)
                    put("accent", palette.accent.toRgbArray())
                    put("background", palette.backgroundTop.toRgbArray())
                    put("surface", palette.surface.toRgbArray())
                    put("text_primary", palette.textPrimary.toRgbArray())
                    put("text_secondary", palette.textSecondary.toRgbArray())
                }
            )
        }

        return JSONObject().apply {
            put("theme_id", themeId)
            put("language", language)
            put("themes", JSONArray().put(themeObj))
            put(
                "ambient",
                JSONObject().apply {
                    put("enabled", ambientEnabled)
                    put("particle_type", particleType)
                    put("density", ambientDensity.coerceIn(10, 140))
                }
            )
            put("liquid_glass", liquidGlass)
            put("rainbow_border", rainbowBorder)
        }.toString()
    }

    companion object {
        const val LANGUAGE_RU = "ru"
        const val LANGUAGE_EN = "en"

        private const val PREFS_NAME = "aurora_ui_prefs"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_AMBIENT_ENABLED = "ambient_enabled"
        private const val KEY_PARTICLE_TYPE = "particle_type"
        private const val KEY_AMBIENT_DENSITY = "ambient_density"
        private const val KEY_LIQUID_GLASS = "liquid_glass"
        private const val KEY_GLASS_OPACITY = "glass_opacity"
        private const val KEY_RAINBOW_BORDER = "rainbow_border"
        private const val KEY_SHOW_MASCOT = "show_mascot"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_HIDE_IP = "hide_ip"
        private const val KEY_AUTO_CONNECT = "auto_connect_on_launch"
        private const val KEY_PLAYER_ENABLED = "player_enabled"
        private const val KEY_PLAYER_SOURCE = "player_source"
        private const val KEY_PLAYER_FILTER = "player_filter"
        private const val KEY_PLAYER_LOCAL_PATH = "player_local_path"
        private const val KEY_PLAYER_LOCAL_NAME = "player_local_name"
        private const val KEY_PLAYER_SHOW_COVER = "player_show_cover"
        private const val KEY_PLAYER_SHOW_PROGRESS = "player_show_progress"
        private const val KEY_PLAYER_COMPACT = "player_compact"
        private const val KEY_PLAYER_SHOW_GLOW = "player_show_glow"
        private const val KEY_PLAYER_AUTO_HIDE = "player_auto_hide"
        private const val KEY_PLAYER_LOOP_LOCAL = "player_loop_local"
        private const val KEY_PLAYER_VOLUME = "player_volume"
        private const val KEY_SPLIT_TUNNEL = "net_split_tunnel"
        private const val KEY_SPLIT_DNS = "net_split_dns"
        private const val KEY_BYEDPI = "net_byedpi"

        private val VALID_PARTICLE_TYPES = setOf("aurora", "snow", "sakura", "ice_dust", "fireflies", "stars")

        fun load(context: Context): AuroraVisualConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedThemeId = prefs.getString(KEY_THEME_ID, AuroraPalettes.Cobalt.id)
                ?: AuroraPalettes.Cobalt.id
            val resolvedThemeId = AuroraPalettes.byId(savedThemeId).id
            val savedParticle = prefs.getString(KEY_PARTICLE_TYPE, "snow") ?: "snow"
            val resolvedParticle = if (savedParticle in VALID_PARTICLE_TYPES) savedParticle else "snow"

            val savedLanguage = prefs.getString(KEY_LANGUAGE, LANGUAGE_RU) ?: LANGUAGE_RU
            val resolvedLanguage = if (savedLanguage == LANGUAGE_EN) LANGUAGE_EN else LANGUAGE_RU

            return AuroraVisualConfig(
                themeId = resolvedThemeId,
                ambientEnabled = prefs.getBoolean(KEY_AMBIENT_ENABLED, true),
                particleType = resolvedParticle,
                ambientDensity = prefs.getInt(KEY_AMBIENT_DENSITY, 55).coerceIn(15, 120),
                liquidGlass = prefs.getBoolean(KEY_LIQUID_GLASS, true),
                glassOpacity = prefs.getFloat(KEY_GLASS_OPACITY, 0.55f).coerceIn(0.08f, 0.96f),
                rainbowBorder = prefs.getBoolean(KEY_RAINBOW_BORDER, true),
                showMascot = prefs.getBoolean(KEY_SHOW_MASCOT, true),
                hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
                language = resolvedLanguage,
                hideIp = prefs.getBoolean(KEY_HIDE_IP, false),
                autoConnectOnLaunch = prefs.getBoolean(KEY_AUTO_CONNECT, false),
                playerEnabled = prefs.getBoolean(KEY_PLAYER_ENABLED, false),
                playerSource = prefs.getString(KEY_PLAYER_SOURCE, "system") ?: "system",
                playerAppFilter = prefs.getString(KEY_PLAYER_FILTER, "auto") ?: "auto",
                playerLocalPath = prefs.getString(KEY_PLAYER_LOCAL_PATH, "") ?: "",
                playerLocalName = prefs.getString(KEY_PLAYER_LOCAL_NAME, "") ?: "",
                playerShowCover = prefs.getBoolean(KEY_PLAYER_SHOW_COVER, true),
                playerShowProgress = prefs.getBoolean(KEY_PLAYER_SHOW_PROGRESS, true),
                playerCompact = prefs.getBoolean(KEY_PLAYER_COMPACT, false),
                playerShowGlow = prefs.getBoolean(KEY_PLAYER_SHOW_GLOW, true),
                playerAutoHide = prefs.getBoolean(KEY_PLAYER_AUTO_HIDE, true),
                playerLoopLocal = prefs.getBoolean(KEY_PLAYER_LOOP_LOCAL, true),
                playerVolume = prefs.getFloat(KEY_PLAYER_VOLUME, 0.85f).coerceIn(0f, 1f)
            )
        }

        fun save(context: Context, config: AuroraVisualConfig, sync: Boolean = true) {
            val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME_ID, AuroraPalettes.byId(config.themeId).id)
                .putBoolean(KEY_AMBIENT_ENABLED, config.ambientEnabled)
                .putString(
                    KEY_PARTICLE_TYPE,
                    if (config.particleType in VALID_PARTICLE_TYPES) config.particleType else "snow"
                )
                .putInt(KEY_AMBIENT_DENSITY, config.ambientDensity.coerceIn(15, 120))
                .putBoolean(KEY_LIQUID_GLASS, config.liquidGlass)
                .putFloat(KEY_GLASS_OPACITY, config.glassOpacity.coerceIn(0.08f, 0.96f))
                .putBoolean(KEY_RAINBOW_BORDER, config.rainbowBorder)
                .putBoolean(KEY_SHOW_MASCOT, config.showMascot)
                .putBoolean(KEY_HAPTICS, config.hapticsEnabled)
                .putString(KEY_LANGUAGE, if (config.language == LANGUAGE_EN) LANGUAGE_EN else LANGUAGE_RU)
                .putBoolean(KEY_HIDE_IP, config.hideIp)
                .putBoolean(KEY_AUTO_CONNECT, config.autoConnectOnLaunch)
                .putBoolean(KEY_PLAYER_ENABLED, config.playerEnabled)
                .putString(KEY_PLAYER_SOURCE, config.playerSource)
                .putString(KEY_PLAYER_FILTER, config.playerAppFilter)
                .putString(KEY_PLAYER_LOCAL_PATH, config.playerLocalPath)
                .putString(KEY_PLAYER_LOCAL_NAME, config.playerLocalName)
                .putBoolean(KEY_PLAYER_SHOW_COVER, config.playerShowCover)
                .putBoolean(KEY_PLAYER_SHOW_PROGRESS, config.playerShowProgress)
                .putBoolean(KEY_PLAYER_COMPACT, config.playerCompact)
                .putBoolean(KEY_PLAYER_SHOW_GLOW, config.playerShowGlow)
                .putBoolean(KEY_PLAYER_AUTO_HIDE, config.playerAutoHide)
                .putBoolean(KEY_PLAYER_LOOP_LOCAL, config.playerLoopLocal)
                .putFloat(KEY_PLAYER_VOLUME, config.playerVolume.coerceIn(0f, 1f))
            if (sync) {
                editor.commit()
            } else {
                editor.apply()
            }
        }

        fun getThemeId(context: Context): String {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_THEME_ID, AuroraPalettes.Cobalt.id) ?: AuroraPalettes.Cobalt.id
            return AuroraPalettes.byId(raw).id
        }

        fun getNetworkFlags(context: Context): NetworkToggleFlags {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return NetworkToggleFlags(
                splitTunneling = prefs.getBoolean(KEY_SPLIT_TUNNEL, false),
                splitDns = prefs.getBoolean(KEY_SPLIT_DNS, true),
                byeDpi = prefs.getBoolean(KEY_BYEDPI, false)
            )
        }

        fun saveNetworkFlags(context: Context, flags: NetworkToggleFlags) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SPLIT_TUNNEL, flags.splitTunneling)
                .putBoolean(KEY_SPLIT_DNS, flags.splitDns)
                .putBoolean(KEY_BYEDPI, flags.byeDpi)
                .commit()
        }
    }
}

@Immutable
data class NetworkToggleFlags(
    val splitTunneling: Boolean = false,
    val splitDns: Boolean = true,
    val byeDpi: Boolean = false
)

object AuroraMotion {
    val smooth = CubicBezierEasing(0.22f, 0.9f, 0.24f, 1f)
    val out = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    fun <T> smoothTween(durationMillis: Int = 420) = tween<T>(durationMillis, easing = smooth)
    fun <T> outTween(durationMillis: Int = 520) = tween<T>(durationMillis, easing = out)
}

val LocalAuroraPalette = staticCompositionLocalOf { AuroraPalettes.Cobalt }
val LocalAuroraConfig = staticCompositionLocalOf { AuroraVisualConfig() }
val LocalWindowActive = compositionLocalOf { true }

@Composable
fun AuroraProxyTheme(
    visualConfig: AuroraVisualConfig = AuroraVisualConfig(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(visualConfig) {
        AuroraVisualConfig.save(context, visualConfig, sync = false)
    }
    val target = AuroraPalettes.byId(visualConfig.themeId)
    val spec = tween<Color>(560, easing = FastOutSlowInEasing)

    val accent by animateColorAsState(target.accent, spec, label = "accent")
    val accentGlow by animateColorAsState(target.accentGlow, spec, label = "glow")
    val accentDeep by animateColorAsState(target.accentDeep, spec, label = "deep")
    val bgTop by animateColorAsState(target.backgroundTop, spec, label = "bgTop")
    val bgMid by animateColorAsState(target.backgroundMid, spec, label = "bgMid")
    val bgBottom by animateColorAsState(target.backgroundBottom, spec, label = "bgBottom")
    val surface by animateColorAsState(target.surface, spec, label = "surface")
    val glassSurface by animateColorAsState(target.glassSurface, spec, label = "glassSurface")
    val glassBorder by animateColorAsState(target.glassBorder, spec, label = "glassBorder")
    val auroraA by animateColorAsState(target.auroraA, spec, label = "auroraA")
    val auroraB by animateColorAsState(target.auroraB, spec, label = "auroraB")

    val textPrimary by animateColorAsState(target.textPrimary, spec, label = "textPrimary")
    val textSecondary by animateColorAsState(target.textSecondary, spec, label = "textSecondary")
    val particleTint by animateColorAsState(target.particleTint, spec, label = "particleTint")

    val animatedPalette = target.copy(
        accent = accent,
        accentGlow = accentGlow,
        accentDeep = accentDeep,
        backgroundTop = bgTop,
        backgroundMid = bgMid,
        backgroundBottom = bgBottom,
        surface = surface,
        glassSurface = glassSurface,
        glassBorder = glassBorder,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        particleTint = particleTint,
        auroraA = auroraA,
        auroraB = auroraB
    )

    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = bgTop,
        primaryContainer = accentDeep,
        onPrimaryContainer = textPrimary,
        secondary = accentGlow,
        onSecondary = bgTop,
        secondaryContainer = surface,
        onSecondaryContainer = textPrimary,
        background = bgTop,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = bgMid,
        onSurfaceVariant = textSecondary,
        outline = glassBorder,
        error = Color(0xFFFF6B81),
        onError = Color(0xFF2A0710),
        errorContainer = Color(0xFF3A111C),
        onErrorContainer = Color(0xFFFFC7D0)
    )

    CompositionLocalProvider(
        LocalAuroraPalette provides animatedPalette,
        LocalAuroraConfig provides visualConfig,
        LocalStrings provides AuroraStrings(visualConfig.isRussian)
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
