use crate::models::{BookFormat, OpenLeafError};
use std::cmp::Ordering;
use std::fs::{self, File};
use std::io::{BufReader, Read, Write};
use std::path::Path;
use tar::Archive as TarArchive;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const IMAGE_EXTENSIONS: &[&str] = &[".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp"];

/// Returns `true` when a ZIP entry represents a supported raster comic page image.
pub fn is_supported_image_entry(name: &str) -> bool {
    if name.ends_with('/') || name.ends_with('\\') {
        return false;
    }
    let normalized = name.replace('\\', "/");
    if normalized.starts_with("__MACOSX/")
        || normalized.contains("/__MACOSX/")
        || normalized
            .rsplit('/')
            .next()
            .is_some_and(|base| base.starts_with("._"))
    {
        return false;
    }
    let lower = normalized.to_ascii_lowercase();
    IMAGE_EXTENSIONS.iter().any(|ext| lower.ends_with(ext))
}

/// Natural numeric sort comparator so `page2.jpg` orders before `page10.jpg`.
pub fn natural_cmp(a: &str, b: &str) -> Ordering {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    let mut i = 0usize;
    let mut j = 0usize;

    while i < ab.len() && j < bb.len() {
        let ca = ab[i];
        let cb = bb[j];
        if ca.is_ascii_digit() && cb.is_ascii_digit() {
            let mut ea = i;
            while ea < ab.len() && ab[ea].is_ascii_digit() {
                ea += 1;
            }
            let mut eb = j;
            while eb < bb.len() && bb[eb].is_ascii_digit() {
                eb += 1;
            }

            let num_a = &ab[i..ea];
            let num_b = &bb[j..eb];
            let trimmed_a = trim_leading_zeros(num_a);
            let trimmed_b = trim_leading_zeros(num_b);

            let cmp = trimmed_a
                .len()
                .cmp(&trimmed_b.len())
                .then_with(|| trimmed_a.cmp(trimmed_b))
                .then_with(|| num_a.len().cmp(&num_b.len()));
            if cmp != Ordering::Equal {
                return cmp;
            }
            i = ea;
            j = eb;
        } else {
            let la = ca.to_ascii_lowercase();
            let lb = cb.to_ascii_lowercase();
            if la != lb {
                return la.cmp(&lb);
            }
            if ca != cb {
                // Keep iteration consistent before falling back at tie break.
            }
            i += 1;
            j += 1;
        }
    }

    ab.len().cmp(&bb.len()).then_with(|| a.cmp(b))
}

fn trim_leading_zeros(digits: &[u8]) -> &[u8] {
    match digits.iter().position(|&b| b != b'0') {
        Some(pos) => &digits[pos..],
        None => b"0",
    }
}

/// Lists naturally ordered image entry names inside a `.cbz` (ZIP) or `.cbt` (TAR) archive.
pub fn list_comic_pages(path: &Path, format: BookFormat) -> Result<Vec<String>, OpenLeafError> {
    match format {
        BookFormat::Cbt => list_cbt_pages(path),
        _ => list_cbz_pages(path),
    }
}

/// Reads raw image bytes for `page_index` (0-based) from a `.cbz` or `.cbt` archive.
pub fn read_comic_page_bytes(
    path: &Path,
    format: BookFormat,
    page_index: u32,
) -> Result<Vec<u8>, OpenLeafError> {
    match format {
        BookFormat::Cbt => read_cbt_page_bytes(path, page_index),
        _ => read_cbz_page_bytes(path, page_index),
    }
}

/// Extracts the first page of a `.cbz` or `.cbt` comic archive to `dest_cover_path`.
pub fn extract_comic_cover(
    path: &Path,
    format: BookFormat,
    dest_cover_path: &Path,
) -> Result<bool, OpenLeafError> {
    let bytes = match read_comic_page_bytes(path, format, 0) {
        Ok(b) if !b.is_empty() => b,
        _ => return Ok(false),
    };
    if let Some(parent) = dest_cover_path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(dest_cover_path, bytes)?;
    Ok(true)
}

/// Lists naturally ordered image entry names inside a `.cbt` TAR comic archive.
pub fn list_cbt_pages(cbt_path: &Path) -> Result<Vec<String>, OpenLeafError> {
    let file = File::open(cbt_path)?;
    let mut archive = TarArchive::new(BufReader::new(file));
    let entries = archive
        .entries()
        .map_err(|e| OpenLeafError::Parse { detail: format!("Invalid CBT archive: {e}") })?;

    let mut pages = Vec::new();
    for entry_res in entries {
        let entry = entry_res
            .map_err(|e| OpenLeafError::Parse { detail: format!("CBT entry error: {e}") })?;
        if entry.header().entry_type().is_dir() {
            continue;
        }
        if let Ok(path) = entry.path() {
            let name = path.to_string_lossy().into_owned();
            if is_supported_image_entry(&name) {
                pages.push(name);
            }
        }
    }

    pages.sort_by(|a, b| natural_cmp(a, b));
    if pages.is_empty() {
        return Err(OpenLeafError::Parse {
            detail: "CBT archive contains no supported images (.jpg, .png, .webp, .gif)".into(),
        });
    }
    Ok(pages)
}

/// Reads raw image bytes for `page_index` (0-based) from a `.cbt` TAR archive.
pub fn read_cbt_page_bytes(cbt_path: &Path, page_index: u32) -> Result<Vec<u8>, OpenLeafError> {
    let pages = list_cbt_pages(cbt_path)?;
    let target = pages
        .get(page_index as usize)
        .ok_or_else(|| OpenLeafError::NotFound {
            detail: format!("Comic page {} out of bounds (total {})", page_index, pages.len()),
        })?;

    let file = File::open(cbt_path)?;
    let mut archive = TarArchive::new(BufReader::new(file));
    let entries = archive
        .entries()
        .map_err(|e| OpenLeafError::Parse { detail: format!("Invalid CBT archive: {e}") })?;

    for entry_res in entries {
        let mut entry = entry_res
            .map_err(|e| OpenLeafError::Parse { detail: format!("CBT entry error: {e}") })?;
        let name = entry
            .path()
            .map(|p| p.to_string_lossy().into_owned())
            .unwrap_or_default();
        if name == *target {
            let mut buf = Vec::new();
            entry.read_to_end(&mut buf)?;
            return Ok(buf);
        }
    }

    Err(OpenLeafError::NotFound {
        detail: format!("CBT page missing: {target}"),
    })
}

/// Lists naturally ordered image entry names inside a `.cbz` archive.
pub fn list_cbz_pages(cbz_path: &Path) -> Result<Vec<String>, OpenLeafError> {
    let file = File::open(cbz_path)?;
    let mut archive = ZipArchive::new(BufReader::new(file))
        .map_err(|e| OpenLeafError::Parse { detail: format!("Invalid CBZ archive: {e}") })?;

    let mut pages = Vec::new();
    for idx in 0..archive.len() {
        let entry = archive
            .by_index(idx)
            .map_err(|e| OpenLeafError::Parse { detail: format!("CBZ entry error: {e}") })?;
        let name = entry.name().to_string();
        if is_supported_image_entry(&name) {
            pages.push(name);
        }
    }

    pages.sort_by(|a, b| natural_cmp(a, b));
    if pages.is_empty() {
        return Err(OpenLeafError::Parse {
            detail: "CBZ archive contains no supported images (.jpg, .png, .webp, .gif)".into(),
        });
    }
    Ok(pages)
}

/// Reads the raw image bytes for page `page_index` (0-based) from a `.cbz` archive.
pub fn read_cbz_page_bytes(cbz_path: &Path, page_index: u32) -> Result<Vec<u8>, OpenLeafError> {
    let pages = list_cbz_pages(cbz_path)?;
    let target = pages
        .get(page_index as usize)
        .ok_or_else(|| OpenLeafError::NotFound {
            detail: format!("Comic page {} out of bounds (total {})", page_index, pages.len()),
        })?;

    let file = File::open(cbz_path)?;
    let mut archive = ZipArchive::new(BufReader::new(file))
        .map_err(|e| OpenLeafError::Parse { detail: format!("Invalid CBZ archive: {e}") })?;
    let mut entry = archive
        .by_name(target)
        .map_err(|e| OpenLeafError::NotFound { detail: format!("CBZ page missing: {e}") })?;

    let mut buf = Vec::with_capacity(entry.size() as usize);
    entry.read_to_end(&mut buf)?;
    Ok(buf)
}

/// Extracts the first page of a `.cbz` archive to `dest_cover_path` for library thumbnails.
pub fn extract_cbz_cover(cbz_path: &Path, dest_cover_path: &Path) -> Result<bool, OpenLeafError> {
    let bytes = match read_cbz_page_bytes(cbz_path, 0) {
        Ok(b) if !b.is_empty() => b,
        _ => return Ok(false),
    };
    if let Some(parent) = dest_cover_path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(dest_cover_path, bytes)?;
    Ok(true)
}

/// Packs local image files (in order) into a `.cbz` archive with zero-padded entry names.
pub fn create_cbz_from_images(
    dest_cbz_path: &Path,
    image_paths: &[String],
) -> Result<u32, OpenLeafError> {
    if image_paths.is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "No image files provided to pack into CBZ".into(),
        });
    }
    if let Some(parent) = dest_cbz_path.parent() {
        fs::create_dir_all(parent)?;
    }

    let tmp_path = dest_cbz_path.with_extension("cbz.tmp");
    let file = File::create(&tmp_path)?;
    let mut writer = ZipWriter::new(file);
    let options = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);

    let mut packed: u32 = 0;
    for (idx, raw_path) in image_paths.iter().enumerate() {
        let src = Path::new(raw_path.trim());
        let bytes = fs::read(src)?;
        if bytes.is_empty() {
            continue;
        }
        let ext = infer_image_ext(src, &bytes);
        let entry_name = format!("{:04}.{}", idx + 1, ext);
        writer
            .start_file(entry_name, options)
            .map_err(|e| OpenLeafError::Io { detail: e.to_string() })?;
        writer.write_all(&bytes)?;
        packed += 1;
    }

    if packed == 0 {
        drop(writer);
        let _ = fs::remove_file(&tmp_path);
        return Err(OpenLeafError::InvalidInput {
            detail: "All provided image files were empty".into(),
        });
    }

    writer
        .finish()
        .map_err(|e| OpenLeafError::Io { detail: e.to_string() })?;
    if dest_cbz_path.exists() {
        let _ = fs::remove_file(dest_cbz_path);
    }
    fs::rename(&tmp_path, dest_cbz_path)?;
    Ok(packed)
}

fn infer_image_ext(path: &Path, bytes: &[u8]) -> &'static str {
    if bytes.starts_with(b"\x89PNG\r\n\x1a\n") {
        return "png";
    }
    if bytes.starts_with(b"\xff\xd8\xff") {
        return "jpg";
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return "webp";
    }
    if bytes.starts_with(b"GIF87a") || bytes.starts_with(b"GIF89a") {
        return "gif";
    }
    match path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("png") => "png",
        Some("webp") => "webp",
        Some("gif") => "gif",
        Some("bmp") => "bmp",
        _ => "jpg",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn natural_sorting_orders_comic_pages_correctly() {
        let mut names = vec![
            "ch1/page10.jpg".to_string(),
            "ch1/page2.jpg".to_string(),
            "ch1/page1.jpg".to_string(),
            "__MACOSX/ch1/._page1.jpg".to_string(),
            "ch1/page003.png".to_string(),
        ];
        names.retain(|n| is_supported_image_entry(n));
        names.sort_by(|a, b| natural_cmp(a, b));
        assert_eq!(
            names,
            vec![
                "ch1/page1.jpg",
                "ch1/page2.jpg",
                "ch1/page003.png",
                "ch1/page10.jpg"
            ]
        );
    }

    #[test]
    fn packs_and_reads_cbz_roundtrip() {
        let dir = std::env::temp_dir().join("openleaf_cbz_test");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();

        let p1 = dir.join("img1.png");
        let p2 = dir.join("img2.jpg");
        fs::write(&p1, b"\x89PNG\r\n\x1a\nfake1").unwrap();
        fs::write(&p2, b"\xff\xd8\xfffake2").unwrap();

        let cbz = dir.join("chapter.cbz");
        let count = create_cbz_from_images(
            &cbz,
            &[p1.to_string_lossy().into(), p2.to_string_lossy().into()],
        )
        .unwrap();
        assert_eq!(count, 2);

        let pages = list_cbz_pages(&cbz).unwrap();
        assert_eq!(pages, vec!["0001.png", "0002.jpg"]);
        assert_eq!(read_cbz_page_bytes(&cbz, 0).unwrap(), b"\x89PNG\r\n\x1a\nfake1");
        assert_eq!(read_cbz_page_bytes(&cbz, 1).unwrap(), b"\xff\xd8\xfffake2");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reads_cbt_tar_pages_in_natural_order() {
        let dir = std::env::temp_dir().join(format!("openleaf_cbt_{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let cbt_path = dir.join("manga.cbt");
        {
            let file = File::create(&cbt_path).unwrap();
            let mut builder = tar::Builder::new(file);
            for (name, data) in [("page10.png", b"ten" as &[u8]), ("page2.jpg", b"two" as &[u8])] {
                let mut header = tar::Header::new_gnu();
                header.set_size(data.len() as u64);
                header.set_mode(0o644);
                header.set_cksum();
                builder.append_data(&mut header, name, data).unwrap();
            }
            builder.finish().unwrap();
        }
        let pages = list_comic_pages(&cbt_path, BookFormat::Cbt).unwrap();
        assert_eq!(pages, vec!["page2.jpg", "page10.png"]);
        assert_eq!(read_comic_page_bytes(&cbt_path, BookFormat::Cbt, 0).unwrap(), b"two");
        assert_eq!(read_comic_page_bytes(&cbt_path, BookFormat::Cbt, 1).unwrap(), b"ten");
        let _ = fs::remove_dir_all(&dir);
    }
}
