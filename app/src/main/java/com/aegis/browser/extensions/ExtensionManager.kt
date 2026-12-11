package com.aegis.browser.extensions

import android.content.Context
import android.webkit.WebResourceResponse
import com.aegis.browser.data.db.ExtensionDao
import com.aegis.browser.data.model.InstalledExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * One extension's contribution to a single page load.
 *
 * [js] already carries the `chrome.*` / `GM_*` polyfill in front of the
 * extension's own scripts, so the caller can hand it straight to
 * `WebView.evaluateJavascript`.
 */
data class ExtensionInjection(
    val extensionId: String,
    val js: String,
    val css: String = "",
)

/**
 * The extension runtime: install, enable/disable, content-script selection,
 * `chrome-extension://` resource serving and declarativeNetRequest blocking.
 *
 * ### Threading
 *
 * Installing and mutating are `suspend` and hop to [Dispatchers.IO].
 * [getMatchingInjections], [resolveExtensionResource] and [shouldBlockByDnr] are
 * synchronous on purpose — WebView calls them from its request-interception and
 * script-evaluation threads — and read from an immutable in-memory snapshot that
 * a background collector keeps in sync with [ExtensionDao]. No database I/O
 * happens on those paths beyond reading the script bodies themselves.
 *
 * Call [close] when the owning component goes away to stop the collector.
 */
class ExtensionManager(
    private val context: Context,
    private val dao: ExtensionDao,
    private val okHttpClient: OkHttpClient = OkHttpClient(),
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var snapshot: List<InstalledExtension> = emptyList()

    @Volatile
    private var index: Map<String, InstalledExtension> = emptyMap()

    /** Polyfill text keyed by `"<id>@<version>"`; cleared whenever the set changes. */
    private val polyfillCache = ConcurrentHashMap<String, String>()

    init {
        scope.launch {
            dao.observeAll().collect { extensions ->
                snapshot = extensions
                index = extensions.associateBy { it.id }
                polyfillCache.clear()
            }
        }
    }

    // -------------------------------------------------------------- lifecycle

    /** Stops the background collector. The manager is unusable afterwards. */
    fun close() {
        scope.cancel()
    }

    /** Live view of every installed extension, newest first. */
    fun observeExtensions(): Flow<List<InstalledExtension>> = dao.observeAll()

    /**
     * Populates the injection snapshot from the database.
     *
     * Optional — the collector started in `init` does this automatically.
     * Exposed for callers that install and immediately inject, before the first
     * Flow emission has landed.
     */
    suspend fun refreshSnapshot() {
        val extensions = runCatching { dao.observeAll().first() }.getOrDefault(snapshot)
        snapshot = extensions
        index = extensions.associateBy { it.id }
        polyfillCache.clear()
    }

    /** Currently enabled extensions, from the in-memory snapshot. */
    fun enabledExtensions(): List<InstalledExtension> = snapshot.filter { it.enabled }

    /** Looks one extension up by id from the in-memory snapshot. */
    fun findExtension(id: String): InstalledExtension? = index[id]

    // ---------------------------------------------------------------- install

    /**
     * Installs from a Chrome Web Store URL, an Edge Add-ons URL, a
     * `chrome-extension://<id>/…` URL, or a bare 32-character extension id.
     *
     * @param sourceHint `"EDGE_ADDONS"` (or `"CHROME_WEB_STORE"`) decides which
     *   update endpoint a bare id resolves against.
     */
    suspend fun installFromStoreUrlOrId(
        input: String,
        sourceHint: String? = null,
    ): Result<InstalledExtension> = runCatching {
        val ref = ExtensionStoreClient.resolveInput(input, sourceHint)
            ?: throw IllegalArgumentException("Unrecognised extension reference: $input")

        val bytes = ExtensionStoreClient.downloadCrx(ref.crxUrl(), okHttpClient)
        installPackage(
            bytes = bytes,
            fileName = "${ref.extensionId}.crx",
            store = ref.store,
            storeUrl = ref.canonicalUrl,
            preferredId = ref.extensionId,
            fallbackName = ref.name ?: ref.extensionId,
        )
    }

    /**
     * Installs from raw bytes.
     *
     * [fileName] drives format detection — `.crx`, `.zip`, `.user.js` — with a
     * content sniff as fallback so a mislabelled download still installs.
     */
    suspend fun installFromLocalBytes(
        bytes: ByteArray,
        fileName: String,
    ): Result<InstalledExtension> = runCatching {
        installPackage(
            bytes = bytes,
            fileName = fileName,
            store = ExtensionStore.LOCAL,
            storeUrl = "",
            preferredId = null,
            fallbackName = fileName.substringBeforeLast('.').ifBlank { "Extension" },
        )
    }

    /**
     * Core installer shared by both entry points.
     *
     * @param preferredId the store id when known; otherwise derived from the
     *   manifest (or the userscript name) so reinstalling the same package
     *   replaces the previous row instead of duplicating it.
     */
    private suspend fun installPackage(
        bytes: ByteArray,
        fileName: String,
        store: ExtensionStore,
        storeUrl: String,
        preferredId: String?,
        fallbackName: String,
    ): InstalledExtension = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) throw IllegalArgumentException("Empty extension payload")

        val root = extensionsRoot()
        val lowerName = fileName.lowercase(Locale.US)
        val looksLikeText = !CrxParser.isCrx(bytes) && !CrxParser.isZip(bytes)
        val userscriptText = when {
            lowerName.endsWith(".user.js") -> decodeText(bytes)
            looksLikeText -> decodeText(bytes)
            else -> null
        }?.takeIf { ManifestParser.isUserScript(it) }

        if (userscriptText != null) {
            return@withContext installUserScript(
                text = userscriptText,
                fallbackName = fallbackName,
                store = store,
                storeUrl = storeUrl,
                preferredId = preferredId,
                root = root,
            )
        }

        if (!CrxParser.isCrx(bytes) && !CrxParser.isZip(bytes)) {
            throw IllegalArgumentException("Unsupported extension payload: $fileName")
        }

        val staging = File(root, ".staging-${System.nanoTime()}")
        try {
            CrxParser.extractZipSafely(bytes, staging)

            val packageRoot = locatePackageRoot(staging)
                ?: throw IllegalArgumentException("Package has no manifest.json")

            val manifestText = File(packageRoot, "manifest.json").readText(Charsets.UTF_8)
            val locales = readLocales(packageRoot)
            val manifest = ManifestParser.parseWithLocales(manifestText, locales)

            val extensionId = preferredId?.takeIf { ExtensionStoreClient.isValidExtensionId(it) }
                ?: deriveExtensionId(
                    "${manifest.name}|${manifest.version}|$storeUrl|${manifest.rawJson.hashCode()}",
                )

            val finalDir = File(root, extensionId)
            if (finalDir.exists()) finalDir.deleteRecursively()
            stageMove(packageRoot, finalDir)

            // Flatten the locale bundle once so injection never re-reads _locales.
            writeAegisMessages(finalDir, locales, manifest.defaultLocale)

            // Merge every enabled static DNR ruleset into one evaluable list.
            val dnrRules = ArrayList(manifest.dnrRules)
            manifest.dnrRuleFiles.forEach { path ->
                readRelative(finalDir, path)?.let { dnrRules.addAll(ManifestParser.parseDnrRules(it)) }
            }

            val record = InstalledExtension(
                id = extensionId,
                name = manifest.name.ifBlank { fallbackName },
                version = manifest.version,
                description = manifest.description,
                source = store.name,
                storeUrl = storeUrl,
                installPath = finalDir.absolutePath,
                manifestVersion = manifest.manifestVersion,
                enabled = true,
                defaultPopup = manifest.defaultPopup,
                optionsPage = manifest.optionsPage,
                iconPath = manifest.iconPath,
                permissionsJson = encodeStringList(manifest.permissions),
                hostPermissionsJson = encodeStringList(manifest.allHostPatterns),
                contentScriptsJson = encodeContentScripts(manifest.contentScripts),
                dnrRulesJson = encodeDnrRules(dnrRules),
            )

            dao.upsert(record)
            polyfillCache.clear()
            record
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    /** Installs a `.user.js` file as a single-file "extension". */
    private suspend fun installUserScript(
        text: String,
        fallbackName: String,
        store: ExtensionStore,
        storeUrl: String,
        preferredId: String?,
        root: File,
    ): InstalledExtension {
        val script = ManifestParser.parseUserscript(text, fallbackName)
        val extensionId = preferredId?.takeIf { ExtensionStoreClient.isValidExtensionId(it) }
            ?: deriveExtensionId("userscript|${script.namespace}|${script.name}|${script.version}")

        val finalDir = File(root, extensionId)
        if (finalDir.exists()) finalDir.deleteRecursively()
        if (!finalDir.mkdirs()) throw IllegalStateException("Cannot create ${finalDir.path}")

        File(finalDir, USERSCRIPT_FILE).writeText(text, Charsets.UTF_8)

        val manifest = ParsedManifest.fromUserScript(script)
        File(finalDir, "manifest.json").writeText(syntheticManifestJson(manifest), Charsets.UTF_8)

        val contentScripts = listOf(
            ContentScriptSpec(
                matches = script.allPatterns.ifEmpty { listOf(MatchPatternMatcher.ALL_URLS) },
                excludeMatches = script.excludes,
                js = listOf(USERSCRIPT_FILE),
                runAt = script.runAt,
                allFrames = script.allFrames,
            ),
        )

        val record = InstalledExtension(
            id = extensionId,
            name = script.name.ifBlank { fallbackName },
            version = script.version,
            description = script.description,
            source = store.name,
            storeUrl = storeUrl,
            installPath = finalDir.absolutePath,
            manifestVersion = 3,
            enabled = true,
            permissionsJson = encodeStringList(script.grants),
            hostPermissionsJson = encodeStringList(script.allPatterns),
            contentScriptsJson = encodeContentScripts(contentScripts),
            dnrRulesJson = "[]",
        )

        dao.upsert(record)
        polyfillCache.clear()
        return record
    }

    // --------------------------------------------------------------- mutation

    /** Enables or disables an extension. Disabled extensions inject nothing. */
    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled)
        val current = index[id]
        if (current != null) {
            val updated = current.copy(enabled = enabled)
            snapshot = snapshot.map { if (it.id == id) updated else it }
            index = index + (id to updated)
        }
        polyfillCache.clear()
    }

    /** Removes an extension and its extracted files. */
    suspend fun uninstall(id: String) {
        val target = index[id]
        dao.deleteById(id)
        val dir = target?.installPath?.let(::File) ?: File(extensionsRoot(), id)
        runCatching { if (dir.exists()) dir.deleteRecursively() }

        snapshot = snapshot.filterNot { it.id == id }
        index = index - id
        polyfillCache.clear()
    }

    // -------------------------------------------------------------- injection

    /**
     * Content scripts and stylesheets to inject into [url] for phase [runAt]
     * (`document_start` / `document_end` / `document_idle`, or `any`/`*` for
     * every phase).
     *
     * Every returned [ExtensionInjection.js] starts with the extension's
     * `chrome.*` polyfill, followed by each matching file in its own IIFE so two
     * extensions — or two files of one extension — cannot collide on `var`.
     */
    fun getMatchingInjections(url: String, runAt: String): List<ExtensionInjection> {
        if (url.isBlank()) return emptyList()
        val extensions = enabledExtensions()
        if (extensions.isEmpty()) return emptyList()

        val requested = runAt.ifBlank { ANY_PHASE }.lowercase(Locale.US)
        val result = ArrayList<ExtensionInjection>()

        extensions.forEach { extension ->
            val specs = decodeContentScripts(extension.contentScriptsJson)
            if (specs.isEmpty()) return@forEach

            val installRoot = File(extension.installPath)
            val jsBuilder = StringBuilder()
            val cssBuilder = StringBuilder()

            specs.forEach { spec ->
                if (!runAtMatches(spec.runAt, requested)) return@forEach
                if (!MatchPatternMatcher.matchesAny(spec.matches, url, spec.excludeMatches)) return@forEach

                spec.js.forEach { relative ->
                    readRelative(installRoot, relative)?.takeIf { it.isNotBlank() }?.let { source ->
                        jsBuilder.append("\n;(function(){\n").append(source).append("\n})();\n")
                    }
                }
                spec.css.forEach { relative ->
                    readRelative(installRoot, relative)?.takeIf { it.isNotBlank() }?.let { css ->
                        cssBuilder.append("\n").append(css).append("\n")
                    }
                }
            }

            if (jsBuilder.isEmpty() && cssBuilder.isEmpty()) return@forEach

            val js = if (jsBuilder.isEmpty()) {
                ""
            } else {
                buildString {
                    append(polyfillFor(extension))
                    append(jsBuilder)
                }
            }

            result.add(
                ExtensionInjection(
                    extensionId = extension.id,
                    js = js,
                    css = cssBuilder.toString(),
                ),
            )
        }

        return result
    }

    // -------------------------------------------------------------- resources

    /**
     * Serves `chrome-extension://<id>/<relativePath>` from an extension's
     * install directory.
     *
     * Paths are canonicalised and confined to the install root, so a crafted
     * `../..` segment cannot read outside it.
     *
     * @return the response, or `null` to let WebView handle the URL normally.
     */
    fun resolveExtensionResource(url: String): WebResourceResponse? {
        val trimmed = url.trim()
        if (!trimmed.startsWith(EXTENSION_SCHEME, ignoreCase = true)) return null

        val rest = trimmed.substring(EXTENSION_SCHEME.length)
        val id = rest.substringBefore('/').trim()
        if (id.isEmpty()) return null

        val rawPath = rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
        val relative = rawPath.replace('\\', '/').trimStart('/')
        if (relative.isEmpty() || relative.contains("..")) return null

        val extension = index[id] ?: return null
        if (!extension.enabled) return null

        return runCatching {
            val root = File(extension.installPath).canonicalFile
            val candidate = File(root, relative).canonicalFile
            if (!candidate.path.startsWith(root.path + File.separator)) return@runCatching null
            if (!candidate.isFile) return@runCatching null

            val mime = mimeTypeFor(candidate.name)
            val encoding = if (isTextMime(mime)) "utf-8" else null
            WebResourceResponse(mime, encoding, FileInputStream(candidate)).apply {
                setResponseHeaders(
                    mapOf(
                        "Access-Control-Allow-Origin" to "*",
                        "Cache-Control" to "no-cache",
                    ),
                )
            }
        }.getOrNull()
    }

    // -------------------------------------------------------------------- DNR

    /**
     * `true` when an enabled extension's declarativeNetRequest rules want [url]
     * blocked.
     *
     * Only `block` actions are honoured; `allow` and `redirect` rules are stored
     * but not applied, so a defective allowlist can never silently disarm the
     * blocker.
     */
    fun shouldBlockByDnr(url: String): Boolean {
        if (url.isBlank()) return false

        return enabledExtensions().any { extension ->
            decodeDnrRules(extension.dnrRulesJson).any { rule ->
                if (!rule.isBlock) return@any false
                if (rule.isRegex) {
                    runCatching { Regex(rule.urlFilter).containsMatchIn(url) }.getOrDefault(false)
                } else {
                    MatchPatternMatcher.matchesDnrUrlFilter(rule.urlFilter, url)
                }
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    /** `filesDir/extensions` — one directory per installed extension. */
    fun extensionsRoot(): File = File(context.filesDir, EXTENSIONS_DIR).apply { mkdirs() }

    private fun polyfillFor(extension: InstalledExtension): String {
        val key = "${extension.id}@${extension.version}"
        polyfillCache[key]?.let { return it }

        val installRoot = File(extension.installPath)
        val manifestJson = readRelative(installRoot, "manifest.json") ?: syntheticManifestJson(
            ManifestParser.parse(
                "{\"manifest_version\":${extension.manifestVersion}," +
                    "\"name\":${quote(extension.name)}," +
                    "\"version\":${quote(extension.version)}," +
                    "\"description\":${quote(extension.description)}}",
            ),
        )
        val messagesJson = readRelative(installRoot, AEGIS_MESSAGES_FILE) ?: "{}"

        val script = ExtensionApiBridge.generateChromePolyfillScript(
            extensionId = extension.id,
            manifestJson = manifestJson,
            i18nMessagesJson = messagesJson,
        )
        polyfillCache[key] = script
        return script
    }

    private fun readRelative(root: File, relativePath: String): String? {
        val clean = relativePath.replace('\\', '/').trimStart('/')
        if (clean.isEmpty() || clean.contains("..")) return null

        return runCatching {
            val canonicalRoot = root.canonicalFile
            val candidate = File(canonicalRoot, clean).canonicalFile
            if (!candidate.path.startsWith(canonicalRoot.path + File.separator)) return@runCatching null
            if (!candidate.isFile) return@runCatching null
            candidate.readText(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun runAtMatches(specRunAt: String, requested: String): Boolean {
        if (requested == ANY_PHASE || requested == "*") return true
        return specRunAt.lowercase(Locale.US) == requested
    }

    /** Finds the directory that actually holds `manifest.json` (zips may nest one level). */
    private fun locatePackageRoot(staging: File): File? {
        if (File(staging, "manifest.json").isFile) return staging
        val children = staging.listFiles()?.filter { it.isDirectory }.orEmpty()
        return children.firstOrNull { File(it, "manifest.json").isFile }
    }

    /** Reads every `_locales/<lang>/messages.json` in the package. */
    private fun readLocales(packageRoot: File): Map<String, String> {
        val localesDir = File(packageRoot, "_locales")
        if (!localesDir.isDirectory) return emptyMap()

        val locales = LinkedHashMap<String, String>()
        localesDir.listFiles()?.forEach { localeDir ->
            if (!localeDir.isDirectory) return@forEach
            val messages = File(localeDir, "messages.json")
            if (!messages.isFile) return@forEach
            runCatching { messages.readText(Charsets.UTF_8) }
                .getOrNull()
                ?.let { locales[localeDir.name] = it }
        }
        return locales
    }

    private fun writeAegisMessages(
        finalDir: File,
        locales: Map<String, String>,
        defaultLocale: String?,
    ) {
        if (locales.isEmpty()) return

        val ordered = ArrayList<String>()
        defaultLocale?.let { wanted ->
            locales.keys.firstOrNull { it.equals(wanted, ignoreCase = true) }?.let(ordered::add)
        }
        locales.keys.forEach { if (it !in ordered) ordered.add(it) }

        val merged = LinkedHashMap<String, String>()
        ordered.asReversed().forEach { locale ->
            locales[locale]?.let { raw ->
                ManifestParser.parseMessages(raw).forEach { (key, value) -> merged[key] = value }
            }
        }
        if (merged.isEmpty()) return

        val payload = merged.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
            "${quote(key)}:${quote(value)}"
        }
        runCatching { File(finalDir, AEGIS_MESSAGES_FILE).writeText(payload, Charsets.UTF_8) }
    }

    /** Moves [source] to [destination], falling back to copy-and-delete. */
    private fun stageMove(source: File, destination: File) {
        if (source.renameTo(destination)) return
        if (!source.copyRecursively(destination, overwrite = true)) {
            throw IllegalStateException("Cannot move package into ${destination.path}")
        }
        runCatching { source.deleteRecursively() }
    }

    /** Deterministic 32-char `a`-`p` id derived from [seed]. */
    internal fun deriveExtensionId(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(32)
        for (index in 0 until 32) {
            val nibble = (digest[index % digest.size].toInt() ushr 4) and 0x0F
            out.append(('a'.code + nibble).toChar())
        }
        return out.toString()
    }

    private fun decodeText(bytes: ByteArray): String? =
        runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()

    private fun syntheticManifestJson(manifest: ParsedManifest): String = buildString {
        append('{')
        append("\"manifest_version\":").append(manifest.manifestVersion).append(',')
        append("\"name\":").append(quote(manifest.name)).append(',')
        append("\"version\":").append(quote(manifest.version)).append(',')
        append("\"description\":").append(quote(manifest.description))
        append('}')
    }

    private fun encodeStringList(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { quote(it) }

    private fun encodeContentScripts(specs: List<ContentScriptSpec>): String =
        runCatching { ManifestParser.codec.encodeToString(CONTENT_SCRIPT_LIST, specs) }
            .getOrDefault("[]")

    private fun encodeDnrRules(rules: List<DnrRuleSpec>): String =
        runCatching { ManifestParser.codec.encodeToString(DNR_RULE_LIST, rules) }
            .getOrDefault("[]")

    private fun decodeContentScripts(json: String): List<ContentScriptSpec> =
        runCatching { ManifestParser.codec.decodeFromString(CONTENT_SCRIPT_LIST, json) }
            .getOrDefault(emptyList())

    private fun decodeDnrRules(json: String): List<DnrRuleSpec> =
        runCatching { ManifestParser.codec.decodeFromString(DNR_RULE_LIST, json) }
            .getOrDefault(emptyList())

    private fun mimeTypeFor(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "txt" -> "text/plain"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "bmp" -> "image/bmp"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }

    private fun isTextMime(mime: String): Boolean =
        mime.startsWith("text/") ||
            mime == "application/json" ||
            mime == "application/javascript" ||
            mime == "image/svg+xml"

    /** Minimal JSON string escaping for synthesised manifests and message maps. */
    private fun quote(value: String): String {
        val builder = StringBuilder(value.length + 2)
        builder.append('"')
        value.forEach { ch ->
            when (ch) {
                '"' -> builder.append("\\\"")
                '\\' -> builder.append("\\\\")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                else -> if (ch < ' ') {
                    builder.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    builder.append(ch)
                }
            }
        }
        builder.append('"')
        return builder.toString()
    }

    companion object {
        /** `filesDir` sub-directory holding extracted extensions. */
        const val EXTENSIONS_DIR: String = "extensions"

        /** The scheme served by [resolveExtensionResource]. */
        const val EXTENSION_SCHEME: String = "chrome-extension://"

        /** Flattened locale bundle written at install time. */
        const val AEGIS_MESSAGES_FILE: String = "_aegis_messages.json"

        /** File name a `.user.js` install is stored under. */
        const val USERSCRIPT_FILE: String = "main.user.js"

        private const val ANY_PHASE = "any"

        private val CONTENT_SCRIPT_LIST = ListSerializer(ContentScriptSpec.serializer())
        private val DNR_RULE_LIST = ListSerializer(DnrRuleSpec.serializer())
    }
}
