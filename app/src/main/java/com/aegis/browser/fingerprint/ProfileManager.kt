package com.aegis.browser.fingerprint

import com.aegis.browser.data.SettingsRepository
import com.aegis.browser.data.db.ProfileDao
import com.aegis.browser.data.model.FingerprintProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The single write path for [FingerprintProfile] rows.
 *
 * Everything that touches a profile — creation, cloning, editing, deletion,
 * switching, import/export — funnels through here so the invariants stay
 * intact:
 *
 * 1. **Exactly one default profile.** Any upsert that sets `isDefault = true`
 *    demotes the others first.
 * 2. **The active profile is always resolvable.** Deleting the active profile
 *    promotes a survivor (or recreates the built-in default) before returning.
 * 3. **Switching is atomic enough to be safe.** Cookies are snapshotted for the
 *    outgoing profile *before* the jar is wiped, and the incoming profile's
 *    snapshot is restored before the active id is persisted.
 * 4. **Proxy follows the active profile.** A switch, or an edit of the active
 *    profile, re-applies that profile's proxy immediately.
 */
class ProfileManager(
    private val profileDao: ProfileDao,
    private val settingsRepository: SettingsRepository,
    private val proxyEngine: ProxyEngine,
    private val cookieProfileManager: CookieProfileManager,
    private val scriptGenerator: FingerprintScriptGenerator = FingerprintScriptGenerator(),
) {

    /** All profiles, ordered by creation time. */
    fun observeProfiles(): Flow<List<FingerprintProfile>> = profileDao.observeAll()

    /** A single profile, emitting `null` once it is deleted. */
    fun observeProfile(id: String): Flow<FingerprintProfile?> = profileDao.observeById(id)

    /** The `document-start` payload for [profile]. */
    fun documentStartScriptFor(profile: FingerprintProfile): String =
        scriptGenerator.generateDocumentStartScript(profile)

    // ------------------------------------------------------------------
    // Bootstrapping
    // ------------------------------------------------------------------

    /**
     * Guarantee that a default profile exists and return it.
     *
     * Idempotent: safe to call on every cold start, and safe to call after the
     * last profile was deleted.
     */
    suspend fun ensureDefaultProfile(): FingerprintProfile {
        profileDao.getDefault()?.let { return it }

        val all = allProfiles()
        if (all.isEmpty()) {
            val fresh = FingerprintPresets.createDefaultProfile()
            profileDao.upsert(fresh)
            settingsRepository.setActiveProfile(fresh.id)
            return fresh
        }

        val chosen = all.firstOrNull { it.id == FingerprintPresets.DEFAULT_PROFILE_ID } ?: all.first()
        val promoted = chosen.copy(isDefault = true, updatedAt = System.currentTimeMillis())
        demoteOthers(keepId = promoted.id)
        profileDao.upsert(promoted)
        return promoted
    }

    // ------------------------------------------------------------------
    // CRUD
    // ------------------------------------------------------------------

    /**
     * Create a new random-profile row.
     *
     * `osPreset` selects the device family; unknown values fall back to
     * `ANDROID_CHROME` rather than failing.
     */
    suspend fun createProfile(
        name: String,
        osPreset: String = "ANDROID_CHROME",
        groupName: String = "Default",
        notes: String = "",
    ): FingerprintProfile {
        val created = FingerprintPresets
            .createRandomProfile(name = name, osPreset = osPreset, groupName = groupName)
            .copy(notes = notes)
        profileDao.upsert(created)
        return created
    }

    /**
     * Duplicate [id] under a new row id.
     *
     * The seed is intentionally **kept**: a clone is meant to look like the same
     * device with a different cookie jar, which is the whole point of a clone.
     * Use [createProfile] when a *different* device is wanted instead.
     */
    suspend fun cloneProfile(id: String, newName: String? = null): FingerprintProfile? {
        val source = profileDao.getById(id) ?: return null
        val now = System.currentTimeMillis()
        val clone = source.copy(
            id = FingerprintPresets.newProfileId(),
            name = newName?.takeIf { it.isNotBlank() } ?: (source.name + " (copy)"),
            isDefault = false,
            cookiesJson = "[]",
            createdAt = now,
            updatedAt = now,
        )
        profileDao.upsert(clone)
        return clone
    }

    /** Persist an edited profile and keep the live proxy in sync. */
    suspend fun updateProfile(profile: FingerprintProfile): FingerprintProfile {
        val next = profile.copy(updatedAt = System.currentTimeMillis())
        if (next.isDefault) demoteOthers(keepId = next.id)
        profileDao.upsert(next)

        if (activeProfileId() == next.id) {
            proxyEngine.applyProfileProxy(next) { _, _ -> }
        }
        return next
    }

    /**
     * Delete [id], repointing the active profile and the default flag.
     *
     * @return `false` when the id did not exist.
     */
    suspend fun deleteProfile(id: String): Boolean {
        val existing = profileDao.getById(id) ?: return false
        profileDao.deleteById(id)

        val remaining = allProfiles()
        if (activeProfileId() == id) {
            val successor = remaining.firstOrNull { it.isDefault }
                ?: remaining.minByOrNull { it.createdAt }
            if (successor == null) {
                ensureDefaultProfile()
            } else {
                settingsRepository.setActiveProfile(successor.id)
                cookieProfileManager.clearAllCookies()
                proxyEngine.applyProfileProxy(successor) { _, _ -> }
            }
        } else if (existing.isDefault) {
            remaining.minByOrNull { it.createdAt }?.let { survivor ->
                profileDao.upsert(survivor.copy(isDefault = true, updatedAt = System.currentTimeMillis()))
            }
        }
        return true
    }

    // ------------------------------------------------------------------
    // Switching
    // ------------------------------------------------------------------

    /**
     * Make [targetId] the active profile.
     *
     * Sequence matters: snapshot the outgoing jar, wipe the shared jar, restore
     * the incoming jar, apply the incoming proxy, then persist the active id
     * last. [activeUrls] should be the URLs of the tabs being closed, because
     * `CookieManager#getCookie` is per-URL.
     *
     * @return `false` when [targetId] does not exist.
     */
    suspend fun switchProfile(targetId: String, activeUrls: List<String> = emptyList()): Boolean {
        val target = profileDao.getById(targetId) ?: return false
        val currentId = activeProfileId()

        if (currentId != targetId) {
            profileDao.getById(currentId)?.let { outgoing ->
                val snapshot = cookieProfileManager.exportCookiesForProfile(activeUrls)
                if (snapshot.isNotEmpty()) {
                    profileDao.upsert(
                        outgoing.copy(cookiesJson = snapshot, updatedAt = System.currentTimeMillis()),
                    )
                }
            }
        }

        cookieProfileManager.clearAllCookies()
        if (isNotEmptyJar(target.cookiesJson)) {
            cookieProfileManager.importCookiesJson(target.cookiesJson)
        }

        proxyEngine.applyProfileProxy(target) { _, _ -> }
        settingsRepository.setActiveProfile(targetId)
        return true
    }

    /** Re-apply the active profile's proxy (after boot, or after a WebView reset). */
    suspend fun applyActiveProxy(): Boolean {
        val active = profileDao.getById(activeProfileId()) ?: return false
        proxyEngine.applyProfileProxy(active) { _, _ -> }
        return true
    }

    /** The profile the browser should be running as. */
    suspend fun activeProfile(): FingerprintProfile? =
        profileDao.getById(activeProfileId()) ?: profileDao.getDefault()

    // ------------------------------------------------------------------
    // Import / export
    // ------------------------------------------------------------------

    /**
     * Persist profiles parsed by [importProfilesJson].
     *
     * Colliding ids are re-issued when [regenerateIdsOnConflict] is set, so
     * importing a file exported from another device adds profiles instead of
     * silently overwriting local ones.
     *
     * @return how many profiles were written.
     */
    suspend fun persistImportedProfiles(
        json: String,
        regenerateIdsOnConflict: Boolean = true,
    ): Int {
        val imported = importProfilesJson(json)
        if (imported.isEmpty()) return 0

        val existingIds = allProfiles().map { it.id }.toMutableSet()
        var written = 0

        imported.forEach { profile ->
            val collide = profile.id in existingIds
            val toWrite = if (collide && regenerateIdsOnConflict) {
                profile.copy(id = FingerprintPresets.newProfileId())
            } else {
                profile
            }
            if (toWrite.isDefault) demoteOthers(keepId = toWrite.id)
            profileDao.upsert(toWrite)
            existingIds += toWrite.id
            written++
        }
        return written
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private suspend fun allProfiles(): List<FingerprintProfile> = profileDao.observeAll().first()

    private suspend fun activeProfileId(): String =
        settingsRepository.settingsFlow.first().activeProfileId

    private suspend fun demoteOthers(keepId: String) {
        allProfiles()
            .filter { it.id != keepId && it.isDefault }
            .forEach { profile ->
                profileDao.upsert(profile.copy(isDefault = false, updatedAt = System.currentTimeMillis()))
            }
    }

    companion object {

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            prettyPrint = false
        }

        private val profileListSerializer = ListSerializer(FingerprintProfile.serializer())

        /** Serialise profiles for backup or cross-device transfer. */
        fun exportProfilesJson(profiles: List<FingerprintProfile>): String =
            json.encodeToString(profileListSerializer, profiles)

        /**
         * Parse a profile array, dropping rows that cannot be a working profile.
         *
         * Rules: a blank `userAgent` is unusable, duplicate ids collapse to the
         * first occurrence, and at most one row keeps `isDefault = true`. Never
         * throws — malformed input yields an empty list.
         */
        fun importProfilesJson(jsonText: String): List<FingerprintProfile> {
            if (jsonText.isBlank()) return emptyList()
            val parsed = runCatching {
                json.decodeFromString(profileListSerializer, jsonText)
            }.getOrElse { return emptyList() }

            val byId = LinkedHashMap<String, FingerprintProfile>()
            var defaultClaimed = false

            parsed.forEach { raw ->
                if (raw.userAgent.isBlank()) return@forEach
                val id = raw.id.ifBlank { FingerprintPresets.newProfileId() }
                if (byId.containsKey(id)) return@forEach

                val isDefault = raw.isDefault && !defaultClaimed
                if (isDefault) defaultClaimed = true

                byId[id] = raw.copy(
                    id = id,
                    groupName = raw.groupName.ifBlank { "Default" },
                    isDefault = isDefault,
                )
            }
            return byId.values.toList()
        }

        private fun isNotEmptyJar(cookiesJson: String): Boolean =
            cookiesJson.isNotBlank() && cookiesJson.trim() != "[]"
    }
}
