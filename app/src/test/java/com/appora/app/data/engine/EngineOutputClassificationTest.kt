package com.appora.app.data.engine

import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.ui.batch.parseAppIds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ground-truth fixtures below were captured from the real bundled engine
 * (libappora-engine.so, Appora 1.3.0 build) executed against its exact
 * on-device environment.
 */
class EngineOutputClassificationTest {

    // Actual engine stdout when no account is connected (captured live).
    private val noAccountError =
        "{\"level\":\"error\",\"error\":\"failed to get account: failed to get item: The specified item could not be found in the keyring\",\"success\":false,\"time\":\"2026-12-04T00:58:43Z\"}"

    @Test
    fun `error json on stdout wins even when stderr has chatter`() {
        val error = IpatoolEngine.engineErrorObject(
            stdout = noAccountError,
            stderr = "APPORA_STATUS sap=cached\n"
        )
        assertNotNull(error)
        assertTrue(
            error!!["error"]!!.jsonPrimitive.content.contains("failed to get account")
        )
    }

    @Test
    fun `success json plus APPORA status noise is not an error`() {
        // 1.3.0 misread this exact combination as "engine error: APPORA_STATUS sap=cached".
        val stdout = """{"level":"info","message":"store session ready"}
            {"success":true,"app":{"id":1},"alreadyOwned":false}"""
        val stderr = "APPORA_STATUS sap=cached\n"
        assertNull(IpatoolEngine.engineErrorObject(stdout, stderr))
        assertNotNull(IpatoolEngine.engineSuccessObject(stdout))
    }

    @Test
    fun `success false json line is an error`() {
        val stdout = """{"level":"info","message":"trying"}
            {"success":false,"error":"Apple ID verification failed"}"""
        val error = IpatoolEngine.engineErrorObject(stdout, "")
        assertNotNull(error)
        assertTrue(error!!["error"]!!.jsonPrimitive.content.contains("verification failed"))
    }

    @Test
    fun `pure APPORA stderr with no json is not an error`() {
        assertNull(
            IpatoolEngine.engineErrorObject(
                stdout = "",
                stderr = "APPORA_STATUS sap=cached\nAPPORA_PROGRESS_SAP read=42\n"
            )
        )
    }

    @Test
    fun `real stderr text with no json fabricates an error`() {
        val error = IpatoolEngine.engineErrorObject(
            stdout = "",
            stderr = "fatal error: runtime: out of memory\n"
        )
        assertNotNull(error)
        assertTrue(error!!["error"]!!.jsonPrimitive.content.contains("out of memory"))
    }

    @Test
    fun `engine apps parse both cli and mcp key shapes`() {
        val json = Json { ignoreUnknownKeys = true }

        val cliShape =
            "{\"id\":542968833,\"name\":\"Minecraft\",\"bundleID\":\"com.mojang.minecraft\"," +
                "\"version\":\"1.21.5\",\"price\":6.99,\"purchaseDate\":\"\"," +
                "\"platforms\":[\"iphone\",\"ipad\"]}"
        val cliApp = IpatoolEngine.parseEngineApp(json.parseToJsonElement(cliShape).jsonObject)
        assertNotNull(cliApp)
        assertEquals(542968833L, cliApp!!.id)
        assertEquals("Minecraft", cliApp.name)
        assertEquals("com.mojang.minecraft", cliApp.bundleId)
        assertEquals(6.99, cliApp.price, 0.001)
        assertEquals(2, cliApp.platforms.size)

        val mcpShape =
            "{\"trackId\":310633996,\"trackName\":\"WhatsApp\",\"bundleId\":\"net.whatsapp.WhatsApp\"," +
                "\"version\":\"24.20\",\"price\":0,\"purchaseDate\":\"2024-01-01T00:00:00Z\"," +
                "\"platforms\":[\"iphone\"]}"
        val mcpApp = IpatoolEngine.parseEngineApp(json.parseToJsonElement(mcpShape).jsonObject)
        assertNotNull(mcpApp)
        assertEquals(310633996L, mcpApp!!.id)
        assertEquals("WhatsApp", mcpApp.name)
        assertEquals("net.whatsapp.WhatsApp", mcpApp.bundleId)
        assertNotNull(mcpApp.purchaseDate)
    }

    @Test
    fun `batch id parser accepts messy input and version pins`() {
        val parsed = parseAppIds("123456789, 987654321:8843112\n4321; 5678")
        assertEquals(
            listOf(
                123456789L to null,
                987654321L to "8843112",
                4321L to null,
                5678L to null
            ),
            parsed
        )
        assertTrue(parseAppIds("no ids here").isEmpty())
        assertTrue(parseAppIds("").isEmpty())
    }

    @Test
    fun `an unowned app is a license problem however the engine words it`() {
        // A download of an app the account does not own must classify as
        // LICENSE_REQUIRED no matter which of Apple's phrasings the engine
        // forwards: that is the one error the worker heals by re-running
        // the download with the license step included.
        val phrasings = listOf(
            "License is required to download this item",
            "You haven't purchased this app with the current Apple ID",
            "You have not purchased this app",
            "This item was not purchased by this account"
        )
        for (text in phrasings) {
            val error = ApporaException.fromEngine(text)
            assertEquals("license expected for: $text", ErrorKind.LICENSE_REQUIRED, error.kind)
        }
    }

    @Test
    fun `other failures are not mistaken for a missing license`() {
        val others = mapOf(
            "2fa code is required" to ErrorKind.AUTH,
            "Too many requests (status 429)" to ErrorKind.RATE_LIMIT,
            "connection reset by peer" to ErrorKind.NETWORK
        )
        for (text in others.entries) {
            assertEquals(text.key, text.value, ApporaException.fromEngine(text.key).kind)
        }
    }

    @Test
    fun `an apple anti-fraud or transport failure is transient, not terminal`() {
        // The engine generates a Store AMD proof (Apple's anti-fraud
        // attestation) while negotiating a purchase or download; when that
        // step's own HTTP request blips, the download used to die as a
        // generic engine error. It must classify as NETWORK so the worker's
        // spaced retries can heal it — this is the exact failure behind
        // failed YouTube Music downloads.
        val phrasings = listOf(
            "failed to send http request: generate Store AMD proof: " +
                "run Store AMD framework: generate Store AMD state",
            "generate Store AMD proof: run Store AMD framework: decode Apple plist: unexpected eof",
            "failed to send http request: Get \"https://apps.apple.com/gb/app/id1017102455\": " +
                "context deadline exceeded"
        )
        for (text in phrasings) {
            val error = ApporaException.fromEngine(text)
            assertEquals("network expected for: $text", ErrorKind.NETWORK, error.kind)
        }
    }
}
