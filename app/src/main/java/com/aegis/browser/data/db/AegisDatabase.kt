package com.aegis.browser.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.DownloadEntity
import com.aegis.browser.data.model.FingerprintProfile
import com.aegis.browser.data.model.HistoryEntity
import com.aegis.browser.data.model.InstalledExtension
import com.aegis.browser.data.model.SavedCredential

@Database(
    entities = [
        FingerprintProfile::class,
        InstalledExtension::class,
        BookmarkEntity::class,
        HistoryEntity::class,
        DownloadEntity::class,
        SavedCredential::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AegisDatabase : RoomDatabase() {

    abstract fun profileDao(): ProfileDao
    abstract fun extensionDao(): ExtensionDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun credentialDao(): CredentialDao

    companion object {
        private const val DB_NAME = "aegis-browser.db"

        @Volatile
        private var INSTANCE: AegisDatabase? = null

        fun getInstance(context: Context): AegisDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: build(context.applicationContext).also { INSTANCE = it }
            }

        private fun build(context: Context): AegisDatabase =
            Room.databaseBuilder(context, AegisDatabase::class.java, DB_NAME)
                .fallbackToDestructiveMigration()
                .build()
    }
}
