package com.aegis.browser.engine

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.HttpAuthHandler
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/**
 * The kernel's request interceptor and injection driver.
 *
 * Responsibilities:
 *  * serve `chrome-extension://` resources from the extension host,
 *  * drop ad/tracker/DNR requests, incrementing the owning tab's counter,
 *  * inject extension content scripts and CSS at the three MV3 phases,
 *  * inject the fingerprint script as a fallback when the WebView build lacks
 *    `DOCUMENT_START_SCRIPT`,
 *  * record visits and keep the owning tab's state in sync with the engine.
 *
 * Callbacks arrive on the WebView thread, never the UI thread, so every field
 * reachable from more than one call site is `@Volatile` or atomic.
 */
class AegisWebViewClient(
    private val hooks: KernelHooks = NoOpKernelHooks,
    private val tabId: String? = null,
    private val tabManager: TabManager? = null,
) : WebViewClient() {

    @Volatile
    private var pageHost: String = ""

    @Volatile
    private var lastPageUrl: String = ""

    private val localBlockedCount = AtomicInteger(0)

    // ------------------------------------------------------- request intercept

    /**
     * Serves extension resources, or returns a synthetic `204 No Content` for
     * requests the ad/tracker layer drops.
     *
     * Main-frame loads are never blocked: that would strand the tab on the
     * previous document with no error surface at all.
     */
    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val url = runCatching { request.url?.toString() }.getOrNull() ?: return null

        if (url.startsWith(CHROME_EXTENSION_PREFIX)) {
            return runCatching { hooks.interceptExtensionResource(url) }.getOrNull()
        }

        if (request.isForMainFrame) return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val host = if (pageHost.isNotBlank()) pageHost else hostOf(safeCurrentUrl(view))
        val blocked = runCatching { hooks.shouldBlockRequest(url, host) }.getOrDefault(false)
        if (!blocked) return null

        recordBlocked()
        return emptyNoContentResponse()
    }

    // ------------------------------------------------------------- page events

    /**
     * Starts a navigation: resets the tab to its loading state, detects
     * installable store pages, and injects everything that must exist before the
     * document's own scripts run.
     */
    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        val target = url ?: safeCurrentUrl(view)
        lastPageUrl = target
        pageHost = hostOf(target)

        val id = tabId
        if (id != null) {
            tabManager?.updateTab(id) { tab ->
                tab.copy(
                    url = target,
                    isLoading = true,
                    progress = 0,
                    isSecure = isSecureUrl(target),
                    detectedStoreExtension = detectStoreExtension(target),
                )
            }
        }

        injectFingerprintFallback(view)
        injectExtensionScripts(view, target, ScriptRunAt.DOCUMENT_START)
    }

    /**
     * Completes a navigation: settles tab state, injects the trailing script
     * phases plus CSS, applies the force-dark fallback, and records the visit.
     */
    override fun onPageFinished(view: WebView, url: String?) {
        val target = url ?: safeCurrentUrl(view)
        lastPageUrl = target
        pageHost = hostOf(target)

        val resolvedTitle = runCatching { view.title }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: target

        val id = tabId
        if (id != null) {
            tabManager?.updateTab(id) { tab ->
                tab.copy(
                    url = target,
                    title = resolvedTitle,
                    isLoading = false,
                    progress = 100,
                    canGoBack = runCatching { view.canGoBack() }.getOrDefault(false),
                    canGoForward = runCatching { view.canGoForward() }.getOrDefault(false),
                    isSecure = isSecureUrl(target),
                    detectedStoreExtension = detectStoreExtension(target),
                )
            }
        }

        injectExtensionScripts(view, target, ScriptRunAt.DOCUMENT_END)
        injectExtensionScripts(view, target, ScriptRunAt.DOCUMENT_IDLE)
        injectCosmeticCss(view)
        injectForceDarkFallback(view)

        recordVisit(
            title = resolvedTitle,
            url = target,
            isIncognito = currentTab()?.isIncognito ?: false,
        )
    }

    /** Stops the progress indicator when the main frame fails outright. */
    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        if (!request.isForMainFrame) return
        val id = tabId ?: return
        tabManager?.updateTab(id) { tab -> tab.copy(isLoading = false, progress = 0) }
    }

    /** A rejected certificate cancels the load, but the tab must stop spinning. */
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val id = tabId
        if (id != null) {
            tabManager?.updateTab(id) { tab ->
                tab.copy(isLoading = false, progress = 0, isSecure = false)
            }
        }
        handler.cancel()
    }

    // ------------------------------------------------------------------- auth

    /**
     * Supplies the profile's proxy credentials to an authentication challenge.
     *
     * Anti-detect profiles normally carry residential-proxy credentials, and a
     * system dialog would leak the proxy host on every page.
     */
    override fun onReceivedHttpAuthRequest(
        view: WebView,
        handler: HttpAuthHandler,
        host: String?,
        realm: String?,
    ) {
        val profile = runCatching { hooks.getActiveProfile() }.getOrNull()
        val username = profile?.proxyUsername?.trim().orEmpty()
        val password = profile?.proxyPassword?.trim().orEmpty()

        if (username.isNotEmpty() && password.isNotEmpty()) {
            handler.proceed(username, password)
        } else {
            handler.cancel()
        }
    }

    // -------------------------------------------------------------- inspection

    /** Host of the document currently loading in this tab. */
    fun currentPageHost(): String = pageHost

    /** Number of requests this client dropped, tab-backed or not. */
    fun blockedRequestCount(): Int = localBlockedCount.get()

    /** URL of the last started or finished navigation. */
    fun lastUrl(): String = lastPageUrl

    // -------------------------------------------------------------- injection

    /**
     * Fallback fingerprint injection for WebView builds without
     * `DOCUMENT_START_SCRIPT`. Skipped when the document-start path already
     * armed the script, so a page never runs it twice.
     */
    private fun injectFingerprintFallback(view: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return

        val profile = runCatching { hooks.getActiveProfile() }.getOrNull() ?: return
        val script = runCatching { hooks.buildFingerprintDocumentStartJs(profile) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return
        evaluate(view, script)
    }

    /** Injects one `runAt` phase of extension scripts, JS and CSS alike. */
    private fun injectExtensionScripts(view: WebView, url: String, runAt: String) {
        val scripts = runCatching { hooks.getExtensionScripts(url, runAt) }
            .getOrNull()
            .orEmpty()
        if (scripts.isEmpty()) return

        scripts.forEach { script ->
            script.js.takeIf { it.isNotBlank() }?.let { js -> evaluate(view, js) }
            script.css.takeIf { it.isNotBlank() }?.let { css ->
                injectCss(view, key = "ext-${script.extensionId}-$runAt", css = css)
            }
        }
    }

    private fun injectCosmeticCss(view: WebView) {
        val css = runCatching { hooks.getCosmeticBlockCss(pageHost) }.getOrNull().orEmpty()
        if (css.isBlank()) return
        injectCss(view, key = "cosmetic", css = css)
    }

    /**
     * Applies the CSS force-dark fallback only when no native mechanism exists,
     * so themes are never darkened twice.
     */
    private fun injectForceDarkFallback(view: WebView) {
        val hasNativeDarkMode =
            WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING) ||
                WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)
        if (hasNativeDarkMode) return

        val enabled = runCatching { hooks.getSettings().forceDarkMode }.getOrDefault(false)
        val css = runCatching { hooks.getForceDarkCss(enabled) }.getOrNull().orEmpty()
        if (css.isBlank()) return
        injectCss(view, key = "force-dark", css = css)
    }

    private fun injectCss(view: WebView, key: String, css: String) {
        evaluate(view, buildCssInjectionScript(key = key, css = css))
    }

    private fun evaluate(view: WebView, script: String) {
        runCatching { view.evaluateJavascript(script, null) }
    }

    // ------------------------------------------------------------ bookkeeping

    private fun recordBlocked() {
        localBlockedCount.incrementAndGet()
        val manager = tabManager ?: return
        val id = tabId ?: return
        manager.updateTab(id) { tab -> tab.copy(blockedCount = tab.blockedCount + 1) }
    }

    private fun recordVisit(title: String, url: String, isIncognito: Boolean) {
        if (url.isBlank()) return
        if (url == BrowserTab.BLANK_URL) return
        if (url.startsWith(CHROME_EXTENSION_PREFIX)) return

        val profileId = runCatching { hooks.getActiveProfile().id }.getOrNull() ?: return
        runCatching { hooks.onPageVisited(title, url, profileId, isIncognito) }
    }

    private fun detectStoreExtension(url: String): DetectedStoreExtension? =
        runCatching { hooks.detectInstallableStoreUrl(url) }.getOrNull()

    private fun currentTab(): BrowserTab? {
        val id = tabId ?: return null
        return tabManager?.tabs?.value?.firstOrNull { it.id == id }
    }

    // ------------------------------------------------------------------ utils

    private fun emptyNoContentResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        HTTP_NO_CONTENT,
        "No Content",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    private fun safeCurrentUrl(view: WebView): String =
        runCatching { view.url }.getOrNull() ?: ""

    private fun hostOf(url: String): String {
        if (url.isBlank()) return ""
        return runCatching { URI(url).host }.getOrNull()
            ?: runCatching { Uri.parse(url).host }.getOrNull()
            ?: ""
    }

    private fun isSecureUrl(url: String): Boolean = when {
        url.isBlank() -> true
        url.startsWith("https://") -> true
        url.startsWith(CHROME_EXTENSION_PREFIX) -> true
        url == BrowserTab.BLANK_URL -> true
        else -> false
    }

    companion object {
        /** Scheme prefix served by [KernelHooks.interceptExtensionResource]. */
        const val CHROME_EXTENSION_PREFIX: String = "chrome-extension://"

        private const val HTTP_NO_CONTENT = 204

        /**
         * Builds a self-contained style-injection snippet.
         *
         * The style element is keyed so a repeated injection replaces, instead of
         * stacking, the previous stylesheet for the same owner.
         */
        internal fun buildCssInjectionScript(key: String, css: String): String = buildString {
            append("(function(){try{var id=").append(quote("aegis-css-$key")).append(';')
            append("var s=document.getElementById(id);")
            append("if(!s){s=document.createElement('style');s.id=id;")
            append("(document.head||document.documentElement).appendChild(s);}")
            append("s.textContent=").append(quote(css)).append(';')
            append("}catch(e){}})();")
        }

        /** Minimal, injection-safe JavaScript string-literal encoder. */
        internal fun quote(value: String): String {
            val out = StringBuilder(value.length + 16)
            out.append('"')
            value.forEach { ch ->
                when (ch) {
                    '\\' -> out.append("\\\\")
                    '"' -> out.append("\\\"")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\u2028' -> out.append("\\u2028")
                    '\u2029' -> out.append("\\u2029")
                    else -> if (ch.code < 0x20) {
                        out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(ch)
                    }
                }
            }
            out.append('"')
            return out.toString()
        }
    }
}
