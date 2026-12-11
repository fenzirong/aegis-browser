package com.aegis.browser.features

import com.aegis.browser.data.model.BrowserSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale

/**
 * A search provider the omnibox can route to.
 *
 * [searchUrlTemplate] and [suggestionsUrlTemplate] use a `%s` placeholder that is
 * replaced with the URL-encoded query.
 */
data class SearchEngine(
    val id: String,
    val displayName: String,
    val searchUrlTemplate: String,
    val suggestionsUrlTemplate: String = "",
    val homepage: String = "",
) {
    fun buildSearchUrl(encodedQuery: String): String = searchUrlTemplate.replace(PLACEHOLDER, encodedQuery)

    fun buildSuggestionsUrl(encodedQuery: String): String? =
        suggestionsUrlTemplate.takeIf { it.isNotBlank() }?.replace(PLACEHOLDER, encodedQuery)

    companion object {
        const val PLACEHOLDER = "%s"
    }
}

/**
 * Omnibox resolution and OpenSearch suggestion fetching.
 *
 * Everything except [fetchSuggestions] is pure Kotlin with no Android
 * dependencies, so the URL-vs-query heuristics are unit-testable on the JVM.
 */
class SearchEngineManager(
    engines: List<SearchEngine> = BUILTIN_ENGINES,
) {

    private val enginesById: Map<String, SearchEngine> =
        engines.associateBy { it.id.lowercase(Locale.ROOT) }

    val engines: List<SearchEngine> = engines

    /** Looks up an engine by id, falling back to the default engine for unknown ids. */
    fun engineFor(engineId: String?): SearchEngine? {
        val id = engineId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return enginesById[id] ?: enginesById[DEFAULT_ENGINE_ID]
    }

    /**
     * Turns whatever the user typed into a navigable URL.
     *
     * Resolution order:
     *  1. blank input → `about:blank`
     *  2. known explicit scheme (`http`, `https`, `about`, `aegis`, `chrome`,
     *     `chrome-extension`, `file`, `data`, `view-source`, …) → passed through
     *  3. IPv4 / IPv6 literal → `http://<literal>` (optional port and path kept)
     *  4. `localhost`, `*.localhost` → `http://`
     *  5. dotted host name with a TLD (optional port and path) → `https://`
     *  6. anything else → the configured engine's search URL
     */
    fun resolveOmniboxInput(input: String, settings: BrowserSettings): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return BLANK_PAGE

        explicitUrl(trimmed)?.let { return it }

        val candidate = trimmed.removePrefix("//")
        if (!candidate.contains(' ') && !candidate.contains('\t')) {
            ipv6Url(candidate)?.let { return it }
            ipv4Url(candidate)?.let { return it }
            localhostUrl(candidate)?.let { return it }
            domainUrl(candidate)?.let { return it }
        }

        return buildSearchUrl(trimmed, settings)
    }

    /** Builds the search URL for [query] using the engine configured in [settings]. */
    fun buildSearchUrl(query: String, settings: BrowserSettings): String {
        val q = query.trim()
        if (q.isEmpty()) return BLANK_PAGE
        val encoded = encodeQuery(q)
        val engineId = settings.searchEngineId.trim().lowercase(Locale.ROOT)

        if (engineId == CUSTOM_ENGINE_ID) {
            customTemplateUrl(settings.customSearchUrl.trim(), encoded)?.let { return it }
            // A custom engine without a usable template degrades to the default engine.
        }

        val engine = engineFor(engineId) ?: enginesById.getValue(DEFAULT_ENGINE_ID)
        return engine.buildSearchUrl(encoded)
    }

    /**
     * Fetches OpenSearch-style JSON suggestions.
     *
     * Never throws: transport failures, non-2xx responses, malformed JSON and
     * unknown engines all resolve to an empty list so the UI can simply hide the
     * dropdown.
     */
    suspend fun fetchSuggestions(
        query: String,
        engineId: String,
        okHttpClient: OkHttpClient,
    ): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()

        val engine = engineFor(engineId) ?: return@withContext emptyList()
        val url = engine.buildSuggestionsUrl(encodeQuery(q)) ?: return@withContext emptyList()

        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*;q=0.8")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                response.body?.string()?.let { parseSuggestions(it) } ?: emptyList()
            }
        }.getOrElse { emptyList() }
    }

    // ---------------------------------------------------------------------
    // Parsing
    // ---------------------------------------------------------------------

    /**
     * Parses the union of suggestion formats used by the built-in engines:
     *
     *  - `["query", ["s1", "s2"]]`      — Google / Bing / DDG / Yandex OpenSearch JSON
     *  - `[{"phrase": "s1"}]`           — DuckDuckGo autocomplete
     *  - `{"q": "query", "g": [{...}]}`  — Baidu `sugrec`
     *
     * The echoed query element is dropped, so the dropdown never repeats what
     * the user already typed.
     */
    fun parseSuggestions(body: String): List<String> {
        val text = body.trim()
        if (text.isEmpty()) return emptyList()
        val root = runCatching { SUGGESTIONS_JSON.parseToJsonElement(text) }.getOrNull()
            ?: return emptyList()

        val out = LinkedHashSet<String>(8)
        when (root) {
            is JsonArray -> {
                if (root.size >= 2 && root[0] is JsonPrimitive && root[1] is JsonArray) {
                    // Classic OpenSearch envelope: element 0 echoes the query.
                    collectSuggestions(root[1], out, depth = 1)
                } else {
                    root.forEach { collectSuggestions(it, out, depth = 1) }
                }
            }

            is JsonObject -> {
                // Scalar members at the root are the echoed query; dive into containers only.
                for ((_, value) in root) {
                    if (value is JsonArray || value is JsonObject) {
                        collectSuggestions(value, out, depth = 1)
                    }
                }
            }

            else -> Unit
        }

        return out.asSequence()
            .filter { it.isNotBlank() }
            .map { it.trim().take(MAX_SUGGESTION_LENGTH) }
            .take(MAX_SUGGESTIONS)
            .toList()
    }

    private fun collectSuggestions(node: JsonElement, out: MutableSet<String>, depth: Int) {
        if (depth > 4 || out.size >= MAX_SUGGESTIONS) return
        when (node) {
            is JsonArray -> node.forEach { collectSuggestions(it, out, depth + 1) }

            is JsonObject -> {
                for ((key, value) in node) {
                    if (value is JsonArray || value is JsonObject) {
                        collectSuggestions(value, out, depth + 1)
                    } else if (value is JsonPrimitive && value.isString &&
                        key.lowercase(Locale.ROOT) in SUGGESTION_STRING_KEYS
                    ) {
                        value.contentOrNull?.let(out::add)
                    }
                }
            }

            is JsonPrimitive -> if (node.isString) node.contentOrNull?.let(out::add)
        }
    }

    // ---------------------------------------------------------------------
    // URL heuristics
    // ---------------------------------------------------------------------

    private fun explicitUrl(value: String): String? {
        val match = SCHEME.find(value) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        if (scheme !in KNOWN_SCHEMES) return null
        return value
    }

    private fun ipv6Url(value: String): String? {
        if (!IPV6.matches(value)) return null
        return "http://$value"
    }

    private fun ipv4Url(value: String): String? {
        val match = IPV4.find(value) ?: return null
        val octets = match.groupValues[1].split('.')
        if (octets.size != 4) return null
        if (octets.any { it.toIntOrNull()?.let { n -> n !in 0..255 } ?: true }) return null
        return "http://$value"
    }

    private fun localhostUrl(value: String): String? {
        val host = value.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .lowercase(Locale.ROOT)
        val isLocal = host == "localhost" || host.endsWith(".localhost")
        if (!isLocal) return null
        return "http://$value"
    }

    private fun domainUrl(value: String): String? {
        // `DOMAIN` is a validator here: its capture groups describe the host
        // labels, not the port, so the port is read off the authority directly.
        if (!DOMAIN.matches(value)) return null
        val authority = value.substringBefore('/').substringBefore('?').substringBefore('#')
        val port = authority.substringAfterLast(':', "")
        if (port.isNotEmpty()) {
            val portNumber = port.toIntOrNull() ?: return null
            if (portNumber !in 1..65535) return null
        }
        return "https://$value"
    }

    private fun customTemplateUrl(template: String, encodedQuery: String): String? {
        if (template.isBlank()) return null
        val resolved = when {
            template.contains(SearchEngine.PLACEHOLDER) ->
                template.replace(SearchEngine.PLACEHOLDER, encodedQuery)
            template.contains("{query}") ->
                template.replace("{query}", encodedQuery)
            else -> template + encodedQuery
        }
        return resolved.takeIf { it.contains(encodedQuery) && looksLikeUrl(resolved) }
    }

    private fun looksLikeUrl(value: String): Boolean =
        value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)

    companion object {

        const val DEFAULT_ENGINE_ID = "google"
        const val CUSTOM_ENGINE_ID = "custom"
        const val BLANK_PAGE = "about:blank"

        private const val MAX_SUGGESTIONS = 10
        private const val MAX_SUGGESTION_LENGTH = 120

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** Raw JSON parse used for suggestions; tolerant of both shapes. */
        private val SUGGESTIONS_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        /** Object keys whose string value is a suggestion. */
        private val SUGGESTION_STRING_KEYS = setOf(
            "q", "phrase", "t", "suggestion", "suggestions", "value",
            "name", "text", "result", "results", "kw", "word",
        )

        private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")

        private val KNOWN_SCHEMES = setOf(
            "http", "https", "about", "aegis", "chrome", "chrome-extension",
            "file", "data", "blob", "view-source", "javascript", "content",
            "intent", "ftp", "ws", "wss", "mailto", "tel", "market", "magnet",
        )

        /** Optional bracketed IPv6 literal, optional port, optional path. */
        private val IPV6 = Regex("^\\[[0-9a-fA-F:]+](:\\d{1,5})?(/\\S*)?$")

        /** Four dotted octets with an optional port and path. */
        private val IPV4 = Regex("^(\\d{1,3}(?:\\.\\d{1,3}){3})(:\\d{1,5})?(?:/\\S*)?$")

        /** `label(.label)+tld` with an optional port and path. */
        private val DOMAIN = Regex(
            "^(([a-zA-Z0-9]([a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?)\\.)+[a-zA-Z]{2,63}(:\\d{1,5})?(/\\S*)?$",
        )

        /** URL-encodes a query for path/query embedding (spaces become `%20`). */
        fun encodeQuery(query: String): String =
            URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20")

        /** The stock engine roster. */
        val BUILTIN_ENGINES: List<SearchEngine> = listOf(
            SearchEngine(
                id = "google",
                displayName = "Google",
                searchUrlTemplate = "https://www.google.com/search?q=%s&ie=UTF-8",
                suggestionsUrlTemplate = "https://suggestqueries.google.com/complete/search?client=firefox&q=%s",
                homepage = "https://www.google.com",
            ),
            SearchEngine(
                id = "bing",
                displayName = "Bing",
                searchUrlTemplate = "https://www.bing.com/search?q=%s",
                suggestionsUrlTemplate = "https://api.bing.com/osjson.aspx?query=%s",
                homepage = "https://www.bing.com",
            ),
            SearchEngine(
                id = "duckduckgo",
                displayName = "DuckDuckGo",
                searchUrlTemplate = "https://duckduckgo.com/?q=%s",
                suggestionsUrlTemplate = "https://duckduckgo.com/ac/?type=list&q=%s",
                homepage = "https://duckduckgo.com",
            ),
            SearchEngine(
                id = "baidu",
                displayName = "百度",
                searchUrlTemplate = "https://www.baidu.com/s?ie=utf-8&wd=%s",
                suggestionsUrlTemplate = "https://www.baidu.com/sugrec?prod=pc&wd=%s",
                homepage = "https://www.baidu.com",
            ),
            SearchEngine(
                id = "yandex",
                displayName = "Yandex",
                searchUrlTemplate = "https://yandex.com/search/?text=%s",
                suggestionsUrlTemplate = "https://suggest.yandex.com/suggest-ff.cgi?part=%s",
                homepage = "https://yandex.com",
            ),
            SearchEngine(
                id = "brave",
                displayName = "Brave Search",
                searchUrlTemplate = "https://search.brave.com/search?q=%s",
                suggestionsUrlTemplate = "https://search.brave.com/api/suggest?q=%s",
                homepage = "https://search.brave.com",
            ),
            SearchEngine(
                id = CUSTOM_ENGINE_ID,
                displayName = "Custom",
                searchUrlTemplate = "https://www.google.com/search?q=%s",
                suggestionsUrlTemplate = "",
                homepage = "",
            ),
        )
    }
}
