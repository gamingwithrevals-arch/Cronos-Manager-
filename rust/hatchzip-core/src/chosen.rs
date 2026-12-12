use std::fs;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, anyhow};
use serde::{Deserialize, Serialize};

use crate::fsutil;
use crate::platform;

#[derive(Serialize, Deserialize)]
struct Record {
    archive: PathBuf,
    output: PathBuf,
}

#[cfg(target_os = "android")]
fn android_state_dir() -> Option<PathBuf> {
    let raw = fs::read("/proc/self/cmdline").ok()?;
    let end = raw.iter().position(|&b| b == 0).unwrap_or(raw.len());
    let pkg = std::str::from_utf8(&raw[..end]).ok()?.trim();
    let pkg = pkg.split(':').next()?.trim();
    if pkg.is_empty() || !pkg.contains('.') || pkg.contains('/') {
        return None;
    }
    let primary = PathBuf::from(format!("/data/data/{pkg}/files"));
    if primary.is_dir() {
        return Some(primary.join("hatchzip-state"));
    }
    let user0 = PathBuf::from(format!("/data/user/0/{pkg}/files"));
    if user0.is_dir() {
        return Some(user0.join("hatchzip-state"));
    }
    Some(std::env::temp_dir().join("hatchzip-state"))
}

fn dir() -> Option<PathBuf> {
    if cfg!(test) {
        return Some(std::env::temp_dir().join("hatchzip-test-outputs"));
    }
    if let Some(d) = std::env::var_os("HATCHZIP_STATE_DIR") {
        let p = PathBuf::from(d);
        if p.is_absolute() {
            return Some(p.join("outputs"));
        }
    }
    let var = |name| {
        std::env::var_os(name)
            .map(PathBuf::from)
            .filter(|p| p.is_absolute())
    };
    let base = if cfg!(windows) {
        var("LOCALAPPDATA")?.join("HatchZip")
    } else if cfg!(target_os = "macos") {
        var("HOME")?.join("Library/Application Support/HatchZip")
    } else if cfg!(target_os = "android") {
        android_state_dir()?
    } else {
        var("XDG_STATE_HOME")
            .or_else(|| Some(var("HOME")?.join(".local/state")))?
            .join("hatchzip")
    };
    Some(base.join("outputs"))
}

fn hash(archive: &Path) -> u32 {
    crc32fast::hash(&platform::path_key(archive))
}

fn legacy_hash(archive: &Path) -> u32 {
    crc32fast::hash(archive.as_os_str().as_encoded_bytes())
}

fn file_for(hash: u32) -> Option<PathBuf> {
    Some(dir()?.join(format!("{hash:08x}.json")))
}

fn file(archive: &Path) -> Option<PathBuf> {
    file_for(hash(archive))
}

fn read_at(file: PathBuf, archive: &Path) -> Option<(PathBuf, Record)> {
    let record: Record = serde_json::from_slice(&fs::read(&file).ok()?).ok()?;
    fsutil::same_path(&record.archive, archive).then_some((file, record))
}

fn read(archive: &Path) -> Option<(PathBuf, Record)> {
    let primary = hash(archive);
    if let Some(found) = read_at(file_for(primary)?, archive) {
        return Some(found);
    }
    let legacy = legacy_hash(archive);
    if legacy != primary {
        return read_at(file_for(legacy)?, archive);
    }
    None
}

pub(crate) fn remember(archive: &Path, output: &Path) -> Result<()> {
    let file = file(archive).ok_or_else(|| {
        anyhow!(
            "HatchZip cannot find your profile folder to record this extraction in, which it              needs to resume it. Nothing was modified"
        )
    })?;
    let record = Record {
        archive: archive.to_path_buf(),
        output: output.to_path_buf(),
    };
    let bytes = serde_json::to_vec(&record)?;
    let parent = file.parent().unwrap_or(Path::new("."));
    fs::create_dir_all(parent)
        .map_err(anyhow::Error::from)
        .and_then(|()| fsutil::write_atomic(&file, &bytes))
        .with_context(|| {
            format!(
                "recording this extraction in {}, which HatchZip needs to resume it. Nothing                  was modified",
                parent.display()
            )
        })
}

pub(crate) fn chose(archive: &Path, output: &Path) -> bool {
    read(archive).is_some_and(|(_, r)| fsutil::same_path(&r.output, output))
}

pub(crate) fn forget(archive: &Path) {
    let primary = hash(archive);
    let legacy = legacy_hash(archive);
    for h in [Some(primary), (legacy != primary).then_some(legacy)]
        .into_iter()
        .flatten()
    {
        if let Some(file) = file_for(h)
            && let Some((path, _)) = read_at(file, archive)
        {
            let _ = fs::remove_file(path);
        }
    }
}
