use crate::models::{BlockKind, BookSearchHit, ChapterContent, ChapterSummary, OpenLeafError, ReaderBlock};
use std::fs;
use std::path::Path;

const MAX_PARAGRAPHS_PER_SECTION: usize = 35;

/// Splits a plain-text book into readable sections by paragraph breaks.
pub fn parse_txt_sections(path: &Path) -> Result<Vec<Vec<ReaderBlock>>, OpenLeafError> {
    let raw = fs::read_to_string(path)?;
    let paragraphs: Vec<ReaderBlock> = raw
        .replace("\r\n", "\n")
        .split("\n\n")
        .map(|chunk| chunk.split_whitespace().collect::<Vec<_>>().join(" "))
        .filter(|s| !s.is_empty())
        .map(|text| ReaderBlock {
            kind: BlockKind::Paragraph,
            text,
        })
        .collect();

    if paragraphs.is_empty() {
        return Ok(vec![vec![ReaderBlock {
            kind: BlockKind::Paragraph,
            text: "(Empty text file)".to_string(),
        }]]);
    }

    Ok(paragraphs
        .chunks(MAX_PARAGRAPHS_PER_SECTION)
        .map(|c| c.to_vec())
        .collect())
}

/// Lists generated section titles for a plain-text book.
pub fn txt_chapters(path: &Path) -> Result<Vec<ChapterSummary>, OpenLeafError> {
    let sections = parse_txt_sections(path)?;
    Ok((0..sections.len())
        .map(|i| ChapterSummary {
            index: i as u32,
            title: format!("Section {}", i + 1),
        })
        .collect())
}

/// Reads a single section of a plain-text book.
pub fn read_txt_chapter(path: &Path, index: u32) -> Result<ChapterContent, OpenLeafError> {
    let sections = parse_txt_sections(path)?;
    let total = sections.len() as u32;
    let idx = (index as usize).min(sections.len().saturating_sub(1));
    Ok(ChapterContent {
        chapter_index: idx as u32,
        total_chapters: total,
        title: format!("Section {}", idx + 1),
        blocks: sections[idx].clone(),
    })
}

/// Searches all generated sections in a TXT file for case-insensitive matches.
pub fn search_txt_book(path: &Path, query: &str) -> Result<Vec<BookSearchHit>, OpenLeafError> {
    let needle = query.trim().to_ascii_lowercase();
    if needle.is_empty() {
        return Ok(Vec::new());
    }
    let sections = parse_txt_sections(path)?;
    let mut hits = Vec::new();
    for (idx, blocks) in sections.iter().enumerate() {
        let ch_title = format!("Section {}", idx + 1);
        let total_blocks = blocks.len().max(1);
        for (b_idx, block) in blocks.iter().enumerate() {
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
