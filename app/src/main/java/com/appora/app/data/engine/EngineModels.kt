package com.appora.app.data.engine

/** Account information returned by `ipatool auth info`. */
data class EngineAccountInfo(
    val email: String,
    val name: String,
    val storefront: String
)

/** A catalog entry returned by the authenticated engine search. */
data class EngineApp(
    val id: Long,
    val bundleId: String,
    val name: String,
    val version: String,
    val price: Double,
    val purchaseDate: String?,
    val platforms: List<String>
)

/** Metadata for one external version identifier. */
data class EngineVersion(
    val versionId: String,
    val version: String,
    val releaseDate: String?,
    val minimumOs: String?,
    val platform: String?
)

data class EnginePurchasesPage(
    val apps: List<EngineApp>,
    val totalCount: Int,
    val page: Int
)

data class EngineDownloadResult(
    val outputPath: String,
    val purchased: Boolean,
    val totalBytes: Long
)

sealed interface EngineAuthResult {
    data class Success(
        val email: String,
        val name: String,
        val storefront: String
    ) : EngineAuthResult

    data object NeedsTwoFactor : EngineAuthResult

    data class Failure(val error: com.appora.app.domain.ApporaException) : EngineAuthResult
}

data class EngineDiagnostic(
    val binaryExists: Boolean,
    val binaryExecutable: Boolean,
    val supportedAbi: Boolean,
    val version: String,
    val path: String,
    val stateDirectories: Int,
    val cacheBytes: Long
)
