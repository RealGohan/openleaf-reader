package com.openleaf.reader.web

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import uniffi.openleaf_core.BookFormat
import uniffi.openleaf_core.CatalogBook
import uniffi.openleaf_core.CatalogSource
import uniffi.openleaf_core.LibraryExtension
import java.util.Locale
import kotlin.coroutines.resume

data class JsCrawlOutcome(
    val books: List<CatalogBook>,
    val blockedByChallenge: Boolean = false,
)

/**
 * Offscreen Chromium WebView DOM crawler so extensions pointing to React/Vue/Next/SPA or
 * JS-search book sites work even when plain HTTP HTML scraping sees empty shells.
 */
object WebSiteDomSearcher {
    private val crawlMutex = Mutex()

    suspend fun searchOrBrowseExtension(
        context: Context,
        ext: LibraryExtension,
        query: String?,
        existingLibraryIds: Set<String>,
    ): JsCrawlOutcome = crawlMutex.withLock {
        val trimmedQuery = query?.trim().orEmpty()
        val hasQueryPlaceholder = ext.searchUrlTemplate.contains("{query}") ||
            ext.searchUrlTemplate.contains("{searchTerms}")

        val targetUrl = when {
            trimmedQuery.isNotEmpty() && hasQueryPlaceholder -> {
                val enc = Uri.encode(trimmedQuery)
                ext.searchUrlTemplate
                    .replace("{query}", enc)
                    .replace("{searchTerms}", enc)
            }
            trimmedQuery.isNotEmpty() -> {
                ext.browseUrl?.takeIf { it.isNotBlank() }
                    ?: ext.siteUrl?.takeIf { it.isNotBlank() }
                    ?: ext.searchUrlTemplate
            }
            else -> {
                ext.browseUrl?.takeIf { it.isNotBlank() }
                    ?: ext.siteUrl?.takeIf { it.isNotBlank() }
                    ?: ext.searchUrlTemplate
                        .replace("{query}", "")
                        .replace("{searchTerms}", "")
            }
        }

        val appCtx = context.applicationContext
        val collected = mutableListOf<CatalogBook>()
        var blocked = false

        withContext(Dispatchers.Main) {
            val wv = createConfiguredWebView(appCtx)
            try {
                loadPageAndSettle(wv, targetUrl, timeoutMs = 8_500L, settleMs = 1_100L)

                if (checkBlockedChallenge(wv)) {
                    blocked = true
                    return@withContext
                }

                // If URL had no query placeholder and user is searching, try interacting with an in-page JS search bar
                var submittedInPageSearch = false
                if (trimmedQuery.isNotEmpty() && !hasQueryPlaceholder) {
                    val urlBefore = wv.url ?: targetUrl
                    submittedInPageSearch = triggerInPageSearch(wv, trimmedQuery)
                    if (submittedInPageSearch) {
                        delay(1_800L)
                        if (wv.url != urlBefore) {
                            delay(600L)
                        }
                    }
                }

                if (checkBlockedChallenge(wv)) {
                    blocked = true
                    return@withContext
                }

                val tokens = trimmedQuery
                    .lowercase(Locale.ROOT)
                    .split(Regex("\\s+"))
                    .map { it.trim { ch -> !ch.isLetterOrDigit() } }
                    .filter { it.length >= 2 }

                val hop1 = extractHop1FromDom(
                    wv = wv,
                    tokens = if (hasQueryPlaceholder || submittedInPageSearch) emptyList() else tokens,
                    resultSelector = ext.resultSelector,
                    downloadSelector = ext.downloadSelector,
                )

                val seenUrls = hashSetOf<String>()
                for (raw in hop1.directBooks) {
                    if (seenUrls.add(raw.url)) {
                        collected += CatalogBook(
                            id = "ext:${ext.id}:${raw.url}",
                            source = CatalogSource.EXTENSION,
                            sourceName = ext.name,
                            title = raw.title,
                            authors = listOf(ext.name),
                            summary = null,
                            coverUrl = raw.coverUrl,
                            downloadUrl = raw.url,
                            iaCandidates = emptyList(),
                            format = raw.format,
                            language = null,
                            subjects = emptyList(),
                            downloadCount = null,
                            isInLibrary = existingLibraryIds.contains("ext:${ext.id}:${raw.url}"),
                        )
                    }
                }

                if (collected.size < 6 && hop1.detailCandidates.isNotEmpty()) {
                    for (cand in hop1.detailCandidates.take(3)) {
                        loadPageAndSettle(wv, cand.url, timeoutMs = 6_500L, settleMs = 1_100L)
                        if (checkBlockedChallenge(wv)) continue

                        val detailBooks = extractDetailFromDom(
                            wv = wv,
                            downloadSelector = ext.downloadSelector,
                            fallbackTitle = cand.title,
                            fallbackCover = cand.coverUrl,
                        )
                        for (db in detailBooks) {
                            if (seenUrls.add(db.url)) {
                                val id = "ext:${ext.id}:${db.url}"
                                collected += CatalogBook(
                                    id = id,
                                    source = CatalogSource.EXTENSION,
                                    sourceName = ext.name,
                                    title = db.title,
                                    authors = listOf(ext.name),
                                    summary = null,
                                    coverUrl = db.coverUrl,
                                    downloadUrl = db.url,
                                    iaCandidates = emptyList(),
                                    format = db.format,
                                    language = null,
                                    subjects = emptyList(),
                                    downloadCount = null,
                                    isInLibrary = existingLibraryIds.contains(id),
                                )
                                break // One best format (EPUB preferred over PDF) per book page
                            }
                        }
                    }
                }
            } finally {
                wv.stopLoading()
                wv.destroy()
            }
        }

        JsCrawlOutcome(books = collected, blockedByChallenge = blocked)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(context: Context): WebView {
        return WebView(context).apply {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = false
            settings.blockNetworkImage = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.allowFileAccess = false
            settings.allowContentAccess = false
        }
    }

    private suspend fun loadPageAndSettle(
        wv: WebView,
        url: String,
        timeoutMs: Long,
        settleMs: Long,
    ) {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                wv.webViewClient = object : WebViewClient() {
                    private var finished = false
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val scheme = request?.url?.scheme?.lowercase(Locale.ROOT) ?: ""
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        if (!finished) {
                            finished = true
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        errorCode: Int,
                        description: String?,
                        failingUrl: String?,
                    ) {
                        if (!finished && failingUrl == url) {
                            finished = true
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
                wv.loadUrl(url)
            }
        }
        delay(settleMs)
    }

    private suspend fun evalJsJson(wv: WebView, script: String): JSONObject? {
        val raw = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        } ?: return null

        return runCatching {
            when (val decoded = JSONTokener(raw).nextValue()) {
                is JSONObject -> decoded
                is String -> JSONObject(decoded)
                else -> null
            }
        }.getOrNull()
    }

    private suspend fun checkBlockedChallenge(wv: WebView): Boolean {
        val script = """
            (function() {
              var t = (document.title || '').toLowerCase();
              var b = (document.body ? document.body.innerText : '').slice(0, 600).toLowerCase();
              var blocked = t.includes('just a moment') ||
                t.includes('attention required') ||
                b.includes('unusual traffic') ||
                !!document.querySelector('#cf-challenge-running, .cf-turnstile, iframe[src*="recaptcha"], iframe[src*="hcaptcha"]');
              return JSON.stringify({ blocked: blocked });
            })();
        """.trimIndent()
        return evalJsJson(wv, script)?.optBoolean("blocked", false) ?: false
    }

    private suspend fun triggerInPageSearch(wv: WebView, query: String): Boolean {
        val quoted = JSONObject.quote(query)
        val script = """
            (function() {
              var q = $quoted;
              var selectors = [
                'input[type="search"]',
                'input[name="q"]',
                'input[name="query"]',
                'input[name="s"]',
                'input[name="search"]',
                'input[placeholder*="search" i]',
                'input[aria-label*="search" i]'
              ];
              var input = null;
              for (var i = 0; i < selectors.length; i++) {
                var el = document.querySelector(selectors[i]);
                if (el && el.offsetParent !== null) { input = el; break; }
              }
              if (!input) return JSON.stringify({ submitted: false });
              var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
              setter.call(input, q);
              input.dispatchEvent(new Event('input', { bubbles: true }));
              input.dispatchEvent(new Event('change', { bubbles: true }));
              var form = input.closest('form');
              if (form) {
                var btn = form.querySelector('button[type="submit"], input[type="submit"], button');
                if (btn) { btn.click(); return JSON.stringify({ submitted: true }); }
                if (form.requestSubmit) { form.requestSubmit(); return JSON.stringify({ submitted: true }); }
                form.submit();
                return JSON.stringify({ submitted: true });
              }
              input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true }));
              return JSON.stringify({ submitted: true });
            })();
        """.trimIndent()
        return evalJsJson(wv, script)?.optBoolean("submitted", false) ?: false
    }

    private suspend fun extractHop1FromDom(
        wv: WebView,
        tokens: List<String>,
        resultSelector: String?,
        downloadSelector: String?,
    ): Hop1DomResult {
        val tokensJson = org.json.JSONArray(tokens).toString()
        val resSel = resultSelector?.takeIf { it.isNotBlank() }?.let { JSONObject.quote(it) } ?: "null"
        val dlSel = downloadSelector?.takeIf { it.isNotBlank() }?.let { JSONObject.quote(it) } ?: "null"
        val script = """
            (function() {
              var tokens = $tokensJson;
              var resSel = $resSel;
              var dlSel = $dlSel;
              var baseHost = location.hostname.toLowerCase();

              function inferFmt(href, text, typeAttr, hasDl) {
                var clean = href.split('#')[0].split('?')[0].toLowerCase();
                var lowText = (text || '').toLowerCase();
                var t = (typeAttr || '').toLowerCase();
                if (clean.endsWith('.cbz') || t.includes('comicbook+zip') || t.includes('x-cbz') || ((hasDl || clean.includes('download')) && lowText.includes('cbz'))) return 'CBZ';
                if (clean.endsWith('.cbr') || t.includes('comicbook-rar') || t.includes('x-cbr') || ((hasDl || clean.includes('download')) && lowText.includes('cbr'))) return 'CBR';
                if (clean.endsWith('.cbt') || t.includes('x-cbt') || ((hasDl || clean.includes('download')) && lowText.includes('cbt'))) return 'CBT';
                if (clean.endsWith('.fb2') || clean.endsWith('.fb2.zip') || t.includes('fictionbook') || ((hasDl || clean.includes('download')) && lowText.includes('fb2'))) return 'FB2';
                if (clean.endsWith('.epub') || t.includes('epub+zip') || ((hasDl || clean.includes('download')) && lowText.includes('epub'))) return 'EPUB';
                if (clean.endsWith('.pdf') || t.includes('application/pdf') || /\/pdf\/[^\/]+$/.test(clean) || ((hasDl || clean.includes('download')) && lowText.includes('pdf'))) return 'PDF';
                if (clean.endsWith('.txt')) return 'TXT';
                return null;
              }

              function findCover(el) {
                var img = el.querySelector('img[src]') || (el.parentElement ? el.parentElement.querySelector('img[src]') : null);
                if (!img) return null;
                try { return new URL(img.getAttribute('src'), location.href).href; } catch(e) { return null; }
              }

              var directBooks = [];
              var seenDirect = new Set();
              var dlEls = dlSel ? Array.from(document.querySelectorAll(dlSel)) : Array.from(document.querySelectorAll('a[href]'));
              for (var i = 0; i < dlEls.length; i++) {
                var a = dlEls[i];
                var hrefAttr = a.getAttribute('href');
                if (!hrefAttr) continue;
                var abs = '';
                try { abs = new URL(hrefAttr, location.href).href; } catch(e) { continue; }
                if (!/^https?:/i.test(abs)) continue;
                var text = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
                var fmt = inferFmt(abs, text, a.getAttribute('type'), a.hasAttribute('download'));
                if (!fmt) continue;
                if (tokens.length > 0) {
                  var hay = (text + ' ' + abs).toLowerCase();
                  if (!tokens.some(function(t){ return hay.includes(t); })) continue;
                }
                if (seenDirect.has(abs)) continue;
                seenDirect.add(abs);
                directBooks.push({
                  url: abs,
                  title: (text && text.length > 2 && !/^(epub|pdf|txt|cbz|cbr|cbt|fb2|download)$/i.test(text)) ? text : (document.title || 'Book'),
                  format: fmt,
                  coverUrl: findCover(a)
                });
              }

              var cands = [];
              var seenCand = new Set();
              var scopeEls = resSel ? Array.from(document.querySelectorAll(resSel))
                : Array.from(document.querySelectorAll('main a[href], article a[href], #root a[href], #app a[href], body a[href]'));
              for (var j = 0; j < scopeEls.length; j++) {
                var el = scopeEls[j];
                var link = el.matches('a[href]') ? el : el.querySelector('a[href]');
                if (!link) continue;
                var raw = link.getAttribute('href');
                if (!raw || raw.startsWith('#') || /^javascript:/i.test(raw)) continue;
                var u = '';
                try { u = new URL(raw, location.href).href; } catch(e) { continue; }
                if (u === location.href || seenCand.has(u)) continue;
                var parsed = null;
                try { parsed = new URL(u); } catch(e) { continue; }
                if (parsed.hostname.toLowerCase() !== baseHost) continue;
                var lowU = u.toLowerCase();
                if (/\/(login|signup|register|privacy|terms|cart|donate|about|contact)/.test(lowU)) continue;
                if (inferFmt(u, '', '', false)) continue;
                var txt = (link.innerText || link.textContent || el.innerText || '').replace(/\s+/g, ' ').trim();
                if (!resSel && txt.length < 3) continue;
                var hay2 = (txt + ' ' + lowU).toLowerCase();
                var score = resSel ? 40 : 0;
                if (tokens.length > 0) {
                  var hits = tokens.filter(function(t){ return hay2.includes(t); }).length;
                  if (hits === 0 && !resSel) continue;
                  score += hits * 30;
                }
                if (/\/(book|ebook|ebooks|books|detail|title|work|item|details)\b/.test(lowU)) score += 20;
                if (tokens.length > 0 && score <= 0) continue;
                seenCand.add(u);
                cands.push({ score: score, url: u, title: txt || parsed.pathname.split('/').pop(), coverUrl: findCover(link) });
              }
              cands.sort(function(a, b) { return b.score - a.score; });
              return JSON.stringify({ directBooks: directBooks.slice(0, 20), detailCandidates: cands.slice(0, 5) });
            })();
        """.trimIndent()

        val obj = evalJsJson(wv, script) ?: return Hop1DomResult(emptyList(), emptyList())
        val directs = parseDomBookList(obj.optJSONArray("directBooks"))
        val detailsArr = obj.optJSONArray("detailCandidates")
        val details = buildList {
            if (detailsArr != null) {
                for (i in 0 until detailsArr.length()) {
                    val item = detailsArr.optJSONObject(i) ?: continue
                    val u = item.optString("url").takeIf { it.isNotBlank() } ?: continue
                    add(
                        DetailCandidate(
                            url = u,
                            title = item.optString("title", "Book"),
                            coverUrl = item.optString("coverUrl").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
        }
        return Hop1DomResult(directs, details)
    }

    private suspend fun extractDetailFromDom(
        wv: WebView,
        downloadSelector: String?,
        fallbackTitle: String,
        fallbackCover: String?,
    ): List<DomBookLink> {
        val dlSel = downloadSelector?.takeIf { it.isNotBlank() }?.let { JSONObject.quote(it) } ?: "null"
        val fbTitle = JSONObject.quote(fallbackTitle)
        val script = """
            (function() {
              var dlSel = $dlSel;
              var els = dlSel ? Array.from(document.querySelectorAll(dlSel)) : Array.from(document.querySelectorAll('a[href]'));
              var h1 = document.querySelector('main h1, article h1, h1');
              var pageTitle = (h1 && h1.innerText.trim().length > 1) ? h1.innerText.replace(/\s+/g, ' ').trim() : $fbTitle;
              var og = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
              var cover = og ? og.getAttribute('content') : null;
              var out = [];
              var seen = new Set();
              for (var i = 0; i < els.length; i++) {
                var a = els[i];
                var hrefAttr = a.getAttribute('href');
                if (!hrefAttr) continue;
                var abs = '';
                try { abs = new URL(hrefAttr, location.href).href; } catch(e) { continue; }
                if (!/^https?:/i.test(abs) || seen.has(abs)) continue;
                var clean = abs.split('#')[0].split('?')[0].toLowerCase();
                var text = (a.innerText || a.textContent || a.getAttribute('aria-label') || '').toLowerCase();
                var typ = (a.getAttribute('type') || '').toLowerCase();
                var hasDl = a.hasAttribute('download') || text.includes('download');
                var fmt = null;
                if (clean.endsWith('.cbz') || typ.includes('comicbook+zip') || typ.includes('x-cbz') || (hasDl && text.includes('cbz'))) fmt = 'CBZ';
                else if (clean.endsWith('.cbr') || typ.includes('x-cbr') || typ.includes('comicbook-rar') || (hasDl && text.includes('cbr'))) fmt = 'CBR';
                else if (clean.endsWith('.cbt') || typ.includes('x-cbt') || (hasDl && text.includes('cbt'))) fmt = 'CBT';
                else if (clean.endsWith('.fb2') || clean.endsWith('.fb2.zip') || typ.includes('fictionbook') || (hasDl && text.includes('fb2'))) fmt = 'FB2';
                else if (clean.endsWith('.epub') || typ.includes('epub+zip') || (hasDl && text.includes('epub'))) fmt = 'EPUB';
                else if (clean.endsWith('.pdf') || typ.includes('application/pdf') || (hasDl && text.includes('pdf'))) fmt = 'PDF';
                else if (clean.endsWith('.txt')) fmt = 'TXT';
                if (!fmt) continue;
                seen.add(abs);
                out.push({ url: abs, title: pageTitle, format: fmt, coverUrl: cover });
              }
              out.sort(function(a, b) {
                var rank = { CBZ: 0, CBT: 1, CBR: 2, EPUB: 3, FB2: 4, PDF: 5, TXT: 6 };
                return (rank[a.format] || 9) - (rank[b.format] || 9);
              });
              return JSON.stringify({ books: out });
            })();
        """.trimIndent()
        val obj = evalJsJson(wv, script) ?: return emptyList()
        return parseDomBookList(obj.optJSONArray("books")).map {
            if (it.coverUrl == null) it.copy(coverUrl = fallbackCover) else it
        }
    }

    private fun parseDomBookList(arr: org.json.JSONArray?): List<DomBookLink> {
        if (arr == null) return emptyList()
        val out = mutableListOf<DomBookLink>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url").takeIf { it.isNotBlank() } ?: continue
            val title = item.optString("title", "Book").ifBlank { "Book" }
            val fmt = when (item.optString("format").uppercase(Locale.ROOT)) {
                "CBZ" -> BookFormat.CBZ
                "CBR" -> BookFormat.CBR
                "CBT" -> BookFormat.CBT
                "FB2" -> BookFormat.FB2
                "PDF" -> BookFormat.PDF
                "TXT" -> BookFormat.TXT
                else -> BookFormat.EPUB
            }
            val cover = item.optString("coverUrl").takeIf { it.isNotBlank() && it != "null" }
            out += DomBookLink(url = url, title = title, format = fmt, coverUrl = cover)
        }
        return out
    }

    private data class DomBookLink(
        val url: String,
        val title: String,
        val format: BookFormat,
        val coverUrl: String?,
    )

    private data class DetailCandidate(
        val url: String,
        val title: String,
        val coverUrl: String?,
    )

    private data class Hop1DomResult(
        val directBooks: List<DomBookLink>,
        val detailCandidates: List<DetailCandidate>,
    )
}
