<div align="center">

<a href="https://rwwiqo.github.io/aurora-proxy/">
  <img src="docs/assets/hero-banner.svg" alt="Aurora Proxy — Cross-platform VPN & Proxy Client" width="100%" />
</a>

<br/>

[![Latest Release](https://img.shields.io/github/v/release/rwwiqo/aurora-proxy?style=flat-square&color=22F57A&label=release)](https://github.com/rwwiqo/aurora-proxy/releases/latest)
[![Platforms](https://img.shields.io/badge/platforms-Windows%20%7C%20Linux%20%7C%20Android-38BDF8?style=flat-square)](#installation)
[![Core](https://img.shields.io/badge/core-Rust%20%2B%20sing--box-FB923C?style=flat-square)](#architecture)
[![UI](https://img.shields.io/badge/UI-Kotlin%20%2B%20Compose-A78BFA?style=flat-square)](#visual-showcase)
[![Website](https://img.shields.io/badge/website-rwwiqo.github.io%2Faurora--proxy-0EA5E9?style=flat-square)](https://rwwiqo.github.io/aurora-proxy/)

<br/>

[**Visit Landing Page →**](https://rwwiqo.github.io/aurora-proxy/) &nbsp;·&nbsp; [**Latest Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest) &nbsp;·&nbsp; [**Report an Issue**](https://github.com/rwwiqo/aurora-proxy/issues)

</div>

---

## Overview

**Aurora Proxy** is a fast, lightweight, and deeply customizable cross-platform VPN & Proxy client for **Windows**, **Linux**, and **Android**. It pairs a native **Rust** JNI core and **sing-box** networking engine with a fluid **Kotlin + Compose** liquid-glass interface designed for minimal memory overhead and effortless daily use.

---

## Visual Showcase

<table>
  <tr>
    <td width="71%" align="center">
      <img src="docs/assets/desktop-mockup.svg" alt="Aurora Proxy Desktop UI (Windows & Linux)" width="100%" />
      <br/>
      <sub><b>Desktop (Windows &amp; Linux)</b> — Liquid glassmorphism, live speed stats, TUN/System Proxy toggle &amp; built-in SMTC/MPRIS media player</sub>
    </td>
    <td width="29%" align="center">
      <img src="docs/assets/mobile-mockup.svg" alt="Aurora Proxy Android UI" width="100%" />
      <br/>
      <sub><b>Android</b> — Native VpnService, per-app split tunneling &amp; curated aurora palettes</sub>
    </td>
  </tr>
</table>

---

## Feature Highlights

| Feature | Description |
| :--- | :--- |
| **TUN & System Proxy Modes** | Switch seamlessly between full-device **TUN** tunneling and zero-elevation **System Proxy** mode on both Windows and Linux, plus native `VpnService` on Android. |
| **Split Tunneling** | Route selected applications, domains, or subnets directly or through the tunnel so local services and latency-sensitive apps stay fast. |
| **Built-in Media Player** | Control local playback and system media directly inside Aurora Proxy via **SMTC** on Windows and **MPRIS** (`playerctl` / PipeWire) on Linux. |
| **Ad & Tracker Blocker** | Built-in DNS and rule-based filtering blocks ads, telemetry, and known tracking domains before requests leave your device. |
| **Built-in Auto-Updater** | Checks GitHub Releases automatically and performs clean in-app updates for Windows (`.msi`) and Linux (`.tar.gz`). |
| **Multi-Protocol `sing-box` Core** | Supports `VLESS` (Reality / XTLS-Vision), `VMess`, `Trojan`, `Shadowsocks`, `Hysteria2`, `Hysteria`, `TUIC`, `WireGuard`, `AnyTLS`, and `SOCKS5`. |
| **Customizable Aurora UI** | Animated aurora & particle backgrounds, liquid glass cards, curated color palettes, and **English / Russian** localization. |

---

## Architecture

<div align="center">
  <img src="docs/assets/architecture.svg" alt="Aurora Proxy Architecture Diagram" width="100%" />
</div>

---

## Installation

For automatic OS detection and direct downloads, visit the [**Aurora Proxy Landing Page**](https://rwwiqo.github.io/aurora-proxy/) or browse [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest).

### Windows (`.msi`)

- **Requirements:** Windows 10 / 11 (64-bit)
- Download the latest `.msi` installer from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest).
- Run the installer (per-user install, no admin required for installation or System Proxy mode; TUN mode requests elevation when enabled).
- Future updates are delivered automatically via the built-in auto-updater.

### Linux (Universal `.tar.gz` & Arch Linux `PKGBUILD`)

- **Requirements:** 64-bit Linux (`x86_64`), `glibc`, `fontconfig`, `freetype2`
- **Optional packages:** `playerctl` (MPRIS media controls), `wireplumber` (PipeWire volume control), `zenity` (native file picker)

#### Option 1: Universal `.tar.gz` (Any Distro)

Download the latest `aurora-proxy-*-linux-x86_64.tar.gz` from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest), then extract and launch:

```bash
tar -xzf aurora-proxy-*-linux-x86_64.tar.gz
cd aurora-proxy-*
./bin/"Aurora Proxy"
```

#### Option 2: Arch Linux (`PKGBUILD`)

A ready-to-use `PKGBUILD` is included in [`packaging/arch/PKGBUILD`](packaging/arch/PKGBUILD):

```bash
git clone https://github.com/rwwiqo/aurora-proxy.git
cd aurora-proxy/packaging/arch
makepkg -si
```

Launch with `aurora-proxy` or from your desktop application menu.

### Android (`.apk`)

- **Requirements:** Android 8.0+ (API 26+), `arm64-v8a` or `x86_64`
- Download the latest `.apk` from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest).
- Open the `.apk` on your device (allow installation from your browser or file manager if prompted) and grant VPN permission on first connect.

---

## Community & Contact

- **Website:** [https://rwwiqo.github.io/aurora-proxy/](https://rwwiqo.github.io/aurora-proxy/)
- **Releases:** [https://github.com/rwwiqo/aurora-proxy/releases](https://github.com/rwwiqo/aurora-proxy/releases)
- **Issues & Feature Requests:** [GitHub Issues](https://github.com/rwwiqo/aurora-proxy/issues)
- **Email:** `rwwiqo@gmail.com`
