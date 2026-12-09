package com.appora.app.ui.components

import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import com.appora.app.data.ipa.IpaIconStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/**
 * Coil model for an app icon that comes out of a local IPA rather than from
 * the store. [location] is the package's file path or `content://` URI.
 */
data class IpaIconModel(val location: String)

/** Cache key of an [IpaIconModel]: the icon store keys its files the same way. */
class IpaIconKeyer(private val store: IpaIconStore) : Keyer<IpaIconModel> {
    override fun key(data: IpaIconModel, options: Options): String = "ipa-icon:${store.cacheKey(data.location)}"
}

/**
 * Loads an icon through the [IpaIconStore]: the first request extracts the
 * icon from the package, later ones are served from the store's PNG. When the
 * package has no usable icon the request fails, which makes [AppIcon] show
 * its letter fallback.
 */
class IpaIconFetcher(
    private val data: IpaIconModel,
    private val options: Options,
    private val store: IpaIconStore
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val file = withContext(Dispatchers.IO) { store.iconFor(data.location) }
            ?: throw IOException("The package has no app icon")
        return SourceResult(
            source = ImageSource(file.toOkioPath()),
            mimeType = "image/png",
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val store: IpaIconStore) : Fetcher.Factory<IpaIconModel> {
        override fun create(data: IpaIconModel, options: Options, imageLoader: ImageLoader): Fetcher =
            IpaIconFetcher(data, options, store)
    }
}
