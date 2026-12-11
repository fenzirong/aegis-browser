package com.aegis.browser.engine

/**
 * Immutable snapshot of a single browsing tab.
 *
 * The whole tab strip is modelled as a `List<BrowserTab>`; state changes go
 * through [TabManager.updateTab], which copies only the affected element, so
 * Compose recomposition and `StateFlow` conflation stay cheap.
 *
 * @param id stable tab identifier ("tab-1", "tab-2", …).
 * @param profileId fingerprint profile this tab is bound to; never shared with
 *   a tab created under a different profile.
 * @param groupName tab-group label; [DEFAULT_GROUP] when ungrouped.
 * @param title last committed document title, or "New Tab".
 * @param url last requested / committed URL.
 * @param isIncognito incognito tabs are wiped by the incognito-only cleanup.
 * @param isPinned pinned tabs sort first and resist single and bulk closes.
 * @param isDesktopMode forces the desktop user agent for this tab only.
 * @param isReaderMode reader-mode rendering requested for this tab.
 * @param isLoading true between `onPageStarted` and `onPageFinished`.
 * @param progress committed load progress, 0–100.
 * @param canGoBack mirrors `WebView.canGoBack()` after the last commit.
 * @param canGoForward mirrors `WebView.canGoForward()` after the last commit.
 * @param blockedCount number of requests the ad/tracker layer dropped here.
 * @param isSecure true while the committed document is HTTPS.
 * @param detectedStoreExtension store page found on this tab, if any.
 * @param createdAt epoch millis; also the "recently closed" recency key.
 */
data class BrowserTab(
    val id: String,
    val profileId: String,
    val groupName: String = DEFAULT_GROUP,
    val title: String = "New Tab",
    val url: String = BLANK_URL,
    val isIncognito: Boolean = false,
    val isPinned: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isReaderMode: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val blockedCount: Int = 0,
    val isSecure: Boolean = true,
    val detectedStoreExtension: DetectedStoreExtension? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    /** True while the tab still shows the initial blank document. */
    val isBlank: Boolean get() = url == BLANK_URL || url.isEmpty()

    /** Clamped progress, safe to feed a progress indicator directly. */
    val safeProgress: Int get() = progress.coerceIn(0, 100)

    companion object {
        const val BLANK_URL: String = "about:blank"
        const val DEFAULT_GROUP: String = "Default"
    }
}
