package com.aegis.browser.extensions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * One `content_scripts` entry from a Chrome/Edge manifest.
 *
 * Field names mirror the manifest (`exclude_matches`, `run_at`, `all_frames`)
 * but are camel-cased so the same class can be round-tripped through
 * `InstalledExtension.contentScriptsJson`.
 */
@Serializable
data class ContentScriptSpec(
    val matches: List<String>,
    val excludeMatches: List<String> = emptyList(),
    val js: List<String> = emptyList(),
    val css: List<String> = emptyList(),
    val runAt: String = "document_idle",
    val allFrames: Boolean = false,
)

/**
 * A single declarativeNetRequest rule reduced to what the runtime evaluates.
 *
 * Chrome stores full rules (`action`, `condition`, `priority`, …); Aegis keeps
 * the id, the URL filter and the action type, which is enough to answer
 * "should this request be blocked?".
 */
@Serializable
data class DnrRuleSpec(
    val id: Int,
    val urlFilter: String,
    val actionType: String = "block",
    /** `true` when [urlFilter] holds a regular expression rather than a filter. */
    val isRegex: Boolean = false,
) {
    /** `true` when this rule asks the network layer to abort the request. */
    val isBlock: Boolean get() = actionType.equals("block", ignoreCase = true)
}

/** A parsed `// ==UserScript==` block plus its body. */
@Serializable
data class ParsedUserscript(
    val name: String,
    val version: String = "0.0.0",
    val description: String = "",
    val namespace: String = "",
    /** `@match` entries (Chromium match patterns). */
    val matches: List<String> = emptyList(),
    /** `@include` entries (globs, match patterns or `/regex/`). */
    val includes: List<String> = emptyList(),
    /** `@exclude` entries. */
    val excludes: List<String> = emptyList(),
    /** Normalised Chrome `run_at` value: `document_start`/`document_end`/`document_idle`. */
    val runAt: String = "document_end",
    val grants: List<String> = emptyList(),
    val allFrames: Boolean = true,
    /** Every `@key value` pair exactly as written, key lowercased. */
    val meta: Map<String, String> = emptyMap(),
    /** Raw header text including delimiters, kept for re-serialisation. */
    val headerRaw: String = "",
    /** Script source with the metadata block removed. */
    val body: String = "",
) {
    /** Every injection pattern, `@match` first then `@include`. */
    val allPatterns: List<String> get() = matches + includes
}

/** Everything the extension host needs from a `manifest.json`. */
data class ParsedManifest(
    val manifestVersion: Int = 3,
    val name: String = "",
    val version: String = "0.0.0",
    val description: String = "",
    val defaultLocale: String? = null,
    val defaultPopup: String? = null,
    val optionsPage: String? = null,
    val iconPath: String? = null,
    /** Raw `permissions` array (API permissions *and* MV2 host patterns). */
    val permissions: List<String> = emptyList(),
    /** MV3 `host_permissions`. */
    val hostPermissions: List<String> = emptyList(),
    val optionalPermissions: List<String> = emptyList(),
    val contentScripts: List<ContentScriptSpec> = emptyList(),
    val dnrRules: List<DnrRuleSpec> = emptyList(),
    /** `declarative_net_request.rule_resources[].path` for enabled rulesets. */
    val dnrRuleFiles: List<String> = emptyList(),
    val webAccessibleResources: List<String> = emptyList(),
    val backgroundServiceWorker: String? = null,
    val backgroundScripts: List<String> = emptyList(),
    val backgroundPage: String? = null,
    val minimumChromeVersion: String? = null,
    /** The manifest text this instance was produced from. */
    val rawJson: String = "",
    /** Present when the "manifest" came from a userscript header instead. */
    val userScript: ParsedUserscript? = null,
) {
    /** `true` when the source was a `.user.js` file rather than a manifest. */
    val isUserScript: Boolean get() = userScript != null

    /** Host patterns granted by this manifest, MV2 and MV3 combined. */
    val allHostPatterns: List<String>
        get() = (hostPermissions + permissions.filter { isHostPattern(it) })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** `true` when [candidate] is a URL-bearing perm rather than an API name. */
    fun isHostPattern(candidate: String): Boolean {
        val value = candidate.trim()
        return value == MatchPatternMatcher.ALL_URLS ||
            value.contains("://") ||
            value.startsWith("*.") ||
            value == "*"
    }

    companion object {
        /** Builds a manifest view of a userscript so the installer can share one path. */
        fun fromUserScript(script: ParsedUserscript): ParsedManifest = ParsedManifest(
            manifestVersion = 3,
            name = script.name,
            version = script.version,
            description = script.description,
            contentScripts = listOf(
                ContentScriptSpec(
                    matches = script.allPatterns.ifEmpty { listOf(MatchPatternMatcher.ALL_URLS) },
                    excludeMatches = script.excludes,
                    runAt = script.runAt,
                    allFrames = script.allFrames,
                ),
            ),
            permissions = script.grants,
            userScript = script,
        )
    }
}

/**
 * Parses Chrome/Edge extension manifests (MV2 and MV3) and userscript headers.
 *
 * The parser is deliberately lenient: unknown keys are ignored, wrong types fall
 * back to defaults, and a totally broken document yields an empty
 * [ParsedManifest] rather than an exception, because a single malformed
 * extension must never take down the installer.
 */
object ManifestParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** Serialiser shared with [ExtensionManager] when persisting specs. */
    val codec: Json get() = json

    private val MESSAGE_REFERENCE = Regex("^__MSG_(.+?)__$")

    /** `true` when [value] is a `__MSG_key__` placeholder. */
    fun isMessageReference(value: String): Boolean = MESSAGE_REFERENCE.matches(value.trim())

    // ------------------------------------------------------------------ entry

    /**
     * Parses [manifestJson].
     *
     * @param messages `_locales/<lang>/messages.json` content flattened by
     *   [parseMessages]; used to resolve `__MSG_key__` placeholders.
     * @param defaultLocale reported back on [ParsedManifest.defaultLocale].
     */
    fun parse(
        manifestJson: String,
        messages: Map<String, String> = emptyMap(),
        defaultLocale: String? = null,
    ): ParsedManifest {
        val root = runCatching { json.parseToJsonElement(manifestJson) as? JsonObject }
            .getOrNull() ?: return ParsedManifest(rawJson = manifestJson, defaultLocale = defaultLocale)

        fun text(key: String): String? = resolve(root, key, messages)

        val manifestVersion = root.int("manifest_version") ?: 3
        val contentScripts = parseContentScripts(root["content_scripts"], messages)

        val background = root.obj("background")
        val serviceWorker = background?.text("service_worker")
        val backgroundScripts = background?.strList("scripts").orEmpty()
        val backgroundPage = background?.text("page")

        val actionObj = root.obj("action")
        val browserAction = root.obj("browser_action")
        val pageAction = root.obj("page_action")

        val defaultPopup = actionObj?.text("default_popup")
            ?: browserAction?.text("default_popup")
            ?: pageAction?.text("default_popup")

        val optionsPage = text("options_page")
            ?: root.obj("options_ui")?.text("page")

        val iconPath = pickIcon(root["icons"])
            ?: pickIcon(actionObj?.get("default_icon"))
            ?: pickIcon(browserAction?.get("default_icon"))
            ?: pickIcon(pageAction?.get("default_icon"))

        val dnr = root.obj("declarative_net_request")
        val ruleFiles = ArrayList<String>()
        dnr?.get("rule_resources")?.asArray()?.forEach { element ->
            val resource = element as? JsonObject ?: return@forEach
            val enabled = resource.bool("enabled") ?: true
            if (!enabled) return@forEach
            resource.text("path")?.takeIf { it.isNotBlank() }?.let(ruleFiles::add)
        }

        val inlineRules = if (dnr != null) parseDnrRulesFrom(dnr["rules"], messages) else emptyList()

        return ParsedManifest(
            manifestVersion = manifestVersion,
            name = text("name") ?: "",
            version = text("version") ?: "0.0.0",
            description = text("description") ?: "",
            defaultLocale = defaultLocale,
            defaultPopup = defaultPopup?.takeIf { it.isNotBlank() },
            optionsPage = optionsPage?.takeIf { it.isNotBlank() },
            iconPath = iconPath,
            permissions = root.strList("permissions"),
            hostPermissions = root.strList("host_permissions"),
            optionalPermissions = root.strList("optional_permissions"),
            contentScripts = contentScripts,
            dnrRules = inlineRules,
            dnrRuleFiles = ruleFiles.distinct(),
            webAccessibleResources = parseWebAccessibleResources(root["web_accessible_resources"], messages),
            backgroundServiceWorker = serviceWorker?.takeIf { it.isNotBlank() },
            backgroundScripts = backgroundScripts,
            backgroundPage = backgroundPage?.takeIf { it.isNotBlank() },
            minimumChromeVersion = root.text("minimum_chrome_version"),
            rawJson = manifestJson,
        )
    }

    /**
     * Parses [manifestJson] and resolves `__MSG_key__` from the locale bundle.
     *
     * @param localeJsons map of locale folder name (`en`, `zh_CN`) to the raw
     *   `messages.json` text. The first entry of [preferredLocales] that exists
     *   wins; remaining locales are merged underneath as a fallback.
     */
    fun parseWithLocales(
        manifestJson: String,
        localeJsons: Map<String, String>,
        preferredLocales: List<String> = listOf("en", "zh_CN", "zh", "en_US"),
    ): ParsedManifest {
        val ordered = ArrayList<String>()
        preferredLocales.forEach { locale ->
            localeJsons.keys.firstOrNull { it.equals(locale, ignoreCase = true) }?.let(ordered::add)
        }
        localeJsons.keys.forEach { if (it !in ordered) ordered.add(it) }

        // Merge lowest priority first so the preferred locale wins.
        val merged = LinkedHashMap<String, String>()
        ordered.asReversed().forEach { locale ->
            localeJsons[locale]?.let { raw ->
                parseMessages(raw).forEach { (key, value) -> merged[key] = value }
            }
        }

        return parse(manifestJson, merged, ordered.firstOrNull())
    }

    /**
     * Flattens one `_locales/<lang>/messages.json` document into
     * `lowercased-key -> message`.
     *
     * `{"extName": {"message": "Sample"}}` becomes `{"extname": "Sample"}`.
     * `description` / `placeholders` entries are skipped.
     */
    fun parseMessages(messagesJson: String): Map<String, String> {
        val root = runCatching { json.parseToJsonElement(messagesJson) as? JsonObject }
            .getOrNull() ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        root.forEach { (key, value) ->
            val message = when (value) {
                is JsonObject -> value.text("message")
                is JsonPrimitive -> value.contentOrNullSafe()
                else -> null
            }
            if (message != null) result[key.lowercase()] = message
        }
        return result
    }

    /**
     * Resolves a `__MSG_key__` reference against [messages].
     *
     * Unknown keys keep the raw token so a missing locale never blanks out the
     * extension name. Keys are matched case-insensitively, like Chrome does.
     */
    fun resolveMessage(value: String, messages: Map<String, String>): String {
        val match = MESSAGE_REFERENCE.matchEntire(value.trim()) ?: return value
        val key = match.groupValues[1]
        if (key.startsWith("@@")) return value // @@extension_id__ / @@ui_locale__ need host context
        return messages[key.lowercase()] ?: value
    }

    // ------------------------------------------------------------ userscripts

    /** `true` when [content] carries a `// ==UserScript==` metadata block. */
    fun isUserScript(content: String): Boolean =
        content.lineSequence()
            .take(40)
            .any { it.trim().equals("// ==UserScript==", ignoreCase = true) }

    /**
     * Parses a `.user.js` file into [ParsedUserscript].
     *
     * Recognises `@name`, `@version`, `@description`, `@namespace`, `@match`,
     * `@include`, `@exclude`, `@run-at`, `@grant` and `@noframes`. Unknown keys
     * land in [ParsedUserscript.meta]; repeatable keys accumulate.
     */
    fun parseUserscript(scriptContent: String, fallbackName: String): ParsedUserscript {
        val lines = scriptContent.lines()
        val headerStart = lines.indexOfFirst { it.trim().equals("// ==UserScript==", ignoreCase = true) }

        if (headerStart < 0) {
            return ParsedUserscript(
                name = fallbackName,
                body = scriptContent,
                includes = listOf(MatchPatternMatcher.ALL_URLS),
            )
        }

        val headerEndOffset = (headerStart + 1 until lines.size).firstOrNull { index ->
            lines[index].trim().equals("// ==/UserScript==", ignoreCase = true)
        } ?: (headerStart + 1 until lines.size).firstOrNull { index ->
            !lines[index].trim().startsWith("//")
        } ?: lines.size

        val headerLines = lines.subList(headerStart, minOf(headerEndOffset, lines.size))
        val headerRaw = headerLines.joinToString("\n")

        var name: String? = null
        var version = "0.0.0"
        var description = ""
        var namespace = ""
        val matches = ArrayList<String>()
        val includes = ArrayList<String>()
        val excludes = ArrayList<String>()
        val grants = ArrayList<String>()
        val meta = LinkedHashMap<String, String>()
        var runAt = "document_end"
        var noFrames = false

        headerLines.forEach { line ->
            val trimmed = line.trim()
            if (!trimmed.startsWith("//")) return@forEach
            val payload = trimmed.removePrefix("//").trim()
            if (payload.isEmpty() || payload.startsWith("==") || !payload.startsWith("@")) return@forEach

            val spaceIndex = payload.indexOfFirst { it == ' ' || it == '\t' }
            // Flag-style keys (`@noframes`) carry no value at all, so they must
            // survive the split as a bare key rather than being dropped.
            if (spaceIndex < 0) {
                if (payload.trim().lowercase() == "@noframes") noFrames = true
                return@forEach
            }
            val key = payload.substring(0, spaceIndex).trim().lowercase()
            val value = payload.substring(spaceIndex + 1).trim()
            if (value.isEmpty()) return@forEach

            if (key == "@run-at") {
                runAt = normalizeRunAt(value)
            } else {
                meta[key] = value
            }

            when (key) {
                "@name" -> if (name == null) name = value
                "@version" -> version = value
                "@description" -> description = value
                "@namespace" -> namespace = value
                "@match" -> matches.add(value)
                "@include" -> includes.add(value)
                "@exclude" -> excludes.add(value)
                "@grant" -> grants.add(value)
                "@noframes" -> noFrames = true
            }
        }

        // A userscript without @match/@include applies everywhere.
        if (matches.isEmpty() && includes.isEmpty()) includes.add(MatchPatternMatcher.ALL_URLS)

        val body = lines.drop(minOf(headerEndOffset, lines.size)).joinToString("\n")

        return ParsedUserscript(
            name = name?.takeIf { it.isNotBlank() } ?: fallbackName,
            version = version,
            description = description,
            namespace = namespace,
            matches = matches,
            includes = includes,
            excludes = excludes,
            runAt = runAt,
            grants = grants,
            allFrames = !noFrames,
            meta = meta,
            headerRaw = headerRaw,
            body = body,
        )
    }

    /** Maps a userscript `@run-at` value onto a Chrome `run_at` value. */
    fun normalizeRunAt(value: String): String = when (value.trim().lowercase()) {
        "document-start", "document_start" -> "document_start"
        "document-end", "document_end" -> "document_end"
        "document-idle", "document_idle", "document-ready" -> "document_idle"
        "document-body" -> "document_start"
        else -> "document_end"
    }

    // ----------------------------------------------------------- DNR rulesets

    /**
     * Parses a static declarativeNetRequest ruleset (an array of rule objects)
     * into [DnrRuleSpec]s, keeping only rules that carry a usable filter.
     */
    fun parseDnrRules(rulesJson: String): List<DnrRuleSpec> {
        val root = runCatching { json.parseToJsonElement(rulesJson) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return parseDnrRulesFrom(root, emptyMap())
    }

    private fun parseDnrRulesFrom(element: JsonElement?, messages: Map<String, String>): List<DnrRuleSpec> {
        val array = element.asArray() ?: return emptyList()
        val rules = ArrayList<DnrRuleSpec>()
        array.forEach { entry ->
            val rule = entry as? JsonObject ?: return@forEach
            val id = rule.int("id") ?: return@forEach
            val condition = rule.obj("condition") ?: return@forEach
            val actionType = rule.obj("action")?.text("type") ?: "block"

            val filterField = condition.text("urlFilter") ?: condition.text("regexFilter")
            val urlFilter = filterField?.let { resolveMessage(it, messages) }?.takeIf { it.isNotBlank() }
                ?: return@forEach

            rules.add(
                DnrRuleSpec(
                    id = id,
                    urlFilter = urlFilter,
                    actionType = actionType,
                    isRegex = condition.text("urlFilter").isNullOrBlank(),
                ),
            )
        }
        return rules
    }

    // ---------------------------------------------------------------- helpers

    private fun parseContentScripts(
        element: JsonElement?,
        messages: Map<String, String>,
    ): List<ContentScriptSpec> {
        val array = element.asArray() ?: return emptyList()
        val specs = ArrayList<ContentScriptSpec>()
        array.forEach { entry ->
            val obj = entry as? JsonObject ?: return@forEach
            val rawMatches = obj.strList("matches")
                .map { resolveMessage(it, messages) }
                .filter { it.isNotBlank() }
            if (rawMatches.isEmpty()) return@forEach

            specs.add(
                ContentScriptSpec(
                    matches = rawMatches,
                    excludeMatches = obj.strList("exclude_matches").map { resolveMessage(it, messages) },
                    js = obj.strList("js"),
                    css = obj.strList("css"),
                    runAt = (obj.text("run_at") ?: "document_idle").lowercase(),
                    allFrames = obj.bool("all_frames") ?: false,
                ),
            )
        }
        return specs
    }

    private fun parseWebAccessibleResources(
        element: JsonElement?,
        messages: Map<String, String>,
    ): List<String> {
        val array = element.asArray() ?: return emptyList()
        val resources = ArrayList<String>()
        array.forEach { entry ->
            when (entry) {
                is JsonPrimitive -> entry.contentOrNullSafe()?.let(resources::add)
                is JsonObject -> entry.strList("resources").forEach { path ->
                    resources.add(resolveMessage(path, messages))
                }
                else -> Unit
            }
        }
        return resources.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /**
     * Picks the largest icon from an `icons` map (`{"16": "a.png", "128": "b.png"}`
     * → `b.png`) or a plain string `default_icon`.
     */
    private fun pickIcon(element: JsonElement?): String? = when (element) {
        is JsonPrimitive -> element.contentOrNullSafe()?.takeIf { it.isNotBlank() }
        is JsonObject -> element.entries
            .mapNotNull { (key, value) ->
                val size = key.trim().toIntOrNull() ?: return@mapNotNull null
                val path = (value as? JsonPrimitive)?.contentOrNullSafe() ?: return@mapNotNull null
                if (path.isBlank()) null else size to path
            }
            .maxByOrNull { it.first }
            ?.second
        else -> null
    }

    private fun resolve(root: JsonObject, key: String, messages: Map<String, String>): String? {
        val raw = root.text(key) ?: return null
        return resolveMessage(raw, messages)
    }

    // JSON helpers -------------------------------------------------------------

    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNullSafe()

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.strList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() }
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? =
        if (this is JsonNull) null else content
}
