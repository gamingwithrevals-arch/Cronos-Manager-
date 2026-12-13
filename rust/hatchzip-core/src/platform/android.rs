use std::fs::{self, File};
use std::io;
use std::os::fd::AsRawFd;
use std::path::{Path, PathBuf};
use std::sync::OnceLock;

pub use super::unix::{
    allocated_bytes, create_new_no_follow, create_symlink, device, is_locked,
    link_count, local_parts, local_time, name_problem, open_existing_no_follow,
    open_folder_no_follow, open_read_no_follow, path_len, same_filesystem, set_len_now, sync_dir,
    unlock_folder, zip_link_target, zip_mode,
};

pub const MAX_PATH_LEN: usize = 4095 - ".hatchzip-part".len();
/// Flush once per committed batch via `syncfs` instead of fsyncing every small
/// file across Android FUSE. Uncommitted batches replay cleanly on resume.
pub const SYNC_EACH_FILE: bool = false;
pub const NORMALIZES_NAMES: bool = false;

/// Android external/shared storage (`/storage/emulated/0`) uses FUSE/sdcardfs
/// which ignores POSIX permission bits; skipping `fchmod` removes a full FUSE
/// round-trip per extracted file.
pub fn apply_mode(_file: &File, _mode: Option<u32>) -> io::Result<()> {
    Ok(())
}

pub fn open_exclusive(path: &Path) -> io::Result<File> {
    let file = fs::OpenOptions::new().read(true).write(true).open(path)?;
    match file.try_lock() {
        Ok(()) => Ok(file),
        Err(fs::TryLockError::WouldBlock) => Err(io::ErrorKind::WouldBlock.into()),
        Err(fs::TryLockError::Error(e))
            if matches!(
                e.raw_os_error(),
                Some(libc::ENOSYS | libc::EOPNOTSUPP | libc::EINVAL)
            ) || e.kind() == io::ErrorKind::Unsupported =>
        {
            Ok(file)
        }
        Err(fs::TryLockError::Error(e)) => Err(e),
    }
}

pub fn rename_no_replace(from: &Path, to: &Path) -> io::Result<()> {
    super::unix::rename_no_replace_fallback(from, to)
}

pub fn special_file(_path: &Path, _meta: &fs::Metadata) -> Option<&'static str> {
    None
}

type SyncfsFn = unsafe extern "C" fn(libc::c_int) -> libc::c_int;

fn resolve_syncfs() -> Option<SyncfsFn> {
    static FN: OnceLock<Option<SyncfsFn>> = OnceLock::new();
    *FN.get_or_init(|| {
        // Bionic exports `syncfs` from API 28+, while we link against API 26.
        // Looking it up dynamically avoids an API-26 link failure while using
        // real `syncfs` on every Android 9+ device.
        let ptr = unsafe { libc::dlsym(libc::RTLD_DEFAULT, c"syncfs".as_ptr()) };
        if ptr.is_null() {
            None
        } else {
            Some(unsafe { std::mem::transmute::<*mut libc::c_void, SyncfsFn>(ptr) })
        }
    })
}

pub fn sync_batch(output: &Path) -> io::Result<()> {
    let f = File::open(output)?;
    if let Some(syncfs) = resolve_syncfs() {
        if unsafe { syncfs(f.as_raw_fd()) } == 0 {
            return Ok(());
        }
        let e = io::Error::last_os_error();
        match e.raw_os_error() {
            Some(libc::ENOSYS | libc::EPERM | libc::EACCES | libc::EINVAL | libc::EOPNOTSUPP) => {}
            _ => return Err(e),
        }
    }
    f.sync_all()
}

pub fn punch_hole(file: &File, offset: u64, len: u64) -> io::Result<bool> {
    if len == 0 {
        return Ok(true);
    }
    let (Ok(off), Ok(len)) = (i64::try_from(offset), i64::try_from(len)) else {
        return Err(io::ErrorKind::InvalidInput.into());
    };
    loop {
        let mode = libc::FALLOC_FL_PUNCH_HOLE | libc::FALLOC_FL_KEEP_SIZE;
        if unsafe { libc::fallocate64(file.as_raw_fd(), mode, off, len) } == 0 {
            return Ok(true);
        }
        let e = io::Error::last_os_error();
        match e.raw_os_error() {
            Some(libc::EINTR) => continue,
            Some(libc::EOPNOTSUPP | libc::ENOSYS | libc::EINVAL) => return Ok(false),
            _ => return Err(e),
        }
    }
}

const BTRFS_MAGIC: i64 = 0x9123_683E;
const ZFS_MAGIC: i64 = 0x2FC1_2FC1;
const MSDOS_MAGIC: u32 = 0x4D44;
const EXFAT_MAGIC: u32 = 0x2011_BAB0;

fn filesystem(dir: &Path) -> Option<(i64, u64)> {
    let f = File::open(dir).ok()?;
    let mut st: libc::statfs = unsafe { std::mem::zeroed() };
    if unsafe { libc::fstatfs(f.as_raw_fd(), &mut st) } != 0 {
        return None;
    }
    Some((st.f_type as i64, st.f_bsize as u64))
}

pub fn punch_margin(dir: &Path) -> u64 {
    match filesystem(dir) {
        Some((BTRFS_MAGIC, _)) => 128 << 20,
        Some((ZFS_MAGIC, _)) => 16 << 20,
        Some((_, block)) => block.max(256 << 10),
        None => 128 << 20,
    }
}

pub fn punch_overlap(dir: &Path) -> u64 {
    match filesystem(dir) {
        Some((ZFS_MAGIC, _)) => punch_margin(dir),
        Some((_, block)) => block.max(4096),
        None => 64 << 10,
    }
}

pub fn case_sensitive(_dir: &Path) -> bool {
    false
}

pub fn ignores_case(dir: &Path) -> bool {
    let s = dir.to_string_lossy();
    if s.starts_with("/storage/") || s.starts_with("/sdcard") {
        return true;
    }
    matches!(
        filesystem(dir).map(|(fs, _)| fs as u32),
        Some(MSDOS_MAGIC | EXFAT_MAGIC)
    )
}

pub fn system_folders() -> Vec<PathBuf> {
    [
        "/", "/apex", "/bin", "/dev", "/etc", "/odm", "/oem", "/proc", "/product", "/sbin",
        "/sys", "/system", "/system_ext", "/vendor",
    ]
    .into_iter()
    .map(PathBuf::from)
    .collect()
}

#[cfg(feature = "rar")]
pub struct RarName(std::ffi::CString);

#[cfg(feature = "rar")]
impl RarName {
    pub fn new(path: &Path) -> io::Result<Self> {
        use std::os::unix::ffi::OsStrExt;
        std::ffi::CString::new(path.as_os_str().as_bytes())
            .map(Self)
            .map_err(|_| io::ErrorKind::InvalidInput.into())
    }

    pub fn open_data(&self, mode: std::ffi::c_uint) -> unrar_ng_sys::OpenArchiveDataEx {
        unrar_ng_sys::OpenArchiveDataEx::new(self.0.as_ptr(), mode)
    }
}
