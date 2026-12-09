package com.appora.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.update

@Database(
    entities = [
        AccountEntity::class,
        AppEntity::class,
        PurchaseEntity::class,
        DownloadEntity::class,
        LibraryEntity::class,
        OperationEntity::class,
        VersionEntity::class,
        ActivityEntity::class
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class ApporaDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun appDao(): AppDao
    abstract fun purchaseDao(): PurchaseDao
    abstract fun downloadDao(): DownloadDao
    abstract fun libraryDao(): LibraryDao
    abstract fun operationDao(): OperationDao
    abstract fun activityDao(): ActivityDao
    abstract fun versionDao(): VersionDao

    companion object {
        const val NAME = "appora.db"

        /**
         * Schema 2 of an existing installation is reached without losing
         * data: downloads, the library, accounts and the purchase history are
         * kept. Custom lists and the device list are removed because the
         * features were retired; their tables are dropped.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Per-platform compatibility of owned apps. Older rows kept
                // the platforms joined with "+" in `kind` (or "iOS App" when
                // Apple reported none); the list converter joins with U+0001.
                db.execSQL("ALTER TABLE purchases ADD COLUMN platforms TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "UPDATE purchases SET platforms = CASE " +
                        "WHEN kind IS NULL OR kind = '' OR kind = 'iOS App' THEN 'iphone' " +
                        "ELSE REPLACE(kind, '+', char(1)) END"
                )
                db.execSQL("ALTER TABLE downloads ADD COLUMN phase TEXT")
                db.execSQL("ALTER TABLE operations ADD COLUMN platform TEXT")
                db.execSQL("ALTER TABLE operations ADD COLUMN attempt INTEGER NOT NULL DEFAULT 0")
                // Acquisitions that were running when the app was updated were
                // driven by a screen that no longer exists; waiting ones stay
                // in line for the new queue worker.
                db.execSQL(
                    "UPDATE operations SET status = 'FAILED', message = 'Interrupted by app update' " +
                        "WHERE type = 'ACQUIRE' AND status = 'RUNNING'"
                )
                db.execSQL("DROP TABLE IF EXISTS custom_lists")
                db.execSQL("DROP TABLE IF EXISTS custom_list_apps")
                db.execSQL("DROP TABLE IF EXISTS devices")
            }
        }

        /**
         * Schema 3 replaces the retired package-verification flag with the
         * FairPlay encryption state read from the executable, and stores the
         * store artwork of the app a package was downloaded for. Existing
         * rows keep their data; their encryption state starts unknown (null)
         * and is filled in when the package is read again.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS library_new (" +
                        "id TEXT NOT NULL PRIMARY KEY, " +
                        "fileName TEXT NOT NULL, filePath TEXT NOT NULL, appName TEXT NOT NULL, " +
                        "bundleId TEXT NOT NULL, version TEXT NOT NULL, build TEXT NOT NULL, " +
                        "minOs TEXT NOT NULL, platform TEXT NOT NULL, architectures TEXT NOT NULL, " +
                        "deviceFamilies TEXT NOT NULL, sizeBytes INTEGER NOT NULL, sha256 TEXT NOT NULL, " +
                        "downloadedAt INTEGER, importedAt INTEGER NOT NULL, source TEXT NOT NULL, " +
                        "encrypted INTEGER, artworkUrl TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO library_new (id, fileName, filePath, appName, bundleId, version, " +
                        "build, minOs, platform, architectures, deviceFamilies, sizeBytes, sha256, " +
                        "downloadedAt, importedAt, source, encrypted, artworkUrl) " +
                        "SELECT id, fileName, filePath, appName, bundleId, version, build, minOs, " +
                        "platform, architectures, deviceFamilies, sizeBytes, sha256, downloadedAt, " +
                        "importedAt, source, NULL, '' FROM library"
                )
                db.execSQL("DROP TABLE library")
                db.execSQL("ALTER TABLE library_new RENAME TO library")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_bundleId ON library(bundleId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_filePath ON library(filePath)")
            }
        }

        fun build(context: Context): ApporaDatabase =
            Room.databaseBuilder(context, ApporaDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
