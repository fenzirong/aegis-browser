package com.aegis.browser.fingerprint

import android.webkit.CookieManager
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One cookie, in the shape the app persists with a profile.
 *
 * [expires] is a Unix timestamp in **seconds** (`0` = session cookie), which is
 * also what the Netscape format stores, so conversions never lose precision.
 */
@Serializable
data class CookieRecord(
    val name: String = "",
    val value: String = "",
    val domain: String = "",
    val path: String = "/",
    val expires: Long = 0L,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    val session: Boolean = true,
) {
    /** `true` when this cookie was set for the exact host and no subdomains. */
    val hostOnly: Boolean get() = !domain.startsWith(".")
}

/**
 * Per-profile cookie jar.
 *
 * `android.webkit.CookieManager` is process-global, so "profile isolation" is
 * implemented as snapshot/restore: export the active profile's jar, wipe the
 * manager, import the next profile's jar. That is exactly what
 * `ProfileManager.switchProfile` does.
 *
 * The Netscape codec is deliberately pure Kotlin and touches no Android class,
 * so it runs in a plain JVM unit test.
 */
class CookieProfileManager {

    /**
     * Snapshot every cookie visible to [urls] as a JSON array of [CookieRecord].
     *
     * `CookieManager#getCookie` only exposes `name=value` pairs (it hides
     * domain/path/expiry), so a record's [CookieRecord.domain] comes from the
     * queried URL and the cookie is marked as a session cookie. That is the
     * maximum fidelity the platform API allows.
     */
    fun exportCookiesForProfile(urls: List<String>): String {
        val records = LinkedHashMap<String, CookieRecord>()
        val manager = cookieManagerOrNull() ?: return encode(emptyList())

        urls.forEach { url ->
            val host = hostOf(url)
            if (host.isNullOrEmpty()) return@forEach
            val header = runCatching { manager.getCookie(url) }.getOrNull()
            if (header.isNullOrBlank()) return@forEach
            parseCookieHeader(header, host).forEach { record -> records[keyOf(record)] = record }
        }
        return encode(records.values.toList())
    }

    /**
     * Restore a JSON array produced by [exportCookiesForProfile].
     *
     * @return how many cookies were handed to `CookieManager`.
     */
    fun importCookiesJson(cookiesJson: String): Int {
        val records = decode(cookiesJson)
        if (records.isEmpty()) return 0
        val manager = cookieManagerOrNull() ?: return 0

        var applied = 0
        runCatching { manager.setAcceptCookie(true) }
        records.forEach { record ->
            val url = urlFor(record) ?: return@forEach
            val header = toSetCookieHeader(record)
            // `setCookie` returns void: acceptance is reported by "no throw".
            if (runCatching { manager.setCookie(url, header) }.isSuccess) applied++
        }
        runCatching { manager.flush() }
        return applied
    }

    /** Wipe the shared jar (used before importing another profile's snapshot). */
    fun clearAllCookies() {
        val manager = cookieManagerOrNull() ?: return
        runCatching { manager.removeAllCookies(null) }
        runCatching { manager.flush() }
    }

    /** JSON -> Netscape `cookies.txt` text. Pure, JVM-testable. */
    fun exportNetscapeCookies(cookiesJson: String): String =
        CookieCodec.toNetscape(decode(cookiesJson))

    /** Netscape `cookies.txt` text -> JSON array. Pure, JVM-testable. */
    fun importNetscapeCookies(netscapeText: String): String =
        encode(CookieCodec.fromNetscape(netscapeText))

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private fun cookieManagerOrNull(): CookieManager? =
        runCatching { CookieManager.getInstance() }.getOrNull()

    private fun urlFor(record: CookieRecord): String? {
        val host = record.domain.trim().removePrefix(".").ifEmpty { return null }
        val scheme = if (record.secure) "https" else "http"
        val path = record.path.ifBlank { "/" }
        return scheme + "://" + host + path
    }

    companion object {

        const val MIME_JSON: String = "application/json"

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            prettyPrint = false
        }

        private val listSerializer = ListSerializer(CookieRecord.serializer())

        /** Host of [url], or `null` when it is not an absolute URL. */
        fun hostOf(url: String): String? = runCatching {
            URI(url.trim()).host?.lowercase()
        }.getOrNull()

        fun encode(records: List<CookieRecord>): String =
            json.encodeToString(listSerializer, records)

        fun decode(cookiesJson: String): List<CookieRecord> {
            if (cookiesJson.isBlank()) return emptyList()
            return runCatching { json.decodeFromString(listSerializer, cookiesJson) }
                .getOrDefault(emptyList())
        }

        fun keyOf(record: CookieRecord): String =
            record.domain + "|" + record.path + "|" + record.name

        /**
         * Split a `Cookie:` request header (`a=1; b=2`) into records bound to
         * [host]. Values keep their own `=` characters.
         */
        fun parseCookieHeader(header: String, host: String, path: String = "/"): List<CookieRecord> =
            header.split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.contains('=') }
                .mapNotNull { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isEmpty()) {
                        null
                    } else {
                        CookieRecord(
                            name = name,
                            value = pair.substringAfter('=').trim(),
                            domain = host,
                            path = path,
                            expires = 0L,
                            secure = false,
                            httpOnly = false,
                            session = true,
                        )
                    }
                }

        /** Build the `Set-Cookie` value handed to `CookieManager#setCookie`. */
        fun toSetCookieHeader(record: CookieRecord): String = buildString {
            append(record.name).append('=').append(record.value)
            append("; Path=").append(record.path.ifBlank { "/" })
            if (!record.session && record.expires > 0L) {
                append("; Expires=").append(httpDate(record.expires))
            }
            if (record.secure) append("; Secure")
            if (record.httpOnly) append("; HttpOnly")
        }

        private fun httpDate(epochSeconds: Long): String {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            return format.format(Date(epochSeconds * 1000L))
        }
    }
}

/**
 * Netscape `cookies.txt` codec.
 *
 * Format: `domain TAB includeSubdomains TAB path TAB secure TAB expiry TAB name TAB value`,
 * with `TRUE`/`FALSE` for the boolean columns and Unix seconds for the expiry.
 * `#HttpOnly_` line prefixes (written by curl) are understood on import.
 */
internal object CookieCodec {

    private const val HEADER = "# Netscape HTTP Cookie File"
    private const val TRUE_TOKEN = "TRUE"
    private const val FALSE_TOKEN = "FALSE"
    private const val HTTP_ONLY_PREFIX = "#HttpOnly_"

    fun toNetscape(records: List<CookieRecord>): String = buildString {
        append(HEADER).append('\n')
        append("# https://curl.se/docs/http-cookies.html").append('\n')
        append("# Generated by Aegis Browser. Do not edit while the browser is running.").append('\n')
        append('\n')
        records.forEach { record ->
            val domain = record.domain.ifBlank { return@forEach }
            append(if (record.httpOnly) HTTP_ONLY_PREFIX else "")
            append(domain).append('\t')
            append(if (record.hostOnly) FALSE_TOKEN else TRUE_TOKEN).append('\t')
            append(record.path.ifBlank { "/" }).append('\t')
            append(if (record.secure) TRUE_TOKEN else FALSE_TOKEN).append('\t')
            append(if (record.session) 0L else record.expires).append('\t')
            append(record.name).append('\t')
            append(record.value).append('\n')
        }
    }

    fun fromNetscape(text: String): List<CookieRecord> {
        val out = ArrayList<CookieRecord>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd('\r')
            if (line.isEmpty()) return@forEach

            var httpOnly = false
            var body = line
            if (body.startsWith(HTTP_ONLY_PREFIX)) {
                httpOnly = true
                body = body.removePrefix(HTTP_ONLY_PREFIX)
            } else if (body.startsWith("#")) {
                return@forEach
            }

            val fields = body.split('\t')
            if (fields.size < 7) return@forEach

            val domain = fields[0].trim()
            val includeSubdomains = fields[1].trim().equals(TRUE_TOKEN, ignoreCase = true)
            val path = fields[2].trim().ifBlank { "/" }
            val secure = fields[3].trim().equals(TRUE_TOKEN, ignoreCase = true)
            val expires = fields[4].trim().toLongOrNull() ?: 0L
            val name = fields[5].trim()
            if (domain.isEmpty() || name.isEmpty()) return@forEach

            out.add(
                CookieRecord(
                    name = name,
                    // The value is the only column allowed to contain tabs.
                    value = fields.drop(6).joinToString("\t"),
                    domain = if (includeSubdomains && !domain.startsWith(".")) "." + domain else domain,
                    path = path,
                    expires = expires,
                    secure = secure,
                    httpOnly = httpOnly,
                    session = expires <= 0L,
                ),
            )
        }
        return out
    }
}
