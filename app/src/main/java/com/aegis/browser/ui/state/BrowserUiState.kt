package com.aegis.browser.ui.state

import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.engine.DetectedStoreExtension
import java.net.URI

/**
 * Every top-level destination the single-activity host can render.
 *
 * The browser shell itself is [BROWSER]; everything else is a full-screen
 * destination pushed on top of it.
 */
enum class AegisRoute {
    BROWSER,
    TABS,
    PROFILES,
    EXTENSIONS,
    BOOKMARKS,
    HISTORY,
    DOWNLOADS,
    PASSWORDS,
    SETTINGS,
}

/** Which tab strip the switcher is showing. */
enum class TabSwitcherMode {
    NORMAL,
    INCOGNITO,
    ;

    /** Incognito-only sweeps (close-all, restore) are scoped by this flag. */
    val onlyIncognito: Boolean get() = this == INCOGNITO
}

/** Why a row in the omnibox autocomplete list exists. */
enum class OmniboxSuggestionType {
    SEARCH,
    URL,
    OPEN_TAB,
}

/**
 * One omnibox autocomplete row.
 *
 * @param text what gets submitted (or focused) when the row is tapped.
 * @param label secondary line describing the suggestion.
 * @param type drives the leading icon and the tap behaviour.
 * @param tabId set only for [OmniboxSuggestionType.OPEN_TAB].
 */
data class OmniboxSuggestion(
    val text: String,
    val label: String,
    val type: OmniboxSuggestionType,
    val tabId: String? = null,
)

/**
 * Pure callback surface for the browser shell.
 *
 * The screen never learns about a ViewModel: it renders immutable state and
 * reports intent. Every lambda is safe to re-create on each recomposition.
 */
data class BrowserActions(
    /** Navigate to a full-screen destination. */
    val onNavigate: (AegisRoute) -> Unit,
    /** Resolve raw omnibox input (URL or search terms) and navigate. */
    val onSubmitUrl: (String) -> Unit,
    /** Focus an already-open tab (used by omnibox tab suggestions). */
    val onSelectTab: (String) -> Unit,
    val onBack: () -> Unit,
    val onForward: () -> Unit,
    val onReload: () -> Unit,
    val onStopLoading: () -> Unit,
    val onNewTab: () -> Unit,
    val onNewIncognitoTab: () -> Unit,
    val onToggleDesktopMode: () -> Unit,
    val onToggleReaderMode: () -> Unit,
    val onToggleForceDark: () -> Unit,
    val onToggleAdBlock: () -> Unit,
    /** More button pressed, before the local sheet becomes visible. */
    val onOpenToolsMenu: () -> Unit,
    val onInstallDetectedExtension: (DetectedStoreExtension) -> Unit,
    val onDismissInstallBanner: (DetectedStoreExtension) -> Unit,
    /** Open a `default_popup` page for an installed extension. */
    val onOpenExtensionPopup: (InstalledExtension) -> Unit,
    val onShareQrCode: () -> Unit,
    val onSavePdf: () -> Unit,
    val onCaptureScreenshot: () -> Unit,
    val onTranslatePage: () -> Unit,
    /** Live find-in-page query changes; an empty string clears highlights. */
    val onFindInPage: (String) -> Unit,
    val onFindNext: () -> Unit,
    val onFindPrevious: () -> Unit,
    val onCloseFindInPage: () -> Unit,
    val onToggleBookmark: () -> Unit,
) {
    companion object {
        /** Inert instance for previews and tests. */
        val NoOp: BrowserActions = BrowserActions(
            onNavigate = {},
            onSubmitUrl = {},
            onSelectTab = {},
            onBack = {},
            onForward = {},
            onReload = {},
            onStopLoading = {},
            onNewTab = {},
            onNewIncognitoTab = {},
            onToggleDesktopMode = {},
            onToggleReaderMode = {},
            onToggleForceDark = {},
            onToggleAdBlock = {},
            onOpenToolsMenu = {},
            onInstallDetectedExtension = {},
            onDismissInstallBanner = {},
            onOpenExtensionPopup = {},
            onShareQrCode = {},
            onSavePdf = {},
            onCaptureScreenshot = {},
            onTranslatePage = {},
            onFindInPage = {},
            onFindNext = {},
            onFindPrevious = {},
            onCloseFindInPage = {},
            onToggleBookmark = {},
        )
    }
}

/** Pure callback surface for the tab switcher. */
data class TabSwitcherActions(
    val onSelectTab: (String) -> Unit,
    val onCloseTab: (String) -> Unit,
    val onTogglePin: (String) -> Unit,
    /** @param groupName destination group; `BrowserTab.DEFAULT_GROUP` ungroups. */
    val onMoveToGroup: (String, String) -> Unit,
    val onNewTab: () -> Unit,
    val onNewIncognitoTab: () -> Unit,
    val onRestoreClosedTab: () -> Unit,
    /** @param incognitoOnly true closes only incognito tabs. */
    val onCloseAllTabs: (Boolean) -> Unit,
    /** Leave the switcher and return to the browser shell. */
    val onBack: () -> Unit,
) {
    companion object {
        val NoOp: TabSwitcherActions = TabSwitcherActions(
            onSelectTab = {},
            onCloseTab = {},
            onTogglePin = {},
            onMoveToGroup = { _, _ -> },
            onNewTab = {},
            onNewIncognitoTab = {},
            onRestoreClosedTab = {},
            onCloseAllTabs = {},
            onBack = {},
        )
    }
}

/**
 * Presentation helpers for URLs.
 *
 * Kept free of Android APIs so both screens (and unit tests) can share them.
 */
object UrlDisplay {

    /** "https://www.example.com/a" -> "example.com". Falls back to the raw string. */
    fun host(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed == "about:blank") return ""
        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return runCatching { URI(candidate).host }
            .getOrNull()
            ?.removePrefix("www.")
            ?.takeIf { it.isNotBlank() }
            ?: trimmed
    }

    /** Schemeless, slash-free form for the omnibox second line. */
    fun prettyUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed == "about:blank") return ""
        return trimmed
            .removePrefix("https://")
            .removePrefix("http://")
            .removeSuffix("/")
    }

    /** Heuristic: does this omnibox input look like a URL rather than a query? */
    fun looksLikeUrl(input: String): Boolean {
        val value = input.trim()
        if (value.isEmpty()) return false
        if (value.startsWith("http://") || value.startsWith("https://")) return true
        if (value.startsWith("file://") || value.startsWith("about:")) return true
        if (value.contains(' ')) return false
        val host = value.substringBefore('/').substringBefore(':')
        return host.contains('.') && host.substringAfterLast('.').length >= 2
    }

    /** Prefixes a scheme when the input is a bare host. */
    fun normalizeUrl(input: String): String {
        val value = input.trim()
        if (value.isEmpty()) return value
        if (value.contains("://") || value.startsWith("about:")) return value
        return "https://$value"
    }
}
