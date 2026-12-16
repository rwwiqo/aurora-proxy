package com.aurora.proxy.platform

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.util.Locale

val LocalContext = staticCompositionLocalOf { DesktopContext.instance }

class DesktopContext private constructor() {
    companion object {
        const val MODE_PRIVATE = 0
        val instance: DesktopContext = DesktopContext()
    }

    val filesDir: File
        get() = DesktopPlatform.dataDir

    fun getSharedPreferences(name: String, @Suppress("UNUSED_PARAMETER") mode: Int = MODE_PRIVATE): AppPrefs =
        AppPrefs.of(name)
}

object DesktopPlatform {
    val dataDir: File by lazy {
        val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
        val base = if (appData != null) File(appData, "AuroraProxy") else File(System.getProperty("user.home"), ".aurora-proxy")
        base.mkdirs()
        base
    }

    val binDir: File by lazy {
        File(dataDir, "bin").apply { mkdirs() }
    }

    val prefsDir: File by lazy {
        File(dataDir, "prefs").apply { mkdirs() }
    }

    private val _toastFlow = MutableStateFlow<String?>(null)
    val toastFlow: StateFlow<String?> = _toastFlow.asStateFlow()

    fun showToast(message: String) {
        _toastFlow.value = message
    }

    fun clearToast() {
        _toastFlow.value = null
    }

    fun copyToClipboard(text: String) {
        runCatching {
            val selection = StringSelection(text)
            Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
        }
    }

    fun readFromClipboard(): String? = runCatching {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            cb.getData(DataFlavor.stringFlavor) as? String
        } else null
    }.getOrNull()

    fun openUrl(url: String): Boolean = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else {
            ProcessBuilder("cmd", "/c", "start", "", url).start()
            true
        }
    }.getOrDefault(false)

    fun isRussianLocale(): Boolean {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return lang == "ru" || lang == "uk" || lang == "be"
    }

    fun machineId(): String {
        val raw = "${System.getProperty("user.name")}_${System.getenv("COMPUTERNAME") ?: "win"}_${dataDir.absolutePath}"
        return raw.hashCode().toUInt().toString(16)
    }
}

class AppPrefs(name: String) {
    private val file = File(DesktopPlatform.prefsDir, "$name.json")
    private val lock = Any()
    private val json: JSONObject = synchronized(lock) {
        if (file.exists()) {
            runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }
    }

    private fun persist() {
        runCatching { file.writeText(json.toString(), Charsets.UTF_8) }
    }

    fun getString(key: String, def: String? = null): String? = synchronized(lock) {
        if (json.has(key) && !json.isNull(key)) json.optString(key, def ?: "") else def
    }

    fun getBoolean(key: String, def: Boolean = false): Boolean = synchronized(lock) {
        if (json.has(key)) json.optBoolean(key, def) else def
    }

    fun getInt(key: String, def: Int = 0): Int = synchronized(lock) {
        if (json.has(key)) json.optInt(key, def) else def
    }

    fun getLong(key: String, def: Long = 0L): Long = synchronized(lock) {
        if (json.has(key)) json.optLong(key, def) else def
    }

    fun getFloat(key: String, def: Float = 0f): Float = synchronized(lock) {
        if (json.has(key)) json.optDouble(key, def.toDouble()).toFloat() else def
    }

    fun getStringSet(key: String, def: Set<String> = emptySet()): Set<String> = synchronized(lock) {
        val arr = json.optJSONArray(key) ?: return def
        buildSet {
            for (i in 0 until arr.length()) {
                add(arr.optString(i))
            }
        }
    }

    fun edit(): Editor = Editor()

    fun edit(@Suppress("UNUSED_PARAMETER") commit: Boolean = false, block: Editor.() -> Unit) {
        synchronized(lock) {
            Editor().apply(block)
            persist()
        }
    }

    inner class Editor {
        fun putString(key: String, value: String?): Editor {
            synchronized(lock) {
                if (value == null) json.remove(key) else json.put(key, value)
            }
            return this
        }

        fun putBoolean(key: String, value: Boolean): Editor {
            synchronized(lock) { json.put(key, value) }
            return this
        }

        fun putInt(key: String, value: Int): Editor {
            synchronized(lock) { json.put(key, value) }
            return this
        }

        fun putLong(key: String, value: Long): Editor {
            synchronized(lock) { json.put(key, value) }
            return this
        }

        fun putFloat(key: String, value: Float): Editor {
            synchronized(lock) { json.put(key, value.toDouble()) }
            return this
        }

        fun putStringSet(key: String, value: Set<String>): Editor {
            synchronized(lock) { json.put(key, JSONArray(value.toList())) }
            return this
        }

        fun remove(key: String): Editor {
            synchronized(lock) { json.remove(key) }
            return this
        }

        fun apply() {
            synchronized(lock) { persist() }
        }

        fun commit(): Boolean {
            synchronized(lock) { persist() }
            return true
        }
    }

    companion object {
        private val cache = mutableMapOf<String, AppPrefs>()
        fun of(name: String): AppPrefs = synchronized(cache) {
            cache.getOrPut(name) { AppPrefs(name) }
        }
    }
}
