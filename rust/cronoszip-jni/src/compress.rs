//! Builds ZIP, 7Z, RAR (RAR5), TAR, and TAR.GZ archives from files and folders with compression
//! levels, optional AES-256 encryption, and optional multi-volume splitting.

use std::fs::{self, File, OpenOptions};
use std::io::{BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Mutex;

use anyhow::{bail, Context, Result};
use flate2::write::GzEncoder;
use flate2::Compression;
use serde::Deserialize;
use sevenz_rust2::{ArchiveEntry, ArchiveWriter};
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

/// Returns (entries written, uncompressed bytes).
pub fn compress(
    cfg: CompressConfig,
    stop: &AtomicBool,
    on_progress: &(dyn Fn(u64, u64, &str) + Send + Sync),
) -> Result<(usize, u64)> {
    if cfg.inputs.is_empty() {
        bail!("Nothing to compress.");
    }
    let output = PathBuf::from(&cfg.output);
    let fmt = cfg.format.trim().to_ascii_lowercase();
    let effective_level = if cfg.store { 0 } else { cfg.level.clamp(0, 10) };
    let has_password = cfg.password.as_deref().is_some_and(|p| !p.is_empty());

    // True HatchZip 0.2.0 shrink-in-place ZIP packing for a single folder (journaled, resumable)
    if !cfg.keep_sources
        && (fmt.is_empty() || fmt == "zip")
        && !has_password
        && cfg.split_bytes == 0
        && cfg.inputs.len() == 1
        && Path::new(&cfg.inputs[0]).is_dir()
    {
        return pack_in_place(Path::new(&cfg.inputs[0]), &output, effective_level, cfg.keep_free, stop, on_progress);
    }

    if fmt == "rar" {
        if cfg.split_bytes == 0 && output.exists() {
            bail!("A file named {} already exists. Choose another name.", output.display());
        }
        let total_bytes = calc_total_bytes(&cfg.inputs);
        on_progress(0, total_bytes, "");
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
        if !cfg.keep_sources {
            remove_sources(&cfg.inputs);
        }
        return Ok((count, bytes));
    }

    if output.exists() {
        bail!("A file named {} already exists. Choose another name.", output.display());
    }
    if cfg.split_bytes > 0 {
        let first_part = PathBuf::from(format!("{}.001", cfg.output));
        if first_part.exists() {
            bail!("Split archive {} already exists. Choose another name.", first_part.display());
        }
    }

    let part = PathBuf::from(format!("{}.part", cfg.output));

    let total_bytes = calc_total_bytes(&cfg.inputs);
    on_progress(0, total_bytes, "");
    let res = match fmt.as_str() {
        "7z" => write_7z(&part, &cfg.inputs, effective_level, total_bytes, stop, on_progress),
        "tar" => write_tar(&part, &cfg.inputs, total_bytes, stop, on_progress),
        "tgz" | "tar.gz" => write_targz(&part, &cfg.inputs, effective_level.clamp(0, 9) as u32, total_bytes, stop, on_progress),
        _ => write_zip(&part, &cfg.inputs, effective_level, cfg.password.as_deref(), total_bytes, stop, on_progress),
    };

    let (count, bytes) = match res {
        Ok(stats) => stats,
        Err(err) => {
            let _ = fs::remove_file(&part);
            return Err(err);
        }
    };

    if cfg.split_bytes > 0 {
        if let Err(err) = split_into_volumes(&part, &cfg.output, cfg.split_bytes, stop) {
            let _ = fs::remove_file(&part);
            return Err(err);
        }
        let _ = fs::remove_file(&part);
    } else if let Err(err) = fs::rename(&part, &output) {
        let _ = fs::remove_file(&part);
        return Err(err).with_context(|| format!("saving {}", output.display()));
    }

    if !cfg.keep_sources {
        remove_sources(&cfg.inputs);
    }

    Ok((count, bytes))
}

fn pack_in_place(
    source: &Path,
    archive: &Path,
    level: i64,
    keep_free: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let method = if level <= 0 {
        hatchzip_core::pack::Method::Store
    } else {
        hatchzip_core::pack::Method::Deflate(level.clamp(1, 9) as u32)
    };
    let opts = hatchzip_core::pack::remove::Options {
        method,
        keep_free,
        keep_hard_links: true,
        drop_metadata: true,
        allow_sparse: true,
    };
    let plan = hatchzip_core::pack::remove::plan(source, archive, &opts)?;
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
            Ok((entries, report.size))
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

fn write_7z(
    part: &Path,
    inputs: &[String],
    level: i64,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let mut writer = ArchiveWriter::create(part)
        .map_err(|e| anyhow::anyhow!("creating {}: {e}", part.display()))?;
    let lzma_level: u32 = match level {
        0 => 0,
        1..=2 => 1,
        3..=6 => 5,
        7..=9 => 7,
        _ => 9, // Extreme: LZMA2 Ultra level 9
    };
    writer.set_content_methods(vec![
        sevenz_rust2::encoder_options::Lzma2Options::from_level(lzma_level).into(),
    ]);
    let mut count = 0usize;
    let mut bytes = 0u64;
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_7z_path(&mut writer, &path, &name, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    writer
        .finish()
        .map_err(|e| anyhow::anyhow!("finishing 7Z archive: {e}"))?;
    Ok((count, bytes))
}

#[allow(clippy::too_many_arguments)]
fn add_7z_path(
    writer: &mut ArchiveWriter<File>,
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
        writer
            .push_archive_entry(entry, Some(source))
            .map_err(|e| anyhow::anyhow!("adding {name}: {e}"))?;
        *bytes += meta.len();
        *count += 1;
        on_progress(*bytes, total_bytes, name);
    }
    Ok(())
}

const COMPRESS_WRITE_BUF: usize = 1024 * 1024;
const COMPRESS_COPY_BUF: usize = 512 * 1024;

#[allow(clippy::too_many_arguments)]
fn copy_buffered<R: Read, W: Write>(
    reader: &mut R,
    writer: &mut W,
    buf: &mut [u8],
    bytes: &mut u64,
    total_bytes: u64,
    name: &str,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<()> {
    loop {
        check_stop(stop)?;
        let n = reader.read(buf)?;
        if n == 0 {
            return Ok(());
        }
        writer.write_all(&buf[..n])?;
        *bytes = bytes.saturating_add(n as u64);
        on_progress(*bytes, total_bytes, name);
    }
}

fn write_zip(
    part: &Path,
    inputs: &[String],
    level: i64,
    password: Option<&str>,
    total_bytes: u64,
    stop: &AtomicBool,
    on_progress: &dyn Fn(u64, u64, &str),
) -> Result<(usize, u64)> {
    let file = File::create(part).with_context(|| format!("creating {}", part.display()))?;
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
    for input in inputs {
        let path = PathBuf::from(input);
        let name = file_name_of(&path);
        add_zip_path(&mut writer, &path, &name, method, zip_level, pwd, &mut buf, &mut count, &mut bytes, total_bytes, stop, on_progress)?;
    }
    let mut buffered = writer.finish().context("finishing ZIP archive")?;
    buffered.flush().context("flushing ZIP archive")?;
    Ok((count, bytes))
}

#[allow(clippy::too_many_arguments)]
fn add_zip_path<W: Write + std::io::Seek>(
    writer: &mut ZipWriter<W>,
    path: &Path,
    name: &str,
    method: CompressionMethod,
    level: i64,
    password: Option<&str>,
    buf: &mut [u8],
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

    let mut base_options = SimpleFileOptions::default()
        .compression_method(method)
        .large_file(true);
    if level > 0 {
        base_options = base_options.compression_level(Some(level));
    }

    if meta.is_dir() {
        writer
            .add_directory(format!("{name}/"), base_options)
            .with_context(|| format!("adding folder {name}"))?;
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
                buf,
                count,
                bytes,
                total_bytes,
                stop,
                on_progress,
            )?;
        }
    } else if meta.is_file() {
        if let Some(pwd) = password {
            let encrypted = base_options.with_aes_encryption(AesMode::Aes256, pwd);
            writer
                .start_file(name, encrypted)
                .with_context(|| format!("adding {name}"))?;
        } else {
            writer
                .start_file(name, base_options)
                .with_context(|| format!("adding {name}"))?;
        }
        let mut source = File::open(path).with_context(|| format!("opening {}", path.display()))?;
        copy_buffered(&mut source, writer, buf, bytes, total_bytes, name, stop, on_progress)?;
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
        builder
            .append_path_with_name(path, name)
            .with_context(|| format!("adding {name}"))?;
        *bytes += meta.len();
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
                        vol_file = Some(f);
                        vol_file.as_mut().unwrap()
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

struct CronosRarProgress<'a> {
    stop: &'a AtomicBool,
    total_bytes: u64,
    max_done: AtomicU64,
    current_name: Mutex<String>,
    on_progress: &'a (dyn Fn(u64, u64, &str) + Send + Sync),
}

impl<'a> CronosRarProgress<'a> {
    fn new(
        stop: &'a AtomicBool,
        total_bytes: u64,
        on_progress: &'a (dyn Fn(u64, u64, &str) + Send + Sync),
    ) -> Self {
        Self {
            stop,
            total_bytes,
            max_done: AtomicU64::new(0),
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
                let denom = self.total_bytes.max(total_bytes);
                let capped = if denom > 0 {
                    completed_bytes.min(denom)
                } else {
                    completed_bytes
                };
                let prev = self.max_done.fetch_max(capped, Ordering::Relaxed);
                let done = prev.max(capped);
                let label = self.current_label();
                (self.on_progress)(done, denom, &label);
            }
            rars::WriteProgressEvent::BytesWritten { completed_bytes } => {
                if self.max_done.load(Ordering::Relaxed) == 0 && self.total_bytes > 0 {
                    let done = completed_bytes.min(self.total_bytes);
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

    let progress = CronosRarProgress::new(stop, total_bytes, on_progress);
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
        } else if p.exists() {
            let _ = fs::remove_file(p);
        }
    }
}
