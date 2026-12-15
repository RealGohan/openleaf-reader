pub mod catalog;
pub mod cbz;
pub mod epub;
pub mod extensions;
pub mod models;
pub mod store;
pub mod txt;

use crate::catalog::{build_agent, fetch_text_with_auth};
use crate::extensions::{
    auto_create_extension_from_url, browse_extension_catalog, query_extension, validate_extension,
};
use crate::models::{
    BookFormat, Bookmark, BrowseCatalogPage, CatalogBook, CatalogSource, ChapterContent,
    ChapterSummary, ComicDirection, ExtensionTestResult, LibraryBook, LibraryExtension,
    OpenLeafError, ReaderPreferences, ReadingStats, WebSite,
};
use crate::store::LibraryStore;
use chrono::Local;
use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

uniffi::setup_scaffolding!();

/// Stateful UniFFI entry point managing library storage, open catalog search, extensions,
/// EPUB/TXT reading, bookmarks, reading progress, and daily reading streaks.
#[derive(uniffi::Object)]
pub struct OpenLeafEngine {
    store: Mutex<LibraryStore>,
}

#[uniffi::export]
impl OpenLeafEngine {
    /// Initializes or loads the persistent OpenLeaf library under `data_dir`.
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Result<Self, OpenLeafError> {
        let store = LibraryStore::open(Path::new(&data_dir))?;
        Ok(Self {
            store: Mutex::new(store),
        })
    }

    /// Searches selected open-access online libraries and enabled extensions in parallel.
    pub fn search_online(
        &self,
        query: String,
        sources: Vec<CatalogSource>,
    ) -> Result<Vec<CatalogBook>, OpenLeafError> {
        let (extensions, existing_ids) = {
            let guard = self.lock_store()?;
            let exts = guard.list_extensions();
            let ids: HashSet<String> = guard.list_books().into_iter().map(|b| b.id).collect();
            (exts, ids)
        };
        let active_sources = if sources.is_empty() {
            vec![
                CatalogSource::Gutenberg,
                CatalogSource::OpenLibrary,
                CatalogSource::InternetArchive,
                CatalogSource::Arxiv,
                CatalogSource::OpenBooks,
                CatalogSource::Extension,
            ]
        } else {
            sources
        };
        catalog::search_catalogs(&query, &active_sources, &extensions, &existing_ids)
    }

    /// Fetches popular public-domain books for the Discover home shelf.
    pub fn browse_featured(&self) -> Result<Vec<CatalogBook>, OpenLeafError> {
        let ids: HashSet<String> = {
            let guard = self.lock_store()?;
            guard.list_books().into_iter().map(|b| b.id).collect()
        };
        catalog::browse_featured(&ids)
    }

    /// Browses a built-in library catalog (`Gutenberg`, `OpenLibrary`, `InternetArchive`, or `Arxiv`).
    pub fn browse_builtin_source(
        &self,
        source: CatalogSource,
        page_url: Option<String>,
    ) -> Result<BrowseCatalogPage, OpenLeafError> {
        let ids: HashSet<String> = {
            let guard = self.lock_store()?;
            guard.list_books().into_iter().map(|b| b.id).collect()
        };
        catalog::browse_builtin_catalog(source, page_url.as_deref(), &ids)
    }

    /// Browses an installed library extension's catalog (supporting OPDS shelves and pagination).
    pub fn browse_extension(
        &self,
        extension_id: String,
        page_url: Option<String>,
    ) -> Result<BrowseCatalogPage, OpenLeafError> {
        let (ext, ids) = {
            let guard = self.lock_store()?;
            let found = guard
                .list_extensions()
                .into_iter()
                .find(|e| e.id == extension_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Extension not found: {extension_id}"),
                })?;
            let ids: HashSet<String> = guard.list_books().into_iter().map(|b| b.id).collect();
            (found, ids)
        };
        let mut page = browse_extension_catalog(&ext, page_url.as_deref())?;
        for book in &mut page.books {
            book.is_in_library = ids.contains(&book.id);
        }
        Ok(page)
    }

    /// Downloads a book from an online catalog or extension into local storage and adds it to the library.
    pub fn download_and_add_book(&self, book: CatalogBook) -> Result<LibraryBook, OpenLeafError> {
        let (books_dir, covers_dir) = {
            let guard = self.lock_store()?;
            if let Ok(existing) = guard.get_book(&book.id) {
                if Path::new(&existing.file_path).exists() {
                    return Ok(existing);
                }
            }
            (guard.books_dir().to_path_buf(), guard.covers_dir().to_path_buf())
        };

        let (file_path, format) = catalog::download_catalog_book(&book, &books_dir)?;
        let total_chapters = count_book_chapters(Path::new(&file_path), format)?;
        let safe_cover_id: String = book
            .id
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() { c } else { '_' })
            .collect();
        let cover_url = book.cover_url.or_else(|| {
            extract_cover_uri(&PathBuf::from(&file_path), format, &covers_dir, &safe_cover_id)
        });
        let comic_direction = infer_default_comic_direction(&book.title, format);
        let entry = LibraryBook {
            id: book.id,
            title: book.title,
            authors: book.authors,
            format,
            file_path,
            cover_url,
            source_label: book.source_name,
            total_chapters,
            current_chapter: 0,
            chapter_scroll_offset: 0.0,
            progress_percent: 0.0,
            added_at_epoch_sec: Local::now().timestamp(),
            last_read_epoch_sec: None,
            total_reading_seconds: 0,
            is_finished: false,
            comic_direction,
        };

        let mut guard = self.lock_store()?;
        guard.upsert_book(entry)
    }

    /// Copies a user-selected local EPUB, CBZ, PDF, or TXT file into app storage and indexes it.
    pub fn import_local_book(
        &self,
        source_path: String,
        display_name: Option<String>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let src = Path::new(&source_path);
        if !src.exists() {
            return Err(OpenLeafError::NotFound {
                detail: format!("File does not exist: {source_path}"),
            });
        }
        let hint_name = display_name.clone().unwrap_or_else(|| source_path.clone());
        let format = BookFormat::from_path(&hint_name)
            .or_else(|| BookFormat::from_path(&source_path))
            .ok_or_else(|| OpenLeafError::InvalidInput {
                detail: "Only .epub, .pdf, .txt, and .cbz files are supported".to_string(),
            })?;

        let book_id = format!("local:{}", uuid::Uuid::new_v4());
        let (books_dir, covers_dir) = {
            let guard = self.lock_store()?;
            (guard.books_dir().to_path_buf(), guard.covers_dir().to_path_buf())
        };
        let safe_id = book_id.replace(':', "_");
        let dest_path: PathBuf = books_dir.join(format!("{safe_id}.{}", format.extension()));
        fs::copy(src, &dest_path)?;

        let (title, authors, total_chapters) = match format {
            BookFormat::Epub => {
                let meta = epub::parse_epub_metadata(&dest_path)?;
                (meta.title, meta.authors, meta.chapters.len().max(1) as u32)
            }
            BookFormat::Txt => {
                let title = clean_stem(&hint_name);
                let count = txt::txt_chapters(&dest_path)?.len().max(1) as u32;
                (title, vec!["Local File".to_string()], count)
            }
            BookFormat::Cbz => {
                let title = clean_stem(&hint_name);
                let count = cbz::list_cbz_pages(&dest_path)?.len().max(1) as u32;
                (title, vec!["Local Comic / Manga".to_string()], count)
            }
            BookFormat::Pdf => (clean_stem(&hint_name), vec!["Local PDF".to_string()], 1),
        };
        let cover_url = extract_cover_uri(&dest_path, format, &covers_dir, &safe_id);
        let comic_direction = infer_default_comic_direction(&title, format);

        let entry = LibraryBook {
            id: book_id,
            title,
            authors,
            format,
            file_path: dest_path.to_string_lossy().into_owned(),
            cover_url,
            source_label: "Local Library".to_string(),
            total_chapters,
            current_chapter: 0,
            chapter_scroll_offset: 0.0,
            progress_percent: 0.0,
            added_at_epoch_sec: Local::now().timestamp(),
            last_read_epoch_sec: None,
            total_reading_seconds: 0,
            is_finished: false,
            comic_direction,
        };

        let mut guard = self.lock_store()?;
        guard.upsert_book(entry)
    }

    /// Packs ordered local image files (e.g. captured from a webcomic chapter) into a `.cbz` book.
    pub fn pack_comic_cbz(
        &self,
        title: String,
        source_label: String,
        image_paths: Vec<String>,
        cover_url: Option<String>,
        direction: ComicDirection,
    ) -> Result<LibraryBook, OpenLeafError> {
        let book_id = format!("webcomic:{}", uuid::Uuid::new_v4());
        let (books_dir, covers_dir) = {
            let guard = self.lock_store()?;
            (guard.books_dir().to_path_buf(), guard.covers_dir().to_path_buf())
        };
        let safe_id = book_id.replace(':', "_");
        let dest_path = books_dir.join(format!("{safe_id}.cbz"));
        let packed_count = cbz::create_cbz_from_images(&dest_path, &image_paths)?;

        let clean_title = if title.trim().is_empty() {
            "Web Comic".to_string()
        } else {
            title.trim().to_string()
        };
        let clean_source = if source_label.trim().is_empty() {
            "Web Capture".to_string()
        } else {
            source_label.trim().to_string()
        };
        let final_cover = cover_url.or_else(|| {
            extract_cover_uri(&dest_path, BookFormat::Cbz, &covers_dir, &safe_id)
        });

        let entry = LibraryBook {
            id: book_id,
            title: clean_title,
            authors: vec![clean_source.clone()],
            format: BookFormat::Cbz,
            file_path: dest_path.to_string_lossy().into_owned(),
            cover_url: final_cover,
            source_label: clean_source,
            total_chapters: packed_count.max(1),
            current_chapter: 0,
            chapter_scroll_offset: 0.0,
            progress_percent: 0.0,
            added_at_epoch_sec: Local::now().timestamp(),
            last_read_epoch_sec: None,
            total_reading_seconds: 0,
            is_finished: false,
            comic_direction: direction,
        };

        let mut guard = self.lock_store()?;
        guard.upsert_book(entry)
    }

    /// Lists all books in the user's library sorted by recent reading activity.
    pub fn list_library(&self) -> Result<Vec<LibraryBook>, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.list_books())
    }

    /// Removes a book and its cached file/bookmarks from the library.
    pub fn remove_book(&self, book_id: String) -> Result<(), OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.remove_book(&book_id)
    }

    /// Lists chapters (TOC) for an EPUB/TXT book or page entries for a PDF/CBZ book.
    pub fn get_chapters(&self, book_id: String) -> Result<Vec<ChapterSummary>, OpenLeafError> {
        let book = {
            let guard = self.lock_store()?;
            guard.get_book(&book_id)?
        };
        let path = Path::new(&book.file_path);
        match book.format {
            BookFormat::Epub => Ok(epub::parse_epub_metadata(path)?.chapters),
            BookFormat::Txt => txt::txt_chapters(path),
            BookFormat::Cbz => {
                let pages = cbz::list_cbz_pages(path)?;
                Ok((0..pages.len() as u32)
                    .map(|i| ChapterSummary {
                        index: i,
                        title: format!("Page {}", i + 1),
                    })
                    .collect())
            }
            BookFormat::Pdf => Ok((0..book.total_chapters.max(1))
                .map(|i| ChapterSummary {
                    index: i,
                    title: format!("Page {}", i + 1),
                })
                .collect()),
        }
    }

    /// Extracts semantic blocks for a single chapter of an EPUB or TXT book.
    pub fn read_chapter(
        &self,
        book_id: String,
        chapter_index: u32,
    ) -> Result<ChapterContent, OpenLeafError> {
        let book = {
            let guard = self.lock_store()?;
            guard.get_book(&book_id)?
        };
        let path = Path::new(&book.file_path);
        match book.format {
            BookFormat::Epub => epub::read_epub_chapter(path, chapter_index),
            BookFormat::Txt => txt::read_txt_chapter(path, chapter_index),
            BookFormat::Cbz => Err(OpenLeafError::InvalidInput {
                detail: "CBZ comics render via the comic page reader".to_string(),
            }),
            BookFormat::Pdf => Err(OpenLeafError::InvalidInput {
                detail: "PDF books render via the native PDF page viewer".to_string(),
            }),
        }
    }

    /// Reads raw image bytes for a single page (`0`-based) of a `.cbz` comic or manga archive.
    pub fn read_cbz_page(&self, book_id: String, page_index: u32) -> Result<Vec<u8>, OpenLeafError> {
        let book = {
            let guard = self.lock_store()?;
            guard.get_book(&book_id)?
        };
        if book.format != BookFormat::Cbz {
            return Err(OpenLeafError::InvalidInput {
                detail: "read_cbz_page requires a CBZ comic book".to_string(),
            });
        }
        cbz::read_cbz_page_bytes(Path::new(&book.file_path), page_index)
    }

    /// Reads raw image bytes for an embedded illustration or comic page inside an `.epub` archive.
    pub fn read_epub_image(
        &self,
        book_id: String,
        entry_path: String,
    ) -> Result<Vec<u8>, OpenLeafError> {
        let book = {
            let guard = self.lock_store()?;
            guard.get_book(&book_id)?
        };
        if book.format != BookFormat::Epub {
            return Err(OpenLeafError::InvalidInput {
                detail: "read_epub_image requires an EPUB book".to_string(),
            });
        }
        epub::read_epub_image(Path::new(&book.file_path), &entry_path)
    }

    /// Updates comic/manga reading direction (`Ltr`, `Rtl`, or `Webtoon`) for a library item.
    pub fn set_comic_direction(
        &self,
        book_id: String,
        direction: ComicDirection,
    ) -> Result<LibraryBook, OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.set_comic_direction(&book_id, direction)
    }

    /// Updates saved chapter/page progress and completion status.
    pub fn update_progress(
        &self,
        book_id: String,
        current_chapter: u32,
        scroll_offset: f64,
        total_chapters_override: Option<u32>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.update_progress(
            &book_id,
            current_chapter,
            scroll_offset,
            total_chapters_override,
        )
    }

    /// Records active reading duration (seconds) for today and updates streaks.
    pub fn record_reading_session(
        &self,
        book_id: String,
        seconds: u64,
    ) -> Result<ReadingStats, OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.record_reading_session(&book_id, seconds)
    }

    /// Returns current streak, longest streak, total unique reading days, and 30-day history.
    pub fn get_reading_stats(&self) -> Result<ReadingStats, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.get_stats())
    }

    /// Lists bookmarks saved inside a book.
    pub fn list_bookmarks(&self, book_id: String) -> Result<Vec<Bookmark>, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.list_bookmarks(&book_id))
    }

    /// Creates a new bookmark at the given chapter/page and offset.
    pub fn add_bookmark(
        &self,
        book_id: String,
        chapter_index: u32,
        scroll_offset: f64,
        label: String,
    ) -> Result<Bookmark, OpenLeafError> {
        let bookmark = Bookmark {
            id: uuid::Uuid::new_v4().to_string(),
            book_id,
            chapter_index,
            scroll_offset: scroll_offset.clamp(0.0, 1.0),
            label: if label.trim().is_empty() {
                format!("Chapter {}", chapter_index + 1)
            } else {
                label.trim().to_string()
            },
            created_at_epoch_sec: Local::now().timestamp(),
        };
        let mut guard = self.lock_store()?;
        guard.add_bookmark(bookmark)
    }

    /// Deletes a bookmark by ID.
    pub fn remove_bookmark(&self, bookmark_id: String) -> Result<(), OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.remove_bookmark(&bookmark_id)
    }

    /// Lists all installed library extensions.
    pub fn list_extensions(&self) -> Result<Vec<LibraryExtension>, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.list_extensions())
    }

    /// Installs or updates a library extension.
    pub fn save_extension(
        &self,
        mut ext: LibraryExtension,
    ) -> Result<LibraryExtension, OpenLeafError> {
        if ext.id.trim().is_empty() {
            ext.id = format!("ext_{}", uuid::Uuid::new_v4());
        }
        let mut guard = self.lock_store()?;
        guard.upsert_extension(ext)
    }

    /// Inspects any pasted website, OPDS feed, or JSON manifest link and adds working extension(s).
    pub fn auto_create_extension(
        &self,
        url: String,
        name_hint: Option<String>,
    ) -> Result<Vec<LibraryExtension>, OpenLeafError> {
        let mut created = auto_create_extension_from_url(&url, name_hint.as_deref())?;
        let mut guard = self.lock_store()?;
        let mut saved = Vec::with_capacity(created.len());
        for ext in &mut created {
            if ext.id.trim().is_empty() {
                ext.id = format!("ext_{}", uuid::Uuid::new_v4());
            }
            saved.push(guard.upsert_extension(ext.clone())?);
        }
        Ok(saved)
    }

    /// Enables or disables an installed library extension.
    pub fn set_extension_enabled(
        &self,
        extension_id: String,
        enabled: bool,
    ) -> Result<LibraryExtension, OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.set_extension_enabled(&extension_id, enabled)
    }

    /// Uninstalls a library extension by ID.
    pub fn remove_extension(&self, extension_id: String) -> Result<(), OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.remove_extension(&extension_id)
    }

    /// Lists all saved website bookmarks for the in-app Web Browser.
    pub fn list_web_sites(&self) -> Result<Vec<WebSite>, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.list_web_sites())
    }

    /// Adds or updates a saved website bookmark.
    pub fn save_web_site(&self, mut site: WebSite) -> Result<WebSite, OpenLeafError> {
        if site.id.trim().is_empty() {
            site.id = format!("site_{}", uuid::Uuid::new_v4());
        }
        if site.added_at_epoch_sec == 0 {
            site.added_at_epoch_sec = Local::now().timestamp();
        }
        let mut guard = self.lock_store()?;
        guard.upsert_web_site(site)
    }

    /// Deletes a saved website bookmark by ID.
    pub fn remove_web_site(&self, site_id: String) -> Result<(), OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.remove_web_site(&site_id)
    }

    /// Imports one or a JSON array of `LibraryExtension` definitions from pasted JSON text.
    pub fn import_extensions_json(
        &self,
        json_text: String,
    ) -> Result<Vec<LibraryExtension>, OpenLeafError> {
        let mut incoming: Vec<LibraryExtension> = if json_text.trim_start().starts_with('[') {
            serde_json::from_str(&json_text)?
        } else {
            vec![serde_json::from_str(&json_text)?]
        };
        for ext in &mut incoming {
            if ext.id.trim().is_empty() {
                ext.id = format!("ext_{}", uuid::Uuid::new_v4());
            }
            validate_extension(ext)?;
        }
        let mut guard = self.lock_store()?;
        for ext in incoming {
            guard.upsert_extension(ext)?;
        }
        Ok(guard.list_extensions())
    }

    /// Downloads a JSON extension manifest (single object or array) from an HTTPS URL and installs it.
    pub fn install_extensions_from_url(
        &self,
        manifest_url: String,
    ) -> Result<Vec<LibraryExtension>, OpenLeafError> {
        let trimmed = manifest_url.trim();
        let lower = trimmed.to_ascii_lowercase();
        if !(lower.starts_with("https://") || lower.starts_with("http://")) {
            return Err(OpenLeafError::InvalidInput {
                detail: "Extension manifest URL must start with http:// or https://".to_string(),
            });
        }
        let agent = build_agent();
        let body = fetch_text_with_auth(&agent, trimmed, None)?;
        self.import_extensions_json(body)
    }

    /// Serializes an extension as pretty JSON for sharing or editing.
    pub fn export_extension_json(&self, extension_id: String) -> Result<String, OpenLeafError> {
        let guard = self.lock_store()?;
        let ext = guard
            .list_extensions()
            .into_iter()
            .find(|e| e.id == extension_id)
            .ok_or_else(|| OpenLeafError::NotFound {
                detail: format!("Extension not found: {extension_id}"),
            })?;
        Ok(serde_json::to_string_pretty(&ext)?)
    }

    /// Runs a live test query against an extension and returns sample matching titles.
    pub fn test_extension(
        &self,
        ext: LibraryExtension,
        query: String,
    ) -> Result<ExtensionTestResult, OpenLeafError> {
        validate_extension(&ext)?;
        let q = if query.trim().is_empty() {
            "science"
        } else {
            query.trim()
        };
        match query_extension(&ext, q) {
            Ok(books) => Ok(ExtensionTestResult {
                ok: !books.is_empty(),
                result_count: books.len() as u32,
                sample_titles: books.iter().take(5).map(|b| b.title.clone()).collect(),
                message: if books.is_empty() {
                    "Connected successfully, but 0 EPUB/PDF/TXT results matched.".to_string()
                } else {
                    format!("Found {} books (first: {})", books.len(), books[0].title)
                },
            }),
            Err(e) => Ok(ExtensionTestResult {
                ok: false,
                result_count: 0,
                sample_titles: Vec::new(),
                message: e.to_string(),
            }),
        }
    }

    /// Reads reader typography and daily goal preferences.
    pub fn get_preferences(&self) -> Result<ReaderPreferences, OpenLeafError> {
        let guard = self.lock_store()?;
        Ok(guard.get_preferences())
    }

    /// Updates reader typography and daily goal preferences.
    pub fn set_preferences(
        &self,
        prefs: ReaderPreferences,
    ) -> Result<ReaderPreferences, OpenLeafError> {
        let mut guard = self.lock_store()?;
        guard.set_preferences(prefs)
    }
}

impl OpenLeafEngine {
    fn lock_store(&self) -> Result<std::sync::MutexGuard<'_, LibraryStore>, OpenLeafError> {
        self.store.lock().map_err(|_| OpenLeafError::Io {
            detail: "Internal library mutex poisoned".to_string(),
        })
    }
}

fn count_book_chapters(path: &Path, format: BookFormat) -> Result<u32, OpenLeafError> {
    match format {
        BookFormat::Epub => Ok(epub::parse_epub_metadata(path)?.chapters.len().max(1) as u32),
        BookFormat::Txt => Ok(txt::txt_chapters(path)?.len().max(1) as u32),
        BookFormat::Cbz => Ok(cbz::list_cbz_pages(path)?.len().max(1) as u32),
        BookFormat::Pdf => Ok(1),
    }
}

fn extract_cover_uri(
    book_path: &Path,
    format: BookFormat,
    covers_dir: &Path,
    safe_id: &str,
) -> Option<String> {
    let dest = covers_dir.join(format!("{safe_id}.cover"));
    let ok = match format {
        BookFormat::Cbz => cbz::extract_cbz_cover(book_path, &dest).unwrap_or(false),
        BookFormat::Epub => epub::extract_epub_cover(book_path, &dest).unwrap_or(false),
        BookFormat::Pdf | BookFormat::Txt => false,
    };
    if ok && dest.exists() {
        Some(format!("file://{}", dest.to_string_lossy()))
    } else {
        None
    }
}

fn infer_default_comic_direction(title: &str, format: BookFormat) -> ComicDirection {
    if format != BookFormat::Cbz {
        return ComicDirection::Ltr;
    }
    let lower = title.to_ascii_lowercase();
    if lower.contains("webtoon") || lower.contains("manhwa") || lower.contains("manhua") {
        ComicDirection::Webtoon
    } else if lower.contains("manga") || lower.contains("vol.") && lower.contains("jp") {
        ComicDirection::Rtl
    } else {
        ComicDirection::Ltr
    }
}

fn clean_stem(name: &str) -> String {
    Path::new(name)
        .file_stem()
        .and_then(|s| s.to_str())
        .filter(|s| !s.trim().is_empty())
        .unwrap_or("Imported Book")
        .to_string()
}
