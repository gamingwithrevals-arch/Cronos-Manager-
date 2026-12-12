use std::collections::HashSet;
use std::io::{self, Read, Seek, SeekFrom};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use aes::Aes128;
use aes::cipher::{BlockCipherDecrypt, BlockCipherEncrypt, KeyInit};
use anyhow::{Context, Result, anyhow, bail};
use sha2::{Digest, Sha256};

use super::storage::{Reader, Storage};
use super::{
    Damaged, Format, Item, Kind, Opened, PKG, PasswordNeeded, Sink, Unit, Worker, WrongPassword,
    safe_path,
};

const PKG_MAGIC: &[u8; 4] = b"\x7fCNT";
const PFS_MAGIC: u64 = 20_130_315;
const PFSC_MAGIC: &[u8; 4] = b"PFSC";
const XTS_SECTOR_SIZE: u64 = 0x1000;
const DEFAULT_FPKG_PASSCODE: &[u8; 32] = b"00000000000000000000000000000000";

const ENTRY_ID_KEYS: u32 = 0x0010;
const ENTRY_ID_NAME_TABLE: u32 = 0x0200;

const PFS_MODE_SIGNED: u16 = 0x0001;
const PFS_MODE_ENCRYPTED: u16 = 0x0004;

const INODE_SIZE_UNSIGNED: usize = 0xA8;
const INODE_SIZE_SIGNED: usize = 0x2C8;

const S_IFMT: u16 = 0o170000;
const S_IFDIR: u16 = 0o040000;
const S_IFREG: u16 = 0o100000;

#[derive(Clone)]
enum BlockMap {
    Contiguous { start: u32, count: u32 },
    Scattered(Vec<u32>),
}

impl BlockMap {
    fn len(&self) -> usize {
        match self {
            Self::Contiguous { count, .. } => *count as usize,
            Self::Scattered(list) => list.len(),
        }
    }

    fn is_empty(&self) -> bool {
        self.len() == 0
    }

    fn get(&self, index: usize) -> Option<u32> {
        match self {
            Self::Contiguous { start, count } => {
                (index < *count as usize).then_some(start.saturating_add(index as u32))
            }
            Self::Scattered(list) => list.get(index).copied(),
        }
    }
}

struct PkgHeader {
    entry_count: u32,
    entry_table_offset: u64,
    content_id: [u8; 48],
    pfs_image_offset: u64,
    pfs_image_size: u64,
}

#[derive(Clone)]
struct PkgEntry {
    id: u32,
    filename_offset: u32,
    flags1: u32,
    flags2: u32,
    offset: u64,
    size: u64,
    raw: [u8; 32],
}

#[derive(Clone)]
struct PfsHeader {
    signed: bool,
    encrypted: bool,
    block_size: u64,
    ndinode: u64,
    ndinodeblock: u64,
    superroot_ino: u64,
    crypt_seed: [u8; 16],
}

struct PfsInode {
    mode: u16,
    size: u64,
    mtime: Option<SystemTime>,
    blocks: u32,
    direct: [i32; 12],
    indirect: [i32; 5],
}

struct PfscTable {
    block_size: u64,
    data_length: u64,
    offsets: Vec<u64>,
}

struct PfsConfig {
    pfs_image_offset: u64,
    pfs_image_size: u64,
    outer_block_size: u64,
    enc_start_sector: u64,
    xts_keys: Option<([u8; 16], [u8; 16])>,
    outer_file_blocks: BlockMap,
    outer_file_size: u64,
    pfsc: Option<PfscTable>,
    inner_block_size: u64,
}

enum ItemPlan {
    Dir,
    Empty,
    PkgEntry {
        offset: u64,
        size: u64,
        cbc_key_iv: Option<([u8; 16], [u8; 16])>,
    },
    InnerFile {
        blocks: BlockMap,
        size: u64,
    },
}

struct StagedItem {
    item: Item,
    plan: ItemPlan,
    phys_start: u64,
    phys_end: u64,
}

struct Pkg {
    storage: Arc<Storage>,
    pfs: Option<Arc<PfsConfig>>,
    unit_plans: Vec<Vec<ItemPlan>>,
}

struct OuterPfsReader {
    reader: Reader,
    pfs_image_offset: u64,
    pfs_image_size: u64,
    enc_start_sector: u64,
    ciphers: Option<(Aes128, Aes128)>,
    cached_sector: Option<u64>,
    sector_buf: [u8; 4096],
    max_phys_end: u64,
}

impl OuterPfsReader {
    fn new(
        reader: Reader,
        pfs_image_offset: u64,
        pfs_image_size: u64,
        enc_start_sector: u64,
        xts_keys: Option<([u8; 16], [u8; 16])>,
    ) -> Self {
        let ciphers = xts_keys.map(|(data_key, tweak_key)| {
            (
                Aes128::new_from_slice(&data_key).expect("16-byte data key"),
                Aes128::new_from_slice(&tweak_key).expect("16-byte tweak key"),
            )
        });
        Self {
            reader,
            pfs_image_offset,
            pfs_image_size,
            enc_start_sector,
            ciphers,
            cached_sector: None,
            sector_buf: [0u8; 4096],
            max_phys_end: pfs_image_offset,
        }
    }

    fn read_at(&mut self, pfs_offset: u64, out: &mut [u8]) -> Result<()> {
        if out.is_empty() {
            return Ok(());
        }
        let end = pfs_offset
            .checked_add(out.len() as u64)
            .ok_or_else(|| anyhow!("PFS offset overflow"))?;
        if end > self.pfs_image_size {
            bail!("PFS read past end of image");
        }
        let mut cur = pfs_offset;
        let mut written = 0usize;
        while written < out.len() {
            let sec = cur / XTS_SECTOR_SIZE;
            let in_sec = (cur % XTS_SECTOR_SIZE) as usize;
            let take = ((XTS_SECTOR_SIZE as usize) - in_sec).min(out.len() - written);
            if self.cached_sector != Some(sec) {
                let phys = self.pfs_image_offset + sec * XTS_SECTOR_SIZE;
                self.reader.seek(SeekFrom::Start(phys))?;
                let avail = self
                    .pfs_image_size
                    .saturating_sub(sec * XTS_SECTOR_SIZE)
                    .min(XTS_SECTOR_SIZE) as usize;
                self.sector_buf.fill(0);
                read_exact_or_zero(&mut self.reader, &mut self.sector_buf[..avail])?;
                self.max_phys_end = self.max_phys_end.max(phys + avail as u64);
                if let Some((data_c, tweak_c)) = &self.ciphers
                    && sec >= self.enc_start_sector
                {
                    aes128_xts_decrypt_sector(data_c, tweak_c, sec, &mut self.sector_buf);
                }
                self.cached_sector = Some(sec);
            }
            out[written..written + take]
                .copy_from_slice(&self.sector_buf[in_sec..in_sec + take]);
            cur += take as u64;
            written += take;
        }
        Ok(())
    }

    fn read_outer_file_at(
        &mut self,
        blocks: &BlockMap,
        block_size: u64,
        file_size: u64,
        offset: u64,
        out: &mut [u8],
    ) -> Result<()> {
        if out.is_empty() {
            return Ok(());
        }
        if offset.saturating_add(out.len() as u64) > file_size {
            bail!("outer PFS file read out of bounds");
        }
        let mut cur = offset;
        let mut written = 0usize;
        while written < out.len() {
            let blk_idx = (cur / block_size) as usize;
            let in_blk = cur % block_size;
            let take = ((block_size - in_blk) as usize).min(out.len() - written);
            let phys_blk = blocks
                .get(blk_idx)
                .ok_or_else(|| anyhow!("missing outer PFS block {blk_idx}"))?;
            let pfs_off = u64::from(phys_blk) * block_size + in_blk;
            self.read_at(pfs_off, &mut out[written..written + take])?;
            cur += take as u64;
            written += take;
        }
        Ok(())
    }
}

struct InnerPfsCursor<'a> {
    outer: &'a mut OuterPfsReader,
    cfg: &'a PfsConfig,
    cached_pfsc_idx: Option<usize>,
    pfsc_buf: Vec<u8>,
    comp_buf: Vec<u8>,
}

impl<'a> InnerPfsCursor<'a> {
    fn new(outer: &'a mut OuterPfsReader, cfg: &'a PfsConfig) -> Self {
        let cap = cfg.pfsc.as_ref().map_or(0, |p| p.block_size as usize);
        Self {
            outer,
            cfg,
            cached_pfsc_idx: None,
            pfsc_buf: vec![0u8; cap],
            comp_buf: Vec::new(),
        }
    }

    fn read_inner_at(&mut self, offset: u64, out: &mut [u8]) -> Result<()> {
        if out.is_empty() {
            return Ok(());
        }
        let Some(pfsc) = &self.cfg.pfsc else {
            return self.outer.read_outer_file_at(
                &self.cfg.outer_file_blocks,
                self.cfg.outer_block_size,
                self.cfg.outer_file_size,
                offset,
                out,
            );
        };
        if offset.saturating_add(out.len() as u64) > pfsc.data_length {
            bail!("PFSC read past uncompressed inner image length");
        }
        let mut cur = offset;
        let mut written = 0usize;
        while written < out.len() {
            let blk_idx = (cur / pfsc.block_size) as usize;
            let in_blk = (cur % pfsc.block_size) as usize;
            let take = ((pfsc.block_size as usize) - in_blk).min(out.len() - written);
            if self.cached_pfsc_idx != Some(blk_idx) {
                let start = *pfsc
                    .offsets
                    .get(blk_idx)
                    .ok_or_else(|| anyhow!("PFSC block index {blk_idx} out of range"))?;
                let end = *pfsc
                    .offsets
                    .get(blk_idx + 1)
                    .ok_or_else(|| anyhow!("PFSC end offset {blk_idx} out of range"))?;
                let comp_len = end.saturating_sub(start) as usize;
                let block_len = pfsc.block_size as usize;
                if self.pfsc_buf.len() != block_len {
                    self.pfsc_buf.resize(block_len, 0);
                }
                if comp_len == 0 {
                    self.pfsc_buf.fill(0);
                } else if comp_len == block_len {
                    self.outer.read_outer_file_at(
                        &self.cfg.outer_file_blocks,
                        self.cfg.outer_block_size,
                        self.cfg.outer_file_size,
                        start,
                        &mut self.pfsc_buf,
                    )?;
                } else {
                    self.comp_buf.resize(comp_len, 0);
                    self.outer.read_outer_file_at(
                        &self.cfg.outer_file_blocks,
                        self.cfg.outer_block_size,
                        self.cfg.outer_file_size,
                        start,
                        &mut self.comp_buf,
                    )?;
                    self.pfsc_buf.fill(0);
                    if zlib_uncompress(&self.comp_buf, &mut self.pfsc_buf).is_err() {
                        let copy_len = comp_len.min(block_len);
                        self.pfsc_buf[..copy_len].copy_from_slice(&self.comp_buf[..copy_len]);
                    }
                }
                self.cached_pfsc_idx = Some(blk_idx);
            }
            out[written..written + take].copy_from_slice(&self.pfsc_buf[in_blk..in_blk + take]);
            cur += take as u64;
            written += take;
        }
        Ok(())
    }
}

pub fn open(storage: &Arc<Storage>, password: Option<&str>) -> Result<Opened> {
    let mut reader = storage.reader(None);
    let mut hdr_buf = [0u8; 0x480];
    let n = read_up_to(&mut reader, &mut hdr_buf)?;
    if n < 0x420 || &hdr_buf[..4] != PKG_MAGIC {
        return Err(Damaged(anyhow!("this file does not have a valid PS4 PKG header")).into());
    }

    let header = PkgHeader {
        entry_count: u32_be(&hdr_buf, 0x010)?,
        entry_table_offset: u64::from(u32_be(&hdr_buf, 0x018)?),
        content_id: hdr_buf[0x040..0x070]
            .try_into()
            .expect("48-byte content id"),
        pfs_image_offset: u64_be(&hdr_buf, 0x410)?,
        pfs_image_size: u64_be(&hdr_buf, 0x418)?,
    };

    let mut protected_meta_end = 0x480u64;
    let table_bytes_len = (header.entry_count as u64)
        .checked_mul(32)
        .ok_or_else(|| anyhow!("PKG entry table size overflow"))?;
    if table_bytes_len > 64 * 1024 * 1024 {
        return Err(Damaged(anyhow!("PKG entry table is unreasonably large")).into());
    }
    let mut table_bytes = vec![0u8; table_bytes_len as usize];
    reader.seek(SeekFrom::Start(header.entry_table_offset))?;
    reader
        .read_exact(&mut table_bytes)
        .context("reading the PKG entry table")?;
    protected_meta_end = protected_meta_end.max(header.entry_table_offset + table_bytes_len);

    let mut entries = Vec::with_capacity(header.entry_count as usize);
    for chunk in table_bytes.chunks_exact(32) {
        let mut raw = [0u8; 32];
        raw.copy_from_slice(chunk);
        entries.push(PkgEntry {
            id: u32_be(chunk, 0x00)?,
            filename_offset: u32_be(chunk, 0x04)?,
            flags1: u32_be(chunk, 0x08)?,
            flags2: u32_be(chunk, 0x0C)?,
            offset: u64::from(u32_be(chunk, 0x10)?),
            size: u64::from(u32_be(chunk, 0x14)?),
            raw,
        });
    }

    let name_table =
        read_raw_entry(&mut reader, &entries, ENTRY_ID_NAME_TABLE, &mut protected_meta_end)?;
    let entry_keys =
        read_raw_entry(&mut reader, &entries, ENTRY_ID_KEYS, &mut protected_meta_end)?;

    let mut staged = Vec::new();
    let mut seen_paths = HashSet::new();
    let mut pfs_config: Option<Arc<PfsConfig>> = None;

    if header.pfs_image_size >= 0x400 {
        let mut super_buf = [0u8; 0x400];
        reader.seek(SeekFrom::Start(header.pfs_image_offset))?;
        reader
            .read_exact(&mut super_buf)
            .context("reading the outer PFS superblock")?;
        protected_meta_end = protected_meta_end.max(header.pfs_image_offset + 0x400);

        let outer_hdr = parse_pfs_header(&super_buf)?;
        let enc_start_sector = (outer_hdr.block_size / XTS_SECTOR_SIZE).max(1);

        let (xts_keys, outer_file_blocks, outer_file_size, outer_meta_end) = resolve_outer_pfs(
            storage,
            &header,
            &outer_hdr,
            enc_start_sector,
            entry_keys.as_deref(),
            password,
        )?;
        protected_meta_end = protected_meta_end.max(outer_meta_end);

        let mut outer_reader = OuterPfsReader::new(
            storage.reader(None),
            header.pfs_image_offset,
            header.pfs_image_size,
            enc_start_sector,
            xts_keys,
        );

        let mut magic_probe = [0u8; 0x30];
        let probe_len = magic_probe.len().min(outer_file_size as usize);
        outer_reader.read_outer_file_at(
            &outer_file_blocks,
            outer_hdr.block_size,
            outer_file_size,
            0,
            &mut magic_probe[..probe_len],
        )?;

        let pfsc = if probe_len >= 0x30 && &magic_probe[..4] == PFSC_MAGIC {
            Some(read_pfsc_table(
                &mut outer_reader,
                &outer_file_blocks,
                outer_hdr.block_size,
                outer_file_size,
                &magic_probe,
            )?)
        } else {
            None
        };

        let mut cfg = PfsConfig {
            pfs_image_offset: header.pfs_image_offset,
            pfs_image_size: header.pfs_image_size,
            outer_block_size: outer_hdr.block_size,
            enc_start_sector,
            xts_keys,
            outer_file_blocks,
            outer_file_size,
            pfsc,
            inner_block_size: 0x10000,
        };

        let mut inner_super_buf = [0u8; 0x400];
        {
            let mut inner_cursor = InnerPfsCursor::new(&mut outer_reader, &cfg);
            inner_cursor
                .read_inner_at(0, &mut inner_super_buf)
                .context("reading the inner PFS superblock")?;
        }
        let inner_hdr = parse_pfs_header(&inner_super_buf)?;
        cfg.inner_block_size = inner_hdr.block_size;

        {
            let mut inner_cursor = InnerPfsCursor::new(&mut outer_reader, &cfg);
            let mut visited_dirs = HashSet::new();
            collect_inner_tree(
                &mut inner_cursor,
                &inner_hdr,
                inner_hdr.superroot_ino as u32,
                &PathBuf::new(),
                &mut visited_dirs,
                &mut seen_paths,
                &mut staged,
            )?;
        }
        protected_meta_end = protected_meta_end.max(outer_reader.max_phys_end);
        pfs_config = Some(Arc::new(cfg));
    }

    let passcode_bytes = resolve_passcode_bytes(password);
    let dk_cache: [Option<[u8; 32]>; 8] = std::array::from_fn(|idx| {
        if idx == 0 {
            return None;
        }
        derive_entry_dk(
            &header.content_id,
            passcode_bytes.as_ref(),
            idx as u32,
            entry_keys.as_deref(),
        )
    });

    for entry in &entries {
        if entry.id < 0x0400 || entry.size == 0 {
            continue;
        }
        let Some(rel_name) = resolve_entry_name(entry, name_table.as_deref()) else {
            continue;
        };
        let Some(path) = safe_path(&format!("sce_sys/{rel_name}")) else {
            continue;
        };
        if !seen_paths.insert(path.clone()) {
            continue;
        }
        let is_enc = (entry.flags1 & 0x8000_0000) != 0;
        let cbc_key_iv = if is_enc {
            let key_index = ((entry.flags2 & 0xF000) >> 12) as usize;
            let Some(dk) = dk_cache.get(key_index).copied().flatten() else {
                continue;
            };
            Some(derive_entry_cbc_key_iv(&entry.raw, &dk))
        } else {
            None
        };
        staged.push(StagedItem {
            item: Item {
                path,
                size: entry.size,
                kind: Kind::File,
                mode: Some(0o100644),
                mtime: None,
            },
            plan: ItemPlan::PkgEntry {
                offset: entry.offset,
                size: entry.size,
                cbc_key_iv,
            },
            phys_start: entry.offset,
            phys_end: entry.offset.saturating_add(entry.size),
        });
    }

    if staged.is_empty() {
        return Err(Damaged(anyhow!("no extractable files found inside this PS4 PKG")).into());
    }

    let (units, unit_plans) = build_units(staged, protected_meta_end);
    let tail_start = storage.original_len();

    Ok(Opened {
        name: PKG,
        format: Box::new(Pkg {
            storage: storage.clone(),
            pfs: pfs_config,
            unit_plans,
        }),
        units,
        tail_start,
    })
}
fn build_units(staged: Vec<StagedItem>, protected_meta_end: u64) -> (Vec<Unit>, Vec<Vec<ItemPlan>>) {
    let mut base_items = Vec::new();
    let mut base_plans = Vec::new();
    let mut high_items = Vec::new();

    for entry in staged {
        if entry.phys_end <= entry.phys_start || entry.phys_start < protected_meta_end {
            base_items.push(entry.item);
            base_plans.push(entry.plan);
        } else {
            high_items.push(entry);
        }
    }

    high_items.sort_by_key(|e| (e.phys_start, e.phys_end));

    let mut units = Vec::new();
    let mut unit_plans = Vec::new();

    if !base_items.is_empty() {
        let key = unit_plans.len();
        units.push(Unit {
            start: 0,
            key,
            items: base_items,
            encrypted: false,
        });
        unit_plans.push(base_plans);
    }

    let mut cur_start = 0u64;
    let mut cur_end = 0u64;
    let mut cur_items = Vec::new();
    let mut cur_plans = Vec::new();

    for entry in high_items {
        if cur_items.is_empty() {
            cur_start = entry.phys_start;
            cur_end = entry.phys_end;
            cur_items.push(entry.item);
            cur_plans.push(entry.plan);
        } else if entry.phys_start < cur_end {
            cur_end = cur_end.max(entry.phys_end);
            cur_items.push(entry.item);
            cur_plans.push(entry.plan);
        } else {
            let key = unit_plans.len();
            units.push(Unit {
                start: cur_start,
                key,
                items: std::mem::take(&mut cur_items),
                encrypted: false,
            });
            unit_plans.push(std::mem::take(&mut cur_plans));
            cur_start = entry.phys_start;
            cur_end = entry.phys_end;
            cur_items.push(entry.item);
            cur_plans.push(entry.plan);
        }
    }

    if !cur_items.is_empty() {
        let key = unit_plans.len();
        units.push(Unit {
            start: cur_start,
            key,
            items: cur_items,
            encrypted: false,
        });
        unit_plans.push(cur_plans);
    }

    (units, unit_plans)
}

impl Format for Pkg {
    fn worker(&self, _threads: u32) -> Result<Box<dyn Worker + '_>> {
        let outer = self.pfs.as_ref().map(|cfg| {
            OuterPfsReader::new(
                self.storage.reader(None),
                cfg.pfs_image_offset,
                cfg.pfs_image_size,
                cfg.enc_start_sector,
                cfg.xts_keys,
            )
        });
        Ok(Box::new(PkgWorker {
            pkg: self,
            raw_reader: self.storage.reader(None),
            outer,
        }))
    }
}

struct PkgWorker<'a> {
    pkg: &'a Pkg,
    raw_reader: Reader,
    outer: Option<OuterPfsReader>,
}

impl Worker for PkgWorker<'_> {
    fn extract(&mut self, unit: &Unit, sink: &mut dyn Sink) -> Result<()> {
        let plans = self
            .pkg
            .unit_plans
            .get(unit.key)
            .ok_or_else(|| anyhow!("missing PKG unit plan {}", unit.key))?;
        for (item, plan) in unit.items.iter().zip(plans.iter()) {
            match plan {
                ItemPlan::Dir | ItemPlan::Empty => {
                    sink.item(item, &mut io::empty())?;
                }
                ItemPlan::PkgEntry {
                    offset,
                    size,
                    cbc_key_iv,
                } => {
                    let mut entry_reader =
                        PkgEntryReader::new(&mut self.raw_reader, *offset, *size, *cbc_key_iv)?;
                    sink.item(item, &mut entry_reader)?;
                }
                ItemPlan::InnerFile { blocks, size } => {
                    let cfg = self
                        .pkg
                        .pfs
                        .as_deref()
                        .ok_or_else(|| anyhow!("missing PFS configuration"))?;
                    let outer = self
                        .outer
                        .as_mut()
                        .ok_or_else(|| anyhow!("missing outer PFS reader"))?;
                    let cursor = InnerPfsCursor::new(outer, cfg);
                    let mut file_reader = InnerFileReader::new(cursor, blocks, *size);
                    sink.item(item, &mut file_reader)?;
                }
            }
        }
        Ok(())
    }
}

struct PkgEntryReader<'a> {
    reader: &'a mut Reader,
    remaining: u64,
    cbc: Option<(Aes128, [u8; 16], Vec<u8>, usize, usize)>,
}

impl<'a> PkgEntryReader<'a> {
    fn new(
        reader: &'a mut Reader,
        offset: u64,
        size: u64,
        cbc_key_iv: Option<([u8; 16], [u8; 16])>,
    ) -> Result<Self> {
        reader.seek(SeekFrom::Start(offset))?;
        let cbc = cbc_key_iv.map(|(key, iv)| {
            (
                Aes128::new_from_slice(&key).expect("16-byte CBC key"),
                iv,
                vec![0u8; 64 * 1024],
                0usize,
                0usize,
            )
        });
        Ok(Self {
            reader,
            remaining: size,
            cbc,
        })
    }
}

impl Read for PkgEntryReader<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.remaining == 0 || buf.is_empty() {
            return Ok(0);
        }
        let Some((cipher, iv, plain, pos, valid)) = &mut self.cbc else {
            let cap = (buf.len() as u64).min(self.remaining) as usize;
            let n = self.reader.read(&mut buf[..cap])?;
            self.remaining = self.remaining.saturating_sub(n as u64);
            return Ok(n);
        };
        if *pos >= *valid {
            let padded_rem = ((self.remaining + 15) & !15) as usize;
            let to_read = padded_rem.min(plain.len());
            if to_read == 0 {
                return Ok(0);
            }
            read_exact_or_zero(self.reader, &mut plain[..to_read])?;
            aes128_cbc_decrypt_in_place(cipher, iv, &mut plain[..to_read]);
            *pos = 0;
            *valid = (to_read as u64).min(self.remaining) as usize;
        }
        let take = (*valid - *pos).min(buf.len());
        buf[..take].copy_from_slice(&plain[*pos..*pos + take]);
        *pos += take;
        self.remaining = self.remaining.saturating_sub(take as u64);
        Ok(take)
    }
}

struct InnerFileReader<'a> {
    cursor: InnerPfsCursor<'a>,
    blocks: &'a BlockMap,
    remaining: u64,
    pos_in_file: u64,
}

impl<'a> InnerFileReader<'a> {
    fn new(cursor: InnerPfsCursor<'a>, blocks: &'a BlockMap, size: u64) -> Self {
        Self {
            cursor,
            blocks,
            remaining: size,
            pos_in_file: 0,
        }
    }
}

impl Read for InnerFileReader<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.remaining == 0 || buf.is_empty() {
            return Ok(0);
        }
        let bsz = self.cursor.cfg.inner_block_size;
        let blk_idx = (self.pos_in_file / bsz) as usize;
        let in_blk = self.pos_in_file % bsz;
        let take = ((bsz - in_blk).min(self.remaining).min(buf.len() as u64)) as usize;
        let phys_blk = self.blocks.get(blk_idx).ok_or_else(|| {
            io::Error::new(
                io::ErrorKind::InvalidData,
                format!("missing inner PFS block {blk_idx}"),
            )
        })?;
        let inner_off = u64::from(phys_blk) * bsz + in_blk;
        self.cursor
            .read_inner_at(inner_off, &mut buf[..take])
            .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e.to_string()))?;
        self.pos_in_file += take as u64;
        self.remaining -= take as u64;
        Ok(take)
    }
}

fn probe_outer_pfs_image(
    outer_reader: &mut OuterPfsReader,
    outer_hdr: &PfsHeader,
) -> Option<(BlockMap, u64)> {
    let (blocks, size) = locate_pfs_image_dat(outer_reader, outer_hdr).ok()??;
    let mut probe = [0u8; 16];
    if size >= 16
        && outer_reader
            .read_outer_file_at(&blocks, outer_hdr.block_size, size, 0, &mut probe)
            .is_ok()
        && (&probe[..4] == PFSC_MAGIC || u64_le(&probe, 8).ok() == Some(PFS_MAGIC))
    {
        Some((blocks, size))
    } else {
        None
    }
}

fn resolve_outer_pfs(
    storage: &Arc<Storage>,
    header: &PkgHeader,
    outer_hdr: &PfsHeader,
    enc_start_sector: u64,
    entry_keys: Option<&[u8]>,
    password: Option<&str>,
) -> Result<(Option<([u8; 16], [u8; 16])>, BlockMap, u64, u64)> {
    if !outer_hdr.encrypted {
        let mut outer_reader = OuterPfsReader::new(
            storage.reader(None),
            header.pfs_image_offset,
            header.pfs_image_size,
            enc_start_sector,
            None,
        );
        if let Some((blocks, size)) = probe_outer_pfs_image(&mut outer_reader, outer_hdr) {
            return Ok((None, blocks, size, outer_reader.max_phys_end));
        }
    }

    let candidates = build_ekpfs_candidates(&header.content_id, entry_keys, password);
    for ekpfs in candidates {
        let keys = derive_pfs_keys(&ekpfs, &outer_hdr.crypt_seed);
        let mut outer_reader = OuterPfsReader::new(
            storage.reader(None),
            header.pfs_image_offset,
            header.pfs_image_size,
            enc_start_sector,
            Some(keys),
        );
        if let Some((blocks, size)) = probe_outer_pfs_image(&mut outer_reader, outer_hdr) {
            return Ok((Some(keys), blocks, size, outer_reader.max_phys_end));
        }
    }

    if password.is_some() {
        Err(WrongPassword.into())
    } else {
        Err(PasswordNeeded.into())
    }
}

fn locate_pfs_image_dat(
    outer_reader: &mut OuterPfsReader,
    outer_hdr: &PfsHeader,
) -> Result<Option<(BlockMap, u64)>> {
    let super_ino = read_pfs_inode_outer(outer_reader, outer_hdr, outer_hdr.superroot_ino as u32)?;
    if (super_ino.mode & S_IFMT) != S_IFDIR {
        return Ok(None);
    }
    let super_blocks = resolve_inode_blocks_outer(outer_reader, outer_hdr, &super_ino)?;
    let entries = read_dirents_outer(outer_reader, outer_hdr, &super_blocks, super_ino.size)?;
    for (name, ino, kind) in entries {
        if name == "pfs_image.dat" && kind == 2 {
            let file_ino = read_pfs_inode_outer(outer_reader, outer_hdr, ino)?;
            let blocks = resolve_inode_blocks_outer(outer_reader, outer_hdr, &file_ino)?;
            return Ok(Some((blocks, file_ino.size)));
        }
        if (name == "uroot" || kind == 3) && name != "." && name != ".." {
            let sub_ino = read_pfs_inode_outer(outer_reader, outer_hdr, ino)?;
            if (sub_ino.mode & S_IFMT) == S_IFDIR {
                let sub_blocks = resolve_inode_blocks_outer(outer_reader, outer_hdr, &sub_ino)?;
                let sub_entries =
                    read_dirents_outer(outer_reader, outer_hdr, &sub_blocks, sub_ino.size)?;
                for (sname, sino, skind) in sub_entries {
                    if sname == "pfs_image.dat" && skind == 2 {
                        let file_ino = read_pfs_inode_outer(outer_reader, outer_hdr, sino)?;
                        let blocks =
                            resolve_inode_blocks_outer(outer_reader, outer_hdr, &file_ino)?;
                        return Ok(Some((blocks, file_ino.size)));
                    }
                }
            }
        }
    }
    Ok(None)
}

fn read_pfsc_table(
    outer_reader: &mut OuterPfsReader,
    outer_blocks: &BlockMap,
    outer_bsz: u64,
    outer_file_size: u64,
    hdr: &[u8],
) -> Result<PfscTable> {
    let block_size = u64_le(hdr, 0x10)?;
    let block_offsets = u64_le(hdr, 0x18)?;
    let data_length = u64_le(hdr, 0x28)?;
    if block_size == 0 || block_size > 16 * 1024 * 1024 {
        bail!("unsupported PFSC block size {block_size}");
    }
    let num_blocks = data_length.div_ceil(block_size) as usize;
    let table_len = (num_blocks + 1)
        .checked_mul(8)
        .ok_or_else(|| anyhow!("PFSC offset table overflow"))?;
    let mut raw = vec![0u8; table_len];
    outer_reader.read_outer_file_at(
        outer_blocks,
        outer_bsz,
        outer_file_size,
        block_offsets,
        &mut raw,
    )?;
    let mut offsets = Vec::with_capacity(num_blocks + 1);
    for chunk in raw.chunks_exact(8) {
        offsets.push(u64_le(chunk, 0)?);
    }
    Ok(PfscTable {
        block_size,
        data_length,
        offsets,
    })
}

fn collect_inner_tree(
    cursor: &mut InnerPfsCursor<'_>,
    inner_hdr: &PfsHeader,
    ino: u32,
    rel_dir: &PathBuf,
    visited: &mut HashSet<u32>,
    seen_paths: &mut HashSet<PathBuf>,
    out: &mut Vec<StagedItem>,
) -> Result<()> {
    if !visited.insert(ino) {
        return Ok(());
    }
    let dir_ino = read_pfs_inode_inner(cursor, inner_hdr, ino)?;
    if (dir_ino.mode & S_IFMT) != S_IFDIR {
        return Ok(());
    }
    let dir_blocks = resolve_inode_blocks_inner(cursor, inner_hdr, &dir_ino)?;
    let dirents = read_dirents_inner(cursor, inner_hdr, &dir_blocks, dir_ino.size)?;

    for (name, child_ino, kind) in dirents {
        if name == "." || name == ".." {
            continue;
        }
        let next_rel = if rel_dir.as_os_str().is_empty() && name == "uroot" && kind == 3 {
            PathBuf::new()
        } else {
            let mut p = rel_dir.clone();
            p.push(&name);
            p
        };

        let entry_ino = read_pfs_inode_inner(cursor, inner_hdr, child_ino)?;
        let ftype = entry_ino.mode & S_IFMT;
        if kind == 3 || ftype == S_IFDIR {
            if !next_rel.as_os_str().is_empty()
                && let Some(clean) = safe_path(&next_rel.to_string_lossy())
                && seen_paths.insert(clean.clone())
            {
                out.push(StagedItem {
                    item: Item {
                        path: clean,
                        size: 0,
                        kind: Kind::Dir,
                        mode: Some(u32::from(entry_ino.mode)),
                        mtime: entry_ino.mtime,
                    },
                    plan: ItemPlan::Dir,
                    phys_start: 0,
                    phys_end: 0,
                });
            }
            collect_inner_tree(
                cursor,
                inner_hdr,
                child_ino,
                &next_rel,
                visited,
                seen_paths,
                out,
            )?;
        } else if kind == 2 || ftype == S_IFREG {
            let Some(clean) = safe_path(&next_rel.to_string_lossy()) else {
                continue;
            };
            if !seen_paths.insert(clean.clone()) {
                continue;
            }
            if entry_ino.size == 0 || entry_ino.blocks == 0 {
                out.push(StagedItem {
                    item: Item {
                        path: clean,
                        size: 0,
                        kind: Kind::File,
                        mode: Some(u32::from(entry_ino.mode)),
                        mtime: entry_ino.mtime,
                    },
                    plan: ItemPlan::Empty,
                    phys_start: 0,
                    phys_end: 0,
                });
                continue;
            }
            let file_blocks = resolve_inode_blocks_inner(cursor, inner_hdr, &entry_ino)?;
            let (phys_start, phys_end) =
                compute_inner_file_phys_range(cursor.cfg, &file_blocks, entry_ino.size);
            out.push(StagedItem {
                item: Item {
                    path: clean,
                    size: entry_ino.size,
                    kind: Kind::File,
                    mode: Some(u32::from(entry_ino.mode)),
                    mtime: entry_ino.mtime,
                },
                plan: ItemPlan::InnerFile {
                    blocks: file_blocks,
                    size: entry_ino.size,
                },
                phys_start,
                phys_end,
            });
        }
    }
    Ok(())
}

fn compute_inner_file_phys_range(cfg: &PfsConfig, blocks: &BlockMap, size: u64) -> (u64, u64) {
    if size == 0 || blocks.is_empty() {
        return (0, 0);
    }
    let mut min_phys = u64::MAX;
    let mut max_phys = 0u64;
    let inner_bsz = cfg.inner_block_size;
    let needed_blocks = size.div_ceil(inner_bsz) as usize;
    let count = blocks.len().min(needed_blocks);

    let mut include_outer_span = |outer_start: u64, outer_end: u64| {
        if outer_end <= outer_start {
            return;
        }
        let first_ob = (outer_start / cfg.outer_block_size) as usize;
        let last_ob = ((outer_end - 1) / cfg.outer_block_size) as usize;
        for ob_idx in first_ob..=last_ob {
            if let Some(phys_blk) = cfg.outer_file_blocks.get(ob_idx) {
                let blk_start = u64::from(phys_blk) * cfg.outer_block_size;
                let lo = if ob_idx == first_ob {
                    blk_start + (outer_start % cfg.outer_block_size)
                } else {
                    blk_start
                };
                let hi = if ob_idx == last_ob {
                    blk_start + ((outer_end - 1) % cfg.outer_block_size) + 1
                } else {
                    blk_start + cfg.outer_block_size
                };
                let aligned_lo = (lo / XTS_SECTOR_SIZE) * XTS_SECTOR_SIZE;
                let aligned_hi = hi.div_ceil(XTS_SECTOR_SIZE) * XTS_SECTOR_SIZE;
                min_phys = min_phys.min(cfg.pfs_image_offset + aligned_lo);
                max_phys = max_phys.max(cfg.pfs_image_offset + aligned_hi);
            }
        }
    };

    match &cfg.pfsc {
        Some(pfsc) => {
            for i in 0..count {
                if let Some(iblk) = blocks.get(i) {
                    let inner_lo = u64::from(iblk) * inner_bsz;
                    let inner_hi = inner_lo + inner_bsz;
                    let first_pb = (inner_lo / pfsc.block_size) as usize;
                    let last_pb = ((inner_hi - 1) / pfsc.block_size) as usize;
                    for pb in first_pb..=last_pb {
                        if let (Some(&s), Some(&e)) =
                            (pfsc.offsets.get(pb), pfsc.offsets.get(pb + 1))
                        {
                            include_outer_span(s, e);
                        }
                    }
                }
            }
        }
        None => {
            for i in 0..count {
                if let Some(iblk) = blocks.get(i) {
                    let lo = u64::from(iblk) * inner_bsz;
                    let hi = lo + inner_bsz;
                    include_outer_span(lo, hi);
                }
            }
        }
    }

    if min_phys == u64::MAX {
        (0, 0)
    } else {
        (min_phys, max_phys)
    }
}

fn parse_pfs_header(buf: &[u8]) -> Result<PfsHeader> {
    let magic = u64_le(buf, 0x08)?;
    if magic != PFS_MAGIC {
        bail!("invalid PFS superblock magic 0x{magic:08x}");
    }
    let mode = u16_le(buf, 0x1C)?;
    let block_size = u64::from(u32_le(buf, 0x20)?);
    if block_size == 0 || block_size > 16 * 1024 * 1024 {
        bail!("unsupported PFS block size {block_size}");
    }
    let mut crypt_seed = [0u8; 16];
    crypt_seed.copy_from_slice(&buf[0x370..0x380]);
    Ok(PfsHeader {
        signed: (mode & PFS_MODE_SIGNED) != 0,
        encrypted: (mode & PFS_MODE_ENCRYPTED) != 0,
        block_size,
        ndinode: u64_le(buf, 0x30)?,
        ndinodeblock: u64_le(buf, 0x40)?,
        superroot_ino: u64_le(buf, 0x48)?,
        crypt_seed,
    })
}

fn inode_offset(hdr: &PfsHeader, ino: u32) -> Result<(u64, usize)> {
    if u64::from(ino) >= hdr.ndinode {
        bail!("inode {ino} out of bounds");
    }
    let size = if hdr.signed {
        INODE_SIZE_SIGNED
    } else {
        INODE_SIZE_UNSIGNED
    };
    let per_block = (hdr.block_size as usize) / size;
    if per_block == 0 {
        bail!("PFS block size too small for inode table");
    }
    let blk = 1 + (ino as usize / per_block) as u64;
    if blk > hdr.ndinodeblock {
        bail!("inode {ino} exceeds inode block count");
    }
    let off = blk * hdr.block_size + ((ino as usize % per_block) * size) as u64;
    Ok((off, size))
}

fn parse_pfs_inode(buf: &[u8], signed: bool) -> Result<PfsInode> {
    let mode = u16_le(buf, 0x00)?;
    let size = u64_le(buf, 0x08)?;
    let mtime_secs = i64_le(buf, 0x20)?;
    let mtime = u64::try_from(mtime_secs)
        .ok()
        .filter(|&s| s > 0)
        .map(|s| UNIX_EPOCH + Duration::from_secs(s));
    let blocks = u32_le(buf, 0x60)?;
    let mut direct = [0i32; 12];
    let mut indirect = [0i32; 5];
    if signed {
        for (i, slot) in direct.iter_mut().enumerate() {
            *slot = i32_le(buf, 0x64 + i * 36 + 32)?;
        }
        for (i, slot) in indirect.iter_mut().enumerate() {
            *slot = i32_le(buf, 0x64 + 12 * 36 + i * 36 + 32)?;
        }
    } else {
        for (i, slot) in direct.iter_mut().enumerate() {
            *slot = i32_le(buf, 0x64 + i * 4)?;
        }
        for (i, slot) in indirect.iter_mut().enumerate() {
            *slot = i32_le(buf, 0x94 + i * 4)?;
        }
    }
    Ok(PfsInode {
        mode,
        size,
        mtime,
        blocks,
        direct,
        indirect,
    })
}

fn read_pfs_inode_outer(
    outer: &mut OuterPfsReader,
    hdr: &PfsHeader,
    ino: u32,
) -> Result<PfsInode> {
    let (off, size) = inode_offset(hdr, ino)?;
    let mut buf = vec![0u8; size];
    outer.read_at(off, &mut buf)?;
    parse_pfs_inode(&buf, hdr.signed)
}

fn read_pfs_inode_inner(
    cursor: &mut InnerPfsCursor<'_>,
    hdr: &PfsHeader,
    ino: u32,
) -> Result<PfsInode> {
    let (off, size) = inode_offset(hdr, ino)?;
    let mut buf = vec![0u8; size];
    cursor.read_inner_at(off, &mut buf)?;
    parse_pfs_inode(&buf, hdr.signed)
}

fn resolve_inode_blocks_generic<F>(
    hdr: &PfsHeader,
    inode: &PfsInode,
    mut read_block: F,
) -> Result<BlockMap>
where
    F: FnMut(u64, &mut [u8]) -> Result<()>,
{
    if inode.blocks == 0 {
        return Ok(BlockMap::Contiguous { start: 0, count: 0 });
    }
    if inode.direct[0] > 0 && inode.direct[1] == -1 {
        return Ok(BlockMap::Contiguous {
            start: inode.direct[0] as u32,
            count: inode.blocks,
        });
    }

    let need = inode.blocks as usize;
    let mut list = Vec::with_capacity(need);
    for &b in &inode.direct {
        if list.len() >= need || b <= 0 {
            break;
        }
        list.push(b as u32);
    }

    let entry_stride = if hdr.signed { 36usize } else { 4usize };
    let val_offset = if hdr.signed { 32usize } else { 0usize };
    let per_block = (hdr.block_size as usize) / entry_stride;

    if list.len() < need && inode.indirect[0] > 0 {
        let mut ibuf = vec![0u8; hdr.block_size as usize];
        read_block(inode.indirect[0] as u64 * hdr.block_size, &mut ibuf)?;
        for i in 0..per_block {
            if list.len() >= need {
                break;
            }
            let b = i32_le(&ibuf, i * entry_stride + val_offset)?;
            if b <= 0 {
                break;
            }
            list.push(b as u32);
        }
    }

    if list.len() < need && inode.indirect[1] > 0 {
        let mut l1_buf = vec![0u8; hdr.block_size as usize];
        let mut l2_buf = vec![0u8; hdr.block_size as usize];
        read_block(inode.indirect[1] as u64 * hdr.block_size, &mut l1_buf)?;
        for i in 0..per_block {
            if list.len() >= need {
                break;
            }
            let l2_blk = i32_le(&l1_buf, i * entry_stride + val_offset)?;
            if l2_blk <= 0 {
                break;
            }
            read_block(l2_blk as u64 * hdr.block_size, &mut l2_buf)?;
            for j in 0..per_block {
                if list.len() >= need {
                    break;
                }
                let b = i32_le(&l2_buf, j * entry_stride + val_offset)?;
                if b <= 0 {
                    break;
                }
                list.push(b as u32);
            }
        }
    }

    if list.len() > 1 && list.windows(2).all(|w| w[1] == w[0].saturating_add(1)) {
        Ok(BlockMap::Contiguous {
            start: list[0],
            count: list.len() as u32,
        })
    } else {
        Ok(BlockMap::Scattered(list))
    }
}

fn resolve_inode_blocks_outer(
    outer: &mut OuterPfsReader,
    hdr: &PfsHeader,
    inode: &PfsInode,
) -> Result<BlockMap> {
    resolve_inode_blocks_generic(hdr, inode, |off, buf| outer.read_at(off, buf))
}

fn resolve_inode_blocks_inner(
    cursor: &mut InnerPfsCursor<'_>,
    hdr: &PfsHeader,
    inode: &PfsInode,
) -> Result<BlockMap> {
    resolve_inode_blocks_generic(hdr, inode, |off, buf| cursor.read_inner_at(off, buf))
}

fn parse_dirents_block(buf: &[u8], out: &mut Vec<(String, u32, u32)>) -> Result<()> {
    let mut pos = 0usize;
    while pos + 16 <= buf.len() {
        let ino = u32_le(buf, pos)?;
        let kind = u32_le(buf, pos + 4)?;
        let namelen = u32_le(buf, pos + 8)? as usize;
        let entsize = u32_le(buf, pos + 12)? as usize;
        if entsize == 0 || pos + entsize > buf.len() || entsize < 16 + namelen {
            break;
        }
        if namelen > 0 {
            let name = String::from_utf8_lossy(&buf[pos + 16..pos + 16 + namelen]).into_owned();
            out.push((name, ino, kind));
        }
        pos += entsize;
    }
    Ok(())
}

fn read_dirents_outer(
    outer: &mut OuterPfsReader,
    hdr: &PfsHeader,
    blocks: &BlockMap,
    dir_size: u64,
) -> Result<Vec<(String, u32, u32)>> {
    let mut out = Vec::new();
    let mut buf = vec![0u8; hdr.block_size as usize];
    let needed = dir_size.div_ceil(hdr.block_size) as usize;
    for i in 0..blocks.len().min(needed) {
        if let Some(blk) = blocks.get(i) {
            outer.read_at(u64::from(blk) * hdr.block_size, &mut buf)?;
            parse_dirents_block(&buf, &mut out)?;
        }
    }
    Ok(out)
}

fn read_dirents_inner(
    cursor: &mut InnerPfsCursor<'_>,
    hdr: &PfsHeader,
    blocks: &BlockMap,
    dir_size: u64,
) -> Result<Vec<(String, u32, u32)>> {
    let mut out = Vec::new();
    let mut buf = vec![0u8; hdr.block_size as usize];
    let needed = dir_size.div_ceil(hdr.block_size) as usize;
    for i in 0..blocks.len().min(needed) {
        if let Some(blk) = blocks.get(i) {
            cursor.read_inner_at(u64::from(blk) * hdr.block_size, &mut buf)?;
            parse_dirents_block(&buf, &mut out)?;
        }
    }
    Ok(out)
}

fn read_raw_entry(
    reader: &mut Reader,
    entries: &[PkgEntry],
    id: u32,
    protected_meta_end: &mut u64,
) -> Result<Option<Vec<u8>>> {
    let Some(entry) = entries.iter().find(|e| e.id == id && e.size > 0) else {
        return Ok(None);
    };
    if entry.size > 16 * 1024 * 1024 {
        return Ok(None);
    }
    let mut buf = vec![0u8; entry.size as usize];
    reader.seek(SeekFrom::Start(entry.offset))?;
    reader.read_exact(&mut buf)?;
    *protected_meta_end = (*protected_meta_end).max(entry.offset + entry.size);
    Ok(Some(buf))
}

fn resolve_entry_name(entry: &PkgEntry, name_table: Option<&[u8]>) -> Option<String> {
    if entry.filename_offset > 0
        && let Some(table) = name_table
    {
        let start = entry.filename_offset as usize;
        if start < table.len() {
            let end = table[start..]
                .iter()
                .position(|&b| b == 0)
                .map_or(table.len(), |p| start + p);
            let s = String::from_utf8_lossy(&table[start..end]).into_owned();
            if !s.is_empty() {
                return Some(s);
            }
        }
    }
    known_entry_name(entry.id).map(str::to_owned)
}

fn known_entry_name(id: u32) -> Option<&'static str> {
    match id {
        0x0400 => Some("license.dat"),
        0x0401 => Some("license.info"),
        0x0402 => Some("nptitle.dat"),
        0x0403 => Some("npbind.dat"),
        0x0404 => Some("selfinfo.dat"),
        0x0406 => Some("imageinfo.dat"),
        0x0407 => Some("target-deltainfo.dat"),
        0x0408 => Some("origin-deltainfo.dat"),
        0x0409 => Some("psreserved.dat"),
        0x1000 => Some("param.sfo"),
        0x1001 => Some("playgo-chunk.dat"),
        0x1002 => Some("playgo-chunk.sha"),
        0x1003 => Some("playgo-manifest.xml"),
        0x1004 => Some("pronunciation.xml"),
        0x1005 => Some("pronunciation.sig"),
        0x1006 => Some("pic1.png"),
        0x1007 => Some("pubtoolinfo.dat"),
        0x1008 => Some("app/playgo-chunk.dat"),
        0x1009 => Some("app/playgo-chunk.sha"),
        0x100A => Some("app/playgo-manifest.xml"),
        0x100B => Some("shareparam.json"),
        0x100C => Some("shareoverlayimage.png"),
        0x100D => Some("save_data.png"),
        0x100E => Some("shareprivacyguardimage.png"),
        0x1200 => Some("icon0.png"),
        0x1220 => Some("pic0.png"),
        0x1240 => Some("snd0.at9"),
        0x1260 => Some("changeinfo/changeinfo.xml"),
        0x1280 => Some("icon0.dds"),
        0x12A0 => Some("pic0.dds"),
        0x12C0 => Some("pic1.dds"),
        _ => None,
    }
}

fn resolve_passcode_bytes(password: Option<&str>) -> Option<[u8; 32]> {
    match password {
        None => Some(*DEFAULT_FPKG_PASSCODE),
        Some(pw) => {
            let trimmed = pw.trim();
            if trimmed.len() == 32 {
                let mut out = [0u8; 32];
                out.copy_from_slice(trimmed.as_bytes());
                Some(out)
            } else {
                None
            }
        }
    }
}

fn parse_hex_32(s: &str) -> Option<[u8; 32]> {
    let trimmed = s.trim();
    if trimmed.len() != 64 {
        return None;
    }
    let mut out = [0u8; 32];
    let bytes = trimmed.as_bytes();
    for i in 0..32 {
        let hi = hex_val(bytes[i * 2])?;
        let lo = hex_val(bytes[i * 2 + 1])?;
        out[i] = (hi << 4) | lo;
    }
    Some(out)
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn fpkg_compute_key_variants(
    content_id: &[u8; 48],
    passcode: &[u8; 32],
    index: u32,
) -> Vec<[u8; 32]> {
    let idx_be = index.to_be_bytes();
    let idx_le = index.to_le_bytes();
    let cid36 = &content_id[..36];
    let cid48_hash = sha256_slices(&[content_id]);
    let cid36_hash = sha256_slices(&[cid36]);
    let pass_hash = sha256_slices(&[passcode]);
    let idx_cid48_be_hash = sha256_slices(&[&idx_be, content_id]);
    let idx_cid36_be_hash = sha256_slices(&[&idx_be, cid36]);
    let cid48_idx_be_hash = sha256_slices(&[content_id, &idx_be]);
    let idx_cid48_le_hash = sha256_slices(&[&idx_le, content_id]);
    let raw = [
        sha256_slices(&[&idx_cid48_be_hash, &pass_hash]),
        sha256_slices(&[&idx_be, &cid48_hash, &pass_hash]),
        sha256_slices(&[&idx_cid36_be_hash, &pass_hash]),
        sha256_slices(&[&idx_be, &cid36_hash, &pass_hash]),
        sha256_slices(&[&cid48_idx_be_hash, &pass_hash]),
        sha256_slices(&[&idx_be, content_id, passcode]),
        sha256_slices(&[&idx_be, cid36, passcode]),
        sha256_slices(&[content_id, &idx_be, passcode]),
        sha256_slices(&[&idx_cid48_le_hash, &pass_hash]),
        sha256_slices(&[&idx_le, content_id, passcode]),
    ];
    let mut out = Vec::with_capacity(raw.len());
    for v in raw {
        if !out.contains(&v) {
            out.push(v);
        }
    }
    out
}

fn derive_entry_dk(
    content_id: &[u8; 48],
    passcode: Option<&[u8; 32]>,
    index: u32,
    entry_keys: Option<&[u8]>,
) -> Option<[u8; 32]> {
    let pass = passcode?;
    let variants = fpkg_compute_key_variants(content_id, pass, index);
    if let Some(table) = entry_keys {
        for slot_off in [
            (index as usize) * 0x20,
            0x20usize + (index as usize) * 0x20,
        ] {
            if slot_off + 0x20 <= table.len() {
                let expected = &table[slot_off..slot_off + 0x20];
                for v in &variants {
                    if sha256_slices(&[v]).as_slice() == expected {
                        return Some(*v);
                    }
                }
            }
        }
    }
    variants.into_iter().next()
}

fn build_ekpfs_candidates(
    content_id: &[u8; 48],
    entry_keys: Option<&[u8]>,
    password: Option<&str>,
) -> Vec<[u8; 32]> {
    let mut out = Vec::new();
    if let Some(pw) = password {
        if let Some(raw) = parse_hex_32(pw) {
            out.push(raw);
        }
        if let Some(pass) = resolve_passcode_bytes(Some(pw)) {
            if let Some(matched) = derive_entry_dk(content_id, Some(&pass), 1, entry_keys) {
                out.push(matched);
            }
            for v in fpkg_compute_key_variants(content_id, &pass, 1) {
                if !out.contains(&v) {
                    out.push(v);
                }
            }
        }
    } else {
        if let Some(matched) =
            derive_entry_dk(content_id, Some(DEFAULT_FPKG_PASSCODE), 1, entry_keys)
        {
            out.push(matched);
        }
        for v in fpkg_compute_key_variants(content_id, DEFAULT_FPKG_PASSCODE, 1) {
            if !out.contains(&v) {
                out.push(v);
            }
        }
        out.push([0u8; 32]);
    }
    out
}

fn derive_entry_cbc_key_iv(entry_raw: &[u8; 32], dk: &[u8; 32]) -> ([u8; 16], [u8; 16]) {
    let digest = sha256_slices(&[entry_raw, dk]);
    let mut iv = [0u8; 16];
    let mut key = [0u8; 16];
    iv.copy_from_slice(&digest[0..16]);
    key.copy_from_slice(&digest[16..32]);
    (key, iv)
}

fn derive_pfs_keys(ekpfs: &[u8; 32], seed: &[u8; 16]) -> ([u8; 16], [u8; 16]) {
    let mut msg = [0u8; 20];
    msg[0..4].copy_from_slice(&1u32.to_le_bytes());
    msg[4..20].copy_from_slice(seed);
    let mac = hmac_sha256(ekpfs, &msg);
    let mut tweak_key = [0u8; 16];
    let mut data_key = [0u8; 16];
    tweak_key.copy_from_slice(&mac[0..16]);
    data_key.copy_from_slice(&mac[16..32]);
    (data_key, tweak_key)
}

fn sha256_slices(slices: &[&[u8]]) -> [u8; 32] {
    let mut h = Sha256::new();
    for s in slices {
        h.update(s);
    }
    let digest = h.finalize();
    let mut out = [0u8; 32];
    out.copy_from_slice(digest.as_slice());
    out
}

fn hmac_sha256(key: &[u8], msg: &[u8]) -> [u8; 32] {
    let mut k_block = [0u8; 64];
    if key.len() > 64 {
        let kh = sha256_slices(&[key]);
        k_block[..32].copy_from_slice(&kh);
    } else {
        k_block[..key.len()].copy_from_slice(key);
    }
    let mut ipad = [0x36u8; 64];
    let mut opad = [0x5Cu8; 64];
    for i in 0..64 {
        ipad[i] ^= k_block[i];
        opad[i] ^= k_block[i];
    }
    let inner = sha256_slices(&[&ipad, msg]);
    sha256_slices(&[&opad, &inner])
}

fn aes128_cbc_decrypt_in_place(cipher: &Aes128, iv: &mut [u8; 16], data: &mut [u8]) {
    let mut blk = aes::Block::default();
    for chunk in data.chunks_exact_mut(16) {
        let mut next_iv = [0u8; 16];
        next_iv.copy_from_slice(chunk);
        blk.copy_from_slice(chunk);
        cipher.decrypt_block(&mut blk);
        for i in 0..16 {
            chunk[i] = blk[i] ^ iv[i];
        }
        *iv = next_iv;
    }
}

fn aes128_xts_decrypt_sector(
    data_cipher: &Aes128,
    tweak_cipher: &Aes128,
    sector: u64,
    buf: &mut [u8; 4096],
) {
    let mut tweak = [0u8; 16];
    tweak[0..8].copy_from_slice(&sector.to_le_bytes());
    let mut t_blk = aes::Block::default();
    t_blk.copy_from_slice(&tweak);
    tweak_cipher.encrypt_block(&mut t_blk);
    tweak.copy_from_slice(&t_blk);

    let mut d_blk = aes::Block::default();
    for chunk in buf.chunks_exact_mut(16) {
        for i in 0..16 {
            d_blk[i] = chunk[i] ^ tweak[i];
        }
        data_cipher.decrypt_block(&mut d_blk);
        for i in 0..16 {
            chunk[i] = d_blk[i] ^ tweak[i];
        }
        let mut carry = 0u8;
        for byte in &mut tweak {
            let next = (*byte >> 7) & 1;
            *byte = (*byte << 1) | carry;
            carry = next;
        }
        if carry != 0 {
            tweak[0] ^= 0x87;
        }
    }
}

fn zlib_uncompress(src: &[u8], dst: &mut [u8]) -> Result<usize> {
    let mut dst_len = dst.len() as std::ffi::c_ulong;
    let rc = unsafe {
        libz_rs_sys::uncompress(
            dst.as_mut_ptr(),
            &mut dst_len,
            src.as_ptr(),
            src.len() as std::ffi::c_ulong,
        )
    };
    if rc != libz_rs_sys::Z_OK {
        bail!("PFSC zlib decompression failed (code {rc})");
    }
    Ok(dst_len as usize)
}

fn read_up_to(r: &mut impl Read, buf: &mut [u8]) -> io::Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        match r.read(&mut buf[n..])? {
            0 => break,
            k => n += k,
        }
    }
    Ok(n)
}

fn read_exact_or_zero(r: &mut impl Read, buf: &mut [u8]) -> io::Result<()> {
    let n = read_up_to(r, buf)?;
    if n < buf.len() {
        buf[n..].fill(0);
    }
    Ok(())
}

fn u32_be(b: &[u8], off: usize) -> Result<u32> {
    let s = b
        .get(off..off + 4)
        .ok_or_else(|| anyhow!("unexpected EOF reading u32"))?;
    Ok(u32::from_be_bytes(s.try_into().unwrap()))
}

fn u64_be(b: &[u8], off: usize) -> Result<u64> {
    let s = b
        .get(off..off + 8)
        .ok_or_else(|| anyhow!("unexpected EOF reading u64"))?;
    Ok(u64::from_be_bytes(s.try_into().unwrap()))
}

fn u16_le(b: &[u8], off: usize) -> Result<u16> {
    let s = b
        .get(off..off + 2)
        .ok_or_else(|| anyhow!("unexpected EOF reading u16"))?;
    Ok(u16::from_le_bytes(s.try_into().unwrap()))
}

fn u32_le(b: &[u8], off: usize) -> Result<u32> {
    let s = b
        .get(off..off + 4)
        .ok_or_else(|| anyhow!("unexpected EOF reading u32"))?;
    Ok(u32::from_le_bytes(s.try_into().unwrap()))
}

fn u64_le(b: &[u8], off: usize) -> Result<u64> {
    let s = b
        .get(off..off + 8)
        .ok_or_else(|| anyhow!("unexpected EOF reading u64"))?;
    Ok(u64::from_le_bytes(s.try_into().unwrap()))
}

fn i32_le(b: &[u8], off: usize) -> Result<i32> {
    let s = b
        .get(off..off + 4)
        .ok_or_else(|| anyhow!("unexpected EOF reading i32"))?;
    Ok(i32::from_le_bytes(s.try_into().unwrap()))
}

fn i64_le(b: &[u8], off: usize) -> Result<i64> {
    let s = b
        .get(off..off + 8)
        .ok_or_else(|| anyhow!("unexpected EOF reading i64"))?;
    Ok(i64::from_le_bytes(s.try_into().unwrap()))
}
