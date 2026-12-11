package com.aegis.browser.extensions

import java.net.URI
import java.util.Locale

/**
 * Chromium-compatible match-pattern matching plus the two glob dialects an
 * extension runtime also needs: Userscript `@include` / `@exclude` globs, and
 * declarativeNetRequest `urlFilter` syntax.
 *
 * A Chromium match pattern is `<scheme>://<host><path>`. The four shapes that
 * matter here:
 *
 *  - `<all_urls>` — every navigable scheme.
 *  - a bare `*` scheme, a `*.example.com` host and a trailing path wildcard,
 *    matching the apex domain and all its subdomains over http and https.
 *  - an explicit `https` scheme with an exact host and a wildcard path prefix.
 *  - `file` with an empty host and a wildcard path.
 *
 * The `*` scheme matches `http` and `https` only — that is what Chromium does,
 * and it is why `<all_urls>` exists for everything else.
 */
object MatchPatternMatcher {

    /** The special token matching every navigable URL. */
    const val ALL_URLS = "<all_urls>"

    /** Schemes `<all_urls>` is allowed to match. */
    private val ALL_URL_SCHEMES = setOf(
        "http", "https", "file", "ftp", "ws", "wss", "urn", "chrome-extension",
    )

    /** Schemes a bare `*://` pattern is allowed to match. */
    private val STAR_SCHEMES = setOf("http", "https")

    /** Every scheme a pattern may name explicitly. */
    private val SCHEMES = setOf(
        "*", "http", "https", "file", "ftp", "ws", "wss", "urn", "chrome-extension",
    )

    /** A decomposed Chromium match pattern. */
    data class MatchPattern(
        val scheme: String,
        val host: String,
        val port: String?,
        val path: String,
        val raw: String,
    )

    /** A decomposed `scheme://host:port/path` URL. */
    private data class UrlParts(
        val scheme: String,
        val host: String,
        val port: String?,
        val pathWithQuery: String,
        val raw: String,
    )

    // ---------------------------------------------------------------- parsing

    /**
     * Splits [pattern] into scheme / host / port / path.
     *
     * @return `null` when [pattern] has no `://` separator or a missing host.
     */
    fun parsePattern(pattern: String): MatchPattern? {
        val raw = pattern.trim()
        if (raw.isEmpty()) return null
        if (raw == ALL_URLS) return MatchPattern("all_urls", "*", null, "/*", raw)

        val schemeEnd = raw.indexOf("://")
        if (schemeEnd <= 0) return null

        val scheme = raw.substring(0, schemeEnd).lowercase(Locale.US)
        if (scheme.isBlank()) return null

        val rest = raw.substring(schemeEnd + 3)
        if (rest.isEmpty()) return null

        val pathStart = rest.indexOf('/')
        val authorityPart = if (pathStart < 0) rest else rest.substring(0, pathStart)
        val path = if (pathStart < 0) "/" else rest.substring(pathStart)

        var authority = authorityPart
        var port: String? = null
        // A colon not followed by digits is not a port separator. IPv6 literals
        // in brackets are rejected — Chromium match patterns do not support them.
        if (!authority.startsWith("[")) {
            val colon = authority.lastIndexOf(':')
            if (colon in 0 until authority.length - 1) {
                val maybePort = authority.substring(colon + 1)
                if (maybePort.all { it.isDigit() }) {
                    port = maybePort
                    authority = authority.substring(0, colon)
                }
            }
        } else {
            return null
        }

        val host = authority.lowercase(Locale.US)
        if (host.isEmpty()) return null

        return MatchPattern(scheme = scheme, host = host, port = port, path = path, raw = raw)
    }

    /** `true` when [pattern] is a syntactically valid Chromium match pattern. */
    fun isValidPattern(pattern: String): Boolean {
        val parsed = parsePattern(pattern) ?: return false
        if (parsed.raw == ALL_URLS) return true
        if (parsed.scheme !in SCHEMES) return false
        // The path must be spelled out: `https://example.com` is not a match
        // pattern, `https://example.com/*` is. `parsePattern` is lenient and
        // defaults the path to `/`, so the raw text is checked instead.
        if (!hasExplicitPath(parsed.raw)) return false
        if (!parsed.path.startsWith("/")) return false
        // Wildcards in the host are only valid as a leading "*." label or "*".
        if (parsed.host.contains('*')) {
            return parsed.host == "*" || parsed.host.startsWith("*.")
        }
        return true
    }

    /**
     * `true` when the raw pattern carries a `/` after its `://` separator.
     *
     * Match patterns always include a path component; a bare
     * `https://example.com` is a URL, not a pattern.
     */
    private fun hasExplicitPath(pattern: String): Boolean {
        val separator = pattern.indexOf("://")
        if (separator < 0) return false
        return pattern.substring(separator + 3).contains('/')
    }

    private fun parseUrl(url: String): UrlParts? {
        val raw = url.trim()
        if (raw.isEmpty()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val port = if (uri.port > 0) uri.port.toString() else null
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val query = uri.rawQuery
        val pathWithQuery = if (query.isNullOrEmpty()) path else "$path?$query"
        return UrlParts(scheme = scheme, host = host, port = port, pathWithQuery = pathWithQuery, raw = raw)
    }

    // --------------------------------------------------------------- matching

    /** Chromium semantics for a single [pattern] against [url]. */
    fun matches(pattern: String, url: String): Boolean {
        val parsed = parsePattern(pattern) ?: return false
        val parts = parseUrl(url) ?: return false

        if (parsed.raw == ALL_URLS) return parts.scheme in ALL_URL_SCHEMES

        // Scheme.
        when (parsed.scheme) {
            "*" -> if (parts.scheme !in STAR_SCHEMES) return false
            else -> if (parts.scheme != parsed.scheme) return false
        }

        // Port: only constrained when the pattern spells one out.
        if (parsed.port != null && parsed.port != parts.port) return false

        // Host.
        if (!matchesHost(parsed.host, parts.host)) return false

        // Path.
        return matchesPath(parsed.path, parts.pathWithQuery)
    }

    private fun matchesHost(patternHost: String, urlHost: String): Boolean {
        if (patternHost == "*" || patternHost.isEmpty()) return true
        val target = urlHost.lowercase(Locale.US)
        return when {
            patternHost.startsWith("*.") -> {
                val base = patternHost.substring(2)
                target == base || target.endsWith(".$base")
            }
            else -> patternHost.equals(target, ignoreCase = true)
        }
    }

    private fun matchesPath(patternPath: String, urlPathWithQuery: String): Boolean {
        if (patternPath == "/*" || patternPath.isEmpty()) return true
        return globRegex(patternPath, anchored = true).matches(urlPathWithQuery)
    }

    /**
     * `true` when any of [patterns] matches [url] and none of [excludes] do.
     * Mirrors content-script semantics: excludes always win.
     */
    fun matchesAny(
        patterns: Iterable<String>,
        url: String,
        excludes: Iterable<String> = emptyList(),
    ): Boolean {
        if (excludes.any { matchesGlob(it, url) }) return false
        return patterns.any { matchesGlob(it, url) }
    }

    /**
     * Userscript `@include` / `@exclude` matching.
     *
     * Supports three dialects, tried in order:
     *  1. `/regex/` — a raw regular expression, matched with `containsMatchIn`.
     *  2. Anything containing `://` — a Chromium match pattern, so a wildcard
     *     scheme with a `*.example.com` host behaves exactly as it does for
     *     content scripts.
     *  3. Everything else — a plain full-URL glob where `*` matches any run of
     *     characters (`*example.com*`).
     */
    fun matchesGlob(pattern: String, url: String): Boolean {
        val raw = pattern.trim()
        if (raw.isEmpty()) return false
        if (raw == "*") return true

        if (raw.length > 2 && raw.startsWith("/") && raw.endsWith("/")) {
            val regex = runCatching { Regex(raw.substring(1, raw.length - 1)) }.getOrNull()
            return regex?.containsMatchIn(url) ?: false
        }

        if (raw.contains("://") || raw == ALL_URLS) {
            if (matches(raw, url)) return true
            // A userscript pattern may put a wildcard inside the host or path in
            // ways a strict match pattern forbids; fall back to a raw glob.
            if (globRegex(raw, anchored = true).matches(url)) return true
        }

        return globRegex(raw, anchored = true).matches(url)
    }

    /**
     * declarativeNetRequest `urlFilter` matching (Adblock-style syntax):
     * `||domain` domain anchor, `|` start/end anchors, `*` wildcard, and `^`
     * separator.
     */
    fun matchesDnrUrlFilter(filter: String, url: String): Boolean {
        val raw = filter.trim()
        if (raw.isEmpty() || url.isBlank()) return false
        val regex = dnrFilterRegex(raw) ?: return false
        return regex.containsMatchIn(url)
    }

    // ----------------------------------------------------------------- regexes

    private val globCache = HashMap<String, Regex>()

    /**
     * Compiles a glob where `*` matches any run of characters and `?` matches a
     * single character. Everything else is taken literally.
     */
    fun globRegex(glob: String, anchored: Boolean = true): Regex {
        val key = if (anchored) "A:$glob" else "U:$glob"
        synchronized(globCache) {
            globCache[key]?.let { return it }
            val sb = StringBuilder()
            if (anchored) sb.append('^')
            for (ch in glob) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    else -> sb.append(Regex.escape(ch.toString()))
                }
            }
            if (anchored) sb.append('$')
            val regex = Regex(sb.toString())
            globCache[key] = regex
            return regex
        }
    }

    private val dnrCache = HashMap<String, Regex?>()

    private fun dnrFilterRegex(filter: String): Regex? {
        synchronized(dnrCache) {
            if (dnrCache.containsKey(filter)) return dnrCache[filter]
            val built = runCatching { buildDnrRegex(filter) }.getOrNull()
            dnrCache[filter] = built
            return built
        }
    }

    private fun buildDnrRegex(filter: String): Regex {
        var rest = filter
        val sb = StringBuilder()

        when {
            rest.startsWith("||") -> {
                rest = rest.substring(2)
                sb.append("^(?:[a-z][a-z0-9+.\\-]*:)?//(?:[^/?#]*\\.)?")
            }
            rest.startsWith("|") -> {
                rest = rest.substring(1)
                sb.append('^')
            }
            else -> sb.append(".*")
        }

        var endAnchored = false
        if (rest.endsWith("|")) {
            rest = rest.dropLast(1)
            endAnchored = true
        }

        for (ch in rest) {
            when (ch) {
                '*' -> sb.append(".*")
                // "Separator": anything that is not alphanumeric and not one of
                // the characters that may appear inside a host/path token.
                '^' -> sb.append("(?:[^a-zA-Z0-9_\\-.%]|$)")
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }

        sb.append(if (endAnchored) "$" else ".*")
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}
