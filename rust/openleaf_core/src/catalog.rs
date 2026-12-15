use crate::extensions::query_extension;
use crate::models::{
    BookFormat, BrowseCatalogPage, BrowseShelfLink, CatalogBook, CatalogSource, LibraryExtension,
    OpenLeafError,
};
use quick_xml::events::Event;
use quick_xml::Reader;
use serde::Deserialize;
use std::collections::{HashMap, HashSet};
use std::fs::File;
use std::io::{copy, Read};
use std::path::Path;
use std::time::Duration;
use url::Url;

const USER_AGENT: &str = "OpenLeafReader/0.2 (Android; Rust)";
const GUTENBERG_SEARCH_OPDS: &str = "https://www.gutenberg.org/ebooks/search.opds/?query=";
const GUTENBERG_POPULAR_OPDS: &str = "https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads";

/// Builds a shared HTTP agent with fast connect/read timeouts so dead endpoints never hang the UI.
pub fn build_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(6))
        .timeout_read(Duration::from_secs(12))
        .user_agent(USER_AGENT)
        .build()
}

/// Resolves a possibly-relative URL against `base_url`.
pub fn resolve_url(base_url: &str, href: &str) -> String {
    let trimmed = href.trim();
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") || trimmed.starts_with("data:") {
        return trimmed.to_string();
    }
    Url::parse(base_url)
        .and_then(|base| base.join(trimmed))
        .map(|u| u.to_string())
        .unwrap_or_else(|_| trimmed.to_string())
}

/// Fetches UTF-8 text from `url`, optionally attaching an `Authorization` header.
pub fn fetch_text_with_auth(
    agent: &ureq::Agent,
    url: &str,
    auth_header: Option<&str>,
) -> Result<String, OpenLeafError> {
    let mut req = agent.get(url);
    if let Some(auth) = auth_header.filter(|s| !s.trim().is_empty()) {
        req = req.set("Authorization", auth.trim());
    }
    let resp = req.call().map_err(|e| OpenLeafError::Network {
        detail: format!("HTTP request to {url} failed: {e}"),
    })?;
    resp.into_string().map_err(|e| OpenLeafError::Io {
        detail: format!("Failed reading response body: {e}"),
    })
}

/// Searches enabled built-in catalogs and enabled user extensions concurrently.
pub fn search_catalogs(
    query: &str,
    sources: &[CatalogSource],
    extensions: &[LibraryExtension],
    existing_ids: &HashSet<String>,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "Search query cannot be empty".to_string(),
        });
    }

    let enabled_extensions: Vec<&LibraryExtension> = if sources.contains(&CatalogSource::Extension) {
        extensions.iter().filter(|e| e.enabled).collect()
    } else {
        Vec::new()
    };

    let built_in_sources: Vec<CatalogSource> = sources
        .iter()
        .copied()
        .filter(|s| *s != CatalogSource::Extension)
        .collect();

    let (results, errors) = std::thread::scope(|scope| {
        let mut handles = Vec::new();
        for source in &built_in_sources {
            handles.push(scope.spawn(move || {
                let agent = build_agent();
                let res = match source {
                    CatalogSource::Gutenberg => search_gutenberg_opds(&agent, trimmed),
                    CatalogSource::OpenLibrary => search_open_library(&agent, trimmed),
                    CatalogSource::InternetArchive => search_internet_archive(&agent, trimmed),
                    CatalogSource::Arxiv => search_arxiv(&agent, trimmed),
                    CatalogSource::OpenBooks => search_openalex_books(&agent, trimmed),
                    CatalogSource::Extension => Ok(Vec::new()),
                };
                (source.display_name().to_string(), res)
            }));
        }
        for ext in &enabled_extensions {
            handles.push(scope.spawn(move || (ext.name.clone(), query_extension(ext, trimmed))));
        }

        let mut batches: Vec<Vec<CatalogBook>> = Vec::new();
        let mut errors = Vec::new();
        for h in handles {
            match h.join() {
                Ok((_name, Ok(items))) if !items.is_empty() => batches.push(items),
                Ok((_name, Ok(_))) => {}
                Ok((name, Err(e))) => errors.push(format!("{name}: {e}")),
                Err(_) => errors.push("Worker thread panicked".to_string()),
            }
        }
        let flattened: Vec<CatalogBook> = batches.into_iter().flatten().collect();
        let results = rank_and_dedupe_catalog(trimmed, flattened);
        (results, errors)
    });

    if results.is_empty() && !errors.is_empty() {
        return Err(OpenLeafError::Network {
            detail: errors.join("; "),
        });
    }

    let mut out = results;
    for item in &mut out {
        item.is_in_library = existing_ids.contains(&item.id);
    }
    Ok(out)
}

/// Scores search results by query relevance, filters out unrelated noise, and deduplicates editions.
pub fn rank_and_dedupe_catalog(query: &str, items: Vec<CatalogBook>) -> Vec<CatalogBook> {
    let norm_q = normalize_text(query);
    if norm_q.is_empty() {
        return items;
    }
    let query_is_ascii = query.is_ascii();
    let tokens = significant_tokens(&norm_q);

    let mut scored: Vec<(i32, CatalogBook)> = items
        .into_iter()
        .filter_map(|book| {
            let norm_title = normalize_text(&book.title);
            let norm_authors = normalize_text(&book.authors.join(" "));
            let title_words: HashSet<&str> = norm_title.split_whitespace().collect();
            let author_words: HashSet<&str> = norm_authors.split_whitespace().collect();

            let title_hits = tokens
                .iter()
                .filter(|t| title_words.contains(t.as_str()) || norm_title.contains(t.as_str()))
                .count();
            let author_hits = tokens
                .iter()
                .filter(|t| author_words.contains(t.as_str()) || norm_authors.contains(t.as_str()))
                .count();

            // Filter out off-topic entries from broad full-text repositories.
            if matches!(
                book.source,
                CatalogSource::InternetArchive | CatalogSource::Arxiv | CatalogSource::OpenBooks
            ) && !tokens.is_empty()
            {
                if title_hits == 0 && author_hits == 0 {
                    return None;
                }
                if tokens.len() >= 2 && title_hits == 0 && author_hits < tokens.len() {
                    return None;
                }
            }

            let mut score = 0i32;
            if norm_title == norm_q {
                score += 160;
            } else if norm_title.starts_with(&norm_q) {
                score += 95;
            } else if norm_title.contains(&norm_q) {
                score += 65;
            }

            if !tokens.is_empty() {
                score += ((title_hits * 60) / tokens.len()) as i32;
                score += ((author_hits * 40) / tokens.len()) as i32;
            }

            if query_is_ascii {
                let lang = book.language.as_deref().unwrap_or("").to_ascii_lowercase();
                let is_non_english = (!lang.is_empty()
                    && !lang.starts_with("en")
                    && lang != "english")
                    || !book.title.is_ascii()
                        && book.title.chars().filter(|c| !c.is_ascii() && c.is_alphabetic()).count() > 2;
                if is_non_english {
                    score -= 30;
                } else {
                    score += 18;
                }
            }

            score += match book.source {
                CatalogSource::Extension => 26,
                CatalogSource::Gutenberg => 24,
                CatalogSource::OpenLibrary => 15,
                CatalogSource::InternetArchive => 12,
                CatalogSource::OpenBooks => 6,
                CatalogSource::Arxiv => 1,
            };
            if book.format == BookFormat::Epub {
                score += 6;
            }
            if let Some(dl) = book.download_count {
                score += ((dl as f64).log10().clamp(0.0, 5.0)) as i32;
            }

            Some((score, book))
        })
        .collect();

    scored.sort_by(|a, b| b.0.cmp(&a.0));

    let mut deduped: Vec<CatalogBook> = Vec::with_capacity(scored.len());
    let mut index_by_key: HashMap<(String, String), usize> = HashMap::new();
    for (_score, book) in scored {
        let title_key = normalize_text(&book.title);
        let author_key = book
            .authors
            .first()
            .map(|a| normalize_text(a))
            .unwrap_or_default();
        let key = (title_key, author_key);
        if let Some(&existing_idx) = index_by_key.get(&key) {
            for candidate in book.ia_candidates {
                if !deduped[existing_idx].ia_candidates.contains(&candidate) {
                    deduped[existing_idx].ia_candidates.push(candidate);
                }
            }
            if deduped[existing_idx].cover_url.is_none() {
                deduped[existing_idx].cover_url = book.cover_url;
            }
        } else {
            index_by_key.insert(key, deduped.len());
            deduped.push(book);
        }
    }

    deduped
}

fn normalize_text(input: &str) -> String {
    input
        .chars()
        .map(|c| {
            if c.is_alphanumeric() {
                c.to_ascii_lowercase()
            } else {
                ' '
            }
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn significant_tokens(norm_q: &str) -> Vec<String> {
    const STOP_WORDS: &[&str] = &["the", "a", "an", "of", "in", "on", "to", "and", "by", "for"];
    let all: Vec<String> = norm_q.split_whitespace().map(str::to_string).collect();
    let filtered: Vec<String> = all
        .iter()
        .filter(|w| !STOP_WORDS.contains(&w.as_str()))
        .cloned()
        .collect();
    if filtered.is_empty() {
        all
    } else {
        filtered
    }
}

/// Fetches popular public-domain books for the Discover shelf (fast Gutenberg OPDS with Open Library fallback).
pub fn browse_featured(existing_ids: &HashSet<String>) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let agent = build_agent();
    let mut items = match fetch_text_with_auth(&agent, GUTENBERG_POPULAR_OPDS, None) {
        Ok(xml) => parse_gutenberg_opds_feed(&xml, GUTENBERG_POPULAR_OPDS)?,
        Err(_) => Vec::new(),
    };
    if items.is_empty() {
        items = search_open_library(&agent, "classic literature")?;
    }
    for item in &mut items {
        item.is_in_library = existing_ids.contains(&item.id);
    }
    Ok(items)
}

/// Browses a built-in library catalog page-by-page (supporting pagination when available).
pub fn browse_builtin_catalog(
    source: CatalogSource,
    page_url: Option<&str>,
    existing_ids: &HashSet<String>,
) -> Result<BrowseCatalogPage, OpenLeafError> {
    let agent = build_agent();
    let requested = page_url.map(str::trim).filter(|s| !s.is_empty());

    let mut page = match source {
        CatalogSource::Gutenberg => {
            let url = requested.unwrap_or(GUTENBERG_POPULAR_OPDS);
            let xml = fetch_text_with_auth(&agent, url, None)?;
            let (books, next_page_url) = parse_gutenberg_opds_page(&xml, url)?;
            BrowseCatalogPage {
                source_title: source.display_name().to_string(),
                current_url: url.to_string(),
                next_page_url,
                shelves: Vec::new(),
                books,
            }
        }
        CatalogSource::OpenLibrary => {
            let default_url = "https://openlibrary.org/search.json?q=ebook_access%3Apublic&sort=editions&limit=25&page=1&fields=key,title,author_name,cover_i,ia,ebook_access,language,subject";
            let url = requested.unwrap_or(default_url);
            let body = fetch_text_with_auth(&agent, url, None)?;
            let books = parse_open_library_json(&body)?;
            let next_page_url = if books.len() >= 10 {
                increment_query_param(url, "page", 1, 1)
            } else {
                None
            };
            BrowseCatalogPage {
                source_title: source.display_name().to_string(),
                current_url: url.to_string(),
                next_page_url,
                shelves: Vec::new(),
                books,
            }
        }
        CatalogSource::InternetArchive => {
            let comics_url = "https://archive.org/advancedsearch.php?q=mediatype%3Atexts+AND+format%3A%22Comic+Book+ZIP%22+AND+NOT+access-restricted-item%3Atrue&fl[]=identifier,title,creator,description,language,subject,downloads,format&sort[]=downloads+desc&rows=25&page=1&output=json";
            let default_url = "https://archive.org/advancedsearch.php?q=mediatype%3Atexts+AND+(format%3AEPUB+OR+format%3A%22Text+PDF%22+OR+format%3A%22Comic+Book+ZIP%22)+AND+NOT+access-restricted-item%3Atrue&fl[]=identifier,title,creator,description,language,subject,downloads,format&sort[]=downloads+desc&rows=25&page=1&output=json";
            let url = requested.unwrap_or(default_url);
            let body = fetch_text_with_auth(&agent, url, None)?;
            let books = parse_internet_archive_json(&body)?;
            let next_page_url = if books.len() >= 10 {
                increment_query_param(url, "page", 1, 1)
            } else {
                None
            };
            let shelves = if requested.is_none() {
                vec![
                    BrowseShelfLink {
                        title: "Comics & Manga (CBZ)".to_string(),
                        url: comics_url.to_string(),
                        subtitle: Some("Public-domain comic archives playable in OpenLeaf Comic Reader".to_string()),
                    },
                    BrowseShelfLink {
                        title: "All Books (EPUB, PDF & Comics)".to_string(),
                        url: default_url.to_string(),
                        subtitle: Some("Most downloaded open-access texts on Archive.org".to_string()),
                    },
                ]
            } else {
                Vec::new()
            };
            BrowseCatalogPage {
                source_title: source.display_name().to_string(),
                current_url: url.to_string(),
                next_page_url,
                shelves,
                books,
            }
        }
        CatalogSource::Arxiv => {
            let default_url = "https://export.arxiv.org/api/query?search_query=cat:cs.*+OR+cat:physics.*+OR+cat:math.*&sortBy=submittedDate&sortOrder=descending&start=0&max_results=20";
            let url = requested.unwrap_or(default_url);
            let xml = fetch_text_with_auth(&agent, url, None)?;
            let mut p = parse_opds_browse_page(&xml, CatalogSource::Arxiv, source.display_name(), url)?;
            if p.next_page_url.is_none() && p.books.len() >= 10 {
                p.next_page_url = increment_query_param(url, "start", 20, 0);
            }
            p
        }
        CatalogSource::OpenBooks => {
            let default_url = "https://api.openalex.org/works?filter=is_oa:true,type:book,has_fulltext:true&sort=cited_by_count:desc&per-page=35&page=1&select=id,title,authorships,best_oa_location,primary_location,publication_year";
            let url = requested.unwrap_or(default_url);
            let body = fetch_text_with_auth(&agent, url, None)?;
            let books = parse_openalex_json(&body)?;
            let next_page_url = if !books.is_empty() {
                increment_query_param(url, "page", 1, 1)
            } else {
                None
            };
            BrowseCatalogPage {
                source_title: source.display_name().to_string(),
                current_url: url.to_string(),
                next_page_url,
                shelves: Vec::new(),
                books,
            }
        }
        CatalogSource::Extension => {
            return Err(OpenLeafError::InvalidInput {
                detail: "Use browse_extension for custom extensions".to_string(),
            });
        }
    };

    for item in &mut page.books {
        item.is_in_library = existing_ids.contains(&item.id);
    }
    Ok(page)
}

fn increment_query_param(url_str: &str, key: &str, step: i64, default_val: i64) -> Option<String> {
    let mut parsed = Url::parse(url_str).ok()?;
    let mut current = default_val;
    let mut pairs: Vec<(String, String)> = parsed
        .query_pairs()
        .map(|(k, v)| {
            if k == key {
                if let Ok(n) = v.parse::<i64>() {
                    current = n;
                }
            }
            (k.into_owned(), v.into_owned())
        })
        .collect();
    let next_val = current.saturating_add(step).to_string();
    let mut replaced = false;
    for (k, v) in &mut pairs {
        if k == key {
            *v = next_val.clone();
            replaced = true;
        }
    }
    if !replaced {
        pairs.push((key.to_string(), next_val));
    }
    parsed.query_pairs_mut().clear().extend_pairs(pairs);
    Some(parsed.to_string())
}

/// Downloads a catalog book (trying primary URL plus backup Internet Archive mirrors) into `dest_dir`.
pub fn download_catalog_book(
    book: &CatalogBook,
    dest_dir: &Path,
) -> Result<(String, BookFormat), OpenLeafError> {
    let agent = build_agent();
    let safe_id: String = book
        .id
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '_' })
        .take(80)
        .collect();

    let mut candidates: Vec<(String, BookFormat)> = Vec::new();
    if let Some(url) = &book.download_url {
        let trimmed = url.trim();
        if !trimmed.is_empty() {
            if trimmed.ends_with(".opds") {
                if let Ok(resolved) = resolve_opds_item_download(&agent, trimmed) {
                    candidates.push(resolved);
                }
            } else {
                candidates.push((trimmed.to_string(), book.format));
            }
        }
    }
    for ia_id in &book.ia_candidates {
        if let Ok(resolved) = resolve_ia_download(&agent, ia_id) {
            if !candidates.iter().any(|(u, _)| u == &resolved.0) {
                candidates.push(resolved);
            }
        }
    }

    if candidates.is_empty() {
        return Err(OpenLeafError::NoDownloadableFormat {
            detail: format!("No downloadable EPUB, PDF, or TXT found for '{}'", book.title),
        });
    }

    let mut last_err: Option<OpenLeafError> = None;
    for (resolved_url, resolved_format) in candidates {
        match try_download_candidate(&agent, &resolved_url, resolved_format, dest_dir, &safe_id) {
            Ok(saved) => return Ok(saved),
            Err(e) => last_err = Some(e),
        }
    }

    Err(last_err.unwrap_or_else(|| OpenLeafError::NoDownloadableFormat {
        detail: format!("No downloadable EPUB, CBZ, PDF, or TXT found for '{}'", book.title),
    }))
}

fn try_download_candidate(
    agent: &ureq::Agent,
    resolved_url: &str,
    resolved_format: BookFormat,
    dest_dir: &Path,
    safe_id: &str,
) -> Result<(String, BookFormat), OpenLeafError> {
    let filename = format!("{safe_id}.{}", resolved_format.extension());
    let dest_path = dest_dir.join(filename);
    let tmp_path = dest_path.with_extension("part");

    let resp = agent
        .get(resolved_url)
        .call()
        .map_err(|e| OpenLeafError::Network {
            detail: format!("Failed downloading book: {e}"),
        })?;

    let content_type = resp.content_type().to_ascii_lowercase();
    if content_type.contains("text/html") {
        return Err(OpenLeafError::NoDownloadableFormat {
            detail: "This source returned a webpage instead of a direct EPUB/PDF/CBZ file — open it in the Web tab to download manually.".to_string(),
        });
    }

    let mut reader = resp.into_reader();
    {
        let mut out = File::create(&tmp_path)?;
        copy(&mut reader, &mut out)?;
    }

    let mut header = [0u8; 16];
    let n = File::open(&tmp_path).and_then(|mut f| f.read(&mut header)).unwrap_or(0);
    let prefix_lower = String::from_utf8_lossy(&header[..n]).trim_start().to_ascii_lowercase();
    if prefix_lower.starts_with("<!doc") || prefix_lower.starts_with("<html") {
        let _ = std::fs::remove_file(&tmp_path);
        return Err(OpenLeafError::NoDownloadableFormat {
            detail: "This link served an HTML page instead of an EPUB/PDF/CBZ — open it in the Web tab instead.".to_string(),
        });
    }

    let lower_url = resolved_url.to_ascii_lowercase();
    let final_format = if n >= 5 && &header[..5] == b"%PDF-" {
        BookFormat::Pdf
    } else if n >= 4 && &header[..4] == b"Rar!" {
        BookFormat::Cbr
    } else if n >= 4 && &header[..4] == b"PK\x03\x04" {
        if resolved_format == BookFormat::Cbz
            || resolved_format == BookFormat::Cbr
            || lower_url.contains(".cbz")
            || content_type.contains("cbz")
            || content_type.contains("comicbook")
        {
            BookFormat::Cbz
        } else if resolved_format == BookFormat::Fb2 || lower_url.contains(".fb2") {
            BookFormat::Fb2
        } else if resolved_format == BookFormat::Pdf {
            if crate::cbz::list_cbz_pages(&tmp_path).is_ok()
                && crate::epub::parse_epub_metadata(&tmp_path).is_err()
            {
                BookFormat::Cbz
            } else {
                BookFormat::Epub
            }
        } else {
            resolved_format
        }
    } else {
        resolved_format
    };
    let final_dest = if final_format == resolved_format {
        dest_path
    } else {
        dest_path.with_extension(final_format.extension())
    };
    std::fs::rename(&tmp_path, &final_dest)?;

    Ok((final_dest.to_string_lossy().into_owned(), final_format))
}

fn resolve_opds_item_download(
    agent: &ureq::Agent,
    item_opds_url: &str,
) -> Result<(String, BookFormat), OpenLeafError> {
    if let Ok(xml) = fetch_text_with_auth(agent, item_opds_url, None) {
        let entries = parse_opds_feed(&xml, CatalogSource::Gutenberg, "Project Gutenberg", item_opds_url)?;
        if let Some(dl) = entries.into_iter().find_map(|e| e.download_url.map(|u| (u, e.format))) {
            return Ok(dl);
        }
    }
    if let Some(id) = extract_gutenberg_id(item_opds_url) {
        return Ok((
            format!("https://www.gutenberg.org/ebooks/{id}.epub.images"),
            BookFormat::Epub,
        ));
    }
    Err(OpenLeafError::NoDownloadableFormat {
        detail: format!("Could not resolve EPUB/PDF download from {item_opds_url}"),
    })
}

fn resolve_ia_download(
    agent: &ureq::Agent,
    ia_id: &str,
) -> Result<(String, BookFormat), OpenLeafError> {
    let meta_url = format!("https://archive.org/metadata/{}/files", urlencoding::encode(ia_id));
    let json_text = fetch_text_with_auth(agent, &meta_url, None)?;
    let parsed: IaFilesResponse = serde_json::from_str(&json_text)?;

    let mut cbz_candidate: Option<String> = None;
    let mut pdf_candidate: Option<String> = None;
    for file in parsed.result {
        let lower = file.name.to_ascii_lowercase();
        if lower.contains("_encrypted") || lower.ends_with(".acsm") {
            continue;
        }
        if lower.ends_with(".cbz") && cbz_candidate.is_none() {
            cbz_candidate = Some(file.name);
            continue;
        }
        if lower.ends_with(".epub") {
            let encoded = urlencoding::encode(&file.name);
            return Ok((
                format!("https://archive.org/download/{ia_id}/{encoded}"),
                BookFormat::Epub,
            ));
        }
        if lower.ends_with(".pdf") && pdf_candidate.is_none() {
            pdf_candidate = Some(file.name);
        }
    }

    if let Some(cbz_name) = cbz_candidate {
        let encoded = urlencoding::encode(&cbz_name);
        return Ok((
            format!("https://archive.org/download/{ia_id}/{encoded}"),
            BookFormat::Cbz,
        ));
    }

    if let Some(pdf_name) = pdf_candidate {
        let encoded = urlencoding::encode(&pdf_name);
        return Ok((
            format!("https://archive.org/download/{ia_id}/{encoded}"),
            BookFormat::Pdf,
        ));
    }

    Err(OpenLeafError::NoDownloadableFormat {
        detail: format!("Internet Archive item '{ia_id}' has no unencrypted CBZ, EPUB, or PDF file"),
    })
}

fn search_gutenberg_opds(agent: &ureq::Agent, query: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let url = format!("{GUTENBERG_SEARCH_OPDS}{}", urlencoding::encode(query));
    let xml = fetch_text_with_auth(agent, &url, None)?;
    parse_gutenberg_opds_feed(&xml, &url)
}

fn search_open_library(agent: &ureq::Agent, query: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let q = format!("{query} ebook_access:public");
    let url = format!(
        "https://openlibrary.org/search.json?q={}&limit=20&fields=key,title,author_name,cover_i,ia,ebook_access,language,subject",
        urlencoding::encode(&q)
    );
    let body = fetch_text_with_auth(agent, &url, None)?;
    parse_open_library_json(&body)
}

fn search_internet_archive(agent: &ureq::Agent, query: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let safe_q = query.replace(['"', '(', ')'], " ");
    let safe_q = safe_q.trim();
    let strict_eng_q = format!(
        "(title:({safe_q}) OR creator:({safe_q})) AND mediatype:texts AND (format:EPUB OR format:\"Text PDF\" OR format:\"Comic Book ZIP\") AND NOT access-restricted-item:true AND (language:English OR language:eng)"
    );
    let url = format!(
        "https://archive.org/advancedsearch.php?q={}&fl[]=identifier,title,creator,description,language,subject,downloads,format&sort[]=downloads+desc&rows=20&page=1&output=json",
        urlencoding::encode(&strict_eng_q)
    );
    let body = fetch_text_with_auth(agent, &url, None)?;
    let mut items = parse_internet_archive_json(&body)?;
    if items.len() < 3 {
        let broad_title_q = format!(
            "(title:({safe_q}) OR creator:({safe_q})) AND mediatype:texts AND (format:EPUB OR format:\"Text PDF\" OR format:\"Comic Book ZIP\") AND NOT access-restricted-item:true"
        );
        let fallback_url = format!(
            "https://archive.org/advancedsearch.php?q={}&fl[]=identifier,title,creator,description,language,subject,downloads,format&sort[]=downloads+desc&rows=15&page=1&output=json",
            urlencoding::encode(&broad_title_q)
        );
        if let Ok(fb_body) = fetch_text_with_auth(agent, &fallback_url, None) {
            if let Ok(fb_items) = parse_internet_archive_json(&fb_body) {
                for b in fb_items {
                    if !items.iter().any(|existing| existing.id == b.id) {
                        items.push(b);
                    }
                }
            }
        }
    }
    Ok(items)
}

fn search_arxiv(agent: &ureq::Agent, query: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let url = format!(
        "https://export.arxiv.org/api/query?search_query=all:{}&max_results=15",
        urlencoding::encode(query)
    );
    let xml = fetch_text_with_auth(agent, &url, None)?;
    parse_opds_feed(&xml, CatalogSource::Arxiv, "arXiv Papers", &url)
}

fn search_openalex_books(agent: &ureq::Agent, query: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let url = format!(
        "https://api.openalex.org/works?search={}&filter=is_oa:true,type:book,has_fulltext:true&per-page=35&select=id,title,authorships,best_oa_location,primary_location,publication_year",
        urlencoding::encode(query)
    );
    let body = fetch_text_with_auth(agent, &url, None)?;
    parse_openalex_json(&body)
}

/// Parses OpenAlex open-access book works JSON (`type:book`), keeping entries with direct `pdf_url`.
pub fn parse_openalex_json(body: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let parsed: OpenAlexResponse = serde_json::from_str(body)?;
    Ok(parsed
        .results
        .into_iter()
        .filter_map(|work| {
            let title = work.title?.trim().to_string();
            if title.is_empty() {
                return None;
            }
            let pdf_url = work
                .best_oa_location
                .as_ref()
                .and_then(|l| l.pdf_url.clone())
                .or_else(|| work.primary_location.as_ref().and_then(|l| l.pdf_url.clone()))
                .map(|u| u.trim().to_string())
                .filter(|u| u.starts_with("http://") || u.starts_with("https://"))?;

            let authors: Vec<String> = work
                .authorships
                .into_iter()
                .filter_map(|a| a.author.and_then(|au| au.display_name))
                .map(|n| n.trim().to_string())
                .filter(|n| !n.is_empty())
                .take(4)
                .collect();

            let venue = work
                .best_oa_location
                .and_then(|l| l.source)
                .and_then(|s| s.display_name);
            let summary = match (venue, work.publication_year) {
                (Some(v), Some(y)) => Some(format!("{v} ({y})")),
                (Some(v), None) => Some(v),
                (None, Some(y)) => Some(format!("Published {y}")),
                (None, None) => None,
            };

            let short_id = work.id.rsplit('/').next().unwrap_or(&title);
            Some(CatalogBook {
                id: format!("oa:{short_id}"),
                source: CatalogSource::OpenBooks,
                source_name: CatalogSource::OpenBooks.display_name().to_string(),
                title,
                authors,
                summary,
                cover_url: None,
                download_url: Some(pdf_url),
                ia_candidates: Vec::new(),
                format: BookFormat::Pdf,
                language: None,
                subjects: Vec::new(),
                download_count: None,
                is_in_library: false,
            })
        })
        .collect())
}

/// Parses Project Gutenberg's OPDS search/popular feed (extracting `/ebooks/{id}.opds` entries).
pub fn parse_gutenberg_opds_feed(
    xml: &str,
    base_url: &str,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    Ok(parse_gutenberg_opds_page(xml, base_url)?.0)
}

/// Parses Project Gutenberg's OPDS feed along with an optional feed-level `rel="next"` URL.
pub fn parse_gutenberg_opds_page(
    xml: &str,
    base_url: &str,
) -> Result<(Vec<CatalogBook>, Option<String>), OpenLeafError> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut entries = Vec::new();
    let mut next_page_url: Option<String> = None;

    let mut in_entry = false;
    let mut current_tag: Option<Vec<u8>> = None;
    let mut id = String::new();
    let mut title = String::new();
    let mut content = String::new();
    let mut item_href: Option<String> = None;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let qname = e.name();
                let tag = local_name(qname.as_ref()).to_vec();
                if tag == b"entry" {
                    in_entry = true;
                    id.clear();
                    title.clear();
                    content.clear();
                    item_href = None;
                } else if in_entry {
                    if tag == b"link" {
                        if let Some(href) = attr_value(&e, b"href") {
                            if extract_gutenberg_id(&href).is_some() {
                                item_href = Some(resolve_url(base_url, &href));
                            }
                        }
                    } else {
                        current_tag = Some(tag);
                    }
                } else if tag == b"link" && next_page_url.is_none() {
                    let rel = attr_value(&e, b"rel").unwrap_or_default().to_ascii_lowercase();
                    if rel == "next" {
                        if let Some(href) = attr_value(&e, b"href") {
                            next_page_url = Some(resolve_url(base_url, &href));
                        }
                    }
                }
            }
            Ok(Event::Empty(e)) if in_entry => {
                let qname = e.name();
                if local_name(qname.as_ref()) == b"link" {
                    if let Some(href) = attr_value(&e, b"href") {
                        if extract_gutenberg_id(&href).is_some() {
                            item_href = Some(resolve_url(base_url, &href));
                        }
                    }
                }
            }
            Ok(Event::Empty(e)) if !in_entry => {
                let qname = e.name();
                if local_name(qname.as_ref()) == b"link" && next_page_url.is_none() {
                    let rel = attr_value(&e, b"rel").unwrap_or_default().to_ascii_lowercase();
                    if rel == "next" {
                        if let Some(href) = attr_value(&e, b"href") {
                            next_page_url = Some(resolve_url(base_url, &href));
                        }
                    }
                }
            }
            Ok(Event::Text(t)) if in_entry => {
                if let Some(tag) = &current_tag {
                    let txt = t.unescape().unwrap_or_default().trim().to_string();
                    if !txt.is_empty() {
                        match tag.as_slice() {
                            b"id" if id.is_empty() => id = txt,
                            b"title" if title.is_empty() => title = txt,
                            b"content" if content.is_empty() => content = txt,
                            _ => {}
                        }
                    }
                }
            }
            Ok(Event::End(e)) => {
                let qname = e.name();
                if local_name(qname.as_ref()) == b"entry" && in_entry {
                    in_entry = false;
                    let gut_id = item_href
                        .as_deref()
                        .and_then(extract_gutenberg_id)
                        .or_else(|| extract_gutenberg_id(&id));
                    if let Some(ebook_no) = gut_id {
                        if !title.is_empty() {
                            let authors = if content.is_empty()
                                || content.to_ascii_lowercase().ends_with("downloads")
                            {
                                Vec::new()
                            } else {
                                vec![content.clone()]
                            };
                            entries.push(CatalogBook {
                                id: format!("gutenberg:{ebook_no}"),
                                source: CatalogSource::Gutenberg,
                                source_name: CatalogSource::Gutenberg.display_name().to_string(),
                                title: title.clone(),
                                authors,
                                summary: None,
                                cover_url: Some(format!(
                                    "https://www.gutenberg.org/cache/epub/{ebook_no}/pg{ebook_no}.cover.medium.jpg"
                                )),
                                download_url: Some(
                                    item_href
                                        .clone()
                                        .unwrap_or_else(|| format!("https://www.gutenberg.org/ebooks/{ebook_no}.opds")),
                                ),
                                ia_candidates: Vec::new(),
                                format: BookFormat::Epub,
                                language: None,
                                subjects: Vec::new(),
                                download_count: None,
                                is_in_library: false,
                            });
                        }
                    }
                }
                current_tag = None;
            }
            Ok(Event::Eof) => break,
            Err(e) => {
                return Err(OpenLeafError::Parse {
                    detail: format!("Gutenberg OPDS parse error: {e}"),
                })
            }
            _ => {}
        }
        buf.clear();
    }

    Ok((entries, next_page_url))
}

fn extract_gutenberg_id(url_or_id: &str) -> Option<String> {
    let trimmed = url_or_id.trim();
    let tail = trimmed.rsplit('/').next()?;
    let digits = tail.strip_suffix(".opds")?;
    if !digits.is_empty() && digits.bytes().all(|b| b.is_ascii_digit()) {
        Some(digits.to_string())
    } else {
        None
    }
}

/// Parses Open Library search JSON, retaining public-domain books and sorting readable IA candidates first.
pub fn parse_open_library_json(body: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let parsed: OpenLibraryResponse = serde_json::from_str(body)?;
    Ok(parsed
        .docs
        .into_iter()
        .filter_map(|doc| {
            let mut ia = doc.ia.unwrap_or_default();
            if ia.is_empty() {
                return None;
            }
            let access = doc.ebook_access.as_deref().unwrap_or("");
            if access != "public" {
                return None;
            }
            // Prefer non-BWB/non-ISBN scan IDs (e.g., Gutenberg/University Archive scans) first.
            ia.sort_by_key(|id| {
                if id.starts_with("bwb_") || id.starts_with("isbn_") {
                    1
                } else {
                    0
                }
            });
            ia.truncate(8);
            let primary = ia[0].clone();
            let cover_url = doc
                .cover_i
                .map(|id| format!("https://covers.openlibrary.org/b/id/{id}-M.jpg"));
            Some(CatalogBook {
                id: format!("ol:{primary}"),
                source: CatalogSource::OpenLibrary,
                source_name: CatalogSource::OpenLibrary.display_name().to_string(),
                title: doc.title?,
                authors: doc.author_name.unwrap_or_default(),
                summary: None,
                cover_url,
                download_url: None,
                ia_candidates: ia,
                format: BookFormat::Epub,
                language: doc.language.and_then(|mut l| l.drain(..).next()),
                subjects: doc.subject.unwrap_or_default().into_iter().take(4).collect(),
                download_count: None,
                is_in_library: false,
            })
        })
        .collect())
}

/// Parses Internet Archive `advancedsearch.php` JSON responses.
pub fn parse_internet_archive_json(body: &str) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let parsed: IaSearchResponse = serde_json::from_str(body)?;
    Ok(parsed
        .response
        .docs
        .into_iter()
        .filter_map(|doc| {
            let title = doc.title?;
            let id = doc.identifier;
            let formats: Vec<String> = doc.format.map(|f| f.into_vec()).unwrap_or_default();
            let inferred_fmt = if formats
                .iter()
                .any(|f| f.eq_ignore_ascii_case("Comic Book ZIP") || f.eq_ignore_ascii_case("CBZ"))
                && !formats.iter().any(|f| f.eq_ignore_ascii_case("EPUB"))
            {
                BookFormat::Cbz
            } else if formats
                .iter()
                .any(|f| f.eq_ignore_ascii_case("EPUB"))
            {
                BookFormat::Epub
            } else if formats.iter().any(|f| f.to_ascii_lowercase().contains("pdf")) {
                BookFormat::Pdf
            } else {
                BookFormat::Epub
            };
            Some(CatalogBook {
                id: format!("ia:{id}"),
                source: CatalogSource::InternetArchive,
                source_name: CatalogSource::InternetArchive.display_name().to_string(),
                title,
                authors: doc.creator.map(|c| c.into_vec()).unwrap_or_default(),
                summary: doc.description.and_then(|d| d.into_vec().into_iter().next()),
                cover_url: Some(format!("https://archive.org/services/img/{id}")),
                download_url: None,
                ia_candidates: vec![id],
                format: inferred_fmt,
                language: doc
                    .language
                    .and_then(|l| l.into_vec().into_iter().next()),
                subjects: doc
                    .subject
                    .map(|s| s.into_vec())
                    .unwrap_or_default()
                    .into_iter()
                    .take(4)
                    .collect(),
                download_count: doc.downloads,
                is_in_library: false,
            })
        })
        .collect())
}

/// Parses OPDS 1.2 / Atom XML catalog entries (including arXiv & Standard Ebooks) into `CatalogBook`s.
pub fn parse_opds_feed(
    xml: &str,
    source: CatalogSource,
    source_name: &str,
    base_url: &str,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    Ok(parse_opds_browse_page(xml, source, source_name, base_url)?.books)
}

/// Parses an OPDS 1.2 / Atom feed into books, subsection shelves, and an optional `next` page URL.
pub fn parse_opds_browse_page(
    xml: &str,
    source: CatalogSource,
    source_name: &str,
    base_url: &str,
) -> Result<BrowseCatalogPage, OpenLeafError> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut entries = Vec::new();
    let mut shelves = Vec::new();
    let mut next_page_url: Option<String> = None;

    let mut in_entry = false;
    let mut in_author = false;
    let mut current_tag: Option<Vec<u8>> = None;

    let mut id = String::new();
    let mut title = String::new();
    let mut authors: Vec<String> = Vec::new();
    let mut summary = String::new();
    let mut cover_url: Option<String> = None;
    let mut epub_url: Option<String> = None;
    let mut cbz_url: Option<String> = None;
    let mut cbr_url: Option<String> = None;
    let mut cbt_url: Option<String> = None;
    let mut fb2_url: Option<String> = None;
    let mut pdf_url: Option<String> = None;
    let mut txt_url: Option<String> = None;
    let mut nav_url: Option<String> = None;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let qname = e.name();
                let tag = local_name(qname.as_ref()).to_vec();
                if tag == b"entry" {
                    in_entry = true;
                    id.clear();
                    title.clear();
                    authors.clear();
                    summary.clear();
                    cover_url = None;
                    epub_url = None;
                    cbz_url = None;
                    cbr_url = None;
                    cbt_url = None;
                    fb2_url = None;
                    pdf_url = None;
                    txt_url = None;
                    nav_url = None;
                } else if in_entry {
                    if tag == b"author" {
                        in_author = true;
                    } else if tag == b"link" {
                        inspect_opds_link(
                            &e,
                            base_url,
                            &mut cover_url,
                            &mut epub_url,
                            &mut cbz_url,
                            &mut cbr_url,
                            &mut cbt_url,
                            &mut fb2_url,
                            &mut pdf_url,
                            &mut txt_url,
                            &mut nav_url,
                        );
                    } else {
                        current_tag = Some(tag);
                    }
                } else if tag == b"link" && next_page_url.is_none() {
                    let rel = attr_value(&e, b"rel").unwrap_or_default().to_ascii_lowercase();
                    if rel == "next" {
                        if let Some(href) = attr_value(&e, b"href") {
                            next_page_url = Some(resolve_url(base_url, &href));
                        }
                    }
                }
            }
            Ok(Event::Empty(e)) if in_entry => {
                let qname = e.name();
                if local_name(qname.as_ref()) == b"link" {
                    inspect_opds_link(
                        &e,
                        base_url,
                        &mut cover_url,
                        &mut epub_url,
                        &mut cbz_url,
                        &mut cbr_url,
                        &mut cbt_url,
                        &mut fb2_url,
                        &mut pdf_url,
                        &mut txt_url,
                        &mut nav_url,
                    );
                }
            }
            Ok(Event::Empty(e)) if !in_entry => {
                let qname = e.name();
                if local_name(qname.as_ref()) == b"link" && next_page_url.is_none() {
                    let rel = attr_value(&e, b"rel").unwrap_or_default().to_ascii_lowercase();
                    if rel == "next" {
                        if let Some(href) = attr_value(&e, b"href") {
                            next_page_url = Some(resolve_url(base_url, &href));
                        }
                    }
                }
            }
            Ok(Event::Text(t)) if in_entry => {
                if let Some(tag) = &current_tag {
                    let text = t.unescape().unwrap_or_default().trim().to_string();
                    if !text.is_empty() {
                        match tag.as_slice() {
                            b"id" if id.is_empty() => id = text,
                            b"title" if title.is_empty() => title = text,
                            b"name" if in_author => authors.push(text),
                            b"summary" | b"content" if summary.is_empty() => summary = text,
                            _ => {}
                        }
                    }
                }
            }
            Ok(Event::End(e)) => {
                let qname = e.name();
                let tag = local_name(qname.as_ref());
                if tag == b"author" {
                    in_author = false;
                } else if tag == b"entry" && in_entry {
                    in_entry = false;
                    let clean_title = title.split_whitespace().collect::<Vec<_>>().join(" ");
                    let chosen = cbz_url
                        .take()
                        .map(|u| (u, BookFormat::Cbz))
                        .or_else(|| cbt_url.take().map(|u| (u, BookFormat::Cbt)))
                        .or_else(|| cbr_url.take().map(|u| (u, BookFormat::Cbr)))
                        .or_else(|| epub_url.take().map(|u| (u, BookFormat::Epub)))
                        .or_else(|| fb2_url.take().map(|u| (u, BookFormat::Fb2)))
                        .or_else(|| pdf_url.take().map(|u| (u, BookFormat::Pdf)))
                        .or_else(|| txt_url.take().map(|u| (u, BookFormat::Txt)));
                    if let Some((download_url, format)) = chosen {
                        if !clean_title.is_empty() {
                            let final_id = if id.is_empty() {
                                format!("opds:{clean_title}")
                            } else {
                                format!("opds:{id}")
                            };
                            entries.push(CatalogBook {
                                id: final_id,
                                source,
                                source_name: source_name.to_string(),
                                title: clean_title,
                                authors: authors.clone(),
                                summary: if summary.is_empty() {
                                    None
                                } else {
                                    Some(summary.clone())
                                },
                                cover_url: cover_url.clone(),
                                download_url: Some(download_url),
                                ia_candidates: Vec::new(),
                                format,
                                language: None,
                                subjects: Vec::new(),
                                download_count: None,
                                is_in_library: false,
                            });
                        }
                    } else if let Some(shelf_url) = nav_url.take() {
                        if !clean_title.is_empty() {
                            shelves.push(BrowseShelfLink {
                                title: clean_title,
                                url: shelf_url,
                                subtitle: if summary.is_empty() {
                                    None
                                } else {
                                    Some(summary.clone())
                                },
                            });
                        }
                    }
                }
                current_tag = None;
            }
            Ok(Event::Eof) => break,
            Err(e) => {
                return Err(OpenLeafError::Parse {
                    detail: format!("OPDS feed parse error: {e}"),
                })
            }
            _ => {}
        }
        buf.clear();
    }

    Ok(BrowseCatalogPage {
        source_title: source_name.to_string(),
        current_url: base_url.to_string(),
        next_page_url,
        shelves,
        books: entries,
    })
}

fn inspect_opds_link(
    e: &quick_xml::events::BytesStart<'_>,
    base_url: &str,
    cover_url: &mut Option<String>,
    epub_url: &mut Option<String>,
    cbz_url: &mut Option<String>,
    cbr_url: &mut Option<String>,
    cbt_url: &mut Option<String>,
    fb2_url: &mut Option<String>,
    pdf_url: &mut Option<String>,
    txt_url: &mut Option<String>,
    nav_url: &mut Option<String>,
) {
    let Some(raw_href) = attr_value(e, b"href") else {
        return;
    };
    if raw_href.starts_with("data:") {
        return;
    }
    let href = resolve_url(base_url, &raw_href);
    let rel = attr_value(e, b"rel").unwrap_or_default().to_ascii_lowercase();
    let media_type = attr_value(e, b"type").unwrap_or_default().to_ascii_lowercase();

    if rel.contains("image") || rel.contains("thumbnail") || media_type.starts_with("image/") {
        if cover_url.is_none() || rel.contains("image/thumbnail") {
            *cover_url = Some(href);
        }
        return;
    }

    let is_acq = rel.contains("acquisition")
        || rel == "enclosure"
        || rel == "related"
        || rel.is_empty();
    let lower_href = href.to_ascii_lowercase();
    if is_acq
        && (media_type.contains("comicbook+zip")
            || media_type.contains("x-cbz")
            || lower_href.ends_with(".cbz"))
    {
        if cbz_url.is_none() {
            *cbz_url = Some(href);
        }
    } else if is_acq
        && (media_type.contains("x-cbt") || media_type.contains("comicbook+tar") || lower_href.ends_with(".cbt"))
    {
        if cbt_url.is_none() {
            *cbt_url = Some(href);
        }
    } else if is_acq
        && (media_type.contains("x-cbr") || media_type.contains("comicbook-rar") || lower_href.ends_with(".cbr"))
    {
        if cbr_url.is_none() {
            *cbr_url = Some(href);
        }
    } else if is_acq
        && (media_type.contains("fictionbook")
            || lower_href.ends_with(".fb2")
            || lower_href.ends_with(".fb2.zip"))
    {
        if fb2_url.is_none() {
            *fb2_url = Some(href);
        }
    } else if is_acq && (media_type.contains("epub+zip") || lower_href.ends_with(".epub")) {
        if epub_url.is_none() || href.contains(".epub.images") || href.contains(".epub3.images") {
            *epub_url = Some(href);
        }
    } else if is_acq && (media_type.contains("pdf") || lower_href.ends_with(".pdf")) {
        if pdf_url.is_none() {
            *pdf_url = Some(href);
        }
    } else if is_acq && (media_type.starts_with("text/plain") || lower_href.ends_with(".txt")) {
        if txt_url.is_none() {
            *txt_url = Some(href);
        }
    } else if (media_type.contains("opds-catalog") || rel.contains("subsection") || rel == "alternate")
        && !rel.contains("acquisition")
        && nav_url.is_none()
    {
        *nav_url = Some(href);
    }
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

#[derive(Deserialize)]
struct OpenLibraryResponse {
    #[serde(default)]
    docs: Vec<OpenLibraryDoc>,
}

#[derive(Deserialize)]
struct OpenLibraryDoc {
    title: Option<String>,
    author_name: Option<Vec<String>>,
    cover_i: Option<u64>,
    ia: Option<Vec<String>>,
    ebook_access: Option<String>,
    language: Option<Vec<String>>,
    subject: Option<Vec<String>>,
}

#[derive(Deserialize)]
struct IaSearchResponse {
    response: IaSearchDocs,
}

#[derive(Deserialize)]
struct IaSearchDocs {
    #[serde(default)]
    docs: Vec<IaDoc>,
}

#[derive(Deserialize)]
struct IaDoc {
    identifier: String,
    title: Option<String>,
    creator: Option<StringOrVec>,
    description: Option<StringOrVec>,
    language: Option<StringOrVec>,
    subject: Option<StringOrVec>,
    downloads: Option<u64>,
    #[serde(default)]
    format: Option<StringOrVec>,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum StringOrVec {
    One(String),
    Many(Vec<String>),
}

impl StringOrVec {
    fn into_vec(self) -> Vec<String> {
        match self {
            StringOrVec::One(s) => vec![s],
            StringOrVec::Many(v) => v,
        }
    }
}

#[derive(Deserialize)]
struct IaFilesResponse {
    #[serde(default)]
    result: Vec<IaFileEntry>,
}

#[derive(Deserialize)]
struct IaFileEntry {
    name: String,
}

#[derive(Deserialize)]
struct OpenAlexResponse {
    #[serde(default)]
    results: Vec<OpenAlexWork>,
}

#[derive(Deserialize)]
struct OpenAlexWork {
    id: String,
    title: Option<String>,
    publication_year: Option<u32>,
    #[serde(default)]
    authorships: Vec<OpenAlexAuthorship>,
    best_oa_location: Option<OpenAlexLocation>,
    primary_location: Option<OpenAlexLocation>,
}

#[derive(Deserialize)]
struct OpenAlexAuthorship {
    author: Option<OpenAlexAuthor>,
}

#[derive(Deserialize)]
struct OpenAlexAuthor {
    display_name: Option<String>,
}

#[derive(Deserialize)]
struct OpenAlexLocation {
    pdf_url: Option<String>,
    source: Option<OpenAlexSource>,
}

#[derive(Deserialize)]
struct OpenAlexSource {
    display_name: Option<String>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_gutenberg_search_opds_and_arxiv_atom() {
        let gutenberg_xml = r#"<?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>https://www.gutenberg.org/ebooks/authors/search.opds/?query=pride</id>
            <title>Authors</title>
            <link rel="subsection" href="/ebooks/authors/search.opds/?query=pride"/>
          </entry>
          <entry>
            <id>https://www.gutenberg.org/ebooks/1342.opds</id>
            <title>Pride and Prejudice</title>
            <content type="text">Jane Austen</content>
            <link rel="subsection" href="/ebooks/1342.opds"/>
          </entry>
        </feed>"#;
        let g = parse_gutenberg_opds_feed(
            gutenberg_xml,
            "https://www.gutenberg.org/ebooks/search.opds/?query=pride",
        )
        .unwrap();
        assert_eq!(g.len(), 1);
        assert_eq!(g[0].id, "gutenberg:1342");
        assert_eq!(g[0].authors, vec!["Jane Austen"]);
        assert_eq!(
            g[0].download_url.as_deref(),
            Some("https://www.gutenberg.org/ebooks/1342.opds")
        );

        let arxiv_xml = r#"<?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>http://arxiv.org/abs/2602.07455v1</id>
            <title>RustCompCert</title>
            <author><name>Jinhua Wu</name></author>
            <link href="https://arxiv.org/pdf/2602.07455v1" rel="related" type="application/pdf" title="pdf"/>
          </entry>
        </feed>"#;
        let a = parse_opds_feed(
            arxiv_xml,
            CatalogSource::Arxiv,
            "arXiv Papers",
            "https://export.arxiv.org/api/query",
        )
        .unwrap();
        assert_eq!(a.len(), 1);
        assert_eq!(a[0].format, BookFormat::Pdf);
        assert_eq!(a[0].authors, vec!["Jinhua Wu"]);
    }

    #[test]
    fn parses_open_library_and_internet_archive() {
        let ol_json = r#"{
          "docs": [{
            "title": "Pride and Prejudice",
            "author_name": ["Jane Austen"],
            "cover_i": 1234,
            "ebook_access": "public",
            "ia": ["bwb_KS-179", "prideandprejudic42671gut"]
          }]
        }"#;
        let ol = parse_open_library_json(ol_json).unwrap();
        assert_eq!(ol.len(), 1);
        assert_eq!(ol[0].ia_candidates[0], "prideandprejudic42671gut");

        let ia_json = r#"{
          "response": {
            "docs": [{
              "identifier": "mobydick00melv",
              "title": "Moby Dick",
              "creator": "Herman Melville",
              "subject": ["Whaling", "Sea stories"],
              "downloads": 1234
            }]
          }
        }"#;
        let ia = parse_internet_archive_json(ia_json).unwrap();
        assert_eq!(ia.len(), 1);
        assert_eq!(ia[0].ia_candidates, vec!["mobydick00melv"]);
    }

    #[test]
    fn parses_openalex_books_and_fireside_shelves() {
        let oa_json = r#"{
          "results": [
            {
              "id": "https://openalex.org/W4213201061",
              "title": "Algorithmics",
              "publication_year": 1987,
              "authorships": [{"author": {"display_name": "David Harel"}}],
              "best_oa_location": {
                "pdf_url": "https://ir.cwi.nl/pub/13190/13190D.pdf",
                "source": {"display_name": "CWI Tracts"}
              }
            },
            {
              "id": "https://openalex.org/W2",
              "title": "No PDF Work",
              "best_oa_location": {"pdf_url": null}
            }
          ]
        }"#;
        let books = parse_openalex_json(oa_json).unwrap();
        assert_eq!(books.len(), 1);
        assert_eq!(books[0].title, "Algorithmics");
        assert_eq!(books[0].authors, vec!["David Harel"]);
        assert_eq!(books[0].format, BookFormat::Pdf);
        assert_eq!(books[0].download_url.as_deref(), Some("https://ir.cwi.nl/pub/13190/13190D.pdf"));
    }

    #[test]
    fn ranks_relevant_books_above_noise_and_dedupes() {
        let noisy = CatalogBook {
            id: "ia:spam".into(),
            source: CatalogSource::InternetArchive,
            source_name: "Internet Archive".into(),
            title: "Retro Game Strategy Guides".into(),
            authors: vec![],
            summary: None,
            cover_url: None,
            download_url: None,
            ia_candidates: vec!["spam".into()],
            format: BookFormat::Epub,
            language: Some("eng".into()),
            subjects: vec![],
            download_count: Some(99999),
            is_in_library: false,
        };
        let exact_ia = CatalogBook {
            id: "ia:pride".into(),
            source: CatalogSource::InternetArchive,
            source_name: "Internet Archive".into(),
            title: "Pride and Prejudice".into(),
            authors: vec!["Jane Austen".into()],
            summary: None,
            cover_url: None,
            download_url: None,
            ia_candidates: vec!["pride_ia".into()],
            format: BookFormat::Epub,
            language: Some("eng".into()),
            subjects: vec![],
            download_count: Some(100),
            is_in_library: false,
        };
        let exact_gut = CatalogBook {
            id: "gutenberg:1342".into(),
            source: CatalogSource::Gutenberg,
            source_name: "Project Gutenberg".into(),
            title: "Pride and Prejudice".into(),
            authors: vec!["Jane Austen".into()],
            summary: None,
            cover_url: None,
            download_url: Some("https://gutenberg.org/ebooks/1342.opds".into()),
            ia_candidates: vec![],
            format: BookFormat::Epub,
            language: Some("eng".into()),
            subjects: vec![],
            download_count: None,
            is_in_library: false,
        };

        let ranked = rank_and_dedupe_catalog("pride", vec![noisy, exact_ia, exact_gut]);
        assert_eq!(ranked.len(), 1);
        assert_eq!(ranked[0].id, "gutenberg:1342");
        assert_eq!(ranked[0].ia_candidates, vec!["pride_ia"]);
    }

    #[test]
    fn parses_cbz_opds_and_ia_comic_format() {
        let opds_xml = r#"<?xml version="1.0"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>comic-1</id>
            <title>Golden Age Issue #1</title>
            <link rel="http://opds-spec.org/acquisition" type="application/vnd.comicbook+zip" href="https://example.org/issue1.cbz"/>
          </entry>
        </feed>"#;
        let opds_books = parse_opds_feed(opds_xml, CatalogSource::Extension, "Comics", "https://example.org/").unwrap();
        assert_eq!(opds_books.len(), 1);
        assert_eq!(opds_books[0].format, BookFormat::Cbz);

        let ia_json = r#"{
          "response": {
            "docs": [{
              "identifier": "pepper_carrot_01",
              "title": "Pepper & Carrot Vol 1",
              "format": ["Comic Book ZIP", "DjVu"],
              "downloads": 500
            }]
          }
        }"#;
        let ia_books = parse_internet_archive_json(ia_json).unwrap();
        assert_eq!(ia_books.len(), 1);
        assert_eq!(ia_books[0].format, BookFormat::Cbz);
    }
}
