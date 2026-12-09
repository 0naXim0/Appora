package com.appora.app.data.engine

import com.appora.app.data.db.AppEntity
import com.appora.app.data.plist.string
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Apple's public iTunes Search/Lookup endpoints. These provide the rich catalog
 * presentation (icons, developer, description, screenshots, ratings) that the
 * authenticated engine search intentionally omits. No credentials are sent here.
 */
class ItunesApi(private val baseUrl: String = "https://itunes.apple.com") {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "Appora/1.1 (Android)")
                    .header("Accept", "application/json")
                    .build()
            )
        }
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun search(term: String, limit: Int, country: String? = null): List<AppEntity> =
        withContext(Dispatchers.IO) {
            val url = buildString {
                append(baseUrl).append("/search?entity=software&media=software")
                append("&limit=").append(limit.coerceIn(1, 200))
                append("&term=").append(encode(term))
                if (!country.isNullOrBlank()) append("&country=").append(encode(country.lowercase()))
            }
            val response = get(url)
            response.results.mapNotNull { it.toEntity() }
        }

    suspend fun lookup(ids: List<Long>, country: String? = null): List<AppEntity> =
        withContext(Dispatchers.IO) {
            // Apple accepts several ids per request, but a purchase history can
            // hold thousands; long lists would make the URL too long.
            ids.distinct().chunked(LOOKUP_BATCH).flatMap { batch -> lookupBatch(batch, country) }
        }

    private suspend fun lookupBatch(ids: List<Long>, country: String?): List<AppEntity> =
        withContext(Dispatchers.IO) {
            val url = buildString {
                append(baseUrl).append("/lookup?entity=software")
                append("&id=").append(ids.joinToString(","))
                if (!country.isNullOrBlank()) append("&country=").append(encode(country.lowercase()))
            }
            val response = get(url)
            response.results.mapNotNull { it.toEntity() }
        }

    suspend fun lookup(id: Long, country: String? = null): AppEntity? =
        lookup(listOf(id), country).firstOrNull()

    private fun get(url: String): ItunesResponse {
        val request = Request.Builder().url(url).get().build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw ApporaException(
                        com.appora.app.domain.ErrorKind.ENGINE,
                        "Apple catalog returned HTTP ${response.code}"
                    )
                }
                return json.decodeFromString(ItunesResponse.serializer(), body)
            }
        } catch (error: ApporaException) {
            throw error
        } catch (error: Exception) {
            throw ApporaException.network(error)
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun ItunesApp.toEntity(): AppEntity? {
        val id = trackId ?: return null
        // Only what Apple's device list proves is stored; an app the catalog
        // lists no devices for keeps an empty list instead of a guess.
        val platforms = Platforms.fromSupportedDevices(supportedDevices.orEmpty())

        return AppEntity(
            trackId = id,
            bundleId = bundleId.orEmpty(),
            name = trackName.orEmpty().ifBlank { "App $id" },
            developer = artistName.orEmpty(),
            description = description.orEmpty(),
            artworkUrl = artworkUrl100?.replace("100x100", "256x256").orEmpty(),
            artworkUrlLarge = artworkUrl100?.replace("100x100", "512x512").orEmpty(),
            version = version.orEmpty(),
            price = price ?: 0.0,
            currency = currency.orEmpty(),
            platforms = platforms,
            minOs = minimumOsVersion.orEmpty(),
            releaseDate = currentVersionReleaseDate ?: releaseDate.orEmpty(),
            fileSizeBytes = fileSizeBytes?.toLongOrNull() ?: 0L,
            rating = averageUserRating ?: 0.0,
            ratingCount = userRatingCount ?: 0,
            genres = genres.orEmpty(),
            screenshots = screenshotUrls.orEmpty(),
            sellerName = sellerName.orEmpty(),
            contentRating = contentAdvisoryRating.orEmpty(),
            lastUpdated = System.currentTimeMillis()
        )
    }

    companion object {
        /** Ids per lookup request (see [lookup]). */
        private const val LOOKUP_BATCH = 100

        /** Apple storefront names are ISO country names in some responses and codes in others. */
        fun storefrontToCountry(storefront: String): String? {
            val value = storefront.trim()
            if (value.length == 2 && value.all { it.isLetter() }) return value.lowercase()
            return when (value.uppercase()) {
                "USA", "UNITED STATES" -> "us"
                "GBR", "UNITED KINGDOM" -> "gb"
                "CHN", "CHINA" -> "cn"
                "JPN", "JAPAN" -> "jp"
                "DEU", "GERMANY" -> "de"
                "FRA", "FRANCE" -> "fr"
                "CAN", "CANADA" -> "ca"
                "AUS", "AUSTRALIA" -> "au"
                "KOR", "SOUTH KOREA" -> "kr"
                "HKG", "HONG KONG" -> "hk"
                "TWN", "TAIWAN" -> "tw"
                "SGP", "SINGAPORE" -> "sg"
                "IND", "INDIA" -> "in"
                "BRA", "BRAZIL" -> "br"
                "MEX", "MEXICO" -> "mx"
                "RUS", "RUSSIA" -> "ru"
                "ITA", "ITALY" -> "it"
                "ESP", "SPAIN" -> "es"
                "NLD", "NETHERLANDS" -> "nl"
                "SWE", "SWEDEN" -> "se"
                "PAK", "PAKISTAN" -> "pk"
                else -> null
            }
        }
    }
}

@Serializable
private data class ItunesResponse(val results: List<ItunesApp> = emptyList())

@Serializable
private data class ItunesApp(
    val trackId: Long? = null,
    val bundleId: String? = null,
    val trackName: String? = null,
    val artistName: String? = null,
    val description: String? = null,
    val artworkUrl100: String? = null,
    val version: String? = null,
    val price: Double? = null,
    val currency: String? = null,
    val minimumOsVersion: String? = null,
    val releaseDate: String? = null,
    val currentVersionReleaseDate: String? = null,
    val fileSizeBytes: String? = null,
    val averageUserRating: Double? = null,
    val userRatingCount: Int? = null,
    val genres: List<String>? = null,
    val screenshotUrls: List<String>? = null,
    val sellerName: String? = null,
    val contentAdvisoryRating: String? = null,
    val supportedDevices: List<String>? = null
)
