package com.orcamobile.feature.discover

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.orcamobile.core.domain.discover.ModelDownload
import com.orcamobile.core.domain.discover.ModelFiles
import com.orcamobile.core.domain.discover.ModelLinks
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * A model site in a WebView, the site itself with the user's own sign-in. What
 * it downloads, and its "Open in OrcaSlicer / PrusaSlicer / Bambu Studio"
 * links, go to [onIntent] instead of leaving the app; other apps' links open
 * in those apps.
 */
@SuppressLint("SetJavaScriptEnabled")
class SiteBrowser(
    context: Context,
    private val onIntent: (DiscoverIntent) -> Unit,
    private val onPage: (progress: Int, canGoBack: Boolean, url: String?) -> Unit,
    /** The site's cookie question is up but can't be seen: [answerConsent] answers it. */
    private val onConsentStuck: () -> Unit = {},
) {
    val view: WebView = WebView(context)
    private val main = Handler(Looper.getMainLooper())

    /** Files the page is handing over, by the token the app gave it. */
    private val incoming = ConcurrentHashMap<String, Incoming>()

    /** Answers the page is fetching for the app, by token. */
    private val answers = ConcurrentHashMap<String, (Result<String>) -> Unit>()

    /** What happened on the page lately, for [report]: loads, links, errors, console messages. */
    private val events = ArrayDeque<String>()

    private fun note(text: String) = synchronized(events) {
        events.addLast("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())} $text".take(400))
        while (events.size > MAX_EVENTS) events.removeFirst()
    }

    private class Incoming(val name: String) {
        val bytes = ByteArrayOutputStream()
        var disposition: String? = null
    }

    init {
        // Test builds: the pages can be inspected from a computer (chrome://inspect).
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // Links that open new tabs, and windows a script opens after a
            // click (the sites' downloads), load here: blocked, nothing happens.
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // Sign-in flows across the sites' account domains.
            setAcceptThirdPartyCookies(view, true)
        }
        view.addJavascriptInterface(Bridge(), BRIDGE)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val handled = route(request.url)
                if (handled) note("link handled by the app: ${request.url}")
                return handled
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                note("page started: $url")
                onPage(0, view.canGoBack(), url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                note("page finished: $url")
                view.evaluateJavascript(TAP_PROBE, null)
                // The consent box comes a moment after the page.
                for (delay in CONSENT_CHECKS) main.postDelayed(::checkConsent, delay)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                note("load error ${error.errorCode} ${error.description}${if (request.isForMainFrame) " (page)" else ""}: ${request.url}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame || response.statusCode >= 400) note("HTTP ${response.statusCode}${if (request.isForMainFrame) " (page)" else ""}: ${request.url}")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                note("page process ended (crashed: ${detail.didCrash()})")
                return false
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onPage(view.progress, view.canGoBack(), url)
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onPage(newProgress, view.canGoBack(), view.url)

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR || message.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                    note("console ${message.messageLevel().name.lowercase()}: ${message.message()} (${message.sourceId()?.substringAfterLast('/')}:${message.lineNumber()})")
                }
                return false
            }
        }
        view.setDownloadListener { url, userAgent, disposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                fetchInPage(url, URLUtil.guessFileName(url, disposition, mimeType))
            } else {
                onIntent(DiscoverIntent.Download(session(url, disposition, userAgent)))
            }
        }
    }

    /**
     * Loads [home], or the history in [saved], once the browser is on screen: a
     * page laid out at no size (loaded before it was shown) can place its
     * dialogs and menus where they can't be seen or touched.
     */
    fun start(home: String, saved: Bundle?) {
        view.post {
            if (saved == null || view.restoreState(saved) == null) view.loadUrl(home)
        }
    }

    /** Whether the page handles [uri] (false) or the app does (true). */
    private fun route(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when {
            scheme == "http" || scheme == "https" -> false
            scheme in ModelLinks.SCHEMES -> {
                val file = ModelLinks.fileUrl(uri.toString())
                onIntent(if (file == null) DiscoverIntent.UnreadableLink else DiscoverIntent.Download(session(file, null, null)))
                true
            }
            scheme == "intent" -> {
                // Chrome's intent: links: their fallback page here, else the app they name.
                val intent = runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull()
                val fallback = intent?.getStringExtra("browser_fallback_url")
                if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                    view.loadUrl(fallback)
                } else if (intent != null) {
                    launch(Intent(Intent.ACTION_VIEW, intent.data ?: return true))
                }
                true
            }
            else -> {
                launch(Intent(Intent.ACTION_VIEW, uri))
                true
            }
        }
    }

    private fun launch(intent: Intent) {
        try {
            view.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    /** A download from [url] with this browser's session. */
    fun session(url: String, disposition: String?, userAgent: String?) = ModelDownload(
        url = url,
        cookies = CookieManager.getInstance().getCookie(url),
        userAgent = userAgent ?: view.settings.userAgentString,
        referer = view.url,
        disposition = disposition,
    )

    /**
     * Has the page fetch [url] (a blob, or a file behind the site's browser
     * check) and hand the bytes over in pieces. A token the app makes up names
     * the transfer, so a page can't hand over files unasked.
     */
    fun fetchInPage(url: String, name: String) {
        val token = UUID.randomUUID().toString()
        incoming[token] = Incoming(name)
        val script = """
            (async function(url, token) {
              try {
                const response = await fetch(url, { credentials: 'include' });
                if (!response.ok) throw new Error('The site answered ' + response.status);
                $BRIDGE.begin(token, response.headers.get('Content-Disposition') || '');
                const bytes = new Uint8Array(await response.arrayBuffer());
                const step = 3 * 262144;
                for (let i = 0; i < bytes.length; i += step) {
                  const part = bytes.subarray(i, Math.min(i + step, bytes.length));
                  let text = '';
                  for (let j = 0; j < part.length; j += 8192) text += String.fromCharCode.apply(null, part.subarray(j, j + 8192));
                  $BRIDGE.chunk(token, btoa(text));
                }
                $BRIDGE.end(token);
              } catch (e) {
                $BRIDGE.fail(token, String(e && e.message || e));
              }
            })(${JSONObject.quote(url)}, ${JSONObject.quote(token)});
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

    /** Has the page fetch [url] as text, signed in (the site's own API), and answers [onResult] on the main thread. */
    fun fetchText(url: String, onResult: (Result<String>) -> Unit) {
        val token = UUID.randomUUID().toString()
        answers[token] = onResult
        val script = """
            (async function(url, token) {
              try {
                const response = await fetch(url, { credentials: 'include', headers: { 'Accept': 'application/json' } });
                const text = await response.text();
                if (!response.ok) throw new Error('The site answered ' + response.status + (text ? ': ' + text.slice(0, 200) : ''));
                $BRIDGE.answer(token, text);
              } catch (e) {
                $BRIDGE.unanswered(token, String(e && e.message || e));
              }
            })(${JSONObject.quote(url)}, ${JSONObject.quote(token)});
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

    /**
     * Whether a CookieYes consent question (Printables uses it) has darkened the
     * page, taking every tap, while its box can't be seen: in the app it can
     * come out with no height, leaving the page unusable.
     */
    private fun checkConsent() {
        view.evaluateJavascript(CONSENT_CHECK) { result ->
            if (result == "\"stuck\"") {
                note("cookie question covering the page, its box not showing")
                onConsentStuck()
            }
        }
    }

    /**
     * Answers the site's cookie question as the user chose, by pressing the
     * box's own button ([accept]: accept all, else reject the non-essential);
     * if the box has no buttons, its covering layer is taken away.
     */
    fun answerConsent(accept: Boolean) {
        view.evaluateJavascript("(${CONSENT_ANSWER})(${accept});") { result -> note("cookie question answered (${if (accept) "accept" else "reject"}): $result") }
    }

    /**
     * What's wrong with the page, as text to send: what the app saw happen, and
     * (if the page's script answers within a few seconds) what lies under the
     * finger, what covers the screen, and whether taps reach the page.
     */
    fun report(onReport: (String) -> Unit) {
        val native = buildString {
            appendLine("Page: ${view.url}")
            appendLine("Title: ${view.title}")
            appendLine("Progress: ${view.progress}%, size ${view.width}x${view.height}px, visible ${view.visibility == android.view.View.VISIBLE}, attached ${view.isAttachedToWindow}")
            appendLine("WebView: ${view.settings.userAgentString}")
            appendLine()
            appendLine("Recent events:")
            synchronized(events) { events.forEach { appendLine("  $it") } }
        }
        var done = false
        val finish = { page: String ->
            if (!done) {
                done = true
                onReport("$native\nPage script:\n$page")
            }
        }
        main.postDelayed({ finish("did not answer within 4 s: the page's script is busy or stuck") }, 4_000)
        view.evaluateJavascript(REPORT_SCRIPT) { result ->
            val text = runCatching { org.json.JSONTokener(result).nextValue() as? String }.getOrNull() ?: result
            finish(text ?: "no answer")
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun answer(token: String, text: String) {
            val onResult = answers.remove(token) ?: return
            main.post { onResult(Result.success(text)) }
        }

        @JavascriptInterface
        fun unanswered(token: String, message: String) {
            val onResult = answers.remove(token) ?: return
            main.post { onResult(Result.failure(Exception(message))) }
        }

        @JavascriptInterface
        fun begin(token: String, disposition: String) {
            incoming[token]?.disposition = disposition.ifBlank { null }
        }

        @JavascriptInterface
        fun chunk(token: String, base64: String) {
            val file = incoming[token] ?: return
            if (file.bytes.size() > MAX_PAGE_BYTES) return fail(token, "The file is too large to take from the page")
            file.bytes.write(Base64.decode(base64, Base64.DEFAULT))
        }

        @JavascriptInterface
        fun end(token: String) {
            val file = incoming.remove(token) ?: return
            val name = ModelFiles.nameFromDisposition(file.disposition) ?: file.name
            val bytes = file.bytes.toByteArray()
            main.post { onIntent(DiscoverIntent.PageFetched(name, bytes)) }
        }

        @JavascriptInterface
        fun fail(token: String, message: String) {
            incoming.remove(token) ?: return
            main.post { onIntent(DiscoverIntent.PageFetchFailed(message)) }
        }
    }

    private companion object {
        const val BRIDGE = "OrcaFiles"
        const val MAX_PAGE_BYTES = 512L * 1024 * 1024
        const val MAX_EVENTS = 60
        val CONSENT_CHECKS = listOf(1_500L, 4_000L, 9_000L)

        /** "stuck" when CookieYes's overlay covers the page and its box shows no buttons to answer it. */
        val CONSENT_CHECK = """
            (function() {
              const overlay = document.querySelector('.cky-overlay');
              if (!overlay) return 'none';
              const o = getComputedStyle(overlay), r = overlay.getBoundingClientRect();
              if (o.display === 'none' || o.visibility === 'hidden' || r.width < innerWidth / 2 || r.height < innerHeight / 2) return 'none';
              const seen = e => { if (!e) return false; const b = e.getBoundingClientRect(), s = getComputedStyle(e);
                return b.width > 20 && b.height > 10 && s.visibility !== 'hidden' && s.display !== 'none' && b.bottom > 0 && b.top < innerHeight; };
              const buttons = [...document.querySelectorAll('.cky-consent-container button, .cky-consent-container .cky-btn')];
              return buttons.some(seen) ? 'shown' : 'stuck';
            })();
        """.trimIndent()

        /** Presses CookieYes's accept or reject button, or takes the covering layer away if there is none. */
        val CONSENT_ANSWER = """
            function(accept) {
              const button = document.querySelector(accept ? '.cky-btn-accept' : '.cky-btn-reject');
              if (button) { button.click(); return 'pressed'; }
              document.querySelectorAll('.cky-overlay').forEach(e => e.remove());
              const box = document.querySelector('.cky-consent-container');
              if (box) box.style.display = 'none';
              return 'overlay removed';
            }
        """.trimIndent()

        /** Counts the taps that reach the page, and where they land. */
        val TAP_PROBE = """
            (function() {
              if (window.__orcaTaps) return;
              const taps = window.__orcaTaps = { down: 0, up: 0, click: 0, last: '' };
              const name = e => e ? e.tagName.toLowerCase() + (e.id ? '#' + e.id : '') + (typeof e.className === 'string' && e.className.trim() ? '.' + e.className.trim().split(/\s+/).slice(0, 3).join('.') : '') : 'none';
              addEventListener('pointerdown', e => { taps.down++; taps.last = name(e.target); }, true);
              addEventListener('pointerup', () => taps.up++, true);
              addEventListener('click', () => taps.click++, true);
            })();
        """.trimIndent()

        /** What lies under the finger and covers the screen, as text. */
        val REPORT_SCRIPT = """
            (function() {
              const w = innerWidth, h = innerHeight;
              const name = e => e ? e.tagName.toLowerCase() + (e.id ? '#' + e.id : '') + (typeof e.className === 'string' && e.className.trim() ? '.' + e.className.trim().split(/\s+/).slice(0, 3).join('.') : '') : 'none';
              const describe = e => {
                if (!e) return 'none';
                const s = getComputedStyle(e), r = e.getBoundingClientRect();
                return name(e) + ' [' + Math.round(r.left) + ',' + Math.round(r.top) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + '] ' +
                  s.position + ' z=' + s.zIndex + ' opacity=' + s.opacity + ' pointer-events=' + s.pointerEvents + ' visibility=' + s.visibility;
              };
              const lines = [];
              lines.push('viewport ' + w + 'x' + h + ' dpr ' + devicePixelRatio + (window.visualViewport ? ' visual ' + Math.round(visualViewport.width) + 'x' + Math.round(visualViewport.height) + ' scale ' + visualViewport.scale : ''));
              lines.push('ready ' + document.readyState + ', body overflow ' + getComputedStyle(document.body).overflow + ', html pointer-events ' + getComputedStyle(document.documentElement).pointerEvents);
              const t = window.__orcaTaps;
              lines.push(t ? 'taps reaching the page: down ' + t.down + ', up ' + t.up + ', click ' + t.click + ', last on ' + t.last : 'tap counter not installed');
              [[0.5, 0.5, 'middle'], [0.5, 0.15, 'top'], [0.92, 0.04, 'top right'], [0.5, 0.9, 'bottom']].forEach(p => {
                let e = document.elementFromPoint(w * p[0], h * p[1]);
                const chain = [];
                for (let i = 0; i < 3 && e; i++, e = e.parentElement) chain.push(describe(e));
                lines.push('under ' + p[2] + ': ' + chain.join('  <  '));
              });
              const covers = [];
              document.querySelectorAll('body *').forEach(e => {
                if (covers.length >= 8) return;
                const s = getComputedStyle(e);
                if (s.position !== 'fixed' && s.position !== 'absolute') return;
                if (s.display === 'none' || s.visibility === 'hidden') return;
                const r = e.getBoundingClientRect();
                if (r.width >= w * 0.8 && r.height >= h * 0.5) covers.push(describe(e));
              });
              lines.push('covering most of the screen: ' + (covers.length ? '\n  ' + covers.join('\n  ') : 'nothing'));
              const dialogs = document.querySelectorAll('[role=dialog], dialog[open], [aria-modal=true]');
              lines.push('dialogs: ' + dialogs.length + (dialogs.length ? ' (' + [...dialogs].slice(0, 3).map(describe).join('; ') + ')' : ''));
              return lines.join('\n');
            })();
        """.trimIndent()
    }
}
