package com.aegis.browser.features

import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.FingerprintProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Locale

/**
 * The portable shape of a full Aegis backup file.
 *
 * [schemaVersion] gates future migrations; [exportedAt] is epoch milliseconds.
 * Decoding is forward compatible (`ignoreUnknownKeys`), so a backup written by a
 * newer build still imports into an older one as long as the core fields match.
 */
@Serializable
data class BrowserBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val appVersion: String = "aegis-browser/0.1.0",
    val exportedAt: Long = 0L,
    val profiles: List<FingerprintProfile> = emptyList(),
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val settings: BrowserSettings = BrowserSettings(),
) {
    companion object {
        /** Bump only when the bundle shape changes incompatibly. */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/**
 * Serialisation for full backups and Netscape bookmarks.
 *
 * Pure JVM (no Android, no I/O): callers own the file picker and the DAO writes,
 * which keeps every format conversion testable and reusable from a share sheet
 * or a SAF document.
 */
class BackupManager {

    // ---------------------------------------------------------------------
    // Full JSON backup
    // ---------------------------------------------------------------------

    /** Serialises the whole app state into a pretty-printed JSON document. */
    fun exportFullBackupJson(
        profiles: List<FingerprintProfile>,
        bookmarks: List<BookmarkEntity>,
        settings: BrowserSettings,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val bundle = BrowserBackupBundle(
            schemaVersion = BrowserBackupBundle.CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAt,
            profiles = profiles,
            bookmarks = bookmarks,
            settings = settings,
        )
        return EXPORT_JSON.encodeToString(BrowserBackupBundle.serializer(), bundle)
    }

    /**
     * Parses a backup document.
     *
     * @throws IllegalArgumentException when the payload is not a valid Aegis
     *   backup, so the UI can show a precise "this file is not a backup" error.
     */
    fun importFullBackupJson(json: String): BrowserBackupBundle {
        val text = json.trim()
        require(text.isNotEmpty()) { "Backup file is empty" }

        val bundle = try {
            IMPORT_JSON.decodeFromString(BrowserBackupBundle.serializer(), text)
        } catch (error: Exception) {
            throw IllegalArgumentException("Malformed Aegis backup: ${error.message}", error)
        }

        require(bundle.schemaVersion in 1..MAX_SUPPORTED_SCHEMA) {
            "Unsupported backup schema version ${bundle.schemaVersion}"
        }
        return bundle.normalized()
    }

    /** Null-returning variant for "is this file an Aegis backup?" checks. */
    fun tryImportFullBackupJson(json: String): BrowserBackupBundle? =
        runCatching { importFullBackupJson(json) }.getOrNull()

    // ---------------------------------------------------------------------
    // Netscape bookmark HTML
    // ---------------------------------------------------------------------

    /**
     * Emits the standard `NETSCAPE-Bookmark-file-1` document.
     *
     * Bookmarks in the [DEFAULT_FOLDER] sit at the root level; every other
     * folder becomes a nested `<H3>` + `<DL>` section. `ADD_DATE` is written in
     * epoch seconds, as Chrome, Edge and Firefox expect.
     */
    fun exportBookmarksHtml(bookmarks: List<BookmarkEntity>): String {
        val rootLevel = bookmarks
            .filter { it.folder.isBlank() || it.folder == DEFAULT_FOLDER }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
        val folders = bookmarks
            .filterNot { it.folder.isBlank() || it.folder == DEFAULT_FOLDER }
            .groupBy { it.folder }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)

        val out = StringBuilder(256 + bookmarks.size * 96)
        out.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        out.append("<!-- This is an automatically generated file.\n")
        out.append("     It will be read and overwritten.\n")
        out.append("     DO NOT EDIT! -->\n")
        out.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        out.append("<TITLE>Bookmarks</TITLE>\n")
        out.append("<H1>Bookmarks</H1>\n")
        out.append("<DL><p>\n")

        for (bookmark in rootLevel) out.append(anchorLine(bookmark, indent = "    "))

        for ((folder, entries) in folders) {
            val modifiedSeconds = entries.maxOfOrNull { it.createdAt }?.div(1000L) ?: 0L
            out.append("    <DT><H3 ADD_DATE=\"").append(modifiedSeconds)
                .append("\" LAST_MODIFIED=\"").append(modifiedSeconds).append("\">")
                .append(escapeHtml(folder)).append("</H3>\n")
            out.append("    <DL><p>\n")
            for (bookmark in entries.sortedBy { it.title.lowercase(Locale.ROOT) }) {
                out.append(anchorLine(bookmark, indent = "        "))
            }
            out.append("    </DL><p>\n")
        }

        out.append("</DL><p>\n")
        return out.toString()
    }

    private fun anchorLine(bookmark: BookmarkEntity, indent: String): String {
        val seconds = bookmark.createdAt / 1000L
        return buildString(128) {
            append(indent)
            append("<DT><A HREF=\"").append(escapeHtml(bookmark.url))
            append("\" ADD_DATE=\"").append(seconds).append("\">")
            append(escapeHtml(bookmark.title.ifBlank { bookmark.url }))
            append("</A>\n")
        }
    }

    /**
     * Parses a Netscape bookmark file into bookmark entities.
     *
     * Tolerant by design: attribute order is irrelevant, `<DT>` may be missing,
     * nested folders are flattened to a `Parent/Child` path, unknown tags are
     * ignored and a malformed entry is skipped rather than aborting the import.
     *
     * Ids are derived from folder + url + title, so importing the same file
     * twice yields the same ids (idempotent, Room `@Upsert` friendly).
     */
    fun importBookmarksHtml(html: String): List<BookmarkEntity> {
        if (html.isBlank()) return emptyList()

        val folderStack = ArrayDeque<String>()
        val out = ArrayList<BookmarkEntity>()
        val usedIds = HashSet<String>()

        for (match in NETSCAPE_TOKEN.findAll(html)) {
            val groups = match.groups
            val folderName = groups["folder"]?.value
            val anchorAttributes = groups["attrs"]?.value

            if (folderName != null) {
                val name = decodeEntities(stripTags(folderName)).trim()
                if (name.isNotEmpty()) folderStack.addLast(name)
                continue
            }

            if (anchorAttributes != null) {
                val href = HREF_ATTRIBUTE.find(anchorAttributes)
                    ?.let { match -> match.groupValues[1].ifBlank { match.groupValues[2] } }
                    ?.let(::decodeEntities)
                    ?.trim()
                if (href.isNullOrEmpty()) continue

                val title = decodeEntities(stripTags(groups["title"]?.value.orEmpty())).trim()
                val addedSeconds = ADD_DATE_ATTRIBUTE.find(anchorAttributes)
                    ?.groupValues?.getOrNull(1)?.toLongOrNull()
                val createdAt = addedSeconds?.takeIf { it > 0L }?.times(1000L)
                    ?: System.currentTimeMillis()

                val folder = if (folderStack.isEmpty()) {
                    DEFAULT_FOLDER
                } else {
                    folderStack.joinToString("/")
                }

                val id = stableId(folder, href, title, usedIds)
                usedIds.add(id)
                out.add(
                    BookmarkEntity(
                        id = id,
                        title = title.ifEmpty { href },
                        url = href,
                        folder = folder,
                        createdAt = createdAt,
                    ),
                )
                continue
            }

            if (groups["close"] != null && folderStack.isNotEmpty()) {
                folderStack.removeLast()
            }
        }
        return out
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun stableId(folder: String, url: String, title: String, used: Set<String>): String {
        val seed = "$folder\u0000$url\u0000$title"
        val digest = MessageDigest.getInstance("SHA-1").digest(seed.toByteArray(Charsets.UTF_8))
        val base = "bm-" + digest.take(8).joinToString("") { "%02x".format(it) }
        if (base !in used) return base
        var counter = 2
        while ("$base-$counter" in used) counter++
        return "$base-$counter"
    }

    private fun BrowserBackupBundle.normalized(): BrowserBackupBundle {
        val defaults = BrowserSettings()
        return copy(
            profiles = profiles.filter { it.id.isNotBlank() && it.userAgent.isNotBlank() },
            bookmarks = bookmarks
                .filter { it.url.isNotBlank() }
                .map { if (it.folder.isBlank()) it.copy(folder = DEFAULT_FOLDER) else it },
            settings = settings.copy(
                toolbarPosition = settings.toolbarPosition.ifBlank { defaults.toolbarPosition },
                activeProfileId = settings.activeProfileId.ifBlank { defaults.activeProfileId },
                searchEngineId = settings.searchEngineId.ifBlank { defaults.searchEngineId },
            ),
        )
    }

    companion object {

        /** Folder name used for bookmarks that live at the bookmark-bar root. */
        const val DEFAULT_FOLDER: String = "Default"

        private const val MAX_SUPPORTED_SCHEMA = 1

        private val EXPORT_JSON = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
            encodeDefaults = true
            explicitNulls = false
        }

        private val IMPORT_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            explicitNulls = false
        }

        /**
         * One pass over the document. Group `folder` matches a folder header,
         * `attrs` + `title` match a bookmark anchor, `close` matches a `</DL>`.
         */
        private val NETSCAPE_TOKEN = Regex(
            "<DT>\\s*<H3[^>]*>(?<folder>.*?)</H3>" +
                "|<DT>\\s*<A\\s+(?<attrs>[^>]*)>(?<title>.*?)</A>" +
                "|(?<close></DL\\s*>)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        private val HREF_ATTRIBUTE = Regex(
            "HREF\\s*=\\s*\"([^\"]*)\"|HREF\\s*=\\s*([^\\s>]+)",
            RegexOption.IGNORE_CASE,
        )

        private val ADD_DATE_ATTRIBUTE = Regex("ADD_DATE\\s*=\\s*\"?(\\d+)", RegexOption.IGNORE_CASE)

        private val TAG = Regex("<[^>]*>")

        private fun stripTags(value: String): String = TAG.replace(value, "")

        private fun escapeHtml(value: String): String {
            val out = StringBuilder(value.length + 16)
            for (ch in value) {
                when (ch) {
                    '&' -> out.append("&amp;")
                    '<' -> out.append("&lt;")
                    '>' -> out.append("&gt;")
                    '"' -> out.append("&quot;")
                    '\'' -> out.append("&#39;")
                    else -> out.append(ch)
                }
            }
            return out.toString()
        }

        private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")

        private fun decodeEntities(value: String): String {
            if (!value.contains('&')) return value
            return ENTITY.replace(value) { match ->
                val body = match.groupValues[1]
                when {
                    body.startsWith("#x", ignoreCase = true) ->
                        body.substring(2).toIntOrNull(16)?.let(::codePointToString) ?: match.value
                    body.startsWith("#") ->
                        body.substring(1).toIntOrNull()?.let(::codePointToString) ?: match.value
                    else -> NAMED_ENTITIES[body.lowercase(Locale.ROOT)] ?: match.value
                }
            }
        }

        private fun codePointToString(codePoint: Int): String? =
            if (codePoint in 1..0x10FFFF) String(Character.toChars(codePoint)) else null

        private val NAMED_ENTITIES = mapOf(
            "amp" to "&",
            "lt" to "<",
            "gt" to ">",
            "quot" to "\"",
            "apos" to "'",
            "nbsp" to "\u00a0",
            "copy" to "©",
            "reg" to "®",
            "hellip" to "…",
            "mdash" to "—",
            "ndash" to "–",
            "ldquo" to "“",
            "rdquo" to "”",
            "lsquo" to "‘",
            "rsquo" to "’",
        )
    }
}
