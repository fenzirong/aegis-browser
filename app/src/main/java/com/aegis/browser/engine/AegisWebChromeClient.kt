package com.aegis.browser.engine

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Chrome-side callbacks for one tab: progress, titles, HTML5 fullscreen,
 * `<input type=file>`, WebRTC/geolocation permissions and popup windows.
 *
 * The client owns no policy of its own — every decision is a constructor lambda,
 * which keeps this class reusable across the tab strip and testable without an
 * Activity.
 *
 * @param onProgressChanged load progress, 0–100.
 * @param onTitleChanged non-blank document title.
 * @param onFullscreenChanged receives the fullscreen view and its callback, or
 *   `(null, null)` when fullscreen ends. The owner attaches the view to its own
 *   container and calls `CustomViewCallback.onCustomViewHidden()` when the user
 *   backs out; it must not re-enter [onHideCustomView] recursively.
 * @param fileChooserLauncher starts the picker Intent; `null` disables uploads.
 * @param permissionGranter decides WebRTC camera/mic/screen-capture requests.
 * @param geolocationGranter decides geolocation prompts.
 * @param onNewWindowRequested handles `window.open` / `target=_blank`; the
 *   handler is responsible for the `WebViewTransport` and the new tab.
 */
class AegisWebChromeClient(
    private val onProgressChanged: (Int) -> Unit = {},
    private val onTitleChanged: (String) -> Unit = {},
    private val onFullscreenChanged: (View?, WebChromeClient.CustomViewCallback?) -> Unit = { _, _ -> },
    private val fileChooserLauncher: FileChooserLauncher? = null,
    private val permissionGranter: (PermissionRequest) -> Boolean = { false },
    private val geolocationGranter: (String) -> Boolean = { false },
    private val onNewWindowRequested: ((Message) -> Boolean)? = null,
) : WebChromeClient() {

    private var pendingFileChooser: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    // --------------------------------------------------------------- progress

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        onProgressChanged(newProgress.coerceIn(0, 100))
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        title?.takeIf { it.isNotBlank() }?.let(onTitleChanged)
    }

    // ------------------------------------------------------------- fullscreen

    /**
     * Enters HTML5 video fullscreen.
     *
     * A nested `onShowCustomView` while already fullscreen replaces the view, so
     * the previous fullscreen session is reported hidden first.
     */
    override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        if (view == null) {
            onHideCustomView()
            return
        }
        val previousCallback = customViewCallback
        val wasFullscreen = customView != null

        customView = view
        customViewCallback = callback

        if (wasFullscreen) {
            onFullscreenChanged(null, null)
            runCatching { previousCallback?.onCustomViewHidden() }
        }
        onFullscreenChanged(view, callback)
    }

    override fun onHideCustomView() {
        val hadFullscreen = customView != null
        customView = null
        customViewCallback = null
        if (hadFullscreen) onFullscreenChanged(null, null)
    }

    /** The view currently shown fullscreen, if any. */
    fun currentCustomView(): View? = customView

    /** True while an HTML5 fullscreen view is attached. */
    fun isFullscreen(): Boolean = customView != null

    // ----------------------------------------------------------- file chooser

    /**
     * Opens the system picker for `<input type=file>`.
     *
     * @return true when the picker was launched; the result then arrives through
     *   [handleActivityResult], which the host Activity must forward.
     */
    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: WebChromeClient.FileChooserParams?,
    ): Boolean {
        // A second chooser request supersedes the first; the old callback must be
        // resolved or the page's upload button stays disabled forever.
        pendingFileChooser?.onReceiveValue(null)
        pendingFileChooser = null

        val launcher = fileChooserLauncher
        if (launcher == null || filePathCallback == null) {
            filePathCallback?.onReceiveValue(null)
            return false
        }

        pendingFileChooser = filePathCallback
        val intent = buildFileChooserIntent(fileChooserParams)
        val launched = runCatching { launcher.launch(intent) }.getOrDefault(false)
        if (!launched) {
            pendingFileChooser = null
            filePathCallback.onReceiveValue(null)
        }
        return launched
    }

    /**
     * Delivers the picker result back to the waiting `<input type=file>`.
     *
     * @return true when [requestCode] belonged to this client.
     */
    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_CODE_FILE_CHOOSER) return false

        val callback = pendingFileChooser ?: return true
        pendingFileChooser = null

        if (resultCode != Activity.RESULT_OK || data == null) {
            callback.onReceiveValue(null)
            return true
        }

        val uris = runCatching { extractUris(data) }.getOrDefault(emptyArray())
        callback.onReceiveValue(uris.ifEmpty { null })
        return true
    }

    /** Resolves a pending upload callback with "cancelled", e.g. on tab close. */
    fun cancelPendingFileChooser() {
        pendingFileChooser?.onReceiveValue(null)
        pendingFileChooser = null
    }

    // ------------------------------------------------------------ permissions

    /**
     * Answers WebRTC camera / microphone / screen-capture requests.
     *
     * Deny by default: a fingerprint-isolated tab must not reach the camera
     * unless the app explicitly allows that origin.
     */
    override fun onPermissionRequest(request: PermissionRequest?) {
        val target = request ?: return
        val granted = runCatching { permissionGranter(target) }.getOrDefault(false)
        runCatching {
            if (granted) target.grant(target.resources) else target.deny()
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?,
    ) {
        val originValue = origin.orEmpty()
        val granted = runCatching { geolocationGranter(originValue) }.getOrDefault(false)
        // `retain = false`: the spoofed profile owns its coordinates, nothing is
        // cached across navigations.
        runCatching { callback?.invoke(originValue, granted, false) }
    }

    // ----------------------------------------------------------------- popups

    /**
     * Routes `window.open` / `target=_blank` to the tab manager.
     *
     * The handler receives the raw [Message] so it can point the
     * `WebView.WebViewTransport` at a newly created tab's WebView.
     */
    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        val handler = onNewWindowRequested ?: return false
        val message = resultMsg ?: return false
        return runCatching { handler(message) }.getOrDefault(false)
    }

    // ------------------------------------------------------------------ utils

    private fun buildFileChooserIntent(params: WebChromeClient.FileChooserParams?): Intent {
        val allowsMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            if (allowsMultiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

        val acceptTypes = params?.acceptTypes?.filter { it.contains('/') }.orEmpty()
        intent.type = when {
            acceptTypes.size == 1 -> acceptTypes.first()
            else -> "*/*"
        }
        if (acceptTypes.size > 1) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes.toTypedArray())
        }
        return intent
    }

    private fun extractUris(data: Intent): Array<Uri> {
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            return Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
        }
        val single = data.data ?: return emptyArray()
        return arrayOf(single)
    }

    /** Host-side launcher abstraction, so this class never holds an Activity. */
    fun interface FileChooserLauncher {
        /** Starts the picker for [intent]; false when no picker could be shown. */
        fun launch(intent: Intent): Boolean
    }

    companion object {
        /** `requestCode` the host Activity must forward to [handleActivityResult]. */
        const val REQUEST_CODE_FILE_CHOOSER: Int = 0x4A11
    }
}
