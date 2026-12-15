use crate::catalog::{build_agent, fetch_text_with_auth, parse_opds_browse_page, parse_opds_feed, resolve_url};
use crate::models::{
    BookFormat, BrowseCatalogPage, CatalogBook, CatalogSource, ExtensionKind, LibraryExtension,
    OpenLeafError, WebSite,
};
use quick_xml::events::Event;
use quick_xml::Reader;
use scraper::{ElementRef, Html, Selector};
use serde_json::Value;
use std::collections::HashSet;
use url::Url;

/// Built-in open-access websites pre-seeded in the in-app Web Browser tab.
pub fn default_web_sites() -> Vec<WebSite> {
    vec![
        WebSite {
            id: "site_standard_ebooks".to_string(),
            name: "Standard Ebooks".to_string(),
            url: "https://standardebooks.org/ebooks".to_string(),
            description: "Free, carefully formatted public-domain EPUBs.".to_string(),
            added_at_epoch_sec: 1,
        },
        WebSite {
            id: "site_gutenberg".to_string(),
            name: "Project Gutenberg".to_string(),
            url: "https://www.gutenberg.org".to_string(),
            description: "70,000+ free public-domain eBooks (EPUB & TXT).".to_string(),
            added_at_epoch_sec: 2,
        },
        WebSite {
            id: "site_open_library".to_string(),
            name: "Open Library".to_string(),
            url: "https://openlibrary.org".to_string(),
            description: "Browse open-access classic and public-domain books.".to_string(),
            added_at_epoch_sec: 3,
        },
        WebSite {
            id: "site_internet_archive".to_string(),
            name: "Internet Archive Texts".to_string(),
            url: "https://archive.org/details/texts".to_string(),
            description: "Universal digital library of open EPUBs & PDFs.".to_string(),
            added_at_epoch_sec: 4,
        },
        WebSite {
            id: "site_doab".to_string(),
            name: "DOAB Open Books".to_string(),
            url: "https://www.doabooks.org".to_string(),
            description: "Directory of peer-reviewed open-access academic books.".to_string(),
            added_at_epoch_sec: 5,
        },
        WebSite {
            id: "site_arxiv".to_string(),
            name: "arXiv".to_string(),
            url: "https://arxiv.org".to_string(),
            description: "Open-access scientific preprints & PDF papers.".to_string(),
            added_at_epoch_sec: 6,
        },
        WebSite {
            id: "site_openstax".to_string(),
            name: "OpenStax Textbooks".to_string(),
            url: "https://openstax.org/subjects".to_string(),
            description: "Free peer-reviewed college & STEM textbooks (PDF).".to_string(),
            added_at_epoch_sec: 7,
        },
        WebSite {
            id: "site_global_grey".to_string(),
            name: "Global Grey Ebooks".to_string(),
            url: "https://www.globalgreyebooks.com".to_string(),
            description: "Philosophy, history, religion & classic books in EPUB/PDF.".to_string(),
            added_at_epoch_sec: 8,
        },
        WebSite {
            id: "site_oapen".to_string(),
            name: "OAPEN Library".to_string(),
            url: "https://library.oapen.org".to_string(),
            description: "Open-access peer-reviewed non-fiction & academic PDFs.".to_string(),
            added_at_epoch_sec: 9,
        },
        WebSite {
            id: "site_digital_comic_museum".to_string(),
            name: "Digital Comic Museum".to_string(),
            url: "https://digitalcomicmuseum.com".to_string(),
            description: "Thousands of public-domain Golden Age comics (CBZ & PDF).".to_string(),
            added_at_epoch_sec: 10,
        },
        WebSite {
            id: "site_comic_book_plus".to_string(),
            name: "Comic Book Plus".to_string(),
            url: "https://comicbookplus.com".to_string(),
            description: "Free public-domain comic books, manga strips & pulp magazines.".to_string(),
            added_at_epoch_sec: 11,
        },
        WebSite {
            id: "site_ia_comics".to_string(),
            name: "Internet Archive Comics".to_string(),
            url: "https://archive.org/details/comics".to_string(),
            description: "Open comic book & manga archives in CBZ, EPUB & PDF.".to_string(),
            added_at_epoch_sec: 12,
        },
    ]
}

/// Validates a user-saved website bookmark URL and name.
pub fn validate_web_site(site: &WebSite) -> Result<(), OpenLeafError> {
    if site.name.trim().is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "Website name cannot be empty".to_string(),
        });
    }
    let lower = site.url.trim().to_ascii_lowercase();
    if !(lower.starts_with("http://") || lower.starts_with("https://")) {
        return Err(OpenLeafError::InvalidInput {
            detail: "Website URL must start with http:// or https://".to_string(),
        });
    }
    Ok(())
}

/// Built-in starter extensions so users have working examples they can toggle, export, or clone.
pub fn default_extensions() -> Vec<LibraryExtension> {
    vec![
        LibraryExtension {
            id: "ext_fireside_folio".to_string(),
            name: "Fireside Folio".to_string(),
            description: "Standard Ebooks, Gutenberg, Wikisource, open textbooks & classic magazines OPDS.".to_string(),
            kind: ExtensionKind::Opds,
            enabled: true,
            search_url_template: "https://firesidefolio.com/opds/catalog/xteink/list?q={searchTerms}".to_string(),
            browse_url: Some("https://firesidefolio.com/opds/catalog/xteink".to_string()),
            results_path: None,
            title_field: None,
            author_field: None,
            summary_field: None,
            cover_url_field: None,
            download_url_field: None,
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: Some("https://firesidefolio.com".to_string()),
        },
        LibraryExtension {
            id: "ext_standard_ebooks_new".to_string(),
            name: "Standard Ebooks (New Releases)".to_string(),
            description: "High-typography public domain EPUBs from Standard Ebooks' public Atom feed.".to_string(),
            kind: ExtensionKind::Opds,
            enabled: true,
            search_url_template: "https://standardebooks.org/feeds/atom/new-releases".to_string(),
            browse_url: Some("https://standardebooks.org/feeds/atom/new-releases".to_string()),
            results_path: None,
            title_field: None,
            author_field: None,
            summary_field: None,
            cover_url_field: None,
            download_url_field: None,
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: Some("https://standardebooks.org".to_string()),
        },
        LibraryExtension {
            id: "ext_gutendex_json".to_string(),
            name: "Gutendex JSON Mirror".to_string(),
            description: "Optional JSON API mirror for Project Gutenberg (enable if direct OPDS is blocked).".to_string(),
            kind: ExtensionKind::JsonApi,
            enabled: false,
            search_url_template: "https://gutendex.com/books?search={query}".to_string(),
            browse_url: Some("https://gutendex.com/books?sort=popular".to_string()),
            results_path: Some("results".to_string()),
            title_field: Some("title".to_string()),
            author_field: Some("authors.0.name".to_string()),
            summary_field: Some("summaries.0".to_string()),
            cover_url_field: Some("formats.image/jpeg".to_string()),
            download_url_field: Some("formats.application/epub+zip".to_string()),
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: Some("https://gutendex.com".to_string()),
        },
    ]
}

/// Validates and normalizes a user-created or imported extension.
pub fn validate_extension(ext: &LibraryExtension) -> Result<(), OpenLeafError> {
    if ext.name.trim().is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "Extension name cannot be empty".to_string(),
        });
    }
    let url = ext.search_url_template.trim().to_ascii_lowercase();
    if !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err(OpenLeafError::InvalidInput {
            detail: "Extension URL must start with http:// or https://".to_string(),
        });
    }
    if ext.kind == ExtensionKind::JsonApi
        && ext.download_url_field.as_deref().unwrap_or("").trim().is_empty()
    {
        return Err(OpenLeafError::InvalidInput {
            detail: "JSON API extensions require a download_url_field path".to_string(),
        });
    }
    Ok(())
}

/// Queries a single extension for `query` using its declared protocol (`Opds`, `JsonApi`, `HtmlLinks`, or `SmartWeb`).
pub fn query_extension(
    ext: &LibraryExtension,
    query: &str,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let agent = build_agent();
    let encoded = urlencoding::encode(query);
    let url = expand_search_template(&ext.search_url_template, &encoded);

    let is_unparameterized = !ext.search_url_template.contains("{query}")
        && !ext.search_url_template.contains("{searchTerms}");

    let body = match fetch_text_with_auth(&agent, &url, ext.auth_header.as_deref()) {
        Ok(b) => b,
        Err(e) => {
            if ext.use_webview_js && matches!(ext.kind, ExtensionKind::SmartWeb | ExtensionKind::HtmlLinks) {
                return Ok(Vec::new());
            }
            return Err(e);
        }
    };

    let mut books = match ext.kind {
        ExtensionKind::Opds => parse_opds_feed(&body, CatalogSource::Extension, &ext.name, &url)?,
        ExtensionKind::JsonApi => parse_json_api_books(ext, &body, &url)?,
        ExtensionKind::HtmlLinks | ExtensionKind::SmartWeb => {
            let trimmed_q = query.trim();
            let opt_q = if trimmed_q.is_empty() { None } else { Some(trimmed_q) };
            parse_smart_web_page(ext, &body, &url, opt_q, &agent, true)?
        }
    };

    if is_unparameterized && !query.trim().is_empty() {
        let tokens: Vec<String> = query
            .split_whitespace()
            .map(|w| w.to_ascii_lowercase())
            .filter(|w| !w.is_empty())
            .collect();
        if !tokens.is_empty() {
            books.retain(|b| {
                let hay = format!(
                    "{} {}",
                    b.title.to_ascii_lowercase(),
                    b.authors.join(" ").to_ascii_lowercase()
                );
                tokens.iter().any(|t| hay.contains(t.as_str()))
            });
        }
    }

    Ok(books)
}

/// Inspects any pasted URL (website homepage, search page, OPDS feed, or JSON manifest) and creates extension(s).
pub fn auto_create_extension_from_url(
    url_input: &str,
    name_hint: Option<&str>,
) -> Result<Vec<LibraryExtension>, OpenLeafError> {
    let norm_url = normalize_user_url(url_input)?;
    let agent = build_agent();
    let body = match fetch_text_with_auth(&agent, &norm_url, None) {
        Ok(b) => b,
        Err(_) => {
            // Sites that reject plain HTTP (403/JS-challenge) still work cleanly via in-app WebView JS search.
            let host = Url::parse(&norm_url)
                .ok()
                .and_then(|u| u.host_str().map(str::to_string))
                .unwrap_or_else(|| "Custom Website".to_string());
            let clean_name = name_hint
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string)
                .unwrap_or(host);
            return Ok(vec![LibraryExtension {
                id: String::new(),
                name: clean_name,
                description: "WebView JS-enabled website source".to_string(),
                kind: ExtensionKind::SmartWeb,
                enabled: true,
                search_url_template: norm_url.clone(),
                browse_url: Some(norm_url.clone()),
                results_path: None,
                title_field: None,
                author_field: None,
                summary_field: None,
                cover_url_field: None,
                download_url_field: None,
                download_url_prefix: None,
                cover_url_prefix: None,
                default_format: BookFormat::Epub,
                auth_header: None,
                result_selector: None,
                download_selector: None,
                use_webview_js: true,
                site_url: Some(norm_url),
            }]);
        }
    };

    let opensearch_xml = extract_opensearch_href(&body, &norm_url)
        .and_then(|os_url| fetch_text_with_auth(&agent, &os_url, None).ok());
    let opds_candidate = {
        let doc = Html::parse_document(&body);
        extract_opds_link_from_html(&doc, &norm_url)
    };
    let verified_opds = opds_candidate.filter(|opds_url| {
        fetch_text_with_auth(&agent, opds_url, None)
            .map(|xml| xml.contains("<feed") || xml.contains("<entry"))
            .unwrap_or(false)
    });

    inspect_payload_to_extensions(
        &norm_url,
        name_hint,
        &body,
        opensearch_xml.as_deref(),
        verified_opds.as_deref(),
    )
}

/// Pure inspector converting a fetched URL payload (manifest JSON, OPDS XML, or HTML/SPA) into `LibraryExtension`(s).
pub fn inspect_payload_to_extensions(
    norm_url: &str,
    name_hint: Option<&str>,
    body: &str,
    opensearch_xml: Option<&str>,
    verified_opds_url: Option<&str>,
) -> Result<Vec<LibraryExtension>, OpenLeafError> {
    let trimmed = body.trim_start();

    if trimmed.starts_with('[') || trimmed.starts_with('{') {
        if let Ok(mut list) = serde_json::from_str::<Vec<LibraryExtension>>(trimmed) {
            for ext in &mut list {
                validate_extension(ext)?;
            }
            return Ok(list);
        }
        if let Ok(ext) = serde_json::from_str::<LibraryExtension>(trimmed) {
            validate_extension(&ext)?;
            return Ok(vec![ext]);
        }
    }

    let host_label = Url::parse(norm_url)
        .ok()
        .and_then(|u| u.host_str().map(str::to_string))
        .unwrap_or_else(|| "Custom Library".to_string());
    let hint = name_hint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    if (trimmed.starts_with("<?xml") || trimmed.starts_with("<feed"))
        && (trimmed.contains("<entry") || trimmed.contains("opds-spec.org") || trimmed.contains("Atom"))
    {
        let feed_title = extract_xml_feed_title(trimmed).unwrap_or_else(|| host_label.clone());
        let search_tmpl = extract_atom_search_template(trimmed, norm_url)
            .unwrap_or_else(|| norm_url.to_string());
        return Ok(vec![LibraryExtension {
            id: String::new(),
            name: hint.unwrap_or(feed_title),
            description: "Auto-detected OPDS / Atom catalog".to_string(),
            kind: ExtensionKind::Opds,
            enabled: true,
            search_url_template: search_tmpl,
            browse_url: Some(norm_url.to_string()),
            results_path: None,
            title_field: None,
            author_field: None,
            summary_field: None,
            cover_url_field: None,
            download_url_field: None,
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: Some(norm_url.to_string()),
        }]);
    }

    let doc = Html::parse_document(body);
    let page_title = extract_clean_html_title(&doc).unwrap_or(host_label);
    let final_name = hint.unwrap_or(page_title);

    if let Some(opds_url) = verified_opds_url {
        let resolved = opds_url.to_string();
        return Ok(vec![LibraryExtension {
            id: String::new(),
            name: final_name,
            description: "OPDS catalog discovered automatically from website".to_string(),
            kind: ExtensionKind::Opds,
            enabled: true,
            search_url_template: resolved.clone(),
            browse_url: Some(resolved),
            results_path: None,
            title_field: None,
            author_field: None,
            summary_field: None,
            cover_url_field: None,
            download_url_field: None,
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: Some(norm_url.to_string()),
        }]);
    }

    let os_template = opensearch_xml.and_then(|xml| parse_opensearch_template(xml, norm_url));
    let form_template = detect_search_form_url(&doc, norm_url);
    let search_url = os_template
        .or(form_template)
        .unwrap_or_else(|| norm_url.to_string());
    let requires_js = detect_requires_js(&doc, body);

    let desc = if requires_js {
        "Smart Web source (JavaScript DOM + crawler enabled)"
    } else if search_url.contains("{query}") {
        "Smart Web source (auto-detected search form + 2-hop crawler)"
    } else {
        "Smart Web source (2-hop HTML & JS book crawler)"
    };

    Ok(vec![LibraryExtension {
        id: String::new(),
        name: final_name,
        description: desc.to_string(),
        kind: ExtensionKind::SmartWeb,
        enabled: true,
        search_url_template: search_url,
        browse_url: Some(norm_url.to_string()),
        results_path: None,
        title_field: None,
        author_field: None,
        summary_field: None,
        cover_url_field: None,
        download_url_field: None,
        download_url_prefix: None,
        cover_url_prefix: None,
        default_format: BookFormat::Epub,
        auth_header: None,
        result_selector: None,
        download_selector: None,
        use_webview_js: requires_js,
        site_url: Some(norm_url.to_string()),
    }])
}

/// Browses an extension's catalog directly (using `page_url`, `browse_url`, or search template fallback).
pub fn browse_extension_catalog(
    ext: &LibraryExtension,
    page_url: Option<&str>,
) -> Result<BrowseCatalogPage, OpenLeafError> {
    let agent = build_agent();
    let explicit = page_url
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| ext.browse_url.as_deref().map(str::trim).filter(|s| !s.is_empty()));

    if let Some(target_url) = explicit {
        return fetch_browse_page_at(&agent, ext, target_url);
    }

    let stripped = ext
        .search_url_template
        .replace("{query}", "")
        .replace("{searchTerms}", "");
    if let Ok(page) = fetch_browse_page_at(&agent, ext, &stripped) {
        if !page.books.is_empty() || !page.shelves.is_empty() {
            return Ok(page);
        }
    }

    if ext.search_url_template.contains("{query}")
        || ext.search_url_template.contains("{searchTerms}")
    {
        for fallback_q in ["book", "the"] {
            let url = ext
                .search_url_template
                .replace("{query}", fallback_q)
                .replace("{searchTerms}", fallback_q);
            if let Ok(page) = fetch_browse_page_at(&agent, ext, &url) {
                if !page.books.is_empty() || !page.shelves.is_empty() {
                    return Ok(page);
                }
            }
        }
    }

    fetch_browse_page_at(&agent, ext, &stripped)
}

fn fetch_browse_page_at(
    agent: &ureq::Agent,
    ext: &LibraryExtension,
    url: &str,
) -> Result<BrowseCatalogPage, OpenLeafError> {
    let body = fetch_text_with_auth(agent, url, ext.auth_header.as_deref())?;
    match ext.kind {
        ExtensionKind::Opds => {
            parse_opds_browse_page(&body, CatalogSource::Extension, &ext.name, url)
        }
        ExtensionKind::JsonApi => parse_json_api_browse_page(ext, &body, url),
        ExtensionKind::HtmlLinks | ExtensionKind::SmartWeb => Ok(BrowseCatalogPage {
            source_title: ext.name.clone(),
            current_url: url.to_string(),
            next_page_url: None,
            shelves: Vec::new(),
            books: parse_smart_web_page(ext, &body, url, None, agent, true)?,
        }),
    }
}

/// Evaluates a declarative JSON API payload using dot-separated paths (e.g., `response.docs` / `authors.0.name`).
pub fn parse_json_api_books(
    ext: &LibraryExtension,
    json_text: &str,
    base_url: &str,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    Ok(parse_json_api_browse_page(ext, json_text, base_url)?.books)
}

/// Parses a JSON API payload along with common pagination URL fields (`next`, `next_page`, `links.next`).
pub fn parse_json_api_browse_page(
    ext: &LibraryExtension,
    json_text: &str,
    base_url: &str,
) -> Result<BrowseCatalogPage, OpenLeafError> {
    let root: Value = serde_json::from_str(json_text)?;
    let list_val = match ext.results_path.as_deref().map(str::trim) {
        Some(path) if !path.is_empty() => lookup_path(&root, path).unwrap_or(&Value::Null),
        _ => &root,
    };

    let items = list_val.as_array().ok_or_else(|| OpenLeafError::Parse {
        detail: format!(
            "Extension '{}' JSON results_path did not resolve to an array",
            ext.name
        ),
    })?;

    let title_path = ext.title_field.as_deref().unwrap_or("title");
    let author_path = ext.author_field.as_deref().unwrap_or("author");
    let download_path = ext.download_url_field.as_deref().unwrap_or("download_url");

    let mut out = Vec::new();
    for (idx, item) in items.iter().take(40).enumerate() {
        let Some(title) = extract_string(item, title_path) else {
            continue;
        };
        let Some(raw_dl) = extract_string(item, download_path) else {
            continue;
        };
        let download_url = apply_prefix_and_resolve(
            ext.download_url_prefix.as_deref(),
            &raw_dl,
            base_url,
        );
        let cover_url = ext
            .cover_url_field
            .as_deref()
            .and_then(|p| extract_string(item, p))
            .map(|c| apply_prefix_and_resolve(ext.cover_url_prefix.as_deref(), &c, base_url));
        let summary = ext
            .summary_field
            .as_deref()
            .and_then(|p| extract_string(item, p));
        let authors = extract_string_list(item, author_path);
        let format = BookFormat::from_path(&download_url).unwrap_or(ext.default_format);

        out.push(CatalogBook {
            id: format!("ext:{}:{idx}:{title}", ext.id),
            source: CatalogSource::Extension,
            source_name: ext.name.clone(),
            title,
            authors,
            summary,
            cover_url,
            download_url: Some(download_url),
            ia_candidates: Vec::new(),
            format,
            language: None,
            subjects: Vec::new(),
            download_count: None,
            is_in_library: false,
        });
    }

    let next_page_url = ["next", "next_page", "links.next"]
        .iter()
        .find_map(|path| extract_string(&root, path))
        .filter(|u| !u.is_empty())
        .map(|u| resolve_url(base_url, &u));

    Ok(BrowseCatalogPage {
        source_title: ext.name.clone(),
        current_url: base_url.to_string(),
        next_page_url,
        shelves: Vec::new(),
        books: out,
    })
}

/// Scans an HTML directory listing or catalog page for `.epub`, `.pdf`, and `.txt` links.
pub fn parse_html_book_links(
    ext: &LibraryExtension,
    html: &str,
    base_url: &str,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let agent = build_agent();
    parse_smart_web_page(ext, html, base_url, None, &agent, false)
}

/// Evaluates custom CSS selectors or auto-detects direct book downloads and 2-hop detail pages.
pub fn parse_smart_web_page(
    ext: &LibraryExtension,
    html: &str,
    base_url: &str,
    query: Option<&str>,
    agent: &ureq::Agent,
    allow_hop2: bool,
) -> Result<Vec<CatalogBook>, OpenLeafError> {
    let doc = Html::parse_document(html);
    let mut out = extract_direct_links_from_doc(ext, &doc, base_url);
    if !allow_hop2 || out.len() >= 10 {
        return Ok(out);
    }

    let detail_candidates = collect_detail_page_candidates(ext, &doc, base_url, query);
    if detail_candidates.is_empty() {
        return Ok(out);
    }

    let seen_urls: HashSet<String> = out
        .iter()
        .filter_map(|b| b.download_url.clone())
        .collect();
    let hop2_books: Vec<CatalogBook> = std::thread::scope(|scope| {
        let mut handles = Vec::new();
        for (_score, detail_url, title, cover) in detail_candidates.into_iter().take(4) {
            handles.push(scope.spawn(move || {
                let page_html = fetch_text_with_auth(agent, &detail_url, ext.auth_header.as_deref()).ok()?;
                extract_book_from_detail_html(ext, &page_html, &detail_url, &title, cover)
            }));
        }
        let mut found = Vec::new();
        for h in handles {
            if let Ok(Some(book)) = h.join() {
                if let Some(ref u) = book.download_url {
                    if !seen_urls.contains(u) {
                        found.push(book);
                    }
                }
            }
        }
        found
    });

    out.extend(hop2_books);
    Ok(out)
}

fn extract_direct_links_from_doc(
    ext: &LibraryExtension,
    doc: &Html,
    base_url: &str,
) -> Vec<CatalogBook> {
    let custom_sel = ext
        .download_selector
        .as_deref()
        .and_then(|s| Selector::parse(s.trim()).ok());
    let default_sel = Selector::parse("a[href]").expect("valid selector");
    let selector = custom_sel.as_ref().unwrap_or(&default_sel);

    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for el in doc.select(selector) {
        let Some(href) = el.value().attr("href") else {
            continue;
        };
        let clean_href = href.split('#').next().unwrap_or("").trim();
        let path_part = clean_href.split('?').next().unwrap_or(clean_href);
        let fmt_opt = BookFormat::from_path(path_part)
            .or_else(|| infer_format_from_element(&el, path_part));
        let Some(format) = fmt_opt else {
            continue;
        };
        let resolved = resolve_url(base_url, clean_href);
        if !(resolved.starts_with("http://") || resolved.starts_with("https://")) || !seen.insert(resolved.clone()) {
            continue;
        }
        let raw_title = clean_ws(&el.text().collect::<Vec<_>>().join(" "));
        let title = if raw_title.is_empty()
            || matches!(
                raw_title.to_ascii_lowercase().as_str(),
                "epub" | "pdf" | "txt" | "cbz" | "fb2" | "cbr" | "cbt" | "download"
            )
        {
            extract_clean_html_title(doc).unwrap_or_else(|| {
                path_part
                    .rsplit('/')
                    .next()
                    .unwrap_or("Book")
                    .to_string()
            })
        } else {
            raw_title
        };
        out.push(CatalogBook {
            id: format!("ext:{}:{}", ext.id, resolved),
            source: CatalogSource::Extension,
            source_name: ext.name.clone(),
            title,
            authors: vec![ext.name.clone()],
            summary: None,
            cover_url: extract_nearby_cover(&el, base_url),
            download_url: Some(resolved),
            ia_candidates: Vec::new(),
            format,
            language: None,
            subjects: Vec::new(),
            download_count: None,
            is_in_library: false,
        });
    }
    out
}

fn collect_detail_page_candidates(
    ext: &LibraryExtension,
    doc: &Html,
    base_url: &str,
    query: Option<&str>,
) -> Vec<(i32, String, String, Option<String>)> {
    let base_host = Url::parse(base_url)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()));
    let tokens: Vec<String> = query
        .unwrap_or("")
        .split_whitespace()
        .map(|w| w.trim_matches(|c: char| !c.is_alphanumeric()).to_ascii_lowercase())
        .filter(|w| w.len() >= 2)
        .collect();

    let custom_sel = ext
        .result_selector
        .as_deref()
        .and_then(|s| Selector::parse(s.trim()).ok());
    let scope_sel = Selector::parse("main a[href], article a[href], #content a[href], .content a[href]")
        .expect("valid selector");
    let all_sel = Selector::parse("a[href]").expect("valid selector");

    let elements: Vec<ElementRef<'_>> = if let Some(ref sel) = custom_sel {
        doc.select(sel).collect()
    } else {
        let scoped: Vec<ElementRef<'_>> = doc.select(&scope_sel).collect();
        if scoped.len() >= 3 {
            scoped
        } else {
            doc.select(&all_sel).collect()
        }
    };

    let inner_a_sel = Selector::parse("a[href]").expect("valid selector");
    let mut candidates = Vec::new();
    let mut seen_urls = HashSet::new();

    for el in elements {
        let link_el = if el.value().attr("href").is_some() {
            el
        } else if let Some(child_a) = el.select(&inner_a_sel).next() {
            child_a
        } else {
            continue;
        };
        let Some(raw_href) = link_el.value().attr("href") else {
            continue;
        };
        let clean_href = raw_href.split('#').next().unwrap_or("").trim();
        if clean_href.is_empty()
            || clean_href.starts_with("javascript:")
            || clean_href.starts_with("mailto:")
        {
            continue;
        }
        let resolved = resolve_url(base_url, clean_href);
        if resolved == base_url || seen_urls.contains(&resolved) {
            continue;
        }
        let Ok(parsed) = Url::parse(&resolved) else {
            continue;
        };
        if let Some(ref bh) = base_host {
            if parsed.host_str().map(|h| h.to_ascii_lowercase()).as_ref() != Some(bh) {
                continue;
            }
        }
        let lower_url = resolved.to_ascii_lowercase();
        if ["/login", "/signup", "/register", "/privacy", "/terms", "/cart", "/donate", "/about", "/contact"]
            .iter()
            .any(|bad| lower_url.contains(bad))
        {
            continue;
        }
        if BookFormat::from_path(lower_url.split('?').next().unwrap_or(&lower_url)).is_some() {
            continue;
        }

        let title = clean_ws(&link_el.text().collect::<Vec<_>>().join(" "));
        if title.len() < 3 && custom_sel.is_none() {
            continue;
        }

        let mut score = 0i32;
        if custom_sel.is_some() {
            score += 40;
        }
        let lower_hay = format!("{} {}", title.to_ascii_lowercase(), lower_url);
        if !tokens.is_empty() {
            let hits = tokens.iter().filter(|t| lower_hay.contains(t.as_str())).count();
            if hits == 0 && custom_sel.is_none() {
                continue;
            }
            score += (hits as i32) * 30;
        }
        if ["/book", "/ebook", "/ebooks", "/title", "/work", "/item", "/text", "/download"]
            .iter()
            .any(|p| lower_url.contains(p))
        {
            score += 20;
        }
        if score <= 0 && !tokens.is_empty() {
            continue;
        }

        let cover = extract_nearby_cover(&link_el, base_url);
        let final_title = if title.is_empty() {
            parsed
                .path_segments()
                .and_then(|mut s| s.rfind(|seg| !seg.is_empty()))
                .unwrap_or("Book")
                .replace('-', " ")
        } else {
            title
        };
        seen_urls.insert(resolved.clone());
        candidates.push((score, resolved, final_title, cover));
    }

    candidates.sort_by(|a, b| b.0.cmp(&a.0));
    candidates
}

fn extract_book_from_detail_html(
    ext: &LibraryExtension,
    html: &str,
    detail_url: &str,
    fallback_title: &str,
    fallback_cover: Option<String>,
) -> Option<CatalogBook> {
    let doc = Html::parse_document(html);
    let mut direct = extract_direct_links_from_doc(ext, &doc, detail_url);
    if direct.is_empty() {
        return None;
    }
    direct.sort_by_key(|b| match b.format {
        BookFormat::Epub => 0,
        BookFormat::Fb2 => 1,
        BookFormat::Cbz => 2,
        BookFormat::Cbt => 3,
        BookFormat::Cbr => 4,
        BookFormat::Pdf => 5,
        BookFormat::Txt => 6,
    });
    let mut chosen = direct.remove(0);
    if let Some(h1_title) = extract_detail_page_title(&doc) {
        chosen.title = h1_title;
    } else if !fallback_title.is_empty() {
        chosen.title = fallback_title.to_string();
    }
    if chosen.cover_url.is_none() {
        chosen.cover_url = extract_og_image(&doc, detail_url).or(fallback_cover);
    }
    Some(chosen)
}

fn infer_format_from_element(el: &ElementRef<'_>, path_part: &str) -> Option<BookFormat> {
    let attrs_type = el.value().attr("type").unwrap_or("").to_ascii_lowercase();
    let has_download = el.value().attr("download").is_some();
    let text = el.text().collect::<Vec<_>>().join(" ").to_ascii_lowercase();
    let lower_path = path_part.to_ascii_lowercase();

    if attrs_type.contains("x-cbr")
        || attrs_type.contains("comicbook-rar")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("cbr") || lower_path.ends_with("/cbr")))
    {
        return Some(BookFormat::Cbr);
    }
    if attrs_type.contains("x-cbt")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("cbt") || lower_path.ends_with("/cbt")))
    {
        return Some(BookFormat::Cbt);
    }
    if attrs_type.contains("fictionbook")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("fb2") || lower_path.ends_with("/fb2")))
    {
        return Some(BookFormat::Fb2);
    }
    if attrs_type.contains("comicbook")
        || attrs_type.contains("x-cbz")
        || attrs_type.contains("application/vnd.comicbook+zip")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("cbz") || lower_path.ends_with("/cbz")))
    {
        return Some(BookFormat::Cbz);
    }
    if attrs_type.contains("epub+zip")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("epub") || lower_path.ends_with("/epub")))
    {
        return Some(BookFormat::Epub);
    }
    if attrs_type.contains("application/pdf")
        || ((has_download || lower_path.contains("/download") || lower_path.contains("/get/"))
            && (text.contains("pdf") || lower_path.ends_with("/pdf")))
    {
        return Some(BookFormat::Pdf);
    }
    None
}

fn extract_nearby_cover(el: &ElementRef<'_>, base_url: &str) -> Option<String> {
    let img_sel = Selector::parse("img[src]").ok()?;
    if let Some(img) = el.select(&img_sel).next() {
        if let Some(src) = img.value().attr("src") {
            return Some(resolve_url(base_url, src));
        }
    }
    if let Some(parent) = el.parent().and_then(ElementRef::wrap) {
        if let Some(img) = parent.select(&img_sel).next() {
            if let Some(src) = img.value().attr("src") {
                return Some(resolve_url(base_url, src));
            }
        }
    }
    None
}

fn extract_detail_page_title(doc: &Html) -> Option<String> {
    let h1_sel = Selector::parse("main h1, article h1, h1").ok()?;
    doc.select(&h1_sel)
        .filter_map(|el| {
            let t = clean_ws(&el.text().collect::<Vec<_>>().join(" "));
            if t.len() >= 2 { Some(t) } else { None }
        })
        .next()
}

fn extract_og_image(doc: &Html, base_url: &str) -> Option<String> {
    let sel = Selector::parse(r#"meta[property="og:image"], meta[name="twitter:image"]"#).ok()?;
    doc.select(&sel)
        .find_map(|el| el.value().attr("content"))
        .map(|s| resolve_url(base_url, s))
}

fn extract_clean_html_title(doc: &Html) -> Option<String> {
    let sel = Selector::parse("title").ok()?;
    let raw = doc.select(&sel).next()?.text().collect::<Vec<_>>().join(" ");
    let clean = clean_ws(&raw);
    if clean.is_empty() {
        return None;
    }
    let short = clean
        .split(['|', '—', ':'])
        .next()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&clean);
    Some(short.to_string())
}

fn normalize_user_url(raw: &str) -> Result<String, OpenLeafError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(OpenLeafError::InvalidInput {
            detail: "Please paste a website or feed URL".to_string(),
        });
    }
    let lower = trimmed.to_ascii_lowercase();
    let with_scheme = if lower.starts_with("http://") || lower.starts_with("https://") {
        trimmed.to_string()
    } else if trimmed.contains(':') && !trimmed.starts_with("www.") {
        format!("http://{trimmed}")
    } else {
        format!("https://{trimmed}")
    };
    Url::parse(&with_scheme).map_err(|_| OpenLeafError::InvalidInput {
        detail: "Invalid URL format".to_string(),
    })?;
    Ok(with_scheme)
}

fn extract_xml_feed_title(xml: &str) -> Option<String> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut in_title = false;
    while let Ok(ev) = reader.read_event_into(&mut buf) {
        match ev {
            Event::Start(e) if e.name().as_ref().ends_with(b"title") => in_title = true,
            Event::Start(e) if e.name().as_ref().ends_with(b"entry") => break,
            Event::Text(t) if in_title => {
                let s = t.unescape().unwrap_or_default().trim().to_string();
                if !s.is_empty() {
                    return Some(s);
                }
            }
            Event::End(e) if e.name().as_ref().ends_with(b"title") => in_title = false,
            Event::Eof => break,
            _ => {}
        }
        buf.clear();
    }
    None
}

fn extract_atom_search_template(xml: &str, base_url: &str) -> Option<String> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    while let Ok(ev) = reader.read_event_into(&mut buf) {
        match ev {
            Event::Start(e) | Event::Empty(e) if e.name().as_ref().ends_with(b"link") => {
                let rel = e
                    .attributes()
                    .flatten()
                    .find(|a| a.key.as_ref().ends_with(b"rel"))
                    .and_then(|a| a.unescape_value().ok())
                    .unwrap_or_default();
                let href = e
                    .attributes()
                    .flatten()
                    .find(|a| a.key.as_ref().ends_with(b"href"))
                    .and_then(|a| a.unescape_value().ok())
                    .unwrap_or_default();
                if rel.eq_ignore_ascii_case("search")
                    && (href.contains("{searchTerms}") || href.contains("{query}"))
                {
                    return Some(resolve_url(base_url, &href));
                }
            }
            Event::Eof => break,
            _ => {}
        }
        buf.clear();
    }
    None
}

fn extract_opds_link_from_html(doc: &Html, base_url: &str) -> Option<String> {
    let sel = Selector::parse("link[href]").ok()?;
    for el in doc.select(&sel) {
        let typ = el.value().attr("type").unwrap_or("").to_ascii_lowercase();
        let rel = el.value().attr("rel").unwrap_or("").to_ascii_lowercase();
        if typ.contains("opds-catalog") || (rel.contains("alternate") && typ.contains("atom+xml") && el.value().attr("href").unwrap_or("").contains("opds")) {
            if let Some(href) = el.value().attr("href") {
                return Some(resolve_url(base_url, href));
            }
        }
    }
    None
}

fn extract_opensearch_href(html: &str, base_url: &str) -> Option<String> {
    let doc = Html::parse_document(html);
    let sel = Selector::parse(r#"link[rel*="search"][href]"#).ok()?;
    for el in doc.select(&sel) {
        let typ = el.value().attr("type").unwrap_or("").to_ascii_lowercase();
        if typ.contains("opensearchdescription") {
            if let Some(href) = el.value().attr("href") {
                return Some(resolve_url(base_url, href));
            }
        }
    }
    None
}

fn parse_opensearch_template(xml: &str, base_url: &str) -> Option<String> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    while let Ok(ev) = reader.read_event_into(&mut buf) {
        match ev {
            Event::Start(e) | Event::Empty(e) if e.name().as_ref().eq_ignore_ascii_case(b"Url") => {
                let typ = e
                    .attributes()
                    .flatten()
                    .find(|a| a.key.as_ref().eq_ignore_ascii_case(b"type"))
                    .and_then(|a| a.unescape_value().ok())
                    .unwrap_or_default()
                    .to_ascii_lowercase();
                let template = e
                    .attributes()
                    .flatten()
                    .find(|a| a.key.as_ref().eq_ignore_ascii_case(b"template"))
                    .and_then(|a| a.unescape_value().ok())
                    .unwrap_or_default();
                if (typ.is_empty() || typ.contains("html"))
                    && (template.contains("{searchTerms") || template.contains("{query"))
                {
                    let resolved = resolve_url(base_url, &template);
                    return Some(clean_opensearch_placeholders(&resolved));
                }
            }
            Event::Eof => break,
            _ => {}
        }
        buf.clear();
    }
    None
}

fn clean_opensearch_placeholders(template: &str) -> String {
    template
        .replace("{searchTerms?}", "{query}")
        .replace("{searchTerms}", "{query}")
        .replace("{count?}", "24")
        .replace("{count}", "24")
        .replace("{startPage?}", "1")
        .replace("{startPage}", "1")
        .replace("{startIndex?}", "1")
        .replace("{startIndex}", "1")
        .replace("{page?}", "1")
        .replace("{page}", "1")
}

fn expand_search_template(template: &str, encoded_query: &str) -> String {
    clean_opensearch_placeholders(template).replace("{query}", encoded_query)
}

fn detect_search_form_url(doc: &Html, base_url: &str) -> Option<String> {
    let form_sel = Selector::parse("form").ok()?;
    let input_sel = Selector::parse("input").ok()?;
    let known_names = ["q", "s", "query", "search", "keyword", "term", "title", "text", "search_query"];

    for form in doc.select(&form_sel) {
        let method = form.value().attr("method").unwrap_or("get").to_ascii_lowercase();
        if method != "get" && !method.is_empty() {
            continue;
        }
        let mut search_param: Option<String> = None;
        let mut hidden_params: Vec<(String, String)> = Vec::new();

        for inp in form.select(&input_sel) {
            let itype = inp.value().attr("type").unwrap_or("text").to_ascii_lowercase();
            let iname = inp.value().attr("name").unwrap_or("").trim();
            if iname.is_empty() {
                continue;
            }
            if itype == "hidden" {
                let val = inp.value().attr("value").unwrap_or("").to_string();
                hidden_params.push((iname.to_string(), val));
            } else if itype == "search"
                || known_names.contains(&iname.to_ascii_lowercase().as_str())
                || (search_param.is_none()
                    && (itype == "text" || itype.is_empty())
                    && inp
                        .value()
                        .attr("placeholder")
                        .unwrap_or("")
                        .to_ascii_lowercase()
                        .contains("search"))
            {
                search_param = Some(iname.to_string());
            }
        }

        if let Some(param) = search_param {
            let action = form.value().attr("action").unwrap_or("");
            let resolved_action = resolve_url(base_url, action);
            if let Ok(mut parsed) = Url::parse(&resolved_action) {
                {
                    let mut qp = parsed.query_pairs_mut();
                    for (k, v) in hidden_params {
                        qp.append_pair(&k, &v);
                    }
                    qp.append_pair(&param, "OPENLEAF_QUERY_PLACEHOLDER");
                }
                return Some(parsed.to_string().replace("OPENLEAF_QUERY_PLACEHOLDER", "{query}"));
            }
        }
    }
    None
}

fn detect_requires_js(doc: &Html, raw_html: &str) -> bool {
    let lower = raw_html.to_ascii_lowercase();
    if lower.contains("__next") || lower.contains("data-reactroot") || lower.contains("ng-version") {
        return true;
    }
    let a_count = Selector::parse("a[href]").map(|s| doc.select(&s).count()).unwrap_or(0);
    let has_spa_root = Selector::parse("#root, #app, #__next")
        .map(|s| doc.select(&s).next().is_some())
        .unwrap_or(false);
    let body_text_len: usize = Selector::parse("p, h1, h2, li, td")
        .map(|s| doc.select(&s).map(|e| e.text().map(str::len).sum::<usize>()).sum())
        .unwrap_or(0);

    (has_spa_root && a_count < 12) || (a_count < 5 && body_text_len < 300)
}

fn clean_ws(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn apply_prefix_and_resolve(prefix: Option<&str>, raw: &str, base_url: &str) -> String {
    if let Some(pfx) = prefix.filter(|s| !s.is_empty()) {
        if !(raw.starts_with("http://") || raw.starts_with("https://")) {
            return format!("{pfx}{raw}");
        }
    }
    resolve_url(base_url, raw)
}

fn lookup_path<'a>(mut val: &'a Value, path: &str) -> Option<&'a Value> {
    for seg in path.split('.') {
        if seg.is_empty() {
            continue;
        }
        if let Some(obj) = val.as_object() {
            val = obj.get(seg)?;
        } else if let (Some(arr), Ok(idx)) = (val.as_array(), seg.parse::<usize>()) {
            val = arr.get(idx)?;
        } else {
            return None;
        }
    }
    Some(val)
}

fn extract_string(item: &Value, path: &str) -> Option<String> {
    let val = lookup_path(item, path)?;
    match val {
        Value::String(s) if !s.trim().is_empty() => Some(s.trim().to_string()),
        Value::Number(n) => Some(n.to_string()),
        Value::Array(arr) => arr.iter().find_map(|v| v.as_str().map(|s| s.trim().to_string())),
        _ => None,
    }
}

fn extract_string_list(item: &Value, path: &str) -> Vec<String> {
    match lookup_path(item, path) {
        Some(Value::String(s)) if !s.trim().is_empty() => vec![s.trim().to_string()],
        Some(Value::Array(arr)) => arr
            .iter()
            .filter_map(|v| match v {
                Value::String(s) if !s.trim().is_empty() => Some(s.trim().to_string()),
                Value::Object(map) => map
                    .get("name")
                    .and_then(|n| n.as_str())
                    .map(|s| s.trim().to_string()),
                _ => None,
            })
            .collect(),
        _ => Vec::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn json_api_and_html_extensions_parse_books() {
        let json_ext = LibraryExtension {
            id: "test_json".into(),
            name: "Custom JSON".into(),
            description: "".into(),
            kind: ExtensionKind::JsonApi,
            enabled: true,
            search_url_template: "https://example.org/api?q={query}".into(),
            browse_url: None,
            results_path: Some("data.books".into()),
            title_field: Some("title".into()),
            author_field: Some("authors".into()),
            summary_field: Some("desc".into()),
            cover_url_field: Some("cover".into()),
            download_url_field: Some("file".into()),
            download_url_prefix: Some("https://example.org".into()),
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: None,
        };
        let payload = r#"{
          "data": {
            "books": [{
              "title": "Rust Book",
              "authors": ["Steve", "Carol"],
              "desc": "Systems programming",
              "cover": "/img/rust.jpg",
              "file": "/dl/rust.epub"
            }]
          }
        }"#;
        let parsed = parse_json_api_books(&json_ext, payload, "https://example.org/api").unwrap();
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].download_url.as_deref(), Some("https://example.org/dl/rust.epub"));
        assert_eq!(parsed[0].cover_url.as_deref(), Some("https://example.org/img/rust.jpg"));

        let html_ext = LibraryExtension {
            kind: ExtensionKind::HtmlLinks,
            ..json_ext
        };
        let html = r#"<html><body><a href="/files/sample.pdf">Sample Paper</a><a href="other.html">Ignored</a></body></html>"#;
        let links = parse_html_book_links(&html_ext, html, "https://example.org/dir/").unwrap();
        assert_eq!(links.len(), 1);
        assert_eq!(links[0].format, BookFormat::Pdf);
        assert_eq!(links[0].download_url.as_deref(), Some("https://example.org/files/sample.pdf"));
    }

    #[test]
    fn browse_opds_shelves_and_json_pagination() {
        let opds_root = r#"<?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <link rel="next" href="/opds?page=2"/>
          <entry>
            <title>New Releases</title>
            <summary>Latest open EPUBs</summary>
            <link rel="subsection" type="application/atom+xml;profile=opds-catalog" href="/opds/new"/>
          </entry>
          <entry>
            <id>b1</id>
            <title>Frankenstein</title>
            <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/books/frankenstein.epub"/>
          </entry>
        </feed>"#;
        let page = parse_opds_browse_page(
            opds_root,
            CatalogSource::Extension,
            "Sample OPDS",
            "https://lib.example/opds",
        )
        .unwrap();
        assert_eq!(page.shelves.len(), 1);
        assert_eq!(page.shelves[0].url, "https://lib.example/opds/new");
        assert_eq!(page.books.len(), 1);
        assert_eq!(page.next_page_url.as_deref(), Some("https://lib.example/opds?page=2"));

        let json_payload = r#"{"next": "https://api.example/books?page=2", "results": [{"title": "Book A", "download_url": "/a.epub"}]}"#;
        let json_ext = LibraryExtension {
            id: "j1".into(),
            name: "API".into(),
            description: "".into(),
            kind: ExtensionKind::JsonApi,
            enabled: true,
            search_url_template: "https://api.example/books?q={query}".into(),
            browse_url: Some("https://api.example/books".into()),
            results_path: Some("results".into()),
            title_field: Some("title".into()),
            author_field: None,
            summary_field: None,
            cover_url_field: None,
            download_url_field: Some("download_url".into()),
            download_url_prefix: None,
            cover_url_prefix: None,
            default_format: BookFormat::Epub,
            auth_header: None,
            result_selector: None,
            download_selector: None,
            use_webview_js: false,
            site_url: None,
        };
        let json_page = parse_json_api_browse_page(&json_ext, json_payload, "https://api.example/books").unwrap();
        assert_eq!(json_page.books.len(), 1);
        assert_eq!(json_page.next_page_url.as_deref(), Some("https://api.example/books?page=2"));

        let ok_site = WebSite {
            id: "s1".into(),
            name: "Custom Site".into(),
            url: "https://example.org".into(),
            description: "".into(),
            added_at_epoch_sec: 1,
        };
        assert!(validate_web_site(&ok_site).is_ok());
    }

    #[test]
    fn auto_detects_search_forms_spa_sites_and_css_selectors() {
        let html_form = r#"<html><head><title>Indie Books — Free Library</title></head><body>
          <form action="/search" method="get"><input type="search" name="query"/></form>
          <a href="/books/meditations">Meditations</a>
        </body></html>"#;
        let exts = inspect_payload_to_extensions("https://books.example.org", None, html_form, None, None).unwrap();
        assert_eq!(exts.len(), 1);
        assert_eq!(exts[0].name, "Indie Books");
        assert_eq!(exts[0].kind, ExtensionKind::SmartWeb);
        assert_eq!(exts[0].search_url_template, "https://books.example.org/search?query={query}");

        let spa_html = r#"<html><head><title>OpenStax</title></head><body><div id="root"></div></body></html>"#;
        let spa = inspect_payload_to_extensions("https://openstax.org/subjects", None, spa_html, None, None).unwrap();
        assert!(spa[0].use_webview_js);

        let detail_html = r#"<html><body><main><h1>Meditations</h1>
          <a class="dl-btn" href="/dl/meditations-book" type="application/epub+zip">Download EPUB</a>
        </main></body></html>"#;
        let ext = LibraryExtension {
            download_selector: Some("a.dl-btn".into()),
            ..exts[0].clone()
        };
        let book = extract_book_from_detail_html(
            &ext,
            detail_html,
            "https://books.example.org/books/meditations",
            "Fallback",
            None,
        )
        .unwrap();
        assert_eq!(book.title, "Meditations");
        assert_eq!(book.format, BookFormat::Epub);
        assert_eq!(book.download_url.as_deref(), Some("https://books.example.org/dl/meditations-book"));
    }
}
