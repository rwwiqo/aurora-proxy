<div align="center">

<img src="docs/assets/hero-banner.svg" alt="Aurora Proxy" width="100%" />

<br/><br/>

<p align="center">
  <a href="https://github.com/rwwiqo/aurora-proxy/releases/latest"><img src="https://img.shields.io/github/v/release/rwwiqo/aurora-proxy?style=flat-square&color=22F57A&label=release" alt="release" /></a>
  <a href="#installation"><img src="https://img.shields.io/badge/platforms-Windows%20%7C%20Linux%20%7C%20Android-38BDF8?style=flat-square" alt="platforms" /></a>
  <img src="https://img.shields.io/badge/core-Rust%20%2B%20sing--box-FB923C?style=flat-square" alt="core" />
  <img src="https://img.shields.io/badge/UI-Kotlin%20%2B%20Compose-A78BFA?style=flat-square" alt="UI" />
</p>

</div>

---

## Installation

Download the latest builds from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest).

### Windows (`.msi`)

- **Requirements:** Windows 10 / 11 (64-bit)
- Download the latest `.msi` installer from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest).
- Run the installer (per-user install, no administrator privileges required).
- Future updates are delivered automatically via the built-in auto-updater.

### Linux (Universal `.tar.gz` & Arch Linux `PKGBUILD`)

- **Requirements:** 64-bit Linux (`x86_64`), `glibc`, `fontconfig`, `freetype2`
- **Optional packages:** `playerctl` (MPRIS media controls), `wireplumber` (PipeWire volume control), `zenity` (native file picker)

#### Option 1: Universal `.tar.gz` (Any Distro)

Download the latest `aurora-proxy-*-linux-x86_64.tar.gz` from [**GitHub Releases**](https://github.com/rwwiqo/aurora-proxy/releases/latest), then extract and launch:

```bash
tar -xzf aurora-proxy-*-linux-x86_64.tar.gz
cd aurora-proxy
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

- **Releases:** [https://github.com/rwwiqo/aurora-proxy/releases](https://github.com/rwwiqo/aurora-proxy/releases)
- **Issues & Feature Requests:** [GitHub Issues](https://github.com/rwwiqo/aurora-proxy/issues)
- **Email:** `rwwiqo@gmail.com`
