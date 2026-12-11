package com.aegis.browser.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.DownloadEntity
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.HistoryEntity
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.data.model.SavedCredential
import com.aegis.browser.di.AppContainer
import com.aegis.browser.engine.AegisWebChromeClient
import com.aegis.browser.engine.AegisWebViewClient
import com.aegis.browser.engine.BrowserTab
import com.aegis.browser.engine.DetectedStoreExtension
import com.aegis.browser.engine.PageExportHelper
import com.aegis.browser.extensions.ExtensionApiBridge
import com.aegis.browser.features.BackupManager
import com.aegis.browser.features.PageEnhancerScripts
import com.aegis.browser.fingerprint.ProfileManager
import com.aegis.browser.ui.extensions.ExtensionUiStatus
import com.aegis.browser.ui.state.AegisRoute
import com.aegis.browser.ui.state.OmniboxSuggestion
import com.aegis.browser.ui.state.OmniboxSuggestionType
import com.aegis.browser.ui.state.UrlDisplay
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The single state holder behind the Compose shell.
 *
 * Responsibilities, in order of importance:
 *
 *  1. **Owns the live `WebView` per tab.** `TabManager` is the source of truth
 *     for tab *state*; this class keeps a `tabId -> WebView` map in sync with it,
 *     building new views through [com.aegis.browser.engine.AegisWebViewFactory]
 *     and destroying them (with their document-start scripts revoked) when a tab
 *     disappears.
 *  2. **Projects every repository into a `StateFlow`** so screens stay pure
 *     functions of state.
 *  3. **Implements the UI callbacks** declared by `BrowserActions`,
 *     `TabSwitcherActions` and the library screens.
 *
 * The ViewModel never holds an `Activity` beyond the lifetime signalled by
 * [attachHost] / [detachHost]; a WebView created before a host is attached falls
 * back to the application context.
 */
class BrowserViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val tabManager = container.tabManager

    private val backupManager = BackupManager()

    // ------------------------------------------------------------- route + ui

    private val _currentRoute = MutableStateFlow(AegisRoute.BROWSER)

    /** Top-level destination currently rendered by the Compose root. */
    val currentRoute: StateFlow<AegisRoute> = _currentRoute.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)

    /** Transient user-facing message; the host shows and then clears it. */
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _extensionStatus = MutableStateFlow<ExtensionUiStatus?>(null)

    /** Result of the last install action, rendered by the extensions screen. */
    val extensionStatus: StateFlow<ExtensionUiStatus?> = _extensionStatus.asStateFlow()

    private val _suggestions = MutableStateFlow<List<OmniboxSuggestion>>(emptyList())

    /** Omnibox autocomplete rows; empty while the field is not being edited. */
    val suggestions: StateFlow<List<OmniboxSuggestion>> = _suggestions.asStateFlow()

    private val _activePopupExtension = MutableStateFlow<InstalledExtension?>(null)

    /** Extension whose `default_popup` is rendered in the modal WebView. */
    val activePopupExtension: StateFlow<InstalledExtension?> = _activePopupExtension.asStateFlow()

    private val _qrShareUrl = MutableStateFlow<String?>(null)

    /** URL to render as a QR code, or `null` when the dialog is dismissed. */
    val qrShareUrl: StateFlow<String?> = _qrShareUrl.asStateFlow()

    private val _fullscreenView = MutableStateFlow<View?>(null)

    /** HTML5 video surface pushed by [AegisWebChromeClient], if any. */
    val fullscreenView: StateFlow<View?> = _fullscreenView.asStateFlow()

    // ------------------------------------------------------------------ data

    /** Global settings, kept hot so the toolbar renders immediately. */
    val settings: StateFlow<BrowserSettings> = container.settingsRepository.settingsFlow
        .stateIn(scope, SharingStarted.Eagerly, container.settingsSnapshot)

    /** Every persisted fingerprint profile. */
    val profiles: StateFlow<List<FingerprintProfile>> = container.profileManager
        .observeProfiles()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The profile the browser is currently running as. */
    val activeProfile: StateFlow<FingerprintProfile?> = combine(profiles, settings) { list, current ->
        list.firstOrNull { it.id == current.activeProfileId }
            ?: list.firstOrNull { it.isDefault }
            ?: list.firstOrNull()
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Installed extensions, newest first. */
    val extensions: StateFlow<List<InstalledExtension>> = container.extensionManager
        .observeExtensions()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Every open tab, pinned block first. */
    val tabs: StateFlow<List<BrowserTab>> = tabManager.tabs

    /** Id of the focused tab, or `null` when the strip is empty. */
    val activeTabId: StateFlow<String?> = tabManager.activeTabId

    /** Closed-tab stack, most recent first. */
    val recentlyClosedTabs: StateFlow<List<BrowserTab>> = tabManager.recentlyClosedTabs

    val bookmarks: StateFlow<List<BookmarkEntity>> = container.database.bookmarkDao()
        .observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val history: StateFlow<List<HistoryEntity>> = container.database.historyDao()
        .observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val downloads: StateFlow<List<DownloadEntity>> = container.downloadManagerService
        .observeDownloads()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val credentials: StateFlow<List<SavedCredential>> = container.database.credentialDao()
        .observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    // -------------------------------------------------------------- webviews

    private val webViews = LinkedHashMap<String, WebView>()

    private val chromeClients = HashMap<String, AegisWebChromeClient>()

    private val _activeWebView = MutableStateFlow<WebView?>(null)

    /** WebView bound to the focused tab; what the Compose host attaches. */
    val activeWebView: StateFlow<WebView?> = _activeWebView.asStateFlow()

    /**
     * Launch hook for `<input type=file>`; supplied by the hosting Activity.
     *
     * Read lazily on every picker request, so attaching the host after the first
     * WebView was built still works.
     */
    var fileChooserLauncher: AegisWebChromeClient.FileChooserLauncher? = null

    private val delegatingFileChooser =
        AegisWebChromeClient.FileChooserLauncher { intent ->
            fileChooserLauncher?.launch(intent) ?: false
        }

    private var hostContext: Context? = null

    private var hostActivity: Activity? = null

    private var started = false

    init {
        scope.launch {
            tabManager.tabs.collect { tabs ->
                if (hostContext == null) return@collect
                val live = tabs.mapTo(HashSet()) { it.id }
                webViews.keys.filterNot { it in live }.forEach(::destroyTabWebView)
                tabs.forEach(::ensureTabWebView)
                syncActiveWebView()
            }
        }

        scope.launch {
            tabManager.activeTabId.collect { syncActiveWebView() }
        }
    }

    // ---------------------------------------------------------- host binding

    /**
     * Binds the hosting Activity and opens the first tab.
     *
     * Called from `onCreate`, before the first frame, so the initial WebView is
     * created with a themed Activity context rather than the application one.
     */
    fun attachHost(activity: Activity) {
        hostActivity = activity
        hostContext = activity
        if (started) return
        started = true
        if (tabManager.tabCount == 0) {
            tabManager.openTab(
                url = HOME_URL,
                profileId = activeProfileIdForNewTab(),
                select = true,
            )
        }
        syncActiveWebView()
    }

    /** Drops the Activity references; the WebViews themselves survive. */
    fun detachHost() {
        hostActivity = null
        hostContext = null
        fileChooserLauncher = null
    }

    // ------------------------------------------------------------- tab views

    private fun webViewContext(): Context = hostContext ?: container.appContext

    private fun ensureTabWebView(tab: BrowserTab): WebView {
        webViews[tab.id]?.let { return it }

        val view = container.webViewFactory.createWebView(
            context = webViewContext(),
            isDesktopMode = tab.isDesktopMode,
            forceDarkMode = settings.value.forceDarkMode,
        )

        view.webViewClient = AegisWebViewClient(
            hooks = container.kernelHooks,
            tabId = tab.id,
            tabManager = tabManager,
        )

        val chrome = buildChromeClient(tab.id)
        chromeClients[tab.id] = chrome
        view.webChromeClient = chrome

        // A WebView download gesture is reported through the kernel hook, which
        // hands the transfer to DownloadManagerService.
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            container.kernelHooks.onDownloadRequested(
                url,
                userAgent,
                contentDisposition,
                mimeType,
                contentLength,
            )
        }

        webViews[tab.id] = view
        if (!tab.isBlank) runCatching { view.loadUrl(tab.url) }
        return view
    }

    private fun buildChromeClient(tabId: String): AegisWebChromeClient = AegisWebChromeClient(
        onProgressChanged = { progress ->
            tabManager.updateTab(tabId) { tab ->
                tab.copy(progress = progress, isLoading = progress < 100)
            }
        },
        onTitleChanged = { title ->
            tabManager.updateTab(tabId) { tab -> tab.copy(title = title) }
        },
        onFullscreenChanged = { view, _ -> _fullscreenView.value = view },
        fileChooserLauncher = delegatingFileChooser,
        permissionGranter = { true },
        geolocationGranter = { false },
        onNewWindowRequested = { message -> handleNewWindow(message) },
    )

    /**
     * Routes `window.open` / `target=_blank` into a real tab.
     *
     * The transport must carry a live WebView before the message is dispatched,
     * otherwise the popup request is silently dropped.
     */
    private fun handleNewWindow(message: Message): Boolean {
        val transport = message.obj as? WebView.WebViewTransport ?: return false
        val tab = tabManager.openTab(
            url = BrowserTab.BLANK_URL,
            profileId = activeProfileIdForNewTab(),
        )
        transport.webView = ensureTabWebView(tab)
        message.sendToTarget()
        syncActiveWebView()
        return true
    }

    private fun destroyTabWebView(tabId: String) {
        chromeClients.remove(tabId)?.cancelPendingFileChooser()
        val view = webViews.remove(tabId) ?: return
        runCatching { view.stopLoading() }
        runCatching { container.webViewFactory.detachDocumentStartScripts(view) }
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.webChromeClient = null as WebChromeClient? }
        runCatching { view.destroy() }
    }

    private fun syncActiveWebView() {
        val id = tabManager.activeTabId.value
        if (id == null) {
            _activeWebView.value = null
            return
        }
        val tab = tabManager.tabs.value.firstOrNull { it.id == id }
        _activeWebView.value = if (tab == null) null else ensureTabWebView(tab)
    }

    private fun currentWebView(): WebView? =
        activeTabId.value?.let { webViews[it] } ?: _activeWebView.value

    private fun activeTab(): BrowserTab? = tabManager.getActiveTab()

    private fun activeProfileIdForNewTab(): String =
        activeProfile.value?.id ?: container.profileSnapshot.id

    // ------------------------------------------------------------- navigation

    /** Shows [route] full-screen on top of the browser shell. */
    fun navigate(route: AegisRoute) {
        _currentRoute.value = route
    }

    /** Returns to the browser shell. */
    fun showBrowser() {
        _currentRoute.value = AegisRoute.BROWSER
    }

    /** Resolves raw omnibox input into a search or a URL and loads it. */
    fun submitOmnibox(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val target = container.searchEngineManager.resolveOmniboxInput(text, settings.value)
        _suggestions.value = emptyList()
        loadInActiveTab(target)
    }

    private fun loadInActiveTab(url: String) {
        val active = activeTab()
        val tab = active ?: tabManager.openTab(
            url = url,
            profileId = activeProfileIdForNewTab(),
            select = true,
        )
        tabManager.updateTab(tab.id) { it.copy(url = url, isLoading = true) }
        val view = webViews[tab.id]
            ?: ensureTabWebView(tabManager.tabs.value.first { it.id == tab.id })
        runCatching { view.loadUrl(url) }
        syncActiveWebView()
    }

    /** Opens [url] in a new foreground tab. */
    fun openUrl(url: String, incognito: Boolean = false) {
        newTab(url = url, incognito = incognito)
    }

    fun newTab(url: String = HOME_URL, incognito: Boolean = false) {
        tabManager.openTab(
            url = url,
            profileId = activeProfileIdForNewTab(),
            isIncognito = incognito,
            select = true,
        )
        _currentRoute.value = AegisRoute.BROWSER
        syncActiveWebView()
    }

    fun newIncognitoTab() = newTab(url = HOME_URL, incognito = true)

    fun selectTab(tabId: String) {
        if (tabManager.selectTab(tabId)) {
            _currentRoute.value = AegisRoute.BROWSER
            syncActiveWebView()
        }
    }

    fun closeTab(tabId: String) {
        if (tabManager.closeTab(tabId)) {
            destroyTabWebView(tabId)
            syncActiveWebView()
        }
    }

    fun togglePin(tabId: String) {
        tabManager.togglePin(tabId)
    }

    fun moveToGroup(tabId: String, groupName: String) {
        tabManager.assignGroup(tabId, groupName.ifBlank { BrowserTab.DEFAULT_GROUP })
    }

    fun restoreClosedTab() {
        tabManager.restoreLastClosedTab()?.let { restored ->
            ensureTabWebView(restored)
            syncActiveWebView()
        }
    }

    fun closeAllTabs(incognitoOnly: Boolean = false) {
        val closing = tabManager.tabs.value
            .filter { !it.isPinned && (!incognitoOnly || it.isIncognito) }
            .map { it.id }
        tabManager.closeAllTabs(incognitoOnly)
        closing.forEach(::destroyTabWebView)
        syncActiveWebView()
    }

    fun goBack() {
        currentWebView()
            ?.takeIf { runCatching { it.canGoBack() }.getOrDefault(false) }
            ?.let { view -> runCatching { view.goBack() } }
    }

    fun goForward() {
        currentWebView()
            ?.takeIf { runCatching { it.canGoForward() }.getOrDefault(false) }
            ?.let { view -> runCatching { view.goForward() } }
    }

    fun reload() {
        runCatching { currentWebView()?.reload() }
    }

    fun stopLoading() {
        runCatching { currentWebView()?.stopLoading() }
        activeTab()?.let { tab ->
            tabManager.updateTab(tab.id) { it.copy(isLoading = false) }
        }
    }

    // -------------------------------------------------------------- profiles

    /**
     * Switches the active fingerprint profile.
     *
     * [com.aegis.browser.fingerprint.ProfileManager.switchProfile] owns the
     * cookie snapshot/restore and the proxy re-apply; this method then pushes the
     * new surface into every live WebView and reloads it, because a UA / DNT /
     * font change is only observable after a fresh document.
     */
    fun switchProfile(profile: FingerprintProfile) {
        scope.launch {
            _statusMessage.value = "正在切换到「${profile.name}」…"
            val urls = tabManager.tabs.value.map { it.url }.filter { it.startsWith("http") }
            val switched = runCatching { container.profileManager.switchProfile(profile.id, urls) }
                .getOrDefault(false)
            if (!switched) {
                _statusMessage.value = "切换档案失败"
                return@launch
            }

            val target = runCatching { container.database.profileDao().getById(profile.id) }
                .getOrNull() ?: profile
            val forceDark = settings.value.forceDarkMode

            webViews.forEach { (tabId, view) ->
                val tab = tabManager.tabs.value.firstOrNull { it.id == tabId }
                runCatching {
                    container.webViewFactory.applyProfileAndMode(
                        webView = view,
                        profile = target,
                        isDesktopMode = tab?.isDesktopMode == true,
                        forceDarkMode = forceDark,
                    )
                }
                runCatching { view.reload() }
            }
            _statusMessage.value = "已切换到「${target.name}」"
        }
    }

    fun launchProfile(profile: FingerprintProfile) {
        switchProfile(profile)
        newTab(url = HOME_URL)
    }

    fun createRandomProfile(groupName: String) {
        scope.launch {
            val created = runCatching {
                container.profileManager.createProfile(
                    name = "Profile " + (System.currentTimeMillis() % 100_000L),
                    groupName = groupName.ifBlank { BrowserTab.DEFAULT_GROUP },
                )
            }.getOrNull()
            _statusMessage.value = created?.let { "已创建「${it.name}」" } ?: "创建档案失败"
        }
    }

    fun updateProfile(profile: FingerprintProfile) {
        scope.launch {
            runCatching { container.profileManager.updateProfile(profile) }
            _statusMessage.value = "档案已保存"
        }
    }

    fun cloneProfile(profile: FingerprintProfile) {
        scope.launch {
            val clone = runCatching { container.profileManager.cloneProfile(profile.id) }.getOrNull()
            _statusMessage.value = clone?.let { "已复制为「${it.name}」" } ?: "复制档案失败"
        }
    }

    fun deleteProfile(profile: FingerprintProfile) {
        scope.launch {
            val deleted = runCatching { container.profileManager.deleteProfile(profile.id) }
                .getOrDefault(false)
            _statusMessage.value = if (deleted) "档案已删除" else "无法删除该档案"
        }
    }

    /** Serialised profile roster, for the SAF "export" flow. */
    fun exportProfilesJson(): String = ProfileManager.exportProfilesJson(profiles.value)

    fun importProfilesJson(json: String) {
        scope.launch {
            val written = runCatching { container.profileManager.persistImportedProfiles(json) }
                .getOrDefault(0)
            _statusMessage.value = if (written > 0) "已导入 $written 个档案" else "没有可导入的档案"
        }
    }

    // ------------------------------------------------------------ extensions

    fun installExtension(input: String) {
        val ref = input.trim()
        if (ref.isEmpty()) return
        _extensionStatus.value = ExtensionUiStatus(message = "正在安装…", busy = true)
        scope.launch {
            val outcome = try {
                container.extensionManager.installFromStoreUrlOrId(ref)
            } catch (error: Throwable) {
                Result.failure(error)
            }
            outcome.fold(
                onSuccess = { extension ->
                    container.extensionManager.refreshSnapshot()
                    _extensionStatus.value = ExtensionUiStatus(
                        message = "已安装 ${extension.name} v${extension.version}",
                    )
                },
                onFailure = { error ->
                    _extensionStatus.value = ExtensionUiStatus(
                        message = error.message ?: "安装失败",
                        isError = true,
                    )
                },
            )
        }
    }

    fun installExtensionFromBytes(bytes: ByteArray, fileName: String) {
        if (bytes.isEmpty()) return
        _extensionStatus.value = ExtensionUiStatus(message = "正在安装本地包…", busy = true)
        scope.launch {
            val outcome = try {
                container.extensionManager.installFromLocalBytes(bytes, fileName)
            } catch (error: Throwable) {
                Result.failure(error)
            }
            outcome.fold(
                onSuccess = { extension ->
                    container.extensionManager.refreshSnapshot()
                    _extensionStatus.value = ExtensionUiStatus(
                        message = "已安装 ${extension.name} v${extension.version}",
                    )
                },
                onFailure = { error ->
                    _extensionStatus.value = ExtensionUiStatus(
                        message = error.message ?: "安装失败",
                        isError = true,
                    )
                },
            )
        }
    }

    fun setExtensionEnabled(extension: InstalledExtension, enabled: Boolean) {
        scope.launch {
            runCatching { container.extensionManager.setEnabled(extension.id, enabled) }
        }
    }

    fun uninstallExtension(extension: InstalledExtension) {
        scope.launch {
            runCatching { container.extensionManager.uninstall(extension.id) }
            _extensionStatus.value = ExtensionUiStatus(message = "已卸载 ${extension.name}")
        }
    }

    /** Opens the extension's `default_popup` in the in-app modal WebView. */
    fun openExtensionPopup(extension: InstalledExtension) {
        if (extension.defaultPopup.isNullOrBlank()) {
            _extensionStatus.value = ExtensionUiStatus(
                message = "${extension.name} 没有弹出页",
                isError = true,
            )
            return
        }
        _activePopupExtension.value = extension
    }

    fun dismissExtensionPopup() {
        _activePopupExtension.value = null
    }

    /** Opens the extension's `options_page` in a normal tab. */
    fun openExtensionOptions(extension: InstalledExtension) {
        val page = extension.optionsPage?.takeIf { it.isNotBlank() }
        if (page == null) {
            _extensionStatus.value = ExtensionUiStatus(
                message = "${extension.name} 没有选项页",
                isError = true,
            )
            return
        }
        newTab(url = "chrome-extension://${extension.id}/${page.trimStart('/')}")
    }

    /**
     * Builds the WebView that renders `chrome-extension://<id>/<default_popup>`.
     *
     * Extension pages need three things a normal tab does not: the `chrome.*`
     * polyfill backing store ([ExtensionApiBridge.BRIDGE_NAME]), the
     * `chrome-extension://` resource resolver from [AegisWebViewClient], and the
     * kernel bridge exposed as `window.AegisExtensionHost`.
     */
    fun buildExtensionPopupWebView(extension: InstalledExtension): WebView? {
        val popup = extension.defaultPopup?.takeIf { it.isNotBlank() } ?: return null
        val view = container.webViewFactory.createWebView(context = webViewContext())
        runCatching {
            view.addJavascriptInterface(container.extensionBridge, ExtensionApiBridge.BRIDGE_NAME)
        }
        view.webViewClient = AegisWebViewClient(hooks = container.kernelHooks)
        view.webChromeClient = AegisWebChromeClient(
            fileChooserLauncher = delegatingFileChooser,
            permissionGranter = { false },
            geolocationGranter = { false },
        )
        runCatching { view.loadUrl("chrome-extension://${extension.id}/${popup.trimStart('/')}") }
        return view
    }

    /** Tears down a WebView created by [buildExtensionPopupWebView]. */
    fun destroyWebView(view: WebView?) {
        val target = view ?: return
        runCatching { target.stopLoading() }
        runCatching { container.webViewFactory.detachDocumentStartScripts(target) }
        runCatching { (target.parent as? ViewGroup)?.removeView(target) }
        runCatching { target.destroy() }
    }

    fun dismissInstallBanner(detected: DetectedStoreExtension) {
        tabManager.tabs.value
            .filter { it.detectedStoreExtension?.id == detected.id }
            .forEach { tab ->
                tabManager.updateTab(tab.id) { it.copy(detectedStoreExtension = null) }
            }
    }

    fun installDetectedExtension(detected: DetectedStoreExtension) {
        dismissInstallBanner(detected)
        installExtension(detected.id)
    }

    // ---------------------------------------------------------------- toggles

    fun toggleDesktopMode() {
        val tab = activeTab() ?: return
        val next = !tab.isDesktopMode
        tabManager.updateTab(tab.id) { it.copy(isDesktopMode = next) }
        webViews[tab.id]?.let { view ->
            runCatching {
                container.webViewFactory.applyProfileAndMode(
                    webView = view,
                    profile = container.profileSnapshot,
                    isDesktopMode = next,
                    forceDarkMode = settings.value.forceDarkMode,
                )
            }
            runCatching { view.reload() }
        }
    }

    fun toggleReaderMode() {
        val tab = activeTab() ?: return
        val view = webViews[tab.id] ?: return
        runCatching { view.evaluateJavascript(PageEnhancerScripts.readerModeToggleScript(), null) }
        tabManager.updateTab(tab.id) { it.copy(isReaderMode = !it.isReaderMode) }
    }

    fun toggleForceDark() {
        val next = !settings.value.forceDarkMode
        scope.launch {
            container.settingsRepository.updateSettings { it.copy(forceDarkMode = next) }
        }
        webViews.values.forEach { view ->
            runCatching { container.webViewFactory.applyForceDark(view, next) }
        }
    }

    fun toggleAdBlock() {
        val next = !settings.value.adBlockEnabled
        scope.launch {
            container.settingsRepository.updateSettings { it.copy(adBlockEnabled = next) }
        }
        reload()
    }

    fun updateSettings(next: BrowserSettings) {
        scope.launch { container.settingsRepository.setSettings(next) }
    }

    // ------------------------------------------------------------- page tools

    fun translatePage() {
        val url = activeTab()?.url ?: return
        if (!url.startsWith("http")) return
        loadInActiveTab(PageEnhancerScripts.pageTranslateUrl(url))
    }

    fun findInPage(query: String) {
        val view = currentWebView() ?: return
        if (query.isBlank()) {
            runCatching { view.clearMatches() }
            return
        }
        runCatching { view.findAllAsync(query) }
    }

    fun findNext() {
        runCatching { currentWebView()?.findNext(true) }
    }

    fun findPrevious() {
        runCatching { currentWebView()?.findNext(false) }
    }

    fun closeFindInPage() {
        runCatching { currentWebView()?.clearMatches() }
    }

    /**
     * Leaves HTML5 fullscreen.
     *
     * Detaching the surface is not enough: the page still believes it is
     * fullscreen, so `document.exitFullscreen()` is requested too. The page's own
     * `onHideCustomView` then re-confirms the state as `null`.
     */
    fun exitFullscreen() {
        _fullscreenView.value = null
        runCatching {
            currentWebView()?.evaluateJavascript(
                "(function(){try{if(document.fullscreenElement&&document.exitFullscreen)" +
                    "{document.exitFullscreen();}}catch(e){}})();",
                null,
            )
        }
    }

    fun toggleBookmark() {
        val tab = activeTab() ?: return
        val url = tab.url
        if (!url.startsWith("http")) return
        val dao = container.database.bookmarkDao()
        scope.launch {
            val existing = runCatching { dao.getByUrl(url) }.getOrNull()
            if (existing != null) {
                runCatching { dao.deleteById(existing.id) }
                _statusMessage.value = "已取消收藏"
            } else {
                runCatching {
                    dao.upsert(
                        BookmarkEntity(
                            id = "bm-" + UUID.randomUUID().toString(),
                            title = tab.title.ifBlank { url },
                            url = url,
                        ),
                    )
                }
                _statusMessage.value = "已收藏此页面"
            }
        }
    }

    fun saveBookmark(bookmark: BookmarkEntity) {
        scope.launch { runCatching { container.database.bookmarkDao().upsert(bookmark) } }
    }

    fun deleteBookmark(bookmark: BookmarkEntity) {
        scope.launch { runCatching { container.database.bookmarkDao().deleteById(bookmark.id) } }
    }

    fun savePdf() {
        val activity = hostActivity
        val view = currentWebView()
        if (activity == null || view == null) {
            _statusMessage.value = "当前没有可打印的页面"
            return
        }
        runCatching {
            PageExportHelper.printWebPageToPdf(activity, view, activeTab()?.title.orEmpty())
        }
    }

    fun captureScreenshot() {
        val view = currentWebView() ?: return
        scope.launch {
            val bitmap: Bitmap? = PageExportHelper.captureScreenshot(view)
            if (bitmap == null) {
                _statusMessage.value = "截图失败"
                return@launch
            }
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(container.appContext.cacheDir, "screenshots").apply { mkdirs() }
                    val file = File(dir, "aegis-${System.currentTimeMillis()}.png")
                    FileOutputStream(file).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    file.absolutePath
                }.getOrNull()
            }
            runCatching { bitmap.recycle() }
            _statusMessage.value = path?.let { "截图已保存：$it" } ?: "截图保存失败"
        }
    }

    fun shareQrCode() {
        val url = activeTab()?.url.orEmpty()
        _qrShareUrl.value = url.takeIf { it.isNotBlank() && it != BrowserTab.BLANK_URL }
    }

    fun dismissQrShare() {
        _qrShareUrl.value = null
    }

    // -------------------------------------------------------------- passwords

    /** Decrypts one vault row; `""` when the blob or the keystore key is gone. */
    fun decryptPassword(credential: SavedCredential): String =
        runCatching { container.passwordVaultManager.decryptPassword(credential) }
            .getOrNull()
            .orEmpty()

    fun saveCredential(origin: String, username: String, password: String) {
        scope.launch {
            runCatching {
                container.passwordVaultManager.saveCredential(origin, username, password)
            }.onSuccess {
                _statusMessage.value = "密码已加密保存"
            }.onFailure {
                _statusMessage.value = it.message ?: "保存密码失败"
            }
        }
    }

    fun deleteCredential(credential: SavedCredential) {
        scope.launch {
            runCatching { container.passwordVaultManager.deleteCredential(credential.id) }
        }
    }

    // --------------------------------------------------------------- history

    fun deleteHistory(entry: HistoryEntity) {
        scope.launch { runCatching { container.database.historyDao().deleteById(entry.id) } }
    }

    fun clearHistory() {
        scope.launch {
            runCatching { container.database.historyDao().clearAll() }
            _statusMessage.value = "历史记录已清空"
        }
    }

    // ------------------------------------------------------------- downloads

    fun openDownload(download: DownloadEntity) {
        val path = download.filePath.takeIf { it.isNotBlank() }
        if (path == null) {
            _statusMessage.value = "文件尚未落盘"
            return
        }
        newTab(url = "file://$path")
    }

    fun deleteDownload(download: DownloadEntity) {
        scope.launch {
            runCatching { container.downloadManagerService.deleteDownload(download.id) }
        }
    }

    fun refreshDownloads() {
        scope.launch { runCatching { container.downloadManagerService.refreshStatuses() } }
    }

    // ------------------------------------------------------------------ proxy

    /** Probes [profile]'s egress; the callback fires on the main thread. */
    fun testProxy(profile: FingerprintProfile, onResult: (Boolean, Long, String) -> Unit) {
        scope.launch {
            val result = container.proxyEngine.testProxyConnection(profile)
            onResult(result.ok, result.latencyMs, result.message)
        }
    }

    fun testActiveProxy() {
        val profile = activeProfile.value ?: container.profileSnapshot
        scope.launch {
            val result = container.proxyEngine.testProxyConnection(profile)
            _statusMessage.value = if (result.ok) {
                "代理可用 · ${result.latencyMs}ms"
            } else {
                "代理不可用：${result.message}"
            }
        }
    }

    // -------------------------------------------------------- backup / files

    /** Whole-app JSON backup, ready for a SAF `CreateDocument` write. */
    fun exportBackupJson(): String = backupManager.exportFullBackupJson(
        profiles = profiles.value,
        bookmarks = bookmarks.value,
        settings = settings.value,
    )

    fun importBackupJson(json: String) {
        scope.launch {
            val bundle = runCatching { backupManager.importFullBackupJson(json) }
                .getOrElse { error ->
                    _statusMessage.value = error.message ?: "备份文件无效"
                    return@launch
                }
            runCatching {
                if (bundle.profiles.isNotEmpty()) {
                    container.profileManager.persistImportedProfiles(
                        ProfileManager.exportProfilesJson(bundle.profiles),
                    )
                }
                val bookmarkDao = container.database.bookmarkDao()
                bundle.bookmarks.forEach { bookmarkDao.upsert(it) }
                container.settingsRepository.setSettings(bundle.settings)
            }
            _statusMessage.value = "备份已恢复"
        }
    }

    /** Netscape bookmark document, ready for a SAF write. */
    fun exportBookmarksHtml(): String = backupManager.exportBookmarksHtml(bookmarks.value)

    fun importBookmarksHtml(html: String) {
        scope.launch {
            val imported = runCatching { backupManager.importBookmarksHtml(html) }
                .getOrDefault(emptyList())
            runCatching {
                val dao = container.database.bookmarkDao()
                imported.forEach { dao.upsert(it) }
            }
            _statusMessage.value = "已导入 ${imported.size} 条书签"
        }
    }

    // ------------------------------------------------------------ suggestions

    /** Recomputes the omnibox dropdown for [query]; blank clears it. */
    fun updateSuggestions(query: String) {
        val value = query.trim()
        if (value.isEmpty()) {
            _suggestions.value = emptyList()
            return
        }

        val out = ArrayList<OmniboxSuggestion>(8)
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
        bookmarks.value.asSequence()
            .filter { it.url.startsWith("http") }
            .filter { it.title.contains(value, true) || it.url.contains(value, true) }
            .take(2)
            .forEach { bookmark ->
                out += OmniboxSuggestion(
                    text = bookmark.url,
                    label = "书签 · ${bookmark.title}",
                    type = OmniboxSuggestionType.URL,
                )
            }
        history.value.asSequence()
            .filter { it.url.startsWith("http") }
            .filter { it.title.contains(value, true) || it.url.contains(value, true) }
            .take(2)
            .forEach { entry ->
                out += OmniboxSuggestion(
                    text = entry.url,
                    label = "历史 · ${entry.title}",
                    type = OmniboxSuggestionType.URL,
                )
            }
        tabManager.searchTabs(value).take(3).forEach { tab ->
            out += OmniboxSuggestion(
                text = UrlDisplay.prettyUrl(tab.url),
                label = "已打开的标签页 · ${tab.title}",
                type = OmniboxSuggestionType.OPEN_TAB,
                tabId = tab.id,
            )
        }
        _suggestions.value = out.distinctBy { it.type to it.text }
    }

    fun clearSuggestions() {
        _suggestions.value = emptyList()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    // ---------------------------------------------------------------- pickers

    /** Forwards a SAF / file-chooser result to the tab that requested it. */
    fun handleFileChooserResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        var handled = false
        chromeClients.values.forEach { client ->
            if (client.handleActivityResult(requestCode, resultCode, data)) handled = true
        }
        return handled
    }

    // --------------------------------------------------------------- teardown

    override fun onCleared() {
        chromeClients.values.forEach { runCatching { it.cancelPendingFileChooser() } }
        chromeClients.clear()
        webViews.keys.toList().forEach(::destroyTabWebView)
        _activeWebView.value = null
        scope.cancel()
        super.onCleared()
    }

    companion object {
        /** Landing page for a fresh tab. */
        const val HOME_URL: String = "https://duckduckgo.com"

        /** Builds a factory so `viewModel(...)` can construct this class. */
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BrowserViewModel(container) as T
            }
    }
}
