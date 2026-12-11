package com.aegis.browser.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A full anti-detect fingerprint profile.
 *
 * Every row is a self-contained "virtual device": identity (UA / platform /
 * language / timezone), surface (screen / hardware), spoof layers (canvas /
 * webgl / audio / webrtc / fonts / battery / media devices), and network
 * (proxy) settings. [seed] makes all generated noise deterministic, so a
 * profile looks identical across sessions.
 */
@Entity(tableName = "fingerprint_profiles")
@Serializable
data class FingerprintProfile(
    @PrimaryKey val id: String,
    val name: String,
    val groupName: String = "Default",
    val notes: String = "",
    val seed: Long,
    val isDefault: Boolean = false,
    val osPreset: String = "ANDROID_CHROME",
    val userAgent: String,
    val platform: String = "Linux armv8l",
    val acceptLanguage: String = "zh-CN,zh;q=0.9,en;q=0.8",
    val timezone: String = "Asia/Shanghai",
    val screenWidth: Int = 412,
    val screenHeight: Int = 915,
    val devicePixelRatio: Float = 2.625f,
    val hardwareConcurrency: Int = 8,
    val deviceMemory: Int = 8,
    val canvasMode: String = "NOISE",
    val webglMode: String = "NOISE",
    val webglVendor: String = "Qualcomm",
    val webglRenderer: String = "Adreno (TM) 740",
    val audioMode: String = "NOISE",
    val webrtcMode: String = "DISABLED",
    val webrtcPublicIp: String = "",
    val clientRectsNoise: Boolean = true,
    val fontsMasking: Boolean = true,
    val batterySpoof: Boolean = true,
    val mediaDevicesSpoof: Boolean = true,
    val doNotTrack: Boolean = true,
    val proxyType: String = "DIRECT",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val cookiesJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * An installed browser extension (MV3-first).
 *
 * The raw manifest sections are stored as JSON strings so the extension host
 * layer can evolve without a schema migration: [permissionsJson],
 * [hostPermissionsJson], [contentScriptsJson], [dnrRulesJson].
 */
@Entity(tableName = "installed_extensions")
@Serializable
data class InstalledExtension(
    @PrimaryKey val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val source: String = "CHROME_WEB_STORE",
    val storeUrl: String = "",
    val installPath: String,
    val manifestVersion: Int = 3,
    val enabled: Boolean = true,
    val defaultPopup: String? = null,
    val optionsPage: String? = null,
    val iconPath: String? = null,
    val permissionsJson: String = "[]",
    val hostPermissionsJson: String = "[]",
    val contentScriptsJson: String = "[]",
    val dnrRulesJson: String = "[]",
    val installedAt: Long = System.currentTimeMillis(),
)

/** A saved bookmark, grouped by a flat [folder] path. */
@Entity(tableName = "bookmarks")
@Serializable
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val folder: String = "Default",
    val createdAt: Long = System.currentTimeMillis(),
)

/** One visited page, scoped to the fingerprint profile that visited it. */
@Entity(tableName = "history")
@Serializable
data class HistoryEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val profileId: String,
    val visitedAt: Long = System.currentTimeMillis(),
)

/**
 * A download tracked by the app.
 *
 * [status] is one of `PENDING`, `RUNNING`, `PAUSED`, `COMPLETED`, `FAILED`,
 * `CANCELLED`. [systemDownloadId] links to `DownloadManager` when the transfer
 * is delegated to the platform.
 */
@Entity(tableName = "downloads")
@Serializable
data class DownloadEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val url: String,
    val mimeType: String = "*/*",
    val filePath: String = "",
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: String = "PENDING",
    val systemDownloadId: Long = -1L,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * A password-vault entry. [encryptedPassword] is an opaque blob produced by
 * the credential layer (AES-GCM via androidx.security), never plaintext.
 */
@Entity(tableName = "saved_credentials")
@Serializable
data class SavedCredential(
    @PrimaryKey val id: String,
    val origin: String,
    val username: String,
    val encryptedPassword: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** Global, non-profile settings persisted in DataStore Preferences. */
@Serializable
data class BrowserSettings(
    val searchEngineId: String = "google",
    val customSearchUrl: String = "",
    val adBlockEnabled: Boolean = true,
    val forceDarkMode: Boolean = false,
    val desktopModeDefault: Boolean = false,
    val toolbarPosition: String = "BOTTOM",
    val blockTrackers: Boolean = true,
    val dohEnabled: Boolean = false,
    val activeProfileId: String = "default-profile",
    val restoreTabsOnStartup: Boolean = true,
)
