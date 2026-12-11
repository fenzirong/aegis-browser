package com.aegis.browser.extensions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Where an extension package originates from. */
enum class ExtensionStore {
    CHROME_WEB_STORE,
    EDGE_ADDONS,

    /** Installed from a local `.crx` / `.zip` / `.user.js` payload. */
    LOCAL,
    ;

    companion object {
        /** Maps the persisted [com.aegis.browser.data.model.InstalledExtension.source] string. */
        fun fromSource(source: String?): ExtensionStore = when (source?.uppercase(Locale.US)) {
            "CHROME_WEB_STORE", "CHROME", "CWS" -> CHROME_WEB_STORE
            "EDGE_ADDONS", "EDGE", "EDGE_ADDON" -> EDGE_ADDONS
            else -> LOCAL
        }
    }
}

/**
 * A store reference resolved from a user-supplied URL or bare extension id.
 *
 * [extensionId] is always the canonical 32 character `a`-`p` id used by both
 * the Chrome Web Store and the Microsoft Edge Add-ons catalogue.
 */
data class StoreExtensionRef(
    val extensionId: String,
    val store: ExtensionStore,
    val name: String? = null,
    val canonicalUrl: String = "",
) {
    /** The CRX update-endpoint URL that serves this extension's package. */
    fun crxUrl(): String = when (store) {
        ExtensionStore.EDGE_ADDONS -> ExtensionStoreClient.buildEdgeCrxUrl(extensionId)
        ExtensionStore.CHROME_WEB_STORE, ExtensionStore.LOCAL ->
            ExtensionStoreClient.buildChromeCrxUrl(extensionId)
    }
}

/**
 * Chrome Web Store / Microsoft Edge Add-ons client.
 *
 * Handles three things:
 *  - recognising a store detail URL and pulling the extension id out of it,
 *  - building the two official CRX update URLs,
 *  - downloading the CRX bytes.
 *
 * Extension ids in both stores are 32 characters from `a` to `p` (hexadecimal
 * digits remapped onto the alphabet), which makes id extraction from a free
 * form path segment unambiguous.
 */
object ExtensionStoreClient {

    /** Chrome's CRX update endpoint (`clients2.google.com/service/update2/crx`). */
    const val CHROME_CRX_ENDPOINT = "https://clients2.google.com/service/update2/crx"

    /** Edge's CRX update endpoint (`edge.microsoft.com/…/v1/crx`). */
    const val EDGE_CRX_ENDPOINT = "https://edge.microsoft.com/extensionwebstorebase/v1/crx"

    const val CHROME_STORE_HOST = "chromewebstore.google.com"
    const val CHROME_LEGACY_STORE_HOST = "chrome.google.com"
    const val EDGE_STORE_HOST = "microsoftedge.microsoft.com"

    /** The browser version advertised to the update service. */
    const val ADVERTISED_PRODUCT_VERSION = "131.0.6778.200"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.6778.200 Mobile Safari/537.36"

    private val ID_REGEX = Regex("^[a-p]{32}$")

    /** Finds a 32-char extension id anywhere inside a string (query params, paths). */
    private val ID_IN_TEXT_REGEX = Regex("(?:^|[^a-p])([a-p]{32})(?:[^a-p]|$)")

    /** `true` when [candidate] is a syntactically valid extension id. */
    fun isValidExtensionId(candidate: String): Boolean = ID_REGEX.matches(candidate)

    /** Extracts the first valid extension id embedded in [text], or `null`. */
    fun extractExtensionId(text: String): String? {
        val trimmed = text.trim()
        if (isValidExtensionId(trimmed)) return trimmed
        return ID_IN_TEXT_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
    }

    /**
     * Recognises a Chrome Web Store or Edge Add-ons detail URL.
     *
     * Accepted shapes (trailing slug and query strings are optional):
     *  - `https://chromewebstore.google.com/detail/<slug>/<id>`
     *  - `https://chromewebstore.google.com/detail/<id>`
     *  - `https://chrome.google.com/webstore/detail/<slug>/<id>`
     *  - `https://microsoftedge.microsoft.com/addons/detail/<slug>/<id>`
     *
     * @return the resolved reference, or `null` when [url] is not a store URL.
     */
    fun detectStoreUrl(url: String): StoreExtensionRef? {
        val raw = url.trim()
        if (raw.isEmpty()) return null

        val withScheme = when {
            raw.startsWith("http://", ignoreCase = true) ||
                raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("//") -> "https:$raw"
            else -> "https://$raw"
        }

        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        val pathSegments = uri.path.orEmpty()
            .split('/')
            .filter { it.isNotBlank() }

        return when (host) {
            CHROME_STORE_HOST -> buildRef(pathSegments, ExtensionStore.CHROME_WEB_STORE, "detail")
            CHROME_LEGACY_STORE_HOST -> {
                val marker = pathSegments.indexOfFirst { it.equals("webstore", ignoreCase = true) }
                if (marker < 0) null else buildRef(pathSegments, ExtensionStore.CHROME_WEB_STORE, "detail")
            }
            EDGE_STORE_HOST -> {
                val marker = pathSegments.indexOfFirst { it.equals("addons", ignoreCase = true) }
                if (marker < 0) null else buildRef(pathSegments, ExtensionStore.EDGE_ADDONS, "detail")
            }
            else -> null
        }
    }

    /**
     * Resolves arbitrary installer input: a store URL, a bare 32-char id, or a
     * `chrome-extension://<id>/…` URL.
     *
     * @param sourceHint `"EDGE_ADDONS"` selects the Edge endpoint for a bare id;
     *   anything else defaults to the Chrome Web Store.
     */
    fun resolveInput(input: String, sourceHint: String? = null): StoreExtensionRef? {
        val raw = input.trim()
        if (raw.isEmpty()) return null

        if (raw.startsWith("chrome-extension://", ignoreCase = true)) {
            val id = raw.substringAfter("://").substringBefore('/')
            if (!isValidExtensionId(id)) return null
            val store = ExtensionStore.fromSource(sourceHint)
            return StoreExtensionRef(
                extensionId = id,
                store = if (store == ExtensionStore.LOCAL) ExtensionStore.CHROME_WEB_STORE else store,
                canonicalUrl = if (store == ExtensionStore.EDGE_ADDONS) {
                    "https://$EDGE_STORE_HOST/addons/detail/$id"
                } else {
                    "https://$CHROME_STORE_HOST/detail/$id"
                },
            )
        }

        detectStoreUrl(raw)?.let { return it }

        val bareId = extractExtensionId(raw) ?: return null
        val store = ExtensionStore.fromSource(sourceHint)
        return StoreExtensionRef(
            extensionId = bareId,
            store = if (store == ExtensionStore.LOCAL) ExtensionStore.CHROME_WEB_STORE else store,
            canonicalUrl = if (store == ExtensionStore.EDGE_ADDONS) {
                "https://$EDGE_STORE_HOST/addons/detail/$bareId"
            } else {
                "https://$CHROME_STORE_HOST/detail/$bareId"
            },
        )
    }

    private fun buildRef(
        segments: List<String>,
        store: ExtensionStore,
        detailSegment: String,
    ): StoreExtensionRef? {
        val detailIndex = segments.indexOfFirst { it.equals(detailSegment, ignoreCase = true) }
        if (detailIndex < 0) return null

        val tail = segments.drop(detailIndex + 1)
        if (tail.isEmpty()) return null

        // The id is the final id-shaped segment; the optional slug precedes it.
        val idIndex = tail.indexOfLast { isValidExtensionId(it) }
        if (idIndex < 0) return null
        val extensionId = tail[idIndex]
        val slug = tail.subList(0, idIndex).joinToString("/").takeIf { it.isNotBlank() }
        val name = slug?.let(::decodeSlug)

        val canonicalUrl = when (store) {
            ExtensionStore.EDGE_ADDONS ->
                "https://$EDGE_STORE_HOST/addons/detail/${slug ?: extensionId}/$extensionId"
            ExtensionStore.CHROME_WEB_STORE, ExtensionStore.LOCAL ->
                "https://$CHROME_STORE_HOST/detail/${slug ?: extensionId}/$extensionId"
        }

        return StoreExtensionRef(
            extensionId = extensionId,
            store = store,
            name = name,
            canonicalUrl = canonicalUrl,
        )
    }

    private fun decodeSlug(slug: String): String {
        val percentDecoded = runCatching {
            URLDecoder.decode(slug, "UTF-8")
        }.getOrDefault(slug)
        // Store slugs are hyphen-joined (`ublock-origin`); the catalogue renders
        // the same title with spaces, so mirror that here.
        return percentDecoded.replace('+', ' ').replace('-', ' ').trim()
    }

    /**
     * Builds the Chrome Web Store CRX download URL for [extensionId].
     *
     * `acceptformat=crx2,crx3` lets the server pick the newest container it
     * supports; Aegis handles both.
     */
    fun buildChromeCrxUrl(extensionId: String): String =
        "$CHROME_CRX_ENDPOINT?response=redirect" +
            "&prodversion=$ADVERTISED_PRODUCT_VERSION" +
            "&acceptformat=crx2,crx3" +
            "&x=id%3D${extensionId}%26uc"

    /** Builds the Microsoft Edge Add-ons CRX download URL for [extensionId]. */
    fun buildEdgeCrxUrl(extensionId: String): String =
        "$EDGE_CRX_ENDPOINT?response=redirect" +
            "&prod=chromiumcrx" +
            "&prodchannel=" +
            "&x=id%3D${extensionId}%26installsource%3Dondemand%26uc"

    /**
     * Downloads the raw CRX/zip bytes behind [url].
     *
     * @throws IOException on a non-2xx status, an empty body, or a transport
     *   failure.
     */
    suspend fun downloadCrx(url: String, okHttpClient: OkHttpClient): ByteArray =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("CRX download failed: HTTP ${response.code} for $url")
                }
                val body = response.body ?: throw IOException("CRX download returned an empty body: $url")
                val bytes = body.bytes()
                if (bytes.isEmpty()) throw IOException("CRX download returned 0 bytes: $url")
                if (bytes.size < 4) throw IOException("CRX download returned a truncated payload: $url")
                bytes
            }
        }
}
