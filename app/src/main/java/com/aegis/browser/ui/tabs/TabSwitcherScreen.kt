package com.aegis.browser.ui.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.browser.engine.BrowserTab
import com.aegis.browser.ui.state.TabSwitcherActions
import com.aegis.browser.ui.state.TabSwitcherMode
import com.aegis.browser.ui.state.UrlDisplay

/**
 * Mixia-style One-Handed Multi-Tab Switcher:
 * - Compact list view (default, classic Mixia) + 2-column card grid toggle
 * - Normal / Incognito segmented switch + group filter chips + inline search
 * - Bottom thumb-friendly dock: Clear All, Restore Closed, Centered New Tab FAB, Layout Toggle, Back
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
    val activeIsIncognito = remember(tabs, activeTabId) {
        tabs.firstOrNull { it.id == activeTabId }?.isIncognito == true
    }
    var mode by rememberSaveable {
        mutableStateOf(if (activeIsIncognito) TabSwitcherMode.INCOGNITO else TabSwitcherMode.NORMAL)
    }
    var selectedGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var gridMode by rememberSaveable { mutableStateOf(false) }
    var confirmCloseAll by rememberSaveable { mutableStateOf(false) }
    var groupDialogTab by remember { mutableStateOf<BrowserTab?>(null) }

    val normalCount = remember(tabs) { tabs.count { !it.isIncognito } }
    val incognitoCount = remember(tabs) { tabs.count { it.isIncognito } }

    val modeTabs = remember(tabs, mode) {
        tabs.filter { it.isIncognito == mode.onlyIncognito }
    }
    val groups = remember(modeTabs) {
        modeTabs.map { it.groupName }.distinct().sorted()
    }
    val filteredTabs = remember(modeTabs, selectedGroup, searchQuery) {
        val q = searchQuery.trim()
        modeTabs
            .filter { selectedGroup == null || it.groupName == selectedGroup }
            .filter {
                q.isEmpty() ||
                    it.title.contains(q, ignoreCase = true) ||
                    it.url.contains(q, ignoreCase = true)
            }
            .sortedByDescending { it.isPinned }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top Header: Segmented Normal/Incognito + Search
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MixiaSegmentButton(
                        label = "普通窗口 ($normalCount)",
                        selected = mode == TabSwitcherMode.NORMAL,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { mode = TabSwitcherMode.NORMAL; selectedGroup = null },
                        modifier = Modifier.weight(1f),
                    )
                    MixiaSegmentButton(
                        label = "无痕窗口 ($incognitoCount)",
                        selected = mode == TabSwitcherMode.INCOGNITO,
                        accent = MaterialTheme.colorScheme.tertiary,
                        onClick = { mode = TabSwitcherMode.INCOGNITO; selectedGroup = null },
                        modifier = Modifier.weight(1f),
                    )
                }

                // Slim Search Input
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "搜索已打开标签…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            },
                        )
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Filled.Close, "清除", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }

                if (groups.size > 1) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = selectedGroup == null,
                            onClick = { selectedGroup = null },
                            label = { Text("全部", style = MaterialTheme.typography.labelSmall) },
                        )
                        groups.forEach { group ->
                            FilterChip(
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = if (selectedGroup == group) null else group },
                                label = { Text(group, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        // Tab List or 2-Column Grid
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (filteredTabs.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (mode == TabSwitcherMode.INCOGNITO) Icons.Filled.VisibilityOff else Icons.Filled.Tab,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = if (mode == TabSwitcherMode.INCOGNITO) "暂无无痕窗口" else "暂无标签页",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (gridMode) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filteredTabs, key = { it.id }) { tab ->
                        MixiaTabGridCard(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            onSelect = { actions.onSelectTab(tab.id) },
                            onClose = { actions.onCloseTab(tab.id) },
                            onTogglePin = { actions.onTogglePin(tab.id) },
                            onRequestMoveGroup = { groupDialogTab = tab },
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filteredTabs, key = { it.id }) { tab ->
                        MixiaTabListRow(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            onSelect = { actions.onSelectTab(tab.id) },
                            onClose = { actions.onCloseTab(tab.id) },
                            onTogglePin = { actions.onTogglePin(tab.id) },
                            onRequestMoveGroup = { groupDialogTab = tab },
                        )
                    }
                }
            }
        }

        // Classic Mixia One-Handed Bottom Dock
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.navigationBarsPadding()) {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = { confirmCloseAll = true },
                        enabled = modeTabs.isNotEmpty(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = "清空全部",
                            tint = if (modeTabs.isNotEmpty()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                            },
                        )
                    }

                    IconButton(
                        onClick = actions.onRestoreClosedTab,
                        enabled = recentlyClosedCount > 0,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = "恢复最近关闭",
                            tint = if (recentlyClosedCount > 0) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                            },
                        )
                    }

                    // Centered Mixia New Tab Pill Button
                    Surface(
                        onClick = {
                            if (mode == TabSwitcherMode.INCOGNITO) actions.onNewIncognitoTab() else actions.onNewTab()
                        },
                        shape = CircleShape,
                        color = if (mode == TabSwitcherMode.INCOGNITO) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "新建窗口",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    IconButton(onClick = { gridMode = !gridMode }) {
                        Icon(
                            imageVector = if (gridMode) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                            contentDescription = "切换视图",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    IconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }

    if (confirmCloseAll) {
        AlertDialog(
            onDismissRequest = { confirmCloseAll = false },
            title = { Text(if (mode.onlyIncognito) "关闭所有无痕窗口？" else "关闭所有普通窗口？") },
            text = { Text("已固定的标签页会受到保护。") },
            confirmButton = {
                TextButton(onClick = { confirmCloseAll = false; actions.onCloseAllTabs(mode.onlyIncognito) }) {
                    Text("确定关闭")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCloseAll = false }) { Text("取消") }
            },
        )
    }

    val editingTab = groupDialogTab
    if (editingTab != null) {
        var groupInput by remember(editingTab.id) { mutableStateOf(editingTab.groupName) }
        AlertDialog(
            onDismissRequest = { groupDialogTab = null },
            title = { Text("移动到标签分组") },
            text = {
                OutlinedTextField(
                    value = groupInput,
                    onValueChange = { groupInput = it },
                    singleLine = true,
                    label = { Text("分组名称") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = groupInput.trim().ifEmpty { BrowserTab.DEFAULT_GROUP }
                        actions.onMoveToGroup(editingTab.id, target)
                        groupDialogTab = null
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { groupDialogTab = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun MixiaSegmentButton(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        tonalElevation = if (selected) 1.dp else 0.dp,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MixiaTabListRow(
    tab: BrowserTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
    onRequestMoveGroup: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val host = UrlDisplay.host(tab.url).ifBlank { "主页" }
    val accent = if (tab.isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary

    Box {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = { menuExpanded = true },
                ),
            shape = RoundedCornerShape(14.dp),
            color = if (isActive) accent.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerLow,
            border = if (isActive) BorderStroke(1.2.dp, accent) else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A",
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (tab.isPinned) {
                            Icon(
                                imageVector = Icons.Filled.PushPin,
                                contentDescription = "已固定",
                                tint = accent,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = tab.title.ifBlank { host },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (tab.groupName != BrowserTab.DEFAULT_GROUP) "${tab.groupName} · $host" else host,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (!tab.isPinned) {
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭标签",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }

        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
                text = { Text(if (tab.isPinned) "取消固定" else "固定标签") },
                onClick = { menuExpanded = false; onTogglePin() },
            )
            DropdownMenuItem(
                text = { Text("移动到分组") },
                onClick = { menuExpanded = false; onRequestMoveGroup() },
            )
            if (!tab.isPinned) {
                DropdownMenuItem(
                    text = { Text("关闭窗口") },
                    onClick = { menuExpanded = false; onClose() },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MixiaTabGridCard(
    tab: BrowserTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
    onRequestMoveGroup: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val host = UrlDisplay.host(tab.url).ifBlank { "主页" }
    val accent = if (tab.isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary

    Box {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = { menuExpanded = true },
                ),
            shape = RoundedCornerShape(14.dp),
            color = if (isActive) accent.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerLow,
            border = if (isActive) BorderStroke(1.5.dp, accent) else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (tab.isPinned) {
                            Icon(Icons.Filled.PushPin, null, tint = accent, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = tab.title.ifBlank { host },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!tab.isPinned) {
                        IconButton(onClick = onClose, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Filled.Close, "关闭", modifier = Modifier.size(15.dp))
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = host,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tab.groupName != BrowserTab.DEFAULT_GROUP) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accent.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = tab.groupName,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
                text = { Text(if (tab.isPinned) "取消固定" else "固定标签") },
                onClick = { menuExpanded = false; onTogglePin() },
            )
            DropdownMenuItem(
                text = { Text("移动到分组") },
                onClick = { menuExpanded = false; onRequestMoveGroup() },
            )
        }
    }
}
