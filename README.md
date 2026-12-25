<div align="center">

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:0B0E13,45:2D7CFD,100:36D4FF&height=130&section=header&animation=fadeIn" width="100%" />

<a href="../../releases">
  <img src="assets/logo.svg" width="120" alt="Cronos Manager Logo" />
</a>

<h1>Cronos Manager</h1>

<a href="../../releases">
  <img src="https://readme-typing-svg.demolab.com?font=Inter&weight=700&size=19&duration=2600&pause=900&color=36D4FF&center=true&vCenter=true&width=720&lines=One+App.+All+Your+Files.+No+Compromises.;Shrink-in-Place+Extraction+%26+Packing+for+Low+Storage;ZIP+%C2%B7+7Z+%C2%B7+RAR5+%C2%B7+PS4+PKG+%C2%B7+macOS+DMG+%C2%B7+ISO;Powered+by+HatchZip+%26+rars+Rust+Engines" alt="Cronos Manager Tagline" />
</a>

<br/>

[![Download](https://img.shields.io/badge/%E2%AC%87%20Download%20Latest%20APK-2D7CFD?style=for-the-badge&logo=github&logoColor=white)](../../releases)
[![Discord](https://img.shields.io/badge/Discord%20Community-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/pNcCY4sMqj)
[![YouTube](https://img.shields.io/badge/AizenEMU-FF0000?style=for-the-badge&logo=youtube&logoColor=white)](https://youtube.com/@aizenemu)

<sub>By [**AizenEMU**](https://youtube.com/@aizenemu) · Android 8.0+ · Rust + Jetpack Compose</sub>

</div>

---

## ⚡ Shrink-in-Place Engine

Unpack and pack massive archives without needing double the free space—backed by a **1 GB safety shield**, pre-flight space planning, crash-safe journaling, and pause/resume.

<div align="center">
  <img src="assets/anim-shrink-in-place.svg" width="100%" alt="Shrink-in-Place Extraction Demo" />
</div>

<details>
<summary><b>📊 How It Works &amp; Real-World Space Savings</b></summary>

1. **Pre-Flight Plan** — Checks exact peak space needed (including 2× split staging and cross-volume moves) before writing a byte.
2. **Progressive Reclaim** — Trims finished archive chunks on extract; deletes verified source batches on ZIP/RAR5 pack.
3. **Crash-Safe Recovery** — Pause/resume mid-block (including solid 7Z & RAR5 packing), restore half-extracted archives, or repair interrupted RARs / salvage broken ZIPs.

| Archive Size | Approx. Free Space Needed |
| :--- | :--- |
| **33 GB** | ~6 GB |
| **61 GB** | ~21 GB |
| **109 GB** | ~73 GB |

<sub>Actual space depends on compression ratio and largest single file.</sub>

</details>

---

## 📦 Format Support

<div align="center">
  <img src="assets/anim-formats.svg" width="100%" alt="Supported Formats" />
</div>

| Format | Extract | Shrink-in-Place | Create | Highlights |
| :--- | :---: | :---: | :---: | :--- |
| **ZIP** | ✅ | ✅ *(Extract & Pack)* | ✅ | Store → Zstd-19, AES-256 / AES-128 / ZipCrypto, split volumes, ZIP Salvage |
| **7Z** | ✅ | ✅ | ✅ | Multi-threaded LZMA2 (Store → Ultra), AES-256 + header encryption, mid-block resume |
| **RAR / RAR5** | ✅ | ✅ *(Extract & Pack)* | ✅ *(RAR5)* | Store → Solid Ultra (L5), AES-256, resumable packing & repair, `.part01.rar` (`UnRAR` + `rars`) |
| **TAR / GZ / XZ / ZST / BZ2** | ✅ | ✅ | ✅ *(All + Raw)* | `TAR`, `TAR.GZ/BZ2/XZ/ZST` + raw `.gz`/`.bz2`/`.xz`/`.zst` streams, multi-threaded XZ/ZST |
| **PS4 `.pkg`** | ✅ | ✅ | — | Native Rust streaming extraction |
| **macOS `.dmg` & `.pkg`** | ✅ | ✅ | — | HFS+, APFS & XAR with safe RAM cap |
| **`.iso`** | ✅ | ✅ | — | Zero-copy kernel transfer, >4 GB multi-extent |

---

## ✨ Key Features

<div align="center">
  <img src="assets/anim-file-manager.svg" width="100%" alt="Dual-Pane File Manager" />
</div>

| Area | Highlights |
| :--- | :--- |
| **🗂️ File Manager** | Dual-pane split view · Tap-icon instant select · 1-tap bookmark chips · Create folders mid-copy/move · Instant same-volume moves & zero-copy background transfers · Internal, SAF (SD/USB/App) & Shizuku/Root (`Android/data`, `obb`) · Live PDF & EPUB thumbnails |
| **🧰 Compression** | Native ZIP, 7Z, RAR5, TAR & `.tar.{gz,bz2,xz,zst}` + raw streams · Background WakeLock packing with 1-tap Cancel · Byte-sampled size preview & split-volume Space Plan · Live Tasks tab with `MB/s` & ETA |
| **📡 Cronos Share** | Local device-to-device sharing for **Images**, **Videos**, **Apps** (auto-bundles split APKs), **Files & Folders** & **Text** · Automatic nearby device discovery + QR pairing · Live dual-device progress & remote **Get files** |
| **🔥 Power Tools** | Visual storage treemap, duplicate finder & cache cleaner · APK Inspector, per-device signer & XAPK/APKS installer · Side-by-side Diff · Pro Text Editor (with external file launch), Hex Editor & built-in media/PDF/EPUB/Office viewers |
| **🎨 UI & Updater** | Smoked-glass GPU blur (in-app Haze + One UI / Android 12+ floating quick-unzip) · 120Hz swipe-down sheets · Landscape & tablet pill dock · Material You, AMOLED, Light & custom HSV themes · Auto-cleanup GitHub updater |

<details>
<summary><b>🎬 More Feature Previews (Compression · Power Tools · Themes &amp; Updater)</b></summary>

<br/>
<img src="assets/anim-compression.svg" width="100%" alt="Live Compression" />
<br/>
<img src="assets/anim-power-tools.svg" width="100%" alt="Power Tools" />
<br/>
<img src="assets/anim-updater-ui.svg" width="100%" alt="Liquid-Glass UI & Updater" />

</details>

---

## 📥 Install

1. Open **[Releases](../../releases)** and grab your ABI APK:
   * **`arm64-v8a`** — Modern 64-bit phones *(recommended)*
   * **`armeabi-v7a`** — Older 32-bit devices
2. Install the `.apk` *(optional: verify with the matching `.sha256`)*.
3. Grant **Shizuku** or **Root** only if you need `Android/data` & `Android/obb`.

> [!WARNING]
> **Shrink-in-place mode** trims or deletes original files as data commits. Keep **Keep archive / Keep source files** ON if you want originals untouched.

---

<details>
<summary><b>🛠️ Build from Source (Kotlin + Rust NDK)</b></summary>

<br/>

Built with **Kotlin (Jetpack Compose)** + **Rust (`cargo-ndk`)** via GitHub Actions (JDK 17, R8 minification, ABI splits, parallel Rust tests).

```text
CronosManager/
├── app/                      # Kotlin + Jetpack Compose app
├── assets/                   # Vector logo & README visuals
├── rust/
│   ├── cronoszip-jni/        # JNI bridge & ZIP/7Z/RAR5/TAR compressor
│   ├── hatchzip-core/        # Extraction & shrink-in-place core
│   └── build-android.sh      # NDK cross-compile script
└── .github/workflows/        # Build, test & release CI
```

</details>

---

## 🙏 Credits & License

| Project | Role | Author |
| :--- | :--- | :--- |
| [**cronoszip**](https://github.com/jacojayy/cronoszip) | Original Android app foundation | `jacojayy` |
| [**HatchZip**](https://github.com/xevrion/hatchzip) | Rust low-storage engine (`hatchzip-core`) | `xevrion` |
| [**rars**](https://github.com/bitplane/rars) | Pure-Rust RAR5 compression engine (Apache-2.0) | `bitplane` |
| [**Hatch**](https://github.com/Xnick417x/Hatch) | Half-extraction & 7Z reference | `Xnick417x` |
| [**pkg-extractor-android**](https://github.com/not-so-vishal/pkg-extractor-android) | PS4 PKG extraction reference | `not-so-vishal` |
| [**Machlator**](https://github.com/K1rAQu/Machlator) | macOS DMG, APFS, HFS+ & XAR reference | `K1rAQu` |

<details>
<summary><b>Core Libraries</b></summary>

Jetpack Compose · Haze · HiddenApiBypass · AndroidX Media3 · ZXing · `apksig` · `rars` · `zip` · `sevenz-rust2` · `flate2` · `zstd` · `lzma-rust2` · `tar` · UnRAR (`unrar-ng-sys` by Alexander Roshal / RARLAB).

</details>

* **[MIT](LICENSE-MIT) / [Apache-2.0](LICENSE-APACHE)** — Project code & Rust crates (including clean-room RAR5 packing via `rars`).
* **[LICENSE-UNRAR](LICENSE-UNRAR)** — UnRAR source for RAR decompression only (strictly separate from `rars`).

<div align="center">

<br/>

[![Download](https://img.shields.io/badge/%E2%AC%87%20GitHub%20Releases-2D7CFD?style=for-the-badge&logo=github&logoColor=white)](../../releases)
[![Discord](https://img.shields.io/badge/Join%20Discord-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/pNcCY4sMqj)
[![Star](https://img.shields.io/badge/%E2%AD%90%20Star%20Repo-F59E0B?style=for-the-badge)](../../stargazers)

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:36D4FF,55:2D7CFD,100:0B0E13&height=105&section=footer" width="100%" />

</div>
