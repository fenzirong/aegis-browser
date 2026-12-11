package com.aegis.browser.engine

import android.webkit.WebResourceResponse
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.FingerprintProfile

/**
 * A single content script produced by the extension host for one page.
 *
 * The kernel never parses extension manifests itself: it asks for a flat list
 * of scripts for a given `runAt` phase and injects them verbatim.
 *
 * @param extensionId owner extension id, used only for diagnostics.
 * @param js JavaScript source injected into the page world.
 * @param css optional stylesheet injected alongside the script.
 */
data class InjectedScript(
    val extensionId: String,
    val js: String,
    val css: String = "",
)

/**
 * A Chrome Web Store / Edge Add-ons detail page discovered while browsing,
 * which the UI can surface as an "add this extension" banner.
 */
data class DetectedStoreExtension(
    val id: String,
    val storeName: String,
    val url: String,
)

/**
 * Content-script injection phases, mirroring the MV3 `run_at` vocabulary.
 */
object ScriptRunAt {
    const val DOCUMENT_START = "document_start"
    const val DOCUMENT_END = "document_end"
    const val DOCUMENT_IDLE = "document_idle"
}

/**
 * Bridge contract for extension background logic.
 *
 * [KernelHooks.getExtensionJsBridge] is typed `Any?` so a provider may return
 * either an implementation of this interface (the cheap, reflection-free path)
 * or an arbitrary object exposing `postMessage(String): String`.
 */
interface ExtensionJsBridge {
    /**
     * Handles one JSON message posted from the page through
     * `AegisExtensionHost.postMessage(...)`.
     *
     * @return a JSON string the page receives synchronously; `""` when there is
     * nothing to return.
     */
    fun onMessage(message: String): String
}

/**
 * Dependency-inversion seam between the WebView kernel and the rest of the app.
 *
 * This package (`engine`) must not import `fingerprint`, `extensions` or
 * `features`, so every cross-module capability arrives through this interface.
 *
 * Threading: [shouldBlockRequest], [interceptExtensionResource] and
 * [getExtensionScripts] are invoked from WebView's request-intercepting and
 * JavaScript-evaluation threads, while everything else is called on the main
 * thread. Implementations must therefore be thread-safe and must not assume
 * main-thread affinity.
 */
interface KernelHooks {

    /** The fingerprint profile currently bound to the active tab. */
    fun getActiveProfile(): FingerprintProfile

    /** Global (non per-profile) settings snapshot. */
    fun getSettings(): BrowserSettings

    /**
     * Full document-start fingerprint spoofing script for [profile].
     *
     * Expected to be self-contained, idempotent and safe to run twice.
     */
    fun buildFingerprintDocumentStartJs(profile: FingerprintProfile): String

    /** Content scripts the extension host wants injected into [url]. */
    fun getExtensionScripts(url: String, runAt: String): List<InjectedScript>

    /**
     * Serves a `chrome-extension://<id>/<path>` URL from local extension
     * storage. Returning `null` lets WebView fall back to default handling.
     */
    fun interceptExtensionResource(url: String): WebResourceResponse?

    /** True when the ad/tracker/DNR layer wants [url] blocked on [pageHost]. */
    fun shouldBlockRequest(url: String, pageHost: String): Boolean

    /** Cosmetic (element-hiding) CSS for [pageHost]; empty when none. */
    fun getCosmeticBlockCss(pageHost: String): String

    /** Force-dark CSS fallback applied when algorithmic darkening is missing. */
    fun getForceDarkCss(enabled: Boolean): String

    /** Recognises installable store detail pages; `null` when not a store URL. */
    fun detectInstallableStoreUrl(url: String): DetectedStoreExtension?

    /** Records a committed navigation in history / per-profile bookkeeping. */
    fun onPageVisited(title: String, url: String, profileId: String, isIncognito: Boolean)

    /** Reports a download WebView is about to hand to the platform. */
    fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long,
    )

    /** Object exposed to pages as `window.AegisExtensionHost`. */
    fun getExtensionJsBridge(): Any?
}

/**
 * Inert [KernelHooks]: blocks nothing, injects nothing, records nothing.
 *
 * Useful as a default argument, in previews, and in unit tests where the real
 * providers are not wired up yet.
 */
object NoOpKernelHooks : KernelHooks {

    override fun getActiveProfile(): FingerprintProfile = FingerprintProfile(
        id = "noop-profile",
        name = "No-op",
        seed = 0L,
        userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
    )

    override fun getSettings(): BrowserSettings = BrowserSettings()

    override fun buildFingerprintDocumentStartJs(profile: FingerprintProfile): String = ""

    override fun getExtensionScripts(url: String, runAt: String): List<InjectedScript> = emptyList()

    override fun interceptExtensionResource(url: String): WebResourceResponse? = null

    override fun shouldBlockRequest(url: String, pageHost: String): Boolean = false

    override fun getCosmeticBlockCss(pageHost: String): String = ""

    override fun getForceDarkCss(enabled: Boolean): String = ""

    override fun detectInstallableStoreUrl(url: String): DetectedStoreExtension? = null

    override fun onPageVisited(title: String, url: String, profileId: String, isIncognito: Boolean) = Unit

    override fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long,
    ) = Unit

    override fun getExtensionJsBridge(): Any? = null
}
