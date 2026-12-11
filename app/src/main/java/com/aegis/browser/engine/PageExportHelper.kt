package com.aegis.browser.engine

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Screenshot and PDF export for the current page.
 *
 * Both operations are WebView-bound and must ultimately run on the UI thread;
 * [captureScreenshot] hops there when called from a background coroutine and
 * [printWebPageToPdf] re-posts itself when it needs to.
 */
object PageExportHelper {

    /** Upper bound on how long a background caller waits for the UI thread. */
    private const val SCREENSHOT_TIMEOUT_MS = 2_000L

    private const val FALLBACK_JOB_NAME = "Aegis Page"
    private const val RESOLUTION_ID = "aegis-pdf"
    private const val RESOLUTION_LABEL = "Aegis PDF"

    /**
     * Renders [webView]'s visible viewport into a new [Bitmap].
     *
     * @return the screenshot, or `null` when the view has no valid size, drawing
     *   fails, or allocation fails on a very tall surface.
     */
    fun captureScreenshot(webView: WebView): Bitmap? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return drawToBitmap(webView)
        }

        val holder = AtomicReference<Bitmap?>(null)
        val latch = CountDownLatch(1)
        val posted = webView.post {
            runCatching { holder.set(drawToBitmap(webView)) }
            latch.countDown()
        }
        if (!posted) return null
        if (!latch.await(SCREENSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
        return holder.get()
    }

    /**
     * Creates a PDF of [webView]'s content through the platform print framework.
     *
     * The user still confirms the destination in the system print dialog; nothing
     * is written to disk by this module.
     *
     * @param jobName label shown in the print queue; blank falls back to the page
     *   title, then to a generic name.
     */
    @Suppress("DEPRECATION")
    fun printWebPageToPdf(activity: Activity, webView: WebView, jobName: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread { printWebPageToPdf(activity, webView, jobName) }
            return
        }

        val printManager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val attributes = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setResolution(PrintAttributes.Resolution(RESOLUTION_ID, RESOLUTION_LABEL, 600, 600))
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()

        val resolvedName = resolveJobName(webView, jobName)
        val adapter = runCatching { webView.createPrintDocumentAdapter(resolvedName) }.getOrNull() ?: return
        runCatching { printManager.print(resolvedName, adapter, attributes) }
    }

    // ----------------------------------------------------------------- private

    private fun drawToBitmap(webView: WebView): Bitmap? {
        val width = webView.width.takeIf { it > 0 } ?: webView.measuredWidth
        val height = webView.height.takeIf { it > 0 } ?: webView.measuredHeight
        if (width <= 0 || height <= 0) return null

        val bitmap = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null

        return runCatching {
            webView.draw(Canvas(bitmap))
            bitmap
        }.getOrElse {
            bitmap.recycle()
            null
        }
    }

    private fun resolveJobName(webView: WebView, jobName: String): String {
        val explicit = jobName.trim()
        if (explicit.isNotEmpty()) return explicit

        val title = runCatching { webView.title }.getOrNull()?.trim().orEmpty()
        return title.ifEmpty { FALLBACK_JOB_NAME }
    }
}
