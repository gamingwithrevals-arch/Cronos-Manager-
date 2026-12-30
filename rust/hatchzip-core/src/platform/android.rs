//! Android. The kernel is Linux, so everything not here comes from
//! `linux.rs`; what is here is what bionic or Android's storage does
//! differently.

use std::fs::File;
use std::io;
use std::os::fd::AsRawFd;
use std::path::Path;

pub use super::linux::*;

/// Opens the archive for writing and makes sure no other HatchZip run has it.
/// The lock is advisory, so it never gets in the way of our own readers.
/// The standard library's `File::try_lock` is unsupported on Android, so
/// this asks for the same `flock` itself. Shared storage (`/sdcard`) has
/// no locks and answers `ENOSYS`, so there the lock is taken on a file in
/// the state folder named after the archive's device and inode. That stops
/// two runs on the archive that share a state folder; the app and the command
/// line keep theirs in different folders, so it doesn't stop one of each.
pub fn open_exclusive(path: &Path) -> io::Result<super::Exclusive> {
    let file = std::fs::OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)?;
    hold_exclusive(file)
}

/// [`open_exclusive`] on an archive the caller already opened, such as a
/// document picked through the system picker: `flock` where the storage has
/// it, the stand-in lock in the state folder where it answers `ENOSYS`.
pub fn hold_exclusive(file: File) -> io::Result<super::Exclusive> {
    super::unix::refuse_append(&file)?;
    match lock(&file) {
        // A caller's copy of the descriptor shares this lock and may
        // outlive the run.
        Ok(()) => Ok(super::Exclusive::from(file).released_by(super::unix::unlock)),
        // The stand-in is a file of its own, closed with the run.
        Err(e) if matches!(e.raw_os_error(), Some(libc::ENOSYS | libc::EOPNOTSUPP)) => {
            let stand_in = lock_in_state_dir(&file)?;
            Ok(super::Exclusive::new(file, Some(stand_in)))
        }
        Err(e) => Err(e),
    }
}

/// `flock` without waiting; `WouldBlock` when another run holds it.
fn lock(file: &File) -> io::Result<()> {
    loop {
        // SAFETY: the descriptor is open for as long as `file` is.
        if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0 {
            return Ok(());
        }
        let e = io::Error::last_os_error();
        return match e.raw_os_error() {
            Some(libc::EINTR) => continue,
            Some(libc::EWOULDBLOCK) => Err(io::ErrorKind::WouldBlock.into()),
            _ => Err(e),
        };
    }
}

pub use super::unix::android_name_problem as name_problem;

/// Shared storage refuses names other systems take, so an entry with one is
/// extracted under a name it takes ([`crate::renames::Renames`]).
pub fn safe_name(name: &str, n: u32) -> Option<String> {
    Some(super::unix::android_safe_name(name, n))
}

/// Never known to keep apart names that differ only in case. Samsung's
/// `Download` folder treats `a.txt` and `A.TXT` as one file, and the FUSE
/// layer in front of shared storage hides the casefold flag `linux.rs` reads.
/// Deciding by path (`/storage/emulated`, a FUSE mount) was left out: SD cards
/// and USB drives mount elsewhere and may fold case too, and only the app's
/// private folder is known to keep it, which costs nothing to give up, since
/// all it loses is an archive whose names differ only in case, refused before
/// anything is touched instead of extracted.
///
/// `ignores_case` stays as `linux.rs` has it (unknown, so no): it decides
/// whether two archive paths are one record, and on a phone whose `Download`
/// keeps case, `a.zip` and `A.zip` are two archives.
pub fn case_sensitive(_dir: &Path) -> bool {
    false
}

/// Whether `file` is on the file system `path` is on. A document picked
/// through the system picker comes opened on the file system under shared
/// storage (`/data/media`), while the output path goes through the FUSE
/// mount over it (`/storage/emulated`), so their device numbers differ on
/// one and the same disk, and nothing cut from the archive would count as
/// freed for the output. Where they differ, the file is looked up again on
/// that mount by the path its descriptor names
/// ([`super::unix::android_fuse_path`]): when that is a file with the
/// descriptor's inode number (the FUSE daemon passes them through) and is on
/// the device of `path`, both are on that one mount and so on the one volume
/// behind it. An SD card or USB drive is a mount of its own, with its own
/// device number. The length is not compared: the daemon keeps a file's
/// attributes for as long as it likes, and a cut made through the descriptor
/// leaves the old length showing on the mount. FUSE gives no `f_fsid` to
/// compare instead: it is 0 on every mount.
pub fn file_on_filesystem_of(file: &File, path: &Path) -> bool {
    use std::os::unix::fs::MetadataExt;
    if super::unix::file_on_filesystem_of(file, path) {
        return true;
    }
    let (Ok(held), Ok(out)) = (file.metadata(), std::fs::metadata(path)) else {
        return false;
    };
    let named = std::fs::read_link(format!("/proc/self/fd/{}", file.as_raw_fd()));
    let Some(on_mount) = named.ok().and_then(|p| super::unix::android_fuse_path(&p)) else {
        return false;
    };
    std::fs::metadata(on_mount).is_ok_and(|m| {
        m.is_file() && held.is_file() && m.ino() == held.ino() && m.dev() == out.dev()
    })
}

/// Shared storage is a FUSE file system that refuses symbolic links, and
/// they are made last, after the archive is gone, so an archive holding one
/// is refused up front instead.
pub const SYMLINKS: bool = false;

/// Locks `locks/<device>-<inode>` in the state folder for `archive`. The
/// file stays behind when the run ends; only the lock on it goes.
fn lock_in_state_dir(archive: &File) -> io::Result<File> {
    use std::os::unix::fs::MetadataExt;
    let dir = crate::chosen::state_dir()
        .ok_or_else(|| {
            io::Error::new(
                io::ErrorKind::Unsupported,
                "this storage can't lock the archive and there is no state folder to lock it in",
            )
        })?
        .join("locks");
    std::fs::create_dir_all(&dir)?;
    let meta = archive.metadata()?;
    let stand_in = std::fs::OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(dir.join(format!("{:x}-{:x}", meta.dev(), meta.ino())))?;
    lock(&stand_in)?;
    Ok(stand_in)
}

/// An app has no home folder to keep state in, and nothing should be
/// written before the app has said where with `session::set_state_dir`,
/// so there is none yet.
pub fn state_dir() -> Option<std::path::PathBuf> {
    None
}

/// Shared storage is a FUSE file system, where `syncfs` does not reach the
/// disk, so each file is flushed on its own.
pub const SYNC_EACH_FILE: bool = true;

/// Conservative baseline decode-ahead budget for 32-bit or low-RAM phones.
pub const DECODE_AHEAD_BYTES: u64 = 96 << 20;

/// Dynamic decode-ahead memory budget for multi-threaded LZMA2 (7z) and `.tar.xz`:
/// scales with device RAM via `/proc/meminfo` on 64-bit Android so flagship phones
/// keep all cores active on large-dictionary game repacks while <=4 GB / 32-bit
/// devices stay within 96 MiB.
pub fn decode_ahead_bytes() -> u64 {
    if cfg!(target_pointer_width = "32") {
        return DECODE_AHEAD_BYTES;
    }
    static BUDGET: std::sync::OnceLock<u64> = std::sync::OnceLock::new();
    *BUDGET.get_or_init(|| {
        let total_kib = std::fs::read_to_string("/proc/meminfo")
            .ok()
            .and_then(|text| {
                text.lines().find_map(|line| {
                    line.strip_prefix("MemTotal:")?
                        .split_whitespace()
                        .next()?
                        .parse::<u64>()
                        .ok()
                })
            })
            .unwrap_or(0);
        match total_kib {
            k if k >= 10 * 1024 * 1024 => 384 << 20,
            k if k >= 7 * 1024 * 1024 => 256 << 20,
            k if k >= 5 * 1024 * 1024 => 160 << 20,
            _ => DECODE_AHEAD_BYTES,
        }
    })
}

/// Defer per-file `fsync` to parallel batch commit (`platform::flush_files`) so
/// single-threaded decoders (RAR, solid 7z, compressed tar) do not stall on every
/// small file's FUSE round trip during shrink-in-place extraction.
pub const DEFER_FILE_SYNC: bool = true;

pub fn sync_batch(_output: &Path) -> io::Result<()> {
    Ok(())
}

/// Hardware-aware FUSE writer concurrency:
/// - <=4 cores or <=4 GiB / 32-bit (`decode_ahead <= 96 MiB`): 2 writers (~12.5 MiB peak)
/// - 5..6 cores or 5..6 GiB mid-range (`decode_ahead < 256 MiB`): 4 writers (~25 MiB peak)
/// - 7+ cores with >=7 GiB RAM (`decode_ahead >= 256 MiB`): up to 6 writers (~37.5 MiB peak)
fn parallel_writers_for(cores: usize, decode_ahead: u64) -> usize {
    if decode_ahead <= DECODE_AHEAD_BYTES || cores <= 4 {
        2
    } else if cores <= 6 || decode_ahead < (256 << 20) {
        4
    } else {
        cores.min(6)
    }
}

/// Parallel writer threads on Android FUSE mounts (internal shared storage, SD
/// cards, and USB OTG): adapts to both CPU core count and RAM budget so FUSE
/// create/rename round trips do not stall single-threaded decoders without
/// oversubscribing lower-core or lower-RAM devices, while leaving plain f2fs
/// app-private storage unpooled.
pub fn parallel_writers(out: &Path) -> Option<usize> {
    if unreliable_filesystem(out) != Some(super::FUSE) {
        return None;
    }
    let cores = std::thread::available_parallelism().map_or(4, |n| n.get());
    Some(parallel_writers_for(cores, decode_ahead_bytes()))
}

/// Frees `len` bytes at `offset` without changing the file's length. Returns
/// `Ok(false)` when the filesystem can't, as Android 11's shared storage
/// can't. The kernel zeroes partial blocks at either end and frees the
/// whole ones in between, so the range needs no alignment.
///
/// `fallocate64` rather than `fallocate`, whose `off_t` is 32 bits on 32-bit
/// Android and would stop at 2 GiB.
pub fn punch_hole(file: &File, offset: u64, len: u64) -> io::Result<bool> {
    if len == 0 {
        return Ok(true);
    }
    let (Ok(off), Ok(len)) = (i64::try_from(offset), i64::try_from(len)) else {
        return Err(io::ErrorKind::InvalidInput.into());
    };
    loop {
        let mode = libc::FALLOC_FL_PUNCH_HOLE | libc::FALLOC_FL_KEEP_SIZE;
        // SAFETY: the descriptor is open for as long as `file` is.
        if unsafe { libc::fallocate64(file.as_raw_fd(), mode, off, len) } == 0 {
            return Ok(true);
        }
        let e = io::Error::last_os_error();
        match e.raw_os_error() {
            Some(libc::EINTR) => continue,
            Some(libc::EOPNOTSUPP | libc::ENOSYS) => return Ok(false),
            _ => return Err(e),
        }
    }
}

/// As on Linux (see `linux.rs`), with `posix_fadvise64` for the same reason
/// as `fallocate64` above: 32-bit Android's `off_t` would leave any range
/// past 2 GiB in the cache.
pub fn drop_cached(file: &File, offset: u64, len: u64) -> io::Result<()> {
    super::linux::droppable(file)?;
    let (start, end) = super::linux::folio_bounds(offset, len);
    let (Ok(at), Ok(span)) = (i64::try_from(start), i64::try_from(end - start)) else {
        return Err(io::ErrorKind::InvalidInput.into());
    };
    if len == 0 {
        return Ok(());
    }
    // SAFETY: plain call on an open descriptor.
    match unsafe { libc::posix_fadvise64(file.as_raw_fd(), at, span, libc::POSIX_FADV_DONTNEED) } {
        0 => Ok(()),
        e => Err(io::Error::from_raw_os_error(e)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_state_folder_lock_keeps_a_second_run_off_until_the_first_ends() {
        let named = std::env::temp_dir().join("hatchzip-test-named-state");
        crate::chosen::name_state_dir(named);
        let tmp = tempfile::tempdir().unwrap();
        let archive = tmp.path().join("game.7z");
        std::fs::write(&archive, b"7z").unwrap();
        let first = File::open(&archive).unwrap();
        let held = lock_in_state_dir(&first).unwrap();
        let second = File::open(&archive).unwrap();
        assert_eq!(
            lock_in_state_dir(&second).unwrap_err().kind(),
            io::ErrorKind::WouldBlock
        );
        drop(held);
        assert!(lock_in_state_dir(&second).is_ok());
    }

    #[test]
    fn parallel_writers_scale_with_cores_and_ram_budget() {
        // Low-core or <=4 GiB / 32-bit devices stay at 2 writers
        assert_eq!(parallel_writers_for(2, DECODE_AHEAD_BYTES), 2);
        assert_eq!(parallel_writers_for(4, 256 << 20), 2);
        assert_eq!(parallel_writers_for(8, DECODE_AHEAD_BYTES), 2);
        // Mid-range 6-core or 5-6 GiB RAM devices use 4 writers
        assert_eq!(parallel_writers_for(6, 256 << 20), 4);
        assert_eq!(parallel_writers_for(8, 160 << 20), 4);
        // High-core >=7 GiB RAM devices cap at 6 writers
        assert_eq!(parallel_writers_for(8, 256 << 20), 6);
        assert_eq!(parallel_writers_for(12, 384 << 20), 6);
    }
}
