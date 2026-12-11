package com.aegis.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.annotation.Keep
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.aegis.browser.data.model.FingerprintProfile
import java.util.Collections
import java.util.WeakHashMap

/**
 * Builds and configures the Chromium-backed [WebView] used by every tab.
 *
 * The factory owns three responsibilities the rest of the kernel must not
 * duplicate:
 *
 *  1. **Baseline engine configuration** — a fixed, compatibility-first set of
 *     `WebSettings` (the "custom compatibility kernel" preset).
 *  2. **Per-profile surface** — mobile vs desktop user agent plus the
 *     force-dark / algorithmic-darkening strategy.
 *  3. **Injection plumbing** — the document-start fingerprint script and the
 *     `AegisExtensionHost` JavaScript bridge.
 *
 * All members must be called on the main thread, matching Android's WebView
 * threading contract.
 */
class AegisWebViewFactory(
    private val hooks: KernelHooks = NoOpKernelHooks,
) {

    /** Document-start script handles kept per WebView so they can be revoked. */
    private val scriptHandlers: MutableMap<WebView, MutableList<ScriptHandler>> =
        Collections.synchronizedMap(WeakHashMap<WebView, MutableList<ScriptHandler>>())

    // ------------------------------------------------------------------ create

    /**
     * Creates a fully configured WebView for one tab.
     *
     * @param isDesktopMode force the desktop user agent for this tab.
     * @param forceDarkMode dark-mode policy; defaults to the global setting.
     */
    fun createWebView(
        context: Context,
        isDesktopMode: Boolean = false,
        forceDarkMode: Boolean = hooks.getSettings().forceDarkMode,
    ): WebView {
        val webView = WebView(context)
        configure(webView)
        attachExtensionBridge(webView)
        applyProfileAndMode(
            webView = webView,
            profile = hooks.getActiveProfile(),
            isDesktopMode = isDesktopMode,
            forceDarkMode = forceDarkMode,
        )
        return webView
    }

    // --------------------------------------------------------------- configure

    /**
     * Applies the baseline engine configuration (idempotent).
     *
     * Exposed separately so a recycled WebView can be re-normalised after a
     * profile switch without rebuilding the whole view.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView) {
        val settings = webView.settings

        // Script + storage: required by the fingerprint and extension layers,
        // and by nearly every modern site.
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.loadsImagesAutomatically = true
        settings.blockNetworkImage = false

        // Viewport + zoom: wide viewport keeps desktop sites usable; the zoom
        // chips stay hidden because the toolbar drives zoom.
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.textZoom = DEFAULT_TEXT_ZOOM
        settings.setNeedInitialFocus(false)

        // Media: autoplay stays allowed so the spoofed profile's playback
        // capability does not contradict what a real Chrome would allow.
        settings.mediaPlaybackRequiresUserGesture = false

        // Network + mixed content: compatibility mode still fetches legacy HTTP
        // sub-resources on HTTPS pages, matching desktop Chrome behaviour for
        // images and media.
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.defaultTextEncodingName = "UTF-8"

        // Local file access stays off: an ad/tracker payload must not be able to
        // probe `file://` or `content://` from inside a page.
        settings.allowFileAccess = false
        settings.allowContentAccess = false

        // SafeBrowsing exists from API 26, which is our minSdk.
        settings.safeBrowsingEnabled = true

        webView.isVerticalScrollBarEnabled = true
        webView.isHorizontalScrollBarEnabled = true
        webView.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    // ----------------------------------------------------------- profile + mode

    /**
     * Applies the active profile surface and the dark-mode policy, then (re)arms
     * the document-start fingerprint script for [profile].
     *
     * Desktop mode never mutates the stored profile: it only swaps the UA on
     * this WebView so the fingerprint stays reproducible per profile.
     */
    fun applyProfileAndMode(
        webView: WebView,
        profile: FingerprintProfile,
        isDesktopMode: Boolean,
        forceDarkMode: Boolean,
    ) {
        webView.settings.userAgentString =
            if (isDesktopMode) desktopUserAgentFor(profile) else profile.userAgent

        applyForceDark(webView, forceDarkMode)
        attachDocumentStartScript(webView, profile)
    }

    /**
     * Desktop UA derived from the profile's own Chrome version, so the desktop
     * surface never contradicts the mobile fingerprint it came from.
     */
    fun desktopUserAgentFor(profile: FingerprintProfile): String {
        val version = CHROME_VERSION_REGEX.find(profile.userAgent)?.groupValues?.getOrNull(1)
            ?: FALLBACK_CHROME_VERSION
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$version Safari/537.36"
    }

    // --------------------------------------------------------------- dark mode

    /**
     * Applies dark mode with the best mechanism the installed WebView supports:
     * algorithmic darkening first, then the legacy force-dark strategy, then
     * nothing (the client-side CSS fallback takes over).
     */
    fun applyForceDark(webView: WebView, enabled: Boolean) {
        val settings = webView.settings
        when {
            WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING) -> {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, enabled)
            }

            WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK) -> {
                WebSettingsCompat.setForceDark(
                    settings,
                    if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF,
                )
                if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                    WebSettingsCompat.setForceDarkStrategy(
                        settings,
                        WebSettingsCompat.DARK_STRATEGY_WEB_THEME_DARKENING_ONLY,
                    )
                }
            }

            else -> Unit
        }
    }

    // ---------------------------------------------- document-start injection

    /**
     * Registers the fingerprint spoofing script to run *before* any page script.
     *
     * This is the only injection path that can beat an anti-detect probe running
     * in the page's first inline `<script>`; the `onPageStarted` evaluation in
     * [AegisWebViewClient] is only a fallback for WebView builds without the
     * feature.
     *
     * @return true when a script was registered.
     */
    fun attachDocumentStartScript(webView: WebView, profile: FingerprintProfile): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return false

        val script = runCatching { hooks.buildFingerprintDocumentStartJs(profile) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return false

        // Re-registering would double-inject on every reload; drop the old set.
        detachDocumentStartScripts(webView)

        val handler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(webView, script, setOf(ALL_ORIGINS))
        }.getOrNull() ?: return false

        scriptHandlers.getOrPut(webView) { mutableListOf() }.add(handler)
        return true
    }

    /** Revokes every document-start script previously registered on [webView]. */
    fun detachDocumentStartScripts(webView: WebView) {
        val handlers = scriptHandlers.remove(webView) ?: return
        handlers.forEach { handler -> runCatching { handler.remove() } }
    }

    // ------------------------------------------------------ JS extension bridge

    /**
     * Exposes [EXTENSION_BRIDGE_NAME] to pages.
     *
     * The bridge is intentionally narrow: one message channel plus a profile
     * getter. Everything privileged stays inside [KernelHooks], never in page JS.
     */
    fun attachExtensionBridge(webView: WebView) {
        webView.addJavascriptInterface(ExtensionBridge(hooks), EXTENSION_BRIDGE_NAME)
    }

    /**
     * The object pages see as `window.AegisExtensionHost`.
     *
     * `@Keep` is required because R8 in release builds would otherwise strip or
     * rename the `@JavascriptInterface` members, silently breaking the bridge.
     */
    @Keep
    internal class ExtensionBridge(
        private val hooks: KernelHooks,
    ) {

        /**
         * Forwards one JSON message to the extension host.
         *
         * @return the host's JSON reply, or `""` when it has nothing to say.
         */
        @JavascriptInterface
        fun postMessage(message: String): String {
            val target = runCatching { hooks.getExtensionJsBridge() }.getOrNull() ?: return ""
            if (target is ExtensionJsBridge) {
                return runCatching { target.onMessage(message) }.getOrDefault("")
            }
            return invokeReflectively(target, message)
        }

        /** Id of the profile currently bound to this WebView. */
        @JavascriptInterface
        fun getProfileId(): String = runCatching { hooks.getActiveProfile().id }.getOrDefault("")

        /** Timezone the profile claims; extension pages use it for scheduling. */
        @JavascriptInterface
        fun getTimezone(): String =
            runCatching { hooks.getActiveProfile().timezone }.getOrDefault("")

        /** Version marker so extension pages can feature-detect the bridge. */
        @JavascriptInterface
        fun getBridgeVersion(): String = BRIDGE_VERSION

        private fun invokeReflectively(target: Any, message: String): String {
            val method = runCatching {
                target.javaClass.getMethod("postMessage", String::class.java)
            }.getOrNull() ?: return ""
            return runCatching { method.invoke(target, message)?.toString() ?: "" }
                .getOrDefault("")
        }
    }

    companion object {
        /** Name pages use: `window.AegisExtensionHost`. */
        const val EXTENSION_BRIDGE_NAME: String = "AegisExtensionHost"

        /** Origin matcher meaning "every frame of every origin". */
        const val ALL_ORIGINS: String = "*"

        /** Reported by `AegisExtensionHost.getBridgeVersion()`. */
        const val BRIDGE_VERSION: String = "1.0"

        private const val DEFAULT_TEXT_ZOOM = 100
        private const val FALLBACK_CHROME_VERSION = "131.0.0.0"

        private val CHROME_VERSION_REGEX = Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""")
    }
}
