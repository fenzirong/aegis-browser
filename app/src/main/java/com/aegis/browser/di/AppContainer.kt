package com.aegis.browser.di

import android.content.Context
import android.webkit.WebResourceResponse
import com.aegis.browser.data.SettingsRepository
import com.aegis.browser.data.db.AegisDatabase
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.HistoryEntity
import com.aegis.browser.engine.DetectedStoreExtension
import com.aegis.browser.engine.InjectedScript
import com.aegis.browser.engine.KernelHooks
import com.aegis.browser.engine.AegisWebViewFactory
import com.aegis.browser.engine.TabManager
import com.aegis.browser.extensions.AegisExtensionBridge
import com.aegis.browser.extensions.ExtensionManager
import com.aegis.browser.extensions.ExtensionStore
import com.aegis.browser.extensions.ExtensionStoreClient
import com.aegis.browser.features.AdBlockEngine
import com.aegis.browser.features.DownloadManagerService
import com.aegis.browser.features.PageEnhancerScripts
import com.aegis.browser.features.PasswordVaultManager
import com.aegis.browser.features.SearchEngineManager
import com.aegis.browser.fingerprint.CookieProfileManager
import com.aegis.browser.fingerprint.FingerprintPresets
import com.aegis.browser.fingerprint.FingerprintScriptGenerator
import com.aegis.browser.fingerprint.ProfileManager
import com.aegis.browser.fingerprint.ProxyEngine
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * The application's single object graph.
 *
 * Built once in [com.aegis.browser.AegisApplication] and read by
 * `BrowserViewModel`; no service locator, no reflection, no DI framework. Every
 * field is created eagerly so a wiring mistake fails at boot instead of on the
 * first navigation.
 *
 * Two long-lived coroutines run on [appScope]:
 *  * one mirrors `(profiles, settings)` into the volatile snapshots that
 *    [AegisKernelHooks] reads from WebView threads,
 *  * one guarantees the built-in default profile exists.
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    /** Process-lifetime scope for background bookkeeping (no UI work here). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // ------------------------------------------------------------------ data

    val database: AegisDatabase = AegisDatabase.getInstance(appContext)

    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    // --------------------------------------------------------------- network

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** WebView proxy transport plus the OkHttp-backed reachability probe. */
    val proxyEngine: ProxyEngine = ProxyEngine { okHttpClient }

    // ----------------------------------------------------------- fingerprint

    val scriptGenerator: FingerprintScriptGenerator = FingerprintScriptGenerator()

    val cookieProfileManager: CookieProfileManager = CookieProfileManager()

    val profileManager: ProfileManager = ProfileManager(
        profileDao = database.profileDao(),
        settingsRepository = settingsRepository,
        proxyEngine = proxyEngine,
        cookieProfileManager = cookieProfileManager,
        scriptGenerator = scriptGenerator,
    )

    // ------------------------------------------------------------ extensions

    val extensionManager: ExtensionManager =
        ExtensionManager(appContext, database.extensionDao(), okHttpClient)

    /**
     * `window.AegisBridge` for extension pages.
     *
     * `chrome.tabs.create` lands here because a page context cannot create a tab
     * itself; every other action is resolved in JavaScript by the polyfill.
     */
    val extensionBridge: AegisExtensionBridge = AegisExtensionBridge(
        context = appContext,
        okHttpClient = okHttpClient,
        onTabAction = { action, argsJson ->
            if (action == "create") {
                val url = runCatching { JSONObject(argsJson).optString("url", "") }
                    .getOrDefault("")
                if (url.isNotBlank()) {
                    tabManager.openTab(url = url, profileId = profileSnapshot.id)
                }
            }
        },
    )

    // -------------------------------------------------------------- features

    val adBlockEngine: AdBlockEngine = AdBlockEngine()

    val searchEngineManager: SearchEngineManager = SearchEngineManager()

    val passwordVaultManager: PasswordVaultManager =
        PasswordVaultManager(appContext, database.credentialDao())

    val downloadManagerService: DownloadManagerService =
        DownloadManagerService(appContext, database.downloadDao())

    // ----------------------------------------------------------------- tabs

    val tabManager: TabManager = TabManager()

    // ---------------------------------------------------------------- kernel

    @Volatile
    private var currentSettings: BrowserSettings = BrowserSettings()

    @Volatile
    private var currentProfile: FingerprintProfile = FingerprintPresets.createDefaultProfile()

    /** Latest settings snapshot; safe to read from any thread. */
    val settingsSnapshot: BrowserSettings get() = currentSettings

    /** Latest active fingerprint profile; never `null`. */
    val profileSnapshot: FingerprintProfile get() = currentProfile

    val kernelHooks: KernelHooks = AegisKernelHooks(
        profileProvider = { currentProfile },
        settingsProvider = { currentSettings },
        scriptGenerator = scriptGenerator,
        extensionManager = extensionManager,
        adBlockEngine = adBlockEngine,
        historySink = ::recordHistory,
        downloadSink = ::enqueueDownload,
        bridgeProvider = { extensionBridge },
    )

    /** WebView construction, wired to [kernelHooks]. */
    val webViewFactory: AegisWebViewFactory = AegisWebViewFactory(kernelHooks)

    init {
        appScope.launch {
            combine(
                profileManager.observeProfiles(),
                settingsRepository.settingsFlow,
            ) { profiles, settings -> profiles to settings }
                .collect { (profiles, settings) ->
                    currentSettings = settings
                    currentProfile = profiles.firstOrNull { it.id == settings.activeProfileId }
                        ?: profiles.firstOrNull { it.isDefault }
                        ?: profiles.firstOrNull()
                        ?: FingerprintPresets.createDefaultProfile()
                }
        }

        // Idempotent: recreates the built-in profile after a full wipe.
        appScope.launch { runCatching { profileManager.ensureDefaultProfile() } }
    }

    // -------------------------------------------------------------- plumbing

    private fun recordHistory(
        title: String,
        url: String,
        profileId: String,
        isIncognito: Boolean,
    ) {
        if (isIncognito) return
        appScope.launch {
            runCatching {
                database.historyDao().upsert(
                    HistoryEntity(
                        id = "hist-" + UUID.randomUUID().toString(),
                        title = title.ifBlank { url },
                        url = url,
                        profileId = profileId,
                        visitedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun enqueueDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long,
    ) {
        appScope.launch {
            runCatching {
                downloadManagerService.enqueueDownload(
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    contentLength = contentLength,
                )
            }
        }
    }

    /** Releases the extension collector and every scope-owned coroutine. */
    fun close() {
        runCatching { extensionManager.close() }
        appScope.cancel()
    }

    private companion object {
        const val NETWORK_TIMEOUT_SECONDS = 20L
    }
}

/**
 * The [KernelHooks] implementation the WebView kernel runs against.
 *
 * Lambda-driven rather than holding an [AppContainer]: the `engine` package must
 * stay free of `fingerprint` / `extensions` / `features` imports, and this class
 * is the only place that bridges them.
 *
 * Threading: [shouldBlockRequest], [interceptExtensionResource] and
 * [getExtensionScripts] are called from WebView's interception / evaluation
 * threads. Every dependency used here is either thread-safe
 * ([ExtensionManager], [AdBlockEngine]) or a volatile snapshot read.
 */
internal class AegisKernelHooks(
    private val profileProvider: () -> FingerprintProfile,
    private val settingsProvider: () -> BrowserSettings,
    private val scriptGenerator: FingerprintScriptGenerator,
    private val extensionManager: ExtensionManager,
    private val adBlockEngine: AdBlockEngine,
    private val historySink: (String, String, String, Boolean) -> Unit,
    private val downloadSink: (String, String, String, String, Long) -> Unit,
    private val bridgeProvider: () -> Any?,
) : KernelHooks {

    override fun getActiveProfile(): FingerprintProfile = profileProvider()

    override fun getSettings(): BrowserSettings = settingsProvider()

    override fun buildFingerprintDocumentStartJs(profile: FingerprintProfile): String =
        scriptGenerator.generateDocumentStartScript(profile)

    override fun getExtensionScripts(url: String, runAt: String): List<InjectedScript> =
        runCatching { extensionManager.getMatchingInjections(url, runAt) }
            .getOrDefault(emptyList())
            .map { injection ->
                InjectedScript(
                    extensionId = injection.extensionId,
                    js = injection.js,
                    css = injection.css,
                )
            }

    override fun interceptExtensionResource(url: String): WebResourceResponse? =
        runCatching { extensionManager.resolveExtensionResource(url) }.getOrNull()

    override fun shouldBlockRequest(url: String, pageHost: String): Boolean {
        val settings = settingsProvider()
        val engineBlocks = runCatching {
            adBlockEngine.shouldBlock(
                requestUrl = url,
                pageHost = pageHost,
                blockAds = settings.adBlockEnabled,
                blockTrackers = settings.blockTrackers,
            )
        }.getOrDefault(false)
        if (engineBlocks) return true

        // Extension DNR rules are advisory-only for `allow`/`redirect`, so a
        // broken allowlist can never disarm the built-in blocker.
        return runCatching { extensionManager.shouldBlockByDnr(url) }.getOrDefault(false)
    }

    override fun getCosmeticBlockCss(pageHost: String): String {
        if (!settingsProvider().adBlockEnabled) return ""
        return runCatching { adBlockEngine.getCosmeticHideCss(pageHost) }.getOrDefault("")
    }

    override fun getForceDarkCss(enabled: Boolean): String =
        PageEnhancerScripts.forceDarkCssScript(enabled)

    override fun detectInstallableStoreUrl(url: String): DetectedStoreExtension? {
        val ref = ExtensionStoreClient.detectStoreUrl(url) ?: return null
        return DetectedStoreExtension(
            id = ref.extensionId,
            storeName = when (ref.store) {
                ExtensionStore.EDGE_ADDONS -> "Edge Add-ons"
                ExtensionStore.CHROME_WEB_STORE -> "Chrome Web Store"
                ExtensionStore.LOCAL -> "Local package"
            },
            url = ref.canonicalUrl.ifBlank { url },
        )
    }

    override fun onPageVisited(
        title: String,
        url: String,
        profileId: String,
        isIncognito: Boolean,
    ) {
        historySink(title, url, profileId, isIncognito)
    }

    override fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long,
    ) {
        downloadSink(url, userAgent, contentDisposition, mimeType, contentLength)
    }

    override fun getExtensionJsBridge(): Any? = bridgeProvider()
}
