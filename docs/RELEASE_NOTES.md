### What's New in Aurora Proxy v1.1.1

### Fixes & Improvements
- **Fixed Frozen Connect Button Ripple (Linux, Windows & Android)** — Fixed a coroutine cancellation bug on the mascot connect button (`pressBurst`, `celebrate`, and `snowBurst`) where quick clicks or TUN connection transitions left a frozen glowing ring stuck around the edges of the button.
- **Zero Polkit Prompts on Linux TUN (`systemd-resolved`)** — Automatically installs `/etc/polkit-1/rules.d/49-aurora-resolved.rules` during the one-time `pkexec setcap` capability setup so switching between TUN and System Proxy or disconnecting no longer triggers repeated `org.freedesktop.resolve1` password dialogs.
- **Android Tunnel / Proxy Mode Switcher** — Added a **Connection Mode** selector (`Tunnel (TUN)` / `Proxy`) in Android Settings → Network with a concise one-sentence description, allowing local proxy-only mode (`127.0.0.1:20808`) without creating a VPN tunnel when desired.

### Downloads
- **Windows:** `Aurora-Proxy-1.1.1-windows-x64.msi`
- **Linux (x86_64):** `aurora-proxy-1.1.1-linux-x86_64.tar.gz`
- **Android:** `aurora-proxy-1.1.1-android.apk`
- **Checksums:** `SHA256SUMS.txt`
