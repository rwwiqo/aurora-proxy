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
    val isWindows: Boolean = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
    val isLinux: Boolean = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("linux")

    val dataDir: File by lazy {
        val base = if (isWindows) {
            val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
            if (appData != null) File(appData, "AuroraProxy") else File(System.getProperty("user.home"), ".aurora-proxy")
        } else {
            val xdg = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            if (xdg != null) File(xdg, "aurora-proxy") else File(System.getProperty("user.home"), ".config/aurora-proxy")
        }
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
        if (isLinux) {
            val p = runCatching { ProcessBuilder("xdg-open", url).start() }.getOrNull()
            if (p != null) return true
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else if (isWindows) {
            ProcessBuilder("cmd", "/c", "start", "", url).start()
            true
        } else {
            false
        }
    }.getOrDefault(false)

    fun isRussianLocale(): Boolean {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return lang == "ru" || lang == "uk" || lang == "be"
    }

    fun machineId(): String {
        if (isLinux) {
            val linuxId = listOf("/etc/machine-id", "/var/lib/dbus/machine-id")
                .asSequence()
                .map { File(it) }
                .firstOrNull { it.exists() && it.canRead() }
                ?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrNull() }
                ?.takeIf { it.isNotBlank() }
            if (linuxId != null) {
                return "${System.getProperty("user.name")}_$linuxId".hashCode().toUInt().toString(16)
            }
        }
        val host = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME") ?: if (isLinux) "linux" else "win"
        val raw = "${System.getProperty("user.name")}_${host}_${dataDir.absolutePath}"
        return raw.hashCode().toUInt().toString(16)
    }

    @Volatile
    private var cachedWindowsApps: List<WindowsAppEntry>? = null

    fun loadInstalledWindowsApps(forceRefresh: Boolean = false): List<WindowsAppEntry> {
        if (!forceRefresh) {
            cachedWindowsApps?.let { return it }
        }
        if (isLinux) {
            return loadInstalledLinuxApps()
        }
        val script = """
            [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
            ${'$'}ErrorActionPreference = 'SilentlyContinue'
            ${'$'}winDir = [Environment]::GetFolderPath('Windows').ToLowerInvariant()
            ${'$'}sh = New-Object -ComObject WScript.Shell
            ${'$'}dirs = @(
                "${'$'}env:APPDATA\Microsoft\Windows\Start Menu\Programs",
                "${'$'}env:ProgramData\Microsoft\Windows\Start Menu\Programs",
                [Environment]::GetFolderPath('Desktop'),
                [Environment]::GetFolderPath('CommonDesktopDirectory')
            )
            foreach (${'$'}d in ${'$'}dirs) {
                if (-not ${'$'}d -or -not (Test-Path -LiteralPath ${'$'}d)) { continue }
                Get-ChildItem -LiteralPath ${'$'}d -Filter '*.lnk' -Recurse -ErrorAction SilentlyContinue | ForEach-Object {
                    try {
                        ${'$'}sc = ${'$'}sh.CreateShortcut(${'$'}_.FullName)
                        ${'$'}t = ${'$'}sc.TargetPath
                        if (-not ${'$'}t) { return }
                        if (${'$'}t.ToLowerInvariant().EndsWith('\update.exe') -and ${'$'}sc.Arguments -match '--processStart\s+"?([^"\s]+)"?') {
                            ${'$'}realName = ${'$'}Matches[1]
                            ${'$'}found = Get-ChildItem -LiteralPath (Split-Path ${'$'}t) -Filter ${'$'}realName -Recurse -Depth 2 -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
                            if (${'$'}found) { ${'$'}t = ${'$'}found }
                        }
                        if (${'$'}t.ToLowerInvariant().EndsWith('.exe') -and -not ${'$'}t.ToLowerInvariant().StartsWith(${'$'}winDir) -and (Test-Path -LiteralPath ${'$'}t)) {
                            Write-Output ("LNK`t" + ${'$'}_.BaseName + "`t" + ${'$'}t)
                        }
                    } catch {}
                }
            }
            ${'$'}regKeys = @(
                'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
                'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*',
                'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*'
            )
            foreach (${'$'}rk in ${'$'}regKeys) {
                Get-ItemProperty -Path ${'$'}rk -ErrorAction SilentlyContinue | ForEach-Object {
                    try {
                        ${'$'}dn = ('' + ${'$'}_.DisplayName).Trim()
                        if (-not ${'$'}dn) { return }
                        ${'$'}exe = ''
                        ${'$'}di = ('' + ${'$'}_.DisplayIcon).Trim()
                        if (${'$'}di) {
                            ${'$'}di = (${'$'}di -split ',')[0].Trim().Trim('"')
                            if (${'$'}di.ToLowerInvariant().EndsWith('.exe') -and (Test-Path -LiteralPath ${'$'}di)) {
                                ${'$'}exe = ${'$'}di
                            }
                        }
                        if (-not ${'$'}exe) {
                            ${'$'}loc = ('' + ${'$'}_.InstallLocation).Trim().Trim('"')
                            if (${'$'}loc -and (Test-Path -LiteralPath ${'$'}loc)) {
                                ${'$'}cand = Get-ChildItem -LiteralPath ${'$'}loc -Filter '*.exe' -File -ErrorAction SilentlyContinue |
                                    Where-Object { ${'$'}_.Name -notmatch '^(unins|setup|install|update|crash|helper)' } |
                                    Sort-Object Length -Descending |
                                    Select-Object -First 1 -ExpandProperty FullName
                                if (${'$'}cand) { ${'$'}exe = ${'$'}cand }
                            }
                        }
                        if (${'$'}exe -and -not ${'$'}exe.ToLowerInvariant().StartsWith(${'$'}winDir)) {
                            Write-Output ("REG`t" + ${'$'}dn + "`t" + ${'$'}exe)
                        }
                    } catch {}
                }
            }
            ${'$'}appPathKeys = @(
                'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\*',
                'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\*'
            )
            foreach (${'$'}apk in ${'$'}appPathKeys) {
                Get-ItemProperty -Path ${'$'}apk -ErrorAction SilentlyContinue | ForEach-Object {
                    try {
                        ${'$'}p = ('' + ${'$'}_.'(default)').Trim().Trim('"')
                        if (${'$'}p -and ${'$'}p.ToLowerInvariant().EndsWith('.exe') -and -not ${'$'}p.ToLowerInvariant().StartsWith(${'$'}winDir) -and (Test-Path -LiteralPath ${'$'}p)) {
                            ${'$'}bn = [System.IO.Path]::GetFileNameWithoutExtension(${'$'}p)
                            Write-Output ("APP`t" + ${'$'}bn + "`t" + ${'$'}p)
                        }
                    } catch {}
                }
            }
            Get-Process -ErrorAction SilentlyContinue | Where-Object { ${'$'}_.Path } | ForEach-Object {
                try {
                    ${'$'}p = ${'$'}_.Path
                    if (-not ${'$'}p.ToLowerInvariant().StartsWith(${'$'}winDir) -and (Test-Path -LiteralPath ${'$'}p)) {
                        ${'$'}desc = ${'$'}_.MainModule.FileVersionInfo.FileDescription
                        if (-not ${'$'}desc) { ${'$'}desc = ${'$'}_.ProcessName }
                        Write-Output ("PROC`t" + ${'$'}desc + "`t" + ${'$'}p)
                    }
                } catch {}
            }
        """.trimIndent()

        val skipExeRegex = Regex(
            """^(unins|uninstall|setup|install|updater|update|crash|helper|maintenance|redist|vcredist|aurora proxy|sing-box|conhost|powershell|cmd|wscript|cscript|rundll32|svchost|msiexec|java|javaw).*""",
            RegexOption.IGNORE_CASE
        )
        val byExe = LinkedHashMap<String, WindowsAppEntry>()
        runCatching {
            val scriptFile = File(dataDir, "aurora-scan-apps.ps1")
            scriptFile.writeText(script, Charsets.UTF_8)
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-WindowStyle",
                "Hidden",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                scriptFile.absolutePath
            ).redirectErrorStream(true).start()
            val lines = proc.inputStream.bufferedReader(Charsets.UTF_8).readLines()
            proc.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)
            if (proc.isAlive) proc.destroyForcibly()

            for (line in lines) {
                val parts = line.split('\t')
                if (parts.size < 3) continue
                val kind = parts[0]
                val rawLabel = parts[1].trim()
                val exePath = parts[2].trim()
                val exeFile = File(exePath)
                val exeName = exeFile.name
                if (!exeName.endsWith(".exe", ignoreCase = true)) continue
                val baseName = exeName.removeSuffix(".exe").removeSuffix(".EXE")
                if (skipExeRegex.matches(baseName) || skipExeRegex.matches(rawLabel)) continue
                val key = exeName.lowercase(Locale.ROOT)
                val label = rawLabel.ifBlank { baseName }
                val existing = byExe[key]
                val preferNew = existing == null ||
                    ((kind == "LNK" || kind == "REG") && existing.label.equals(baseName, ignoreCase = true) && !label.equals(baseName, ignoreCase = true))
                if (preferNew) {
                    byExe[key] = WindowsAppEntry(exeName = exeName, label = label, exePath = exePath)
                }
            }
        }
        val sorted = byExe.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        if (sorted.isNotEmpty()) {
            cachedWindowsApps = sorted
        }
        return sorted
    }

    private fun loadInstalledLinuxApps(): List<WindowsAppEntry> {
        val byBin = LinkedHashMap<String, WindowsAppEntry>()
        val home = System.getProperty("user.home").orEmpty()
        val dirs = listOf(
            File("/usr/share/applications"),
            File("/usr/local/share/applications"),
            File("/var/lib/flatpak/exports/share/applications"),
            File("/var/lib/snapd/desktop/applications"),
            File(home, ".local/share/applications"),
            File(home, ".local/share/flatpak/exports/share/applications")
        )
        val ignoredBins = setOf(
            "aurora-proxy", "sing-box", "sh", "bash", "zsh", "fish", "dash",
            "env", "xdg-open", "gtk-launch", "pkexec", "sudo"
        )
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            dir.listFiles { f -> f.isFile && f.name.endsWith(".desktop") }?.forEach { file ->
                runCatching {
                    var inDesktopEntry = false
                    var name = ""
                    var execLine = ""
                    var iconName = ""
                    var noDisplay = false
                    for (raw in file.readLines(Charsets.UTF_8)) {
                        val line = raw.trim()
                        if (line.startsWith("[")) {
                            inDesktopEntry = (line == "[Desktop Entry]")
                            continue
                        }
                        if (!inDesktopEntry) continue
                        when {
                            line.startsWith("NoDisplay=") -> noDisplay = line.substringAfter('=').equals("true", ignoreCase = true)
                            line.startsWith("Name=") && name.isEmpty() -> name = line.substringAfter('=').trim()
                            line.startsWith("Exec=") && execLine.isEmpty() -> execLine = line.substringAfter('=').trim()
                            line.startsWith("Icon=") && iconName.isEmpty() -> iconName = line.substringAfter('=').trim()
                        }
                    }
                    if (noDisplay || execLine.isBlank()) return@runCatching
                    val tokens = parseDesktopExecTokens(execLine)
                    val resolvedCmd = resolveLinuxExecCommand(tokens) ?: return@runCatching
                    val binName = File(resolvedCmd).name
                    if (binName.isBlank() || binName.lowercase(Locale.ROOT) in ignoredBins) return@runCatching
                    val key = binName.lowercase(Locale.ROOT)
                    if (!byBin.containsKey(key)) {
                        byBin[key] = WindowsAppEntry(
                            exeName = binName,
                            label = name.ifBlank { binName },
                            exePath = resolvedCmd,
                            iconName = iconName
                        )
                    }
                }
            }
        }
        val sorted = byBin.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        if (sorted.isNotEmpty()) {
            cachedWindowsApps = sorted
        }
        return sorted
    }

    private fun parseDesktopExecTokens(execLine: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escape = false
        for (ch in execLine) {
            if (escape) {
                cur.append(ch)
                escape = false
                continue
            }
            if (ch == '\\' && quote != '\'') {
                escape = true
                continue
            }
            if (quote != null) {
                if (ch == quote) {
                    quote = null
                } else {
                    cur.append(ch)
                }
            } else {
                when {
                    ch == '"' || ch == '\'' -> quote = ch
                    ch.isWhitespace() -> {
                        if (cur.isNotEmpty()) {
                            result.add(cur.toString())
                            cur.clear()
                        }
                    }
                    else -> cur.append(ch)
                }
            }
        }
        if (cur.isNotEmpty()) result.add(cur.toString())
        return result
    }

    private fun resolveLinuxExecCommand(tokens: List<String>): String? {
        if (tokens.isEmpty()) return null
        var idx = 0
        while (idx < tokens.size) {
            val t = tokens[idx]
            val base = File(t).name
            if (base == "env") {
                idx++
                while (idx < tokens.size && (tokens[idx].contains('=') || tokens[idx].startsWith("-"))) {
                    idx++
                }
                continue
            }
            if (t.contains('=') && !t.startsWith("/")) {
                idx++
                continue
            }
            if (base == "flatpak") {
                idx++
                if (idx < tokens.size && tokens[idx] == "run") idx++
                while (idx < tokens.size && tokens[idx].startsWith("-")) {
                    val flag = tokens[idx]
                    idx++
                    if (flag == "--command" && idx < tokens.size) {
                        return tokens[idx]
                    }
                }
                val appId = tokens.getOrNull(idx) ?: return null
                return appId.substringAfterLast('.').lowercase(Locale.ROOT)
            }
            return t
        }
        return null
    }
}

data class WindowsAppEntry(
    val exeName: String,
    val label: String,
    val exePath: String,
    val iconName: String = ""
)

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
        runCatching {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.toString(), Charsets.UTF_8)
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Exception) {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
        }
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
