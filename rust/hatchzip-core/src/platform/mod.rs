use std::path::Path;

#[cfg(unix)]
mod unix;
#[cfg(all(test, unix))]
pub use unix::link_folder;

#[cfg(target_os = "linux")]
mod linux;
#[cfg(target_os = "linux")]
pub use linux::*;

#[cfg(target_os = "android")]
mod android;
#[cfg(target_os = "android")]
pub use android::*;

#[cfg(target_os = "macos")]
mod macos;
#[cfg(target_os = "macos")]
pub use macos::*;

#[cfg(windows)]
mod windows;
#[cfg(windows)]
pub use windows::*;

#[cfg(not(windows))]
pub use fs4::available_space;

#[cfg(not(windows))]
pub fn ansi_bytes(_s: &str) -> Option<Vec<u8>> {
    None
}

#[cfg(not(any(target_os = "linux", target_os = "android", target_os = "macos", windows)))]
compile_error!("HatchZip has no platform module for this system yet; add one in src/platform/");

pub fn path_key(path: &Path) -> Vec<u8> {
    let dir = path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .map(crate::fsutil::existing_ancestor)
        .unwrap_or_else(|| crate::fsutil::existing_ancestor(path));
    path_key_with(path, ignores_case(&dir))
}

fn path_key_with(path: &Path, fold: bool) -> Vec<u8> {
    if fold {
        path.to_string_lossy().to_lowercase().into_bytes()
    } else {
        path.as_os_str().as_encoded_bytes().to_vec()
    }
}
