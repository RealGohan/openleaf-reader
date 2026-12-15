use serde::{Deserialize, Serialize};

/// Supported e-book file formats in OpenLeaf Reader.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum BookFormat {
    Epub,
    Pdf,
    Txt,
    Cbz,
    Fb2,
    Cbr,
    Cbt,
}

impl BookFormat {
    /// Returns the lowercase file extension associated with this format.
    pub fn extension(self) -> &'static str {
        match self {
            BookFormat::Epub => "epub",
            BookFormat::Pdf => "pdf",
            BookFormat::Txt => "txt",
            BookFormat::Cbz => "cbz",
            BookFormat::Fb2 => "fb2",
            BookFormat::Cbr => "cbr",
            BookFormat::Cbt => "cbt",
        }
    }

    /// Infers a supported format from a path or filename extension.
    pub fn from_path(path: &str) -> Option<Self> {
        let lower = path.trim().to_ascii_lowercase();
        if lower.ends_with(".epub") {
            Some(BookFormat::Epub)
        } else if lower.ends_with(".pdf") {
            Some(BookFormat::Pdf)
        } else if lower.ends_with(".txt") {
            Some(BookFormat::Txt)
        } else if lower.ends_with(".cbz") {
            Some(BookFormat::Cbz)
        } else if lower.ends_with(".fb2") || lower.ends_with(".fb2.zip") {
            Some(BookFormat::Fb2)
        } else if lower.ends_with(".cbr") {
            Some(BookFormat::Cbr)
        } else if lower.ends_with(".cbt") {
            Some(BookFormat::Cbt)
        } else {
            None
        }
    }
}

/// Page reading mode for comic books and manga archives.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize, uniffi::Enum)]
pub enum ComicDirection {
    /// Standard left-to-right comic pagination.
    #[default]
    Ltr,
    /// Right-to-left manga pagination.
    Rtl,
    /// Continuous vertical webtoon scroll strip.
    Webtoon,
}

/// Online open-access library providers integrated into the search engine.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
pub enum CatalogSource {
    Gutenberg,
    OpenLibrary,
    InternetArchive,
    Arxiv,
    OpenBooks,
    Extension,
}

impl CatalogSource {
    /// Human-readable name displayed in the Discover UI.
    pub fn display_name(self) -> &'static str {
        match self {
            CatalogSource::Gutenberg => "Project Gutenberg",
            CatalogSource::OpenLibrary => "Open Library",
            CatalogSource::InternetArchive => "Internet Archive",
            CatalogSource::Arxiv => "arXiv Papers",
            CatalogSource::OpenBooks => "Open Books PDF",
            CatalogSource::Extension => "Extension",
        }
    }
}

/// Search protocol supported by user-installed library extensions.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum ExtensionKind {
    Opds,
    JsonApi,
    HtmlLinks,
    SmartWeb,
}

/// User-installable library extension definition (OPDS feed, declarative JSON API, or smart HTML/JS website).
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct LibraryExtension {
    pub id: String,
    pub name: String,
    pub description: String,
    pub kind: ExtensionKind,
    pub enabled: bool,
    pub search_url_template: String,
    pub browse_url: Option<String>,
    pub results_path: Option<String>,
    pub title_field: Option<String>,
    pub author_field: Option<String>,
    pub summary_field: Option<String>,
    pub cover_url_field: Option<String>,
    pub download_url_field: Option<String>,
    pub download_url_prefix: Option<String>,
    pub cover_url_prefix: Option<String>,
    pub default_format: BookFormat,
    pub auth_header: Option<String>,
    #[serde(default)]
    pub result_selector: Option<String>,
    #[serde(default)]
    pub download_selector: Option<String>,
    #[serde(default)]
    pub use_webview_js: bool,
    #[serde(default)]
    pub site_url: Option<String>,
}

/// Diagnostic result returned when testing a library extension live.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ExtensionTestResult {
    pub ok: bool,
    pub result_count: u32,
    pub sample_titles: Vec<String>,
    pub message: String,
}

/// User-saved website bookmark for the built-in browser and book download catcher.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct WebSite {
    pub id: String,
    pub name: String,
    pub url: String,
    pub description: String,
    pub added_at_epoch_sec: i64,
}

/// Sub-catalog or category link returned when browsing an OPDS feed.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct BrowseShelfLink {
    pub title: String,
    pub url: String,
    pub subtitle: Option<String>,
}

/// Single browsable catalog page containing optional shelves, book items, and next-page link.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct BrowseCatalogPage {
    pub source_title: String,
    pub current_url: String,
    pub next_page_url: Option<String>,
    pub shelves: Vec<BrowseShelfLink>,
    pub books: Vec<CatalogBook>,
}

/// A search result returned by an online open catalog or user extension.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct CatalogBook {
    pub id: String,
    pub source: CatalogSource,
    pub source_name: String,
    pub title: String,
    pub authors: Vec<String>,
    pub summary: Option<String>,
    pub cover_url: Option<String>,
    pub download_url: Option<String>,
    pub ia_candidates: Vec<String>,
    pub format: BookFormat,
    pub language: Option<String>,
    pub subjects: Vec<String>,
    pub download_count: Option<u64>,
    pub is_in_library: bool,
}

/// A book stored locally in the user's library with reading progress metadata.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct LibraryBook {
    pub id: String,
    pub title: String,
    pub authors: Vec<String>,
    pub format: BookFormat,
    pub file_path: String,
    pub cover_url: Option<String>,
    pub source_label: String,
    pub total_chapters: u32,
    pub current_chapter: u32,
    pub chapter_scroll_offset: f64,
    pub progress_percent: f64,
    pub added_at_epoch_sec: i64,
    pub last_read_epoch_sec: Option<i64>,
    pub total_reading_seconds: u64,
    pub is_finished: bool,
    #[serde(default)]
    pub comic_direction: ComicDirection,
    #[serde(default)]
    pub shelves: Vec<String>,
    #[serde(default)]
    pub series_name: Option<String>,
    #[serde(default)]
    pub volume_number: Option<u32>,
}

/// Table-of-contents entry for an EPUB or TXT book.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ChapterSummary {
    pub index: u32,
    pub title: String,
}

/// Semantic block type inside a reflowable reader chapter.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum BlockKind {
    Heading1,
    Heading2,
    Paragraph,
    Quote,
    Separator,
    Image,
}

/// Single renderable block in a reflowable chapter.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ReaderBlock {
    pub kind: BlockKind,
    pub text: String,
}

/// Parsed content for a single book chapter.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ChapterContent {
    pub chapter_index: u32,
    pub total_chapters: u32,
    pub title: String,
    pub blocks: Vec<ReaderBlock>,
}

/// Saved bookmark inside a book.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Bookmark {
    pub id: String,
    pub book_id: String,
    pub chapter_index: u32,
    pub scroll_offset: f64,
    pub label: String,
    pub created_at_epoch_sec: i64,
}

/// Color tag for reader text highlights.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize, uniffi::Enum)]
pub enum HighlightColor {
    #[default]
    Yellow,
    Mint,
    Pink,
    Blue,
}

/// Saved text highlight and optional margin note attached to a passage.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Highlight {
    pub id: String,
    pub book_id: String,
    pub chapter_index: u32,
    pub scroll_offset: f64,
    pub excerpt: String,
    pub note: String,
    pub color: HighlightColor,
    pub created_at_epoch_sec: i64,
}

/// Search match inside a book's chapters.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct BookSearchHit {
    pub chapter_index: u32,
    pub chapter_title: String,
    pub snippet: String,
    pub scroll_offset: f64,
}

/// Dictionary definition result cached locally after lookup.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct DictionaryEntry {
    pub word: String,
    pub phonetic: Option<String>,
    pub part_of_speech: String,
    pub definitions: Vec<String>,
    pub from_cache: bool,
}

/// Daily reading summary for streak/calendar rendering.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct DailyReadingDay {
    pub date_iso: String,
    pub seconds_read: u64,
    pub goal_met: bool,
}

/// Aggregate reading statistics, streaks, and total days read.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ReadingStats {
    pub current_streak_days: u32,
    pub longest_streak_days: u32,
    pub total_days_read: u32,
    pub total_reading_seconds: u64,
    pub today_reading_seconds: u64,
    pub daily_goal_minutes: u32,
    pub today_goal_met: bool,
    pub books_started: u32,
    pub books_finished: u32,
    pub recent_days: Vec<DailyReadingDay>,
}

/// Visual theme options for the Kindle-style reader.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum ReaderTheme {
    Light,
    Sepia,
    Dark,
    Amoled,
}

/// Typography typeface options for the reflowable reader.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize, uniffi::Enum)]
pub enum ReaderFontFamily {
    #[default]
    Serif,
    Sans,
    Mono,
    Lexend,
}

fn default_margin_dp() -> u32 {
    24
}

fn default_true() -> bool {
    true
}

/// Persisted reader typography and daily reading goal settings.
#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ReaderPreferences {
    pub font_size_sp: f32,
    pub line_height_multiplier: f32,
    pub theme: ReaderTheme,
    pub daily_goal_minutes: u32,
    #[serde(default)]
    pub font_family: ReaderFontFamily,
    #[serde(default = "default_margin_dp")]
    pub margin_dp: u32,
    #[serde(default = "default_true")]
    pub volume_key_paging: bool,
    #[serde(default = "default_true")]
    pub two_page_landscape: bool,
}

impl Default for ReaderPreferences {
    fn default() -> Self {
        Self {
            font_size_sp: 18.0,
            line_height_multiplier: 1.55,
            theme: ReaderTheme::Sepia,
            daily_goal_minutes: 15,
            font_family: ReaderFontFamily::Serif,
            margin_dp: 24,
            volume_key_paging: true,
            two_page_landscape: true,
        }
    }
}

/// Infers a normalized series name and optional volume/chapter number from a book or comic title.
pub fn detect_series_and_volume(title: &str) -> (Option<String>, Option<u32>) {
    let trimmed = title.trim();
    if trimmed.is_empty() {
        return (None, None);
    }
    let lower = trimmed.to_ascii_lowercase();
    let markers = [
        " volume ", " vol. ", " vol ", " v.", " book ", " chapter ", " ch. ", " ch ", " ep. ",
        " episode ", " issue ", " part ", " #",
    ];
    for marker in markers {
        if let Some(pos) = lower.rfind(marker) {
            let after = trimmed[pos + marker.len()..].trim();
            let digits: String = after.chars().take_while(|c| c.is_ascii_digit()).collect();
            if let Ok(num) = digits.parse::<u32>() {
                let series = trimmed[..pos]
                    .trim_end_matches(|c: char| c == ',' || c == '-' || c == ':' || c == '(' || c.is_whitespace())
                    .trim()
                    .to_string();
                if series.len() >= 2 {
                    return (Some(series), Some(num));
                }
            }
        }
    }
    (None, None)
}

/// Structured error type surfaced to Kotlin via UniFFI.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum OpenLeafError {
    #[error("I/O error: {detail}")]
    Io { detail: String },
    #[error("Network error: {detail}")]
    Network { detail: String },
    #[error("Parse error: {detail}")]
    Parse { detail: String },
    #[error("Item not found: {detail}")]
    NotFound { detail: String },
    #[error("Invalid input: {detail}")]
    InvalidInput { detail: String },
    #[error("No downloadable EPUB, PDF, or CBZ format available: {detail}")]
    NoDownloadableFormat { detail: String },
}

impl From<std::io::Error> for OpenLeafError {
    fn from(err: std::io::Error) -> Self {
        OpenLeafError::Io {
            detail: err.to_string(),
        }
    }
}

impl From<serde_json::Error> for OpenLeafError {
    fn from(err: serde_json::Error) -> Self {
        OpenLeafError::Parse {
            detail: err.to_string(),
        }
    }
}
