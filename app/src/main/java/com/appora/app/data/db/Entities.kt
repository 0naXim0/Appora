package com.appora.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/** A connected Apple Account. The password and keychain passphrase never live here. */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val email: String,
    val name: String,
    val storefront: String,
    val isActive: Boolean,
    val status: String,
    val createdAt: Long,
    val lastUsedAt: Long,
    val colorHex: String
)

/** Catalog metadata for an App Store application, enriched from Apple's public lookup API. */
@Entity(tableName = "apps")
data class AppEntity(
    @PrimaryKey val trackId: Long,
    val bundleId: String,
    val name: String,
    val developer: String,
    val description: String,
    val artworkUrl: String,
    val artworkUrlLarge: String,
    val version: String,
    val price: Double,
    val currency: String,
    val platforms: List<String>,
    val minOs: String,
    val releaseDate: String,
    val fileSizeBytes: Long,
    val rating: Double,
    val ratingCount: Int,
    val genres: List<String>,
    val screenshots: List<String>,
    val sellerName: String,
    val contentRating: String,
    val lastUpdated: Long
)

/**
 * An app Apple reports as owned by a specific account.
 *
 * [platforms] lists every platform the app supports, in Apple's order
 * (iphone, ipad, macos, appletv, watchos, visionos). [platform] keeps the
 * first of them for places that need a single value.
 */
@Entity(tableName = "purchases", primaryKeys = ["accountId", "trackId"])
data class PurchaseEntity(
    val accountId: String,
    val trackId: Long,
    val bundleId: String,
    val name: String,
    val purchaseDate: String,
    val kind: String,
    val platform: String,
    val artworkUrl: String,
    val syncedAt: Long,
    @ColumnInfo(defaultValue = "") val platforms: List<String> = emptyList()
)

/**
 * A durable download job. WorkManager drives it; the row survives process death.
 *
 * [phase] names the step that runs after the last byte arrived (verifying,
 * saving, library), so the UI can tell "downloading" apart from "finishing".
 */
@Entity(tableName = "downloads", indices = [Index("accountId"), Index("status"), Index("trackId")])
data class DownloadEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val trackId: Long,
    val appName: String,
    val bundleId: String,
    val artworkUrl: String,
    val versionId: String?,
    val versionLabel: String?,
    val platform: String,
    val status: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val filePath: String?,
    val error: String?,
    val createdAt: Long,
    val startedAt: Long?,
    val completedAt: Long?,
    val attempt: Int,
    val phase: String? = null
)

/** A locally managed IPA with metadata read from the archive itself. */
// Immutable so Compose can skip unchanged rows while scrolling: without it
// the two List fields mark every row unstable and every list update
// recomposes rows it did not change.
@androidx.compose.runtime.Immutable
@Entity(tableName = "library", indices = [Index("bundleId"), Index("filePath")])
data class LibraryEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val filePath: String,
    val appName: String,
    val bundleId: String,
    val version: String,
    val build: String,
    val minOs: String,
    val platform: String,
    val architectures: List<String>,
    val deviceFamilies: List<String>,
    val sizeBytes: Long,
    val sha256: String,
    val downloadedAt: Long?,
    val importedAt: Long,
    val source: String,
    /**
     * FairPlay DRM state read from the executable's LC_ENCRYPTION_INFO
     * command: true = encrypted App Store package, false = decrypted build,
     * null = unknown (no readable executable).
     */
    val encrypted: Boolean? = null,
    /**
     * Store artwork of the app the package was downloaded for. The icon read
     * from the package itself takes precedence; this is the fallback.
     */
    val artworkUrl: String = ""
)

/**
 * One item of a durable job queue. Acquisitions are queued here and drained
 * by [com.appora.app.data.work.AcquireWorker]; [attempt] counts the tries of
 * the current item after rate-limit retries.
 */
@Entity(tableName = "operations", indices = [Index("batchId"), Index("accountId"), Index("status")])
data class OperationEntity(
    @PrimaryKey val id: String,
    val batchId: String,
    val accountId: String,
    val trackId: Long,
    val appName: String,
    val bundleId: String,
    val type: String,
    val status: String,
    val message: String,
    val createdAt: Long,
    val updatedAt: Long,
    val versionLabel: String?,
    val platform: String? = null,
    @ColumnInfo(defaultValue = "0") val attempt: Int = 0
)

@Entity(tableName = "versions", primaryKeys = ["trackId", "versionId"])
data class VersionEntity(
    val trackId: Long,
    val versionId: String,
    val version: String,
    val releaseDate: String,
    val minOs: String,
    val platform: String,
    val isLatest: Boolean,
    val syncedAt: Long
)

@Entity(tableName = "activities", indices = [Index("timestamp")])
data class ActivityEntity(
    @PrimaryKey val id: String,
    val accountId: String?,
    val type: String,
    val title: String,
    val detail: String,
    val timestamp: Long
)
