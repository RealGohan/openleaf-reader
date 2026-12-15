use crate::models::{BlockKind, ChapterContent, ChapterSummary, OpenLeafError, ReaderBlock};
use quick_xml::events::Event;
use quick_xml::Reader;
use std::collections::HashMap;
use std::fs::File;
use std::io::Read;
use std::path::Path;
use zip::ZipArchive;

/// Parsed metadata and spine extracted from an EPUB archive.
pub struct ParsedEpubMetadata {
    pub title: String,
    pub authors: Vec<String>,
    pub chapters: Vec<ChapterSummary>,
    pub spine_paths: Vec<String>,
}

/// Reads metadata, spine order, and chapter TOC from an EPUB file.
pub fn parse_epub_metadata(path: &Path) -> Result<ParsedEpubMetadata, OpenLeafError> {
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
        detail: format!("Invalid EPUB zip archive: {e}"),
    })?;

    let opf_path = locate_opf_path(&mut archive)?;
    let opf_dir = parent_zip_dir(&opf_path);
    let opf_xml = read_zip_text(&mut archive, &opf_path)?;
    let opf = parse_opf(&opf_xml, &opf_dir)?;

    let mut toc_map = HashMap::new();
    if let Some(nav_path) = &opf.nav_path {
        if let Ok(nav_xml) = read_zip_text(&mut archive, nav_path) {
            parse_nav_toc(&nav_xml, &parent_zip_dir(nav_path), &mut toc_map);
        }
    }
    if toc_map.is_empty() {
        if let Some(ncx_path) = &opf.ncx_path {
            if let Ok(ncx_xml) = read_zip_text(&mut archive, ncx_path) {
                parse_ncx_toc(&ncx_xml, &parent_zip_dir(ncx_path), &mut toc_map);
            }
        }
    }

    let spine_paths = if opf.spine_paths.is_empty() {
        fallback_html_entries(&mut archive)
    } else {
        opf.spine_paths
    };

    if spine_paths.is_empty() {
        return Err(OpenLeafError::Parse {
            detail: "EPUB contains no readable chapters".to_string(),
        });
    }

    let chapters = spine_paths
        .iter()
        .enumerate()
        .map(|(idx, p)| {
            let title = toc_map
                .get(p)
                .cloned()
                .unwrap_or_else(|| format!("Chapter {}", idx + 1));
            ChapterSummary {
                index: idx as u32,
                title,
            }
        })
        .collect();

    Ok(ParsedEpubMetadata {
        title: if opf.title.trim().is_empty() {
            path.file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("Untitled EPUB")
                .to_string()
        } else {
            opf.title
        },
        authors: opf.authors,
        chapters,
        spine_paths,
    })
}

/// Extracts and renders a single chapter of an EPUB into semantic reader blocks.
pub fn read_epub_chapter(path: &Path, chapter_index: u32) -> Result<ChapterContent, OpenLeafError> {
    let meta = parse_epub_metadata(path)?;
    let total = meta.spine_paths.len() as u32;
    let idx = (chapter_index as usize).min(meta.spine_paths.len().saturating_sub(1));

    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
        detail: format!("Invalid EPUB zip archive: {e}"),
    })?;

    let html = read_zip_text(&mut archive, &meta.spine_paths[idx])?;
    let mut blocks = html_to_blocks(&html);
    if blocks.is_empty() {
        blocks.push(ReaderBlock {
            kind: BlockKind::Heading2,
            text: meta
                .chapters
                .get(idx)
                .map(|c| c.title.clone())
                .unwrap_or_else(|| format!("Section {}", idx + 1)),
        });
        blocks.push(ReaderBlock {
            kind: BlockKind::Separator,
            text: "Illustration / Title Page — Swipe or tap right to continue →".to_string(),
        });
    }

    let chapter_title = meta
        .chapters
        .get(idx)
        .map(|c| c.title.clone())
        .unwrap_or_else(|| format!("Chapter {}", idx + 1));

    Ok(ChapterContent {
        chapter_index: idx as u32,
        total_chapters: total,
        title: chapter_title,
        blocks,
    })
}

struct OpfParsed {
    title: String,
    authors: Vec<String>,
    spine_paths: Vec<String>,
    nav_path: Option<String>,
    ncx_path: Option<String>,
}

fn locate_opf_path(archive: &mut ZipArchive<File>) -> Result<String, OpenLeafError> {
    if let Ok(container_xml) = read_zip_text(archive, "META-INF/container.xml") {
        let mut reader = Reader::from_str(&container_xml);
        let mut buf = Vec::new();
        while let Ok(ev) = reader.read_event_into(&mut buf) {
            match ev {
                Event::Start(e) | Event::Empty(e) if local_name(e.name().as_ref()) == b"rootfile" => {
                    if let Some(path) = attr_value(&e, b"full-path") {
                        return Ok(normalize_zip_path(&path));
                    }
                }
                Event::Eof => break,
                _ => {}
            }
            buf.clear();
        }
    }

    for i in 0..archive.len() {
        if let Ok(entry) = archive.by_index(i) {
            if entry.name().to_ascii_lowercase().ends_with(".opf") {
                return Ok(normalize_zip_path(entry.name()));
            }
        }
    }

    Err(OpenLeafError::Parse {
        detail: "Could not locate OPF package manifest in EPUB".to_string(),
    })
}

fn parse_opf(xml: &str, opf_dir: &str) -> Result<OpfParsed, OpenLeafError> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut title = String::new();
    let mut authors = Vec::new();
    let mut manifest: HashMap<String, String> = HashMap::new();
    let mut spine_ids = Vec::new();
    let mut nav_path = None;
    let mut ncx_path = None;
    let mut toc_attr: Option<String> = None;
    let mut current_tag: Option<Vec<u8>> = None;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let name = local_name(e.name().as_ref()).to_vec();
                match name.as_slice() {
                    b"item" => {
                        record_manifest_item(&e, opf_dir, &mut manifest, &mut nav_path, &mut ncx_path);
                    }
                    b"spine" => {
                        toc_attr = attr_value(&e, b"toc");
                    }
                    b"itemref" => {
                        if let Some(idref) = attr_value(&e, b"idref") {
                            spine_ids.push(idref);
                        }
                    }
                    _ => {
                        current_tag = Some(name);
                    }
                }
            }
            Ok(Event::Empty(e)) => {
                let qname = e.name();
                let name = local_name(qname.as_ref());
                if name == b"item" {
                    record_manifest_item(&e, opf_dir, &mut manifest, &mut nav_path, &mut ncx_path);
                } else if name == b"itemref" {
                    if let Some(idref) = attr_value(&e, b"idref") {
                        spine_ids.push(idref);
                    }
                }
            }
            Ok(Event::Text(t)) => {
                if let Some(tag) = &current_tag {
                    let txt = t.unescape().unwrap_or_default().trim().to_string();
                    if !txt.is_empty() {
                        if tag.as_slice() == b"title" && title.is_empty() {
                            title = txt;
                        } else if tag.as_slice() == b"creator" {
                            authors.push(txt);
                        }
                    }
                }
            }
            Ok(Event::End(_)) => {
                current_tag = None;
            }
            Ok(Event::Eof) => break,
            Err(e) => {
                return Err(OpenLeafError::Parse {
                    detail: format!("Failed to parse OPF XML: {e}"),
                })
            }
            _ => {}
        }
        buf.clear();
    }

    if ncx_path.is_none() {
        if let Some(toc_id) = toc_attr {
            ncx_path = manifest.get(&toc_id).cloned();
        }
    }

    let spine_paths = spine_ids
        .into_iter()
        .filter_map(|id| manifest.get(&id).cloned())
        .collect();

    Ok(OpfParsed {
        title,
        authors,
        spine_paths,
        nav_path,
        ncx_path,
    })
}

fn record_manifest_item(
    e: &quick_xml::events::BytesStart<'_>,
    opf_dir: &str,
    manifest: &mut HashMap<String, String>,
    nav_path: &mut Option<String>,
    ncx_path: &mut Option<String>,
) {
    let Some(id) = attr_value(e, b"id") else {
        return;
    };
    let Some(href) = attr_value(e, b"href") else {
        return;
    };
    let full = resolve_zip_path(opf_dir, &href);
    let props = attr_value(e, b"properties").unwrap_or_default();
    let media_type = attr_value(e, b"media-type").unwrap_or_default();

    if props.split_whitespace().any(|p| p == "nav") {
        *nav_path = Some(full.clone());
    }
    if media_type == "application/x-dtbncx+xml" || full.to_ascii_lowercase().ends_with(".ncx") {
        *ncx_path = Some(full.clone());
    }
    manifest.insert(id, full);
}

fn parse_nav_toc(xml: &str, nav_dir: &str, out: &mut HashMap<String, String>) {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut current_href: Option<String> = None;
    let mut label = String::new();

    while let Ok(ev) = reader.read_event_into(&mut buf) {
        match ev {
            Event::Start(e) if local_name(e.name().as_ref()) == b"a" => {
                current_href = attr_value(&e, b"href");
                label.clear();
            }
            Event::Text(t) if current_href.is_some() => {
                if let Ok(txt) = t.unescape() {
                    label.push_str(&txt);
                }
            }
            Event::End(e) if local_name(e.name().as_ref()) == b"a" => {
                if let Some(href) = current_href.take() {
                    let clean_label = normalize_ws(&label);
                    let resolved = resolve_zip_path(nav_dir, href.split('#').next().unwrap_or(""));
                    if !clean_label.is_empty() && !resolved.is_empty() {
                        out.entry(resolved).or_insert(clean_label);
                    }
                }
                label.clear();
            }
            Event::Eof => break,
            _ => {}
        }
        buf.clear();
    }
}

fn parse_ncx_toc(xml: &str, ncx_dir: &str, out: &mut HashMap<String, String>) {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut in_text = false;
    let mut current_label = String::new();

    while let Ok(ev) = reader.read_event_into(&mut buf) {
        match ev {
            Event::Start(e) => {
                let qname = e.name();
                let name = local_name(qname.as_ref());
                if name == b"text" {
                    in_text = true;
                    current_label.clear();
                } else if name == b"content" {
                    if let Some(src) = attr_value(&e, b"src") {
                        let clean = normalize_ws(&current_label);
                        let resolved = resolve_zip_path(ncx_dir, src.split('#').next().unwrap_or(""));
                        if !clean.is_empty() && !resolved.is_empty() {
                            out.entry(resolved).or_insert(clean);
                        }
                    }
                }
            }
            Event::Empty(e) if local_name(e.name().as_ref()) == b"content" => {
                if let Some(src) = attr_value(&e, b"src") {
                    let clean = normalize_ws(&current_label);
                    let resolved = resolve_zip_path(ncx_dir, src.split('#').next().unwrap_or(""));
                    if !clean.is_empty() && !resolved.is_empty() {
                        out.entry(resolved).or_insert(clean);
                    }
                }
            }
            Event::Text(t) if in_text => {
                if let Ok(txt) = t.unescape() {
                    current_label.push_str(&txt);
                }
            }
            Event::End(e) if local_name(e.name().as_ref()) == b"text" => {
                in_text = false;
            }
            Event::Eof => break,
            _ => {}
        }
        buf.clear();
    }
}

fn fallback_html_entries(archive: &mut ZipArchive<File>) -> Vec<String> {
    let mut entries = Vec::new();
    for i in 0..archive.len() {
        if let Ok(entry) = archive.by_index(i) {
            let lower = entry.name().to_ascii_lowercase();
            if (lower.ends_with(".xhtml") || lower.ends_with(".html") || lower.ends_with(".htm"))
                && !lower.contains("nav")
            {
                entries.push(normalize_zip_path(entry.name()));
            }
        }
    }
    entries.sort();
    entries
}

/// Converts chapter XHTML/HTML into semantic `ReaderBlock`s while skipping style/script trees.
pub fn html_to_blocks(html: &str) -> Vec<ReaderBlock> {
    let mut reader = Reader::from_str(html);
    reader.config_mut().check_end_names = false;
    let mut buf = Vec::new();
    let mut blocks = Vec::new();
    let mut skip_depth: u32 = 0;
    let mut current_kind = BlockKind::Paragraph;
    let mut current_text = String::new();

    let flush = |blocks: &mut Vec<ReaderBlock>, kind: BlockKind, text: &mut String| {
        let cleaned = normalize_ws(text);
        if !cleaned.is_empty() {
            blocks.push(ReaderBlock {
                kind,
                text: cleaned,
            });
        }
        text.clear();
    };

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if matches!(tag.as_slice(), b"head" | b"script" | b"style" | b"svg") {
                    skip_depth += 1;
                } else if skip_depth == 0 {
                    match tag.as_slice() {
                        b"h1" | b"h2" => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Heading1;
                        }
                        b"h3" | b"h4" | b"h5" | b"h6" => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Heading2;
                        }
                        b"blockquote" => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Quote;
                        }
                        b"p" | b"div" | b"li" => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Paragraph;
                        }
                        b"br" => current_text.push('\n'),
                        _ => {}
                    }
                }
            }
            Ok(Event::Empty(e)) if skip_depth == 0 => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if tag.as_slice() == b"br" {
                    current_text.push('\n');
                } else if tag.as_slice() == b"hr" {
                    flush(&mut blocks, current_kind, &mut current_text);
                    blocks.push(ReaderBlock {
                        kind: BlockKind::Separator,
                        text: "* * *".to_string(),
                    });
                } else if tag.as_slice() == b"img" {
                    if let Some(alt) = attr_value(&e, b"alt") {
                        let clean = normalize_ws(&alt);
                        if !clean.is_empty() && !clean.eq_ignore_ascii_case("cover") {
                            flush(&mut blocks, current_kind, &mut current_text);
                            blocks.push(ReaderBlock {
                                kind: BlockKind::Quote,
                                text: format!("[Image: {clean}]"),
                            });
                        }
                    }
                }
            }
            Ok(Event::Text(t)) if skip_depth == 0 => {
                if let Ok(raw) = std::str::from_utf8(t.as_ref()) {
                    current_text.push_str(&decode_html_entities(raw));
                }
            }
            Ok(Event::CData(t)) if skip_depth == 0 => {
                if let Ok(raw) = std::str::from_utf8(t.as_ref()) {
                    current_text.push_str(raw);
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if matches!(tag.as_slice(), b"head" | b"script" | b"style" | b"svg") {
                    skip_depth = skip_depth.saturating_sub(1);
                } else if skip_depth == 0
                    && matches!(
                        tag.as_slice(),
                        b"h1" | b"h2" | b"h3" | b"h4" | b"h5" | b"h6" | b"blockquote" | b"p" | b"div" | b"li"
                    )
                {
                    flush(&mut blocks, current_kind, &mut current_text);
                    current_kind = BlockKind::Paragraph;
                }
            }
            Ok(Event::Eof) => break,
            Err(_) => {
                // Keep scanning past malformed HTML quirks instead of truncating the chapter.
            }
            _ => {}
        }
        buf.clear();
    }

    flush(&mut blocks, current_kind, &mut current_text);
    blocks
}

fn decode_html_entities(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut rest = raw;
    while let Some(amp) = rest.find('&') {
        out.push_str(&rest[..amp]);
        let after = &rest[amp + 1..];
        if let Some(semi) = after.find(';').filter(|idx| *idx <= 12) {
            let entity = &after[..semi];
            if let Some(decoded) = decode_named_entity(entity) {
                out.push_str(&decoded);
                rest = &after[semi + 1..];
                continue;
            }
        }
        out.push('&');
        rest = after;
    }
    out.push_str(rest);
    out
}

fn decode_named_entity(name: &str) -> Option<String> {
    match name {
        "nbsp" => Some(" ".into()),
        "mdash" => Some("—".into()),
        "ndash" => Some("–".into()),
        "rsquo" => Some("’".into()),
        "lsquo" => Some("‘".into()),
        "rdquo" => Some("”".into()),
        "ldquo" => Some("“".into()),
        "hellip" => Some("…".into()),
        "amp" => Some("&".into()),
        "lt" => Some("<".into()),
        "gt" => Some(">".into()),
        "quot" => Some("\"".into()),
        "apos" => Some("'".into()),
        _ if name.starts_with('#') => {
            let code = if let Some(hex) = name.strip_prefix("#x").or_else(|| name.strip_prefix("#X")) {
                u32::from_str_radix(hex, 16).ok()
            } else {
                name[1..].parse::<u32>().ok()
            };
            code.and_then(char::from_u32).map(|c| c.to_string())
        }
        _ => None,
    }
}

fn read_zip_text(archive: &mut ZipArchive<File>, path: &str) -> Result<String, OpenLeafError> {
    let normalized = normalize_zip_path(path);
    let decoded = urlencoding::decode(&normalized)
        .map(|s| s.into_owned())
        .unwrap_or_else(|_| normalized.clone());

    if let Ok(mut entry) = archive.by_name(&normalized) {
        let mut text = String::new();
        entry.read_to_string(&mut text)?;
        return Ok(text);
    }
    let mut entry = archive
        .by_name(&decoded)
        .map_err(|_| OpenLeafError::NotFound {
            detail: format!("Missing EPUB entry: {normalized}"),
        })?;
    let mut text = String::new();
    entry.read_to_string(&mut text)?;
    Ok(text)
}

fn local_name(bytes: &[u8]) -> &[u8] {
    bytes.rsplit(|b| *b == b':').next().unwrap_or(bytes)
}

fn attr_value(e: &quick_xml::events::BytesStart<'_>, target: &[u8]) -> Option<String> {
    for attr in e.attributes().flatten() {
        if local_name(attr.key.as_ref()) == target {
            return attr.unescape_value().ok().map(|s| s.into_owned());
        }
    }
    None
}

fn normalize_zip_path(path: &str) -> String {
    let replaced = path.replace('\\', "/");
    let mut parts = Vec::new();
    for seg in replaced.split('/') {
        match seg {
            "" | "." => {}
            ".." => {
                parts.pop();
            }
            s => parts.push(s),
        }
    }
    parts.join("/")
}

fn parent_zip_dir(path: &str) -> String {
    match path.rsplit_once('/') {
        Some((dir, _)) => dir.to_string(),
        None => String::new(),
    }
}

fn resolve_zip_path(base_dir: &str, rel: &str) -> String {
    if base_dir.is_empty() {
        normalize_zip_path(rel)
    } else {
        normalize_zip_path(&format!("{base_dir}/{rel}"))
    }
}

fn normalize_ws(input: &str) -> String {
    input
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .trim()
        .to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use zip::write::SimpleFileOptions;

    #[test]
    fn parses_minimal_epub_and_renders_chapter() {
        let epub_path = std::env::temp_dir().join(format!("openleaf_test_{}.epub", uuid::Uuid::new_v4()));
        {
            let file = File::create(&epub_path).unwrap();
            let mut zip = zip::ZipWriter::new(file);
            let opts = SimpleFileOptions::default();

            zip.start_file("META-INF/container.xml", opts).unwrap();
            zip.write_all(
                br#"<?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/content.opf", opts).unwrap();
            zip.write_all(
                br#"<?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Sample Rust Book</dc:title>
                    <dc:creator>Ada Lovelace</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                  </spine>
                </package>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/nav.xhtml", opts).unwrap();
            zip.write_all(
                br#"<html xmlns="http://www.w3.org/1999/xhtml"><body><nav><ol><li><a href="ch1.xhtml">Chapter One: Beginnings</a></li></ol></nav></body></html>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/ch1.xhtml", opts).unwrap();
            zip.write_all(
                br#"<html xmlns="http://www.w3.org/1999/xhtml"><head><style>body{}</style></head><body><h1>Chapter One</h1><p>Hello &mdash; world!</p><blockquote>A timeless quote.</blockquote></body></html>"#,
            )
            .unwrap();
            zip.finish().unwrap();
        }

        let meta = parse_epub_metadata(&epub_path).unwrap();
        assert_eq!(meta.title, "Sample Rust Book");
        assert_eq!(meta.authors, vec!["Ada Lovelace"]);
        assert_eq!(meta.chapters.len(), 1);
        assert_eq!(meta.chapters[0].title, "Chapter One: Beginnings");

        let ch = read_epub_chapter(&epub_path, 0).unwrap();
        assert_eq!(ch.blocks.len(), 3);
        assert_eq!(ch.blocks[0].kind, BlockKind::Heading1);
        assert_eq!(ch.blocks[1].text, "Hello — world!");
        assert_eq!(ch.blocks[2].kind, BlockKind::Quote);

        let _ = std::fs::remove_file(epub_path);
    }
}
