package com.aegis.browser.engine

import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin tab registry: the single source of truth for the tab strip.
 *
 * Deliberately free of Android and Compose dependencies so it can be exercised
 * by plain JVM unit tests, and thread-safe because load callbacks arrive on the
 * WebView thread while UI actions arrive on the main thread.
 *
 * Ordering invariant: pinned tabs always sort before unpinned tabs; relative
 * order inside each block is insertion order.
 */
class TabManager(
    private val maxRecentlyClosed: Int = DEFAULT_MAX_RECENTLY_CLOSED,
) {

    private val lock = Any()
    private val idSequence = AtomicLong(0L)

    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())

    /** Every open tab, pinned block first. */
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)

    /** Id of the focused tab, or `null` when no tab is open. */
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    private val _recentlyClosedTabs = MutableStateFlow<List<BrowserTab>>(emptyList())

    /** Closed-tab stack, most recently closed first, capped at [maxRecentlyClosed]. */
    val recentlyClosedTabs: StateFlow<List<BrowserTab>> = _recentlyClosedTabs.asStateFlow()

    /** Number of open tabs, including pinned and incognito ones. */
    val tabCount: Int get() = _tabs.value.size

    // ------------------------------------------------------------------ open

    /**
     * Creates a tab and appends it to the strip.
     *
     * @param url initial URL; blank input falls back to `about:blank`.
     * @param profileId fingerprint profile owning the tab.
     * @param isIncognito mark the tab for incognito-only cleanup.
     * @param groupName tab-group label.
     * @param select focus the new tab.
     * @return the created tab.
     */
    fun openTab(
        url: String,
        profileId: String,
        isIncognito: Boolean = false,
        groupName: String = BrowserTab.DEFAULT_GROUP,
        select: Boolean = true,
    ): BrowserTab = synchronized(lock) {
        val normalized = normalizeUrl(url)
        val tab = BrowserTab(
            id = nextTabId(),
            profileId = profileId,
            groupName = groupName,
            title = defaultTitleFor(normalized),
            url = normalized,
            isIncognito = isIncognito,
        )
        _tabs.value = (_tabs.value + tab).pinnedFirst()
        if (select || _activeTabId.value == null) {
            _activeTabId.value = tab.id
        }
        tab
    }

    // ---------------------------------------------------------------- select

    /** Focuses [id]. Returns false when no such tab exists. */
    fun selectTab(id: String): Boolean = synchronized(lock) {
        if (_tabs.value.none { it.id == id }) {
            false
        } else {
            _activeTabId.value = id
            true
        }
    }

    // ----------------------------------------------------------------- close

    /**
     * Closes [id] unless it is pinned.
     *
     * The closed tab is pushed onto [recentlyClosedTabs] and, when it was the
     * active tab, focus moves to the following tab (or the previous one).
     *
     * @return true when a tab was actually closed.
     */
    fun closeTab(id: String): Boolean = synchronized(lock) {
        val current = _tabs.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return false
        val tab = current[index]
        if (tab.isPinned) return false

        val remaining = current.toMutableList().apply { removeAt(index) }
        _tabs.value = remaining
        pushRecentlyClosed(tab)

        if (_activeTabId.value == id) {
            _activeTabId.value = remaining.getOrNull(index)?.id
                ?: remaining.getOrNull(index - 1)?.id
                ?: remaining.firstOrNull()?.id
        }
        true
    }

    /**
     * Restores the most recently closed tab and focuses it.
     *
     * A fresh id is minted when the original id is already in use, for example
     * when the same tab was reopened manually in the meantime.
     *
     * @return the restored tab, or `null` when the stack is empty.
     */
    fun restoreLastClosedTab(): BrowserTab? = synchronized(lock) {
        val stack = _recentlyClosedTabs.value
        val closed = stack.firstOrNull() ?: return null
        _recentlyClosedTabs.value = stack.drop(1)

        val inUse = _tabs.value.mapTo(HashSet()) { it.id }
        val restored = if (closed.id in inUse) closed.copy(id = nextTabId()) else closed
        _tabs.value = (_tabs.value + restored).pinnedFirst()
        _activeTabId.value = restored.id
        restored
    }

    /**
     * Closes tabs in bulk, always skipping pinned ones.
     *
     * @param incognitoOnly restrict the sweep to incognito tabs.
     * @return number of tabs closed.
     */
    fun closeAllTabs(incognitoOnly: Boolean = false): Int = synchronized(lock) {
        val current = _tabs.value
        val closing = current.filter { tab ->
            !tab.isPinned && (!incognitoOnly || tab.isIncognito)
        }
        if (closing.isEmpty()) return 0

        val closingIds = closing.mapTo(HashSet()) { it.id }
        _tabs.value = current.filterNot { it.id in closingIds }
        closing.forEach { pushRecentlyClosed(it) }

        val active = _activeTabId.value
        if (active == null || active in closingIds) {
            _activeTabId.value = _tabs.value.firstOrNull()?.id
        }
        closing.size
    }

    // ---------------------------------------------------------------- mutate

    /**
     * Applies [transform] to the tab with [id].
     *
     * The id is immutable: whatever [transform] returns, the tab keeps [id].
     *
     * @return the updated tab, or `null` when no such tab exists.
     */
    fun updateTab(id: String, transform: (BrowserTab) -> BrowserTab): BrowserTab? = synchronized(lock) {
        updateInPlace(id, transform)
    }

    /**
     * Flips the pinned flag of [id] and re-sorts the strip.
     *
     * @return the new pinned state, or false when no such tab exists.
     */
    fun togglePin(id: String): Boolean = synchronized(lock) {
        val current = _tabs.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return false

        val toggled = current[index].copy(isPinned = !current[index].isPinned)
        _tabs.value = current.toMutableList().apply { this[index] = toggled }.pinnedFirst()
        toggled.isPinned
    }

    /** Moves [id] into [groupName]. Returns false when no such tab exists. */
    fun assignGroup(id: String, groupName: String): Boolean = synchronized(lock) {
        updateInPlace(id) { it.copy(groupName = groupName) } != null
    }

    // ----------------------------------------------------------------- query

    /** The focused tab, or `null` when nothing is open. */
    fun getActiveTab(): BrowserTab? = synchronized(lock) {
        val activeId = _activeTabId.value ?: return null
        _tabs.value.firstOrNull { it.id == activeId }
    }

    /** All tabs bound to [profileId], in strip order. */
    fun tabsForProfile(profileId: String): List<BrowserTab> =
        _tabs.value.filter { it.profileId == profileId }

    /**
     * Case-insensitive search over title, URL and group name.
     *
     * A blank query returns the full strip so a search field can drive this
     * directly without special-casing the empty state.
     */
    fun searchTabs(query: String): List<BrowserTab> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return _tabs.value
        return _tabs.value.filter { tab ->
            tab.title.lowercase().contains(needle) ||
                tab.url.lowercase().contains(needle) ||
                tab.groupName.lowercase().contains(needle)
        }
    }

    // --------------------------------------------------------------- helpers

    /** Mutating helper; callers must already hold [lock]. */
    private fun updateInPlace(id: String, transform: (BrowserTab) -> BrowserTab): BrowserTab? {
        val current = _tabs.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return null

        val updated = transform(current[index]).copy(id = id)
        _tabs.value = current.toMutableList().apply { this[index] = updated }
        return updated
    }

    private fun pushRecentlyClosed(tab: BrowserTab) {
        _recentlyClosedTabs.value = (listOf(tab) + _recentlyClosedTabs.value)
            .take(maxRecentlyClosed.coerceAtLeast(1))
    }

    private fun nextTabId(): String = "tab-${idSequence.incrementAndGet()}"

    private fun normalizeUrl(url: String): String =
        url.trim().ifEmpty { BrowserTab.BLANK_URL }

    private fun defaultTitleFor(url: String): String {
        if (url == BrowserTab.BLANK_URL) return "New Tab"
        val host = runCatching { URI(url).host }.getOrNull()
        return host?.takeIf { it.isNotBlank() } ?: url
    }

    /** Stable sort keeping pinned tabs first and insertion order within blocks. */
    private fun List<BrowserTab>.pinnedFirst(): List<BrowserTab> =
        if (none { it.isPinned }) this else sortedByDescending { if (it.isPinned) 1 else 0 }

    companion object {
        const val DEFAULT_MAX_RECENTLY_CLOSED: Int = 20
    }
}
