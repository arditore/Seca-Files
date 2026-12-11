//! Seca Files' native engine.
//!
//! One job, done where it is worth leaving Kotlin for: reading a file as fast as the storage
//! gives it and hashing it with BLAKE3. The duplicate finder hashes gigabytes, and on a phone
//! that loop decides whether the screen waits seconds or minutes. Everything else in the app —
//! listing, copying, the trash — stays in Kotlin, where Android's own APIs are.
//!
//! The functions take a file descriptor rather than a path. Kotlin opens the file, so the
//! permission checks, the Storage Access Framework and the errors all stay on the Android side;
//! this code only ever reads bytes it was handed, and never opens, writes or deletes anything.

use std::fs::File;
use std::io;
use std::panic::catch_unwind;

#[cfg(unix)]
pub mod jni;

/// How much is read at a time: large enough that the per-call cost disappears, small enough to
/// stay in the CPU's cache while BLAKE3 works on it.
const CHUNK: usize = 1 << 20;

/// The length BLAKE3 produces by default, and the only one this crate hands out.
pub const HASH_LEN: usize = 32;

/// A positional read. On Android and Linux this is `pread`, which leaves the descriptor's own
/// offset alone, so a descriptor shared with Kotlin is not disturbed and two hashes can run on
/// one file at once. The Windows branch exists only so the tests run on a developer's machine.
#[cfg(unix)]
fn read_at(file: &File, buffer: &mut [u8], offset: u64) -> io::Result<usize> {
    std::os::unix::fs::FileExt::read_at(file, buffer, offset)
}

#[cfg(windows)]
fn read_at(file: &File, buffer: &mut [u8], offset: u64) -> io::Result<usize> {
    std::os::windows::fs::FileExt::seek_read(file, buffer, offset)
}

/// Hashes `length` bytes from `offset`, or everything from `offset` when `length` is negative.
pub fn hash_range(file: &File, offset: u64, length: i64) -> io::Result<[u8; HASH_LEN]> {
    let mut hasher = blake3::Hasher::new();
    let mut buffer = vec![0u8; CHUNK];
    let mut position = offset;
    let mut remaining: Option<u64> = if length < 0 { None } else { Some(length as u64) };
    loop {
        let want = match remaining {
            Some(0) => break,
            Some(left) => left.min(CHUNK as u64) as usize,
            None => CHUNK,
        };
        let read = match read_at(file, &mut buffer[..want], position) {
            Ok(0) => break,
            Ok(read) => read,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        };
        hasher.update(&buffer[..read]);
        position += read as u64;
        if let Some(left) = remaining.as_mut() {
            *left -= read as u64;
        }
    }
    Ok(*hasher.finalize().as_bytes())
}

/// A cheap fingerprint for telling apart files of the same size before reading them whole: the
/// size, the first `sample` bytes and the last `sample` bytes.
///
/// Two files that differ almost always differ at one end — a header, a footer, a timestamp —
/// so this sorts out nearly every false candidate after reading a few kilobytes of each,
/// instead of every byte of every file that happened to share a size.
pub fn hash_sample(file: &File, size: u64, sample: u64) -> io::Result<[u8; HASH_LEN]> {
    let mut hasher = blake3::Hasher::new();
    hasher.update(&size.to_le_bytes());
    let head = sample.min(size);
    read_into(file, 0, head, &mut hasher)?;
    if size > head {
        let tail_start = size.saturating_sub(sample).max(head);
        read_into(file, tail_start, size - tail_start, &mut hasher)?;
    }
    Ok(*hasher.finalize().as_bytes())
}

fn read_into(file: &File, offset: u64, length: u64, hasher: &mut blake3::Hasher) -> io::Result<()> {
    let mut buffer = vec![0u8; length.min(CHUNK as u64) as usize];
    let mut position = offset;
    let mut left = length;
    while left > 0 {
        let want = left.min(buffer.len() as u64) as usize;
        match read_at(file, &mut buffer[..want], position) {
            // The file is shorter than it was said to be: it changed while being read. The
            // fingerprint of what is there now is still a fingerprint, and the full hash that
            // follows will tell the truth about it.
            Ok(0) => break,
            Ok(read) => {
                hasher.update(&buffer[..read]);
                position += read as u64;
                left -= read as u64;
            }
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
    Ok(())
}

/// Runs `f`, turning a panic into an error so it never unwinds across the JNI boundary, which
/// would be undefined behaviour.
#[cfg_attr(not(unix), allow(dead_code))]
pub(crate) fn guarded<T>(f: impl FnOnce() -> io::Result<T> + std::panic::UnwindSafe) -> io::Result<T> {
    catch_unwind(f).unwrap_or_else(|_| Err(io::Error::other("file_engine panicked")))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn temp_with(bytes: &[u8]) -> File {
        let path = std::env::temp_dir().join(format!("file_engine_{}_{}", std::process::id(), rand_suffix()));
        let mut file = File::options().read(true).write(true).create(true).truncate(true).open(&path).unwrap();
        file.write_all(bytes).unwrap();
        std::fs::remove_file(&path).ok();
        file
    }

    fn rand_suffix() -> u128 {
        std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()
    }

    #[test]
    fn whole_file_matches_blake3_reference() {
        let data: Vec<u8> = (0..3_000_000u32).map(|i| (i % 251) as u8).collect();
        let file = temp_with(&data);
        let ours = hash_range(&file, 0, -1).unwrap();
        assert_eq!(ours, *blake3::hash(&data).as_bytes());
    }

    #[test]
    fn a_range_hashes_only_that_range() {
        let data: Vec<u8> = (0..10_000u32).map(|i| (i % 7) as u8).collect();
        let file = temp_with(&data);
        let ours = hash_range(&file, 100, 500).unwrap();
        assert_eq!(ours, *blake3::hash(&data[100..600]).as_bytes());
    }

    #[test]
    fn an_empty_file_has_the_empty_hash() {
        let file = temp_with(&[]);
        assert_eq!(hash_range(&file, 0, -1).unwrap(), *blake3::hash(&[]).as_bytes());
    }

    #[test]
    fn the_file_is_left_open_for_its_owner() {
        let file = temp_with(b"still mine");
        hash_range(&file, 0, -1).unwrap();
        // Reading again through the same handle proves it was not closed.
        let mut again = [0u8; 5];
        read_at(&file, &mut again, 0).unwrap();
        assert_eq!(&again, b"still");
    }

    #[test]
    fn samples_tell_apart_files_that_differ_only_at_the_end() {
        let mut a = vec![0u8; 200_000];
        let mut b = a.clone();
        a[199_999] = 1;
        b[199_999] = 2;
        let fa = temp_with(&a);
        let fb = temp_with(&b);
        let sa = hash_sample(&fa, a.len() as u64, 4096).unwrap();
        let sb = hash_sample(&fb, b.len() as u64, 4096).unwrap();
        assert_ne!(sa, sb);
    }

    #[test]
    fn samples_of_identical_files_agree() {
        let data: Vec<u8> = (0..50_000u32).map(|i| (i * 31 % 256) as u8).collect();
        let fa = temp_with(&data);
        let fb = temp_with(&data);
        assert_eq!(
            hash_sample(&fa, data.len() as u64, 4096).unwrap(),
            hash_sample(&fb, data.len() as u64, 4096).unwrap(),
        );
    }

    #[test]
    fn a_file_smaller_than_two_samples_is_read_once() {
        let data = b"tiny";
        let file = temp_with(data);
        let mut expected = blake3::Hasher::new();
        expected.update(&(data.len() as u64).to_le_bytes());
        expected.update(data);
        assert_eq!(hash_sample(&file, data.len() as u64, 4096).unwrap(), *expected.finalize().as_bytes());
    }
}
