package com.orcamobile.feature.discover

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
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
) {
    val view: WebView = WebView(context)
    private val main = Handler(Looper.getMainLooper())

    /** Files the page is handing over, by the token the app gave it. */
    private val incoming = ConcurrentHashMap<String, Incoming>()

    /** Answers the page is fetching for the app, by token. */
    private val answers = ConcurrentHashMap<String, (Result<String>) -> Unit>()

    private class Incoming(val name: String) {
        val bytes = ByteArrayOutputStream()
        var disposition: String? = null
    }

    init {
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
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = route(request.url)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = onPage(0, view.canGoBack(), url)

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onPage(view.progress, view.canGoBack(), url)
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onPage(newProgress, view.canGoBack(), view.url)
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
    }
}
