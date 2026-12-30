//! Builds ZIP, 7Z, RAR (RAR5), TAR, and TAR.GZ archives from files and folders with compression
//! levels, optional AES-256 encryption, and optional multi-volume splitting.

use std::collections::HashSet;
use std::fs::{self, File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::Mutex;

use anyhow::{bail, Context, Result};
use flate2::write::GzEncoder;
use flate2::Compression;
use serde::Deserialize;
use sevenz_rust2::{ArchiveEntry, ArchiveWriter};
use zip::unstable::write::FileOptionsExt;
use zip::write::{SimpleFileOptions, ZipWriter};
use zip::{AesMode, CompressionMethod};

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressConfig {
    pub output: String,
    pub inputs: Vec<String>,
    #[serde(default)]
    pub store: bool,
    #[serde(default = "default_format")]
    pub format: String,
    #[serde(default = "default_level")]
    pub level: i64,
    #[serde(default)]
    pub password: Option<String>,
    #[serde(default)]
    pub split_bytes: u64,
    #[serde(default = "default_keep_sources")]
    pub keep_sources: bool,
    #[serde(default = "default_keep_free")]
    pub keep_free: u64,
    #[serde(default)]
    pub encryption: Option<String>,
    #[serde(default = "default_encrypt_headers")]
    pub encrypt_headers: bool,
}

fn default_encrypt_headers() -> bool {
    true
}

fn compress_worker_threads() -> u32 {
    std::thread::available_parallelism()
        .map(|n| (n.get() as u32).clamp(1, 6))
        .unwrap_or(2)
}

fn default_keep_sources() -> bool {
    true
}

fn default_keep_free() -> u64 {
    1 * 1024 * 1024 * 1024
}

fn default_format() -> String {
    "zip".to_string()
}

fn default_level() -> i64 {
    6
}

static STAGE_SEQ: AtomicUsize = AtomicUsize::new(1);

fn path_exists_or_symlink(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok()
}

fn has_active_pack_state(archive: &Path) -> bool {
    [
        hatchzip_core::pack::remove::WORK_SUFFIX,
        hatchzip_core::pack::remove::JOURNAL_SUFFIX,
    ]
    .iter()
    .any(|suffix| {
        let mut p = archive.as_os_str().to_owned();
        p.push(suffix);
        path_exists_or_symlink(Path::new(&p))
    })
}

fn default_in_place_options(level: i64, keep_free: u64) -> hatchzip_core::pack::remove::Options {
    let method = if level <= 0 {
        hatchzip_core::pack::Method::Store
    } else {
        hatchzip_core::pack::Method::Deflate(level.clamp(1, 9) as u32)
    };
    hatchzip_core::pack::remove::Options {
        method,
        keep_free,
        keep_hard_links: true,
        drop_metadata: true,
        allow_sparse: true,
    }
}

/// Authoritative read-only probe backed directly by HatchZip core's `pack::remove::plan()`.
/// Returns `true` only when HatchZip itself confirms the source and destination filesystems
/// support safe incremental shrink-in-place ZIP packing (e.g. rejects FUSE, FAT, exFAT,
/// network mounts, cross-filesystem targets, and cloud-synced folders without hardcoding paths).
pub fn supports_zip_in_place(source: &Path, dest_dir: &Path) -> bool {
    if !source.is_dir() || !dest_dir.is_dir() {
        return false;
    }
    let seq = STAGE_SEQ.fetch_add(1, Ordering::Relaxed);
    let probe = dest_dir.join(format!(
        ".cronos-inplace-probe-{}-{seq}.zip",
        std::process::id()
    ));
    let opts = default_in_place_options(0, 0);
    hatchzip_core::pack::remove::plan(source, &probe, &opts).is_ok()
}

/// Returns `true` only when `pack::remove::plan()` refused before modifying anything solely
/// due to a filesystem or incremental-removal policy restriction (FUSE, FAT, exFAT, network,
/// unknown FS, cross-filesystem, cloud sync folder, or unsupported symlinks), so JNI can
/// safely fall back to full staged+verified ZIP packing instead of failing with CLI errors.
fn is_in_place_policy_refusal(err: &anyhow::Error, archive: &Path) -> bool {
    if has_active_pack_state(archive) || path_exists_or_symlink(archive) {
        return false;
    }
    let msg = format!("{err:#}");
    let untouched = msg.contains("Nothing was modified") || msg.contains("so nothing was packed or removed");
    let policy_refusal = msg.contains("cannot rely on a flush")
        || msg.contains("HatchZip removes no files there")
        || msg.contains("another drive")
        || msg.contains("a folder a cloud service keeps in sync")
        || msg.contains("pack with --keep-source")
        || msg.contains("Pack with --keep-source");
    untouched && policy_refusal
}

fn validate_output_not_inside_inputs(output: &Path, inputs: &[String]) -> Result<()> {
    let Some(out_parent) = output.parent().filter(|p| !p.as_os_str().is_empty()) else {
        return Ok(());
    };
    let Ok(canon_parent) = fs::canonicalize(out_parent) else {
        return Ok(());
    };
    let canon_out = output
        .file_name()
        .map(|name| canon_parent.join(name))
        .unwrap_or_else(|| canon_parent.clone());
    for raw in inputs {
        let Ok(canon_in) = fs::canonicalize(raw) else {
            continue;
        };
        if canon_out == canon_in || (canon_in.is_dir() && canon_parent.starts_with(&canon_in)) {
            bail!(
                "Cannot save {} inside the folder being compressed. Choose another destination.",
                output.display()
            );
        }
    }
    Ok(())
}

fn create_unique_stage_file(output: &Path) -> Result<(PathBuf, File)> {
    let parent = output
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    let base_name = file_name_of(output);
    let pid = std::process::id();
    for _ in 0..32 {
        let seq = STAGE_SEQ.fetch_add(1, Ordering::Relaxed);
        let stage = parent.join(format!(".{base_name}.cronos-pack-{pid}-{seq}.part"));
        match OpenOptions::new().write(true).create_new(true).open(&stage) {
            Ok(file) => return Ok((stage, file)),
            Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => continue,
            Err(e) => return Err(e).with_context(|| format!("creating {}", stage.display())),
        }
    }
    bail!("Could not create a temporary staging file for {}.", output.display())
}

fn sync_parent_dir(path: &Path) {
    if let Some(parent) = path.parent().filter(|p| !p.as_os_str().is_empty()) {
        if let Ok(dir) = File::open(parent) {
            let _ = dir.sync_all();
        }
    }
}

/// Atomically commits a verified temporary archive to `output` without ever clobbering
/// an existing file or symlink at `output`.
fn commit_staged_file(stage: &Path, output: &Path, stop: &AtomicBool) -> Result<()> {
    check_stop(stop)?;
    if path_exists_or_symlink(output) {
        bail!(
            "A file named {} already exists. Choose another name.",
            output.display()
        );
    }
    match fs::hard_link(stage, output) {
        Ok(()) => {
            let _ = fs::remove_file(stage);
            sync_parent_dir(output);
            Ok(())
        }
        Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => {
            bail!(
                "A file named {} already exists. Choose another name.",
                output.display()
            );
        }
        Err(e)
            if matches!(
                e.kind(),
                std::io::ErrorKind::PermissionDenied | std::io::ErrorKind::Unsupported
            ) || matches!(
                e.raw_os_error(),
                Some(1 | 18 | 38 | 95) // EPERM, EXDEV, ENOSYS, EOPNOTSUPP (Android FUSE / FAT / exFAT)
            ) =>
        {
            if path_exists_or_symlink(output) {
                bail!(
                    "A file named {} already exists. Choose another name.",
                    output.display()
                );
            }
            fs::rename(stage, output).with_context(|| format!("saving {}", output.display()))?;
            sync_parent_dir(output);
            Ok(())
        }
        Err(e) => Err(e).with_context(|| format!("saving {}", output.display())),
    }
}

struct ExpectedZipEntry {
    name: String,
    is_dir: bool,
    size: u64,
    crc32: u32,
}

/// Reads back a flushed/synced staged ZIP from disk, verifies central directory count,
/// entry names/types, full decompression/decryption readability, exact byte lengths,
/// and exact CRC-32 checksums before the archive is committed or any source is removed.
fn verify_staged_zip(
    stage: &Path,
    expected: &[ExpectedZipEntry],
    password: Option<&str>,
    stop: &AtomicBool,
) -> Result<()> {
    check_stop(stop)?;
    let file = File::open(stage).with_context(|| format!("verifying {}", stage.display()))?;
    let mut archive = zip::ZipArchive::new(file)
        .context("ZIP verification failed: archive could not be opened")?;
    if archive.len() != expected.len() {
        bail!(
            "ZIP verification failed: expected {} entries, found {}.",
            expected.len(),
            archive.len()
        );
    }
    let pwd = password.filter(|p| !p.is_empty());
    let mut buf = vec![0u8; 64 * 1024];
    for (i, want) in expected.iter().enumerate() {
        check_stop(stop)?;
        let mut entry = if !want.is_dir {
            if let Some(p) = pwd {
                archive
                    .by_index_decrypt(i, p.as_bytes())
                    .with_context(|| format!("ZIP verification failed decrypting '{}'", want.name))?
            } else {
                archive
                    .by_index(i)
                    .with_context(|| format!("ZIP verification failed reading '{}'", want.name))?
            }
        } else {
            archive
                .by_index(i)
                .with_context(|| format!("ZIP verification failed reading folder '{}'", want.name))?
        };
        let got_name = entry
            .name()
            .map_err(|e| anyhow::anyhow!("ZIP verification failed reading entry {i} name: {e}"))?;
        if &*got_name != want.name.as_str() {
            bail!(
                "ZIP verification failed: entry {i} named '{}', expected '{}'.",
                got_name,
                want.name
            );
        }
        if entry.is_dir() != want.is_dir {
            bail!(
                "ZIP verification failed: entry '{}' type mismatch.",
                want.name
            );
        }
        if want.is_dir {
            continue;
        }
        let mut hasher = crc32fast::Hasher::new();
        let mut read_bytes = 0u64;
        loop {
            check_stop(stop)?;
            let n = entry
                .read(&mut buf)
                .with_context(|| format!("ZIP verification failed reading '{}'", want.name))?;
            if n == 0 {
                break;
            }
            read_bytes = read_bytes.saturating_add(n as u64);
            hasher.update(&buf[..n]);
        }
        if read_bytes != want.size {
            bail!(
                "ZIP verification failed for '{}': read {} bytes, expected {}.",
                want.name,
                read_bytes,
                want.size
            );
        }
        let got_crc = hasher.finalize();
        if got_crc != want.crc32 {
            bail!(
                "ZIP verification failed for '{}': CRC-32 mismatch ({got_crc:08x} != {:08x}).",
                want.name,
                want.crc32
            );
        }
    }
    Ok(())
}

enum InPlaceOutcome {
    Done(usize, u64),
    FallbackToFullZip,
}

/// Returns (entries written, uncompressed bytes).
pub fn compress(
    cfg: CompressConfig,
    stop: &AtomicBool,
    on_progress: &(dyn Fn(u64, u64, &str) + Send + Sync),
) -> Result<(usize, u64)> {
    if cfg.inputs.is_empty() {
        bail!("Nothing to compress.");
    }
    check_stop(stop)?;
    let output = PathBuf::from(&cfg.output);
    validate_output_not_inside_inputs(&output, &cfg.inputs)?;
    let fmt = cfg.format.trim().to_ascii_lowercase();
    let effective_level = if cfg.store { 0 } else { cfg.level.clamp(0, 10) };
    let has_password = cfg.password.as_deref().is_some_and(|p| !p.is_empty());

    // True HatchZip 0.2.0 shrink-in-place ZIP packing for a single folder when the underlying
    // filesystem supports HatchZip's flush/removal guarantees; safely falls back to staged +
    // verified full ZIP packing when HatchZip refuses the filesystem (FUSE, FAT, exFAT, network, etc.).
    if !cfg.keep_sources
        && (fmt.is_empty() || fmt == "zip")
        && !has_password
        && cfg.split_bytes == 0
        && cfg.inputs.len() == 1
        && Path::new(&cfg.inputs[0]).is_dir()
    {
        match pack_in_place_or_fallback(
            Path::new(&cfg.inputs[0]),
            &output,
            effective_level,
            cfg.keep_free,
            stop,
            on_progress,
        )? {
            InPlaceOutcome::Done(entries, bytes) => return Ok((entries, bytes)),
            InPlaceOutcome::FallbackToFullZip => {}
        }
    }

    if fmt == "rar" {
        if cfg.split_bytes == 0 && path_exists_or_symlink(&output) {
            bail!("A file named {} already exists. Choose another name.", output.display());
        }
        let total_bytes = calc_total_bytes(&cfg.inputs);
        on_progress(0, total_bytes, "");
        if !cfg.keep_sources && cfg.split_bytes == 0 {
            return pack_rar_in_place(
                &output,
                &cfg.inputs,
                effective_level,
                cfg.password.as_deref(),
                total_bytes,
                stop,
                on_progress,
            );
        }
        let (count, bytes) = write_rar(
            &output,
            &cfg.inputs,
            effective_level,
            cfg.password.as_deref(),
            cfg.split_bytes,
            total_bytes,
            stop,
            on_progress,
        )?;
        if !cfg.keep_sources && !stop.load(Ordering::Relaxed) {
            remove_sources_safely(&cfg.inputs, &output);
        }
        return Ok((count, bytes));
    }

    if cfg.split_bytes == 0 && path_exists_or_symlink(&output) {
        bail!("A file named {} already exists. Choose another name.", output.display());
    }
    if cfg.split_bytes > 0 {
        let first_part = PathBuf::from(format!("{}.001", cfg.output));
        if path_exists_or_symlink(&first_part) {
            bail!("Split archive {} already exists. Choose another name.", first_part.display());
        }
    }

    let (part, stage_file) = create_unique_stage_file(&output)?;
    let is_zip = fmt.is_empty() || fmt == "zip";

    let total_bytes = calc_total_bytes(&cfg.inputs);
    on_progress(0, total_bytes, "");
    let res: Result<(usize, u64, Option<Vec<ExpectedZipEntry>>)> = if is_zip {
        write_zip(
            stage_file,
            &cfg.inputs,
            effective_level,
            cfg.password.as_deref(),
            cfg.encryption.as_deref(),
            total_bytes,
            stop,
            on_progress,
        )
        .map(|(c, b, exp)| (c, b, Some(exp)))
    } else {
        drop(stage_file);
        match fmt.as_str() {
            "7z" => write_7z(
                &part,
                &cfg.inputs,
                effective_level,
                cfg.password.as_deref(),
                cfg.encrypt_headers,
                total_bytes,
                stop,
                on_progress,
            ),
            "tar" => write_tar(&part, &cfg.inputs, total_bytes, stop, on_progress),
            "tgz" | "tar.gz" => write_targz(&part, &cfg.inputs, effective_level.clamp(0, 9) as u32, total_bytes, stop, on_progress),
            "tbz2" | "tar.bz2" => write_tarbz2(&part, &cfg.inputs, effective_level.clamp(1, 9) as u32, total_bytes, stop, on_progress),
            "txz" | "tar.xz" => write_tarxz(&part, &cfg.inputs, effective_level.clamp(0, 9) as u32, total_bytes, stop, on_progress),
            "tzst" | "tar.zst" => write_tarzst(&part, &cfg.inputs, effective_level, total_bytes, stop, on_progress),
            "gz" | "bz2" | "xz" | "zst" => write_single_stream(
                &part,
                &cfg.inputs,
                &fmt,
                effective_level,
                total_bytes,
                stop,
                on_progress,
            ),
            other => bail!("Unsupported archive format: {other}"),
        }
        .map(|(c, b)| (c, b, None))
    };

    let (count, bytes, expected_zip) = match res {
        Ok(stats) => stats,
        Err(err) => {
            let _ = fs::remove_file(&part);
            return Err(err);
        }
    };

    if let Some(expected) = expected_zip {
        if let Err(err) = verify_staged_zip(&part, &expected, cfg.password.as_deref(), stop) {
            let _ = fs::remove_file(&part);
            return Err(err);
        }
    }

    if cfg.split_bytes > 0 {
        if let Err(err) = split_into_volumes(&part, &cfg.output, cfg.split_bytes, stop) {
            let _ = fs::remove_file(&part);
            return Err(err);
        }
        let _ = fs::remove_file(&part);
    } else if let Err(err) = commit_staged_file(&part, &output, stop) {
        let _ = fs::remove_file(&part);
        return Err(err);
    }

    if !cfg.keep_sources && !stop.load(Ordering::Relaxed) {
        remove_sources_safely(&cfg.inputs, &output);
    }

    Ok((count, bytes))
}

fn pack_in_place_or_fallback(
    source: &Path,
    archive: &Path,
    level: i64,
    keep_free: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<InPlaceOutcome> {
    let opts = default_in_place_options(level, keep_free);
    let plan = match hatchzip_core::pack::remove::plan(source, archive, &opts) {
        Ok(plan) => plan,
        Err(err) if is_in_place_policy_refusal(&err, archive) => {
            return Ok(InPlaceOutcome::FallbackToFullZip);
        }
        Err(err) => return Err(err),
    };
    if !plan.fits() {
        bail!(
            "Not enough free space for shrink-in-place packing (needs {} plus {} safety reserve, {} available).",
            plan.needed,
            plan.keep_free,
            plan.available
        );
    }
    let total_bytes = plan.bytes;
    let mut done_bytes = 0u64;
    let mut on_read = |n: u64| {
        done_bytes = done_bytes.saturating_add(n);
        on_progress(done_bytes, total_bytes, "");
    };
    let mut on_committed = |_len: u64| {};
    let mut progress = hatchzip_core::pack::remove::Progress {
        read: &mut on_read,
        committed: &mut on_committed,
    };
    match hatchzip_core::pack::remove::run(plan, stop, &mut progress)? {
        hatchzip_core::pack::remove::Outcome::Finished(report) => {
            let entries = (report.files + report.folders + report.links) as usize;
            Ok(InPlaceOutcome::Done(entries, report.size))
        }
        hatchzip_core::pack::remove::Outcome::Paused => {
            bail!("Shrink-in-place packing was paused. Run the same compression again to resume safely.")
        }
    }
}

fn calc_total_bytes(inputs: &[String]) -> u64 {
    fn walk(p: &Path, acc: &mut u64) {
        let Ok(meta) = fs::symlink_metadata(p) else { return };
        if meta.file_type().is_symlink() {
            return;
        }
        if meta.is_dir() {
            if let Ok(rd) = fs::read_dir(p) {
                for entry in rd.flatten() {
                    walk(&entry.path(), acc);
                }
            }
        } else {
            *acc = acc.saturating_add(meta.len());
        }
    }
    let mut total = 0u64;
    for i in inputs {
        walk(Path::new(i), &mut total);
    }
    total
}

fn check_stop(stop: &AtomicBool) -> Result<()> {
    if stop.load(Ordering::Relaxed) {
        bail!("Compression cancelled.");
    }
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn write_7z(
    part: &Path,
    inputs: &[String],
    level: i64,
    password: Option<&str>,
    encrypt_headers: bool,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let out_file = File::create(part)
        .with_context(|| format!("creating {}", part.display()))?;
    let mut writer = ArchiveWriter::new(BufWriter::with_capacity(COMPRESS_WRITE_BUF, out_file))
        .map_err(|e| anyhow::anyhow!("creating {}: {e}", part.display()))?;
    let lzma_level: u32 = match level {
        0 => 0,
        1..=2 => 1,
        3..=6 => 5,
        7..=9 => 7,
        _ => 9, // Extreme: LZMA2 Ultra level 9
    };
    let codec: sevenz_rust2::EncoderConfiguration = if lzma_level > 0 {
        sevenz_rust2::encoder_options::Lzma2Options::from_level_mt(
            lzma_level,
            compress_worker_threads(),
            4 << 20,
        )
        .into()
    } else {
        sevenz_rust2::EncoderMethod::COPY.into()
    };
    if let Some(pwd) = password.filter(|p| !p.is_empty()) {
        writer.set_content_methods(vec![
            sevenz_rust2::encoder_options::AesEncoderOptions::new(sevenz_rust2::Password::new(pwd)).into(),
            codec,
        ]);
        writer.set_encrypt_header(encrypt_headers);
    } else {
        writer.set_content_methods(vec![codec]);
    }
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_7z_path(&mut writer, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let mut buffered = writer
        .finish()
        .map_err(|e| anyhow::anyhow!("finishing 7Z archive: {e}"))?;
    buffered.flush().context("flushing 7Z archive")?;
    Ok((count, bytes))
}

#[allow(clippy::too_many_arguments)]
fn add_7z_path<W: Write + Seek>(
    writer: &mut ArchiveWriter<W>,
    path: &Path,
    name: &str,
    count: &mut usize,
    bytes: &mut u64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<()> {
    check_stop(stop)?;
    let meta = fs::symlink_metadata(path).with_context(|| format!("reading {}", path.display()))?;
    if meta.file_type().is_symlink() {
        return Ok(());
    }
    if meta.is_dir() {
        let entry = ArchiveEntry::from_path(path, name.to_string());
        writer
            .push_archive_entry(entry, None::<File>)
            .map_err(|e| anyhow::anyhow!("adding folder {name}: {e}"))?;
        *count += 1;
        for child in sorted_children(path)? {
            let child_name = file_name_of(&child);
            add_7z_path(writer, &child, &format!("{name}/{child_name}"), count, bytes, total_bytes, stop, on_progress)?;
        }
    } else if meta.is_file() {
        let entry = ArchiveEntry::from_path(path, name.to_string());
        let source = File::open(path).with_context(|| format!("opening {}", path.display()))?;
        let reader = ProgressReader::new(
            BufReader::with_capacity(COMPRESS_COPY_BUF, source),
            bytes,
            total_bytes,
            name,
            stop,
            on_progress,
        );
        if let Err(e) = writer.push_archive_entry(entry, Some(reader)) {
            check_stop(stop)?;
            return Err(anyhow::anyhow!("adding {name}: {e}"));
        }
        *count += 1;
        on_progress(*bytes, total_bytes, name);
    }
    Ok(())
}

const COMPRESS_WRITE_BUF: usize = 1024 * 1024;
const COMPRESS_COPY_BUF: usize = 512 * 1024;

struct ProgressReader<'a, R: Read> {
    inner: R,
    bytes: &'a mut u64,
    total_bytes: u64,
    name: &'a str,
    stop: &'a AtomicBool,
    on_progress: &'a dyn Fn(u64, u64, &str),
}

impl<'a, R: Read> ProgressReader<'a, R> {
    fn new(
        inner: R,
        bytes: &'a mut u64,
        total_bytes: u64,
        name: &'a str,
        stop: &'a AtomicBool,
        on_progress: &'a dyn Fn(u64, u64, &str),
    ) -> Self {
        Self {
            inner,
            bytes,
            total_bytes,
            name,
            stop,
            on_progress,
        }
    }
}

impl<R: Read> Read for ProgressReader<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        if self.stop.load(Ordering::Relaxed) {
            return Err(std::io::Error::new(
                std::io::ErrorKind::Interrupted,
                "Compression cancelled.",
            ));
        }
        let n = self.inner.read(buf)?;
        if n > 0 {
            *self.bytes = self.bytes.saturating_add(n as u64);
            (self.on_progress)(*self.bytes, self.total_bytes, self.name);
        }
        Ok(n)
    }
}

#[allow(clippy::too_many_arguments)]
fn copy_buffered_hashed<R: Read, W: Write>(
    reader: &mut R,
    writer: &mut W,
    buf: &mut [u8],
    bytes: &mut u64,
    total_bytes: u64,
    name: &str,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(u64, u32)> {
    let mut hasher = crc32fast::Hasher::new();
    let mut file_bytes = 0u64;
    loop {
        check_stop(stop)?;
        let n = reader.read(buf)?;
        if n == 0 {
            return Ok((file_bytes, hasher.finalize()));
        }
        writer.write_all(&buf[..n])?;
        hasher.update(&buf[..n]);
        file_bytes = file_bytes.saturating_add(n as u64);
        *bytes = bytes.saturating_add(n as u64);
        on_progress(*bytes, total_bytes, name);
    }
}

#[allow(clippy::too_many_arguments)]
fn write_zip(
    file: File,
    inputs: &[String],
    level: i64,
    password: Option<&str>,
    encryption: Option<&str>,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64, Vec<ExpectedZipEntry>)> {
    let mut writer = ZipWriter::new(BufWriter::with_capacity(COMPRESS_WRITE_BUF, file));
    let (method, zip_level) = if level <= 0 {
        (CompressionMethod::Stored, 0)
    } else if level >= 10 {
        (CompressionMethod::Zstd, 19)
    } else {
        (CompressionMethod::Deflated, level)
    };
    let pwd = password.filter(|p| !p.is_empty());
    let mut buf = vec![0u8; COMPRESS_COPY_BUF];

    let mut count = 0usize;
    let mut bytes = 0u64;
    let mut expected = Vec::new();
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_zip_path(
            &mut writer,
            &path,
            &name,
            method,
            zip_level,
            pwd,
            encryption,
            &mut buf,
            &mut count,
            &mut bytes,
            &mut expected,
            total_bytes,
            stop,
            on_progress,
        )?;
    }
    let mut buffered = writer.finish().context("finishing ZIP archive")?;
    buffered.flush().context("flushing ZIP archive")?;
    let raw_file = buffered
        .into_inner()
        .map_err(|e| anyhow::anyhow!("flushing ZIP archive: {}", e.error()))?;
    raw_file.sync_all().context("syncing ZIP archive to storage")?;
    Ok((count, bytes, expected))
}

#[allow(clippy::too_many_arguments)]
fn add_zip_path<W: Write + std::io::Seek>(
    writer: &mut ZipWriter<W>,
    path: &Path,
    name: &str,
    method: CompressionMethod,
    level: i64,
    password: Option<&str>,
    encryption: Option<&str>,
    buf: &mut [u8],
    count: &mut usize,
    bytes: &mut u64,
    expected: &mut Vec<ExpectedZipEntry>,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<()> {
    check_stop(stop)?;
    let meta = fs::symlink_metadata(path).with_context(|| format!("reading {}", path.display()))?;
    if meta.file_type().is_symlink() {
        return Ok(());
    }

    let mut base_options = SimpleFileOptions::default()
        .compression_method(method)
        .large_file(true);
    if level > 0 {
        base_options = base_options.compression_level(Some(level));
    }

    if meta.is_dir() {
        let dir_name = format!("{name}/");
        writer
            .add_directory(&dir_name, base_options)
            .with_context(|| format!("adding folder {name}"))?;
        expected.push(ExpectedZipEntry {
            name: dir_name,
            is_dir: true,
            size: 0,
            crc32: 0,
        });
        *count += 1;
        for child in sorted_children(path)? {
            let child_name = file_name_of(&child);
            add_zip_path(
                writer,
                &child,
                &format!("{name}/{child_name}"),
                method,
                level,
                password,
                encryption,
                buf,
                count,
                bytes,
                expected,
                total_bytes,
                stop,
                on_progress,
            )?;
        }
    } else if meta.is_file() {
        if let Some(pwd) = password {
            let encrypted = match encryption.unwrap_or("aes256") {
                "aes128" => base_options.with_aes_encryption(AesMode::Aes128, pwd),
                "zipcrypto" => base_options
                    .with_deprecated_encryption(pwd.as_bytes())
                    .context("configuring ZipCrypto encryption")?,
                _ => base_options.with_aes_encryption(AesMode::Aes256, pwd),
            };
            writer
                .start_file(name, encrypted)
                .with_context(|| format!("adding {name}"))?;
        } else {
            writer
                .start_file(name, base_options)
                .with_context(|| format!("adding {name}"))?;
        }
        let mut source = File::open(path).with_context(|| format!("opening {}", path.display()))?;
        let (file_size, file_crc) =
            copy_buffered_hashed(&mut source, writer, buf, bytes, total_bytes, name, stop, on_progress)?;
        expected.push(ExpectedZipEntry {
            name: name.to_string(),
            is_dir: false,
            size: file_size,
            crc32: file_crc,
        });
        *count += 1;
    }
    Ok(())
}

fn write_tar(part: &Path, inputs: &[String], total_bytes: u64, stop: &AtomicBool, on_progress: &dyn Fn(u64, u64, &str)) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let mut builder = tar::Builder::new(BufWriter::with_capacity(COMPRESS_WRITE_BUF, file));
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_tar_path(&mut builder, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let mut buffered = builder.into_inner().context("finishing TAR archive")?;
    buffered.flush().context("flushing TAR archive")?;
    Ok((count, bytes))
}

fn write_targz(part: &Path, inputs: &[String], level: u32, total_bytes: u64, stop: &AtomicBool, on_progress: &dyn Fn(u64, u64, &str)) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let encoder = GzEncoder::new(
        BufWriter::with_capacity(COMPRESS_WRITE_BUF, file),
        Compression::new(level.min(9)),
    );
    let mut builder = tar::Builder::new(encoder);
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_tar_path(&mut builder, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let encoder = builder.into_inner().context("finishing TAR stream")?;
    let mut buffered = encoder.finish().context("finishing GZIP archive")?;
    buffered.flush().context("flushing GZIP archive")?;
    Ok((count, bytes))
}

fn write_tarbz2(
    part: &Path,
    inputs: &[String],
    level: u32,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let encoder = bzip2::write::BzEncoder::new(
        BufWriter::with_capacity(COMPRESS_WRITE_BUF, file),
        bzip2::Compression::new(level.clamp(1, 9)),
    );
    let mut builder = tar::Builder::new(encoder);
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_tar_path(&mut builder, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let encoder = builder.into_inner().context("finishing TAR stream")?;
    let mut buffered = encoder.finish().context("finishing BZIP2 archive")?;
    buffered.flush().context("flushing BZIP2 archive")?;
    Ok((count, bytes))
}

fn write_tarxz(
    part: &Path,
    inputs: &[String],
    level: u32,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let mut opts = lzma_rust2::XzOptions::with_preset(level.clamp(0, 9));
    opts.set_block_size(std::num::NonZeroU64::new(4 << 20));
    let encoder = lzma_rust2::XzWriterMt::new(
        BufWriter::with_capacity(COMPRESS_WRITE_BUF, file),
        opts,
        compress_worker_threads(),
    )
    .context("starting XZ compressor")?;
    let mut builder = tar::Builder::new(encoder);
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_tar_path(&mut builder, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let encoder = builder.into_inner().context("finishing TAR stream")?;
    let mut buffered = encoder.finish().context("finishing XZ archive")?;
    buffered.flush().context("flushing XZ archive")?;
    Ok((count, bytes))
}

fn write_tarzst(
    part: &Path,
    inputs: &[String],
    level: i64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let zstd_level = match level {
        0 => 1,
        1..=2 => 1,
        3..=6 => 3,
        7..=9 => 10,
        _ => 19,
    };
    let mut encoder = zstd::stream::write::Encoder::new(
        BufWriter::with_capacity(COMPRESS_WRITE_BUF, file),
        zstd_level,
    )
    .context("starting Zstd compressor")?;
    encoder
        .set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))
        .context("enabling Zstd checksums")?;
    let _ = encoder.multithread(compress_worker_threads());
    let mut builder = tar::Builder::new(encoder);
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_tar_path(&mut builder, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let encoder = builder.into_inner().context("finishing TAR stream")?;
    let mut buffered = encoder.finish().context("finishing Zstd archive")?;
    buffered.flush().context("flushing Zstd archive")?;
    Ok((count, bytes))
}

fn copy_stream_with_progress<R: Read, W: Write>(
    src: &mut R,
    dst: &mut W,
    name: &str,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<u64> {
    let mut buf = vec![0u8; 256 * 1024];
    let mut written = 0u64;
    loop {
        if stop.load(Ordering::Relaxed) {
            bail!("Compression cancelled.");
        }
        let n = src.read(&mut buf)?;
        if n == 0 {
            break;
        }
        dst.write_all(&buf[..n])?;
        written = written.saturating_add(n as u64);
        on_progress(written, total_bytes, name);
    }
    Ok(written)
}

fn write_single_stream(
    part: &Path,
    inputs: &[String],
    fmt: &str,
    level: i64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    if inputs.len() != 1 {
        bail!("Raw .{fmt} compression supports a single file.");
    }
    let src_path = PathBuf::from(&inputs[0]);
    if !src_path.is_file() {
        bail!("Raw .{fmt} compression requires a single file (not a folder).");
    }
    let name = file_name_of(&src_path);
    let mut src = File::open(&src_path).with_context(|| format!("opening {}", src_path.display()))?;
    let out_file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
    let buffered_out = BufWriter::with_capacity(COMPRESS_WRITE_BUF, out_file);
    let bytes = match fmt {
        "gz" => {
            let mut enc = GzEncoder::new(buffered_out, Compression::new(level.clamp(0, 9) as u32));
            let n = copy_stream_with_progress(&mut src, &mut enc, &name, total_bytes, stop, on_progress)?;
            let mut inner = enc.finish().context("finishing GZIP stream")?;
            inner.flush().context("flushing GZIP stream")?;
            n
        }
        "bz2" => {
            let mut enc = bzip2::write::BzEncoder::new(
                buffered_out,
                bzip2::Compression::new(level.clamp(1, 9) as u32),
            );
            let n = copy_stream_with_progress(&mut src, &mut enc, &name, total_bytes, stop, on_progress)?;
            let mut inner = enc.finish().context("finishing BZIP2 stream")?;
            inner.flush().context("flushing BZIP2 stream")?;
            n
        }
        "xz" => {
            let mut opts = lzma_rust2::XzOptions::with_preset(level.clamp(0, 9) as u32);
            opts.set_block_size(std::num::NonZeroU64::new(4 << 20));
            let mut enc = lzma_rust2::XzWriterMt::new(buffered_out, opts, compress_worker_threads())
                .context("starting XZ stream compressor")?;
            let n = copy_stream_with_progress(&mut src, &mut enc, &name, total_bytes, stop, on_progress)?;
            let mut inner = enc.finish().context("finishing XZ stream")?;
            inner.flush().context("flushing XZ stream")?;
            n
        }
        "zst" => {
            let zstd_level = match level {
                0 => 1,
                1..=2 => 1,
                3..=6 => 3,
                7..=9 => 10,
                _ => 19,
            };
            let mut enc = zstd::stream::write::Encoder::new(buffered_out, zstd_level)
                .context("starting Zstd stream compressor")?;
            enc.set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))
                .context("enabling Zstd checksums")?;
            let _ = enc.multithread(compress_worker_threads());
            let n = copy_stream_with_progress(&mut src, &mut enc, &name, total_bytes, stop, on_progress)?;
            let mut inner = enc.finish().context("finishing Zstd stream")?;
            inner.flush().context("flushing Zstd stream")?;
            n
        }
        _ => bail!("Unsupported raw stream format: {fmt}"),
    };
    Ok((1, bytes))
}

#[allow(clippy::too_many_arguments)]
fn add_tar_path<W: Write>(
    builder: &mut tar::Builder<W>,
    path: &Path,
    name: &str,
    count: &mut usize,
    bytes: &mut u64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<()> {
    check_stop(stop)?;
    let meta = fs::symlink_metadata(path).with_context(|| format!("reading {}", path.display()))?;
    if meta.file_type().is_symlink() {
        return Ok(());
    }
    if meta.is_dir() {
        builder
            .append_dir(name, path)
            .with_context(|| format!("adding folder {name}"))?;
        *count += 1;
        for child in sorted_children(path)? {
            let child_name = file_name_of(&child);
            add_tar_path(builder, &child, &format!("{name}/{child_name}"), count, bytes, total_bytes, stop, on_progress)?;
        }
    } else if meta.is_file() {
        let source = File::open(path).with_context(|| format!("opening {}", path.display()))?;
        let mut header = tar::Header::new_gnu();
        header.set_metadata(&meta);
        header.set_size(meta.len());
        let reader = ProgressReader::new(
            BufReader::with_capacity(COMPRESS_COPY_BUF, source),
            bytes,
            total_bytes,
            name,
            stop,
            on_progress,
        );
        if let Err(err) = builder.append_data(&mut header, name, reader) {
            check_stop(stop)?;
            return Err(err).with_context(|| format!("adding {name}"));
        }
        *count += 1;
        on_progress(*bytes, total_bytes, name);
    }
    Ok(())
}

fn split_into_volumes(part: &Path, base_output: &str, split_bytes: u64, stop: &AtomicBool) -> Result<()> {
    let total_len = fs::metadata(part)
        .context("reading archive size for splitting")?
        .len();
    let volume_count = if total_len == 0 {
        1usize
    } else {
        total_len.div_ceil(split_bytes) as usize
    };

    // Pre-check EVERY target volume so no existing .002/.003/... file is ever overwritten
    for index in 1..=volume_count {
        let vol_path = PathBuf::from(format!("{base_output}.{:03}", index));
        if vol_path.exists() {
            bail!("Split archive {} already exists. Choose another name.", vol_path.display());
        }
    }

    let mut reader = File::open(part).context("opening archive for splitting")?;
    let mut index = 1usize;
    let mut buf = vec![0u8; COMPRESS_WRITE_BUF];
    let mut staged_paths: Vec<(PathBuf, PathBuf)> = Vec::with_capacity(volume_count);

    let write_res: Result<()> = (|| {
        loop {
            let mut written_in_vol = 0u64;
            let mut vol_file: Option<File> = None;
            let final_path = PathBuf::from(format!("{base_output}.{:03}", index));
            let stage_path = PathBuf::from(format!("{base_output}.{:03}.cronos-part", index));

            while written_in_vol < split_bytes {
                check_stop(stop)?;
                let to_read = ((split_bytes - written_in_vol) as usize).min(buf.len());
                let n = reader.read(&mut buf[..to_read])?;
                if n == 0 {
                    break;
                }
                let file = match vol_file.as_mut() {
                    Some(f) => f,
                    None => {
                        let f = OpenOptions::new()
                            .write(true)
                            .create_new(true)
                            .open(&stage_path)
                            .with_context(|| format!("creating {}", stage_path.display()))?;
                        staged_paths.push((stage_path.clone(), final_path.clone()));
                        vol_file.insert(f)
                    }
                };
                file.write_all(&buf[..n])?;
                written_in_vol += n as u64;
            }

            if vol_file.is_none() {
                break;
            }
            index += 1;
        }
        Ok(())
    })();

    if let Err(err) = write_res {
        for (stage, _) in &staged_paths {
            let _ = fs::remove_file(stage);
        }
        return Err(err);
    }

    let mut finalized: Vec<PathBuf> = Vec::with_capacity(staged_paths.len());
    for (stage, final_path) in &staged_paths {
        if final_path.exists() {
            for f in &finalized {
                let _ = fs::remove_file(f);
            }
            for (s, _) in &staged_paths {
                let _ = fs::remove_file(s);
            }
            bail!("Split archive {} already exists. Choose another name.", final_path.display());
        }
        if let Err(err) = fs::rename(stage, final_path) {
            for f in &finalized {
                let _ = fs::remove_file(f);
            }
            for (s, _) in &staged_paths {
                let _ = fs::remove_file(s);
            }
            return Err(err).with_context(|| format!("saving {}", final_path.display()));
        }
        finalized.push(final_path.clone());
    }
    Ok(())
}

fn sorted_children(path: &Path) -> Result<Vec<PathBuf>> {
    let mut children: Vec<PathBuf> = fs::read_dir(path)?
        .filter_map(|entry| entry.ok().map(|e| e.path()))
        .collect();
    children.sort();
    Ok(children)
}

fn file_name_of(path: &Path) -> String {
    path.file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| "item".to_string())
}

const RAR_MOBILE_MEMORY_LIMIT: u64 = 256 * 1024 * 1024;

/// Runs `rars` parallel compression inside a thermally bounded Rayon pool so
/// sustained 50 GB+ mobile encodes never pin all 8 cores and trigger OS overheat kills.
fn run_rar_thermal_safe<T: Send>(level: i64, work: impl FnOnce() -> T + Send) -> T {
    let max_threads: usize = match level {
        0 => 2,
        1..=6 => compress_worker_threads().clamp(2, 4) as usize,
        _ => compress_worker_threads().clamp(2, 3) as usize,
    };
    match rayon::ThreadPoolBuilder::new().num_threads(max_threads).build() {
        Ok(pool) => pool.install(work),
        Err(_) => work(),
    }
}

fn rar_timestamp(modified: Option<std::time::SystemTime>) -> Option<rars::Timestamp> {
    modified
        .and_then(|t| rars::Timestamp::try_from(t).ok())
        .map(|t| rars::Timestamp::from_unix_seconds(t.unix_seconds()))
}

struct CronosRarProgress<'a> {
    stop: &'a AtomicBool,
    base_done: u64,
    total_bytes: u64,
    max_done: AtomicU64,
    current_name: Mutex<String>,
    on_progress: &'a (dyn Fn(u64, u64, &str) + Send + Sync),
}

impl<'a> CronosRarProgress<'a> {
    fn new(
        stop: &'a AtomicBool,
        base_done: u64,
        total_bytes: u64,
        on_progress: &'a (dyn Fn(u64, u64, &str) + Send + Sync),
    ) -> Self {
        Self {
            stop,
            base_done,
            total_bytes,
            max_done: AtomicU64::new(base_done),
            current_name: Mutex::new(String::new()),
            on_progress,
        }
    }

    fn current_label(&self) -> String {
        self.current_name
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default()
    }
}

impl rars::WriteProgress for CronosRarProgress<'_> {
    fn report(&self, event: rars::WriteProgressEvent<'_>) {
        match event {
            rars::WriteProgressEvent::EntryStarted { name, .. } => {
                let label = String::from_utf8_lossy(name).into_owned();
                if let Ok(mut guard) = self.current_name.lock() {
                    *guard = label.clone();
                }
                let done = self.max_done.load(Ordering::Relaxed);
                (self.on_progress)(done, self.total_bytes, &label);
            }
            rars::WriteProgressEvent::Advanced {
                completed_bytes,
                total_bytes,
                ..
            } => {
                let overall = self.base_done.saturating_add(completed_bytes);
                let denom = self.total_bytes.max(self.base_done.saturating_add(total_bytes));
                let capped = if denom > 0 { overall.min(denom) } else { overall };
                let prev = self.max_done.fetch_max(capped, Ordering::Relaxed);
                let done = prev.max(capped);
                let label = self.current_label();
                (self.on_progress)(done, denom, &label);
            }
            rars::WriteProgressEvent::BytesWritten { completed_bytes } => {
                if self.max_done.load(Ordering::Relaxed) <= self.base_done && self.total_bytes > 0 {
                    let done = self
                        .base_done
                        .saturating_add(completed_bytes)
                        .min(self.total_bytes);
                    let label = self.current_label();
                    (self.on_progress)(done, self.total_bytes, &label);
                }
            }
            _ => {}
        }
    }

    fn is_cancelled(&self) -> bool {
        self.stop.load(Ordering::Relaxed)
    }
}

#[allow(clippy::too_many_arguments)]
fn write_rar(
    output: &Path,
    inputs: &[String],
    level: i64,
    password: Option<&str>,
    split_bytes: u64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &(dyn Fn(u64, u64, &str) + Send + Sync),
) -> Result<(usize, u64)> {
    run_rar_thermal_safe(level, || {
        let mut builder = rars::Builder::new(rars::ArchiveVersion::Rar50);
        builder = match level {
            0 => builder.store(true),
            1..=2 => builder.compression_level(Some(1)),
            3..=6 => builder.compression_level(Some(3)),
            7..=9 => builder.compression_level(Some(4)),
            _ => builder.compression_level(Some(5)).solid(true),
        };

        if let Some(pwd) = password.filter(|p| !p.is_empty()) {
            builder = builder.password(Some(pwd.as_bytes().to_vec()));
        }

        if split_bytes > 0 {
            let vol_size = usize::try_from(split_bytes).map_err(|_| {
                anyhow::anyhow!("Split volume size is too large for 32-bit devices. Choose 2 GB or smaller.")
            })?;
            builder = builder.volume_size(Some(vol_size));
        }

        let mut count = 0usize;
        let mut bytes = 0u64;
        for input in inputs {
            let path = PathBuf::from(input);
            let name = file_name_of(&path);
            add_rar_path(&mut builder, &path, &name, &mut count, &mut bytes, stop)?;
        }

        if count == 0 {
            bail!("Nothing to compress.");
        }

        let mut resources = rars::WriterResources::default().with_memory_limit(RAR_MOBILE_MEMORY_LIMIT);
        if let Some(parent) = output.parent().filter(|p| !p.as_os_str().is_empty()) {
            resources = resources.with_temp_dir(parent);
        }

        let progress = CronosRarProgress::new(stop, 0, total_bytes, on_progress);
        let write_res = if split_bytes > 0 {
            builder
                .write_volumes_to_path(output, false, &resources, Some(&progress))
                .map(|_| ())
        } else {
            builder.write_to_path_with_resources(output, &resources, Some(&progress))
        };

        match write_res {
            Ok(()) => {
                on_progress(total_bytes, total_bytes, "");
                Ok((count, bytes))
            }
            Err(rars::Error::Cancelled) => bail!("Compression cancelled."),
            Err(err) => {
                if stop.load(Ordering::Relaxed) {
                    bail!("Compression cancelled.");
                }
                Err(anyhow::anyhow!("creating RAR5 archive: {err}"))
            }
        }
    })
}

fn add_rar_path(
    builder: &mut rars::Builder,
    path: &Path,
    name: &str,
    count: &mut usize,
    bytes: &mut u64,
    stop: &AtomicBool,
) -> Result<()> {
    check_stop(stop)?;
    let meta = fs::symlink_metadata(path).with_context(|| format!("reading {}", path.display()))?;
    if meta.file_type().is_symlink() {
        return Ok(());
    }
    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| rars::Timestamp::try_from(t).ok())
        .map(|t| rars::Timestamp::from_unix_seconds(t.unix_seconds()));
    let mode = rar_unix_mode(&meta);

    if meta.is_dir() {
        builder
            .add_directory(name.as_bytes().to_vec(), mtime, mode)
            .map_err(|e| anyhow::anyhow!("adding folder {name}: {e}"))?;
        *count += 1;
        for child in sorted_children(path)? {
            let child_name = file_name_of(&child);
            add_rar_path(builder, &child, &format!("{name}/{child_name}"), count, bytes, stop)?;
        }
    } else if meta.is_file() {
        builder
            .add_source(
                name.as_bytes().to_vec(),
                rars::EntrySource::from_path(path),
                mtime,
                mode,
            )
            .map_err(|e| anyhow::anyhow!("adding {name}: {e}"))?;
        *bytes = bytes.saturating_add(meta.len());
        *count += 1;
    }
    Ok(())
}

#[cfg(unix)]
fn rar_unix_mode(meta: &fs::Metadata) -> Option<u32> {
    use std::os::unix::fs::PermissionsExt;
    Some(meta.permissions().mode())
}

#[cfg(not(unix))]
fn rar_unix_mode(_meta: &fs::Metadata) -> Option<u32> {
    None
}

fn remove_sources(inputs: &[String]) {
    for input in inputs {
        let p = Path::new(input);
        if p.is_dir() {
            let _ = fs::remove_dir_all(p);
        } else if path_exists_or_symlink(p) {
            let _ = fs::remove_file(p);
        }
    }
}

fn remove_sources_safely(inputs: &[String], committed_output: &Path) {
    let canon_out = fs::canonicalize(committed_output).ok();
    for input in inputs {
        let p = Path::new(input);
        if let (Some(co), Ok(ci)) = (&canon_out, fs::canonicalize(p)) {
            if co == &ci || (ci.is_dir() && co.starts_with(&ci)) {
                continue;
            }
        }
        if p.is_dir() {
            let _ = fs::remove_dir_all(p);
        } else if path_exists_or_symlink(p) {
            let _ = fs::remove_file(p);
        }
    }
}

const RAR5_SIGNATURE: [u8; 8] = [0x52, 0x61, 0x72, 0x21, 0x1a, 0x07, 0x01, 0x00];
// Plain RAR5 Main Archive Header: CRC32(03 01 00 00) + [size=3, type=1, flags=0, archive_flags=0]
const RAR5_MAIN_HEADER: [u8; 8] = [0xc5, 0x1a, 0x33, 0x32, 0x03, 0x01, 0x00, 0x00];
// Plain RAR5 End-of-Archive Header: CRC32(03 05 00 00) + [size=3, type=5, flags=0, end_flags=0]
const RAR5_END_HEADER: [u8; 8] = [0x19, 0xb2, 0x3a, 0x35, 0x03, 0x05, 0x00, 0x00];
const RAR_SHRINK_BATCH_MAX_BYTES: u64 = 256 * 1024 * 1024;
const RAR_SHRINK_BATCH_MAX_FILES: usize = 256;
const RAR5_MAX_HEADER_BYTES: usize = 2 * 1024 * 1024;

struct RarEntryPlan {
    path: PathBuf,
    archive_name: String,
    size: u64,
    mtime: Option<std::time::SystemTime>,
    mode: Option<u32>,
}

/// Streams a non-solid RAR5 archive produced by `rars::Builder::write_to` directly onto an
/// existing `.rar` file, stripping only the leading `[RAR5 signature + HEAD_MAIN]` block so
/// every `HEAD_FILE` block and trailing `HEAD_END` land directly on disk with zero temp copy.
struct Rar5SpliceWriter<'a> {
    out: BufWriter<&'a mut File>,
    prefix_buf: Vec<u8>,
    prefix_done: bool,
    skip_remaining: u64,
}

impl<'a> Rar5SpliceWriter<'a> {
    fn new(file: &'a mut File) -> Self {
        Self {
            out: BufWriter::with_capacity(COMPRESS_WRITE_BUF, file),
            prefix_buf: Vec::with_capacity(64),
            prefix_done: false,
            skip_remaining: 0,
        }
    }

    fn finish(mut self) -> Result<()> {
        self.out.flush().context("flushing RAR5 shrink-in-place batch")?;
        if !self.prefix_done || self.skip_remaining > 0 {
            bail!("RAR5 batch ended before archive header completed.");
        }
        Ok(())
    }
}

impl Write for Rar5SpliceWriter<'_> {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        if buf.is_empty() {
            return Ok(0);
        }
        if self.prefix_done {
            if self.skip_remaining > 0 {
                let to_skip = (buf.len() as u64).min(self.skip_remaining) as usize;
                self.skip_remaining -= to_skip as u64;
                if to_skip < buf.len() {
                    self.out.write_all(&buf[to_skip..])?;
                }
            } else {
                self.out.write_all(buf)?;
            }
            return Ok(buf.len());
        }

        if self.prefix_buf.len().saturating_add(buf.len()) > 64 * 1024 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidData,
                "unexpected oversized RAR5 main header",
            ));
        }
        self.prefix_buf.extend_from_slice(buf);

        if let Some((hdr_end, data_size)) = parse_rar5_prefix_len(&self.prefix_buf)? {
            self.prefix_done = true;
            let tail = &self.prefix_buf[hdr_end..];
            let to_skip = (tail.len() as u64).min(data_size) as usize;
            self.skip_remaining = data_size - to_skip as u64;
            if to_skip < tail.len() {
                self.out.write_all(&tail[to_skip..])?;
            }
            self.prefix_buf.clear();
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        self.out.flush()
    }
}

fn read_vint_slice(buf: &[u8], pos: &mut usize) -> std::io::Result<Option<u64>> {
    let mut val = 0u64;
    let mut shift = 0u32;
    while *pos < buf.len() {
        let b = buf[*pos];
        *pos += 1;
        val |= u64::from(b & 0x7F) << shift;
        if (b & 0x80) == 0 {
            return Ok(Some(val));
        }
        shift += 7;
        if shift >= 64 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidData,
                "RAR5 vint overflow",
            ));
        }
    }
    Ok(None)
}

fn parse_rar5_prefix_len(buf: &[u8]) -> std::io::Result<Option<(usize, u64)>> {
    if buf.len() < 8 {
        return Ok(None);
    }
    if buf[..8] != RAR5_SIGNATURE {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "missing RAR5 signature in batch stream",
        ));
    }
    if buf.len() < 13 {
        return Ok(None);
    }
    let crc_stored = u32::from_le_bytes([buf[8], buf[9], buf[10], buf[11]]);
    let body_start = 12usize;
    let mut p = body_start;
    let Some(hdr_size_u64) = read_vint_slice(buf, &mut p)? else {
        return Ok(None);
    };
    let hdr_size = usize::try_from(hdr_size_u64).map_err(|_| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "RAR5 main header size overflow")
    })?;
    let hdr_end = p.checked_add(hdr_size).ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "RAR5 main header offset overflow")
    })?;
    if buf.len() < hdr_end {
        return Ok(None);
    }
    let crc_calc = crc32fast::hash(&buf[body_start..hdr_end]);
    if crc_calc != crc_stored {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "RAR5 main header CRC mismatch",
        ));
    }
    let mut fp = p;
    let htype = read_vint_slice(buf, &mut fp)?.ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "truncated RAR5 main header type")
    })?;
    let hflags = read_vint_slice(buf, &mut fp)?.ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "truncated RAR5 main header flags")
    })?;
    if htype != 1 {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            format!("expected RAR5 main header (type 1), found type {htype}"),
        ));
    }
    if (hflags & 0x0001) != 0 {
        let _ = read_vint_slice(buf, &mut fp)?;
    }
    let data_size = if (hflags & 0x0002) != 0 {
        read_vint_slice(buf, &mut fp)?.unwrap_or(0)
    } else {
        0
    };
    Ok(Some((hdr_end, data_size)))
}

fn read_vint_file(file: &mut File, crc_acc: &mut Vec<u8>) -> Result<u64> {
    let mut val = 0u64;
    let mut shift = 0u32;
    let mut byte = [0u8; 1];
    loop {
        file.read_exact(&mut byte)
            .context("reading RAR5 header field")?;
        let b = byte[0];
        crc_acc.push(b);
        val |= u64::from(b & 0x7F) << shift;
        if (b & 0x80) == 0 {
            return Ok(val);
        }
        shift += 7;
        if shift >= 64 {
            bail!("RAR5 header vint overflow while verifying batch.");
        }
    }
}

/// Walks every RAR5 block appended between `start` and `end`, verifying every header CRC32,
/// counting `HEAD_FILE` (type 2) entries, and returning `(file_blocks, endarc_offset)`.
fn verify_rar5_appended_blocks(file: &mut File, start: u64, end: u64) -> Result<(usize, u64)> {
    let mut pos = start;
    let mut file_blocks = 0usize;
    let mut endarc_offset: Option<u64> = None;

    while pos < end {
        file.seek(SeekFrom::Start(pos))
            .context("seeking RAR5 block for verification")?;
        let mut crc_bytes = [0u8; 4];
        file.read_exact(&mut crc_bytes)
            .context("reading RAR5 block CRC")?;
        let stored_crc = u32::from_le_bytes(crc_bytes);

        let mut crc_buf = Vec::with_capacity(64);
        let hdr_size_u64 = read_vint_file(file, &mut crc_buf)?;
        let hdr_size = usize::try_from(hdr_size_u64)
            .ok()
            .filter(|&s| s > 0 && s <= RAR5_MAX_HEADER_BYTES)
            .ok_or_else(|| anyhow::anyhow!("Invalid RAR5 header size ({hdr_size_u64}) during verification."))?;

        let vint_len = crc_buf.len();
        crc_buf.resize(vint_len + hdr_size, 0);
        file.read_exact(&mut crc_buf[vint_len..])
            .context("reading RAR5 header body")?;

        let calc_crc = crc32fast::hash(&crc_buf);
        if calc_crc != stored_crc {
            bail!("RAR5 header CRC verification failed at offset {pos}.");
        }

        let body = &crc_buf[vint_len..];
        let mut bp = 0usize;
        let htype = read_vint_slice(body, &mut bp)
            .context("parsing RAR5 block type")?
            .ok_or_else(|| anyhow::anyhow!("Truncated RAR5 block type at offset {pos}."))?;
        let hflags = read_vint_slice(body, &mut bp)
            .context("parsing RAR5 block flags")?
            .ok_or_else(|| anyhow::anyhow!("Truncated RAR5 block flags at offset {pos}."))?;
        if (hflags & 0x0001) != 0 {
            let _ = read_vint_slice(body, &mut bp).context("parsing RAR5 extra size")?;
        }
        let data_size = if (hflags & 0x0002) != 0 {
            read_vint_slice(body, &mut bp)
                .context("parsing RAR5 data size")?
                .ok_or_else(|| anyhow::anyhow!("Truncated RAR5 data size at offset {pos}."))?
        } else {
            0
        };

        let block_len = 4u64
            .checked_add(vint_len as u64)
            .and_then(|v| v.checked_add(hdr_size as u64))
            .and_then(|v| v.checked_add(data_size))
            .ok_or_else(|| anyhow::anyhow!("RAR5 block length overflow at offset {pos}."))?;
        let next_pos = pos
            .checked_add(block_len)
            .ok_or_else(|| anyhow::anyhow!("RAR5 archive offset overflow at offset {pos}."))?;
        if next_pos > end {
            bail!("RAR5 block at offset {pos} extends past archive end.");
        }

        if htype == 2 {
            file_blocks += 1;
        } else if htype == 5 {
            if next_pos != end {
                bail!("Unexpected trailing bytes after RAR5 end-of-archive header.");
            }
            endarc_offset = Some(pos);
            break;
        }
        pos = next_pos;
    }

    let endarc = endarc_offset.ok_or_else(|| anyhow::anyhow!("Missing RAR5 end-of-archive header after batch."))?;
    Ok((file_blocks, endarc))
}

/// Extracts the UTF-8 archive entry name from a RAR5 HEAD_FILE (type 2) header body
/// starting immediately after the `data_size` field (matching `hatchzip-core/src/archive/rar.rs:file5`).
fn parse_rar5_file_entry_name(body: &[u8], start: usize) -> Option<String> {
    let mut p = start;
    let file_flags = read_vint_slice(body, &mut p).ok()??;
    let _unpacked_size = read_vint_slice(body, &mut p).ok()??;
    let _attr = read_vint_slice(body, &mut p).ok()??;
    if (file_flags & 2) != 0 {
        p = p.checked_add(4)?;
    }
    if (file_flags & 4) != 0 {
        p = p.checked_add(4)?;
    }
    let _comp_info = read_vint_slice(body, &mut p).ok()??;
    let _host_os = read_vint_slice(body, &mut p).ok()??;
    let name_len = usize::try_from(read_vint_slice(body, &mut p).ok()??).ok()?;
    let end = p.checked_add(name_len)?;
    let raw = body.get(p..end)?;
    Some(String::from_utf8_lossy(raw).into_owned())
}

/// Scans an interrupted `.cronos-rar-packing` file from byte 0, verifying every header CRC-32
/// and block boundary. Stops cleanly before any truncated/corrupted trailing block or ENDARC,
/// returning `(last_committed_offset, committed_entry_names)`.
fn scan_committed_rar5_work_file(file: &mut File) -> Result<(u64, HashSet<String>)> {
    let file_len = file.metadata().context("reading interrupted RAR5 size")?.len();
    if file_len < (RAR5_SIGNATURE.len() + RAR5_MAIN_HEADER.len()) as u64 {
        bail!("Interrupted RAR5 file is too small to resume.");
    }
    file.seek(SeekFrom::Start(0))?;
    let mut sig = [0u8; 8];
    file.read_exact(&mut sig)?;
    if sig != RAR5_SIGNATURE {
        bail!("Interrupted file does not have a valid RAR5 signature.");
    }

    let mut pos = 8u64;
    let mut saw_main = false;
    let mut last_valid_end = 8u64;
    let mut committed_names = HashSet::new();

    while pos < file_len {
        if file_len - pos < 6 {
            break;
        }
        if file.seek(SeekFrom::Start(pos)).is_err() {
            break;
        }
        let mut crc_bytes = [0u8; 4];
        if file.read_exact(&mut crc_bytes).is_err() {
            break;
        }
        let stored_crc = u32::from_le_bytes(crc_bytes);

        let mut crc_buf = Vec::with_capacity(64);
        let Ok(hdr_size_u64) = read_vint_file(file, &mut crc_buf) else {
            break;
        };
        let Some(hdr_size) = usize::try_from(hdr_size_u64)
            .ok()
            .filter(|&s| s > 0 && s <= RAR5_MAX_HEADER_BYTES)
        else {
            break;
        };
        let vint_len = crc_buf.len();
        let header_total = 4u64
            .saturating_add(vint_len as u64)
            .saturating_add(hdr_size as u64);
        if pos.saturating_add(header_total) > file_len {
            break;
        }

        crc_buf.resize(vint_len + hdr_size, 0);
        if file.read_exact(&mut crc_buf[vint_len..]).is_err() {
            break;
        }
        if crc32fast::hash(&crc_buf) != stored_crc {
            break;
        }

        let body = &crc_buf[vint_len..];
        let mut bp = 0usize;
        let Ok(Some(htype)) = read_vint_slice(body, &mut bp) else {
            break;
        };
        let Ok(Some(hflags)) = read_vint_slice(body, &mut bp) else {
            break;
        };
        if (hflags & 0x0001) != 0 && read_vint_slice(body, &mut bp).ok().flatten().is_none() {
            break;
        }
        let data_size = if (hflags & 0x0002) != 0 {
            let Ok(Some(ds)) = read_vint_slice(body, &mut bp) else {
                break;
            };
            ds
        } else {
            0
        };

        let Some(next_pos) = pos
            .checked_add(header_total)
            .and_then(|v| v.checked_add(data_size))
        else {
            break;
        };
        if next_pos > file_len {
            break;
        }

        if !saw_main {
            if htype != 1 {
                bail!("Interrupted RAR5 file is missing its main header.");
            }
            saw_main = true;
            last_valid_end = next_pos;
            pos = next_pos;
            continue;
        }

        if htype == 5 {
            last_valid_end = pos;
            break;
        }

        if htype == 2 {
            if let Some(name) = parse_rar5_file_entry_name(body, bp) {
                committed_names.insert(name);
            }
        }
        last_valid_end = next_pos;
        pos = next_pos;
    }

    if !saw_main {
        bail!("Interrupted RAR5 file has a damaged main header.");
    }
    Ok((last_valid_end, committed_names))
}

fn collect_rar_entries(
    path: &Path,
    name: &str,
    dirs: &mut Vec<RarEntryPlan>,
    files: &mut Vec<RarEntryPlan>,
    skipped_any: &mut bool,
    stop: &AtomicBool,
) -> Result<()> {
    check_stop(stop)?;
    let meta = fs::symlink_metadata(path).with_context(|| format!("reading {}", path.display()))?;
    if meta.file_type().is_symlink() {
        *skipped_any = true;
        return Ok(());
    }
    let mtime = meta.modified().ok();
    let mode = rar_unix_mode(&meta);

    if meta.is_dir() {
        dirs.push(RarEntryPlan {
            path: path.to_path_buf(),
            archive_name: name.to_string(),
            size: 0,
            mtime,
            mode,
        });
        for child in sorted_children(path)? {
            let child_name = file_name_of(&child);
            collect_rar_entries(
                &child,
                &format!("{name}/{child_name}"),
                dirs,
                files,
                skipped_any,
                stop,
            )?;
        }
    } else if meta.is_file() {
        files.push(RarEntryPlan {
            path: path.to_path_buf(),
            archive_name: name.to_string(),
            size: meta.len(),
            mtime,
            mode,
        });
    } else {
        *skipped_any = true;
    }
    Ok(())
}

fn make_rar_batch_builder(level: i64, password: Option<&str>) -> rars::Builder {
    // Non-solid so every batch's RAR5 file blocks are 100% independent and self-contained.
    let mut builder = rars::Builder::new(rars::ArchiveVersion::Rar50).solid(false);
    builder = match level {
        0 => builder.store(true),
        1..=2 => builder.compression_level(Some(1)),
        3..=6 => builder.compression_level(Some(3)),
        7..=9 => builder.compression_level(Some(4)),
        _ => builder.compression_level(Some(5)),
    };
    if let Some(pwd) = password.filter(|p| !p.is_empty()) {
        builder = builder.password(Some(pwd.as_bytes().to_vec()));
    }
    builder
}

/// True crash-safe batched Shrink-in-Place RAR5 packing:
/// Packs files in 256 MiB batches (or 1 file at a time for larger files), streams RAR5 member
/// blocks directly into the growing archive with zero temporary copy, syncs & CRC32-verifies
/// every appended block, and removes only the verified batch's source files to free space on the fly.
fn pack_rar_in_place(
    output: &Path,
    inputs: &[String],
    level: i64,
    password: Option<&str>,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &(dyn Fn(u64, u64, &str) + Send + Sync),
) -> Result<(usize, u64)> {
    let mut dirs = Vec::new();
    let mut files = Vec::new();
    let mut skipped_any = false;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        collect_rar_entries(&path, &name, &mut dirs, &mut files, &mut skipped_any, stop)?;
    }

    let work_path = PathBuf::from(format!("{}.cronos-rar-packing", output.display()));
    let resuming_work = work_path.is_file();

    let total_entries = dirs.len() + files.len();
    if total_entries == 0 && !resuming_work {
        bail!("Nothing to compress.");
    }

    // Single-file (or directory-only) fresh archives cannot reclaim space mid-stream anyway; use direct path.
    if !resuming_work && files.len() <= 1 {
        let (count, bytes) = write_rar(
            output,
            inputs,
            level,
            password,
            0,
            total_bytes,
            stop,
            on_progress,
        )?;
        if !skipped_any {
            remove_sources(inputs);
        } else {
            for f in &files {
                let _ = fs::remove_file(&f.path);
            }
            for d in dirs.iter().rev() {
                let _ = fs::remove_dir(&d.path);
            }
        }
        return Ok((count, bytes));
    }

    let (mut work_file, mut committed_end, mut deleted_any, mut packed_entries, existing_names) =
        if resuming_work {
            let mut wf = OpenOptions::new()
                .read(true)
                .write(true)
                .open(&work_path)
                .with_context(|| format!("resuming {}", work_path.display()))?;
            let (valid_end, names) = scan_committed_rar5_work_file(&mut wf)?;
            wf.set_len(valid_end)?;
            wf.seek(SeekFrom::Start(valid_end))?;
            wf.write_all(&RAR5_END_HEADER)?;
            wf.sync_all()?;
            let count = names.len();
            (wf, valid_end, count > 0, count, names)
        } else {
            let mut wf = OpenOptions::new()
                .read(true)
                .write(true)
                .create_new(true)
                .open(&work_path)
                .with_context(|| format!("creating {}", work_path.display()))?;
            wf.write_all(&RAR5_SIGNATURE)?;
            wf.write_all(&RAR5_MAIN_HEADER)?;
            wf.write_all(&RAR5_END_HEADER)?;
            wf.sync_all()?;
            let start_end = (RAR5_SIGNATURE.len() + RAR5_MAIN_HEADER.len()) as u64;
            (wf, start_end, false, 0usize, HashSet::new())
        };

    // On resume, skip any directory or file already safely committed inside `.cronos-rar-packing`.
    let pending_dirs: Vec<&RarEntryPlan> = dirs
        .iter()
        .filter(|d| !existing_names.contains(&d.archive_name))
        .collect();
    let files: Vec<RarEntryPlan> = files
        .into_iter()
        .filter(|f| !existing_names.contains(&f.archive_name))
        .collect();
    let remaining_total_bytes: u64 = files.iter().map(|f| f.size).sum();
    let progress_total = if resuming_work {
        remaining_total_bytes.max(1)
    } else {
        total_bytes
    };
    let mut base_done = 0u64;
    let mut packed_bytes = 0u64;
    let temp_parent = output.parent().filter(|p| !p.as_os_str().is_empty());

    let run_result: Result<()> = (|| {
        // 1. Write directory entries up front (directories are only removed at the very end)
        if !pending_dirs.is_empty() {
            check_stop(stop)?;
            work_file.seek(SeekFrom::Start(committed_end))?;
            work_file.set_len(committed_end)?;
            {
                let mut resources = rars::WriterResources::default().with_memory_limit(RAR_MOBILE_MEMORY_LIMIT);
                if let Some(parent) = temp_parent {
                    resources = resources.with_temp_dir(parent);
                }
                let mut dir_builder = rars::Builder::new(rars::ArchiveVersion::Rar50)
                    .solid(false)
                    .store(true);
                for d in &pending_dirs {
                    dir_builder
                        .add_directory(d.archive_name.as_bytes().to_vec(), rar_timestamp(d.mtime), d.mode)
                        .map_err(|e| anyhow::anyhow!("adding folder {}: {e}", d.archive_name))?;
                }
                let progress = CronosRarProgress::new(stop, 0, progress_total, on_progress);
                let mut splice = Rar5SpliceWriter::new(&mut work_file);
                match dir_builder.write_to(&mut splice, &resources, Some(&progress)) {
                    Ok(()) => splice.finish()?,
                    Err(rars::Error::Cancelled) => bail!("Compression cancelled."),
                    Err(err) => {
                        if stop.load(Ordering::Relaxed) {
                            bail!("Compression cancelled.");
                        }
                        return Err(anyhow::anyhow!("writing RAR5 folders: {err}"));
                    }
                }
            }
            work_file.sync_all()?;
            let new_end = work_file.metadata()?.len();
            let (written_blocks, endarc_off) =
                verify_rar5_appended_blocks(&mut work_file, committed_end, new_end)?;
            if written_blocks != pending_dirs.len() {
                bail!(
                    "RAR5 folder verification mismatch (expected {}, wrote {}).",
                    pending_dirs.len(),
                    written_blocks
                );
            }
            committed_end = endarc_off;
            packed_entries += pending_dirs.len();
        }

        // 2. Pack regular files in bounded batches inside a thermally safe Rayon pool
        let mut cursor = 0usize;
        while cursor < files.len() {
            check_stop(stop)?;
            let batch_start = cursor;
            let mut batch_bytes = 0u64;
            while cursor < files.len() {
                let fsize = files[cursor].size;
                let count_in_batch = cursor - batch_start;
                if count_in_batch > 0
                    && (count_in_batch >= RAR_SHRINK_BATCH_MAX_FILES
                        || batch_bytes.saturating_add(fsize) > RAR_SHRINK_BATCH_MAX_BYTES)
                {
                    break;
                }
                batch_bytes = batch_bytes.saturating_add(fsize);
                cursor += 1;
                if batch_bytes >= RAR_SHRINK_BATCH_MAX_BYTES {
                    break;
                }
            }
            let batch = &files[batch_start..cursor];

            work_file.seek(SeekFrom::Start(committed_end))?;
            work_file.set_len(committed_end)?;
            run_rar_thermal_safe(level, || -> Result<()> {
                let mut resources = rars::WriterResources::default().with_memory_limit(RAR_MOBILE_MEMORY_LIMIT);
                if let Some(parent) = temp_parent {
                    resources = resources.with_temp_dir(parent);
                }
                let mut builder = make_rar_batch_builder(level, password);
                for item in batch {
                    builder
                        .add_source(
                            item.archive_name.as_bytes().to_vec(),
                            rars::EntrySource::from_path(&item.path),
                            rar_timestamp(item.mtime),
                            item.mode,
                        )
                        .map_err(|e| anyhow::anyhow!("adding {}: {e}", item.archive_name))?;
                }
                let progress = CronosRarProgress::new(stop, base_done, progress_total, on_progress);
                let mut splice = Rar5SpliceWriter::new(&mut work_file);
                match builder.write_to(&mut splice, &resources, Some(&progress)) {
                    Ok(()) => splice.finish(),
                    Err(rars::Error::Cancelled) => bail!("Compression cancelled."),
                    Err(err) => {
                        if stop.load(Ordering::Relaxed) {
                            bail!("Compression cancelled.");
                        }
                        Err(anyhow::anyhow!("creating RAR5 archive: {err}"))
                    }
                }
            })?;
            work_file.sync_all()?;

            let new_end = work_file.metadata()?.len();
            let (written_blocks, endarc_off) =
                verify_rar5_appended_blocks(&mut work_file, committed_end, new_end)?;
            if written_blocks != batch.len() {
                bail!(
                    "RAR5 batch verification mismatch (expected {}, wrote {}).",
                    batch.len(),
                    written_blocks
                );
            }
            committed_end = endarc_off;
            base_done = base_done.saturating_add(batch_bytes);
            packed_bytes = packed_bytes.saturating_add(batch_bytes);
            packed_entries += batch.len();
            if let Some(last) = batch.last() {
                on_progress(base_done.min(progress_total), progress_total, &last.archive_name);
            }

            // Verified & synced on disk — safe to free this batch's original files now!
            for item in batch {
                if fs::remove_file(&item.path).is_ok() {
                    deleted_any = true;
                }
            }
        }
        Ok(())
    })();

    if let Err(err) = run_result {
        // Restore a valid RAR5 ENDARC at the last verified checkpoint
        let _ = work_file.seek(SeekFrom::Start(committed_end));
        let _ = work_file.set_len(committed_end);
        let _ = work_file.write_all(&RAR5_END_HEADER);
        let _ = work_file.sync_all();
        drop(work_file);

        if !deleted_any {
            let _ = fs::remove_file(&work_path);
            return Err(err);
        }

        let saved_name = file_name_of(&work_path);
        bail!(
            "{err} Progress was safely saved in {saved_name}. Run RAR Compress again on this folder to resume, or tap {saved_name} to repair & extract back."
        );
    }

    drop(work_file);
    fs::rename(&work_path, output).with_context(|| format!("saving {}", output.display()))?;

    // Clean up now-empty source directories bottom-up (preserves anything skipped like symlinks)
    for d in dirs.iter().rev() {
        let _ = fs::remove_dir(&d.path);
    }
    if !skipped_any {
        for input in inputs {
            let p = Path::new(input);
            if p.is_dir() {
                let _ = fs::remove_dir_all(p);
            }
        }
    }

    on_progress(progress_total, progress_total, "");
    Ok((packed_entries, packed_bytes))
}

#[cfg(test)]
mod tests {
    use super::*;

    static PACK_FS_ENV_LOCK: Mutex<()> = Mutex::new(());
    static TEST_DIR_SEQ: AtomicUsize = AtomicUsize::new(1);

    struct PackFsEnvGuard {
        prev: Option<String>,
    }

    impl PackFsEnvGuard {
        fn set(val: &str) -> Self {
            let prev = std::env::var("HATCHZIP_PACK_FS").ok();
            std::env::set_var("HATCHZIP_PACK_FS", val);
            Self { prev }
        }
    }

    impl Drop for PackFsEnvGuard {
        fn drop(&mut self) {
            match &self.prev {
                Some(v) => std::env::set_var("HATCHZIP_PACK_FS", v),
                None => std::env::remove_var("HATCHZIP_PACK_FS"),
            }
        }
    }

    fn temp_test_dir(tag: &str) -> PathBuf {
        let seq = TEST_DIR_SEQ.fetch_add(1, Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!(
            "cronos-compress-test-{tag}-{}-{seq}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn base_cfg(output: &Path, inputs: Vec<String>, keep_sources: bool) -> CompressConfig {
        CompressConfig {
            output: output.to_string_lossy().into_owned(),
            inputs,
            store: false,
            format: "zip".to_string(),
            level: 6,
            password: None,
            split_bytes: 0,
            keep_sources,
            keep_free: 0,
            encryption: None,
            encrypt_headers: true,
        }
    }

    #[test]
    fn normal_zip_compression_preserves_sources_and_produces_verified_archive() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let root = temp_test_dir("normal-zip");
        let src = root.join("MyFolder");
        fs::create_dir_all(src.join("nested")).unwrap();
        fs::write(src.join("a.txt"), b"hello cronos").unwrap();
        fs::write(src.join("nested/b.bin"), b"binary-payload-12345").unwrap();

        let out = root.join("MyFolder.zip");
        let stop = AtomicBool::new(false);
        let (entries, bytes) = compress(
            base_cfg(&out, vec![src.to_string_lossy().into_owned()], true),
            &stop,
            &|_, _, _| {},
        )
        .unwrap();

        assert_eq!(entries, 4);
        assert_eq!(bytes, (b"hello cronos".len() + b"binary-payload-12345".len()) as u64);
        assert!(out.is_file());
        assert_eq!(fs::read(src.join("a.txt")).unwrap(), b"hello cronos");
        assert_eq!(fs::read(src.join("nested/b.bin")).unwrap(), b"binary-payload-12345");

        let mut z = zip::ZipArchive::new(File::open(&out).unwrap()).unwrap();
        assert_eq!(z.len(), 4);
        let mut buf = Vec::new();
        z.by_name("MyFolder/nested/b.bin")
            .unwrap()
            .read_to_end(&mut buf)
            .unwrap();
        assert_eq!(buf, b"binary-payload-12345");

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn fuse_filesystem_refusal_falls_back_cleanly_without_cli_error_and_preserves_integrity() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _env = PackFsEnvGuard::set("fuse");

        let root = temp_test_dir("fuse-fallback");
        let src = root.join("FuseDir");
        fs::create_dir_all(src.join("sub")).unwrap();
        fs::write(src.join("one.txt"), b"fuse-data-one").unwrap();
        fs::write(src.join("sub/two.txt"), b"fuse-data-two").unwrap();

        assert!(!supports_zip_in_place(&src, &root));

        let out_keep = root.join("keep.zip");
        let stop = AtomicBool::new(false);
        let (entries, _) = compress(
            base_cfg(&out_keep, vec![src.to_string_lossy().into_owned()], true),
            &stop,
            &|_, _, _| {},
        )
        .unwrap();
        assert_eq!(entries, 4);
        assert!(out_keep.is_file());
        assert!(src.join("one.txt").is_file());
        assert!(src.join("sub/two.txt").is_file());

        let out_move = root.join("packed.zip");
        let (entries2, _) = compress(
            base_cfg(&out_move, vec![src.to_string_lossy().into_owned()], false),
            &stop,
            &|_, _, _| {},
        )
        .unwrap();
        assert_eq!(entries2, 4);
        assert!(out_move.is_file());
        assert!(!src.exists(), "sources should be removed only after verified commit");

        let mut z = zip::ZipArchive::new(File::open(&out_move).unwrap()).unwrap();
        assert_eq!(z.len(), 4);
        let mut content = String::new();
        z.by_name("FuseDir/sub/two.txt")
            .unwrap()
            .read_to_string(&mut content)
            .unwrap();
        assert_eq!(content, "fuse-data-two");

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn exfat_and_network_refusals_also_fall_back_safely_on_zip() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        for fs_kind in ["exfat", "network"] {
            let _env = PackFsEnvGuard::set(fs_kind);
            let root = temp_test_dir(fs_kind);
            let src = root.join("Folder");
            fs::create_dir_all(&src).unwrap();
            fs::write(src.join("data.txt"), b"important-payload").unwrap();

            assert!(!supports_zip_in_place(&src, &root));
            let out = root.join("archive.zip");
            let stop = AtomicBool::new(false);
            compress(
                base_cfg(&out, vec![src.to_string_lossy().into_owned()], false),
                &stop,
                &|_, _, _| {},
            )
            .unwrap();
            assert!(out.is_file());
            assert!(!src.exists());
            let mut z = zip::ZipArchive::new(File::open(&out).unwrap()).unwrap();
            let mut got = Vec::new();
            z.by_name("Folder/data.txt").unwrap().read_to_end(&mut got).unwrap();
            assert_eq!(got, b"important-payload");
            let _ = fs::remove_dir_all(&root);
        }
    }

    #[test]
    fn cancellation_preserves_sources_and_cleans_stage_file() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _env = PackFsEnvGuard::set("fuse");
        let root = temp_test_dir("cancel");
        let src = root.join("KeepMe");
        fs::create_dir_all(&src).unwrap();
        fs::write(src.join("file.bin"), vec![42u8; 128 * 1024]).unwrap();

        for keep_sources in [true, false] {
            let out = root.join(if keep_sources { "c1.zip" } else { "c2.zip" });
            let stop = AtomicBool::new(true);
            let err = compress(
                base_cfg(&out, vec![src.to_string_lossy().into_owned()], keep_sources),
                &stop,
                &|_, _, _| {},
            )
            .err()
            .unwrap();
            assert!(err.to_string().contains("cancelled"), "{err:#}");
            assert!(!out.exists());
            assert!(src.join("file.bin").is_file());
            let leftover = fs::read_dir(&root)
                .unwrap()
                .flatten()
                .any(|e| e.file_name().to_string_lossy().ends_with(".part"));
            assert!(!leftover, "staging .part file must be removed on cancel");
        }

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn verify_staged_zip_rejects_corrupted_payload_and_entry_mismatch() {
        let root = temp_test_dir("verify-corrupt");
        let src = root.join("Data");
        fs::create_dir_all(&src).unwrap();
        let payload = b"integrity-check-payload-abcdef0123456789";
        fs::write(src.join("doc.txt"), payload).unwrap();

        let out = root.join("out.zip");
        let (stage, stage_file) = create_unique_stage_file(&out).unwrap();
        let stop = AtomicBool::new(false);
        let (_, _, expected) = write_zip(
            stage_file,
            &[src.to_string_lossy().into_owned()],
            0,
            None,
            None,
            payload.len() as u64,
            &stop,
            &|_, _, _| {},
        )
        .unwrap();

        assert!(verify_staged_zip(&stage, &expected, None, &stop).is_ok());

        let mut raw = fs::read(&stage).unwrap();
        let needle = b"integrity-check-payload";
        let pos = raw
            .windows(needle.len())
            .position(|w| w == needle)
            .expect("stored payload should appear in ZIP");
        raw[pos] ^= 0xFF;
        fs::write(&stage, &raw).unwrap();

        let err = verify_staged_zip(&stage, &expected, None, &stop)
            .err()
            .expect("corrupted ZIP must fail verification");
        assert!(err.to_string().contains("ZIP verification failed"), "{err:#}");
        assert_eq!(fs::read(src.join("doc.txt")).unwrap(), payload);

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn destination_conflict_never_overwrites_existing_archive_and_preserves_sources() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _env = PackFsEnvGuard::set("fuse");
        let root = temp_test_dir("dest-conflict");
        let src = root.join("Folder");
        fs::create_dir_all(&src).unwrap();
        fs::write(src.join("keep.txt"), b"original-source").unwrap();

        let existing = root.join("Folder.zip");
        fs::write(&existing, b"EXISTING-VALID-ARCHIVE").unwrap();

        let stop = AtomicBool::new(false);
        let err = compress(
            base_cfg(&existing, vec![src.to_string_lossy().into_owned()], false),
            &stop,
            &|_, _, _| {},
        )
        .err()
        .expect("must refuse overwriting existing destination");
        assert!(err.to_string().contains("already exists"), "{err:#}");
        assert_eq!(fs::read(&existing).unwrap(), b"EXISTING-VALID-ARCHIVE");
        assert_eq!(fs::read(src.join("keep.txt")).unwrap(), b"original-source");

        let (stage, mut sf) = create_unique_stage_file(&existing).unwrap();
        sf.write_all(b"NEW-STAGED").unwrap();
        drop(sf);
        let commit_err = commit_staged_file(&stage, &existing, &stop)
            .err()
            .expect("commit must never clobber existing file");
        assert!(commit_err.to_string().contains("already exists"), "{commit_err:#}");
        assert_eq!(fs::read(&existing).unwrap(), b"EXISTING-VALID-ARCHIVE");
        let _ = fs::remove_file(&stage);

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn encrypted_zip_passes_full_decrypt_verification_and_preserves_sources() {
        let _lock = PACK_FS_ENV_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let root = temp_test_dir("encrypted-zip");
        let src = root.join("Secret");
        fs::create_dir_all(&src).unwrap();
        fs::write(src.join("note.txt"), b"top-secret-data").unwrap();

        let out = root.join("Secret.zip");
        let mut cfg = base_cfg(&out, vec![src.to_string_lossy().into_owned()], true);
        cfg.password = Some("s3cr3t!".to_string());
        cfg.encryption = Some("aes256".to_string());
        let stop = AtomicBool::new(false);
        let (entries, _) = compress(cfg, &stop, &|_, _, _| {}).unwrap();
        assert_eq!(entries, 2);
        assert!(out.is_file());
        assert_eq!(fs::read(src.join("note.txt")).unwrap(), b"top-secret-data");

        let _ = fs::remove_dir_all(&root);
    }
}
