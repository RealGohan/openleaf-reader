use crate::models::{BlockKind, ChapterContent, ChapterSummary, OpenLeafError, ReaderBlock};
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
