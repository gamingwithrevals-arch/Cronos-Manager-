<div align="center">

# Cronos Manager

**One app. All your files. No compromises.**

[![Version](https://img.shields.io/badge/version-v0.5.1-00E5FF?style=for-the-badge)](../../releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](../../releases)
[![Engine](https://img.shields.io/badge/Engine-HatchZip%200.2.0%20(Rust)-F74C00?style=for-the-badge&logo=rust&logoColor=white)](https://github.com/xevrion/hatchzip)
[![License](https://img.shields.io/badge/License-MIT%20%2F%20Apache--2.0-A78BFA?style=for-the-badge)](#license)

A high-performance Android file manager and low-storage archive suite by **[AizenEMU](https://youtube.com/@aizenemu)**, powered by the **HatchZip 0.2.0** Rust engine.

</div>

---

## Why Cronos Manager?

Standard Android extractors require **double the free storage** to unpack massive files—meaning a 60 GB PC game archive demands 120 GB+ of total space.

**Cronos Manager** solves this with **shrink-in-place extraction and compression**. It safely trims archives piece by piece as files are extracted (or removes source files as they are committed during ZIP packing), backed by a **1 GB Safety Shield**, crash-safe journaling, and pause/resume support—all wrapped in a smooth, lightweight **Liquid-Glass** interface.

---

## Supported Archive & Image Formats

| Format | Extract | Shrink-in-Place | Create / Pack | Notes |
| :--- | :---: | :---: | :---: | :--- |
| **ZIP** | Yes | Yes (Extract & Pack) | Yes | Store → Max Deflate, **Extreme Zstd-19**, AES-256, Split volumes, ZIP Salvage |
| **7Z** | Yes | Yes | Yes | Store → **Extreme LZMA2 Ultra (Level 9)**, solid mid-block pause/resume |
| **RAR / RAR5** | Yes | Yes | — | Powered by UnRAR (`unrar-ng-sys`) |
| **TAR / GZ / XZ / ZST / BZ2** | Yes | Yes | TAR & TAR.GZ | Includes raw `.xz` / `.zst` and multi-volume archives |
| **PS4 `.pkg`** | Yes | Yes | — | Native Rust streaming extraction |
| **macOS `.dmg`** | Yes | Yes | — | **HFS+ & APFS**, multi-core chunk decoding with RAM cap |
| **macOS `.pkg` (XAR)** | Yes | Yes | — | Size-verified extraction before in-place truncation |
| **`.iso` (ISO9660 / Joliet)** | Yes | Yes | — | Zero-copy `FileChannel.transferTo`, >4 GiB multi-extent support |

---

## How Low-Storage (Shrink-in-Place) Works

1. **Pre-Flight Space Plan:** Analyses the archive and free space *before* writing a single byte, always enforcing a **1 GB Safety Shield** so your device never locks up.
2. **Reverse Extraction:** Extracts sections starting from the end of the archive.
3. **In-Place Trimming:** Once a section is safely written to disk, it is truncated off the source archive—freeing space immediately for the next section.
4. **Pause, Resume & Restore:** Stop at any time without losing progress, resume later (including mid-block solid 7Z), or restore partially extracted archives back to their original state.

### Real-World Storage Examples

| Archive Size | Free Space Required (In-Place) |
| :--- | :--- |
| **33 GB** | ~6 GB |
| **61 GB** | ~21 GB |
| **109 GB** | ~73 GB |

*(Exact requirements depend on archive structure, largest single file, and compression ratio. Cronos Manager always calculates and displays the exact requirement before starting.)*

---

## Features

### File Management
* **Dual-Pane Split View:** Browse two folders side by side and copy/move directly between them.
* **Full Storage Access:** Internal storage, SD cards & USB OTG via SAF, plus **Shizuku** and **Root** support for `Android/data` and `Android/obb`.
* **Low-Space Folder Move:** Moves huge folders file-by-file, freeing space as it goes.
* **Quick Navigation:** Optional **Top File Path Bar** (toggleable in Settings) and automatic **return-to-folder white pulse highlight** so you never lose your place when backing out of a folder.
* **Swipe Actions & Batch Tools:** Swipe left to queue, rename, share, or delete; multi-select for batch copy, move, compress, extract, or compare.

### Archive Superpowers
* **Live Compression Engine:** Create ZIP, 7Z, TAR, and TAR.GZ archives with **real byte-sampled size estimation**, **Extreme** compression (Zstd-19 / LZMA2-9), live MB/s progress, cooperative **Stop**, and full **Tasks** tab tracking.
* **Shrink-in-Place Compression:** Toggle *Keep source files* off when packing a folder to ZIP to use HatchZip 0.2.0's journaled, resumable in-place packer.
* **Rescue Broken ZIPs:** Salvage readable files from half-downloaded or corrupted ZIP archives without touching the original file.
* **Floating Quick-Unzip Popup:** Tap an archive in your browser or download manager to inspect and extract it right on top without switching apps.

### Built-In Power Tools
* **Wi-Fi LAN Transfer (FTP):** Share files at full local Wi-Fi speed with QR code pairing—no cables or mobile data.
* **Storage Map & Cache Cleaner:** Interactive storage treemap to spot huge/duplicate files plus safe cache cleanup.
* **APK Inspector & XAPK/APKS Installer:** Inspect, back up installed apps, and install split APK bundles.
* **Side-by-Side File Diff:** Compare text files, game configs, scripts, or APKs.
* **Built-In Viewers:** Integrated video player, audio player, PDF viewer, and text/code editor.

### Liquid-Glass UI & Personalization
* **Themes:** Cronos Blue Glass, **Material You**, **Pure Material You**, **Light Mode**, **AMOLED Pitch Black**, and a full **HSV Custom Color Wheel**.
* **Smart Keep-Screen-Awake:** Prevents your device from sleeping during long extractions, compressions, and transfers.

---

## Important Notes & Requirements

* **Minimum OS:** Android 8.0 Oreo (API 26) or newer.
* **Backups:** Shrink-in-place mode intentionally modifies and removes the original archive/source files as it progresses. Keep **Keep the archive / Keep source files** enabled if you want originals untouched.
* **Protected Folders:** Android 11+ restricts `Android/data` and `Android/obb`; authorize **Shizuku** or **Root** in Settings if you need access to those directories.

---

## Building from Source

Cronos Manager uses a hybrid **Kotlin (Jetpack Compose)** + **Rust (JNI via `cargo-ndk`)** architecture and builds automatically via **GitHub Actions** (`.github/workflows/build.yml`).

* **Android App:** Kotlin, Jetpack Compose, Gradle (JDK 17, Android SDK, R8 minification & ABI splits).
* **Native Engine:** Rust (`rust/cronoszip-jni` & `rust/hatchzip-core`), compiled for `arm64-v8a` and `armeabi-v7a` using Android NDK (`rust/build-android.sh`).

---

## Credits & Upstream Attributions

Cronos Manager stands on the shoulders of awesome open-source projects. Full credit and copyright for all upstream code remain with their respective authors:

* **Project Maintainer & Android Redesign:** [AizenEMU](https://youtube.com/@aizenemu)
* **App Foundation:** Built upon **[cronoszip](https://github.com/jacojayy/cronoszip)** by `jacojayy`
* **HatchZip Rust Engine Upstream:** **[hatchzip](https://github.com/xevrion/hatchzip)** by `xevrion` (`hatchzip-core` 0.2.0)
* **Half-Extraction & 7z Compression Reference:** **[Hatch](https://github.com/Xnick417x/Hatch)** by `Xnick417x`
* **PS4 PKG Extraction Reference:** **[pkg-extractor-android](https://github.com/not-so-vishal/pkg-extractor-android)** by `not-so-vishal`
* **macOS DMG / APFS / HFS+ / XAR PKG Extraction Reference:** **[Machlator](https://github.com/K1rAQu/Machlator)** by `K1rAQu`
* **RAR Extraction:** Powered by the **UnRAR** source library (`unrar-ng-sys`) by Alexander Roshal / RARLAB
* **Open-Source Libraries:** Jetpack Compose, AndroidX Media3, ZXing, `apksig`, `zip`, `sevenz-rust2`, `flate2`, `zstd`, `lzma-rust2`, and `tar`.

> **Attribution & License Notice:** All third-party trademarks, copyrights, and upstream source licenses belong to their respective owners. If you are an upstream author and believe any attribution, copyright notice, or license file needs adjustment, please open an Issue and it will be addressed promptly.

---

## License

* **[LICENSE-APACHE](LICENSE-APACHE)** and **[LICENSE-MIT](LICENSE-MIT)** cover the project's own code and dual-licensed Rust components.
* **[LICENSE-UNRAR](LICENSE-UNRAR)** covers the bundled UnRAR source code used for RAR extraction. Per the UnRAR license, this code may only be used for RAR decompression and must not be used to recreate a RAR compression algorithm.
