package com.appora.app.data.engine

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ItunesApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: ItunesApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ItunesApi(server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun lookupParsesRichCatalogFields() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(LOOKUP_JSON)
        )

        val apps = api.lookup(listOf(686449807L))

        assertEquals(1, apps.size)
        val app = apps.first()
        assertEquals(686449807L, app.trackId)
        assertEquals("Telegram", app.name)
        assertEquals("org.telegram.messenger", app.bundleId)
        assertEquals("Telegram FZ-LLC", app.developer)
        assertTrue(app.artworkUrl.contains("256x256"))
        assertTrue(app.artworkUrlLarge.contains("512x512"))
        assertEquals("10.0", app.version)
        assertEquals("13.0", app.minOs)
        assertEquals(listOf("iphone", "ipad"), app.platforms)
        assertEquals(123456L, app.fileSizeBytes)
        assertEquals(4.5, app.rating, 0.001)
        assertEquals(100, app.ratingCount)
    }

    @Test
    fun searchUsesLimitAndTerm() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(LOOKUP_JSON)
        )

        val apps = api.search("telegram", 10, "us")

        assertEquals(1, apps.size)
        val request = server.takeRequest()
        assertTrue(request.path!!.contains("term=telegram"))
        assertTrue(request.path!!.contains("limit=10"))
        assertTrue(request.path!!.contains("country=us"))
    }

    @Test
    fun storefrontMappingFallsBackToNull() {
        assertEquals("us", ItunesApi.storefrontToCountry("USA"))
        assertEquals("de", ItunesApi.storefrontToCountry("DEU"))
        assertEquals("gb", ItunesApi.storefrontToCountry("United Kingdom"))
        assertEquals("jp", ItunesApi.storefrontToCountry("JP"))
        assertEquals("pk", ItunesApi.storefrontToCountry("PAK"))
        assertEquals(null, ItunesApi.storefrontToCountry("Atlantis"))
    }

    companion object {
        private const val LOOKUP_JSON = """
            {
              "resultCount": 1,
              "results": [
                {
                  "trackId": 686449807,
                  "bundleId": "org.telegram.messenger",
                  "trackName": "Telegram",
                  "artistName": "Telegram FZ-LLC",
                  "description": "A messaging app.",
                  "artworkUrl100": "https://example.com/100x100bb.jpg",
                  "version": "10.0",
                  "price": 0,
                  "currency": "USD",
                  "minimumOsVersion": "13.0",
                  "releaseDate": "2024-01-01T00:00:00Z",
                  "currentVersionReleaseDate": "2024-06-01T00:00:00Z",
                  "fileSizeBytes": "123456",
                  "averageUserRating": 4.5,
                  "userRatingCount": 100,
                  "genres": ["Social Networking"],
                  "screenshotUrls": ["https://example.com/1.png"],
                  "sellerName": "Telegram FZ-LLC",
                  "contentAdvisoryRating": "12+",
                  "supportedDevices": ["iPhone6s-IPhone19,8", "iPadAir-iPadAir"]
                }
              ]
            }
        """
    }
}
