package com.aegis.browser

import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.DownloadEntity
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.HistoryEntity
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.data.model.SavedCredential
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests over the shared data contracts. No Android framework classes
 * are touched, so these run under `testDebugUnitTest` without a device.
 */
class ModelsTest {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun sampleProfile() = FingerprintProfile(
        id = "profile-1",
        name = "Pixel 8 CN",
        seed = 42L,
        userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
        proxyType = "SOCKS5",
        proxyHost = "127.0.0.1",
        proxyPort = 1080,
    )

    @Test
    fun fingerprintProfileDefaultsAreStable() {
        val p = sampleProfile()
        assertEquals("Default", p.groupName)
        assertEquals("ANDROID_CHROME", p.osPreset)
        assertEquals("Linux armv8l", p.platform)
        assertEquals("Asia/Shanghai", p.timezone)
        assertEquals(412, p.screenWidth)
        assertEquals(915, p.screenHeight)
        assertTrue(p.devicePixelRatio == 2.625f)
        assertEquals("NOISE", p.canvasMode)
        assertEquals("DISABLED", p.webrtcMode)
        assertTrue(p.doNotTrack)
        assertEquals("[]", p.cookiesJson)
    }

    @Test
    fun fingerprintProfileSerializesRoundTrip() {
        val original = sampleProfile()
        val encoded = json.encodeToString(FingerprintProfile.serializer(), original)
        assertTrue(encoded.contains("\"seed\":42"))
        val decoded = json.decodeFromString(FingerprintProfile.serializer(), encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun extensionSerializesRoundTrip() {
        val ext = InstalledExtension(
            id = "ext-1",
            name = "uBlock Origin Lite",
            version = "1.0.0",
            installPath = "/data/user/0/com.aegis.browser/files/ext/ext-1",
        )
        assertEquals(3, ext.manifestVersion)
        assertTrue(ext.enabled)
        assertEquals("[]", ext.permissionsJson)
        val decoded = json.decodeFromString(
            InstalledExtension.serializer(),
            json.encodeToString(InstalledExtension.serializer(), ext),
        )
        assertEquals(ext, decoded)
    }

    @Test
    fun simpleEntitiesSerializeRoundTrip() {
        val bookmark = BookmarkEntity(id = "b1", title = "Example", url = "https://example.com")
        val history = HistoryEntity(
            id = "h1",
            title = "Example",
            url = "https://example.com",
            profileId = "profile-1",
        )
        val download = DownloadEntity(id = "d1", fileName = "file.pdf", url = "https://example.com/file.pdf")

        assertEquals("Default", bookmark.folder)
        assertEquals(-1L, download.totalBytes)
        assertEquals("PENDING", download.status)
        assertEquals(-1L, download.systemDownloadId)

        assertEquals(
            bookmark,
            json.decodeFromString(BookmarkEntity.serializer(), json.encodeToString(BookmarkEntity.serializer(), bookmark)),
        )
        assertEquals(
            history,
            json.decodeFromString(HistoryEntity.serializer(), json.encodeToString(HistoryEntity.serializer(), history)),
        )
        assertEquals(
            download,
            json.decodeFromString(DownloadEntity.serializer(), json.encodeToString(DownloadEntity.serializer(), download)),
        )
    }

    @Test
    fun credentialSerializesRoundTrip() {
        val credential = SavedCredential(
            id = "c1",
            origin = "https://example.com",
            username = "user@example.com",
            encryptedPassword = "BASE64BLOB",
        )
        val decoded = json.decodeFromString(
            SavedCredential.serializer(),
            json.encodeToString(SavedCredential.serializer(), credential),
        )
        assertEquals(credential, decoded)
    }

    @Test
    fun browserSettingsDefaults() {
        val defaults = BrowserSettings()
        assertEquals("google", defaults.searchEngineId)
        assertTrue(defaults.adBlockEnabled)
        assertTrue(defaults.blockTrackers)
        assertEquals("BOTTOM", defaults.toolbarPosition)
        assertEquals("default-profile", defaults.activeProfileId)
        assertTrue(defaults.restoreTabsOnStartup)

        val decoded = json.decodeFromString(
            BrowserSettings.serializer(),
            json.encodeToString(BrowserSettings.serializer(), defaults),
        )
        assertEquals(defaults, decoded)
    }

    @Test
    fun orgJsonIsAvailableOnTheTestClasspath() {
        val array = JSONArray("[]")
        assertEquals(0, array.length())
        val obj = JSONObject().put("a", 1)
        assertNotNull(obj)
        assertEquals(1, obj.getInt("a"))
    }
}
