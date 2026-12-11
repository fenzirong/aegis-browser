package com.aegis.browser.features

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Locale

/**
 * QR rendering for page / URL sharing.
 *
 * zxing picks the smallest version that fits the payload, so a short URL
 * produces a sparse, easy-to-scan code while a long one steps up automatically.
 * The bitmap is always square and produced at the requested pixel size, which
 * keeps Compose `Image` scaling predictable.
 */
object QrCodeHelper {

    /** Smallest bitmap we render; below this scanning gets unreliable. */
    const val MIN_SIZE_PX: Int = 96

    /** Upper bound so a bad caller cannot allocate tens of megabytes. */
    const val MAX_SIZE_PX: Int = 4096

    private const val QUIET_ZONE_MODULES = 1

    /**
     * Renders [content] as a QR code.
     *
     * @param content payload; must not be blank.
     * @param sizePx requested square edge in pixels, clamped to
     *   [MIN_SIZE_PX]..[MAX_SIZE_PX].
     * @throws IllegalArgumentException when [content] is blank.
     * @throws IllegalStateException when the payload cannot fit a QR symbol.
     */
    fun generateQrBitmap(
        content: String,
        sizePx: Int = 512,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
    ): Bitmap {
        require(content.isNotBlank()) { "QR content must not be blank" }
        val size = sizePx.coerceIn(MIN_SIZE_PX, MAX_SIZE_PX)

        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to Charsets.UTF_8.name(),
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to QUIET_ZONE_MODULES,
        )

        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)

        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) foregroundColor else backgroundColor
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** True when [content] fits in a version-40 QR symbol at M correction. */
    fun canEncode(content: String): Boolean {
        if (content.isBlank()) return false
        return runCatching { generateQrBitmap(content, MIN_SIZE_PX) }.isSuccess
    }

    /** Payload kind label for the share sheet. */
    fun describePayload(content: String): String {
        val value = content.trim().lowercase(Locale.ROOT)
        return when {
            value.startsWith("http://") || value.startsWith("https://") -> "url"
            value.startsWith("wifi:") -> "wifi"
            value.startsWith("mailto:") -> "email"
            value.startsWith("tel:") -> "phone"
            value.startsWith("bitcoin:") || value.startsWith("ethereum:") -> "crypto"
            else -> "text"
        }
    }
}
