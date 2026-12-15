use openleaf_core::catalog::download_catalog_book;
use openleaf_core::epub::{parse_epub_metadata, read_epub_chapter};
use openleaf_core::models::{BookFormat, CatalogBook, CatalogSource};
use std::path::Path;

fn main() {
    let dir = std::env::temp_dir().join("openleaf_epub_check");
    let _ = std::fs::create_dir_all(&dir);
    let book = CatalogBook {
        id: "gutenberg:1342".into(),
        source: CatalogSource::Gutenberg,
        source_name: "Project Gutenberg".into(),
        title: "Pride and Prejudice".into(),
        authors: vec!["Jane Austen".into()],
        summary: None,
        cover_url: None,
        download_url: Some("https://www.gutenberg.org/ebooks/1342.opds".into()),
        ia_candidates: vec![],
        format: BookFormat::Epub,
        language: None,
        subjects: vec![],
        download_count: None,
        is_in_library: false,
    };
    let (path, fmt) = download_catalog_book(&book, &dir).unwrap();
    println!("Downloaded {:?} -> {}", fmt, path);
    let meta = parse_epub_metadata(Path::new(&path)).unwrap();
    println!("Title: {}, Chapters: {}", meta.title, meta.chapters.len());
    for ch in &meta.chapters {
        let content = read_epub_chapter(Path::new(&path), ch.index).unwrap();
        let total_chars: usize = content.blocks.iter().map(|b| b.text.len()).sum();
        println!(
            "  Ch {:2}: {:35} | {:4} blocks | {:6} chars | first={:?}",
            ch.index,
            ch.title,
            content.blocks.len(),
            total_chars,
            content.blocks.first().map(|b| b.text.chars().take(45).collect::<String>())
        );
    }
    let _ = std::fs::remove_dir_all(dir);
}
