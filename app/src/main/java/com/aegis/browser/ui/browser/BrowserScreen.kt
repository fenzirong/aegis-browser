package com.aegis.browser.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.engine.BrowserTab
import com.aegis.browser.engine.DetectedStoreExtension
import com.aegis.browser.ui.state.AegisRoute
import com.aegis.browser.ui.state.BrowserActions
import com.aegis.browser.ui.state.OmniboxSuggestion
import com.aegis.browser.ui.state.OmniboxSuggestionType
import com.aegis.browser.ui.state.UrlDisplay
import com.aegis.browser.ui.theme.AegisBrowserTheme

/**
 * The browser shell: chrome, live content slot, and every transient overlay.
 *
 * Fully state-driven. `settings.toolbarPosition` decides whether the chrome
 * renders above or below the content, so the same tree serves both layouts.
 *
 * @param activeTab focused tab, or `null` while the engine boots.
 * @param activeProfile fingerprint profile bound to [activeTab].
 * @param tabs every open tab, used only for omnibox tab suggestions and counts.
 * @param extensions installed extensions; disabled ones are filtered out.
 * @param webViewContent slot hosting the real Android `WebView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    settings: BrowserSettings,
    activeTab: BrowserTab?,
    activeProfile: FingerprintProfile?,
    tabs: List<BrowserTab>,
    extensions: List<InstalledExtension>,
    actions: BrowserActions,
    webViewContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val toolbarAtBottom = settings.toolbarPosition.equals("BOTTOM", ignoreCase = true)
    var findBarVisible by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var toolsVisible by rememberSaveable { mutableStateOf(false) }
    var extensionsVisible by rememberSaveable { mutableStateOf(false) }
    var dismissedBannerId by rememberSaveable { mutableStateOf<String?>(null) }

    val enabledExtensions = remember(extensions) { extensions.filter { it.enabled } }
    val detected = activeTab?.detectedStoreExtension

    val chrome: @Composable () -> Unit = {
        BrowserChrome(
            tab = activeTab,
            profile = activeProfile,
            tabs = tabs,
            enabledExtensions = enabledExtensions,
            actions = actions,
            onOpenTools = { toolsVisible = true },
            onOpenExtensions = { extensionsVisible = true },
        )
    }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!toolbarAtBottom) chrome()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            webViewContent(Modifier.fillMaxSize())

            if (findBarVisible) {
                FindInPageBar(
                    query = findQuery,
                    onQueryChange = {
                        findQuery = it
                        actions.onFindInPage(it)
                    },
                    onNext = actions.onFindNext,
                    onPrevious = actions.onFindPrevious,
                    onClose = {
                        findBarVisible = false
                        findQuery = ""
                        actions.onCloseFindInPage()
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }

            if (detected != null && dismissedBannerId != detected.id) {
                InstallStoreBanner(
                    detected = detected,
                    onInstall = { actions.onInstallDetectedExtension(detected) },
                    onDismiss = {
                        dismissedBannerId = detected.id
                        actions.onDismissInstallBanner(detected)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp),
                )
            }
        }

        if (toolbarAtBottom) chrome()
    }

    if (toolsVisible) {
        MoreToolsSheet(
            tab = activeTab,
            settings = settings,
            actions = actions,
            onOpenFindInPage = {
                toolsVisible = false
                findBarVisible = true
            },
            onDismiss = { toolsVisible = false },
        )
    }

    if (extensionsVisible) {
        ExtensionPopupSheet(
            extensions = enabledExtensions,
            onOpenPopup = { extension ->
                extensionsVisible = false
                actions.onOpenExtensionPopup(extension)
            },
            onDismiss = { extensionsVisible = false },
        )
    }
}

// ---------------------------------------------------------------------------
// Chrome
// ---------------------------------------------------------------------------

@Composable
private fun BrowserChrome(
    tab: BrowserTab?,
    profile: FingerprintProfile?,
    tabs: List<BrowserTab>,
    enabledExtensions: List<InstalledExtension>,
    actions: BrowserActions,
    onOpenTools: () -> Unit,
    onOpenExtensions: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth()) {
            if (enabledExtensions.isNotEmpty()) {
                ExtensionQuickBar(
                    extensions = enabledExtensions,
                    onOpenExtension = { extension ->
                        if (extension.defaultPopup != null) {
                            actions.onOpenExtensionPopup(extension)
                        } else {
                            onOpenExtensions()
                        }
                    },
                )
            }

            OmniboxRow(
                tab = tab,
                profile = profile,
                tabs = tabs,
                actions = actions,
            )

            if (tab != null && tab.isLoading) {
                LinearProgressIndicator(
                    progress = { tab.safeProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }

            QuickNavBar(
                tab = tab,
                tabCount = tabs.size,
                extensionCount = enabledExtensions.size,
                actions = actions,
                onOpenTools = onOpenTools,
                onOpenExtensions = onOpenExtensions,
            )
        }
    }
}

@Composable
private fun OmniboxRow(
    tab: BrowserTab?,
    profile: FingerprintProfile?,
    tabs: List<BrowserTab>,
    actions: BrowserActions,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }

    val suggestions = remember(draft, tabs, editing) {
        if (editing) buildOmniboxSuggestions(draft, tabs) else emptyList()
    }

    LaunchedEffect(editing) {
        if (editing) runCatching { focusRequester.requestFocus() }
    }

    fun submit(input: String) {
        val text = input.trim()
        editing = false
        focusManager.clearFocus()
        if (text.isNotEmpty()) actions.onSubmitUrl(text)
    }

    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colors.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (editing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit(draft) }),
                    )
                    IconButton(onClick = {
                        editing = false
                        focusManager.clearFocus()
                    }) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "取消编辑",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SecurityBadge(tab)
                    Spacer(Modifier.width(10.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                draft = tab?.url
                                    ?.takeUnless { it == BrowserTab.BLANK_URL || it.isBlank() }
                                    .orEmpty()
                                editing = true
                            },
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = tab?.title?.takeIf { it.isNotBlank() } ?: "新标签页",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = UrlDisplay.prettyUrl(tab?.url ?: "")
                                .ifBlank { "搜索或输入网址" },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val blocked = tab?.blockedCount ?: 0
                    Spacer(Modifier.width(4.dp))
                    AdBlockBadge(count = blocked, onClick = actions.onToggleAdBlock)
                    if (profile != null) {
                        Spacer(Modifier.width(4.dp))
                        ProfileChip(
                            name = profile.name,
                            onClick = { actions.onNavigate(AegisRoute.PROFILES) },
                        )
                    }
                    IconButton(
                        onClick = {
                            if (tab?.isLoading == true) actions.onStopLoading() else actions.onReload()
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (tab?.isLoading == true) {
                                Icons.Filled.Close
                            } else {
                                Icons.Filled.Refresh
                            },
                            contentDescription = if (tab?.isLoading == true) "停止加载" else "重新加载",
                            modifier = Modifier.size(20.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = editing && suggestions.isNotEmpty(),
            onDismissRequest = {
                editing = false
                focusManager.clearFocus()
            },
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .background(colors.surface),
        ) {
            suggestions.forEach { suggestion ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = suggestion.text,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = suggestion.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = suggestionIcon(suggestion.type),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    },
                    onClick = {
                        val tabId = suggestion.tabId
                        if (tabId != null) {
                            editing = false
                            focusManager.clearFocus()
                            actions.onSelectTab(tabId)
                        } else {
                            submit(suggestion.text)
                        }
                    },
                )
            }
        }
    }
}

private fun suggestionIcon(type: OmniboxSuggestionType): ImageVector = when (type) {
    OmniboxSuggestionType.SEARCH -> Icons.Filled.Search
    OmniboxSuggestionType.URL -> Icons.Filled.Language
    OmniboxSuggestionType.OPEN_TAB -> Icons.Filled.Tab
}

/**
 * Search / URL / open-tab suggestions derived purely from local state.
 *
 * Kept in the UI layer on purpose: the repository resolves navigation, this
 * only decides what the dropdown offers.
 */
private fun buildOmniboxSuggestions(
    query: String,
    tabs: List<BrowserTab>,
): List<OmniboxSuggestion> {
    val value = query.trim()
    if (value.isEmpty()) return emptyList()

    val out = mutableListOf<OmniboxSuggestion>()
    out += OmniboxSuggestion(
        text = value,
        label = "搜索“$value”",
        type = OmniboxSuggestionType.SEARCH,
    )
    if (UrlDisplay.looksLikeUrl(value)) {
        out += OmniboxSuggestion(
            text = UrlDisplay.normalizeUrl(value),
            label = "打开网址",
            type = OmniboxSuggestionType.URL,
        )
    }
    tabs.asSequence()
        .filter { candidate ->
            candidate.title.contains(value, ignoreCase = true) ||
                candidate.url.contains(value, ignoreCase = true)
        }
        .take(3)
        .forEach { candidate ->
            out += OmniboxSuggestion(
                text = UrlDisplay.prettyUrl(candidate.url),
                label = "已打开的标签页 · ${candidate.title}",
                type = OmniboxSuggestionType.OPEN_TAB,
                tabId = candidate.id,
            )
        }
    return out.distinctBy { it.type to it.text }
}

@Composable
private fun SecurityBadge(tab: BrowserTab?) {
    val secure = tab?.isSecure ?: true
    Icon(
        imageVector = if (secure) Icons.Filled.Lock else Icons.Filled.Warning,
        contentDescription = if (secure) "安全连接 (HTTPS)" else "不安全的连接",
        modifier = Modifier.size(16.dp),
        tint = if (secure) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.error
        },
    )
}

@Composable
private fun AdBlockBadge(count: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .height(24.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Shield,
                contentDescription = "已拦截 $count 条请求",
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun ProfileChip(name: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .height(24.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Fingerprint,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 92.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickNavBar(
    tab: BrowserTab?,
    tabCount: Int,
    extensionCount: Int,
    actions: BrowserActions,
    onOpenTools: () -> Unit,
    onOpenExtensions: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        NavIcon(
            icon = Icons.Filled.ArrowBack,
            label = "后退",
            enabled = tab?.canGoBack == true,
            onClick = actions.onBack,
        )
        NavIcon(
            icon = Icons.Filled.ArrowForward,
            label = "前进",
            enabled = tab?.canGoForward == true,
            onClick = actions.onForward,
        )
        NavIcon(
            icon = Icons.Filled.Home,
            label = "主页 / 新标签页",
            enabled = true,
            onClick = actions.onNewTab,
        )

        IconButton(onClick = onOpenExtensions) {
            BadgedBox(badge = {
                if (extensionCount > 0) Badge { Text(extensionCount.toString()) }
            }) {
                Icon(
                    imageVector = Icons.Filled.Extension,
                    contentDescription = "扩展",
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        IconButton(onClick = { actions.onNavigate(AegisRoute.TABS) }) {
            BadgedBox(badge = {
                if (tabCount > 0) Badge { Text(tabCount.toString()) }
            }) {
                Icon(
                    imageVector = Icons.Filled.Tab,
                    contentDescription = "标签页",
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        IconButton(onClick = {
            actions.onOpenToolsMenu()
            onOpenTools()
        }) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "更多",
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun NavIcon(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(22.dp),
            tint = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Extension quick bar
// ---------------------------------------------------------------------------

@Composable
private fun ExtensionQuickBar(
    extensions: List<InstalledExtension>,
    onOpenExtension: (InstalledExtension) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(extensions, key = { it.id }) { extension ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .height(30.dp)
                    .clickable { onOpenExtension(extension) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Extension,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = extension.name.take(16),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Find in page
// ---------------------------------------------------------------------------

@Composable
private fun FindInPageBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            TextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("在页面中查找") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            IconButton(onClick = onPrevious) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = "上一个",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onNext) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "下一个",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭查找",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Install banner
// ---------------------------------------------------------------------------

@Composable
private fun InstallStoreBanner(
    detected: DetectedStoreExtension,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Extension,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "安装到 Aegis",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = "在 ${detected.storeName} 发现可安装扩展",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onInstall,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text("安装")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "忽略",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// More tools sheet
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreToolsSheet(
    tab: BrowserTab?,
    settings: BrowserSettings,
    actions: BrowserActions,
    onOpenFindInPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            SheetTitle(icon = Icons.Filled.Tune, title = "工具与选项")

            SheetToggle(
                icon = Icons.Filled.DesktopWindows,
                title = "桌面模式",
                checked = tab?.isDesktopMode == true,
                onToggle = actions.onToggleDesktopMode,
            )
            SheetToggle(
                icon = Icons.Filled.MenuBook,
                title = "阅读模式",
                checked = tab?.isReaderMode == true,
                onToggle = actions.onToggleReaderMode,
            )
            SheetToggle(
                icon = Icons.Filled.VisibilityOff,
                title = "强制深色",
                checked = settings.forceDarkMode,
                onToggle = actions.onToggleForceDark,
            )
            SheetToggle(
                icon = Icons.Filled.Shield,
                title = "广告与跟踪拦截",
                checked = settings.adBlockEnabled,
                onToggle = actions.onToggleAdBlock,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SheetAction(
                icon = Icons.Filled.BookmarkBorder,
                title = "收藏此页面",
                onClick = {
                    actions.onToggleBookmark()
                    onDismiss()
                },
            )
            SheetAction(
                icon = Icons.Filled.Translate,
                title = "翻译页面",
                onClick = {
                    actions.onTranslatePage()
                    onDismiss()
                },
            )
            SheetAction(
                icon = Icons.Filled.Search,
                title = "在页面中查找",
                onClick = onOpenFindInPage,
            )
            SheetAction(
                icon = Icons.Filled.PhotoCamera,
                title = "截图",
                onClick = {
                    actions.onCaptureScreenshot()
                    onDismiss()
                },
            )
            SheetAction(
                icon = Icons.Filled.Print,
                title = "打印 / 保存为 PDF",
                onClick = {
                    actions.onSavePdf()
                    onDismiss()
                },
            )
            SheetAction(
                icon = Icons.Filled.QrCode2,
                title = "分享二维码",
                onClick = {
                    actions.onShareQrCode()
                    onDismiss()
                },
            )
            SheetAction(
                icon = Icons.Filled.VisibilityOff,
                title = "新建无痕标签页",
                onClick = {
                    actions.onNewIncognitoTab()
                    onDismiss()
                },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SheetAction(
                icon = Icons.Filled.BookmarkBorder,
                title = "书签",
                onClick = { actions.onNavigate(AegisRoute.BOOKMARKS) },
            )
            SheetAction(
                icon = Icons.Filled.History,
                title = "历史记录",
                onClick = { actions.onNavigate(AegisRoute.HISTORY) },
            )
            SheetAction(
                icon = Icons.Filled.Download,
                title = "下载",
                onClick = { actions.onNavigate(AegisRoute.DOWNLOADS) },
            )
            SheetAction(
                icon = Icons.Filled.Password,
                title = "密码保险库",
                onClick = { actions.onNavigate(AegisRoute.PASSWORDS) },
            )
            SheetAction(
                icon = Icons.Filled.Fingerprint,
                title = "指纹档案",
                onClick = { actions.onNavigate(AegisRoute.PROFILES) },
            )
            SheetAction(
                icon = Icons.Filled.Extension,
                title = "扩展",
                onClick = { actions.onNavigate(AegisRoute.EXTENSIONS) },
            )
            SheetAction(
                icon = Icons.Filled.Settings,
                title = "设置",
                onClick = { actions.onNavigate(AegisRoute.SETTINGS) },
            )
        }
    }
}

@Composable
private fun SheetTitle(icon: ImageVector, title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SheetToggle(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------------------
// Extension popup sheet
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtensionPopupSheet(
    extensions: List<InstalledExtension>,
    onOpenPopup: (InstalledExtension) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            SheetTitle(icon = Icons.Filled.Extension, title = "扩展")

            if (extensions.isEmpty()) {
                Text(
                    text = "尚未安装任何扩展",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            } else {
                extensions.forEach { extension ->
                    val hasPopup = extension.defaultPopup != null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = hasPopup) { onOpenPopup(extension) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = extension.name.firstOrNull()?.uppercase() ?: "?",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = extension.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "v${extension.version} · ${extension.source}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (hasPopup) {
                            TextButton(onClick = { onOpenPopup(extension) }) {
                                Text("打开")
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Preview
// ---------------------------------------------------------------------------

@Preview(showBackground = true, backgroundColor = 0xFF101418, heightDp = 760)
@Composable
private fun BrowserScreenPreview() {
    AegisBrowserTheme(darkTheme = true, dynamicColor = false) {
        BrowserScreen(
            settings = BrowserSettings(toolbarPosition = "BOTTOM"),
            activeTab = BrowserTab(
                id = "tab-1",
                profileId = "profile-1",
                title = "Aegis — 反检测浏览器文档",
                url = "https://docs.aegis.example.com/guides/quickstart",
                isLoading = true,
                progress = 64,
                canGoBack = true,
                canGoForward = false,
                blockedCount = 12,
                isSecure = true,
                detectedStoreExtension = DetectedStoreExtension(
                    id = "cjpalhdlnbpafiamejdnhcphjbkeiagm",
                    storeName = "Chrome Web Store",
                    url = "https://chromewebstore.google.com/detail/cjpalhdlnbpafiamejdnhcphjbkeiagm",
                ),
            ),
            activeProfile = FingerprintProfile(
                id = "profile-1",
                name = "美国 · Windows 11",
                seed = 42L,
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
            ),
            tabs = emptyList(),
            extensions = listOf(
                InstalledExtension(
                    id = "ublock",
                    name = "uBlock Origin",
                    version = "1.59.0",
                    installPath = "/files/extensions/ublock",
                    defaultPopup = "popup-fenix.html",
                ),
            ),
            actions = BrowserActions.NoOp,
            webViewContent = { contentModifier ->
                Box(contentModifier.background(Color(0xFF0B1016)))
            },
        )
    }
}
