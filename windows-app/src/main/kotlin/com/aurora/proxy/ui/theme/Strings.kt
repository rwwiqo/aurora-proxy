package com.aurora.proxy.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

class AuroraStrings(val isRu: Boolean = true) {
    private fun s(ru: String, en: String): String = if (isRu) ru else en

    val brandSmall = "PROXY"
    val statusProtected = s("Защищено", "Protected")
    val statusConnecting = s("Подключение", "Connecting")
    val statusOffline = s("Не подключено", "Disconnected")
    val vpnConnected = s("VPN подключён", "VPN connected")
    val vpnConnecting = s("Устанавливаем туннель…", "Establishing tunnel…")
    val tapToConnect = s("Нажмите, чтобы подключиться", "Tap to connect")
    val encryptedHint = s("Трафик зашифрован", "Traffic is encrypted")
    val checkTunnel = s("Проверить туннель", "Test tunnel")
    val testingTunnel = s("Проверяем…", "Testing…")
    fun tunnelOk(ms: Int) = s("Туннель работает · $ms мс", "Tunnel is up · $ms ms")
    val tunnelFail = s("Через VPN нет ответа", "No response through VPN")

    val statPing = s("Пинг", "Ping")
    val statIp = s("IP", "IP")
    val statSession = s("Сессия", "Session")
    val noValue = "—"
    fun ms(value: Int) = s("$value мс", "$value ms")
    fun udpMs(value: Int) = s("~$value мс", "~$value ms")

    val servers = s("Серверы", "Servers")
    val activeServer = s("Активный", "Active")
    val selectedServer = s("Выбран", "Selected")
    val noServers = s("Нет серверов", "No servers")
    val noServersHint = s("Добавьте подписку или ключ доступа", "Add a subscription or access key")
    val add = s("Добавить", "Add")
    val addKey = s("Ключ", "Key")
    val addSubscription = s("Подписка", "Subscription")
    val allServers = s("Все серверы", "All servers")
    val searchServers = s("Страна, имя или протокол", "Country, name or protocol")
    val clear = s("Очистить", "Clear")
    val pingAll = s("Пинг всех", "Ping all")
    val pinging = s("Проверяем…", "Pinging…")
    val refresh = s("Обновить", "Refresh")
    val refreshing = s("Обновление…", "Refreshing…")
    val best = s("Лучший", "Best")
    val ping = s("Пинг", "Ping")
    val pingChecking = s("…", "…")
    val nothingFound = s("Ничего не найдено", "Nothing found")
    val noServersPrompt = s("Сначала добавьте сервер или подписку", "Add a server or subscription first")

    val settingsTitle = s("Настройки", "Settings")
    val done = s("Готово", "Done")
    val language = s("Язык", "Language")
    val sectionLook = s("ОФОРМЛЕНИЕ", "APPEARANCE")
    val sectionEffects = s("ЭФФЕКТЫ", "EFFECTS")
    val sectionNetwork = s("СЕТЬ", "NETWORK")
    val sectionSystem = s("СИСТЕМА", "SYSTEM")
    val accentColor = s("Акцент", "Accent")
    val mascotTitle = s("Живая кнопка подключения", "Live connect button")
    val mascotSub = s("Анимированный маскот, эмоции и эффекты при подключении", "Animated mascot, expressions and connection effects")
    val hapticsTitle = s("Виброотклик", "Haptic feedback")
    val hapticsSub = s("Лёгкая вибрация при нажатиях, подключении и трюках", "Subtle vibration on taps, connect and mascot tricks")
    val glassTitle = s("Прозрачность интерфейса", "Interface transparency")
    val glassSub = s("Уровень прозрачности карточек и панелей", "Transparency level of cards and panels")
    val rainbowTitle = s("Обводка", "Outline")
    val rainbowSub = s("Светящийся контур карточек и активных элементов", "Glowing outline around cards and active elements")
    val sectionProtection = s("БЛОКИРОВКА РЕКЛАМЫ И ЗАЩИТА", "AD & THREAT PROTECTION")
    val blockAdsTitle = s("Блокировать рекламу и трекеры", "Block ads & trackers")
    val blockAdsSub = s(
        "Блокирует рекламные и аналитические домены при включённом VPN",
        "Blocks advertising and analytics domains while VPN is active"
    )
    val blockMalwareTitle = s("Защита от фишинга и вредоносных сайтов", "Phishing & malware protection")
    val blockMalwareSub = s(
        "Блокирует опасные и фишинговые сайты отдельно от блокировки рекламы",
        "Blocks dangerous and phishing sites separately from ad blocking"
    )
    val protectionFootnote = s(
        "Настройки сохраняются на устройстве и применяются автоматически.",
        "Settings are saved on this device and applied automatically."
    )
    fun blockedStats(session: Long, total: Long) = s(
        "Заблокировано: $session за сессию · $total всего",
        "Blocked: $session this session · $total total"
    )
    fun blockedTotalOnly(total: Long) = s(
        "Всего заблокировано: $total",
        "Total blocked: $total"
    )
    val blockedActiveZero = s(
        "Защита активна · заблокировано: 0",
        "Protection active · blocked: 0"
    )
    fun blockedHomeBadge(session: Long, total: Long) = if (session > 0L) {
        s("Заблокировано рекламы и трекеров: $session", "Ads & trackers blocked: $session")
    } else {
        s("Защита от рекламы активна · всего: $total", "Ad shield active · total: $total")
    }
    val particlesTitle = s("Частицы", "Particles")
    fun particlesSub(hz: Int) = s("Плавная анимация на фоне · экран $hz Гц", "Smooth background animation · $hz Hz screen")
    val density = s("Плотность", "Density")
    val particleAurora = s("Сияние", "Aurora")
    val particleSnow = s("Снег", "Snow")
    val particleSakura = s("Сакура", "Sakura")
    val particleFrost = s("Иней", "Frost")
    val particleFireflies = s("Светлячки", "Fireflies")
    val particleStars = s("Звёзды", "Stars")
    val splitTunnelTitle = s("Раздельный туннель", "Split tunneling")
    val splitTunnelSub = s("Выбор приложений для работы через VPN или напрямую", "Choose which apps use the VPN or connect directly")
    val connectionModeTitle = s("Режим подключения", "Connection mode")
    val connectionModeProxy = s("Системный прокси", "System Proxy")
    val connectionModeTun = s("Туннель (TUN)", "System Tunnel (TUN)")
    val connectionModeProxyHint = s(
        "Настраивает системный прокси без прав администратора. Подходит для браузеров и большинства приложений.",
        "Sets the system proxy without root/admin rights. Works with browsers and most apps."
    )
    val connectionModeTunHintLinux = s(
        "Перенаправляет весь трафик системы (TCP/UDP, игры, терминал) через виртуальный интерфейс. Может запросить пароль администратора (pkexec).",
        "Routes all system traffic (TCP/UDP, games, terminal) through a virtual interface. May prompt for admin password (pkexec)."
    )
    val connectionModeTunHintWindows = s(
        "Перенаправляет весь трафик системы (TCP/UDP, игры, приложения) через виртуальный интерфейс. Требует запуска от имени администратора.",
        "Routes all system traffic (TCP/UDP, games, apps) through a virtual interface. Requires running as Administrator."
    )
    val connectionModeReconnectHint = s(
        "Изменение режима применится при следующем подключении.",
        "Mode change applies on the next connection."
    )
    val autoConnectTitle = s("Автоподключение", "Auto-connect")
    val autoConnectSub = s("Подключаться к VPN сразу при запуске", "Connect to VPN automatically on launch")
    val smartDnsTitle = s("Умный DNS", "Smart DNS")
    val smartDnsSub = s("Сервисы, которые открываются напрямую", "Services routed directly")
    val byeDpiTitle = s("ByeDPI", "ByeDPI")
    val byeDpiSub = s("Локальный обход DPI фрагментацией", "Local DPI bypass via fragmentation")
    val displayTitle = s("Экран", "Display")
    fun displayValue(hz: Int) = s("$hz Гц", "$hz Hz")
    val displaySub = s("Текущая частота обновления экрана", "Current screen refresh rate")
    val notifSettingsTitle = s("Уведомление VPN", "VPN notification")
    val notifSettingsSub = s(
        "Нужно, чтобы показывать статус, скорость и кнопки управления VPN",
        "Needed to show VPN status, speed and quick controls"
    )
    val backgroundTitle = s("Фоновая работа", "Background activity")
    val backgroundSub = s(
        "Снятие ограничений батареи, чтобы VPN не отключался в фоне",
        "Disable battery limits so VPN stays active in the background"
    )
    val open = s("Открыть", "Open")
    val logsTitle = s("Журнал ядра", "Core log")
    val reset = s("Сбросить", "Reset")
    val choose = s("Выбрать", "Choose")

    val splitTunnelSheetSub = s(
        "Выберите режим и отметьте нужные приложения. Изменения применятся при переподключении.",
        "Pick a mode and select apps. Changes apply on reconnect."
    )
    val modeAll = s("Всё через VPN", "All through VPN")
    val modeAllHint = s("Отмеченные приложения пойдут напрямую, мимо туннеля", "Marked apps bypass the tunnel")
    val modeSelected = s("Только выбранные", "Selected only")
    val modeSelectedHint = s("Через VPN пойдут только отмеченные приложения", "Only marked apps use the tunnel")
    val searchApps = s("Найти приложение", "Find an app")
    val loadingApps = s("Собираем список приложений…", "Loading installed apps…")
    fun selectedApps(n: Int) = s("Выбрано: $n", "$n selected")
    val viaVpn = s("Через VPN", "Via VPN")
    val direct = s("Напрямую", "Direct")
    val noAppsFound = s("Приложения не найдены", "No apps found")

    val smartDnsSheetSub = s(
        "Выбранные сервисы открываются через вашего провайдера. Всё остальное — через VPN.",
        "Selected services open through your ISP. Everything else goes through the VPN."
    )
    val dnsEnabled = s("Умный DNS", "Smart DNS")
    val dnsEnabledSub = s("Раздельная маршрутизация по доменам", "Per-domain routing")
    val dnsNote = s(
        "Правила применяются к DNS-запросам и доменам внутри туннеля. Изменения вступят в силу при следующем подключении.",
        "Rules apply to DNS lookups and domains inside the tunnel. Changes take effect on the next connection."
    )
    val catAll = s("Все", "All")
    val catAi = s("Нейросети", "AI")
    val catVideo = s("Видео", "Video")
    val catSocial = s("Соцсети", "Social")
    val catWork = s("Работа", "Work")
    val catGames = s("Игры", "Games")
    val catRu = s("Россия", "Russia")
    val catOther = s("Другое", "Other")
    fun servicesDirect(n: Int) = s("Напрямую: $n", "Direct: $n")
    val dnsApplyHint = s("Применится при следующем подключении", "Applies on the next connection")

    val addSubTitle = s("Новая подписка", "New subscription")
    val addSubSubtitle = s(
        "Вставьте ссылку на подписку или ключ — серверы добавятся автоматически.",
        "Paste a subscription link or key — servers are added automatically."
    )
    val paste = s("Вставить", "Paste")
    val pasteHint = s("Ключ или ссылка на подписку", "Key or subscription URL")
    val keyPlaceholder = s("vless://…  ·  https://…", "vless://…  ·  https://…")
    val supportedFormats = s(
        "VLESS · VMess · Trojan · Shadowsocks · Hysteria2 · TUIC · WireGuard · AnyTLS · SOCKS5 · sing-box / Xray JSON · Clash YAML",
        "VLESS · VMess · Trojan · Shadowsocks · Hysteria2 · TUIC · WireGuard · AnyTLS · SOCKS5 · sing-box / Xray JSON · Clash YAML"
    )
    val save = s("Сохранить", "Save")
    val connectNow = s("Подключиться", "Connect")
    val pasteFromClipboard = s("Из буфера", "From clipboard")
    val pickBest = s("Выбрать лучший", "Pick best")
    val pickingBest = s("Поиск…", "Finding…")
    val favoritesChip = s("Избранные", "Favorites")
    fun bestServerPicked(name: String, ms: Int) = s("Выбран лучший: $name ($ms мс)", "Best server: $name ($ms ms)")
    val noReachableServers = s("Нет доступных серверов", "No reachable servers")
    val loading = s("Загрузка…", "Loading…")
    fun savedSubs(n: Int) = s("Сохранённые подписки · $n", "Saved subscriptions · $n")
    val forget = s("Забыть", "Forget")
    fun importedProfiles(n: Int) = s("Добавлено серверов: $n", "Servers added: $n")
    fun skippedProfiles(n: Int) = s("Пропущено: $n", "Skipped: $n")
    val needInput = s("Введите ключ или ссылку на подписку", "Enter a key or subscription URL")
    val noSubUrl = s("Нет сохранённой ссылки на подписку", "No saved subscription URL")
    val subscriptionAdded = s("Серверы добавлены", "Servers added")
    val back = s("Назад", "Back")
    val clipboardEmpty = s("Буфер обмена пуст", "Clipboard is empty")

    val traffic = s("Трафик", "Traffic")
    val used = s("Использовано", "Used")
    val until = s("до", "until")
    val gb = s("ГБ", "GB")
    val mb = s("МБ", "MB")
    fun profileCount(n: Int) = s("Серверов: $n", "Servers: $n")

    val permissionDenied = s("Разрешение на VPN не выдано", "VPN permission was denied")
    val connectFailed = s("Не удалось запустить VPN", "Could not start the VPN")
    val connectTimeout = s("Туннель не поднялся. Попробуйте другой сервер.", "The tunnel did not come up. Try another server.")
    val disconnect = s("Отключить", "Disconnect")
    fun subscriptionUpdated(n: Int) = s("Подписка обновлена · $n серверов", "Subscription updated · $n servers")

    val notifyProtected = s("Защищено", "Protected")
    val notifyConnecting = s("Подключение", "Connecting")
    val notifyDisconnect = s("Отключить", "Disconnect")
    val notifyPause15m = s("Пауза 15 мин", "Pause 15 min")
    val notifySwitch = s("Переключить", "Switch")
    val notifyOpen = s("Открыть Aurora Proxy", "Open Aurora Proxy")
    val notifyConnectingMeta = s("Устанавливаем защищённый туннель…", "Establishing a secure tunnel…")
    val notifyNoPing = s("Пинг недоступен", "Ping unavailable")

    val languageRu = "Русский"
    val languageEn = "English"
    fun serverCount(n: Int) = s("Серверы · $n", "Servers · $n")
    fun allServersCount(n: Int) = s("Все ($n)", "All ($n)")
    val search = s("Поиск", "Search")
    val close = s("Закрыть", "Close")
    val noSavedServers = s("Нет сохранённых серверов", "No saved servers")
    val noSavedServersHint = s("Добавьте ключ или подписку, чтобы начать", "Add a key or subscription to start")
    val noServersSnack = s(
        "Нет сохранённых серверов. Добавьте ключ или подписку.",
        "No saved servers. Add a key or subscription."
    )
    val noSubUrlSnack = s(
        "Нет сохранённой URL-подписки. Добавьте ссылку.",
        "No saved subscription URL. Add a link."
    )
    val refreshError = s("Не удалось обновить подписку", "Could not refresh the subscription")
    val coreReadError = s("Ошибка чтения ядра", "Core read error")
    val invalidCoreJson = s("Некорректный ответ ядра", "Invalid core response")
    val tunnelTesting = s("Проверка туннеля…", "Testing the tunnel…")
    fun tunnelError(message: String) = s("Нет ответа через VPN: $message", "No response through VPN: $message")
    fun pingUdp(value: Int) = s("~$value мс UDP", "~$value ms UDP")
    fun trafficOf(usedText: String, totalText: String) = s("Трафик: $usedText / $totalText", "Traffic: $usedText / $totalText")
    fun usedOf(usedText: String) = s("Использовано: $usedText", "Used: $usedText")
    fun untilDate(date: String) = s("до $date", "until $date")
    val errorShort = s("ошибка", "error")
    fun appsCount(n: Int) = s("Приложений: $n", "Apps: $n")
    fun viaVpnCount(n: Int) = s("Через VPN: $n", "Via VPN: $n")
    fun directCount(n: Int) = s("Напрямую: $n", "Direct: $n")
    fun servicesCount(n: Int) = s("Сервисов: $n", "Services: $n")
    val splitTunnelActive = s("Раздельный туннель включён", "Split tunneling is on")
    val smartDnsActive = s("Умный DNS включён", "Smart DNS is on")
    val settingsNetworkNote = s(
        "Изменения маршрутизации применятся при следующем подключении.",
        "Routing changes apply on the next connection."
    )
    val filterApps = s("Фильтр приложений", "Filter apps")
    val dnsCatalog = s("Каталог сервисов", "Service catalog")
    fun selectedServices(n: Int) = s("Выбрано сервисов: $n", "Services selected: $n")
    val checkIp2ip = s("Проверить IP на 2ip", "Check IP on 2ip")
    val manualKeys = s("Ключи", "Keys")
    val all = s("Все", "All")
    val removeSub = s("Удалить", "Remove")

    val aboutTitle = s("О приложении", "About")
    val aboutSub = s("Версия, обновления и обратная связь", "Version, updates & feedback")
    val checkUpdates = s("Проверить обновления", "Check for updates")
    val checkingUpdates = s("Проверяем обновления…", "Checking for updates…")
    val upToDate = s("У вас установлена последняя версия", "You're on the latest version")
    fun updateAvailableBanner(version: String) = s("Доступна новая версия v$version", "New version v$version available")
    val updateAvailableTitle = s("Доступна новая версия", "Update available")
    val updateInstall = s("Установить", "Install")
    val updateLater = s("Позже", "Later")
    fun updateDownloading(percent: Int) = s("Загрузка обновления… $percent%", "Downloading update… $percent%")
    val updateNeedsPermission = s(
        "Разрешите установку из этого источника и нажмите «Установить» ещё раз",
        "Allow installs from this source and tap Install again"
    )
    val updateReady = s("Обновление скачано и готово к установке", "Update downloaded and ready to install")
    val supportTitle = s("Поддержка и идеи", "Support & Ideas")
    val supportSub = s(
        "Есть идея для новой фичи или обновления? Напишите нам — мы читаем каждое письмо!",
        "Have an idea for a feature or update? Write to us — we read every message!"
    )
    val suggestIdeaBtn = s("Посоветовать идею", "Suggest an idea")
    val emailCopied = s("Почта скопирована", "Email copied")

    val playerTitle = s("Мини-плеер", "Mini Player")
    val playerSub = s("Музыка на главном экране, источник и вид", "Home screen music widget, source & visuals")
    val playerEnableTitle = s("Показывать на главном экране", "Show on home screen")
    val playerEnableSub = s("Компактный плеер прямо над сервером", "Compact player above the server card")
    val playerSourceSection = s("ИСТОЧНИК", "SOURCE")
    val playerModeSystem = s("Системная музыка", "Music sync")
    val playerModeLocal = s("Свой файл", "Local file")
    val playerSystemHint = s(
        "Показывает текущий трек из Spotify, Яндекса, SoundCloud, Telegram и других плееров, пропуская видео из TikTok и YouTube",
        "Shows the current track from Spotify, Yandex, SoundCloud, Telegram and other players, skipping TikTok & YouTube videos"
    )
    val playerPickFile = s("Выбрать .mp3 / .mp4 файл", "Choose .mp3 / .mp4 file")
    val playerNoFileSelected = s("Файл не выбран", "No file selected")
    val playerLoopTitle = s("Повтор трека", "Repeat track")
    val playerLoopSub = s("Зациклить воспроизведение файла", "Loop local audio playback")
    val playerVolumeTitle = s("Громкость", "Volume")
    val playerVisualSection = s("ВИЗУАЛ И ПОВЕДЕНИЕ", "VISUALS & BEHAVIOR")
    val playerAutoHideTitle = s("Авто-скрытие", "Auto-hide")
    val playerAutoHideSub = s("Прятать плеер, когда музыка не играет", "Hide player when nothing is playing")
    val playerShowCoverTitle = s("Обложка трека", "Album cover")
    val playerShowCoverSub = s("Показывать миниатюру или иконку ноты", "Show artwork thumbnail or music badge")
    val playerShowProgressTitle = s("Полоса прогресса", "Progress bar")
    val playerShowProgressSub = s("Тонкая линия времени внизу плеера", "Thin timeline bar at the bottom")
    val playerCompactTitle = s("Режим островка", "Island mode")
    val playerCompactSub = s("Сворачивается в компактную пилюлю с эквалайзером и раскрывается по нажатию", "Collapses into a slim pill with equalizer and expands on tap")
    val playerGlowTitle = s("Подсветка под тему", "Theme highlight")
    val playerGlowSub = s("Мягкий акцентный контур при проигрывании", "Subtle themed accent glow while playing")
    val playerNothingPlaying = s("Ничего не играет", "Nothing playing")
    val playerStartMusicHint = s("Включите трек в плеере", "Start playback in your player")
    val playerGrantAccess = s("Разрешить доступ к медиа", "Grant media access")
    val playerGrantAccessSub = s(
        "Нужен доступ к уведомлениям, чтобы видеть треки из Spotify, Яндекса и SoundCloud",
        "Notification access is needed to read tracks from Spotify, Yandex & SoundCloud"
    )
    val playerOnBadge = s("Вкл", "On")
    val playerOffBadge = s("Выкл", "Off")

    val diagTitle = s("Диагностика сети", "Network Diagnostics")
    val diagSub = s("Внешний IP, страна, DNS и задержка до узлов", "External IP, country, DNS & endpoint latency")
    val diagRun = s("Повторить проверку", "Run again")
    val diagRunning = s("Проверяем соединение…", "Running diagnostics…")
    val diagCopyReport = s("Копировать отчёт", "Copy report")
    val diagCopied = s("Отчёт скопирован в буфер", "Report copied to clipboard")
    val diagActiveIp = s("Внешний IP", "External IP")
    val diagDirectIp = s("Прямой IP (без прокси)", "Direct IP (bypass)")
    val diagIpMasked = s("IP скрыт", "IP masked")
    val diagIpSame = s("Совпадает с прямым", "Matches direct IP")
    val diagUnavailable = s("Недоступно", "Unavailable")
    val diagDnsTitle = s("DNS-резолвер", "DNS resolver")
    val diagProbesTitle = s("ПРОВЕРКА УЗЛОВ", "ENDPOINT PROBES")
    val diagEnvTitle = s("ОКРУЖЕНИЕ", "ENVIRONMENT")

    val hotkeysTitle = s("Горячие клавиши", "Keyboard shortcuts")
    val hotkeysConnect = s("Подключить / отключить VPN", "Connect / disconnect VPN")
    val hotkeysReconnect = s("Переподключить VPN", "Reconnect VPN")
    val hotkeysDiag = s("Диагностика сети", "Network diagnostics")
    val hotkeysSettings = s("Настройки", "Settings")
    val hotkeysHide = s("Свернуть в трей", "Hide to tray")
}

val LocalStrings = staticCompositionLocalOf { AuroraStrings(true) }
