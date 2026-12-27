package com.example.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.remote.MangaSource
import com.example.data.remote.ParsedSourceTarget
import com.example.data.remote.UrlParser
import com.example.util.AppDebugLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BrowserPageSnapshot(
    val currentUrl: String = BrowserSessionManager.DEFAULT_HOME_URL,
    val pageTitle: String = "",
    val canonicalOrApiHint: String = "",
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val detectedTarget: ParsedSourceTarget? = null,
    val detectedUrl: String = "",
    val adShieldEnabled: Boolean = true,
    val blockedPopupCount: Int = 0,
    val lastBlockedMessage: String? = null,
    val lastBlockedNonce: Long = 0L,
    val isHibernated: Boolean = false
)

/**
 * Retains a single persistent WebView across tab switches and screen recompositions so the
 * built-in browser behaves like a real browser: disk cache, DOM storage, cookies (including
 * nhentai age verification and Shinigami cf_clearance), scroll position, and history stay intact.
 *
 * Includes surgical popup, external-redirect, clickjack, and floating-overlay protection
 * while intentionally leaving normal inline/embedded web UI banners untouched.
 */
class BrowserSessionManager(
    appContext: Context
) {
    private val applicationContext = appContext.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var contextWrapper: MutableContextWrapper? = null
    private var retainedWebView: WebView? = null
    private var onShinigamiCookies: ((cookie: String, userAgent: String) -> Unit)? = null
    private var hibernateRunnable: Runnable? = null

    @Volatile
    private var shieldEnabled: Boolean = true

    @Volatile
    var voratoonUserAgent: String = ""
        private set

    private val pendingWebViewFetches = ConcurrentHashMap<String, CompletableDeferred<Pair<Int, String>>>()

    // Hosts explicitly typed/opened by the user (in addition to core comic & CAPTCHA domains)
    private val userApprovedHosts = mutableSetOf<String>()

    val lastUrlBySource = mutableMapOf(
        MangaSource.SHINIGAMI to "https://s2.shinigami.mx/",
        MangaSource.NHENTAI to "https://nhentai.net/",
        MangaSource.DOUJINDESU to "https://doujin.desu.xxx/",
        MangaSource.KOMIKU to "https://komiku.org/",
        MangaSource.VORATOON to "https://voratoon.co/"
    )

    private val _snapshot = MutableStateFlow(BrowserPageSnapshot())
    val snapshot: StateFlow<BrowserPageSnapshot> = _snapshot.asStateFlow()

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun obtainWebView(
        hostContext: Context,
        onShinigamiCookiesCaptured: (cookie: String, userAgent: String) -> Unit
    ): WebView {
        cancelIdleHibernate()
        onShinigamiCookies = onShinigamiCookiesCaptured
        val existing = retainedWebView
        if (existing != null) {
            contextWrapper?.baseContext = hostContext
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.onResume()
            pushShieldStateToJs(existing)
            _snapshot.value = _snapshot.value.copy(isHibernated = false)
            return existing
        }

        val wrapper = MutableContextWrapper(hostContext)
        contextWrapper = wrapper

        val wv = WebView(wrapper).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                builtInZoomControls = true
                displayZoomControls = false
                loadWithOverviewMode = true
                useWideViewPort = true
                allowFileAccess = false
                allowContentAccess = true
                // Enable multi-window hook so WebChromeClient.onCreateWindow can cleanly drop popups/popunders
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                mediaPlaybackRequiresUserGesture = true
                val cleanUa = userAgentString
                    .replace("; wv", "")
                    .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
                if (cleanUa.isNotBlank()) {
                    userAgentString = cleanUa
                }
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            addJavascriptInterface(ReaderUrlBridge(), BRIDGE_NAME)

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    _snapshot.value = _snapshot.value.copy(progress = newProgress)
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        _snapshot.value = _snapshot.value.copy(pageTitle = title)
                    }
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    // Kill popup / popunder / target="_blank" ad windows immediately when shield is ON
                    if (shieldEnabled) {
                        val hit = view?.hitTestResult
                        val extraUrl = hit?.extra.orEmpty()
                        if (isUserGesture && extraUrl.startsWith("http", ignoreCase = true) &&
                            isAllowedNavigationHost(extraUrl)
                        ) {
                            view?.loadUrl(extraUrl)
                            return false
                        }
                        recordBlocked(
                            if (extraUrl.isNotBlank()) "Popup iklan diblokir (${extractHostLabel(extraUrl)})"
                            else "Popup iklan diblokir"
                        )
                        return false
                    }
                    // If user disabled shield, open link inside same WebView safely
                    val hitUrl = view?.hitTestResult?.extra.orEmpty()
                    if (hitUrl.startsWith("http", ignoreCase = true)) {
                        view?.loadUrl(hitUrl)
                    }
                    return false
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val reqUrl = request?.url?.toString().orEmpty()
                    val isHttp = reqUrl.startsWith("http://", ignoreCase = true) ||
                        reqUrl.startsWith("https://", ignoreCase = true)
                    if (!isHttp) {
                        // Always block intent://, market://, whatsapp://, telegram://, unknown app-bounce schemes
                        if (reqUrl.isNotBlank() && !reqUrl.startsWith("about:", ignoreCase = true)) {
                            recordBlocked("Redirect aplikasi luar diblokir")
                        }
                        return true
                    }

                    // Guard ONLY top-level redirects so inline/embedded web UI banners still load normally
                    val isMainFrame = request?.isForMainFrame == true
                    if (shieldEnabled && isMainFrame && !isAllowedNavigationHost(reqUrl)) {
                        val hostLabel = extractHostLabel(reqUrl)
                        recordBlocked("Redirect iklan diblokir ($hostLabel)")
                        return true
                    }

                    flushCookies()
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    updateUrlState(
                        url = url.orEmpty(),
                        clearHint = true,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    injectDetectionAndShieldObserver(view)
                    if (!url.isNullOrBlank()) {
                        updateUrlState(
                            url = url,
                            clearHint = false,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (!url.isNullOrBlank()) {
                        val isChanged = url != _snapshot.value.currentUrl
                        updateUrlState(
                            url = url,
                            clearHint = isChanged && !isReload,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                        injectDetectionAndShieldObserver(view)
                        flushCookies()
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    flushCookies()
                    if (!url.isNullOrBlank()) {
                        updateUrlState(
                            url = url,
                            clearHint = false,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                        injectDetectionAndShieldObserver(view)
                        val lowerUrl = url.lowercase()
                        if (lowerUrl.contains("shinigami")) {
                            val cookie = CookieManager.getInstance().getCookie(url).orEmpty()
                            val ua = view?.settings?.userAgentString.orEmpty()
                            if (cookie.isNotBlank() && ua.isNotBlank()) {
                                onShinigamiCookies?.invoke(cookie, ua)
                            }
                        } else if (lowerUrl.contains("voratoon") || lowerUrl.contains("komikcast.cc")) {
                            val ua = view?.settings?.userAgentString.orEmpty()
                            if (ua.isNotBlank()) voratoonUserAgent = ua
                            val cm = CookieManager.getInstance()
                            val pageCookies = cm.getCookie(url).orEmpty()
                            val apiCookies = cm.getCookie("https://api.voratoon.com/").orEmpty()
                            val fallbackCookies = cm.getCookie("https://be.komikcast.cc/").orEmpty()
                            AppDebugLogger.info(
                                tag = "Browser",
                                message = "Voratoon page finished: ${view?.title.orEmpty().take(50)}",
                                details = "url=$url\npageCookies=${AppDebugLogger.cookieNamesSummary(pageCookies)}\napiCookies=${AppDebugLogger.cookieNamesSummary(apiCookies)}\nfallbackCookies=${AppDebugLogger.cookieNamesSummary(fallbackCookies)}"
                            )
                        }
                    }
                }
            }

            loadUrl(_snapshot.value.currentUrl)
        }

        retainedWebView = wv
        _snapshot.value = _snapshot.value.copy(isHibernated = false)
        return wv
    }

    fun setAdShieldEnabled(enabled: Boolean) {
        shieldEnabled = enabled
        _snapshot.value = _snapshot.value.copy(adShieldEnabled = enabled)
        retainedWebView?.let { pushShieldStateToJs(it) }
    }

    fun clearBlockedToast() {
        _snapshot.value = _snapshot.value.copy(lastBlockedMessage = null)
    }

    fun detachFromHost(hibernateAfterMinutes: Int = 0) {
        flushCookies()
        retainedWebView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.onPause()
        }
        contextWrapper?.baseContext = applicationContext
        scheduleIdleHibernate(hibernateAfterMinutes)
    }

    fun cancelIdleHibernate() {
        hibernateRunnable?.let { mainHandler.removeCallbacks(it) }
        hibernateRunnable = null
    }

    fun scheduleIdleHibernate(minutes: Int) {
        cancelIdleHibernate()
        if (minutes <= 0 || retainedWebView == null) return
        val runnable = Runnable {
            hibernateNow()
        }
        hibernateRunnable = runnable
        mainHandler.postDelayed(runnable, minutes * 60_000L)
    }

    fun hibernateNow() {
        cancelIdleHibernate()
        val wv = retainedWebView ?: return
        flushCookies()
        val preservedUrl = wv.url?.takeIf { it.isNotBlank() } ?: _snapshot.value.currentUrl
        runCatching {
            wv.stopLoading()
            wv.onPause()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.removeAllViews()
            wv.destroy()
        }
        retainedWebView = null
        contextWrapper = null
        _snapshot.value = _snapshot.value.copy(
            currentUrl = preservedUrl,
            progress = 0,
            isHibernated = true
        )
    }

    fun loadUrl(url: String, approveHost: Boolean = false) {
        if (approveHost) {
            extractHost(url)?.let { host ->
                userApprovedHosts.add(host)
            }
        }
        flushCookies()
        updateUrlState(
            url = url,
            clearHint = true,
            canGoBack = retainedWebView?.canGoBack() == true,
            canGoForward = retainedWebView?.canGoForward() == true
        )
        retainedWebView?.loadUrl(url)
    }

    fun openSourceSite(source: String, defaultHomeUrl: String) {
        val current = _snapshot.value.currentUrl.lowercase()
        val alreadyOnSite = when (source) {
            MangaSource.SHINIGAMI -> current.contains("shinigami")
            MangaSource.NHENTAI -> current.contains("nhentai")
            MangaSource.DOUJINDESU -> current.contains("doujin")
            MangaSource.KOMIKU -> current.contains("komiku")
            MangaSource.VORATOON -> current.contains("voratoon") || current.contains("komikcast.cc")
            else -> false
        }
        val target = if (alreadyOnSite) defaultHomeUrl else (lastUrlBySource[source] ?: defaultHomeUrl)
        loadUrl(target, approveHost = true)
    }

    fun goBack() {
        retainedWebView?.goBack()
    }

    fun goForward() {
        retainedWebView?.goForward()
    }

    fun reloadOrStop() {
        val wv = retainedWebView ?: return
        if (_snapshot.value.progress in 1..99) {
            wv.stopLoading()
        } else {
            flushCookies()
            wv.reload()
        }
    }

    fun flushCookies() {
        runCatching {
            CookieManager.getInstance().flush()
        }
    }

    private fun isAllowedNavigationHost(url: String): Boolean {
        val host = extractHost(url) ?: return false
        if (ALLOWED_HOST_MARKERS.any { marker -> host == marker || host.endsWith(".$marker") || host.contains(marker) }) {
            // Double-check against deceptive lookalike ad subdomains containing marker only in query/fake prefix
            return isGenuineAllowedDomain(host)
        }
        if (userApprovedHosts.any { approved -> host == approved || host.endsWith(".$approved") }) {
            return true
        }
        val currentHost = extractHost(_snapshot.value.currentUrl)
        if (!currentHost.isNullOrBlank()) {
            val currentRoot = rootDomain(currentHost)
            val targetRoot = rootDomain(host)
            if (currentRoot.isNotBlank() && currentRoot == targetRoot) return true
        }
        return false
    }

    private fun isGenuineAllowedDomain(host: String): Boolean {
        return ALLOWED_DOMAIN_SUFFIXES.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        } || host.contains("shinigami.") || host.contains("doujin.desu.") ||
            host.contains("nhentai.") || host.contains("komiku.") ||
            host.contains("voratoon.") || host.contains("komikcast.cc")
    }

    private fun extractHost(url: String): String? {
        return runCatching { Uri.parse(url).host?.lowercase()?.trim() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun extractHostLabel(url: String): String {
        val host = extractHost(url) ?: return "situs luar"
        return host.removePrefix("www.").take(26)
    }

    private fun rootDomain(host: String): String {
        val parts = host.split('.').filter { it.isNotBlank() }
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
    }

    private fun recordBlocked(message: String) {
        mainHandler.post {
            val prev = _snapshot.value
            _snapshot.value = prev.copy(
                blockedPopupCount = prev.blockedPopupCount + 1,
                lastBlockedMessage = message,
                lastBlockedNonce = System.nanoTime()
            )
        }
    }

    private fun updateUrlState(
        url: String,
        clearHint: Boolean,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        val prev = _snapshot.value
        val nextUrl = url.ifBlank { prev.currentUrl }
        val lower = nextUrl.lowercase()
        when {
            lower.contains("shinigami") -> lastUrlBySource[MangaSource.SHINIGAMI] = nextUrl
            lower.contains("nhentai") -> lastUrlBySource[MangaSource.NHENTAI] = nextUrl
            lower.contains("doujin") -> lastUrlBySource[MangaSource.DOUJINDESU] = nextUrl
            lower.contains("komiku") -> lastUrlBySource[MangaSource.KOMIKU] = nextUrl
            lower.contains("voratoon") || lower.contains("komikcast.cc") -> lastUrlBySource[MangaSource.VORATOON] = nextUrl
        }

        val hint = if (clearHint) "" else prev.canonicalOrApiHint
        val directTarget = UrlParser.detectTarget(nextUrl)
        val hintTarget = if (directTarget == null && hint.isNotBlank()) UrlParser.detectTarget(hint) else null
        val resolvedTarget = directTarget ?: hintTarget
        val resolvedUrl = if (directTarget != null) nextUrl else if (hintTarget != null) hint else nextUrl

        _snapshot.value = prev.copy(
            currentUrl = nextUrl,
            canonicalOrApiHint = hint,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            detectedTarget = resolvedTarget,
            detectedUrl = resolvedUrl
        )
    }

    private fun applyHint(hintUrl: String, title: String) {
        val prev = _snapshot.value
        val cleanedHint = UrlParser.clean(hintUrl)
        val directTarget = UrlParser.detectTarget(prev.currentUrl)
        val hintTarget = if (cleanedHint.isNotBlank()) UrlParser.detectTarget(cleanedHint) else null

        val bestTarget = directTarget ?: hintTarget
        val bestUrl = if (directTarget != null) {
            prev.currentUrl
        } else if (hintTarget != null) {
            cleanedHint
        } else {
            prev.currentUrl
        }

        _snapshot.value = prev.copy(
            canonicalOrApiHint = cleanedHint.ifBlank { prev.canonicalOrApiHint },
            pageTitle = title.ifBlank { prev.pageTitle },
            detectedTarget = bestTarget,
            detectedUrl = bestUrl
        )
    }

    /**
     * Extracts Voratoon series/chapter metadata directly from the already-cleared WebView DOM
     * and Next.js RSC script payload when direct OkHttp calls to api.voratoon.com are blocked by Cloudflare.
     */
    suspend fun extractVoratoonFromActiveWebView(expectedKey: String? = null): String? {
        val wv = retainedWebView ?: run {
            AppDebugLogger.warn("Browser", "Ekstraksi WebView dilewati: WebView tidak aktif/hibernasi.")
            return null
        }
        val deferred = CompletableDeferred<String?>()
        mainHandler.post {
            val currentUrl = wv.url.orEmpty()
            val lower = currentUrl.lowercase()
            if (!lower.contains("voratoon") && !lower.contains("komikcast.cc")) {
                AppDebugLogger.warn(
                    tag = "Browser",
                    message = "Ekstraksi WebView dilewati: URL aktif bukan Voratoon",
                    details = "currentUrl=$currentUrl\nexpectedKey=${expectedKey ?: "-"}"
                )
                deferred.complete(null)
                return@post
            }
            val js = """
                (function() {
                  try {
                    var url = location.href || '';
                    var meta = function(sel) {
                      var el = document.querySelector(sel);
                      return el ? (el.getAttribute('content') || el.getAttribute('src') || el.textContent || '').trim() : '';
                    };
                    var h1 = document.querySelector('h1');
                    var title = (h1 && h1.textContent ? h1.textContent.trim() : '') ||
                      meta('meta[property="og:title"]') ||
                      (document.title || '');
                    var desc = meta('meta[property="og:description"]') ||
                      meta('meta[name="description"]') || '';
                    var ogCover = meta('meta[property="og:image"]');
                    var isBadCover = function(s) {
                      if (!s) return true;
                      return /\/api\/og\b|logo|avatar|icon|bm88|slot|gacor|maxwin|depo|jpdewa|koko88|banner/i.test(s);
                    };
                    var cover = '';
                    var imgs = Array.prototype.slice.call(document.querySelectorAll('img'));
                    // 1st priority: real S3 cover bucket cvr.voratoon.me
                    for (var i = 0; i < imgs.length; i++) {
                      var s = imgs[i].currentSrc || imgs[i].src || imgs[i].getAttribute('data-src') || '';
                      if (/cvr\.voratoon\.me/i.test(s) && !isBadCover(s)) { cover = s; break; }
                    }
                    // 2nd priority: main portrait comic cover image
                    if (!cover) {
                      for (var i2 = 0; i2 < imgs.length; i2++) {
                        var im = imgs[i2];
                        var s2 = im.currentSrc || im.src || im.getAttribute('data-src') || '';
                        if (isBadCover(s2)) continue;
                        var nw = im.naturalWidth || im.clientWidth || 0;
                        var nh = im.naturalHeight || im.clientHeight || 0;
                        if (nw >= 100 && nh >= nw * 1.05) { cover = s2; break; }
                      }
                    }
                    // 3rd priority: og:image only when it is NOT the generated /api/og banner card
                    if (!cover && !isBadCover(ogCover)) {
                      cover = ogCover;
                    }

                    // Gather synopsis fallback from visible DOM paragraph if meta description is generic/empty
                    if (!desc || desc.length < 25 || /baca komik|voratoon/i.test(desc.slice(0, 25))) {
                      var pList = Array.prototype.slice.call(document.querySelectorAll('p, div[class*="synopsis"], div[class*="description"]'));
                      var bestP = '';
                      for (var j = 0; j < pList.length; j++) {
                        var txt = (pList[j].textContent || '').replace(/\s+/g, ' ').trim();
                        if (txt.length > bestP.length && txt.length >= 40 && txt.length <= 2000) {
                          if (!/slot|gacor|maxwin|depo|cookie|copyright|disclaimer/i.test(txt)) {
                            bestP = txt;
                          }
                        }
                      }
                      if (bestP) desc = bestP;
                    }

                    var bodyText = (document.body && document.body.innerText ? document.body.innerText : '').toLowerCase();
                    var status = /\b(completed|tamat|end)\b/.test(bodyText.slice(0, 2500)) ? 'completed' : 'ongoing';

                    // Collect chapter links from DOM
                    var chMap = {};
                    var anchors = Array.prototype.slice.call(document.querySelectorAll('a[href]'));
                    for (var k = 0; k < anchors.length; k++) {
                      var href = anchors[k].getAttribute('href') || '';
                      var abs = '';
                      try { abs = new URL(href, url).href; } catch (e) { continue; }
                      var m = abs.match(/\/(?:series|komik|manga)\/([^\/?#]+)\/(?:chapters?|ch|read)\/([A-Za-z0-9._-]+)/i);
                      if (!m) continue;
                      var sKey = m[1];
                      var chIdx = m[2];
                      var label = (anchors[k].textContent || '').replace(/\s+/g, ' ').trim();
                      if (!chMap[chIdx]) {
                        chMap[chIdx] = {
                          seriesKey: sKey,
                          chapterIndex: chIdx,
                          title: label || ('Chapter ' + chIdx),
                          url: abs
                        };
                      }
                    }
                    var chapters = Object.keys(chMap).map(function(key) { return chMap[key]; });

                    // Also scan Next.js RSC inline scripts for CDN chapter images and numeric series id
                    var rscText = '';
                    var scripts = document.querySelectorAll('script');
                    for (var si = 0; si < scripts.length; si++) {
                      var st = scripts[si].textContent || '';
                      if (st.indexOf('voratoon') !== -1 || st.indexOf('chapter') !== -1 || st.indexOf('__next_f') !== -1) {
                        rscText += st + '\n';
                      }
                    }
                    var imgMatches = rscText.match(/https?:\/\/cdn\.voratoon\.com\/wp-content\/img\/[^\s"'\\]+/gi) || [];
                    var imgSet = {};
                    var images = [];
                    for (var ii = 0; ii < imgMatches.length; ii++) {
                      var u = imgMatches[ii].replace(/\\u0026/g, '&');
                      if (!imgSet[u]) { imgSet[u] = true; images.push(u); }
                    }
                    var idMatch = url.match(/\/(?:series|komik|manga)\/(\d+)/i) ||
                      rscText.match(/"series_id"\s*:\s*(\d+)/i);
                    var seriesId = idMatch ? idMatch[1] : '';

                    return JSON.stringify({
                      sourceUrl: url,
                      seriesId: seriesId,
                      title: title,
                      description: desc,
                      coverUrl: cover,
                      status: status,
                      chapters: chapters,
                      images: images,
                      scriptLen: rscText.length
                    });
                  } catch (e) {
                    return JSON.stringify({ error: String(e) });
                  }
                })();
            """.trimIndent()

            wv.evaluateJavascript(js) { rawResult ->
                val decoded = runCatching {
                    if (rawResult.isNullOrBlank() || rawResult == "null") null
                    else JSONTokener(rawResult).nextValue() as? String
                }.getOrNull()
                AppDebugLogger.info(
                    tag = "Browser",
                    message = "Ekstraksi WebView Voratoon selesai",
                    details = "url=$currentUrl\nresultLen=${decoded?.length ?: 0}\nsnippet=${AppDebugLogger.compactBodySnippet(decoded, 260)}"
                )
                deferred.complete(decoded)
            }
        }
        return withTimeoutOrNull(8_000L) { deferred.await() }
    }

    /**
     * Fetches a Voratoon SSR page HTML using the active Chromium WebView's real TLS stack,
     * User-Agent, and Cloudflare clearance cookies (same-origin fetch on voratoon.co).
     */
    suspend fun fetchHtmlViaActiveWebView(targetUrl: String, timeoutMs: Long = 15_000L): Pair<Int, String>? {
        val wv = retainedWebView ?: run {
            AppDebugLogger.warn("VoratoonWV", "WebView fetch dilewati: WebView tidak aktif/hibernasi", "url=$targetUrl")
            return null
        }
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Pair<Int, String>>()
        pendingWebViewFetches[reqId] = deferred

        mainHandler.post {
            val currentUrl = wv.url.orEmpty()
            val lower = currentUrl.lowercase()
            if (!lower.contains("voratoon") && !lower.contains("komikcast.cc")) {
                pendingWebViewFetches.remove(reqId)
                AppDebugLogger.warn(
                    tag = "VoratoonWV",
                    message = "WebView fetch dilewati: origin aktif bukan Voratoon",
                    details = "currentUrl=$currentUrl\ntargetUrl=$targetUrl"
                )
                deferred.complete(-1 to "")
                return@post
            }
            val quotedUrl = JSONObject.quote(targetUrl)
            val quotedId = JSONObject.quote(reqId)
            val js = """
                (function() {
                  var id = $quotedId;
                  var url = $quotedUrl;
                  fetch(url, {
                    method: 'GET',
                    credentials: 'include',
                    headers: { 'Accept': 'text/html,application/xhtml+xml,text/x-component,*/*;q=0.8' }
                  }).then(function(res) {
                    return res.text().then(function(txt) {
                      if (window.ReaderBridge && window.ReaderBridge.onFetchResult) {
                        window.ReaderBridge.onFetchResult(id, res.status, txt || '');
                      }
                    });
                  }).catch(function(err) {
                    if (window.ReaderBridge && window.ReaderBridge.onFetchResult) {
                      window.ReaderBridge.onFetchResult(id, -2, String(err));
                    }
                  });
                })();
            """.trimIndent()
            runCatching {
                wv.evaluateJavascript(js, null)
            }.onFailure { err ->
                pendingWebViewFetches.remove(reqId)
                deferred.complete(-3 to (err.message.orEmpty()))
            }
        }

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pendingWebViewFetches.remove(reqId)
        if (result == null) {
            AppDebugLogger.warn("VoratoonWV", "Timeout fetch WebView", "url=$targetUrl")
            return null
        }
        val (status, body) = result
        val snippet = AppDebugLogger.compactBodySnippet(body, 200)
        if (status in 200..299 && body.isNotBlank()) {
            AppDebugLogger.info(
                tag = "VoratoonWV",
                message = "WebView fetch HTTP $status OK (${body.length} char)",
                details = "url=$targetUrl\nsnippet=$snippet"
            )
        } else {
            AppDebugLogger.error(
                tag = "VoratoonWV",
                message = "WebView fetch HTTP $status gagal",
                details = "url=$targetUrl\nlen=${body.length}\nsnippet=$snippet"
            )
        }
        return result
    }

    /**
     * Loads a Voratoon chapter page in a short-lived offscreen WebView reusing the shared
     * CookieManager session so Next.js executes its own `runApiCalls` Server Action and
     * renders real chapter <img> tags even when api.voratoon.com returns HTTP 403 and
     * SSR HTML omits the image list.
     */
    suspend fun renderVoratoonChapterAndExtractImages(
        chapterUrl: String,
        timeoutMs: Long = 20_000L
    ): String? {
        val resultDeferred = CompletableDeferred<String?>()
        var tempWebView: WebView? = null
        var cancelled = false
        var bestCount = 0
        var stableTicks = 0
        var pollCount = 0
        val startedAt = System.currentTimeMillis()

        fun cleanup() {
            mainHandler.post {
                tempWebView?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.removeAllViews()
                        wv.destroy()
                    }
                }
                tempWebView = null
            }
        }

        val extractJs = """
            (function() {
              try {
                var title = (document.title || '').trim();
                var bodyLow = (document.body && document.body.innerText ? document.body.innerText : '').toLowerCase().slice(0, 1000);
                var isCf = /just a moment|attention required|sorry, you have been blocked/.test(title.toLowerCase()) ||
                           /cf-chl|verify you are human|checking your browser/.test(bodyLow);
                var isBad = function(u) {
                  if (!u || !/^https?:\/\//i.test(u)) return true;
                  var l = u.toLowerCase();
                  return /\/api\/og\b|\/ads\/|\/adv\/|doubleclick|googlesyndication|favicon|\/logo|\/avatar|cvr\.voratoon\.me|bm88|slot|gacor|maxwin|depo|jpdewa|koko88|banner|promo/i.test(l);
                };

                var cdnImgs = [];
                var cdnSet = {};
                var hostCounts = {};
                var allImgs = Array.prototype.slice.call(document.querySelectorAll('img'));
                var candidateImgs = [];

                for (var i = 0; i < allImgs.length; i++) {
                  var el = allImgs[i];
                  var u = (el.currentSrc || el.getAttribute('data-src') || el.getAttribute('data-lazy-src') || el.getAttribute('src') || '').trim();
                  if (!/^https?:\/\//i.test(u)) continue;
                  try {
                    var h = new URL(u).hostname;
                    hostCounts[h] = (hostCounts[h] || 0) + 1;
                  } catch (e) {}
                  if (isBad(u)) continue;
                  if (/cdn\.voratoon\.com\/wp-content\/img\//i.test(u)) {
                    if (!cdnSet[u]) { cdnSet[u] = true; cdnImgs.push(u); }
                  } else {
                    var nw = el.naturalWidth || 0;
                    var nh = el.naturalHeight || 0;
                    var looksPage = /\/\d{1,4}\.(jpg|jpeg|png|webp|avif)/i.test(u) || (nw >= 300 && nh >= 250);
                    if (looksPage && candidateImgs.indexOf(u) === -1) {
                      candidateImgs.push(u);
                    }
                  }
                }

                // Also scan inline scripts/RSC payloads for CDN chapter URLs
                var scripts = document.querySelectorAll('script');
                for (var s = 0; s < scripts.length; s++) {
                  var st = scripts[s].textContent || '';
                  if (st.indexOf('wp-content') === -1 && st.indexOf('cdn.voratoon') === -1) continue;
                  var norm = st.replace(/\\\//g, '/').replace(/\\u0026/g, '&');
                  var m = norm.match(/https?:\/\/cdn\.voratoon\.com\/wp-content\/img\/[^\s"'<>\\]+/gi) || [];
                  for (var mi = 0; mi < m.length; mi++) {
                    var cu = m[mi];
                    if (!isBad(cu) && !cdnSet[cu]) { cdnSet[cu] = true; cdnImgs.push(cu); }
                  }
                }

                var finalImages = cdnImgs.length > 0 ? cdnImgs : candidateImgs;
                return JSON.stringify({
                  url: location.href || '',
                  title: title,
                  isCf: isCf,
                  totalImgTags: allImgs.length,
                  hostCounts: hostCounts,
                  cdnCount: cdnImgs.length,
                  candidateCount: candidateImgs.length,
                  images: finalImages
                });
              } catch (e) {
                return JSON.stringify({ error: String(e), images: [] });
              }
            })();
        """.trimIndent()

        mainHandler.post {
            try {
                val wv = WebView(applicationContext).apply {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.loadsImagesAutomatically = false // Don't waste bandwidth downloading images twice!
                    settings.blockNetworkImage = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    if (voratoonUserAgent.isNotBlank()) {
                        settings.userAgentString = voratoonUserAgent
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString().orEmpty()
                            return !isAllowedNavigationHost(reqUrl)
                        }
                    }
                }
                tempWebView = wv
                AppDebugLogger.info("VoratoonWV", "Membuka renderer chapter offscreen", "url=$chapterUrl")
                wv.loadUrl(chapterUrl)

                val pollRunnable = object : Runnable {
                    override fun run() {
                        if (cancelled || resultDeferred.isCompleted) return
                        pollCount++
                        val elapsed = System.currentTimeMillis() - startedAt
                        val wvNow = tempWebView ?: run {
                            resultDeferred.complete(null)
                            return
                        }
                        wvNow.evaluateJavascript(extractJs) { raw ->
                            if (cancelled || resultDeferred.isCompleted) return@evaluateJavascript
                            val decoded = runCatching {
                                if (raw.isNullOrBlank() || raw == "null") null
                                else JSONTokener(raw).nextValue() as? String
                            }.getOrNull()
                            val obj = decoded?.let { runCatching { JSONObject(it) }.getOrNull() }
                            val count = obj?.optJSONArray("images")?.length() ?: 0
                            val isCf = obj?.optBoolean("isCf", false) == true

                            if (count > 0) {
                                if (count == bestCount) {
                                    stableTicks++
                                } else {
                                    bestCount = count
                                    stableTicks = 0
                                }
                                // Wait for lazy/streaming list to stabilize for ~1.2s (or finish near timeout)
                                if (stableTicks >= 2 || elapsed >= timeoutMs - 2_000L) {
                                    AppDebugLogger.info(
                                        tag = "VoratoonWV",
                                        message = "Renderer WebView berhasil: $count gambar (${elapsed}ms)",
                                        details = "url=$chapterUrl\nhosts=${obj?.optJSONObject("hostCounts")}\ncdnCount=${obj?.optInt("cdnCount")} | candCount=${obj?.optInt("candidateCount")}"
                                    )
                                    resultDeferred.complete(decoded)
                                    return@evaluateJavascript
                                }
                            } else if (isCf && elapsed >= 6_000L) {
                                AppDebugLogger.error(
                                    tag = "VoratoonWV",
                                    message = "Renderer WebView terkena Cloudflare challenge",
                                    details = "url=$chapterUrl\ntitle=${obj?.optString("title")}"
                                )
                                resultDeferred.complete(decoded)
                                return@evaluateJavascript
                            }

                            if (elapsed >= timeoutMs) {
                                AppDebugLogger.warn(
                                    tag = "VoratoonWV",
                                    message = "Renderer WebView timeout (0 gambar cocok)",
                                    details = "url=$chapterUrl\npolls=$pollCount\nimgTags=${obj?.optInt("totalImgTags")}\nhosts=${obj?.optJSONObject("hostCounts")}\ntitle=${obj?.optString("title")}"
                                )
                                resultDeferred.complete(decoded)
                                return@evaluateJavascript
                            }
                            mainHandler.postDelayed(this, 600L)
                        }
                    }
                }
                mainHandler.postDelayed(pollRunnable, 900L)
            } catch (e: Exception) {
                AppDebugLogger.error("VoratoonWV", "Gagal membuat renderer WebView: ${e.message}", "url=$chapterUrl")
                resultDeferred.complete(null)
            }
        }

        return try {
            withTimeoutOrNull(timeoutMs + 2_000L) { resultDeferred.await() }
        } finally {
            cancelled = true
            cleanup()
        }
    }

    private fun pushShieldStateToJs(view: WebView) {
        val flag = if (shieldEnabled) "true" else "false"
        runCatching {
            view.evaluateJavascript(
                "window.__readerShieldEnabled = $flag; if ($flag && window.__readerCleanFloatingAds) window.__readerCleanFloatingAds();",
                null
            )
        }
    }

    private fun injectDetectionAndShieldObserver(view: WebView?) {
        view ?: return
        val flag = if (shieldEnabled) "true" else "false"
        runCatching {
            view.evaluateJavascript("window.__readerShieldEnabled = $flag;\n$SPA_AND_SHIELD_JS", null)
        }
    }

    private inner class ReaderUrlBridge {
        @JavascriptInterface
        fun onUrlChanged(url: String?, title: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post {
                val wv = retainedWebView
                updateUrlState(
                    url = url,
                    clearHint = url != _snapshot.value.currentUrl,
                    canGoBack = wv?.canGoBack() == true,
                    canGoForward = wv?.canGoForward() == true
                )
                if (!title.isNullOrBlank()) {
                    _snapshot.value = _snapshot.value.copy(pageTitle = title)
                }
            }
        }

        @JavascriptInterface
        fun onMetaHint(hintUrl: String?, title: String?) {
            if (hintUrl.isNullOrBlank() && title.isNullOrBlank()) return
            mainHandler.post {
                applyHint(hintUrl.orEmpty(), title.orEmpty())
            }
        }

        @JavascriptInterface
        fun onAdBlocked(reason: String?) {
            recordBlocked(reason?.takeIf { it.isNotBlank() } ?: "Iklan popup diblokir")
        }

        @JavascriptInterface
        fun onFetchResult(reqId: String?, status: Int, body: String?) {
            if (reqId.isNullOrBlank()) return
            pendingWebViewFetches.remove(reqId)?.complete(status to body.orEmpty())
        }
    }

    companion object {
        const val DEFAULT_HOME_URL = "https://s2.shinigami.mx/"
        private const val BRIDGE_NAME = "ReaderBridge"

        private val ALLOWED_HOST_MARKERS = listOf(
            "shinigami",
            "nhentai",
            "doujin.desu",
            "doujindesu",
            "komiku",
            "voratoon",
            "komikcast.cc",
            "mangaku.top",
            "cloudflare",
            "hcaptcha",
            "recaptcha",
            "gstatic.com"
        )

        private val ALLOWED_DOMAIN_SUFFIXES = listOf(
            "shinigami.mx",
            "shinigami.to",
            "shinigami.asia",
            "shinigami.io",
            "shinigami.gg",
            "nhentai.net",
            "nhentai.xxx",
            "nhentai.to",
            "doujin.desu.xxx",
            "doujindesu.tv",
            "doujindesu.xxx",
            "desu.xxx",
            "komiku.org",
            "komiku.to",
            "komiku.id",
            "voratoon.co",
            "voratoon.com",
            "voratoon.me",
            "komikcast.cc",
            "mangaku.top",
            "cloudflare.com",
            "challenges.cloudflare.com",
            "hcaptcha.com",
            "recaptcha.net",
            "google.com",
            "gstatic.com"
        )

        /**
         * Combined lightweight observer:
         * 1) SPA History API + canonical/og:url + read-only doujin.desu API URL detection
         * 2) Surgical popup/redirect/clickjack/floating-ad shield
         *    - Kills window.open popups to external domains
         *    - Kills invisible full-screen clickjack overlays
         *    - Hides floating/sticky third-party ad popups (position: fixed/sticky with external links/iframes)
         *    - Intentionally LEAVES normal inline/embedded web UI banner ads untouched!
         *    - Intentionally PRESERVES headers, navbars, age verification dialogs, and CAPTCHA widgets!
         */
        private val SPA_AND_SHIELD_JS = """
            (function() {
              try {
                var getRoot = function(host) {
                  var h = (host || '').toLowerCase().replace(/^www\./, '');
                  var parts = h.split('.').filter(Boolean);
                  return parts.length >= 2 ? parts.slice(-2).join('.') : h;
                };

                var isSafeHost = function(urlStr) {
                  if (!urlStr) return false;
                  try {
                    var u = new URL(urlStr, location.href);
                    if (u.protocol !== 'http:' && u.protocol !== 'https:') return false;
                    var h = (u.hostname || '').toLowerCase();
                    if (!h) return true;
                    var curRoot = getRoot(location.hostname);
                    var targetRoot = getRoot(h);
                    if (curRoot && curRoot === targetRoot) return true;
                    var allow = [
                      'shinigami.mx', 'shinigami.to', 'shinigami.asia', 'shinigami.io',
                      'nhentai.net', 'nhentai.xxx', 'nhentai.to',
                      'doujin.desu.xxx', 'desu.xxx', 'doujindesu.tv', 'doujindesu.xxx',
                      'komiku.org', 'komiku.to', 'komiku.id', 'mangaku.top',
                      'voratoon.co', 'voratoon.com', 'voratoon.me', 'komikcast.cc',
                      'cloudflare.com', 'hcaptcha.com', 'recaptcha.net', 'google.com', 'gstatic.com'
                    ];
                    for (var i = 0; i < allow.length; i++) {
                      if (h === allow[i] || h.endsWith('.' + allow[i])) return true;
                    }
                    return false;
                  } catch (e) {
                    return false;
                  }
                };

                var hasProtectedContext = function(el) {
                  if (!el) return true;
                  var tag = (el.tagName || '').toLowerCase();
                  if (tag === 'header' || tag === 'nav' || tag === 'footer' || tag === 'html' || tag === 'body') return true;
                  if (el.closest && el.closest('header, nav, footer')) return true;
                  var text = ((el.innerText || '') + ' ' + (el.id || '') + ' ' + (el.className || '')).toLowerCase();
                  if (/(age|18\+|verify|verif|captcha|turnstile|cloudflare|login|signin|sign-in|chapter|cookie|consent|search)/.test(text)) {
                    // Only protect if it does NOT look like a known ad network container
                    if (!/(exoclick|popads|popcash|juicyads|trafficjunky|propeller|adsterra|clickadu|monetag|popunder)/.test(text)) {
                      return true;
                    }
                  }
                  return false;
                };

                var hideFloatingAdEl = function(el, reason) {
                  if (!el || el.getAttribute('data-reader-ad-hidden') === '1') return;
                  el.setAttribute('data-reader-ad-hidden', '1');
                  el.style.setProperty('display', 'none', 'important');
                  el.style.setProperty('visibility', 'hidden', 'important');
                  el.style.setProperty('pointer-events', 'none', 'important');
                  if (window.ReaderBridge && reason) {
                    window.ReaderBridge.onAdBlocked(reason);
                  }
                };

                var adNetPattern = /(popads|popcash|popunder|exoclick|juicyads|trafficjunky|propellerads|hilltopads|adsterra|clickadu|monetag|floating[-_]?ad|sticky[-_]?ad|corner[-_]?ad|vignette|interstitial[-_]?ad|push[-_]?ad)/i;

                var cleanFloatingAds = function() {
                  if (window.__readerShieldEnabled === false) return;
                  try {
                    var vw = window.innerWidth || document.documentElement.clientWidth || 360;
                    var vh = window.innerHeight || document.documentElement.clientHeight || 640;
                    var nodes = document.querySelectorAll('div, section, aside, a, iframe');
                    for (var i = 0; i < nodes.length; i++) {
                      var el = nodes[i];
                      if (!el || el.getAttribute('data-reader-ad-hidden') === '1') continue;
                      var cs = window.getComputedStyle(el);
                      if (!cs) continue;
                      var pos = cs.position;
                      // Leave normal inline / static / relative UI banners completely untouched!
                      if (pos !== 'fixed' && pos !== 'sticky' && pos !== 'absolute') continue;

                      var z = parseInt(cs.zIndex, 10) || 0;
                      var rect = el.getBoundingClientRect();
                      if (rect.width < 20 || rect.height < 20) continue;

                      // 1. Invisible full-screen clickjack trap (tap anywhere to bounce to ad site)
                      var isLarge = rect.width >= vw * 0.55 && rect.height >= vh * 0.55;
                      var op = parseFloat(cs.opacity);
                      var bg = (cs.backgroundColor || '').toLowerCase();
                      var isInvisible = (!isNaN(op) && op <= 0.15) ||
                        ((bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)') && (el.innerText || '').trim().length === 0 && !el.querySelector('img, video, input, button, form'));
                      if (isLarge && z >= 900 && isInvisible && !hasProtectedContext(el)) {
                        hideFloatingAdEl(el, 'Overlay iklan tak terlihat diblokir');
                        continue;
                      }

                      // Only inspect fixed/sticky floating elements for floating ads (never inline/page-flow banners)
                      if (pos !== 'fixed' && pos !== 'sticky') continue;
                      if (hasProtectedContext(el)) continue;

                      var idClass = ((el.id || '') + ' ' + (el.className || ''));
                      var isKnownAdClass = adNetPattern.test(idClass);

                      // Check if this floating element carries an external ad link or external iframe
                      var hasExternalTarget = false;
                      if (el.tagName === 'A' && el.href && !isSafeHost(el.href)) {
                        hasExternalTarget = true;
                      } else if (el.tagName === 'IFRAME' && el.src && !isSafeHost(el.src)) {
                        hasExternalTarget = true;
                      } else {
                        var innerIframe = el.querySelector && el.querySelector('iframe[src]');
                        if (innerIframe && innerIframe.src && !isSafeHost(innerIframe.src)) {
                          hasExternalTarget = true;
                        }
                        var innerLink = el.querySelector && el.querySelector('a[href]');
                        if (innerLink && innerLink.href && !isSafeHost(innerLink.href)) {
                          hasExternalTarget = true;
                        }
                      }

                      if ((isKnownAdClass && (z >= 10 || hasExternalTarget)) || (hasExternalTarget && z >= 50)) {
                        hideFloatingAdEl(el, 'Iklan melayang diblokir');
                      }
                    }
                  } catch (e) {}
                };

                window.__readerCleanFloatingAds = cleanFloatingAds;

                var emitMeta = function() {
                  try {
                    var c = document.querySelector('link[rel="canonical"]');
                    var og = document.querySelector('meta[property="og:url"]');
                    var ogTitle = document.querySelector('meta[property="og:title"]');
                    var hint = (og && og.content) || (c && c.href) || '';
                    var title = (ogTitle && ogTitle.content) || document.title || '';
                    if (window.ReaderBridge) {
                      if (hint || title) window.ReaderBridge.onMetaHint(hint, title);
                      window.ReaderBridge.onUrlChanged(location.href, document.title || '');
                    }
                  } catch (e) {}
                };

                if (!window.__readerObserverInstalled) {
                  window.__readerObserverInstalled = true;

                  // Intercept window.open popups/popunders cleanly
                  var origOpen = window.open;
                  window.open = function(url) {
                    if (window.__readerShieldEnabled === false) {
                      return origOpen ? origOpen.apply(this, arguments) : null;
                    }
                    var target = typeof url === 'string' ? url : '';
                    if (target && isSafeHost(target)) {
                      location.href = target;
                      return window;
                    }
                    if (window.ReaderBridge) {
                      window.ReaderBridge.onAdBlocked('Popup iklan diblokir');
                    }
                    return null;
                  };

                  // Block target="_blank" or fixed-overlay clicks bouncing to external ad domains
                  document.addEventListener('click', function(ev) {
                    if (window.__readerShieldEnabled === false) return;
                    var t = ev.target;
                    var anchor = t && t.closest ? t.closest('a[href]') : null;
                    if (!anchor) return;
                    var href = anchor.getAttribute('href') || '';
                    if (!href || href.charAt(0) === '#' || /^javascript:/i.test(href)) return;
                    if (isSafeHost(href)) return;

                    var isBlank = (anchor.getAttribute('target') || '').toLowerCase() === '_blank';
                    var cs = window.getComputedStyle(anchor);
                    var isOverlayLink = cs && (cs.position === 'fixed' || (cs.position === 'absolute' && (parseInt(cs.zIndex, 10) || 0) >= 500));
                    if (isBlank || isOverlayLink) {
                      ev.preventDefault();
                      ev.stopPropagation();
                      if (window.ReaderBridge) {
                        var h = '';
                        try { h = new URL(href, location.href).hostname.replace(/^www\./, ''); } catch (e) {}
                        window.ReaderBridge.onAdBlocked(h ? ('Popup ke ' + h + ' diblokir') : 'Popup iklan diblokir');
                      }
                    }
                  }, true);

                  var notify = function() {
                    setTimeout(function() {
                      emitMeta();
                      cleanFloatingAds();
                    }, 120);
                  };
                  var origPush = history.pushState;
                  history.pushState = function() {
                    var r = origPush.apply(this, arguments);
                    notify();
                    return r;
                  };
                  var origReplace = history.replaceState;
                  history.replaceState = function() {
                    var r = origReplace.apply(this, arguments);
                    notify();
                    return r;
                  };
                  window.addEventListener('popstate', notify);
                  window.addEventListener('hashchange', notify);

                  var host = (location.hostname || '').toLowerCase();
                  if (host.indexOf('doujin') !== -1 && window.fetch) {
                    var origFetch = window.fetch;
                    window.fetch = function(input) {
                      try {
                        var u = typeof input === 'string' ? input : (input && input.url) || '';
                        if (u.indexOf('/api/manga/') !== -1 || u.indexOf('/api/chapters/') !== -1) {
                          if (window.ReaderBridge) window.ReaderBridge.onMetaHint(u, document.title || '');
                        }
                      } catch (e) {}
                      return origFetch.apply(this, arguments);
                    };
                  }

                  // Debounced observer to catch dynamically injected floating/clickjack ads
                  var cleanTimer = null;
                  var mo = new MutationObserver(function() {
                    if (cleanTimer) return;
                    cleanTimer = setTimeout(function() {
                      cleanTimer = null;
                      cleanFloatingAds();
                    }, 350);
                  });
                  if (document.documentElement) {
                    mo.observe(document.documentElement, { childList: true, subtree: true });
                  }
                }

                emitMeta();
                cleanFloatingAds();
                setTimeout(cleanFloatingAds, 700);
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
