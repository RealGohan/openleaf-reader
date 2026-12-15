# OpenLeaf Reader

> [!WARNING]
> **Vibe-Coded Project Disclaimer:** OpenLeaf Reader was vibe-coded iteratively with AI assistance. Expect rough edges, imperfect HTML/JS website scraping heuristics, and un-audited edge cases. Review the source code before trusting it in production or with sensitive accounts.

An open-source, Kindle-style Android e-reader, manga & comic reader powered by a **Rust core engine** (`openleaf_core`) and a **Kotlin / Jetpack Compose** UI connected via **UniFFI**.

> [!NOTE]
> **Looking for Collaborators:** Any developers who want to help improve OpenLeaf Reader or join this project are welcome to contact `@RealGohan` by opening a [GitHub Issue](https://github.com/RealGohan/openleaf-reader/issues) or PR.

---

## Features

### Material You Design
* **Adaptive & Monochrome App Icon:** Custom 108dp adaptive vector launcher icon (`mipmap-anydpi-v26`) paired with a single-path `<monochrome>` silhouette for Android 13+ (`API 33+`) themed icons.
* **Dynamic Color Themes:** Uses Android 12+ (`API 31+`) `dynamicLightColorScheme` / `dynamicDarkColorScheme` wallpaper-driven palettes alongside system dark/light theme support.

### Book-Like Page-by-Page Reading
* **Screen-Fitted EPUB & TXT Pagination:** Measures exact viewport dimensions (`BoxWithConstraints` + `TextMeasurer`) and splits long paragraphs at exact `getLineEnd` boundaries—no vertical scrolling or skipped chapters.
* **Illustrated EPUB Rendering:** Extracts and renders embedded `<img src>` and `<svg><image>` illustrations and comic panels inside EPUB chapters alongside auto-cached local cover artwork.
* **Physical Page Turning:** `HorizontalPager` with subtle sheet-turn depth/fade transforms, left 30% / center 40% / right 30% Kindle tap zones, automatic forward/backward chapter-boundary transitions, running header, `Page X of Y` footer, and bottom page scrubber.
* **Reader Customization:** Font size slider, line spacing multiplier, four themes (**Light**, **Sepia**, **Dark**, **AMOLED**), resilient EPUB parser, chapter Table of Contents, and bookmarks.
* **Native PDF Viewer:** Hardware-accelerated `PdfRenderer` inside a mutex-guarded `HorizontalPager` supporting pinch-to-zoom, edge-tap page turning, and page scrubbing.

### Manga & Comic Reading (`CBZ` & Webtoon)
* **Native `.cbz` Archive Engine:** Natural numeric filename sorting (`natural_cmp`), page-by-page extraction (`read_cbz_page`), local thumbnail extraction, and ZIP magic-byte verification.
* **Three Reading Modes (`ComicDirection`):** Switch anytime between **Comic (LTR)** horizontal paging, **Manga (RTL)** right-to-left reversed paging & tap zones, and **Webtoon** continuous vertical strip mode.
* **Gesture Zoom & Smart Caching:** Two-finger pinch zoom and double-tap `1x`/`2.2x` toggle with bounded panning when zoomed, backed by a 10-page downsampled `LruCache` and neighbor-page prefetching.
* **1-Tap Web Comic Chapter Packer:** In the in-app Web browser, tap the comic pack action on any multi-image manga/webtoon page to download large panel images (with browser cookies & `Referer`) and bundle them into an offline `.cbz` item in your library.

### Open-Library Search, Browsing & 1-Tap Read
* **Parallel Catalog Search (`openleaf_core`):** Queries **Project Gutenberg** (direct OPDS), **Fireside Folio**, **Open Library** (public domain), **Internet Archive** (unrestricted EPUB, PDF & `"Comic Book ZIP"`), **OpenAlex Open Books PDF**, **Standard Ebooks**, and optional **arXiv Papers**.
* **Relevance Ranking & Deduplication:** Scores exact/partial title & author matches, filters off-topic noise from broad archives, deduplicates identical editions while preserving backup mirrors, rejects HTML/login pages via `%PDF-` / ZIP magic bytes, detects EPUB vs CBZ archives automatically, and opens downloaded items straight into the reader in one tap.
* **Catalog & Shelf Browser:** Browse catalogs without searching first—including **Internet Archive**'s `"Comics & Manga (CBZ)"` shelf, OPDS category shelves, next-page pagination (`Load More Books`), live local filtering, and 1-tap reading.

### Paste-Any-Link Extension Manager (`HTML`, `CSS`, `JavaScript`, `OPDS`, `JSON`)
* **Zero-Config Link Import:** Paste any website URL, OPDS feed, REST JSON URL, or `.json` manifest into **Sources** -> **Add Source**. OpenLeaf probes the target for OPDS catalogs, OpenSearch templates, HTML `<form>` inputs, or JavaScript SPA roots (`React`/`Vue`/`Next.js`).
* **Dual Crawler Engine:**
  * **Rust 2-Hop Crawler (`scraper`):** Extracts direct book files and crawls matching book detail pages concurrently, with optional CSS selectors (`resultSelector`, `downloadSelector`).
  * **Android Chromium WebView JS DOM Engine (`WebSiteDomSearcher`):** Automatically runs JavaScript and extracts rendered book/download links from SPA/JS websites, with cookie-backed download fallback and clean detection of anti-bot/CAPTCHA walls.
* **Shareable Rules:** Live **Test** diagnostics, **Export JSON**, and **Import JSON** support.

### Built-in Web Browser & "Open with OpenLeaf"
* **In-App Web Tab:** Save favorite book & comic websites (`Digital Comic Museum`, `Comic Book Plus`, `Internet Archive Comics`, `OpenStax`, `Global Grey Ebooks`, `OAPEN Library`, `Standard Ebooks`, `Project Gutenberg`, `Open Library`, `Internet Archive`, `DOAB`, `arXiv`, or any custom URL). Tapping an `.epub`, `.cbz`, `.pdf`, or `.txt` download link intercepts it cleanly using browser cookies and imports it directly into your library, or use the toolbar packer on webcomic chapters.
* **External File Support:** Registered for Android `ACTION_VIEW` intents so `.epub`, `.cbz`, `.pdf`, and `.txt` files opened from external browsers or file managers open in OpenLeaf, alongside local file import from **Library**.

### Reading Progress & Streaks
* **Local Rust Persistence (`library_state.json`):** Saves chapter/page position, overall percentage progress, reading time per book, current & longest daily streaks, total unique reading days, configurable daily reading goal minutes, and 30-day activity history.

---

## Architecture

* [`rust/openleaf_core/`](rust/openleaf_core/) — Core Rust engine: parallel catalog search & ranking, OPDS/Atom XML parser, `scraper` HTML/CSS crawler, EPUB/TXT/CBZ parsers & image packer, atomic JSON store, and UniFFI scaffolding.
* [`rust/uniffi-bindgen/`](rust/uniffi-bindgen/) — Workspace CLI helper that regenerates Kotlin UniFFI bindings (`openleaf_core.kt`).
* [`android/`](android/) — Kotlin + Jetpack Compose Android app (`minSdk 26`, `targetSdk 34`), including Material You theming, `HorizontalPager` book/PDF readers, `ComicReaderScreen` (Comic LTR / Manga RTL / Webtoon), and `WebSiteDomSearcher` JS DOM crawler.

---

## Contributing & Collaborators

OpenLeaf Reader is open source (`MIT`) and actively evolving! **Any developers who want to join this project, contribute features/fixes, or collaborate are warmly invited to reach out:**
* Open an issue or introduce yourself on **[GitHub Issues](https://github.com/RealGohan/openleaf-reader/issues)**
* Contact **`@RealGohan`** on GitHub or submit a Pull Request directly against `main`

---

## Download Prebuilt APK

Prebuilt universal debug APKs (bundling `arm64-v8a`, `armeabi-v7a`, and `x86_64`) are available on the **[GitHub Releases](https://github.com/RealGohan/openleaf-reader/releases/latest)** page.

---

## Build from Source

### Prerequisites
* **Rust toolchain** (`rustc`, `cargo`, `cargo-ndk`) with Android targets installed:
  ```bash
  rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
  cargo install cargo-ndk
  ```
* **JDK 17**
* **Android SDK** (`compileSdk 34`) & **Android NDK** (`ANDROID_HOME` and `ANDROID_NDK_HOME` set, or SDK installed at `%LOCALAPPDATA%\Android\Sdk` / `%USERPROFILE%\Android\Sdk`)

### Build Steps (Windows)
Run the unified build script from the repository root:

```cmd
build-android.cmd
```

This runs Rust unit tests, builds release host bindings, regenerates `openleaf_core.kt` via `uniffi-bindgen`, compiles `libopenleaf_core.so` for `arm64-v8a`, `armeabi-v7a`, and `x86_64`, and outputs:

`android/app/build/outputs/apk/debug/app-debug.apk`
