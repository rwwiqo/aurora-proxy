(() => {
  "use strict";

  const REPO = "rwwiqo/aurora-proxy";
  const API_URL = `https://api.github.com/repos/${REPO}/releases/latest`;
  const FALLBACK_RELEASES_URL = `https://github.com/${REPO}/releases/latest`;

  const PLATFORM_INFO = {
    windows: {
      label: "Windows",
      ext: ".msi",
      cta: "Download for Windows",
      buttonText: "Download .MSI",
    },
    linux: {
      label: "Linux",
      ext: ".tar.gz",
      cta: "Download for Linux",
      buttonText: "Download .TAR.GZ",
    },
    android: {
      label: "Android",
      ext: ".apk",
      cta: "Download for Android",
      buttonText: "Download .APK",
    },
  };

  function detectOS() {
    const ua = (navigator.userAgent || "").toLowerCase();
    const platform = (
      (navigator.userAgentData && navigator.userAgentData.platform) ||
      navigator.platform ||
      ""
    ).toLowerCase();

    if (ua.includes("android")) {
      return "android";
    }
    if (platform.includes("win") || ua.includes("windows")) {
      return "windows";
    }
    if (platform.includes("linux") || ua.includes("linux")) {
      return "linux";
    }
    return "unknown";
  }

  function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes <= 0) return "";
    const mb = bytes / (1024 * 1024);
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.round(bytes / 1024)} KB`;
  }

  function formatDate(isoString) {
    if (!isoString) return "";
    const d = new Date(isoString);
    if (Number.isNaN(d.getTime())) return "";
    return d.toLocaleDateString(undefined, {
      year: "numeric",
      month: "short",
      day: "numeric",
    });
  }

  function findPlatformAsset(assets, osKey) {
    if (!Array.isArray(assets)) return null;
    const lowerAssets = assets.map((a) => ({
      raw: a,
      name: (a.name || "").toLowerCase(),
    }));

    if (osKey === "windows") {
      return (
        lowerAssets.find((a) => a.name.endsWith(".msi"))?.raw ||
        lowerAssets.find((a) => a.name.endsWith(".exe"))?.raw ||
        null
      );
    }

    if (osKey === "linux") {
      return (
        lowerAssets.find(
          (a) => a.name.endsWith(".tar.gz") && (a.name.includes("linux") || a.name.includes("x86_64"))
        )?.raw ||
        lowerAssets.find((a) => a.name.endsWith(".tar.gz"))?.raw ||
        lowerAssets.find((a) => a.name.endsWith(".deb") || a.name.endsWith(".appimage"))?.raw ||
        null
      );
    }

    if (osKey === "android") {
      return lowerAssets.find((a) => a.name.endsWith(".apk"))?.raw || null;
    }

    return null;
  }

  function highlightDetectedOS(detectedOS) {
    if (!PLATFORM_INFO[detectedOS]) return;

    const cards = document.querySelectorAll("[data-os-card]");
    cards.forEach((card) => {
      const isMatch = card.getAttribute("data-os-card") === detectedOS;
      card.classList.toggle("is-recommended", isMatch);
      const pill = card.querySelector(".recommended-pill");
      if (pill) {
        pill.hidden = !isMatch;
      }
    });

    // Also select the matching showcase tab by default
    activatePlatformTab(detectedOS);
  }

  function updatePrimaryButton({ osKey, asset, tagName, releaseUrl }) {
    const btn = document.getElementById("primary-download-btn");
    const labelEl = document.getElementById("primary-download-label");
    const metaEl = document.getElementById("primary-download-meta");
    if (!btn || !labelEl || !metaEl) return;

    const info = PLATFORM_INFO[osKey];
    if (info) {
      labelEl.textContent = info.cta;
      btn.href = asset ? asset.browser_download_url : releaseUrl || FALLBACK_RELEASES_URL;
      const sizeStr = asset ? formatBytes(asset.size) : "";
      const parts = [info.ext];
      if (tagName) parts.push(tagName);
      if (sizeStr) parts.push(sizeStr);
      metaEl.textContent = parts.join(" · ");
    } else {
      labelEl.textContent = "Download Latest Release";
      btn.href = releaseUrl || FALLBACK_RELEASES_URL;
      metaEl.textContent = tagName
        ? `${tagName} · Windows, Linux & Android`
        : "Windows (.msi) · Linux (.tar.gz) · Android (.apk)";
    }
  }

  function updatePlatformCards(assets, tagName, releaseUrl) {
    (["windows", "linux", "android"]).forEach((osKey) => {
      const linkEl = document.getElementById(`dl-${osKey}`);
      const metaEl = document.getElementById(`meta-${osKey}`);
      const asset = findPlatformAsset(assets, osKey);
      const info = PLATFORM_INFO[osKey];

      if (linkEl) {
        linkEl.href = asset ? asset.browser_download_url : releaseUrl || FALLBACK_RELEASES_URL;
        linkEl.textContent = info.buttonText;
      }

      if (metaEl) {
        if (asset) {
          const sizeStr = formatBytes(asset.size);
          metaEl.textContent = [asset.name, sizeStr].filter(Boolean).join(" · ");
        } else {
          metaEl.textContent = `Format: ${info.ext} · ${tagName || "GitHub Releases"}`;
        }
      }
    });
  }

  async function loadLatestRelease(detectedOS) {
    const versionEl = document.getElementById("release-version-text");
    const dateEl = document.getElementById("release-date-text");
    const fallbackNote = document.getElementById("api-fallback-note");
    const allReleasesLink = document.getElementById("all-releases-link");

    // Immediately set sensible pre-fetch button label for detected OS
    updatePrimaryButton({
      osKey: detectedOS,
      asset: null,
      tagName: "",
      releaseUrl: FALLBACK_RELEASES_URL,
    });

    try {
      const response = await fetch(API_URL, {
        headers: { Accept: "application/vnd.github+json" },
      });

      if (!response.ok) {
        throw new Error(`GitHub API responded with ${response.status}`);
      }

      const release = await response.json();
      const tagName = release.tag_name || release.name || "Latest";
      const publishedDate = formatDate(release.published_at);
      const releaseUrl = release.html_url || FALLBACK_RELEASES_URL;
      const assets = Array.isArray(release.assets) ? release.assets : [];

      if (versionEl) versionEl.textContent = `Latest ${tagName}`;
      if (dateEl) dateEl.textContent = publishedDate || "GitHub Releases";
      if (allReleasesLink) allReleasesLink.href = releaseUrl;
      if (fallbackNote) fallbackNote.hidden = true;

      updatePlatformCards(assets, tagName, releaseUrl);

      const matchedAsset = PLATFORM_INFO[detectedOS]
        ? findPlatformAsset(assets, detectedOS)
        : null;

      updatePrimaryButton({
        osKey: detectedOS,
        asset: matchedAsset,
        tagName,
        releaseUrl,
      });
    } catch (_err) {
      if (versionEl) versionEl.textContent = "Latest Release";
      if (dateEl) dateEl.textContent = "GitHub Releases";
      if (fallbackNote) fallbackNote.hidden = false;

      updatePlatformCards([], "", FALLBACK_RELEASES_URL);
      updatePrimaryButton({
        osKey: detectedOS,
        asset: null,
        tagName: "",
        releaseUrl: FALLBACK_RELEASES_URL,
      });
    }
  }

  function activatePlatformTab(platform) {
    const tabs = document.querySelectorAll("[data-platform-tab]");
    const panels = document.querySelectorAll(".showcase-panel");

    tabs.forEach((tab) => {
      const active = tab.getAttribute("data-platform-tab") === platform;
      tab.classList.toggle("is-active", active);
      tab.setAttribute("aria-selected", String(active));
    });

    panels.forEach((panel) => {
      const active = panel.id === `panel-${platform}`;
      panel.classList.toggle("is-active", active);
      panel.hidden = !active;
    });
  }

  function initTabs() {
    const tabs = document.querySelectorAll("[data-platform-tab]");
    tabs.forEach((tab) => {
      tab.addEventListener("click", () => {
        const target = tab.getAttribute("data-platform-tab");
        if (target) activatePlatformTab(target);
      });
    });
  }

  function initPaletteSwitcher() {
    const buttons = document.querySelectorAll("[data-set-theme]");
    const stored = (() => {
      try {
        return localStorage.getItem("aurora-theme");
      } catch (_e) {
        return null;
      }
    })();

    const applyTheme = (theme) => {
      document.documentElement.setAttribute("data-theme", theme);
      buttons.forEach((btn) => {
        btn.classList.toggle("is-active", btn.getAttribute("data-set-theme") === theme);
      });
      try {
        localStorage.setItem("aurora-theme", theme);
      } catch (_e) {
        // Ignore storage errors in private browsing
      }
    };

    if (stored && ["aurora", "cobalt", "nebula"].includes(stored)) {
      applyTheme(stored);
    }

    buttons.forEach((btn) => {
      btn.addEventListener("click", () => {
        const theme = btn.getAttribute("data-set-theme");
        if (theme) applyTheme(theme);
      });
    });
  }

  function initCopyButtons() {
    const buttons = document.querySelectorAll("[data-copy-target]");
    buttons.forEach((btn) => {
      btn.addEventListener("click", async () => {
        const targetId = btn.getAttribute("data-copy-target");
        const codeEl = targetId ? document.getElementById(targetId) : null;
        if (!codeEl) return;

        const text = codeEl.textContent || "";
        try {
          await navigator.clipboard.writeText(text);
          const prev = btn.textContent;
          btn.textContent = "Copied!";
          window.setTimeout(() => {
            btn.textContent = prev || "Copy";
          }, 1600);
        } catch (_e) {
          btn.textContent = "Select & Copy";
        }
      });
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    initTabs();
    initPaletteSwitcher();
    initCopyButtons();

    const detectedOS = detectOS();
    highlightDetectedOS(detectedOS);
    loadLatestRelease(detectedOS);
  });
})();
