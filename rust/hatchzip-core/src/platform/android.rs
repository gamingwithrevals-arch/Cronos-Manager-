use std::fs::{self, File};
use std::io;
use std::os::fd::AsRawFd;
use std::path::{Path, PathBuf};

pub use super::unix::{
    allocated_bytes, apply_mode, create_new_no_follow, create_symlink, device, is_locked,
    link_count, local_parts, local_time, name_problem, open_existing_no_follow,
    open_folder_no_follow, open_read_no_follow, path_len, same_filesystem, set_len_now, sync_dir,
    unlock_folder, zip_link_target, zip_mode,
};

pub const MAX_PATH_LEN: usize = 4095 - ".hatchzip-part".len();
pub const SYNC_EACH_FILE: bool = true;
pub const NORMALIZES_NAMES: bool = false;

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

pub fn sync_batch(output: &Path) -> io::Result<()> {
    File::open(output)?.sync_all()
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
