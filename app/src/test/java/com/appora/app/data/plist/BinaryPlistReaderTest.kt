package com.appora.app.data.plist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BinaryPlistReaderTest {

    private val sample: ByteArray = Base64.getDecoder().decode(
        "YnBsaXN0MDDcAQIDBAUGBwgJCgsMDQ0ODxASExQVFhcYXxATQ0ZCdW5kbGVEaXNwbGF5TmFtZV8QEkNGQnVuZGxlRXhlY3V0YWJsZV8QEkNGQnVuZGxlSWRlbnRpZmllcl8QGkNGQnVuZGxlU2hvcnRWZXJzaW9uU3RyaW5nXxAaQ0ZCdW5kbGVTdXBwb3J0ZWRQbGF0Zm9ybXNfEA9DRkJ1bmRsZVZlcnNpb25VQ291bnReRFRQbGF0Zm9ybU5hbWVURGF0YVRGbGFnXxAQTWluaW11bU9TVmVyc2lvbl5VSURldmljZUZhbWlseVdFeGFtcGxlXxAPY29tLmV4YW1wbGUuYXBwVTEuMi4zoRFYaVBob25lT1NSNDIQKlhpcGhvbmVvc0MAAQIJVDE1LjCiGRoQARACAAgAIQA3AEwAYQB+AJsArQCzAMIAxwDMAN8A7gD2AQgBDgEQARkBHAEeAScBKwEsATEBNAE2AAAAAAAAAgEAAAAAAAAAGwAAAAAAAAAAAAAAAAAAATg="
    )

    @Test
    fun parsesTopLevelStringKeys() {
        val dict = BinaryPlistReader.parse(sample)
        assertEquals("com.example.app", dict.string("CFBundleIdentifier"))
        assertEquals("Example", dict.string("CFBundleDisplayName"))
        assertEquals("Example", dict.string("CFBundleExecutable"))
        assertEquals("1.2.3", dict.string("CFBundleShortVersionString"))
        assertEquals("42", dict.string("CFBundleVersion"))
        assertEquals("15.0", dict.string("MinimumOSVersion"))
    }

    @Test
    fun parsesArraysBooleansIntegersAndData() {
        val dict = BinaryPlistReader.parse(sample)
        assertEquals(listOf("iPhoneOS"), dict.strings("CFBundleSupportedPlatforms"))
        assertEquals(listOf(1L, 2L), dict["UIDeviceFamily"]?.array()?.mapNotNull { it.long() })
        assertEquals(true, dict.bool("Flag"))
        assertEquals(42L, dict.long("Count"))
        assertTrue((dict["Data"] as PlistValue.DataValue).value.contentEquals(byteArrayOf(0, 1, 2)))
    }

    @Test
    fun rejectsTruncatedInput() {
        assertThrows(IllegalArgumentException::class.java) {
            BinaryPlistReader.parse(byteArrayOf(1, 2, 3))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BinaryPlistReader.parse("not-a-plist-at-all".toByteArray())
        }
    }
}
