package com.aegis.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for [TabManager].
 *
 * `TabManager` deliberately carries no Android or coroutine-scope dependency, so
 * every behaviour below is asserted directly against `StateFlow.value` without a
 * `TestScope` or Robolectric.
 */
class TabManagerTest {

    private val profileA = "profile-a"
    private val profileB = "profile-b"

    private fun newManager() = TabManager()

    private fun TabManager.openExample(): BrowserTab =
        openTab(url = "https://example.com", profileId = profileA)

    // ------------------------------------------------------------------- open

    @Test
    fun openTabAppendsAndSelectsTheNewTab() {
        val manager = newManager()

        val first = manager.openTab(url = "https://example.com", profileId = profileA)
        assertEquals(1, manager.tabs.value.size)
        assertEquals(first.id, manager.activeTabId.value)
        assertEquals("https://example.com", first.url)
        assertEquals(profileA, first.profileId)
        assertEquals("Default", first.groupName)
        assertEquals("example.com", first.title)
        assertEquals(first, manager.getActiveTab())

        val second = manager.openTab(url = "https://second.example", profileId = profileB)
        assertEquals(2, manager.tabs.value.size)
        assertEquals(second.id, manager.activeTabId.value)
        assertNotEquals(first.id, second.id)
    }

    @Test
    fun openTabWithSelectFalseKeepsFocusButStillAddsTheTab() {
        val manager = newManager()
        val first = manager.openExample()

        val background = manager.openTab(
            url = "https://background.example",
            profileId = profileA,
            select = false,
        )

        assertEquals(2, manager.tabs.value.size)
        assertTrue(manager.tabs.value.any { it.id == background.id })
        assertEquals(first.id, manager.activeTabId.value)
        assertEquals(first.id, manager.getActiveTab()?.id)
    }

    @Test
    fun openTabNormalisesBlankUrlAndFlagsIncognito() {
        val manager = newManager()

        val tab = manager.openTab(url = "   ", profileId = profileA, isIncognito = true)

        assertEquals("about:blank", tab.url)
        assertEquals("New Tab", tab.title)
        assertTrue(tab.isIncognito)
        assertTrue(tab.isBlank)
        assertTrue(tab.isSecure)
    }

    @Test
    fun firstTabIsAlwaysSelectedEvenWhenSelectIsFalse() {
        val manager = newManager()

        val tab = manager.openTab(url = "https://example.com", profileId = profileA, select = false)

        assertEquals(tab.id, manager.activeTabId.value)
    }

    // ----------------------------------------------------------------- select

    @Test
    fun selectTabSwitchesFocusAndRejectsUnknownIds() {
        val manager = newManager()
        val first = manager.openExample()
        manager.openTab(url = "https://second.example", profileId = profileA)

        assertTrue(manager.selectTab(first.id))
        assertEquals(first.id, manager.activeTabId.value)

        assertFalse(manager.selectTab("tab-does-not-exist"))
        assertEquals(first.id, manager.activeTabId.value)
    }

    // ------------------------------------------------------------------ close

    @Test
    fun closeTabMovesFocusToTheFollowingTab() {
        val manager = newManager()
        val first = manager.openTab(url = "https://a.example", profileId = profileA)
        val second = manager.openTab(url = "https://b.example", profileId = profileA)
        val third = manager.openTab(url = "https://c.example", profileId = profileA)
        manager.selectTab(second.id)

        assertTrue(manager.closeTab(second.id))

        assertEquals(listOf(first.id, third.id), manager.tabs.value.map { it.id })
        assertEquals(third.id, manager.activeTabId.value)
    }

    @Test
    fun closeLastTabLeavesNoActiveTab() {
        val manager = newManager()
        val only = manager.openExample()

        assertTrue(manager.closeTab(only.id))

        assertTrue(manager.tabs.value.isEmpty())
        assertNull(manager.activeTabId.value)
        assertNull(manager.getActiveTab())
    }

    @Test
    fun closeTabRejectsUnknownIds() {
        val manager = newManager()
        manager.openExample()

        assertFalse(manager.closeTab("tab-missing"))
        assertEquals(1, manager.tabs.value.size)
    }

    @Test
    fun closedTabsAreRecordedMostRecentFirst() {
        val manager = newManager()
        val first = manager.openTab(url = "https://a.example", profileId = profileA)
        val second = manager.openTab(url = "https://b.example", profileId = profileA)

        manager.closeTab(first.id)
        manager.closeTab(second.id)

        assertEquals(
            listOf(second.id, first.id),
            manager.recentlyClosedTabs.value.map { it.id },
        )
    }

    // ---------------------------------------------------------------- restore

    @Test
    fun restoreLastClosedTabIsLifoAndSelectsTheTab() {
        val manager = newManager()
        val first = manager.openTab(url = "https://a.example", profileId = profileA)
        val second = manager.openTab(url = "https://b.example", profileId = profileA)
        manager.closeTab(first.id)
        manager.closeTab(second.id)
        assertTrue(manager.tabs.value.isEmpty())

        val restoredFirst = manager.restoreLastClosedTab()
        assertNotNull(restoredFirst)
        assertEquals(second.id, restoredFirst?.id)
        assertEquals(second.id, manager.activeTabId.value)
        assertEquals(1, manager.tabs.value.size)

        val restoredSecond = manager.restoreLastClosedTab()
        assertEquals(first.id, restoredSecond?.id)
        assertEquals(2, manager.tabs.value.size)
    }

    @Test
    fun restoreLastClosedTabReturnsNullWhenStackIsEmpty() {
        val manager = newManager()

        assertNull(manager.restoreLastClosedTab())
        assertTrue(manager.tabs.value.isEmpty())
    }

    @Test
    fun restoreKeepsTabIdsUnique() {
        val manager = newManager()
        val original = manager.openExample()
        manager.closeTab(original.id)
        manager.openTab(url = "https://replacement.example", profileId = profileA)
        manager.closeTab(manager.tabs.value.first().id)

        val restored = manager.restoreLastClosedTab()

        assertNotNull(restored)
        val ids = manager.tabs.value.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.contains(restored?.id.orEmpty()))
    }

    // -------------------------------------------------------- pin protection

    @Test
    fun pinnedTabCannotBeClosedIndividually() {
        val manager = newManager()
        val pinned = manager.openExample()

        assertTrue(manager.togglePin(pinned.id))
        assertTrue(manager.tabs.value.single().isPinned)

        assertFalse(manager.closeTab(pinned.id))
        assertEquals(1, manager.tabs.value.size)
        assertEquals(pinned.id, manager.activeTabId.value)
        assertTrue(manager.recentlyClosedTabs.value.isEmpty())
    }

    @Test
    fun closeAllTabsSkipsPinnedTabs() {
        val manager = newManager()
        val pinned = manager.openTab(url = "https://pinned.example", profileId = profileA)
        manager.togglePin(pinned.id)
        manager.openTab(url = "https://a.example", profileId = profileA)
        manager.openTab(url = "https://b.example", profileId = profileA)

        val closed = manager.closeAllTabs()

        assertEquals(2, closed)
        assertEquals(listOf(pinned.id), manager.tabs.value.map { it.id })
        assertEquals(pinned.id, manager.activeTabId.value)
    }

    @Test
    fun togglePinReordersPinnedTabsFirstAndUnpinsBack() {
        val manager = newManager()
        val first = manager.openTab(url = "https://a.example", profileId = profileA)
        val second = manager.openTab(url = "https://b.example", profileId = profileA)

        assertTrue(manager.togglePin(second.id))
        assertEquals(listOf(second.id, first.id), manager.tabs.value.map { it.id })

        assertFalse(manager.togglePin(second.id))
        assertEquals(listOf(second.id, first.id), manager.tabs.value.map { it.id })
        assertFalse(manager.tabs.value.first { it.id == second.id }.isPinned)
    }

    @Test
    fun togglePinRejectsUnknownIds() {
        val manager = newManager()

        assertFalse(manager.togglePin("tab-missing"))
    }

    // ------------------------------------------------------------- tab groups

    @Test
    fun assignGroupMovesTabIntoGroup() {
        val manager = newManager()
        val tab = manager.openExample()

        assertTrue(manager.assignGroup(tab.id, "Work"))
        assertEquals("Work", manager.tabs.value.single().groupName)
        assertEquals("Work", manager.getActiveTab()?.groupName)

        assertFalse(manager.assignGroup("tab-missing", "Work"))
    }

    @Test
    fun openTabAcceptsGroupName() {
        val manager = newManager()

        val tab = manager.openTab(url = "https://work.example", profileId = profileA, groupName = "Work")

        assertEquals("Work", tab.groupName)
    }

    // ----------------------------------------------------- incognito filtering

    @Test
    fun closeAllTabsWithIncognitoOnlyLeavesNormalTabs() {
        val manager = newManager()
        val normal = manager.openTab(url = "https://normal.example", profileId = profileA)
        val incognito1 = manager.openTab(url = "https://i1.example", profileId = profileA, isIncognito = true)
        val incognito2 = manager.openTab(url = "https://i2.example", profileId = profileA, isIncognito = true)

        val closed = manager.closeAllTabs(incognitoOnly = true)

        assertEquals(2, closed)
        assertEquals(listOf(normal.id), manager.tabs.value.map { it.id })
        assertEquals(normal.id, manager.activeTabId.value)
        assertFalse(manager.tabs.value.any { it.id == incognito1.id || it.id == incognito2.id })
    }

    @Test
    fun closeAllTabsIncognitoOnlyIsNoOpWhenNoIncognitoTabExists() {
        val manager = newManager()
        val normal = manager.openExample()

        assertEquals(0, manager.closeAllTabs(incognitoOnly = true))
        assertEquals(listOf(normal.id), manager.tabs.value.map { it.id })
        assertEquals(normal.id, manager.activeTabId.value)
    }

    @Test
    fun incognitoTabsAreTrackedOnTheTabItself() {
        val manager = newManager()
        val normal = manager.openTab(url = "https://normal.example", profileId = profileA)
        val incognito = manager.openTab(url = "https://private.example", profileId = profileA, isIncognito = true)

        assertFalse(manager.tabs.value.first { it.id == normal.id }.isIncognito)
        assertTrue(manager.tabs.value.first { it.id == incognito.id }.isIncognito)
    }

    // ------------------------------------------------------------ tab search

    @Test
    fun searchTabsMatchesTitleUrlAndGroupIgnoringCase() {
        val manager = newManager()
        val example = manager.openTab(url = "https://Example.COM/docs", profileId = profileA)
        val work = manager.openTab(url = "https://intranet.local", profileId = profileA, groupName = "Work")

        assertEquals(listOf(example.id), manager.searchTabs("example").map { it.id })
        assertEquals(listOf(example.id), manager.searchTabs("  EXAMPLE  ").map { it.id })
        assertEquals(listOf(work.id), manager.searchTabs("work").map { it.id })
        assertEquals(listOf(work.id), manager.searchTabs("intranet").map { it.id })
        assertTrue(manager.searchTabs("nothing-matches").isEmpty())
    }

    @Test
    fun searchTabsReturnsEveryTabForBlankQuery() {
        val manager = newManager()
        manager.openTab(url = "https://a.example", profileId = profileA)
        manager.openTab(url = "https://b.example", profileId = profileA)

        assertEquals(2, manager.searchTabs("").size)
        assertEquals(2, manager.searchTabs("   ").size)
    }

    // --------------------------------------------------------------- updateTab

    @Test
    fun updateTabAppliesTransformAndKeepsId() {
        val manager = newManager()
        val tab = manager.openExample()

        val updated = manager.updateTab(tab.id) { current ->
            current.copy(title = "Example Domain", isLoading = false, progress = 100)
        }

        assertNotNull(updated)
        assertEquals(tab.id, updated?.id)
        assertEquals("Example Domain", updated?.title)
        assertEquals(100, updated?.progress)
        assertEquals("Example Domain", manager.tabs.value.single().title)
    }

    @Test
    fun updateTabCannotChangeId() {
        val manager = newManager()
        val tab = manager.openExample()

        val updated = manager.updateTab(tab.id) { current -> current.copy(id = "hijacked") }

        assertEquals(tab.id, updated?.id)
        assertEquals(tab.id, manager.tabs.value.single().id)
    }

    @Test
    fun updateTabReturnsNullForUnknownIdAndLeavesStateUntouched() {
        val manager = newManager()
        val tab = manager.openExample()

        assertNull(manager.updateTab("tab-missing") { it.copy(title = "nope") })
        assertEquals(tab, manager.tabs.value.single())
    }

    @Test
    fun blockedCountAccumulatesThroughUpdateTab() {
        val manager = newManager()
        val tab = manager.openExample()

        repeat(3) {
            manager.updateTab(tab.id) { current -> current.copy(blockedCount = current.blockedCount + 1) }
        }

        assertEquals(3, manager.tabs.value.single().blockedCount)
    }

    @Test
    fun tabsForProfileFiltersByProfileId() {
        val manager = newManager()
        val a = manager.openTab(url = "https://a.example", profileId = profileA)
        manager.openTab(url = "https://b.example", profileId = profileB)

        assertEquals(listOf(a.id), manager.tabsForProfile(profileA).map { it.id })
        assertEquals(2, manager.tabCount)
    }
}
