use openleaf_core::models::CatalogSource;
use openleaf_core::OpenLeafEngine;
use std::time::Instant;

fn main() {
    let dir = std::env::temp_dir().join("openleaf_live_smoke");
    let engine = OpenLeafEngine::new(dir.to_string_lossy().into_owned()).unwrap();

    let t0 = Instant::now();
    let featured = engine.browse_featured().unwrap();
    println!("Featured: {} books in {:.2}s", featured.len(), t0.elapsed().as_secs_f32());
    for b in featured.iter().take(3) {
        println!("  [{}] {} — {:?}", b.source_name, b.title, b.authors);
    }

    let default_sources = vec![
        CatalogSource::Gutenberg,
        CatalogSource::OpenLibrary,
        CatalogSource::InternetArchive,
        CatalogSource::OpenBooks,
        CatalogSource::Extension,
    ];
    for q in ["pride", "meditations"] {
        let t1 = Instant::now();
        let results = engine.search_online(q.to_string(), default_sources.clone()).unwrap();
        println!("Search '{q}': {} ranked books in {:.2}s", results.len(), t1.elapsed().as_secs_f32());
        for b in results.iter().take(6) {
            println!("  [{}] {} ({:?}) — {:?}", b.source_name, b.title, b.format, b.authors);
        }
    }

    let sites = engine.list_web_sites().unwrap();
    println!("Web sites seeded: {}", sites.len());

    let se_auto = engine
        .auto_create_extension("https://standardebooks.org/ebooks".to_string(), Some("Standard Ebooks Auto".to_string()))
        .unwrap();
    println!(
        "Auto-created from standardebooks.org/ebooks: kind={:?} js={} url={}",
        se_auto[0].kind, se_auto[0].use_webview_js, se_auto[0].search_url_template
    );
    let se_hits = openleaf_core::extensions::query_extension(&se_auto[0], "meditations").unwrap();
    println!(
        "2-hop query 'meditations' on auto Standard Ebooks: {} hits (first={:?})",
        se_hits.len(),
        se_hits.first().map(|b| (&b.title, &b.download_url))
    );

    let os_auto = engine
        .auto_create_extension("https://openstax.org/subjects".to_string(), None)
        .unwrap();
    println!(
        "Auto-created from openstax.org/subjects: kind={:?} js={} name={}",
        os_auto[0].kind, os_auto[0].use_webview_js, os_auto[0].name
    );

    match engine.browse_extension("ext_fireside_folio".to_string(), None) {
        Ok(ff) => println!(
            "Browse Fireside Folio: {} books, {} shelves, next={:?}",
            ff.books.len(),
            ff.shelves.len(),
            ff.next_page_url
        ),
        Err(e) => println!("Browse Fireside Folio ERR: {e}"),
    }

    let se = engine.browse_extension("ext_standard_ebooks_new".to_string(), None).unwrap();
    println!(
        "Browse Standard Ebooks: {} books, {} shelves, next={:?}",
        se.books.len(),
        se.shelves.len(),
        se.next_page_url
    );

    match engine.browse_extension("ext_gutendex_json".to_string(), None) {
        Ok(gu) => println!("Browse Gutendex: {} books, next={:?}", gu.books.len(), gu.next_page_url),
        Err(e) => println!("Browse Gutendex (optional mirror): {e}"),
    }

    for src in [
        CatalogSource::Gutenberg,
        CatalogSource::OpenLibrary,
        CatalogSource::InternetArchive,
        CatalogSource::Arxiv,
        CatalogSource::OpenBooks,
    ] {
        match engine.browse_builtin_source(src, None) {
            Ok(p) => println!(
                "Browse {:?}: {} books, next={:?}",
                src,
                p.books.len(),
                p.next_page_url
            ),
            Err(e) => panic!("Browse {:?} failed: {e}", src),
        }
    }

    let _ = std::fs::remove_dir_all(dir);
}
