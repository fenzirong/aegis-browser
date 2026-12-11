package com.aegis.browser.features

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.aegis.browser.data.db.DownloadDao
import com.aegis.browser.data.model.DownloadEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLConnection
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID

/**
 * Bridges the platform [DownloadManager] with the Room-backed download history.
 *
 * Responsibilities:
 *  - turn a WebView download gesture into a platform transfer plus a
 *    [DownloadEntity] row (`enqueueDownload`),
 *  - reconcile row state with the platform after the fact (`refreshStatuses`),
 *  - keep both sides in sync on delete (`deleteDownload`).
 *
 * Platform calls are defensive: a device with a broken or absent download
 * provider still ends up with a truthful row instead of an exception escaping
 * into the WebView callback.
 */
class DownloadManagerService(
    context: Context,
    private val downloadDao: DownloadDao,
) {

    private val appContext: Context = context.applicationContext

    private val system: DownloadManager? =
        appContext.getSystemService(DownloadManager::class.java)

    /** Live download list for the UI. */
    fun observeDownloads(): Flow<List<DownloadEntity>> = downloadDao.observeAll()

    // ---------------------------------------------------------------------
    // Enqueue
    // ---------------------------------------------------------------------

    /**
     * Hands [url] to the platform downloader and records the attempt.
     *
     * The returned entity always reflects reality: `RUNNING` with a positive
     * `systemDownloadId` when the platform accepted the transfer, `FAILED`
     * otherwise (unsupported scheme, missing service, rejected destination).
     */
    suspend fun enqueueDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long,
    ): DownloadEntity = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        val fileName = resolveFileName(cleanUrl, contentDisposition)
        val resolvedMime = resolveMimeType(mimeType, fileName)
        val total = if (contentLength > 0L) contentLength else -1L

        val manager = system
        if (manager == null || !isDownloadableUrl(cleanUrl)) {
            return@withContext persist(
                DownloadEntity(
                    id = UUID.randomUUID().toString(),
                    fileName = fileName,
                    url = cleanUrl,
                    mimeType = resolvedMime,
                    totalBytes = total,
                    status = STATUS_FAILED,
                ),
            )
        }

        val request = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
            setTitle(fileName)
            setDescription("Aegis Browser")
            setMimeType(resolvedMime)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
            if (userAgent.isNotBlank()) addRequestHeader("User-Agent", userAgent)
            applyDestination(fileName)
        }

        val systemId = runCatching { manager.enqueue(request) }.getOrDefault(-1L)
        persist(
            DownloadEntity(
                id = UUID.randomUUID().toString(),
                fileName = fileName,
                url = cleanUrl,
                mimeType = resolvedMime,
                totalBytes = total,
                downloadedBytes = 0L,
                status = if (systemId >= 0L) STATUS_RUNNING else STATUS_FAILED,
                systemDownloadId = systemId,
            ),
        )
    }

    /** Public Downloads dir first, then app-scoped storage, then platform default. */
    private fun DownloadManager.Request.applyDestination(fileName: String) {
        val public = runCatching {
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        if (public.isSuccess) return

        val appScoped = runCatching {
            setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        if (appScoped.isSuccess) return

        runCatching { allowScanningByMediaScanner() }
    }

    private suspend fun persist(entity: DownloadEntity): DownloadEntity {
        downloadDao.upsert(entity)
        return entity
    }

    // ---------------------------------------------------------------------
    // Status reconciliation
    // ---------------------------------------------------------------------

    /**
     * Pulls current progress/state for every tracked download.
     *
     * Rows whose platform ids no longer exist are marked `CANCELLED`: the
     * platform forgets a transfer once it is removed or the user clears it.
     *
     * @return the reconciled rows, in the DAO's ordering.
     */
    suspend fun refreshStatuses(): List<DownloadEntity> = withContext(Dispatchers.IO) {
        val tracked = downloadDao.observeAll().first()
        if (tracked.isEmpty()) return@withContext emptyList()

        val manager = system ?: return@withContext tracked
        val systemIds = tracked.map { it.systemDownloadId }.filter { it >= 0L }
        if (systemIds.isEmpty()) return@withContext tracked

        val snapshots = querySnapshots(manager, systemIds)
        val updated = ArrayList<DownloadEntity>(tracked.size)

        for (entity in tracked) {
            if (entity.systemDownloadId < 0L) {
                updated.add(entity)
                continue
            }
            val snapshot = snapshots[entity.systemDownloadId]
            if (snapshot == null) {
                val cancelled = entity.copy(status = STATUS_CANCELLED)
                downloadDao.upsert(cancelled)
                updated.add(cancelled)
                continue
            }
            val reconciled = entity.copy(
                status = snapshot.status,
                downloadedBytes = snapshot.downloadedBytes,
                totalBytes = if (snapshot.totalBytes > 0L) snapshot.totalBytes else entity.totalBytes,
                filePath = snapshot.localPath ?: entity.filePath,
            )
            if (reconciled != entity) downloadDao.upsert(reconciled)
            updated.add(reconciled)
        }
        updated
    }

    private fun querySnapshots(
        manager: DownloadManager,
        systemIds: List<Long>,
    ): Map<Long, Snapshot> {
        val ids = systemIds.distinct().toLongArray()
        val projection = arrayOf(
            DownloadManager.COLUMN_ID,
            DownloadManager.COLUMN_STATUS,
            DownloadManager.COLUMN_REASON,
            DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR,
            DownloadManager.COLUMN_TOTAL_SIZE_BYTES,
            DownloadManager.COLUMN_LOCAL_URI,
        )

        val out = HashMap<Long, Snapshot>(ids.size)
        val cursor = runCatching {
            manager.query(DownloadManager.Query().setFilterById(*ids))
        }.getOrNull() ?: return out

        cursor.use { c ->
            if (!c.moveToFirst()) return out
            val idIndex = c.getColumnIndex(DownloadManager.COLUMN_ID)
            val statusIndex = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val reasonIndex = c.getColumnIndex(DownloadManager.COLUMN_REASON)
            val downloadedIndex = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIndex = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val localIndex = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)

            do {
                if (idIndex >= 0) {
                    val id = c.getLong(idIndex)
                    val statusCode = if (statusIndex >= 0) {
                        c.getInt(statusIndex)
                    } else {
                        DownloadManager.STATUS_FAILED
                    }
                    val reason = if (reasonIndex >= 0) c.getInt(reasonIndex) else 0
                    out[id] = Snapshot(
                        status = mapStatus(statusCode, reason),
                        downloadedBytes = if (downloadedIndex >= 0) c.getLong(downloadedIndex) else 0L,
                        totalBytes = if (totalIndex >= 0) c.getLong(totalIndex) else -1L,
                        localPath = if (localIndex >= 0) c.getString(localIndex)?.toLocalPath() else null,
                    )
                }
            } while (c.moveToNext())
        }
        return out
    }

    /** Maps platform status constants onto the [DownloadEntity] vocabulary. */
    private fun mapStatus(systemStatus: Int, reason: Int): String = when (systemStatus) {
        DownloadManager.STATUS_PENDING -> STATUS_PENDING
        DownloadManager.STATUS_RUNNING -> STATUS_RUNNING
        DownloadManager.STATUS_PAUSED ->
            // For Wi-Fi, waiting for network and waiting to retry all read as "paused".
            when (reason) {
                DownloadManager.PAUSED_QUEUED_FOR_WIFI,
                DownloadManager.PAUSED_WAITING_FOR_NETWORK,
                DownloadManager.PAUSED_WAITING_TO_RETRY,
                -> STATUS_PAUSED
                else -> STATUS_PAUSED
            }
        DownloadManager.STATUS_SUCCESSFUL -> STATUS_COMPLETED
        else -> STATUS_FAILED
    }

    // ---------------------------------------------------------------------
    // Delete
    // ---------------------------------------------------------------------

    /**
     * Removes one download: the platform transfer, the local file and the row.
     *
     * @return true when a row existed and was deleted.
     */
    suspend fun deleteDownload(id: String): Boolean = withContext(Dispatchers.IO) {
        val entity = downloadDao.getById(id) ?: return@withContext false

        if (entity.systemDownloadId >= 0L) {
            runCatching { system?.remove(entity.systemDownloadId) }
        }
        entity.filePath.takeIf { it.isNotBlank() }?.let { path ->
            runCatching { File(path).delete() }
        }
        downloadDao.deleteById(id)
        true
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun isDownloadableUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("blob:") || lower.startsWith("data:")
    }

    /**
     * Picks the display file name: `Content-Disposition` first (including the
     * RFC 5987 `filename*=UTF-8''…` form), then the URL's last path segment.
     */
    internal fun resolveFileName(url: String, contentDisposition: String): String {
        dispositionFileName(contentDisposition)?.let { return sanitizeFileName(it) }

        val withoutFragment = url.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val lastSegment = withoutQuery.substringAfterLast('/')
        if (lastSegment.isNotBlank() && lastSegment != withoutQuery) {
            return sanitizeFileName(lastSegment)
        }
        return "download-${System.currentTimeMillis()}"
    }

    private fun dispositionFileName(header: String): String? {
        if (header.isBlank()) return null

        val extended = DISPOSITION_EXTENDED.find(header)?.groupValues?.getOrNull(1)
        if (!extended.isNullOrBlank()) {
            val decoded = runCatching {
                URLDecoder.decode(extended.trim(), Charsets.UTF_8.name())
            }.getOrDefault(extended)
            if (decoded.isNotBlank()) return decoded
        }

        return DISPOSITION_PLAIN.find(header)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(CONTROL_CHARS, "_")
            .trim()
            .trimStart('.', ' ')
        val safe = cleaned.ifEmpty { "download-${System.currentTimeMillis()}" }
        return if (safe.length <= MAX_FILE_NAME) safe else safe.take(MAX_FILE_NAME)
    }

    private fun resolveMimeType(mimeType: String, fileName: String): String {
        val declared = mimeType.trim()
        if (declared.isNotEmpty() && declared != "*/*") return declared
        val guessed = runCatching { URLConnection.guessContentTypeFromName(fileName) }.getOrNull()
        return if (guessed.isNullOrBlank()) "*/*" else guessed
    }

    private fun String.toLocalPath(): String? {
        val uri = runCatching { Uri.parse(this) }.getOrNull() ?: return null
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "file" -> uri.path
            null -> this
            else -> null
        }
    }

    private data class Snapshot(
        val status: String,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val localPath: String?,
    )

    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELLED = "CANCELLED"

        private const val MAX_FILE_NAME = 120

        private val CONTROL_CHARS = Regex("[\\u0000-\\u001f\\u007f\"<>|:*?]")

        private val DISPOSITION_EXTENDED =
            Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)?''([^;\\r\\n]+)", RegexOption.IGNORE_CASE)

        private val DISPOSITION_PLAIN =
            Regex("filename\\s*=\\s*\"?([^\";\\r\\n]*)\"?", RegexOption.IGNORE_CASE)
    }
}
