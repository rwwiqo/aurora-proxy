### What's New in Aurora Proxy v1.1.0

### Highlights
- **Native Linux System Tray (SNI)** — Full StatusNotifierItem support via Rust (`ksni` / `zbus`) for Waybar, Hyprland, Sway, KDE Plasma, GNOME AppIndicator, XFCE, and Polybar, with full feature parity to Windows: dynamic status icon, left-click show/hide, middle-click VPN toggle, server switcher, connection mode toggle, network diagnostics, and quit.
- **Close to Tray Without Disconnecting** — Closing the window (including `Super + Q` on Hyprland or `Ctrl + H`) hides Aurora Proxy to the system tray while keeping the VPN connection active and pausing background animations to save CPU/GPU.
- **System Tunnel (TUN) & System Proxy Mode Switcher** — Added the Connection Mode selector (`System Proxy` vs `System Tunnel (TUN)`) in Settings → Network and in both Windows and Linux tray menus. On Linux, TUN mode (`aurora0`) routes all system TCP/UDP traffic across all applications with one-time `pkexec setcap` capability grant or `pkexec` fallback.
- **Linux Auto-Updater** — End-to-end automatic updates from GitHub Releases for `.tar.gz` and AppImage installs with atomic replacement, clean tray/VPN shutdown, and automatic relaunch.
- **Network Diagnostics & Hotkeys** — Built-in network diagnostics modal (`Ctrl + D`), plus global app shortcuts (`Ctrl + K` / `Ctrl + Shift + C` toggle VPN, `Ctrl + R` reconnect, `Ctrl + ,` settings, `Ctrl + H` hide to tray).

### Linux & Cross-Platform Fixes
- **WireGuard Compatibility (`sing-box 1.14.11`)** — Migrated WireGuard config generation to the new `endpoints` schema required by `sing-box 1.14.11`.
- **Reliable System Proxy & Crash Cleanup** — Added `gsettings` schema pre-checks for minimal Wayland/Arch setups, single KDE writer detection (`kwriteconfig6`/`kwriteconfig5`), crash-safe proxy flag persistence, atomic `sing-box` extraction, and `SIGTERM`/`SIGINT` shutdown hooks.
- **Linux Media Player (MPRIS)** — Asynchronous cover art loading with cooldown/deduplication, non-blocking `playerctl`/`wpctl`/`pactl` calls with timeouts, automatic unmute on volume slider drag, immediate 150 ms state refresh after playback controls, `kdialog` fallback for file picker, and app filter support.
- **Wayland & Desktop Polish** — Native `wl-copy`/`wl-paste` clipboard support without blocking the UI thread, expanded Linux Split Tunnel app & icon discovery (Flatpak, Snap, XDG, Breeze/Papirus), normalized process names for Split Tunnel rules, and zero-size Skia canvas guards for tiling window managers.
- **Performance & Stability** — Eliminated connect UI freezes and per-frame UI allocations across Desktop & Android, fixed Skia native memory leaks on Linux icon decoding, fixed Windows JNI DLL lock conflicts via versioned extraction, and fixed `packaging/arch/PKGBUILD` line endings.

### Downloads
- **Windows:** `Aurora-Proxy-1.1.0-windows-x64.msi`
- **Linux (x86_64):** `aurora-proxy-1.1.0-linux-x86_64.tar.gz`
- **Android:** `aurora-proxy-1.1.0-android.apk`
- **Checksums:** `SHA256SUMS.txt`
