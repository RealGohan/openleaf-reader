use crate::extensions::{default_extensions, default_web_sites, validate_extension, validate_web_site};
use crate::models::{
    detect_series_and_volume, Bookmark, ComicDirection, DailyReadingDay, Highlight, HighlightColor,
    LibraryBook, LibraryExtension, OpenLeafError, ReaderPreferences, ReadingStats, WebSite,
};
use chrono::{Duration, Local, NaiveDate};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};

/// Persistent JSON state stored atomically on disk inside the app data directory.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct PersistedState {
    pub books: Vec<LibraryBook>,
    pub bookmarks: Vec<Bookmark>,
    pub daily_seconds: BTreeMap<String, u64>,
    #[serde(default)]
    pub extensions: Vec<LibraryExtension>,
    #[serde(default)]
    pub web_sites: Vec<WebSite>,
    #[serde(default)]
    pub web_sites_seeded: bool,
    #[serde(default)]
    pub seeded_v2_sources: bool,
    #[serde(default)]
    pub seeded_v3_sources: bool,
    #[serde(default)]
    pub highlights: Vec<Highlight>,
    #[serde(default)]
    pub shelves: Vec<String>,
    pub preferences: ReaderPreferences,
}

/// Thread-safe persistence wrapper managed by `OpenLeafEngine`.
pub struct LibraryStore {
    state_path: PathBuf,
    books_dir: PathBuf,
    covers_dir: PathBuf,
    dictionary_cache_path: PathBuf,
    state: PersistedState,
}

impl LibraryStore {
    /// Opens or initializes the store under `data_dir`.
    pub fn open(data_dir: &Path) -> Result<Self, OpenLeafError> {
        fs::create_dir_all(data_dir)?;
        let books_dir = data_dir.join("books");
        fs::create_dir_all(&books_dir)?;
        let covers_dir = data_dir.join("covers");
        fs::create_dir_all(&covers_dir)?;
        let dictionary_cache_path = data_dir.join("dictionary_cache.json");
        let state_path = data_dir.join("library_state.json");

        let mut state: PersistedState = if state_path.exists() {
            let bytes = fs::read(&state_path)?;
            serde_json::from_slice(&bytes)?
        } else {
            PersistedState::default()
        };

        if state.extensions.is_empty() {
            state.extensions = default_extensions();
        }
        if !state.web_sites_seeded {
            if state.web_sites.is_empty() {
                state.web_sites = default_web_sites();
            }
            state.web_sites_seeded = true;
        }
        let mut migrated = false;
        if !state.seeded_v2_sources {
            for ext in default_extensions() {
                if !state.extensions.iter().any(|e| e.id == ext.id) {
                    state.extensions.push(ext);
                }
            }
            for site in default_web_sites() {
                if !state
                    .web_sites
                    .iter()
                    .any(|s| s.id == site.id || s.url.eq_ignore_ascii_case(&site.url))
                {
                    state.web_sites.push(site);
                }
            }
            state.seeded_v2_sources = true;
            migrated = state_path.exists();
        }
        if !state.seeded_v3_sources {
            for site in default_web_sites() {
                if !state
                    .web_sites
                    .iter()
                    .any(|s| s.id == site.id || s.url.eq_ignore_ascii_case(&site.url))
                {
                    state.web_sites.push(site);
                }
            }
            state.seeded_v3_sources = true;
            migrated = migrated || state_path.exists();
        }
        for book in &mut state.books {
            if book.series_name.is_none() {
                let (s, v) = detect_series_and_volume(&book.title);
                if s.is_some() {
                    book.series_name = s;
                    book.volume_number = v;
                    migrated = migrated || state_path.exists();
                }
            }
        }

        let store = Self {
            state_path,
            books_dir,
            covers_dir,
            dictionary_cache_path,
            state,
        };
        if migrated {
            let _ = store.save();
        }
        Ok(store)
    }

    /// Directory where downloaded or imported book files are stored.
    pub fn books_dir(&self) -> &Path {
        &self.books_dir
    }

    /// Directory where extracted local cover thumbnails are cached.
    pub fn covers_dir(&self) -> &Path {
        &self.covers_dir
    }

    /// Path to persistent JSON cache of looked-up dictionary definitions.
    pub fn dictionary_cache_path(&self) -> &Path {
        &self.dictionary_cache_path
    }

    /// Returns all books sorted by most recently read, then most recently added.
    pub fn list_books(&self) -> Vec<LibraryBook> {
        let mut books = self.state.books.clone();
        books.sort_by(|a, b| {
            b.last_read_epoch_sec
                .unwrap_or(0)
                .cmp(&a.last_read_epoch_sec.unwrap_or(0))
                .then_with(|| b.added_at_epoch_sec.cmp(&a.added_at_epoch_sec))
        });
        books
    }

    /// Finds a library book by ID.
    pub fn get_book(&self, book_id: &str) -> Result<LibraryBook, OpenLeafError> {
        self.state
            .books
            .iter()
            .find(|b| b.id == book_id)
            .cloned()
            .ok_or_else(|| OpenLeafError::NotFound {
                detail: format!("Book not found: {book_id}"),
            })
    }

    /// Checks whether a book ID is already in the local library.
    pub fn has_book(&self, book_id: &str) -> bool {
        self.state.books.iter().any(|b| b.id == book_id)
    }

    /// Inserts or replaces a book in the library and persists atomically.
    pub fn upsert_book(&mut self, book: LibraryBook) -> Result<LibraryBook, OpenLeafError> {
        if let Some(existing) = self.state.books.iter_mut().find(|b| b.id == book.id) {
            *existing = book.clone();
        } else {
            self.state.books.push(book.clone());
        }
        self.save()?;
        Ok(book)
    }

    /// Deletes a book, its bookmarks, and its cached local file if inside `books_dir`.
    pub fn remove_book(&mut self, book_id: &str) -> Result<(), OpenLeafError> {
        let idx = self
            .state
            .books
            .iter()
            .position(|b| b.id == book_id)
            .ok_or_else(|| OpenLeafError::NotFound {
                detail: format!("Book not found: {book_id}"),
            })?;
        let removed = self.state.books.remove(idx);
        self.state.bookmarks.retain(|bm| bm.book_id != book_id);
        self.state.highlights.retain(|hl| hl.book_id != book_id);

        let file_path = Path::new(&removed.file_path);
        if file_path.starts_with(&self.books_dir) && file_path.exists() {
            let _ = fs::remove_file(file_path);
        }
        if let Some(cover) = &removed.cover_url {
            let stripped = cover.strip_prefix("file://").unwrap_or(cover);
            let cover_path = Path::new(stripped);
            if cover_path.starts_with(&self.covers_dir) && cover_path.exists() {
                let _ = fs::remove_file(cover_path);
            }
        }
        self.save()
    }

    /// Updates total page count / cached cover URI (used by formats inspected in Kotlin such as `.cbr`).
    pub fn update_book_meta(
        &mut self,
        book_id: &str,
        total_chapters: u32,
        cover_url: Option<String>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let updated = {
            let book = self
                .state
                .books
                .iter_mut()
                .find(|b| b.id == book_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Book not found: {book_id}"),
                })?;
            if total_chapters > 0 {
                book.total_chapters = total_chapters;
            }
            if let Some(c) = cover_url {
                if !c.trim().is_empty() {
                    book.cover_url = Some(c);
                }
            }
            book.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Lists all custom shelf names created by the user.
    pub fn list_shelves(&self) -> Vec<String> {
        self.state.shelves.clone()
    }

    /// Creates a named library shelf/collection if it does not exist.
    pub fn create_shelf(&mut self, name: &str) -> Result<Vec<String>, OpenLeafError> {
        let clean = name.trim();
        if clean.is_empty() {
            return Err(OpenLeafError::InvalidInput {
                detail: "Shelf name cannot be empty".to_string(),
            });
        }
        if !self.state.shelves.iter().any(|s| s.eq_ignore_ascii_case(clean)) {
            self.state.shelves.push(clean.to_string());
            self.save()?;
        }
        Ok(self.state.shelves.clone())
    }

    /// Deletes a custom shelf and unassigns it from all books.
    pub fn delete_shelf(&mut self, name: &str) -> Result<Vec<String>, OpenLeafError> {
        let clean = name.trim();
        self.state.shelves.retain(|s| !s.eq_ignore_ascii_case(clean));
        for b in &mut self.state.books {
            b.shelves.retain(|s| !s.eq_ignore_ascii_case(clean));
        }
        self.save()?;
        Ok(self.state.shelves.clone())
    }

    /// Assigns the shelf membership list for a book.
    pub fn set_book_shelves(
        &mut self,
        book_id: &str,
        shelves: Vec<String>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let cleaned: Vec<String> = shelves
            .into_iter()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect();
        for s in &cleaned {
            if !self.state.shelves.iter().any(|existing| existing.eq_ignore_ascii_case(s)) {
                self.state.shelves.push(s.clone());
            }
        }
        let updated = {
            let book = self
                .state
                .books
                .iter_mut()
                .find(|b| b.id == book_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Book not found: {book_id}"),
                })?;
            book.shelves = cleaned;
            book.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Sets explicit series grouping metadata for a book.
    pub fn set_book_series(
        &mut self,
        book_id: &str,
        series_name: Option<String>,
        volume_number: Option<u32>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let updated = {
            let book = self
                .state
                .books
                .iter_mut()
                .find(|b| b.id == book_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Book not found: {book_id}"),
                })?;
            book.series_name = series_name.map(|s| s.trim().to_string()).filter(|s| !s.is_empty());
            book.volume_number = volume_number;
            book.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Updates comic/manga reading direction (LTR, RTL, or Webtoon) for a book.
    pub fn set_comic_direction(
        &mut self,
        book_id: &str,
        direction: ComicDirection,
    ) -> Result<LibraryBook, OpenLeafError> {
        let updated = {
            let book = self
                .state
                .books
                .iter_mut()
                .find(|b| b.id == book_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Book not found: {book_id}"),
                })?;
            book.comic_direction = direction;
            book.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Updates chapter/page reading position and recalculates percentage progress.
    pub fn update_progress(
        &mut self,
        book_id: &str,
        current_chapter: u32,
        scroll_offset: f64,
        total_chapters_override: Option<u32>,
    ) -> Result<LibraryBook, OpenLeafError> {
        let now = Local::now().timestamp();
        let updated = {
            let book = self
                .state
                .books
                .iter_mut()
                .find(|b| b.id == book_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Book not found: {book_id}"),
                })?;

            if let Some(total) = total_chapters_override {
                if total > 0 {
                    book.total_chapters = total;
                }
            }

            let total = book.total_chapters.max(1);
            let clamped_chapter = current_chapter.min(total - 1);
            let clamped_scroll = scroll_offset.clamp(0.0, 1.0);
            let progress = (((clamped_chapter as f64) + clamped_scroll) / (total as f64)) * 100.0;
            let progress = progress.clamp(0.0, 100.0);

            book.current_chapter = clamped_chapter;
            book.chapter_scroll_offset = clamped_scroll;
            book.progress_percent = progress;
            book.last_read_epoch_sec = Some(now);
            if clamped_chapter + 1 >= total && clamped_scroll >= 0.90 {
                book.is_finished = true;
            }
            book.clone()
        };

        self.save()?;
        Ok(updated)
    }

    /// Logs active reading seconds for a book and today's local date, updating streaks.
    pub fn record_reading_session(
        &mut self,
        book_id: &str,
        seconds: u64,
    ) -> Result<ReadingStats, OpenLeafError> {
        let today = Local::now().date_naive();
        self.record_reading_session_on_date(book_id, seconds, today)
    }

    /// Date-parameterized session logger so streak computation is deterministically testable.
    pub fn record_reading_session_on_date(
        &mut self,
        book_id: &str,
        seconds: u64,
        date: NaiveDate,
    ) -> Result<ReadingStats, OpenLeafError> {
        let capped = seconds.min(86_400);
        if capped > 0 {
            let now = Local::now().timestamp();
            if let Some(book) = self.state.books.iter_mut().find(|b| b.id == book_id) {
                book.total_reading_seconds = book.total_reading_seconds.saturating_add(capped);
                book.last_read_epoch_sec = Some(now);
            }
            let key = date.format("%Y-%m-%d").to_string();
            let entry = self.state.daily_seconds.entry(key).or_insert(0);
            *entry = entry.saturating_add(capped);
            self.save()?;
        }
        Ok(self.compute_stats_at(date))
    }

    /// Computes reading streaks, total unique reading days, and recent 30-day activity.
    pub fn get_stats(&self) -> ReadingStats {
        self.compute_stats_at(Local::now().date_naive())
    }

    /// Deterministic streak calculator evaluated against `today`.
    pub fn compute_stats_at(&self, today: NaiveDate) -> ReadingStats {
        let goal_seconds = (self.state.preferences.daily_goal_minutes.max(1) as u64) * 60;
        let active_dates: Vec<NaiveDate> = self
            .state
            .daily_seconds
            .iter()
            .filter(|(_, secs)| **secs > 0)
            .filter_map(|(k, _)| NaiveDate::parse_from_str(k, "%Y-%m-%d").ok())
            .collect();

        let total_days_read = active_dates.len() as u32;
        let total_reading_seconds: u64 = self.state.daily_seconds.values().copied().sum();
        let today_key = today.format("%Y-%m-%d").to_string();
        let today_reading_seconds = self.state.daily_seconds.get(&today_key).copied().unwrap_or(0);

        let current_streak_days = calculate_current_streak(&self.state.daily_seconds, today);
        let longest_streak_days =
            calculate_longest_streak(&active_dates).max(current_streak_days);

        let recent_days = (0..30)
            .rev()
            .map(|offset| {
                let d = today - Duration::days(offset);
                let key = d.format("%Y-%m-%d").to_string();
                let secs = self.state.daily_seconds.get(&key).copied().unwrap_or(0);
                DailyReadingDay {
                    date_iso: key,
                    seconds_read: secs,
                    goal_met: secs >= goal_seconds,
                }
            })
            .collect();

        let books_started = self
            .state
            .books
            .iter()
            .filter(|b| b.last_read_epoch_sec.is_some() || b.progress_percent > 0.0)
            .count() as u32;
        let books_finished = self.state.books.iter().filter(|b| b.is_finished).count() as u32;

        ReadingStats {
            current_streak_days,
            longest_streak_days,
            total_days_read,
            total_reading_seconds,
            today_reading_seconds,
            daily_goal_minutes: self.state.preferences.daily_goal_minutes,
            today_goal_met: today_reading_seconds >= goal_seconds,
            books_started,
            books_finished,
            recent_days,
        }
    }

    /// Returns bookmarks for a given book ordered by chapter and offset.
    pub fn list_bookmarks(&self, book_id: &str) -> Vec<Bookmark> {
        let mut items: Vec<Bookmark> = self
            .state
            .bookmarks
            .iter()
            .filter(|bm| bm.book_id == book_id)
            .cloned()
            .collect();
        items.sort_by(|a, b| {
            a.chapter_index.cmp(&b.chapter_index).then_with(|| {
                a.scroll_offset
                    .partial_cmp(&b.scroll_offset)
                    .unwrap_or(std::cmp::Ordering::Equal)
            })
        });
        items
    }

    /// Adds a bookmark for a book and persists atomically.
    pub fn add_bookmark(&mut self, bookmark: Bookmark) -> Result<Bookmark, OpenLeafError> {
        if !self.has_book(&bookmark.book_id) {
            return Err(OpenLeafError::NotFound {
                detail: format!("Book not found: {}", bookmark.book_id),
            });
        }
        self.state.bookmarks.push(bookmark.clone());
        self.save()?;
        Ok(bookmark)
    }

    /// Deletes a bookmark by ID.
    pub fn remove_bookmark(&mut self, bookmark_id: &str) -> Result<(), OpenLeafError> {
        let before = self.state.bookmarks.len();
        self.state.bookmarks.retain(|bm| bm.id != bookmark_id);
        if self.state.bookmarks.len() == before {
            return Err(OpenLeafError::NotFound {
                detail: format!("Bookmark not found: {bookmark_id}"),
            });
        }
        self.save()
    }

    /// Returns color highlights & notes for a given book ordered by chapter and position.
    pub fn list_highlights(&self, book_id: &str) -> Vec<Highlight> {
        let mut items: Vec<Highlight> = self
            .state
            .highlights
            .iter()
            .filter(|hl| hl.book_id == book_id)
            .cloned()
            .collect();
        items.sort_by(|a, b| {
            a.chapter_index.cmp(&b.chapter_index).then_with(|| {
                a.scroll_offset
                    .partial_cmp(&b.scroll_offset)
                    .unwrap_or(std::cmp::Ordering::Equal)
            })
        });
        items
    }

    /// Adds a highlight with optional margin note and persists atomically.
    pub fn add_highlight(&mut self, highlight: Highlight) -> Result<Highlight, OpenLeafError> {
        if !self.has_book(&highlight.book_id) {
            return Err(OpenLeafError::NotFound {
                detail: format!("Book not found: {}", highlight.book_id),
            });
        }
        self.state.highlights.push(highlight.clone());
        self.save()?;
        Ok(highlight)
    }

    /// Updates a highlight's note text or color.
    pub fn update_highlight(
        &mut self,
        highlight_id: &str,
        note: String,
        color: HighlightColor,
    ) -> Result<Highlight, OpenLeafError> {
        let updated = {
            let hl = self
                .state
                .highlights
                .iter_mut()
                .find(|h| h.id == highlight_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Highlight not found: {highlight_id}"),
                })?;
            hl.note = note.trim().to_string();
            hl.color = color;
            hl.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Deletes a highlight by ID.
    pub fn remove_highlight(&mut self, highlight_id: &str) -> Result<(), OpenLeafError> {
        let before = self.state.highlights.len();
        self.state.highlights.retain(|h| h.id != highlight_id);
        if self.state.highlights.len() == before {
            return Err(OpenLeafError::NotFound {
                detail: format!("Highlight not found: {highlight_id}"),
            });
        }
        self.save()
    }

    /// Exports all highlights & notes for a book as formatted Markdown.
    pub fn export_highlights_markdown(&self, book_id: &str) -> Result<String, OpenLeafError> {
        let book = self.get_book(book_id)?;
        let highlights = self.list_highlights(book_id);
        let mut out = format!("# {} — Reading Notes\n", book.title);
        if !book.authors.is_empty() {
            out.push_str(&format!("*By {}*\n", book.authors.join(", ")));
        }
        out.push('\n');
        if highlights.is_empty() {
            out.push_str("No highlights saved yet.\n");
            return Ok(out);
        }
        for hl in highlights {
            out.push_str(&format!(
                "### Chapter {} ({:?})\n> {}\n\n",
                hl.chapter_index + 1,
                hl.color,
                hl.excerpt.trim()
            ));
            if !hl.note.trim().is_empty() {
                out.push_str(&format!("**Note:** {}\n\n", hl.note.trim()));
            }
        }
        Ok(out)
    }

    /// Lists installed library extensions.
    pub fn list_extensions(&self) -> Vec<LibraryExtension> {
        self.state.extensions.clone()
    }

    /// Adds or replaces a library extension and persists atomically.
    pub fn upsert_extension(
        &mut self,
        ext: LibraryExtension,
    ) -> Result<LibraryExtension, OpenLeafError> {
        validate_extension(&ext)?;
        if let Some(existing) = self.state.extensions.iter_mut().find(|e| e.id == ext.id) {
            *existing = ext.clone();
        } else {
            self.state.extensions.push(ext.clone());
        }
        self.save()?;
        Ok(ext)
    }

    /// Toggles an extension's enabled state.
    pub fn set_extension_enabled(
        &mut self,
        extension_id: &str,
        enabled: bool,
    ) -> Result<LibraryExtension, OpenLeafError> {
        let updated = {
            let ext = self
                .state
                .extensions
                .iter_mut()
                .find(|e| e.id == extension_id)
                .ok_or_else(|| OpenLeafError::NotFound {
                    detail: format!("Extension not found: {extension_id}"),
                })?;
            ext.enabled = enabled;
            ext.clone()
        };
        self.save()?;
        Ok(updated)
    }

    /// Removes a library extension by ID.
    pub fn remove_extension(&mut self, extension_id: &str) -> Result<(), OpenLeafError> {
        self.state.extensions.retain(|e| e.id != extension_id);
        self.save()
    }

    /// Lists saved website bookmarks for the in-app Web Browser.
    pub fn list_web_sites(&self) -> Vec<WebSite> {
        self.state.web_sites.clone()
    }

    /// Adds or replaces a saved website bookmark and persists atomically.
    pub fn upsert_web_site(&mut self, site: WebSite) -> Result<WebSite, OpenLeafError> {
        validate_web_site(&site)?;
        if let Some(existing) = self.state.web_sites.iter_mut().find(|s| s.id == site.id) {
            *existing = site.clone();
        } else {
            self.state.web_sites.push(site.clone());
        }
        self.save()?;
        Ok(site)
    }

    /// Deletes a saved website bookmark by ID.
    pub fn remove_web_site(&mut self, site_id: &str) -> Result<(), OpenLeafError> {
        self.state.web_sites.retain(|s| s.id != site_id);
        self.save()
    }

    /// Reads current typography and goal preferences.
    pub fn get_preferences(&self) -> ReaderPreferences {
        self.state.preferences.clone()
    }

    /// Persists updated typography and daily reading goal preferences.
    pub fn set_preferences(
        &mut self,
        mut prefs: ReaderPreferences,
    ) -> Result<ReaderPreferences, OpenLeafError> {
        prefs.font_size_sp = prefs.font_size_sp.clamp(12.0, 34.0);
        prefs.line_height_multiplier = prefs.line_height_multiplier.clamp(1.1, 2.4);
        prefs.daily_goal_minutes = prefs.daily_goal_minutes.clamp(1, 720);
        prefs.margin_dp = prefs.margin_dp.clamp(12, 48);
        self.state.preferences = prefs.clone();
        self.save()?;
        Ok(prefs)
    }

    fn save(&self) -> Result<(), OpenLeafError> {
        let tmp_path = self.state_path.with_extension("json.tmp");
        let payload = serde_json::to_vec_pretty(&self.state)?;
        fs::write(&tmp_path, payload)?;
        fs::rename(&tmp_path, &self.state_path)?;
        Ok(())
    }
}

fn calculate_current_streak(daily_seconds: &BTreeMap<String, u64>, today: NaiveDate) -> u32 {
    let has_read = |d: NaiveDate| -> bool {
        let k = d.format("%Y-%m-%d").to_string();
        daily_seconds.get(&k).copied().unwrap_or(0) > 0
    };

    // Allow streak continuity if user hasn't finished today's session yet, as long as yesterday was read.
    let mut cursor = if has_read(today) {
        today
    } else if has_read(today - Duration::days(1)) {
        today - Duration::days(1)
    } else {
        return 0;
    };

    let mut streak = 0u32;
    while has_read(cursor) {
        streak += 1;
        cursor -= Duration::days(1);
    }
    streak
}

fn calculate_longest_streak(sorted_active_dates: &[NaiveDate]) -> u32 {
    if sorted_active_dates.is_empty() {
        return 0;
    }
    let mut dates = sorted_active_dates.to_vec();
    dates.sort_unstable();
    dates.dedup();

    let mut best = 1u32;
    let mut run = 1u32;
    for pair in dates.windows(2) {
        if pair[1] == pair[0] + Duration::days(1) {
            run += 1;
            best = best.max(run);
        } else {
            run = 1;
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::BookFormat;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("openleaf_test_{name}_{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn streaks_and_total_days_track_consecutive_and_gapped_days() {
        let dir = temp_dir("streaks");
        let mut store = LibraryStore::open(&dir).unwrap();
        let d1 = NaiveDate::from_ymd_opt(2026, 12, 10).unwrap();
        let d2 = NaiveDate::from_ymd_opt(2026, 12, 11).unwrap();
        let d3 = NaiveDate::from_ymd_opt(2026, 12, 13).unwrap();
        let d4 = NaiveDate::from_ymd_opt(2026, 12, 14).unwrap();

        store.record_reading_session_on_date("b1", 120, d1).unwrap();
        store.record_reading_session_on_date("b1", 300, d2).unwrap();
        store.record_reading_session_on_date("b1", 600, d3).unwrap();
        store.record_reading_session_on_date("b1", 900, d4).unwrap();

        // Evaluating on Dec 15 (before today's reading) keeps Dec 13-14 streak alive (2 days).
        let dec15 = NaiveDate::from_ymd_opt(2026, 12, 15).unwrap();
        let stats = store.compute_stats_at(dec15);
        assert_eq!(stats.total_days_read, 4);
        assert_eq!(stats.current_streak_days, 2);
        assert_eq!(stats.longest_streak_days, 2);
        assert_eq!(stats.total_reading_seconds, 1920);
        assert!(!stats.today_goal_met);

        // Logging 15m (900s) on Dec 15 bumps current & longest streak to 3 and meets daily goal.
        let stats2 = store.record_reading_session_on_date("b1", 900, dec15).unwrap();
        assert_eq!(stats2.total_days_read, 5);
        assert_eq!(stats2.current_streak_days, 3);
        assert_eq!(stats2.longest_streak_days, 3);
        assert!(stats2.today_goal_met);

        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn progress_calculation_updates_book_and_finished_flag() {
        let dir = temp_dir("progress");
        let mut store = LibraryStore::open(&dir).unwrap();
        let book = LibraryBook {
            id: "test:1".into(),
            title: "Test Book".into(),
            authors: vec!["Author".into()],
            format: BookFormat::Epub,
            file_path: "dummy.epub".into(),
            cover_url: None,
            source_label: "Local".into(),
            total_chapters: 4,
            current_chapter: 0,
            chapter_scroll_offset: 0.0,
            progress_percent: 0.0,
            added_at_epoch_sec: 1,
            last_read_epoch_sec: None,
            total_reading_seconds: 0,
            is_finished: false,
            comic_direction: ComicDirection::Ltr,
            shelves: Vec::new(),
            series_name: None,
            volume_number: None,
        };
        store.upsert_book(book).unwrap();

        let mid = store.update_progress("test:1", 1, 0.5, None).unwrap();
        assert!((mid.progress_percent - 37.5).abs() < 0.01);
        assert!(!mid.is_finished);

        let done = store.update_progress("test:1", 3, 0.95, None).unwrap();
        assert!(done.is_finished);

        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn highlights_shelves_and_series_detection_work() {
        let dir = temp_dir("hl_shelf");
        let mut store = LibraryStore::open(&dir).unwrap();
        let (s_name, v_num) = detect_series_and_volume("Attack on Titan, Vol. 12");
        assert_eq!(s_name.as_deref(), Some("Attack on Titan"));
        assert_eq!(v_num, Some(12));

        let book = LibraryBook {
            id: "test:hl".into(),
            title: "Attack on Titan, Vol. 12".into(),
            authors: vec!["Hajime Isayama".into()],
            format: BookFormat::Epub,
            file_path: "dummy.epub".into(),
            cover_url: None,
            source_label: "Local".into(),
            total_chapters: 3,
            current_chapter: 0,
            chapter_scroll_offset: 0.0,
            progress_percent: 0.0,
            added_at_epoch_sec: 1,
            last_read_epoch_sec: None,
            total_reading_seconds: 0,
            is_finished: false,
            comic_direction: ComicDirection::Ltr,
            shelves: Vec::new(),
            series_name: s_name,
            volume_number: v_num,
        };
        store.upsert_book(book).unwrap();
        store.create_shelf("Favorites").unwrap();
        let shelved = store.set_book_shelves("test:hl", vec!["Favorites".into()]).unwrap();
        assert_eq!(shelved.shelves, vec!["Favorites"]);

        store
            .add_highlight(Highlight {
                id: "hl1".into(),
                book_id: "test:hl".into(),
                chapter_index: 0,
                scroll_offset: 0.25,
                excerpt: "Beyond the walls lies the ocean.".into(),
                note: "Key quote".into(),
                color: HighlightColor::Mint,
                created_at_epoch_sec: 5,
            })
            .unwrap();
        let md = store.export_highlights_markdown("test:hl").unwrap();
        assert!(md.contains("Beyond the walls lies the ocean."));
        assert!(md.contains("**Note:** Key quote"));

        let _ = fs::remove_dir_all(dir);
    }
}
