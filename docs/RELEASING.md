# Releasing Aurora Proxy

This guide explains how to configure repository secrets and cut a cross-platform release of **Aurora Proxy** (Windows `.msi`, Linux `.tar.gz`, and Android `.apk`) using GitHub Actions.

---

## 1. Release Workflow Overview

The automated release pipeline lives in [`.github/workflows/release.yml`](../.github/workflows/release.yml) and triggers on:

- **Git tag push** matching `v*` (e.g., `v1.1.0`, `v1.2.0-rc.1`) — publishes a GitHub Release automatically (tags containing `-` are marked as prereleases).
- **Manual dispatch** (`Actions -> Release Aurora Proxy -> Run workflow`) — allows specifying a tag and creating a draft release for testing.

Four jobs run in each release:

| Job | Runner | Outputs |
| :--- | :--- | :--- |
| `build-windows` | `windows-latest` | Builds `aurora_jni.dll`, bundles pinned `sing-box` (`1.14.11`), runs `gradlew.bat packageMsi` -> `Aurora-Proxy-<ver>-windows-x64.msi` |
| `build-linux` | `ubuntu-latest` | Builds `libaurora_jni.so`, bundles pinned `sing-box` (`1.14.11`), runs `./gradlew createDistributable` -> `aurora-proxy-<ver>-linux-x86_64.tar.gz` |
| `build-android` | `ubuntu-latest` | Cross-compiles `libaurora_jni.so` (`arm64-v8a`, `x86_64`), prepares `libbox.aar`, decodes signing keystore (if configured), runs `./gradlew assembleRelease` -> `aurora-proxy-<ver>-android.apk` |
| `release` | `ubuntu-latest` | Waits for all 3 build jobs, generates `SHA256SUMS.txt`, and creates/updates the GitHub Release with auto-generated release notes |

---

## 2. Configure GitHub Secrets & Variables

Navigate to **Settings -> Secrets and variables -> Actions** in `rwwiqo/aurora-proxy`.

### Android Release Signing Secrets (Optional, recommended for production)

| Secret Name | Description |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded contents of your release keystore (`aurora-release.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | Password for the keystore file (`storePassword`) |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore (`keyAlias`) |
| `ANDROID_KEY_PASSWORD` | Password for the key alias (`keyPassword`) |

#### How to encode your keystore as Base64

- **Linux / macOS:**
  ```bash
  base64 -w 0 aurora-release.jks
  ```
  *(On macOS, omit `-w 0`: `base64 -i aurora-release.jks | tr -d '\n'`)*

- **Windows (PowerShell):**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("aurora-release.jks")) | Set-Clipboard
  ```

> **Behavior when secrets are omitted:**
> - If **none** of the 4 secrets are set, `build-android` emits a warning and builds an **unsigned** release APK (`aurora-proxy-<ver>-android-unsigned.apk`).
> - If only **some** of the 4 secrets are set, the job fails early with a clear error listing the missing secret names.
> - Decoded keystore files and `keystore.properties` are always deleted from the runner at the end of the job (`if: always()`).

### Optional Repository Variable (`LIBBOX_AAR_URL`)

| Variable Name | Description |
| :--- | :--- |
| `LIBBOX_AAR_URL` | Optional direct HTTPS URL to a prebuilt `libbox.aar` matching `SING_BOX_VERSION`. |

If `LIBBOX_AAR_URL` is **not** set, `build-android` automatically builds `libbox.aar` from `SagerNet/sing-box` at the pinned `SING_BOX_VERSION` tag and caches it via `actions/cache` for subsequent runs.

---

## 3. Pre-Release Version Checklist

Before tagging a new release (for example, `v1.1.0`), bump version numbers where applicable:

1. **`windows-app/build.gradle.kts`**
   - `version = "1.1.0"`
   - `packageVersion = "1.1.0"` (and `debPackageVersion` / `rpmPackageVersion`)
2. **`windows-app/src/main/kotlin/com/aurora/proxy/update/AppUpdater.kt`**
   - `currentVersionName = "1.1.0"` and increment `currentVersionCode`
3. **`android-app/app/build.gradle.kts`**
   - Increment `versionCode` and update `versionName = "1.1.0"`
4. **`packaging/arch/PKGBUILD`**
   - Update `pkgver=1.1.0` and reset `pkgrel=1`

Commit and push the version bump to `main` first.

---

## 4. Cutting a Release

```bash
git checkout main
git pull origin main

git tag v1.1.0
git push --tags
```

Once the tag is pushed:
1. Open the **Actions** tab on GitHub to monitor `build-windows`, `build-linux`, `build-android`, and `release`.
2. When all jobs succeed, the GitHub Release for `v1.1.0` will be published automatically with:
   - `Aurora-Proxy-1.1.0-windows-x64.msi`
   - `aurora-proxy-1.1.0-linux-x86_64.tar.gz`
   - `aurora-proxy-1.1.0-android.apk` (or `-unsigned.apk` if signing secrets are not configured)
   - `SHA256SUMS.txt`
   - Auto-generated changelog notes from merged PRs and commits.

### Re-running or testing without publishing

Use **Actions -> Release Aurora Proxy -> Run workflow**, leave `draft` checked, and optionally enter a `tag` (e.g., `v1.1.0-rc.1`) to verify all three platform builds before publishing.

---

## 5. Updating the Pinned `sing-box` Version

To upgrade `sing-box` for future releases, update `SING_BOX_VERSION` in the top-level `env` block of [`.github/workflows/release.yml`](../.github/workflows/release.yml). Both Windows/Linux binary downloads and the `libbox.aar` cache key/build tag automatically follow `SING_BOX_VERSION`.
