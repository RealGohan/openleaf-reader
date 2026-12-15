use crate::models::{
    BlockKind, BookSearchHit, ChapterContent, ChapterSummary, OpenLeafError, ReaderBlock,
};
use base64::engine::general_purpose::STANDARD as BASE64_STANDARD;
use base64::Engine;
use quick_xml::events::Event;
use quick_xml::Reader;
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Read;
use std::path::Path;
use zip::ZipArchive;

/// Parsed FictionBook (`.fb2` / `.fb2.zip`) metadata, chapters, and binary resources.
pub struct ParsedFb2 {
    pub title: String,
    pub authors: Vec<String>,
    pub cover_id: Option<String>,
    pub chapters: Vec<ChapterSummary>,
    pub chapter_blocks: Vec<Vec<ReaderBlock>>,
    pub binaries: HashMap<String, Vec<u8>>,
}

/// Parses an `.fb2` or zipped `.fb2.zip` document into chapters and embedded images.
pub fn parse_fb2(path: &Path) -> Result<ParsedFb2, OpenLeafError> {
    let xml = read_fb2_xml(path)?;
    parse_fb2_str(&xml, path)
}

/// Parses only metadata & chapter TOC for a FictionBook file.
pub fn parse_fb2_chapters(path: &Path) -> Result<Vec<ChapterSummary>, OpenLeafError> {
    Ok(parse_fb2(path)?.chapters)
}

/// Reads a single chapter from a FictionBook file.
pub fn read_fb2_chapter(path: &Path, chapter_index: u32) -> Result<ChapterContent, OpenLeafError> {
    let parsed = parse_fb2(path)?;
    let total = parsed.chapters.len().max(1) as u32;
    let idx = (chapter_index as usize).min(parsed.chapters.len().saturating_sub(1));
    let title = parsed
        .chapters
        .get(idx)
        .map(|c| c.title.clone())
        .unwrap_or_else(|| format!("Section {}", idx + 1));
    let blocks = parsed
        .chapter_blocks
        .get(idx)
        .cloned()
        .unwrap_or_default();

    Ok(ChapterContent {
        chapter_index: idx as u32,
        total_chapters: total,
        title,
        blocks,
    })
}

/// Reads raw decoded bytes for an embedded `<binary>` image in an `.fb2` file.
pub fn read_fb2_image(path: &Path, image_id: &str) -> Result<Vec<u8>, OpenLeafError> {
    let parsed = parse_fb2(path)?;
    let clean = image_id.trim().trim_start_matches('#');
    parsed
        .binaries
        .get(clean)
        .cloned()
        .ok_or_else(|| OpenLeafError::NotFound {
            detail: format!("FB2 binary image '{clean}' not found"),
        })
}

/// Extracts the FB2 cover image to `dest_cover_path`.
pub fn extract_fb2_cover(path: &Path, dest_cover_path: &Path) -> Result<bool, OpenLeafError> {
    let parsed = parse_fb2(path)?;
    let bytes = parsed
        .cover_id
        .as_deref()
        .and_then(|id| parsed.binaries.get(id.trim_start_matches('#')))
        .or_else(|| parsed.binaries.values().next());
    let Some(img) = bytes else {
        return Ok(false);
    };
    if img.is_empty() {
        return Ok(false);
    }
    if let Some(parent) = dest_cover_path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(dest_cover_path, img)?;
    Ok(true)
}

/// Searches all sections inside an `.fb2` file for case-insensitive matches.
pub fn search_fb2_book(path: &Path, query: &str) -> Result<Vec<BookSearchHit>, OpenLeafError> {
    let needle = query.trim().to_ascii_lowercase();
    if needle.is_empty() {
        return Ok(Vec::new());
    }
    let parsed = parse_fb2(path)?;
    let mut hits = Vec::new();
    for (idx, blocks) in parsed.chapter_blocks.iter().enumerate() {
        let ch_title = parsed
            .chapters
            .get(idx)
            .map(|c| c.title.clone())
            .unwrap_or_else(|| format!("Section {}", idx + 1));
        let total_blocks = blocks.len().max(1);
        for (b_idx, block) in blocks.iter().enumerate() {
            if block.kind == BlockKind::Image || block.kind == BlockKind::Separator {
                continue;
            }
            if let Some(byte_pos) = block.text.to_ascii_lowercase().find(&needle) {
                hits.push(BookSearchHit {
                    chapter_index: idx as u32,
                    chapter_title: ch_title.clone(),
                    snippet: extract_context_snippet(&block.text, byte_pos, needle.len()),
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

pub(crate) fn extract_context_snippet(text: &str, byte_pos: usize, match_len: usize) -> String {
    let chars: Vec<(usize, char)> = text.char_indices().collect();
    let start_char = chars
        .iter()
        .position(|(b, _)| *b >= byte_pos)
        .unwrap_or(0);
    let end_byte = byte_pos + match_len;
    let end_char = chars
        .iter()
        .position(|(b, _)| *b >= end_byte)
        .unwrap_or(chars.len());
    let win_start = start_char.saturating_sub(36);
    let win_end = (end_char + 48).min(chars.len());
    let s: String = chars[win_start..win_end].iter().map(|(_, c)| *c).collect();
    let prefix = if win_start > 0 { "…" } else { "" };
    let suffix = if win_end < chars.len() { "…" } else { "" };
    format!("{prefix}{}{suffix}", s.trim())
}

fn read_fb2_xml(path: &Path) -> Result<String, OpenLeafError> {
    let raw = fs::read(path)?;
    if raw.len() >= 4 && &raw[..4] == b"PK\x03\x04" {
        let file = File::open(path)?;
        let mut zip = ZipArchive::new(file).map_err(|e| OpenLeafError::Parse {
            detail: format!("Invalid FB2 ZIP archive: {e}"),
        })?;
        let entry_count = zip.len();
        for i in 0..entry_count {
            if let Ok(mut entry) = zip.by_index(i) {
                let name = entry.name().to_ascii_lowercase();
                if name.ends_with(".fb2") || entry_count == 1 {
                    let mut buf = Vec::new();
                    entry.read_to_end(&mut buf)?;
                    return Ok(decode_xml_bytes(&buf));
                }
            }
        }
        return Err(OpenLeafError::Parse {
            detail: "ZIP archive did not contain an .fb2 document".into(),
        });
    }
    Ok(decode_xml_bytes(&raw))
}

fn decode_xml_bytes(bytes: &[u8]) -> String {
    match std::str::from_utf8(bytes) {
        Ok(s) => s.to_string(),
        Err(_) => String::from_utf8_lossy(bytes).into_owned(),
    }
}

fn parse_fb2_str(xml: &str, path: &Path) -> Result<ParsedFb2, OpenLeafError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().check_end_names = false;
    let mut buf = Vec::new();

    let mut title = String::new();
    let mut authors: Vec<String> = Vec::new();
    let mut cover_id: Option<String> = None;
    let mut binaries: HashMap<String, Vec<u8>> = HashMap::new();

    let mut chapters: Vec<ChapterSummary> = Vec::new();
    let mut chapter_blocks: Vec<Vec<ReaderBlock>> = Vec::new();

    let mut in_title_info = false;
    let mut in_author = false;
    let mut in_coverpage = false;
    let mut author_parts: Vec<String> = Vec::new();
    let mut current_meta_tag: Option<Vec<u8>> = None;

    let mut in_body = false;
    let mut body_is_notes = false;
    let mut section_depth: u32 = 0;
    let mut in_section_title = false;
    let mut in_subtitle = false;
    let mut quote_depth: u32 = 0;
    let mut in_para = false;
    let mut para_buf = String::new();

    let mut cur_chapter_title = String::new();
    let mut cur_blocks: Vec<ReaderBlock> = Vec::new();

    let mut current_bin_id: Option<String> = None;
    let mut current_bin_b64 = String::new();

    let flush_chapter = |chapters: &mut Vec<ChapterSummary>,
                         chapter_blocks: &mut Vec<Vec<ReaderBlock>>,
                         cur_title: &mut String,
                         cur_blocks: &mut Vec<ReaderBlock>| {
        if cur_blocks.is_empty() {
            cur_title.clear();
            return;
        }
        let idx = chapters.len() as u32;
        let final_title = if cur_title.trim().is_empty() {
            format!("Chapter {}", idx + 1)
        } else {
            cur_title.trim().to_string()
        };
        chapters.push(ChapterSummary {
            index: idx,
            title: final_title,
        });
        chapter_blocks.push(std::mem::take(cur_blocks));
        cur_title.clear();
    };

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if tag == b"title-info" {
                    in_title_info = true;
                } else if in_title_info && tag == b"author" {
                    in_author = true;
                    author_parts.clear();
                } else if in_title_info && tag == b"coverpage" {
                    in_coverpage = true;
                } else if in_title_info && matches!(tag.as_slice(), b"book-title" | b"first-name" | b"middle-name" | b"last-name") {
                    current_meta_tag = Some(tag);
                } else if in_coverpage && tag == b"image" {
                    if cover_id.is_none() {
                        cover_id = attr_href(&e);
                    }
                } else if tag == b"binary" {
                    current_bin_id = attr_value(&e, b"id");
                    current_bin_b64.clear();
                } else if tag == b"body" {
                    in_body = true;
                    body_is_notes = attr_value(&e, b"name")
                        .map(|n| n.eq_ignore_ascii_case("notes"))
                        .unwrap_or(false);
                } else if in_body {
                    match tag.as_slice() {
                        b"section" => {
                            if section_depth == 0 && !cur_blocks.is_empty() {
                                flush_chapter(&mut chapters, &mut chapter_blocks, &mut cur_chapter_title, &mut cur_blocks);
                            }
                            section_depth += 1;
                        }
                        b"title" => {
                            in_section_title = true;
                            para_buf.clear();
                        }
                        b"subtitle" => {
                            in_subtitle = true;
                            para_buf.clear();
                        }
                        b"epigraph" | b"cite" | b"annotation" => {
                            quote_depth += 1;
                        }
                        b"p" | b"v" | b"text-author" => {
                            if in_section_title || in_subtitle {
                                if !para_buf.is_empty() {
                                    para_buf.push(' ');
                                }
                            } else {
                                in_para = true;
                                para_buf.clear();
                            }
                        }
                        b"image" => {
                            if let Some(href) = attr_href(&e) {
                                cur_blocks.push(ReaderBlock {
                                    kind: BlockKind::Image,
                                    text: href.trim_start_matches('#').to_string(),
                                });
                            }
                        }
                        _ => {}
                    }
                }
            }
            Ok(Event::Empty(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if in_coverpage && tag == b"image" && cover_id.is_none() {
                    cover_id = attr_href(&e);
                } else if in_body && tag == b"image" {
                    if let Some(href) = attr_href(&e) {
                        cur_blocks.push(ReaderBlock {
                            kind: BlockKind::Image,
                            text: href.trim_start_matches('#').to_string(),
                        });
                    }
                } else if in_body && tag == b"empty-line" {
                    cur_blocks.push(ReaderBlock {
                        kind: BlockKind::Separator,
                        text: "* * *".to_string(),
                    });
                }
            }
            Ok(Event::Text(t)) => {
                if let Ok(txt) = t.unescape() {
                    let s = txt.as_ref();
                    if current_bin_id.is_some() {
                        current_bin_b64.push_str(s);
                    } else if let Some(mtag) = &current_meta_tag {
                        let clean = s.trim();
                        if !clean.is_empty() {
                            if mtag.as_slice() == b"book-title" && title.is_empty() {
                                title = clean.to_string();
                            } else if in_author {
                                author_parts.push(clean.to_string());
                            }
                        }
                    } else if in_section_title || in_subtitle || in_para {
                        para_buf.push_str(s);
                    }
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_name(e.name().as_ref()).to_ascii_lowercase();
                if tag == b"title-info" {
                    in_title_info = false;
                } else if tag == b"author" && in_author {
                    in_author = false;
                    let full = author_parts.join(" ");
                    if !full.trim().is_empty() {
                        authors.push(full);
                    }
                    author_parts.clear();
                } else if tag == b"coverpage" {
                    in_coverpage = false;
                } else if current_meta_tag.is_some()
                    && matches!(tag.as_slice(), b"book-title" | b"first-name" | b"middle-name" | b"last-name")
                {
                    current_meta_tag = None;
                } else if tag == b"binary" {
                    if let Some(bin_id) = current_bin_id.take() {
                        let cleaned_b64: String =
                            current_bin_b64.chars().filter(|c| !c.is_whitespace()).collect();
                        if let Ok(decoded) = BASE64_STANDARD.decode(cleaned_b64) {
                            binaries.insert(bin_id, decoded);
                        }
                    }
                    current_bin_b64.clear();
                } else if tag == b"body" {
                    if !cur_blocks.is_empty() {
                        if body_is_notes && cur_chapter_title.is_empty() {
                            cur_chapter_title = "Notes".to_string();
                        }
                        flush_chapter(&mut chapters, &mut chapter_blocks, &mut cur_chapter_title, &mut cur_blocks);
                    }
                    in_body = false;
                    body_is_notes = false;
                    section_depth = 0;
                } else if in_body {
                    match tag.as_slice() {
                        b"title" if in_section_title => {
                            in_section_title = false;
                            let clean = normalize_ws(&para_buf);
                            if !clean.is_empty() {
                                if cur_chapter_title.is_empty() && section_depth <= 1 {
                                    cur_chapter_title = clean.clone();
                                }
                                cur_blocks.push(ReaderBlock {
                                    kind: BlockKind::Heading1,
                                    text: clean,
                                });
                            }
                            para_buf.clear();
                        }
                        b"subtitle" if in_subtitle => {
                            in_subtitle = false;
                            let clean = normalize_ws(&para_buf);
                            if !clean.is_empty() {
                                cur_blocks.push(ReaderBlock {
                                    kind: BlockKind::Heading2,
                                    text: clean,
                                });
                            }
                            para_buf.clear();
                        }
                        b"epigraph" | b"cite" | b"annotation" => {
                            quote_depth = quote_depth.saturating_sub(1);
                        }
                        b"p" | b"v" | b"text-author" if in_para => {
                            in_para = false;
                            let clean = normalize_ws(&para_buf);
                            if !clean.is_empty() {
                                let kind = if quote_depth > 0 || tag == b"text-author" {
                                    BlockKind::Quote
                                } else {
                                    BlockKind::Paragraph
                                };
                                cur_blocks.push(ReaderBlock { kind, text: clean });
                            }
                            para_buf.clear();
                        }
                        b"section" => {
                            section_depth = section_depth.saturating_sub(1);
                            if section_depth == 0 {
                                flush_chapter(&mut chapters, &mut chapter_blocks, &mut cur_chapter_title, &mut cur_blocks);
                            }
                        }
                        _ => {}
                    }
                }
            }
            Ok(Event::Eof) => break,
            Err(_) => break,
            _ => {}
        }
        buf.clear();
    }

    if chapters.is_empty() {
        chapters.push(ChapterSummary {
            index: 0,
            title: "Section 1".to_string(),
        });
        chapter_blocks.push(vec![ReaderBlock {
            kind: BlockKind::Paragraph,
            text: "(Empty FictionBook document)".to_string(),
        }]);
    }

    Ok(ParsedFb2 {
        title: if title.trim().is_empty() {
            path.file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("FictionBook")
                .to_string()
        } else {
            title
        },
        authors,
        cover_id,
        chapters,
        chapter_blocks,
        binaries,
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

fn attr_href(e: &quick_xml::events::BytesStart<'_>) -> Option<String> {
    attr_value(e, b"href")
}

fn normalize_ws(input: &str) -> String {
    input.split_whitespace().collect::<Vec<_>>().join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_fb2_chapters_images_and_search() {
        let fb2 = r##"<?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
          <description>
            <title-info>
              <author><first-name>Leo</first-name><last-name>Tolstoy</last-name></author>
              <book-title>Sample FB2 Story</book-title>
              <coverpage><image l:href="#cov.png"/></coverpage>
            </title-info>
          </description>
          <body>
            <section>
              <title><p>Part One</p></title>
              <p>A starlit expedition began in Moscow.</p>
              <image l:href="#cov.png"/>
            </section>
          </body>
          <binary id="cov.png" content-type="image/png">iVBORw0KGgo=</binary>
        </FictionBook>"##;

        let path = std::env::temp_dir().join(format!("openleaf_fb2_{}.fb2", uuid::Uuid::new_v4()));
        fs::write(&path, fb2).unwrap();

        let parsed = parse_fb2(&path).unwrap();
        assert_eq!(parsed.title, "Sample FB2 Story");
        assert_eq!(parsed.authors, vec!["Leo Tolstoy"]);
        assert_eq!(parsed.chapters.len(), 1);
        assert_eq!(parsed.chapters[0].title, "Part One");

        let ch = read_fb2_chapter(&path, 0).unwrap();
        assert!(ch.blocks.iter().any(|b| b.kind == BlockKind::Image && b.text == "cov.png"));
        assert!(!read_fb2_image(&path, "cov.png").unwrap().is_empty());

        let hits = search_fb2_book(&path, "expedition").unwrap();
        assert_eq!(hits.len(), 1);
        assert!(hits[0].snippet.contains("expedition"));

        let _ = fs::remove_file(&path);
    }
}
