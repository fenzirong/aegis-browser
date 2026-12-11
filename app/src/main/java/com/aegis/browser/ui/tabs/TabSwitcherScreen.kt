package com.aegis.browser.ui.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.aegis.browser.engine.BrowserTab
import com.aegis.browser.ui.state.TabSwitcherActions
import com.aegis.browser.ui.state.TabSwitcherMode
import com.aegis.browser.ui.state.UrlDisplay
import com.aegis.browser.ui.theme.AegisBrowserTheme

/**
 * Tab switcher: normal / incognito segments, group filters, search, and a
 * 2-column grid of tab cards with pin and move-group affordances.
 *
 * Stateless apart from transient view state (filter, search, menu target), so
 * it stays decoupled from any ViewModel.
 *
 * @param tabs every open tab across both segments.
 * @param activeTabId focused tab id, highlighted in the grid.
 * @param recentlyClosedCount size of the closed-tab stack; enables restore.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TabSwitcherScreen(
    tabs: List<BrowserTab>,
    activeTabId: String?,
    recentlyClosedCount: Int,
    actions: TabSwitcherActions,
    modifier: Modifier = Modifier,
) {
    var mode by rememberSaveable { mutableStateOf(TabSwitcherMode.NORMAL) }
    var query by rememberSaveable { mutableStateOf("") }
    var groupFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var menuTabId by remember { mutableStateOf<String?>(null) }
    var moveTarget by remember { mutableStateOf<BrowserTab?>(null) }

    val normalTabs = remember(tabs) { tabs.filter { !it.isIncognito } }
    val incognitoTabs = remember(tabs) { tabs.filter { it.isIncognito } }
    val scopedTabs = if (mode.onlyIncognito) incognitoTabs else normalTabs
    val groups = remember(scopedTabs) { scopedTabs.map { it.groupName }.distinct() }
    val dialogGroups = remember(groups) { (listOf(BrowserTab.DEFAULT_GROUP) + groups).distinct() }

    LaunchedEffect(mode, groups) {
        val current = groupFilter
        if (current != null && current !in groups) groupFilter = null
    }

    val visibleTabs = remember(scopedTabs, groupFilter, query) {
        val needle = query.trim()
        scopedTabs
            .asSequence()
            .filter { tab -> groupFilter == null || tab.groupName == groupFilter }
            .filter { tab ->
                needle.isEmpty() ||
                    tab.title.contains(needle, ignoreCase = true) ||
                    tab.url.contains(needle, ignoreCase = true) ||
                    tab.groupName.contains(needle, ignoreCase = true)
            }
            .toList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onBack) {
                Icon(
                    imageVector = Icons.Filled.ArrowBack,
                    contentDescription = "返回浏览器",
                )
            }
            Text(
                text = "标签页",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${normalTabs.size} 普通 · ${incognitoTabs.size} 无痕",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            SegmentedButton(
                selected = mode == TabSwitcherMode.NORMAL,
                onClick = { mode = TabSwitcherMode.NORMAL },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = {},
                label = { Text("普通 · ${normalTabs.size}") },
            )
            SegmentedButton(
                selected = mode == TabSwitcherMode.INCOGNITO,
                onClick = { mode = TabSwitcherMode.INCOGNITO },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = {},
                label = { Text("无痕 · ${incognitoTabs.size}") },
            )
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            singleLine = true,
            placeholder = { Text("搜索标签页") },
            leadingIcon = {
                Icon(imageVector = Icons.Filled.Search, contentDescription = null)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "清除搜索",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            shape = RoundedCornerShape(28.dp),
        )

        if (groups.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = groupFilter == null,
                    onClick = { groupFilter = null },
                    label = { Text("全部") },
                )
                groups.forEach { group ->
                    FilterChip(
                        selected = groupFilter == group,
                        onClick = {
                            groupFilter = if (groupFilter == group) null else group
                        },
                        label = { Text(group) },
                    )
                }
            }
        }

        if (visibleTabs.isEmpty()) {
            EmptyTabs(
                mode = mode,
                hasTabsInScope = scopedTabs.isNotEmpty(),
                onNewTab = actions.onNewTab,
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 16.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(visibleTabs, key = { it.id }) { tab ->
                    TabCard(
                        tab = tab,
                        isActive = tab.id == activeTabId,
                        menuExpanded = menuTabId == tab.id,
                        onOpenMenu = { menuTabId = tab.id },
                        onDismissMenu = { if (menuTabId == tab.id) menuTabId = null },
                        onMoveGroupRequest = { moveTarget = it },
                        actions = actions,
                    )
                }
            }
        }

        HorizontalDivider()
        BottomActions(
            mode = mode,
            recentlyClosedCount = recentlyClosedCount,
            actions = actions,
        )
    }

    moveTarget?.let { tab ->
        MoveGroupDialog(
            tab = tab,
            groups = dialogGroups,
            onDismiss = { moveTarget = null },
            onConfirm = { groupName ->
                actions.onMoveToGroup(tab.id, groupName)
                moveTarget = null
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Tab card
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TabCard(
    tab: BrowserTab,
    isActive: Boolean,
    menuExpanded: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onMoveGroupRequest: (BrowserTab) -> Unit,
    actions: TabSwitcherActions,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isActive) colors.surfaceContainerHighest else colors.surfaceVariant,
            border = if (isActive) {
                BorderStroke(2.dp, colors.primary)
            } else {
                BorderStroke(1.dp, colors.outlineVariant)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(146.dp)
                .combinedClickable(
                    onClick = { actions.onSelectTab(tab.id) },
                    onLongClick = onOpenMenu,
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = tab.title.ifBlank { "新标签页" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 26.dp),
                    )
                    if (tab.isPinned) {
                        Icon(
                            imageVector = Icons.Filled.PushPin,
                            contentDescription = "已固定",
                            modifier = Modifier.size(14.dp),
                            tint = colors.primary,
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                Text(
                    text = UrlDisplay.host(tab.url).ifBlank { "新标签页" },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tab.isIncognito) {
                        Icon(
                            imageVector = Icons.Filled.VisibilityOff,
                            contentDescription = "无痕",
                            modifier = Modifier.size(12.dp),
                            tint = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (tab.groupName != BrowserTab.DEFAULT_GROUP) {
                        GroupTag(tab.groupName)
                    } else {
                        Text(
                            text = if (tab.isPinned) "已固定" else "未分组",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (!tab.isPinned) {
            IconButton(
                onClick = { actions.onCloseTab(tab.id) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭标签页",
                    modifier = Modifier.size(16.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = onDismissMenu,
        ) {
            DropdownMenuItem(
                text = { Text(if (tab.isPinned) "取消固定" else "固定标签页") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismissMenu()
                    actions.onTogglePin(tab.id)
                },
            )
            DropdownMenuItem(
                text = { Text("移动到分组…") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.GridView,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismissMenu()
                    onMoveGroupRequest(tab)
                },
            )
            DropdownMenuItem(
                text = { Text("关闭标签页") },
                enabled = !tab.isPinned,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onDismissMenu()
                    actions.onCloseTab(tab.id)
                },
            )
        }
    }
}

@Composable
private fun GroupTag(groupName: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.height(20.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = groupName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Empty state + bottom actions
// ---------------------------------------------------------------------------

@Composable
private fun EmptyTabs(
    mode: TabSwitcherMode,
    hasTabsInScope: Boolean,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Tab,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = when {
                !hasTabsInScope && mode == TabSwitcherMode.INCOGNITO -> "没有无痕标签页"
                !hasTabsInScope -> "没有打开的标签页"
                else -> "没有匹配的标签页"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onNewTab) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("新建标签页")
        }
    }
}

@Composable
private fun BottomActions(
    mode: TabSwitcherMode,
    recentlyClosedCount: Int,
    actions: TabSwitcherActions,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = actions.onNewTab,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("新标签页")
            }
            FilledTonalButton(
                onClick = actions.onNewIncognitoTab,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Filled.VisibilityOff,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("无痕标签页")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = actions.onRestoreClosedTab,
                enabled = recentlyClosedCount > 0,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (recentlyClosedCount > 0) {
                        "恢复已关闭 ($recentlyClosedCount)"
                    } else {
                        "恢复已关闭"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = { actions.onCloseAllTabs(mode.onlyIncognito) },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (mode == TabSwitcherMode.INCOGNITO) "关闭无痕" else "全部关闭",
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Move-to-group dialog
// ---------------------------------------------------------------------------

@Composable
private fun MoveGroupDialog(
    tab: BrowserTab,
    groups: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var newGroup by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到分组") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.forEach { group ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onConfirm(group) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (group == tab.groupName) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "当前分组",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                OutlinedTextField(
                    value = newGroup,
                    onValueChange = { newGroup = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("新分组名称") },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(newGroup.trim()) },
                enabled = newGroup.isNotBlank(),
            ) {
                Text("创建并移动")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

// ---------------------------------------------------------------------------
// Preview
// ---------------------------------------------------------------------------

@Preview(showBackground = true, backgroundColor = 0xFF101418, heightDp = 780)
@Composable
private fun TabSwitcherScreenPreview() {
    AegisBrowserTheme(darkTheme = true, dynamicColor = false) {
        TabSwitcherScreen(
            tabs = listOf(
                BrowserTab(
                    id = "tab-1",
                    profileId = "profile-1",
                    title = "Aegis — 反检测浏览器",
                    url = "https://aegis.example.com/docs",
                    isPinned = true,
                    groupName = "工作",
                    canGoBack = true,
                ),
                BrowserTab(
                    id = "tab-2",
                    profileId = "profile-1",
                    title = "GitHub · 拉取请求",
                    url = "https://github.com/aegis/browser/pulls",
                    groupName = "工作",
                    blockedCount = 4,
                ),
                BrowserTab(
                    id = "tab-3",
                    profileId = "profile-1",
                    title = "Hacker News",
                    url = "https://news.ycombinator.com",
                ),
            ),
            activeTabId = "tab-1",
            recentlyClosedCount = 2,
            actions = TabSwitcherActions.NoOp,
        )
    }
}
