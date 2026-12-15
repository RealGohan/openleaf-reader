use crate::models::{
    BlockKind, BookSearchHit, ChapterContent, ChapterSummary, OpenLeafError, ReaderBlock,
};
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

    let chapter_path = &meta.spine_paths[idx];
    let chapter_dir = parent_zip_dir(chapter_path);
    let html = read_zip_text(&mut archive, chapter_path)?;
    let mut blocks = html_to_blocks_with_base(&html, &chapter_dir);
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

/// Searches all spine chapters in an EPUB file for case-insensitive text matches.
pub fn search_epub_book(path: &Path, query: &str) -> Result<Vec<BookSearchHit>, OpenLeafError> {
    let needle = query.trim().to_ascii_lowercase();
    if needle.is_empty() {
        return Ok(Vec::new());
    }
    let meta = parse_epub_metadata(path)?;
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
        detail: format!("Invalid EPUB zip archive: {e}"),
    })?;

    let mut hits = Vec::new();
    for (idx, chapter_path) in meta.spine_paths.iter().enumerate() {
        let Ok(html) = read_zip_text(&mut archive, chapter_path) else {
            continue;
        };
        let blocks = html_to_blocks_with_base(&html, &parent_zip_dir(chapter_path));
        let ch_title = meta
            .chapters
            .get(idx)
            .map(|c| c.title.clone())
            .unwrap_or_else(|| format!("Chapter {}", idx + 1));
        let total_blocks = blocks.len().max(1);
        for (b_idx, block) in blocks.iter().enumerate() {
            if block.kind == BlockKind::Image || block.kind == BlockKind::Separator {
                continue;
            }
            if let Some(byte_pos) = block.text.to_ascii_lowercase().find(&needle) {
                hits.push(BookSearchHit {
                    chapter_index: idx as u32,
                    chapter_title: ch_title.clone(),
                    snippet: crate::fb2::extract_context_snippet(&block.text, byte_pos, needle.len()),
                    scroll_offset: (b_idx as f64) / (total_blocks as f64),
                });
                if hits.len() >= 60 {
                    return Ok(hits);
                }
            }
        }
    }
    Ok(hits)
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

/// Reads raw bytes for an image resource inside an EPUB ZIP archive.
pub fn read_epub_image(epub_path: &Path, entry_path: &str) -> Result<Vec<u8>, OpenLeafError> {
    let file = File::open(epub_path)?;
    let mut archive = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
        detail: format!("Invalid EPUB zip archive: {e}"),
    })?;
    read_zip_bytes(&mut archive, entry_path)
}

/// Extracts the cover image declared in an EPUB's OPF manifest to `dest_cover_path`.
pub fn extract_epub_cover(epub_path: &Path, dest_cover_path: &Path) -> Result<bool, OpenLeafError> {
    let file = File::open(epub_path)?;
    let mut archive = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
        detail: format!("Invalid EPUB zip archive: {e}"),
    })?;
    let opf_path = locate_opf_path(&mut archive)?;
    let opf_dir = parent_zip_dir(&opf_path);
    let opf_xml = read_zip_text(&mut archive, &opf_path)?;
    let Some(cover_entry) = find_epub_cover_path(&opf_xml, &opf_dir) else {
        return Ok(false);
    };
    let Ok(bytes) = read_zip_bytes(&mut archive, &cover_entry) else {
        return Ok(false);
    };
    if bytes.is_empty() {
        return Ok(false);
    }
    if let Some(parent) = dest_cover_path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::write(dest_cover_path, bytes)?;
    Ok(true)
}

fn find_epub_cover_path(xml: &str, opf_dir: &str) -> Option<String> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut cover_meta_id: Option<String> = None;
    let mut cover_prop_path: Option<String> = None;
    let mut cover_name_path: Option<String> = None;
    let mut first_raster_img: Option<String> = None;
    let mut manifest_items: HashMap<String, (String, String)> = HashMap::new();

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) | Ok(Event::Empty(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if tag.as_slice() == b"meta" {
                    let name = attr_value(&e, b"name").unwrap_or_default().to_ascii_lowercase();
                    if name == "cover" {
                        if let Some(content) = attr_value(&e, b"content") {
                            if !content.trim().is_empty() {
                                cover_meta_id = Some(content.trim().to_string());
                            }
                        }
                    }
                } else if tag.as_slice() == b"item" {
                    let id = attr_value(&e, b"id").unwrap_or_default();
                    let href = attr_value(&e, b"href").unwrap_or_default();
                    let props = attr_value(&e, b"properties").unwrap_or_default();
                    let media_type = attr_value(&e, b"media-type").unwrap_or_default().to_ascii_lowercase();
                    if !href.is_empty() {
                        let full = resolve_zip_path(opf_dir, &href);
                        let is_raster = media_type.starts_with("image/") && !media_type.contains("svg");
                        if is_raster {
                            if props.split_whitespace().any(|p| p == "cover-image") && cover_prop_path.is_none() {
                                cover_prop_path = Some(full.clone());
                            }
                            if (id.to_ascii_lowercase().contains("cover") || href.to_ascii_lowercase().contains("cover"))
                                && cover_name_path.is_none()
                            {
                                cover_name_path = Some(full.clone());
                            }
                            if first_raster_img.is_none() {
                                first_raster_img = Some(full.clone());
                            }
                        }
                        if !id.is_empty() {
                            manifest_items.insert(id, (full, media_type));
                        }
                    }
                }
            }
            Ok(Event::Eof) => break,
            Err(_) => break,
            _ => {}
        }
        buf.clear();
    }

    cover_prop_path
        .or_else(|| {
            cover_meta_id.and_then(|id| {
                manifest_items
                    .get(&id)
                    .filter(|(_, mt)| mt.starts_with("image/") && !mt.contains("svg"))
                    .map(|(p, _)| p.clone())
            })
        })
        .or(cover_name_path)
        .or(first_raster_img)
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
/// Converts chapter XHTML/HTML into semantic reader blocks (`Heading1`, `Heading2`, `Paragraph`, `Quote`, `Image`, `Separator`).
pub fn html_to_blocks(html: &str) -> Vec<ReaderBlock> {
    html_to_blocks_with_base(html, "")
}

/// Converts chapter XHTML/HTML into semantic reader blocks, resolving relative image URLs against `base_dir`.
pub fn html_to_blocks_with_base(html: &str, base_dir: &str) -> Vec<ReaderBlock> {
    let mut reader = Reader::from_str(html);
    reader.config_mut().check_end_names = false;
    let mut buf = Vec::new();
    let mut blocks = Vec::new();
    let mut skip_depth: u32 = 0;
    let mut svg_depth: u32 = 0;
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

    let push_image_or_alt = |e: &quick_xml::events::BytesStart<'_>,
                                 blocks: &mut Vec<ReaderBlock>,
                                 current_kind: BlockKind,
                                 current_text: &mut String| {
        let raw_src = attr_value(e, b"src")
            .or_else(|| attr_value(e, b"href"))
            .or_else(|| attr_value(e, b"data-src"));
        if let Some(raw) = raw_src {
            let trimmed = raw.split('#').next().unwrap_or("").trim();
            let lower = trimmed.to_ascii_lowercase();
            if !trimmed.is_empty()
                && !lower.starts_with("data:")
                && !lower.starts_with("http://")
                && !lower.starts_with("https://")
                && !lower.ends_with(".svg")
            {
                flush(blocks, current_kind, current_text);
                let clean_rel = trimmed.trim_start_matches('/');
                let resolved = if trimmed.starts_with('/') {
                    clean_rel.to_string()
                } else {
                    resolve_zip_path(base_dir, clean_rel)
                };
                if !resolved.is_empty() {
                    blocks.push(ReaderBlock {
                        kind: BlockKind::Image,
                        text: resolved,
                    });
                    return;
                }
            }
        }
        if let Some(alt) = attr_value(e, b"alt") {
            let clean = normalize_ws(&alt);
            if !clean.is_empty() && !clean.eq_ignore_ascii_case("cover") {
                flush(blocks, current_kind, current_text);
                blocks.push(ReaderBlock {
                    kind: BlockKind::Quote,
                    text: format!("[Image: {clean}]"),
                });
            }
        }
    };

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if matches!(tag.as_slice(), b"head" | b"script" | b"style") {
                    skip_depth += 1;
                } else if tag.as_slice() == b"svg" {
                    svg_depth += 1;
                } else if skip_depth == 0 {
                    match tag.as_slice() {
                        b"img" | b"image" => {
                            push_image_or_alt(&e, &mut blocks, current_kind, &mut current_text);
                        }
                        b"h1" | b"h2" if svg_depth == 0 => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Heading1;
                        }
                        b"h3" | b"h4" | b"h5" | b"h6" if svg_depth == 0 => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Heading2;
                        }
                        b"blockquote" if svg_depth == 0 => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Quote;
                        }
                        b"p" | b"div" | b"li" if svg_depth == 0 => {
                            flush(&mut blocks, current_kind, &mut current_text);
                            current_kind = BlockKind::Paragraph;
                        }
                        b"br" if svg_depth == 0 => current_text.push('\n'),
                        _ => {}
                    }
                }
            }
            Ok(Event::Empty(e)) if skip_depth == 0 => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if tag.as_slice() == b"br" && svg_depth == 0 {
                    current_text.push('\n');
                } else if tag.as_slice() == b"hr" && svg_depth == 0 {
                    flush(&mut blocks, current_kind, &mut current_text);
                    blocks.push(ReaderBlock {
                        kind: BlockKind::Separator,
                        text: "* * *".to_string(),
                    });
                } else if matches!(tag.as_slice(), b"img" | b"image") {
                    push_image_or_alt(&e, &mut blocks, current_kind, &mut current_text);
                }
            }
            Ok(Event::Text(t)) if skip_depth == 0 && svg_depth == 0 => {
                if let Ok(raw) = std::str::from_utf8(t.as_ref()) {
                    current_text.push_str(&decode_html_entities(raw));
                }
            }
            Ok(Event::CData(t)) if skip_depth == 0 && svg_depth == 0 => {
                if let Ok(raw) = std::str::from_utf8(t.as_ref()) {
                    current_text.push_str(raw);
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if matches!(tag.as_slice(), b"head" | b"script" | b"style") {
                    skip_depth = skip_depth.saturating_sub(1);
                } else if tag.as_slice() == b"svg" {
                    svg_depth = svg_depth.saturating_sub(1);
                } else if skip_depth == 0
                    && svg_depth == 0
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
    let bytes = read_zip_bytes(archive, path)?;
    Ok(String::from_utf8_lossy(&bytes).into_owned())
}

fn read_zip_bytes(archive: &mut ZipArchive<File>, path: &str) -> Result<Vec<u8>, OpenLeafError> {
    let normalized = normalize_zip_path(path);
    let decoded = urlencoding::decode(&normalized)
        .map(|s| s.into_owned())
        .unwrap_or_else(|_| normalized.clone());

    if let Ok(mut entry) = archive.by_name(&normalized) {
        let mut bytes = Vec::with_capacity(entry.size() as usize);
        entry.read_to_end(&mut bytes)?;
        return Ok(bytes);
    }
    if decoded != normalized {
        if let Ok(mut entry) = archive.by_name(&decoded) {
            let mut bytes = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut bytes)?;
            return Ok(bytes);
        }
    }

    let mut case_match: Option<String> = None;
    let mut suffix_match: Option<String> = None;
    let want_lower = decoded.to_ascii_lowercase();
    let want_base = want_lower.rsplit('/').next().unwrap_or(&want_lower);
    for i in 0..archive.len() {
        if let Ok(entry) = archive.by_index(i) {
            let name = entry.name().to_string();
            let norm_name = normalize_zip_path(&name);
            let lower_name = norm_name.to_ascii_lowercase();
            if lower_name == want_lower {
                case_match = Some(name);
                break;
            }
            if suffix_match.is_none()
                && !want_base.is_empty()
                && lower_name.rsplit('/').next() == Some(want_base)
            {
                suffix_match = Some(name);
            }
        }
    }

    if let Some(matched) = case_match.or(suffix_match) {
        let mut entry = archive.by_name(&matched).map_err(|_| OpenLeafError::NotFound {
            detail: format!("Missing EPUB entry: {normalized}"),
        })?;
        let mut bytes = Vec::with_capacity(entry.size() as usize);
        entry.read_to_end(&mut bytes)?;
        return Ok(bytes);
    }

    Err(OpenLeafError::NotFound {
        detail: format!("Missing EPUB entry: {normalized}"),
    })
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

    #[test]
    fn extracts_epub_images_svg_images_and_cover() {
        let epub_path =
            std::env::temp_dir().join(format!("openleaf_comic_epub_{}.epub", uuid::Uuid::new_v4()));
        {
            let file = File::create(&epub_path).unwrap();
            let mut zip = zip::ZipWriter::new(file);
            let opts = SimpleFileOptions::default();

            zip.start_file("META-INF/container.xml", opts).unwrap();
            zip.write_all(
                br#"<?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/content.opf", opts).unwrap();
            zip.write_all(
                br#"<?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Illustrated Comic EPUB</dc:title>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="img1" href="Images/panel1.png" media-type="image/png" properties="cover-image"/>
                    <item id="img2" href="Images/panel2.jpg" media-type="image/jpeg"/>
                  </manifest>
                  <spine><itemref idref="ch1"/></spine>
                </package>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/Text/ch1.xhtml", opts).unwrap();
            zip.write_all(
                br#"<html xmlns="http://www.w3.org/1999/xhtml" xmlns:xlink="http://www.w3.org/1999/xlink">
                <body>
                  <img src="../Images/panel1.png" alt="Cover"/>
                  <svg viewBox="0 0 800 1200"><title>Ignored SVG text</title><image xlink:href="../Images/panel2.jpg" width="800" height="1200"/></svg>
                </body></html>"#,
            )
            .unwrap();

            zip.start_file("OEBPS/Images/panel1.png", opts).unwrap();
            zip.write_all(b"\x89PNG\r\n\x1a\np1").unwrap();
            zip.start_file("OEBPS/Images/panel2.jpg", opts).unwrap();
            zip.write_all(b"\xff\xd8\xffp2").unwrap();
            zip.finish().unwrap();
        }

        let ch = read_epub_chapter(&epub_path, 0).unwrap();
        assert_eq!(ch.blocks.len(), 2);
        assert_eq!(ch.blocks[0].kind, BlockKind::Image);
        assert_eq!(ch.blocks[0].text, "OEBPS/Images/panel1.png");
        assert_eq!(ch.blocks[1].kind, BlockKind::Image);
        assert_eq!(ch.blocks[1].text, "OEBPS/Images/panel2.jpg");

        assert_eq!(
            read_epub_image(&epub_path, &ch.blocks[1].text).unwrap(),
            b"\xff\xd8\xffp2"
        );

        let cover_out = std::env::temp_dir().join(format!("openleaf_cov_{}.png", uuid::Uuid::new_v4()));
        assert!(extract_epub_cover(&epub_path, &cover_out).unwrap());
        assert_eq!(std::fs::read(&cover_out).unwrap(), b"\x89PNG\r\n\x1a\np1");

        let _ = std::fs::remove_file(cover_out);
        let _ = std::fs::remove_file(epub_path);
    }
}
