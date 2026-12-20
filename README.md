<div align="center">

<!-- Animated Liquid-Glass Header Wave -->
<img src="https://capsule-render.vercel.app/api?type=waving&color=0:0B0E13,45:2D7CFD,100:36D4FF&height=140&section=header&animation=fadeIn" width="100%" />

<!-- Animated Vector App Logo (Extracted Directly From App Code) -->
<a href="../../releases">
  <img src="assets/logo.svg" width="136" alt="Cronos Manager Logo" />
</a>

<h1>Cronos Manager</h1>

<!-- Animated Hero Typing Tagline -->
<a href="../../releases">
  <img src="https://readme-typing-svg.demolab.com?font=Inter&weight=700&size=20&duration=2600&pause=900&color=36D4FF&center=true&vCenter=true&width=720&lines=One+App.+All+Your+Files.+No+Compromises.;Shrink-in-Place+Extraction+%26+Compression+for+Low+Storage;ZIP+%C2%B7+7Z+%C2%B7+RAR+%C2%B7+PS4+PKG+%C2%B7+macOS+DMG+%C2%B7+ISO;Powered+by+the+HatchZip+Rust+Engine" alt="Cronos Manager Tagline" />
</a>

<br/>

<!-- Clean Badges (No Version Clutter) -->
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](../../releases)
[![Engine](https://img.shields.io/badge/Engine-HatchZip%20(Rust)-F74C00?style=for-the-badge&logo=rust&logoColor=white)](https://github.com/xevrion/hatchzip)
[![UI](https://img.shields.io/badge/UI-Liquid--Glass-2D7CFD?style=for-the-badge&logo=materialdesign&logoColor=white)](#-liquid-glass-ui--in-app-updater)
[![License](https://img.shields.io/badge/License-MIT%20%2F%20Apache--2.0-A78BFA?style=for-the-badge)](#-license)

<br/>

<!-- Primary Action Bar -->
[![Download](https://img.shields.io/badge/%E2%AC%87%20Download%20Latest%20APK-2D7CFD?style=for-the-badge&logo=github&logoColor=white)](../../releases)
[![Discord](https://img.shields.io/badge/Bug%20Reports%20%26%20Feature%20Requests-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/pNcCY4sMqj)
[![YouTube](https://img.shields.io/badge/AizenEMU-FF0000?style=for-the-badge&logo=youtube&logoColor=white)](https://youtube.com/@aizenemu)

<br/>

<sub>Crafted & maintained by [**AizenEMU**](https://youtube.com/@aizenemu) · Join [**Discord**](https://discord.gg/pNcCY4sMqj) for bug reports, feature requests & community updates</sub>

</div>

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:36D4FF,100:0B0E13&height=2" width="100%" />

## ⚡ Low-Storage Shrink-in-Place Magic

Normal Android extractors force you to keep **double the free space** — unpacking a 61 GB PC game archive requires 122 GB+ of total storage.

**Cronos Manager** flips the script. Powered by the **HatchZip** Rust engine, it extracts from the end of the archive and **trims processed chunks off in real time** as files hit disk — backed by a **1 GB Safety Shield**, crash-safe journaling, and pause/resume.

<div align="center">
  <img src="assets/anim-shrink-in-place.svg" width="100%" alt="Animated Shrink-in-Place Extraction Demo" />
</div>

<details>
<summary><b>📊 See Real-World Storage Savings &amp; How It Works</b></summary>

<br/>

1. **Pre-Flight Space Plan** — Scans the archive and free storage *before* writing a single byte, enforcing a 1 GB safety buffer.
2. **Reverse Extraction** — Unpacks sections from the end forward so the archive can be safely truncated.
3. **Progressive Space Recovery** — Every finished section is trimmed off the original archive immediately.
4. **Pause, Resume & Restore** — Stop anytime, resume later (including solid 7Z mid-block), or restore a half-extracted archive.

| Archive Size | Approx. Free Space Needed (In-Place) |
| :--- | :--- |
| **33 GB** | ~6 GB |
| **61 GB** | ~21 GB |
| **109 GB** | ~73 GB |

<sub>Exact requirements depend on archive layout, compression ratio, and largest single file. Cronos always displays the exact plan before starting.</sub>

</details>

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:2D7CFD,100:0B0E13&height=2" width="100%" />

## 📦 Multi-Engine Format Support

From everyday ZIPs to massive PC games, PS4 packages, macOS disk images, and zero-copy ISOs — handled natively without jumping between five different apps.

<div align="center">
  <img src="assets/anim-formats.svg" width="100%" alt="Animated Supported Archive and Disk Image Formats" />
</div>

<br/>

| Format | Extract | Shrink-in-Place | Create / Pack | Specialty |
| :--- | :---: | :---: | :---: | :--- |
| **ZIP** | ✅ | ✅ *(Extract & Pack)* | ✅ | Store → **Extreme Zstd-19**, AES-256, Split volumes, **ZIP Salvage** |
| **7Z** | ✅ | ✅ | ✅ | Store → **Extreme LZMA2 Ultra (Level 9)**, solid mid-block resume |
| **RAR / RAR5** | ✅ | ✅ | — | Powered by the native UnRAR source engine |
| **TAR / GZ / XZ / ZST / BZ2** | ✅ | ✅ | TAR & TAR.GZ | Streaming pack/unpack + multi-volume support |
| **PS4 `.pkg`** | ✅ | ✅ | — | Native Rust streaming extraction |
| **macOS `.dmg`** | ✅ | ✅ | — | **HFS+ & APFS**, multi-core chunk decoding with safe RAM cap |
| **macOS `.pkg` (XAR)** | ✅ | ✅ | — | Size-verified extraction before truncation |
| **`.iso` (ISO9660 / Joliet)** | ✅ | ✅ | — | Kernel zero-copy `FileChannel.transferTo`, >4 GB multi-extent support |

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:36D4FF,100:0B0E13&height=2" width="100%" />

## 🗂️ Dual-Pane File Manager & Smart Navigation

Fast, fluid, and built for massive folders — with zero clutter.

<div align="center">
  <img src="assets/anim-file-manager.svg" width="100%" alt="Animated Dual-Pane File Manager and Return-to-Folder Pulse" />
</div>

* **Dual-Pane Split View:** Browse two folders side by side and transfer files directly between them.
* **Full Storage Access:** Internal storage, SD cards & USB OTG (SAF), plus **Shizuku & Root** for protected `Android/data` and `Android/obb` folders.
* **Return-to-Folder White Pulse:** Automatically pulses and scrolls back to the exact folder you just exited so you never lose your spot.
* **Top File Path Bar:** Toggleable right inside the 3-dot *Browser actions* menu to move breadcrumbs directly under your storage tabs.
* **Low-Space Folder Move & Swipe Actions:** Moves huge folders file-by-file to save space; swipe left on any item to queue, rename, share, or delete.

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:2D7CFD,100:0B0E13&height=2" width="100%" />

## 🧰 Live Compression Engine & Archive Superpowers

<div align="center">
  <img src="assets/anim-compression.svg" width="100%" alt="Animated Live Compression and Tasks Sync" />
</div>

* **Real Byte-Sampled Size Estimation:** Samples actual file data to give you a realistic size preview and space check before packing.
* **Shrink-in-Place ZIP Packing:** Toggle *Keep source files* off to progressively free source files as they are safely committed into your ZIP.
* **Live Tasks Tab & Cooperative Stop:** Track `MB/s` speed, percentage, and current file right in the **Tasks** tab and stop cleanly anytime.
* **ZIP Rescue (Salvage):** Recover readable files from half-downloaded or broken ZIP archives without modifying the original.
* **Floating Quick-Unzip Popup:** Tap any archive in your browser or download manager to inspect and extract right on top without switching apps.

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:36D4FF,100:0B0E13&height=2" width="100%" />

## 🔥 Built-In Power Tools

One lightweight app that replaces half your utilities folder.

<div align="center">
  <img src="assets/anim-power-tools.svg" width="100%" alt="Animated Power Tools Hub" />
</div>

* **Wi-Fi LAN Transfer (FTP):** Share files over local Wi-Fi at full speed with instant QR-code pairing — no cables, no mobile data.
* **Interactive Storage Map & Cache Cleaner:** Spot massive folders and duplicate files visually with a treemap, plus clear junk cache safely.
* **APK Inspector & XAPK/APKS Installer:** Inspect, back up installed apps, and install split APK bundles cleanly.
* **Side-by-Side File Diff & Built-In Viewers:** Compare text files, configs, scripts, or APKs, and open videos, audio, PDFs, or code right inside the app.

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:2D7CFD,100:0B0E13&height=2" width="100%" />

## 🎨 Liquid-Glass UI & In-App Updater

<div align="center">
  <img src="assets/anim-updater-ui.svg" width="100%" alt="Animated Liquid-Glass Themes and In-App GitHub Updater" />
</div>

* **Themes That Fit Your Style:** Cronos Blue Glass · Material You · Pure Material You · AMOLED Pitch Black · Light Mode · Full HSV Custom Color Wheel.
* **Smart Keep-Screen-Awake:** Prevents Android from sleeping or throttling I/O during long extractions, compressions, and transfers.
* **In-App GitHub Updater:** Automatically checks public GitHub Releases with a strict forward-only version guard, picks the right ABI APK, downloads inside the app, **auto-deletes the APK after install**, and includes a manual **Check for updates** button in Settings + a direct GitHub fallback.

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:36D4FF,100:0B0E13&height=2" width="100%" />

## 📥 Installation & Requirements

1. Open the **[Releases](../../releases)** page.
2. Download the APK for your device:
   * **`arm64-v8a`** — Modern 64-bit Android devices *(recommended)*.
   * **`armeabi-v7a`** — Older 32-bit Android devices.
3. Open the `.apk` and allow installation from unknown sources if prompted.
4. *(Optional)* Verify integrity using the matching `.sha256` checksum file.

| Requirement | Details |
| :--- | :--- |
| **Minimum OS** | Android 8.0 Oreo (API 26)+ |
| **Recommended ABI** | `arm64-v8a` |
| **Protected Directories** | Shizuku or Root *(Android 11+ `Android/data` & `Android/obb`)* |
| **Native Engine** | HatchZip (Rust + JNI) |

> [!WARNING]
> **Shrink-in-place mode** modifies and removes the original archive or source files as data is safely committed. Leave **Keep archive / Keep source files** enabled if you want originals untouched.

> [!TIP]
> Found a bug or want a new feature? Hop into our [**Discord Server**](https://discord.gg/pNcCY4sMqj) — that's the fastest place to report issues and suggest ideas!

<br/>
<img src="https://capsule-render.vercel.app/api?type=rect&color=0:0B0E13,50:2D7CFD,100:0B0E13&height=2" width="100%" />

## 🛠️ Building from Source

Hybrid **Kotlin (Jetpack Compose)** + **Rust (`cargo-ndk`)** project with automated GitHub Actions builds (JDK 17, R8 minification, ABI splits).

```text
CronosManager/
├── assets/                   # Animated vector logo & README feature visuals
├── app/                      # Kotlin + Jetpack Compose Android app
│   └── src/main/java/
├── rust/
│   ├── cronoszip-jni/        # JNI bridge & compression engine
│   ├── hatchzip-core/        # HatchZip core engine
│   └── build-android.sh      # Android NDK cross-compile script
└── .github/workflows/        # Automated Build & Release CI
```

---

## 🙏 Credits & Open-Source Attributions

Cronos Manager builds upon outstanding open-source work. All upstream copyrights and licenses remain with their respective authors:

| Project | Role | Author |
| :--- | :--- | :--- |
| [**cronoszip**](https://github.com/jacojayy/cronoszip) | Original Android app foundation | `jacojayy` |
| [**HatchZip**](https://github.com/xevrion/hatchzip) | Rust low-storage archive engine (`hatchzip-core`) | `xevrion` |
| [**Hatch**](https://github.com/Xnick417x/Hatch) | Half-extraction & 7Z compression reference | `Xnick417x` |
| [**pkg-extractor-android**](https://github.com/not-so-vishal/pkg-extractor-android) | PS4 PKG extraction reference | `not-so-vishal` |
| [**Machlator**](https://github.com/K1rAQu/Machlator) | macOS DMG, APFS, HFS+ & XAR extraction reference | `K1rAQu` |

**Core Libraries:** Jetpack Compose · AndroidX Media3 · ZXing · `apksig` · `zip` · `sevenz-rust2` · `flate2` · `zstd` · `lzma-rust2` · `tar` · UnRAR (`unrar-ng-sys` by Alexander Roshal / RARLAB).

<sub>All third-party trademarks, copyrights, and licenses belong to their respective owners. If you are an upstream author and spot an attribution or licensing issue, please reach out on [**Discord**](https://discord.gg/pNcCY4sMqj) or open a GitHub Issue and it will be addressed promptly.</sub>

---

## 📜 License

* **[LICENSE-MIT](LICENSE-MIT)** & **[LICENSE-APACHE](LICENSE-APACHE)** — Project code and dual-licensed Rust components.
* **[LICENSE-UNRAR](LICENSE-UNRAR)** — Bundled UnRAR source code for RAR decompression only (may not be used to recreate a RAR compression algorithm).

<div align="center">

<br/>

[![Download](https://img.shields.io/badge/%E2%AC%87%20GitHub%20Releases-2D7CFD?style=for-the-badge&logo=github&logoColor=white)](../../releases)
[![Discord](https://img.shields.io/badge/Join%20Discord-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/pNcCY4sMqj)
[![Star](https://img.shields.io/badge/%E2%AD%90%20Star%20Repo-F59E0B?style=for-the-badge)](../../stargazers)

<!-- Animated Liquid-Glass Footer Wave -->
<img src="https://capsule-render.vercel.app/api?type=waving&color=0:36D4FF,55:2D7CFD,100:0B0E13&height=115&section=footer" width="100%" />

</div>
