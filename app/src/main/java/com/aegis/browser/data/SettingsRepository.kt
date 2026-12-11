package com.aegis.browser.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aegis.browser.data.model.BrowserSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.aegisSettingsStore: DataStore<Preferences> by
    preferencesDataStore(name = "aegis_settings")

/**
 * DataStore-backed store for global (non per-profile) browser settings.
 *
 * Reads are exposed as a cold [settingsFlow]; writes go through
 * [updateSettings] which applies a pure transform to the current snapshot,
 * or [setSettings] which replaces it wholesale.
 */
class SettingsRepository(
    private val context: Context,
) {

    val settingsFlow: Flow<BrowserSettings> = context.aegisSettingsStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }
        .map { prefs -> prefs.toBrowserSettings() }

    suspend fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        context.aegisSettingsStore.edit { prefs ->
            val next = transform(prefs.toBrowserSettings())
            prefs.write(next)
        }
    }

    suspend fun setSettings(settings: BrowserSettings) {
        context.aegisSettingsStore.edit { prefs -> prefs.write(settings) }
    }

    suspend fun setActiveProfile(profileId: String) {
        updateSettings { it.copy(activeProfileId = profileId) }
    }

    private fun Preferences.toBrowserSettings(): BrowserSettings {
        val defaults = BrowserSettings()
        return BrowserSettings(
            searchEngineId = this[Keys.SEARCH_ENGINE_ID] ?: defaults.searchEngineId,
            customSearchUrl = this[Keys.CUSTOM_SEARCH_URL] ?: defaults.customSearchUrl,
            adBlockEnabled = this[Keys.AD_BLOCK_ENABLED] ?: defaults.adBlockEnabled,
            forceDarkMode = this[Keys.FORCE_DARK_MODE] ?: defaults.forceDarkMode,
            desktopModeDefault = this[Keys.DESKTOP_MODE_DEFAULT] ?: defaults.desktopModeDefault,
            toolbarPosition = this[Keys.TOOLBAR_POSITION] ?: defaults.toolbarPosition,
            blockTrackers = this[Keys.BLOCK_TRACKERS] ?: defaults.blockTrackers,
            dohEnabled = this[Keys.DOH_ENABLED] ?: defaults.dohEnabled,
            activeProfileId = this[Keys.ACTIVE_PROFILE_ID] ?: defaults.activeProfileId,
            restoreTabsOnStartup = this[Keys.RESTORE_TABS_ON_STARTUP] ?: defaults.restoreTabsOnStartup,
        )
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.write(settings: BrowserSettings) {
        this[Keys.SEARCH_ENGINE_ID] = settings.searchEngineId
        this[Keys.CUSTOM_SEARCH_URL] = settings.customSearchUrl
        this[Keys.AD_BLOCK_ENABLED] = settings.adBlockEnabled
        this[Keys.FORCE_DARK_MODE] = settings.forceDarkMode
        this[Keys.DESKTOP_MODE_DEFAULT] = settings.desktopModeDefault
        this[Keys.TOOLBAR_POSITION] = settings.toolbarPosition
        this[Keys.BLOCK_TRACKERS] = settings.blockTrackers
        this[Keys.DOH_ENABLED] = settings.dohEnabled
        this[Keys.ACTIVE_PROFILE_ID] = settings.activeProfileId
        this[Keys.RESTORE_TABS_ON_STARTUP] = settings.restoreTabsOnStartup
    }

    private object Keys {
        val SEARCH_ENGINE_ID = stringPreferencesKey("search_engine_id")
        val CUSTOM_SEARCH_URL = stringPreferencesKey("custom_search_url")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val FORCE_DARK_MODE = booleanPreferencesKey("force_dark_mode")
        val DESKTOP_MODE_DEFAULT = booleanPreferencesKey("desktop_mode_default")
        val TOOLBAR_POSITION = stringPreferencesKey("toolbar_position")
        val BLOCK_TRACKERS = booleanPreferencesKey("block_trackers")
        val DOH_ENABLED = booleanPreferencesKey("doh_enabled")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val RESTORE_TABS_ON_STARTUP = booleanPreferencesKey("restore_tabs_on_startup")
    }
}
