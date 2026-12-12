package com.aegis.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModelProvider
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.di.AppContainer
import com.aegis.browser.engine.AegisWebChromeClient
import com.aegis.browser.engine.BrowserTab
import com.aegis.browser.ui.BrowserViewModel
import com.aegis.browser.ui.browser.BrowserScreen
import com.aegis.browser.ui.components.QrShareDialog
import com.aegis.browser.ui.extensions.ExtensionManagerScreen
import com.aegis.browser.ui.library.BookmarksScreen
import com.aegis.browser.ui.library.DownloadsScreen
import com.aegis.browser.ui.library.HistoryScreen
import com.aegis.browser.ui.library.PasswordVaultScreen
import com.aegis.browser.ui.profiles.ProfileEditorDialog
import com.aegis.browser.ui.profiles.ProfileManagerScreen
import com.aegis.browser.ui.settings.SettingsScreen
import com.aegis.browser.ui.state.AegisRoute
import com.aegis.browser.ui.state.BrowserActions
import com.aegis.browser.ui.state.TabSwitcherActions
import com.aegis.browser.ui.tabs.TabSwitcherScreen
import com.aegis.browser.ui.theme.AegisBrowserTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The single Activity.
 *
 * Hosts one [BrowserViewModel] for the whole process, forwards `ACTION_VIEW` and
 * `<input type=file>` results into it, and renders exactly one [AegisRoute] at a
 * time.
 */
class MainActivity : ComponentActivity() {

    private val container: AppContainer
        get() = (application as AegisApplication).container

    private lateinit var viewModel: BrowserViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel = ViewModelProvider(
            this,
            BrowserViewModel.factory(container),
        )[BrowserViewModel::class.java]

        // Registered before the Activity reaches STARTED, which is the contract
        // `registerForActivityResult` requires.
        val fileChooser = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            viewModel.handleFileChooserResult(
                AegisWebChromeClient.REQUEST_CODE_FILE_CHOOSER,
                result.resultCode,
                result.data,
            )
        }
        viewModel.fileChooserLauncher = AegisWebChromeClient.FileChooserLauncher { intent ->
            runCatching { fileChooser.launch(intent) }.isSuccess
        }

        viewModel.attachHost(this)

        setContent {
            val settings by viewModel.settings.collectAsState()
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            AegisBrowserTheme(darkTheme = settings.forceDarkMode || systemDark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AegisApp(viewModel = viewModel, onExit = { finish() })
                }
            }
        }

        handleViewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleViewIntent(intent)
    }

    override fun onDestroy() {
        viewModel.detachHost()
        super.onDestroy()
    }

    /** Opens an incoming `ACTION_VIEW` URL in the browser. */
    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val url = intent.dataString?.takeIf { it.isNotBlank() } ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        viewModel.openUrl(url)
    }
}

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

@Composable
private fun AegisApp(
    viewModel: BrowserViewModel,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val route by viewModel.currentRoute.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val tabs by viewModel.tabs.collectAsState()
    val activeTabId by viewModel.activeTabId.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val extensions by viewModel.extensions.collectAsState()
    val extensionStatus by viewModel.extensionStatus.collectAsState()
    val recentlyClosed by viewModel.recentlyClosedTabs.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val history by viewModel.history.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val credentials by viewModel.credentials.collectAsState()
    val qrShareUrl by viewModel.qrShareUrl.collectAsState()
    val popupExtension by viewModel.activePopupExtension.collectAsState()
    val fullscreenView by viewModel.fullscreenView.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()

    val activeTab: BrowserTab? = remember(tabs, activeTabId) {
        tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    }

    var editingProfile by remember { mutableStateOf<FingerprintProfile?>(null) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(statusMessage) {
        val message = statusMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.clearStatusMessage()
    }

    // ------------------------------------------------------------- SAF picks

    var pendingOpen by remember { mutableStateOf<((Uri) -> Unit)?>(null) }
    val openPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val handler = pendingOpen
        pendingOpen = null
        if (uri != null && handler != null) handler(uri)
    }

    var pendingCreateJson by remember { mutableStateOf<((Uri) -> Unit)?>(null) }
    val createJsonPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(JSON_MIME),
    ) { uri ->
        val handler = pendingCreateJson
        pendingCreateJson = null
        if (uri != null && handler != null) handler(uri)
    }

    var pendingCreateHtml by remember { mutableStateOf<((Uri) -> Unit)?>(null) }
    val createHtmlPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(HTML_MIME),
    ) { uri ->
        val handler = pendingCreateHtml
        pendingCreateHtml = null
        if (uri != null && handler != null) handler(uri)
    }

    fun pickOpen(mime: String, handler: (Uri) -> Unit) {
        pendingOpen = handler
        openPicker.launch(arrayOf(mime))
    }

    fun createJson(suggestedName: String, handler: (Uri) -> Unit) {
        pendingCreateJson = handler
        createJsonPicker.launch(suggestedName)
    }

    fun createHtml(suggestedName: String, handler: (Uri) -> Unit) {
        pendingCreateHtml = handler
        createHtmlPicker.launch(suggestedName)
    }

    fun readText(uri: Uri, handler: (String) -> Unit) {
        scope.launch {
            val text = withContext(Dispatchers.IO) { DocumentIo.readText(context, uri) }
            if (text != null) handler(text)
        }
    }

    fun readBytes(uri: Uri, handler: (ByteArray) -> Unit) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { DocumentIo.readBytes(context, uri) }
            if (bytes != null) handler(bytes)
        }
    }

    fun writeText(uri: Uri, payload: () -> String) {
        scope.launch {
            withContext(Dispatchers.IO) { DocumentIo.writeText(context, uri, payload()) }
        }
    }

    // --------------------------------------------------------------- actions

    val browserActions = remember(viewModel) {
        BrowserActions(
            onNavigate = viewModel::navigate,
            onSubmitUrl = viewModel::submitOmnibox,
            onSelectTab = viewModel::selectTab,
            onBack = viewModel::goBack,
            onForward = viewModel::goForward,
            onReload = viewModel::reload,
            onStopLoading = viewModel::stopLoading,
            onNewTab = { viewModel.newTab() },
            onNewIncognitoTab = { viewModel.newIncognitoTab() },
            onToggleDesktopMode = viewModel::toggleDesktopMode,
            onToggleReaderMode = viewModel::toggleReaderMode,
            onToggleForceDark = viewModel::toggleForceDark,
            onToggleAdBlock = viewModel::toggleAdBlock,
            onOpenToolsMenu = {},
            onInstallDetectedExtension = viewModel::installDetectedExtension,
            onDismissInstallBanner = viewModel::dismissInstallBanner,
            onOpenExtensionPopup = viewModel::openExtensionPopup,
            onShareQrCode = viewModel::shareQrCode,
            onSavePdf = viewModel::savePdf,
            onCaptureScreenshot = viewModel::captureScreenshot,
            onTranslatePage = viewModel::translatePage,
            onFindInPage = viewModel::findInPage,
            onFindNext = viewModel::findNext,
            onFindPrevious = viewModel::findPrevious,
            onCloseFindInPage = viewModel::closeFindInPage,
            onToggleBookmark = viewModel::toggleBookmark,
        )
    }

    val tabActions = remember(viewModel) {
        TabSwitcherActions(
            onSelectTab = viewModel::selectTab,
            onCloseTab = viewModel::closeTab,
            onTogglePin = viewModel::togglePin,
            onMoveToGroup = { tabId, group -> viewModel.moveToGroup(tabId, group) },
            onNewTab = { viewModel.newTab() },
            onNewIncognitoTab = { viewModel.newIncognitoTab() },
            onRestoreClosedTab = viewModel::restoreClosedTab,
            onCloseAllTabs = { incognitoOnly -> viewModel.closeAllTabs(incognitoOnly) },
            onBack = viewModel::showBrowser,
        )
    }

    // ------------------------------------------------------------------ back

    BackHandler(enabled = true) {
        when {
            popupExtension != null -> viewModel.dismissExtensionPopup()
            qrShareUrl != null -> viewModel.dismissQrShare()
            editingProfile != null -> editingProfile = null
            fullscreenView != null -> viewModel.exitFullscreen()
            route != AegisRoute.BROWSER -> viewModel.showBrowser()
            activeTab?.canGoBack == true -> viewModel.goBack()
            else -> onExit()
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (route) {
            AegisRoute.BROWSER -> BrowserScreen(
                settings = settings,
                activeTab = activeTab,
                activeProfile = activeProfile,
                tabs = tabs,
                extensions = extensions,
                actions = browserActions,
                webViewContent = { modifier -> WebViewHost(viewModel, modifier) },
                bookmarks = bookmarks,
            )

            AegisRoute.TABS -> TabSwitcherScreen(
                tabs = tabs,
                activeTabId = activeTabId,
                recentlyClosedCount = recentlyClosed.size,
                actions = tabActions,
            )

            AegisRoute.PROFILES -> ProfileManagerScreen(
                profiles = profiles,
                activeProfileId = activeProfile?.id.orEmpty(),
                onBack = viewModel::showBrowser,
                onOpenUrl = { url -> viewModel.openUrl(url) },
                onSwitchProfile = viewModel::switchProfile,
                onLaunchProfile = viewModel::launchProfile,
                onCreateRandomProfile = viewModel::createRandomProfile,
                onEditProfile = { profile -> editingProfile = profile },
                onCloneProfile = viewModel::cloneProfile,
                onDeleteProfile = viewModel::deleteProfile,
                onExportProfiles = {
                    createJson(PROFILES_FILE) { uri -> writeText(uri, viewModel::exportProfilesJson) }
                },
                onImportProfiles = {
                    pickOpen(JSON_MIME) { uri -> readText(uri, viewModel::importProfilesJson) }
                },
            )

            AegisRoute.EXTENSIONS -> ExtensionManagerScreen(
                extensions = extensions,
                status = extensionStatus,
                onBack = viewModel::showBrowser,
                onOpenUrl = { url -> viewModel.openUrl(url) },
                onInstallFromInput = viewModel::installExtension,
                onInstallLocalFile = {
                    pickOpen(ANY_MIME) { uri ->
                        readBytes(uri) { bytes ->
                            val name = DocumentIo.displayName(context, uri) ?: EXTENSION_FALLBACK_NAME
                            viewModel.installExtensionFromBytes(bytes, name)
                        }
                    }
                },
                onToggleEnabled = viewModel::setExtensionEnabled,
                onOpenPopup = viewModel::openExtensionPopup,
                onOpenOptions = viewModel::openExtensionOptions,
                onUninstall = viewModel::uninstallExtension,
            )

            AegisRoute.BOOKMARKS -> BookmarksScreen(
                bookmarks = bookmarks,
                onOpenBookmark = { bookmark -> viewModel.openUrl(bookmark.url) },
                onSaveBookmark = viewModel::saveBookmark,
                onDeleteBookmark = viewModel::deleteBookmark,
                onImportBookmarks = {
                    pickOpen(HTML_MIME) { uri -> readText(uri, viewModel::importBookmarksHtml) }
                },
                onExportBookmarks = {
                    createHtml(BOOKMARKS_FILE) { uri ->
                        writeText(uri, viewModel::exportBookmarksHtml)
                    }
                },
            )

            AegisRoute.HISTORY -> HistoryScreen(
                entries = history,
                currentProfileId = activeProfile?.id.orEmpty(),
                onOpenHistory = { entry -> viewModel.openUrl(entry.url) },
                onDeleteEntry = viewModel::deleteHistory,
                onClearAll = viewModel::clearHistory,
            )

            AegisRoute.DOWNLOADS -> DownloadsScreen(
                downloads = downloads,
                onOpenDownload = viewModel::openDownload,
                onDeleteDownload = viewModel::deleteDownload,
            )

            AegisRoute.PASSWORDS -> PasswordVaultScreen(
                credentials = credentials,
                onDecryptPassword = viewModel::decryptPassword,
                onSaveCredential = { origin, username, password ->
                    viewModel.saveCredential(origin, username, password)
                },
                onDeleteCredential = viewModel::deleteCredential,
            )

            AegisRoute.SETTINGS -> SettingsScreen(
                settings = settings,
                appVersion = APP_VERSION,
                onSettingsChange = viewModel::updateSettings,
                onExportBackup = {
                    createJson(BACKUP_FILE) { uri -> writeText(uri, viewModel::exportBackupJson) }
                },
                onImportBackup = {
                    pickOpen(JSON_MIME) { uri -> readText(uri, viewModel::importBackupJson) }
                },
                onBack = viewModel::showBrowser,
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        )

        // ----------------------------------------------------------- dialogs

        popupExtension?.let { extension ->
            ExtensionPopupDialog(
                viewModel = viewModel,
                extension = extension,
                onDismiss = viewModel::dismissExtensionPopup,
            )
        }

        qrShareUrl?.let { url ->
            QrShareDialog(url = url, onDismiss = viewModel::dismissQrShare)
        }

        editingProfile?.let { profile ->
            ProfileEditorDialog(
                profile = profile,
                onDismiss = { editingProfile = null },
                onSave = { saved ->
                    viewModel.updateProfile(saved)
                    editingProfile = null
                },
                onTestProxy = { draft, callback -> viewModel.testProxy(draft, callback) },
                onImportCookies = { loaded ->
                    pickOpen(ANY_MIME) { uri -> readText(uri, loaded) }
                },
                onExportCookies = { draft ->
                    createJson(COOKIES_FILE) { uri -> writeText(uri) { draft.cookiesJson } }
                },
            )
        }

        fullscreenView?.let { view ->
            FullscreenVideoOverlay(view = view, onExit = viewModel::exitFullscreen)
        }
    }
}

// ---------------------------------------------------------------------------
// WebView host
// ---------------------------------------------------------------------------

/**
 * Attaches the active tab's `WebView` to the Compose tree.
 *
 * A `FrameLayout` is the stable host rather than the WebView itself, so switching
 * tabs only swaps children; returning a new WebView from `factory` would tear
 * down and rebuild the whole view hierarchy on every tab change.
 */
@Composable
private fun WebViewHost(viewModel: BrowserViewModel, modifier: Modifier) {
    val webView by viewModel.activeWebView.collectAsState()

    AndroidView(
        modifier = modifier,
        factory = { context -> FrameLayout(context) },
        update = { frame ->
            val target: WebView? = webView
            if (target == null) {
                frame.removeAllViews()
                return@AndroidView
            }
            if (target.parent === frame && frame.childCount == 1) return@AndroidView
            (target.parent as? ViewGroup)?.removeView(target)
            frame.removeAllViews()
            frame.addView(
                target,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        },
    )
}

// ---------------------------------------------------------------------------
// Overlays
// ---------------------------------------------------------------------------

/**
 * Renders an extension's `default_popup` page in a modal WebView.
 *
 * The page is a real `chrome-extension://` document, resolved by
 * [com.aegis.browser.engine.AegisWebViewClient] from the extracted package, and
 * it talks to the host through `window.AegisBridge`.
 */
@Composable
private fun ExtensionPopupDialog(
    viewModel: BrowserViewModel,
    extension: InstalledExtension,
    onDismiss: () -> Unit,
) {
    val webView = remember(extension.id) { viewModel.buildExtensionPopupWebView(extension) }

    DisposableEffect(extension.id) {
        onDispose { viewModel.destroyWebView(webView) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp),
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 6.dp,
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = extension.name,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(460.dp),
                ) {
                    if (webView != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { webView },
                        )
                    } else {
                        Text(
                            text = "该扩展没有可显示的弹出页",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                TextButton(
                    onClick = {
                        viewModel.openExtensionOptions(extension)
                        onDismiss()
                    },
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                ) {
                    Text("扩展选项")
                }
            }
        }
    }
}

/** Full-bleed surface for an HTML5 `<video>` that requested fullscreen. */
@Composable
private fun FullscreenVideoOverlay(view: View, onExit: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                FrameLayout(context).apply {
                    addView(
                        view,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
            },
        )
        IconButton(
            onClick = onExit,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "退出全屏",
                tint = Color.White,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// SAF helpers
// ---------------------------------------------------------------------------

/** Thin, exception-safe wrapper around `ContentResolver` stream access. */
private object DocumentIo {

    fun readText(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.bufferedReader(Charsets.UTF_8).readText()
        }
    }.getOrNull()

    fun readBytes(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream -> stream.readBytes() }
    }.getOrNull()

    fun writeText(context: Context, uri: Uri, payload: String): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
            stream.write(payload.toByteArray(Charsets.UTF_8))
        }
        true
    }.getOrDefault(false)

    /** Best-effort file name for a picked document. */
    fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/** Shown by `SettingsScreen`; `BuildConfig` is disabled for this module. */
private const val APP_VERSION = "0.1.0"

private const val JSON_MIME = "application/json"
private const val HTML_MIME = "text/html"
private const val ANY_MIME = "*/*"

private const val PROFILES_FILE = "aegis-profiles.json"
private const val BACKUP_FILE = "aegis-backup.json"
private const val BOOKMARKS_FILE = "aegis-bookmarks.html"
private const val COOKIES_FILE = "aegis-cookies.json"
private const val EXTENSION_FALLBACK_NAME = "package.crx"
