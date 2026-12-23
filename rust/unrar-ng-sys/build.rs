fn main() {
    // Watch the whole vendored UnRAR tree so additions/removals — and edits
    // to files outside the `#include` graph that `cc` already tracks via
    // its own per-source `rerun-if-changed` emissions — trigger a rebuild.
    // (Cargo automatically tracks `build.rs` itself, so listing it here is
    // unnecessary.) Without this directive, an upstream upgrade that adds
    // a new `.cpp` we forget to register, or a `.hpp` not yet picked up by
    // any compiled translation unit, would silently use stale object files.
    println!("cargo:rerun-if-changed=vendor/unrar");

    // build.rs runs on the host, so `cfg!(windows)` / `#[cfg(windows)]` refer
    // to the build machine — not the compilation target. Use Cargo's target
    // cfg env vars so Windows-only UnRAR sources are excluded when
    // cross-compiling to Android/iOS/Linux from Windows.
    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    let target_arch = std::env::var("CARGO_CFG_TARGET_ARCH").unwrap_or_default();
    let target_vendor = std::env::var("CARGO_CFG_TARGET_VENDOR").unwrap_or_default();
    let target_env = std::env::var("CARGO_CFG_TARGET_ENV").unwrap_or_default();
    let target_is_windows = target_os == "windows";

    if target_is_windows {
        println!("cargo:rustc-flags=-lpowrprof");
        println!("cargo:rustc-link-lib=shell32");
        println!("cargo:rustc-link-lib=advapi32");
        if target_env == "gnu" {
            println!("cargo:rustc-link-lib=pthread");
        }
    } else if target_os == "linux" {
        // Android uses bionic (pthread in libc); macOS/iOS don't use this branch.
        println!("cargo:rustc-link-lib=pthread");
    } else if target_os == "android" {
        // UnRAR is C++; FRB cdylib must link NDK libc++ when embedding libunrar.a.
        println!("cargo:rustc-link-lib=c++_shared");
    } else if target_vendor == "apple" {
        // Darwin staticlib is force-loaded from Xcode; rustc metadata helps non-pod links.
        println!("cargo:rustc-link-lib=c++");
    }

    let mut file_stems: Vec<&str> = vec![
        "strlist",
        "strfn",
        "pathfn",
        "smallfn",
        "global",
        "file",
        "filefn",
        "filcreat",
        "archive",
        "arcread",
        "unicode",
        "system",
    ];
    if target_is_windows {
        file_stems.push("isnt");
    }
    file_stems.extend_from_slice(&[
        "crypt",
        "crc",
        "rawread",
        "encname",
        "match",
        "timefn",
        "rdwrfn",
        "consio",
        "options",
        "errhnd",
        "rarvm",
        "secpassword",
        "rijndael",
        "getbits",
        "sha1",
        "sha256",
        "blake2s",
        "hash",
        "extinfo",
        "extract",
        "volume",
        "list",
        "find",
        "unpack",
        "headers",
        "threadpool",
        "rs16",
        "cmddata",
        "ui",
        "filestr",
        "scantree",
        "dll",
        "qopen",
        "largepage", // New in unrar 7.x for large page memory allocation
    ]);
    if target_is_windows {
        file_stems.push("motw"); // Mark of the Web support (Windows only)
    }

    let files: Vec<String> = file_stems
        .iter()
        .map(|&s| format!("vendor/unrar/{s}.cpp"))
        .collect();

    let mut build = cc::Build::new();
    build
        .cpp(true) // Switch to C++ library compilation.
        .opt_level_str("s")
        .std("c++14")
        .flag_if_supported("-ffunction-sections")
        .flag_if_supported("-fdata-sections")
        .flag_if_supported("-fvisibility=hidden")
        // by default cc crate tries to link against dynamic stdlib, which causes problems on windows-gnu target
        .cpp_link_stdlib(None)
        .warnings(false)
        .extra_warnings(false)
        .flag_if_supported("-stdlib=libc++")
        .flag_if_supported("-fPIC")
        .flag_if_supported("-Wno-switch")
        .flag_if_supported("-Wno-parentheses")
        .flag_if_supported("-Wno-macro-redefined")
        .flag_if_supported("-Wno-dangling-else")
        .flag_if_supported("-Wno-logical-op-parentheses")
        .flag_if_supported("-Wno-unused-parameter")
        .flag_if_supported("-Wno-unused-variable")
        .flag_if_supported("-Wno-unused-function")
        .flag_if_supported("-Wno-missing-braces")
        .flag_if_supported("-Wno-unknown-pragmas")
        .flag_if_supported("-Wno-deprecated-declarations")
        .define("_FILE_OFFSET_BITS", Some("64"))
        .define("_LARGEFILE_SOURCE", None)
        .define("RAR_SMP", None)
        .define("RARDLL", None);

    // UNRAR_NG_FORCE_UTF8 commits Linux/BSD wide<->8bit filename conversions to
    // the same locale-independent WideToUtf / UtfToWide path that macOS has
    // used for years (raros.hpp:18-20 auto-defines _APPLE on __APPLE__ targets).
    //
    // Gated behind cargo feature `linux-batch-extract-utf8` (default-on). When
    // the feature is disabled, this define is NOT set and libunrar's
    // MBFUNCTIONS branch in unicode.cpp (`wcsrtombs` / `mbsrtowcs`) takes over.
    // In that mode the caller is responsible for `setlocale(LC_CTYPE, "")` —
    // either by calling it themselves before invoking this crate, or by
    // also enabling the high-level crate's `linux-batch-extract-setlocale`
    // cargo feature, which provides a Rust-side `OnceLock`-managed lazy init.
    //
    // Apple is excluded from the gate because raros.hpp already auto-defines
    // _APPLE on __APPLE__ targets — the WideToUtf path runs regardless of
    // this feature. Windows is excluded because the `_WIN_ALL` branch in
    // unicode.cpp uses `WideCharToMultiByte(CP_ACP, ...)` (OS-level system
    // codepage; CP936 zh-CN, CP932 ja-JP, CP65001 if user opted into the
    // Win10 ≥ 1803 / 11 "Beta UTF-8 ACP" toggle) and writes via
    // `CreateFile(LPCWSTR)` (wide-native NTFS). Vendor patch 0007 is a
    // no-op on both Apple and Windows builds.
    //
    // Cargo translates feature `linux-batch-extract-utf8` into the env var
    // `CARGO_FEATURE_LINUX_BATCH_EXTRACT_UTF8` (uppercase, hyphen → underscore).
    let feature_linux_batch_extract_utf8 =
        std::env::var("CARGO_FEATURE_LINUX_BATCH_EXTRACT_UTF8").is_ok();
    let force_utf8 = feature_linux_batch_extract_utf8
        && target_os != "windows"
        && target_vendor != "apple";
    if force_utf8 {
        build.define("UNRAR_NG_FORCE_UTF8", None);
    }

    // Android exposes utimensat but not lutimes unless _BSD_SOURCE is set.
    // Prefer the nanosecond path already used on modern Linux/macOS.
    if target_os == "android" {
        build.define("UNIX_TIME_NS", None);
        if target_arch == "aarch64" {
            // UnRAR checks AT_HWCAP (HWCAP_CRC32 / HWCAP_AES) at runtime before
            // executing CRC32/AES instructions, so enabling these ISA extensions
            // unlocks hardware acceleration on supported arm64 devices safely.
            build.flag_if_supported("-march=armv8-a+crc+crypto");
        }
    }

    build.files(&files).compile("libunrar.a");
}
