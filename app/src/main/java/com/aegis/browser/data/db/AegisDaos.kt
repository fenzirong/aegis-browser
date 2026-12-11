package com.aegis.browser.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.DownloadEntity
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.HistoryEntity
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.data.model.SavedCredential
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {

    @Query("SELECT * FROM fingerprint_profiles ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<FingerprintProfile>>

    @Query("SELECT * FROM fingerprint_profiles WHERE groupName = :group ORDER BY name COLLATE NOCASE ASC")
    fun observeByGroup(group: String): Flow<List<FingerprintProfile>>

    @Query("SELECT * FROM fingerprint_profiles WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<FingerprintProfile?>

    @Query("SELECT * FROM fingerprint_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FingerprintProfile?

    @Query("SELECT * FROM fingerprint_profiles WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): FingerprintProfile?

    @Query("SELECT COUNT(*) FROM fingerprint_profiles")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(profile: FingerprintProfile)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(profiles: List<FingerprintProfile>)

    @Query("DELETE FROM fingerprint_profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM fingerprint_profiles")
    suspend fun clearAll()
}

@Dao
interface ExtensionDao {

    @Query("SELECT * FROM installed_extensions ORDER BY installedAt DESC")
    fun observeAll(): Flow<List<InstalledExtension>>

    @Query("SELECT * FROM installed_extensions WHERE enabled = 1 ORDER BY installedAt DESC")
    fun observeEnabled(): Flow<List<InstalledExtension>>

    @Query("SELECT * FROM installed_extensions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): InstalledExtension?

    @Upsert
    suspend fun upsert(extension: InstalledExtension)

    @Query("UPDATE installed_extensions SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM installed_extensions WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM installed_extensions")
    suspend fun clearAll()
}

@Dao
interface BookmarkDao {

    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE folder = :folder ORDER BY createdAt DESC")
    fun observeByFolder(folder: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): BookmarkEntity?

    @Upsert
    suspend fun upsert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM bookmarks")
    suspend fun clearAll()
}

@Dao
interface HistoryDao {

    @Query("SELECT * FROM history ORDER BY visitedAt DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE profileId = :profileId ORDER BY visitedAt DESC")
    fun observeByProfile(profileId: String): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): HistoryEntity?

    @Upsert
    suspend fun upsert(entry: HistoryEntity)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM history WHERE profileId = :profileId")
    suspend fun deleteByProfile(profileId: String)

    @Query("DELETE FROM history")
    suspend fun clearAll()
}

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY createdAt DESC")
    fun observeByStatus(status: String): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Query("UPDATE downloads SET downloadedBytes = :downloadedBytes, status = :status WHERE id = :id")
    suspend fun updateProgress(id: String, downloadedBytes: Long, status: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM downloads")
    suspend fun clearAll()
}

@Dao
interface CredentialDao {

    @Query("SELECT * FROM saved_credentials ORDER BY origin COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<SavedCredential>>

    @Query("SELECT * FROM saved_credentials WHERE origin = :origin ORDER BY username COLLATE NOCASE ASC")
    fun observeByOrigin(origin: String): Flow<List<SavedCredential>>

    @Query("SELECT * FROM saved_credentials WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SavedCredential?

    @Query("SELECT * FROM saved_credentials WHERE origin = :origin AND username = :username LIMIT 1")
    suspend fun getByOriginAndUsername(origin: String, username: String): SavedCredential?

    @Upsert
    suspend fun upsert(credential: SavedCredential)

    @Query("DELETE FROM saved_credentials WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM saved_credentials WHERE origin = :origin")
    suspend fun deleteByOrigin(origin: String)

    @Query("DELETE FROM saved_credentials")
    suspend fun clearAll()
}
