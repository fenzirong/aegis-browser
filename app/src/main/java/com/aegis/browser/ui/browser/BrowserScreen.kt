package com.aegis.browser.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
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
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.browser.data.model.BookmarkEntity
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

/**
 * Mixia-inspired Browser Shell:
 * - Ultra-clean one-handed bottom dock (Address capsule + classic 5-button Mixia nav bar)
 * - Speed Dial minimalist home page when on blank/new tab
 * - Classic 3-page 4-column Grid Menu bottom sheet (常用 / 工具箱 / 指纹与扩展)
 * - Full-focus Omnibox search overlay with instant URL/Tab suggestions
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
    bookmarks: List<BookmarkEntity> = emptyList(),
) {
    val toolbarAtBottom = settings.toolbarPosition.equals("BOTTOM", ignoreCase = true)
    var searchOverlayVisible by rememberSaveable { mutableStateOf(false) }
    var findBarVisible by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var menuSheetVisible by rememberSaveable { mutableStateOf(false) }
    var extensionSheetVisible by rememberSaveable { mutableStateOf(false) }
    var dismissedBannerId by rememberSaveable { mutableStateOf<String?>(null) }

    val enabledExtensions = remember(extensions) { extensions.filter { it.enabled } }
    val detected = activeTab?.detectedStoreExtension
    val isHomePage = activeTab == null ||
        activeTab.url.isBlank() ||
        activeTab.url.equals("about:blank", ignoreCase = true)
    val isBookmarked = remember(activeTab?.url, bookmarks) {
        val url = activeTab?.url ?: return@remember false
        bookmarks.any { it.url == url }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar mode (when user switches toolbarPosition to TOP)
            if (!toolbarAtBottom) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                ) {
                    Column(Modifier.statusBarsPadding()) {
                        MixiaAddressCapsuleRow(
                            tab = activeTab,
                            profile = activeProfile,
                            enabledExtensionCount = enabledExtensions.size,
                            onTapAddress = { searchOverlayVisible = true },
                            onTapProfile = { actions.onNavigate(AegisRoute.PROFILES) },
                            onTapExtensions = {
                                if (enabledExtensions.isEmpty()) {
                                    actions.onNavigate(AegisRoute.EXTENSIONS)
                                } else {
                                    extensionSheetVisible = true
                                }
                            },
                            onReloadOrStop = {
                                if (activeTab?.isLoading == true) actions.onStopLoading() else actions.onReload()
                            },
                        )
                        if (activeTab?.isLoading == true) {
                            MixiaProgressLine(activeTab.progress)
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            } else {
                // In classic Mixia bottom-bar mode, keep only a minimal status bar inset + slim progress line
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .statusBarsPadding(),
                ) {
                    if (activeTab?.isLoading == true) {
                        MixiaProgressLine(activeTab.progress)
                    }
                }
            }

            // Main content area: WebView or Mixia Minimalist Speed Dial Home
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // Keep WebView mounted so state isn't lost, overlay Home Page cleanly on about:blank
                webViewContent(Modifier.fillMaxSize())

                if (isHomePage) {
                    MixiaSpeedDialHome(
                        activeProfile = activeProfile,
                        settings = settings,
                        bookmarks = bookmarks,
                        enabledExtensionCount = enabledExtensions.size,
                        onOpenSearch = { searchOverlayVisible = true },
                        onOpenUrl = actions.onSubmitUrl,
                        onOpenProfiles = { actions.onNavigate(AegisRoute.PROFILES) },
                        onOpenExtensions = { actions.onNavigate(AegisRoute.EXTENSIONS) },
                    )
                }

                // Floating Find-in-Page Bar
                FloatingOverlay(
                    visible = findBarVisible,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    MixiaFindBar(
                        query = findQuery,
                        onQueryChange = {
                            findQuery = it
                            actions.onFindInPage(it)
                        },
                        onPrevious = actions.onFindPrevious,
                        onNext = actions.onFindNext,
                        onClose = {
                            findBarVisible = false
                            findQuery = ""
                            actions.onCloseFindInPage()
                        },
                    )
                }

                // Floating Chrome Web Store / Edge Add-ons One-Tap Install Banner
                val showBanner = detected != null && detected.id != dismissedBannerId && !isHomePage
                FloatingOverlay(
                    visible = showBanner,
                    enter = fadeIn() + slideInVertically { it },
                    exit = fadeOut() + slideOutVertically { it },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (detected != null) {
                        MixiaStoreInstallBanner(
                            detected = detected,
                            onInstall = { actions.onInstallDetectedExtension(detected) },
                            onDismiss = {
                                dismissedBannerId = detected.id
                                actions.onDismissInstallBanner(detected)
                            },
                        )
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
                    if (toolbarAtBottom && !isHomePage) {
                        MixiaAddressCapsuleRow(
                            tab = activeTab,
                            profile = activeProfile,
                            enabledExtensionCount = enabledExtensions.size,
                            onTapAddress = { searchOverlayVisible = true },
                            onTapProfile = { actions.onNavigate(AegisRoute.PROFILES) },
                            onTapExtensions = {
                                if (enabledExtensions.isEmpty()) {
                                    actions.onNavigate(AegisRoute.EXTENSIONS)
                                } else {
                                    extensionSheetVisible = true
                                }
                            },
                            onReloadOrStop = {
                                if (activeTab?.isLoading == true) actions.onStopLoading() else actions.onReload()
                            },
                        )
                    }
                    MixiaBottomNavBar(
                        tab = activeTab,
                        tabCount = tabs.size.coerceAtLeast(1),
                        isHomePage = isHomePage,
                        onBack = actions.onBack,
                        onForward = actions.onForward,
                        onHomeOrSearch = {
                            if (isHomePage) {
                                searchOverlayVisible = true
                            } else {
                                actions.onSubmitUrl("about:blank")
                            }
                        },
                        onOpenTabs = { actions.onNavigate(AegisRoute.TABS) },
                        onOpenMenu = {
                            actions.onOpenToolsMenu()
                            menuSheetVisible = true
                        },
                    )
                }
            }
        }

        // Full-Focus Mixia Omnibox Search Overlay
        AnimatedVisibility(
            visible = searchOverlayVisible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            MixiaSearchOverlay(
                initialText = if (isHomePage) "" else activeTab?.url.orEmpty(),
                tabs = tabs,
                bookmarks = bookmarks,
                searchEngineId = settings.searchEngineId,
                onSubmit = { input ->
                    searchOverlayVisible = false
                    actions.onSubmitUrl(input)
                },
                onSelectTab = { tabId ->
                    searchOverlayVisible = false
                    actions.onSelectTab(tabId)
                },
                onDismiss = { searchOverlayVisible = false },
            )
        }
    }

    // Classic Mixia 3-Page 4-Column Grid Menu Bottom Sheet
    if (menuSheetVisible) {
        MixiaGridMenuSheet(
            settings = settings,
            activeTab = activeTab,
            activeProfile = activeProfile,
            isBookmarked = isBookmarked,
            enabledExtensionCount = enabledExtensions.size,
            onDismiss = { menuSheetVisible = false },
            actions = actions,
            onOpenFindInPage = {
                menuSheetVisible = false
                findBarVisible = true
            },
            onOpenExtensionsSheet = {
                menuSheetVisible = false
                if (enabledExtensions.isEmpty()) {
                    actions.onNavigate(AegisRoute.EXTENSIONS)
                } else {
                    extensionSheetVisible = true
                }
            },
        )
    }

    // Extension Quick Popup Sheet
    if (extensionSheetVisible) {
        MixiaExtensionQuickSheet(
            extensions = enabledExtensions,
            onOpenPopup = { ext ->
                extensionSheetVisible = false
                actions.onOpenExtensionPopup(ext)
            },
            onManageAll = {
                extensionSheetVisible = false
                actions.onNavigate(AegisRoute.EXTENSIONS)
            },
            onDismiss = { extensionSheetVisible = false },
        )
    }
}

// ---------------------------------------------------------------------------
// Mixia Speed Dial Home Page (极简主页)
// ---------------------------------------------------------------------------

private data class QuickDialItem(
    val title: String,
    val url: String,
    val badge: String,
    val tint: Color,
    val icon: ImageVector? = null,
)

private val DefaultQuickDials = listOf(
    QuickDialItem("Google", "https://www.google.com", "G", Color(0xFF4285F4)),
    QuickDialItem("Bing", "https://www.bing.com", "B", Color(0xFF008373)),
    QuickDialItem("GitHub", "https://github.com", "GH", Color(0xFF24292F)),
    QuickDialItem("Chrome商店", "https://chromewebstore.google.com/", "C", Color(0xFFEA4335), Icons.Filled.Storefront),
    QuickDialItem("Edge商店", "https://microsoftedge.microsoft.com/addons/", "E", Color(0xFF0078D4), Icons.Filled.Extension),
    QuickDialItem("指纹检测", "https://browserleaks.com/canvas", "FP", Color(0xFF0F766E), Icons.Filled.Fingerprint),
    QuickDialItem("Pixelscan", "https://pixelscan.net/", "PS", Color(0xFF6D28D9), Icons.Filled.Security),
    QuickDialItem("CreepJS", "https://abrahamjuliot.github.io/creepjs/", "CJ", Color(0xFFD97706), Icons.Filled.Shield),
)

@Composable
private fun MixiaSpeedDialHome(
    activeProfile: FingerprintProfile?,
    settings: BrowserSettings,
    bookmarks: List<BookmarkEntity>,
    enabledExtensionCount: Int,
    onOpenSearch: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenExtensions: () -> Unit,
) {
    val hasProxy = activeProfile != null && !activeProfile.proxyType.equals("DIRECT", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top minimal status pills (Fingerprint Profile + Shield + Extensions)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onOpenProfiles,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Fingerprint,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = activeProfile?.name ?: "默认指纹",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hasProxy) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondary),
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (settings.adBlockEnabled) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "护盾已开",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Surface(
                    onClick = onOpenExtensions,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (enabledExtensionCount > 0) "扩展 $enabledExtensionCount" else "扩展",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(44.dp))

        // Minimalist Mixia-style Brand Wordmark
        Text(
            text = "Aegis",
            fontSize = 36.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.5.sp,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "极速内核 · Chrome & Edge 扩展 · 指纹隔离",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(26.dp))

        // Mixia Hero Search Pill
        Surface(
            onClick = onOpenSearch,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "搜索",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "搜索或输入网址…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = settings.searchEngineId.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(30.dp))

        // 4-Column Mixia Speed Dial Grid (Built-in + User Bookmarks)
        val combinedDials = remember(bookmarks) {
            val bookmarkDials = bookmarks.take(8).map { bm ->
                val host = UrlDisplay.host(bm.url)
                val initial = bm.title.trim().firstOrNull()?.uppercaseChar()?.toString()
                    ?: host.firstOrNull()?.uppercaseChar()?.toString()
                    ?: "★"
                QuickDialItem(
                    title = bm.title.ifBlank { host },
                    url = bm.url,
                    badge = initial,
                    tint = Color(0xFF1677FF),
                )
            }
            DefaultQuickDials + bookmarkDials
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            combinedDials.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { item ->
                        MixiaDialTile(
                            item = item,
                            onClick = { onOpenUrl(item.url) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MixiaDialTile(
    item: QuickDialItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(item.tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.icon != null) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = item.tint,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Text(
                    text = item.badge,
                    color = item.tint,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// Mixia Compact Address Capsule Row & Classic 5-Button Bottom Nav Bar
// ---------------------------------------------------------------------------

@Composable
private fun MixiaAddressCapsuleRow(
    tab: BrowserTab?,
    profile: FingerprintProfile?,
    enabledExtensionCount: Int,
    onTapAddress: () -> Unit,
    onTapProfile: () -> Unit,
    onTapExtensions: () -> Unit,
    onReloadOrStop: () -> Unit,
) {
    val hostText = remember(tab?.url, tab?.title) {
        val host = UrlDisplay.host(tab?.url.orEmpty())
        when {
            host.isNotBlank() -> host
            !tab?.title.isNullOrBlank() && tab?.title != "New Tab" -> tab?.title.orEmpty()
            else -> "搜索或输入网址"
        }
    }
    val isIncognito = tab?.isIncognito == true

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Active Fingerprint Profile mini button
        Surface(
            onClick = onTapProfile,
            shape = CircleShape,
            color = if (isIncognito) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
            },
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isIncognito) Icons.Filled.VisibilityOff else Icons.Filled.Fingerprint,
                    contentDescription = profile?.name ?: "指纹环境",
                    tint = if (isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Ultra-clean Mixia Address Pill
        Surface(
            onClick = onTapAddress,
            modifier = Modifier
                .weight(1f)
                .height(36.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (tab?.isSecure == false) Icons.Filled.Warning else Icons.Filled.Lock,
                    contentDescription = null,
                    tint = if (tab?.isSecure == false) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = hostText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if ((tab?.blockedCount ?: 0) > 0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = "${tab?.blockedCount}",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (tab?.isLoading == true) Icons.Filled.Close else Icons.Filled.Refresh,
                    contentDescription = if (tab?.isLoading == true) "停止" else "刷新",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onReloadOrStop),
                )
            }
        }

        // Extension quick button
        Surface(
            onClick = onTapExtensions,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Extension,
                    contentDescription = "扩展",
                    tint = if (enabledExtensionCount > 0) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun MixiaBottomNavBar(
    tab: BrowserTab?,
    tabCount: Int,
    isHomePage: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHomeOrSearch: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val canBack = tab?.canGoBack == true && !isHomePage
    val canForward = tab?.canGoForward == true && !isHomePage
    val isIncognito = tab?.isIncognito == true

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        IconButton(onClick = onBack, enabled = canBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = if (canBack) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                },
                modifier = Modifier.size(22.dp),
            )
        }

        IconButton(onClick = onForward, enabled = canForward) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "前进",
                tint = if (canForward) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                },
                modifier = Modifier.size(22.dp),
            )
        }

        IconButton(onClick = onHomeOrSearch) {
            Icon(
                imageVector = if (isHomePage) Icons.Filled.Search else Icons.Filled.Home,
                contentDescription = if (isHomePage) "搜索" else "主页",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp),
            )
        }

        // Classic Mixia Rounded Square Tab Counter
        IconButton(onClick = onOpenTabs) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .border(
                        width = 1.7.dp,
                        color = if (isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (tabCount > 99) "∞" else tabCount.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        IconButton(onClick = onOpenMenu) {
            Icon(
                imageVector = Icons.Filled.Menu,
                contentDescription = "菜单",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp),
            )
        }
    }
}

@Composable
private fun MixiaProgressLine(progress: Int) {
    val fraction = (progress.coerceIn(0, 100)) / 100f
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp),
        color = MaterialTheme.colorScheme.primary,
        trackColor = Color.Transparent,
    )
}

// ---------------------------------------------------------------------------
// Mixia 3-Page 4-Column Grid Menu Bottom Sheet (米侠经典九宫格菜单)
// ---------------------------------------------------------------------------

private data class GridMenuAction(
    val label: String,
    val icon: ImageVector,
    val active: Boolean = false,
    val badge: String? = null,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MixiaGridMenuSheet(
    settings: BrowserSettings,
    activeTab: BrowserTab?,
    activeProfile: FingerprintProfile?,
    isBookmarked: Boolean,
    enabledExtensionCount: Int,
    onDismiss: () -> Unit,
    actions: BrowserActions,
    onOpenFindInPage: () -> Unit,
    onOpenExtensionsSheet: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedPage by rememberSaveable { mutableIntStateOf(0) }
    val pageTitles = listOf("常用", "工具箱", "指纹与扩展")

    val commonItems = listOf(
        GridMenuAction(
            label = if (isBookmarked) "已收藏" else "加入书签",
            icon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
            active = isBookmarked,
            onClick = { onDismiss(); actions.onToggleBookmark() },
        ),
        GridMenuAction("书签", Icons.Filled.Bookmark, onClick = { onDismiss(); actions.onNavigate(AegisRoute.BOOKMARKS) }),
        GridMenuAction("历史记录", Icons.Filled.History, onClick = { onDismiss(); actions.onNavigate(AegisRoute.HISTORY) }),
        GridMenuAction("下载管理", Icons.Filled.Download, onClick = { onDismiss(); actions.onNavigate(AegisRoute.DOWNLOADS) }),
        GridMenuAction(
            label = "无痕窗口",
            icon = Icons.Filled.VisibilityOff,
            active = activeTab?.isIncognito == true,
            onClick = { onDismiss(); actions.onNewIncognitoTab() },
        ),
        GridMenuAction(
            label = "夜间模式",
            icon = Icons.Filled.DarkMode,
            active = settings.forceDarkMode,
            onClick = { onDismiss(); actions.onToggleForceDark() },
        ),
        GridMenuAction(
            label = "电脑版",
            icon = Icons.Filled.DesktopWindows,
            active = activeTab?.isDesktopMode == true,
            onClick = { onDismiss(); actions.onToggleDesktopMode() },
        ),
        GridMenuAction(
            label = "广告拦截",
            icon = Icons.Filled.Shield,
            active = settings.adBlockEnabled,
            onClick = { onDismiss(); actions.onToggleAdBlock() },
        ),
    )

    val toolboxItems = listOf(
        GridMenuAction(
            label = "阅读模式",
            icon = Icons.Filled.MenuBook,
            active = activeTab?.isReaderMode == true,
            onClick = { onDismiss(); actions.onToggleReaderMode() },
        ),
        GridMenuAction("网页翻译", Icons.Filled.Translate, onClick = { onDismiss(); actions.onTranslatePage() }),
        GridMenuAction("页内查找", Icons.Filled.Search, onClick = onOpenFindInPage),
        GridMenuAction("网页截图", Icons.Filled.PhotoCamera, onClick = { onDismiss(); actions.onCaptureScreenshot() }),
        GridMenuAction("保存 PDF", Icons.Filled.Print, onClick = { onDismiss(); actions.onSavePdf() }),
        GridMenuAction("二维码", Icons.Filled.QrCode2, onClick = { onDismiss(); actions.onShareQrCode() }),
        GridMenuAction("密码库", Icons.Filled.Password, onClick = { onDismiss(); actions.onNavigate(AegisRoute.PASSWORDS) }),
        GridMenuAction("刷新页面", Icons.Filled.Refresh, onClick = { onDismiss(); actions.onReload() }),
    )

    val powerItems = listOf(
        GridMenuAction(
            label = "指纹环境",
            icon = Icons.Filled.Fingerprint,
            active = true,
            onClick = { onDismiss(); actions.onNavigate(AegisRoute.PROFILES) },
        ),
        GridMenuAction(
            label = "扩展管理",
            icon = Icons.Filled.Extension,
            badge = if (enabledExtensionCount > 0) enabledExtensionCount.toString() else null,
            onClick = { onDismiss(); actions.onNavigate(AegisRoute.EXTENSIONS) },
        ),
        GridMenuAction(
            label = "Chrome商店",
            icon = Icons.Filled.Storefront,
            onClick = { onDismiss(); actions.onSubmitUrl("https://chromewebstore.google.com/") },
        ),
        GridMenuAction(
            label = "Edge商店",
            icon = Icons.Filled.Public,
            onClick = { onDismiss(); actions.onSubmitUrl("https://microsoftedge.microsoft.com/addons/") },
        ),
        GridMenuAction(
            label = "扩展弹窗",
            icon = Icons.Filled.Tab,
            onClick = onOpenExtensionsSheet,
        ),
        GridMenuAction(
            label = "指纹自测",
            icon = Icons.Filled.Security,
            onClick = { onDismiss(); actions.onSubmitUrl("https://browserleaks.com/canvas") },
        ),
        GridMenuAction(
            label = "新建窗口",
            icon = Icons.Filled.Language,
            onClick = { onDismiss(); actions.onNewTab() },
        ),
        GridMenuAction(
            label = "设置",
            icon = Icons.Filled.Settings,
            onClick = { onDismiss(); actions.onNavigate(AegisRoute.SETTINGS) },
        ),
    )

    val activeItems = when (selectedPage) {
        0 -> commonItems
        1 -> toolboxItems
        else -> powerItems
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // Segmented Page Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                pageTitles.forEachIndexed { idx, title ->
                    val selected = selectedPage == idx
                    Surface(
                        onClick = { selectedPage = idx },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                        tonalElevation = if (selected) 1.dp else 0.dp,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 4-Column Mixia Icon Grid
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                activeItems.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { item ->
                            MixiaMenuGridCell(
                                item = item,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))

            // Compact Footer: Active Profile Pill + Settings + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    onClick = { onDismiss(); actions.onNavigate(AegisRoute.PROFILES) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Fingerprint,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = activeProfile?.name ?: "默认指纹",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onDismiss(); actions.onNavigate(AegisRoute.SETTINGS) }) {
                        Icon(Icons.Filled.Settings, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("设置", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun MixiaMenuGridCell(
    item: GridMenuAction,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = item.onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    if (item.active) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = if (item.active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(21.dp),
            )
            if (item.badge != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp),
                ) {
                    Text(
                        text = item.badge,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (item.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// Mixia Full-Focus Search Overlay
// ---------------------------------------------------------------------------

@Composable
private fun MixiaSearchOverlay(
    initialText: String,
    tabs: List<BrowserTab>,
    bookmarks: List<BookmarkEntity>,
    searchEngineId: String,
    onSubmit: (String) -> Unit,
    onSelectTab: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf(initialText) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val suggestions = remember(query, tabs, bookmarks) {
        val trimmed = query.trim()
        buildList {
            if (trimmed.isNotEmpty()) {
                if (UrlDisplay.looksLikeUrl(trimmed)) {
                    add(
                        OmniboxSuggestion(
                            text = UrlDisplay.normalizeUrl(trimmed),
                            label = "访问网址",
                            type = OmniboxSuggestionType.URL,
                        ),
                    )
                }
                add(
                    OmniboxSuggestion(
                        text = trimmed,
                        label = "使用 ${searchEngineId.uppercase()} 搜索",
                        type = OmniboxSuggestionType.SEARCH,
                    ),
                )
            }
            tabs.filter { tab ->
                trimmed.isNotEmpty() && (
                    tab.title.contains(trimmed, ignoreCase = true) ||
                        tab.url.contains(trimmed, ignoreCase = true)
                    )
            }.take(4).forEach { tab ->
                add(
                    OmniboxSuggestion(
                        text = tab.title.ifBlank { UrlDisplay.host(tab.url) },
                        label = "切换到已打开标签 · ${UrlDisplay.prettyUrl(tab.url)}",
                        type = OmniboxSuggestionType.OPEN_TAB,
                        tabId = tab.id,
                    ),
                )
            }
            bookmarks.filter { bm ->
                trimmed.isEmpty() ||
                    bm.title.contains(trimmed, ignoreCase = true) ||
                    bm.url.contains(trimmed, ignoreCase = true)
            }.take(5).forEach { bm ->
                add(
                    OmniboxSuggestion(
                        text = bm.url,
                        label = "书签 · ${bm.title}",
                        type = OmniboxSuggestionType.URL,
                    ),
                )
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                    shape = RoundedCornerShape(21.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val target = query.trim()
                                    if (target.isNotEmpty()) onSubmit(target)
                                },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester),
                            decorationBox = { inner ->
                                if (query.isEmpty()) {
                                    Text(
                                        text = "搜索或输入网址",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            },
                        )
                        if (query.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "清除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { query = "" },
                            )
                        }
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items(suggestions) { suggestion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (suggestion.type == OmniboxSuggestionType.OPEN_TAB && suggestion.tabId != null) {
                                    onSelectTab(suggestion.tabId)
                                } else {
                                    onSubmit(suggestion.text)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = when (suggestion.type) {
                                OmniboxSuggestionType.SEARCH -> Icons.Filled.Search
                                OmniboxSuggestionType.URL -> Icons.Filled.Language
                                OmniboxSuggestionType.OPEN_TAB -> Icons.Filled.Tab
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = suggestion.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = suggestion.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Floating Find Bar, Store Install Banner & Extension Quick Sheet
// ---------------------------------------------------------------------------

/**
 * Scope-free `AnimatedVisibility` wrapper.
 *
 * The floating overlays live inside a `Box` that is itself nested in a `Column`.
 * Compose layout scopes carry a `@LayoutScopeMarker` DSL marker, so the
 * `ColumnScope.AnimatedVisibility` extension cannot be resolved from inside the
 * inner `BoxScope` lambda. Calling the animation from this scope-free helper
 * selects the top-level overload and keeps the exact same overflow/clip
 * behaviour the Mixia layout expects.
 */
@Composable
private fun FloatingOverlay(
    visible: Boolean,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(),
    exit: ExitTransition = fadeOut(),
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = enter,
        exit = exit,
    ) {
        content()
    }
}

@Composable
private fun MixiaFindBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            text = "页内查找…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                },
            )
            IconButton(onClick = onPrevious, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.KeyboardArrowUp, "上一个", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.KeyboardArrowDown, "下一个", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, "关闭", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MixiaStoreInstallBanner(
    detected: DetectedStoreExtension,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Extension,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "检测到 ${detected.storeName} 扩展",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = detected.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onInstall,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Text("一键安装", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MixiaExtensionQuickSheet(
    extensions: List<InstalledExtension>,
    onOpenPopup: (InstalledExtension) -> Unit,
    onManageAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已启用扩展 (${extensions.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onManageAll) {
                    Text("管理全部")
                }
            }
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(extensions, key = { it.id }) { ext ->
                    Surface(
                        onClick = { if (ext.defaultPopup != null) onOpenPopup(ext) else onManageAll() },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.tertiaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Extension,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ext.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "v${ext.version} · ${if (ext.defaultPopup != null) "点击打开弹窗" else "后台注入运行中"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
