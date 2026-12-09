package com.appora.app.data.plist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IpaInspectorTest {

    private val infoPlist: ByteArray = Base64.getDecoder().decode(
        "YnBsaXN0MDDcAQIDBAUGBwgJCgsMDQ0ODxASExQVFhcYXxATQ0ZCdW5kbGVEaXNwbGF5TmFtZV8QEkNGQnVuZGxlRXhlY3V0YWJsZV8QEkNGQnVuZGxlSWRlbnRpZmllcl8QGkNGQnVuZGxlU2hvcnRWZXJzaW9uU3RyaW5nXxAaQ0ZCdW5kbGVTdXBwb3J0ZWRQbGF0Zm9ybXNfEA9DRkJ1bmRsZVZlcnNpb25VQ291bnReRFRQbGF0Zm9ybU5hbWVURGF0YVRGbGFnXxAQTWluaW11bU9TVmVyc2lvbl5VSURldmljZUZhbWlseVdFeGFtcGxlXxAPY29tLmV4YW1wbGUuYXBwVTEuMi4zoRFYaVBob25lT1NSNDIQKlhpcGhvbmVvc0MAAQIJVDE1LjCiGRoQARACAAgAIQA3AEwAYQB+AJsArQCzAMIAxwDMAN8A7gD2AQgBDgEQARkBHAEeAScBKwEsATEBNAE2AAAAAAAAAgEAAAAAAAAAGwAAAAAAAAAAAAAAAAAAATg="
    )

    private val provisioning = """
        <?xml version="1.0" encoding="UTF-8"?>
        <plist version="1.0">
        <dict>
            <key>Name</key><string>Appora Test Profile</string>
            <key>TeamName</key><string>Appora Test Team</string>
            <key>TeamIdentifier</key><array><string>TESTTEAM12</string></array>
            <key>ProvisionedDevices</key><array><string>00008020-0001</string></array>
            <key>Entitlements</key>
            <dict>
                <key>application-identifier</key><string>TESTTEAM12.com.example.app</string>
                <key>get-task-allow</key><true/>
                <key>beta-reports-active</key><true/>
            </dict>
        </dict>
        </plist>
    """.trimIndent().toByteArray()

    @Test
    fun inspectsMetadataSigningAndCompatibility() {
        val file = createIpa()
        val metadata = IpaInspector().inspect(file)

        assertEquals("com.example.app", metadata.bundleId)
        assertEquals("Example", metadata.displayName)
        assertEquals("1.2.3", metadata.version)
        assertEquals("15.0", metadata.minOs)
        assertEquals(listOf("arm64"), metadata.architectures)
        assertEquals(listOf("iPhone", "iPad"), metadata.deviceFamilies)
        // The stub executable is only a header, so no encryption state could
        // be read from it — the honest answer is unknown, not a guess.
        assertNull(metadata.encrypted)
        assertNotNull(metadata.provisioning)
        assertEquals("Appora Test Profile", metadata.provisioning?.name)
        assertEquals("TESTTEAM12.com.example.app", metadata.provisioning?.applicationIdentifier)
        assertEquals(true, metadata.provisioning?.getTaskAllow)

        val inspector = IpaInspector()
        val compatible = inspector.evaluate(metadata, "17.0")
        assertTrue(compatible.minOsCompatible)
        assertTrue(compatible.architectureCompatible)
        assertTrue(compatible.signingPresent)
        assertTrue(compatible.installable)

        val incompatible = inspector.evaluate(metadata, "14.0")
        assertFalse(incompatible.minOsCompatible)
        assertFalse(incompatible.installable)

        file.delete()
    }

    private fun createIpa(): File {
        val file = File.createTempFile("sample", ".ipa")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("Payload/Example.app/Info.plist"))
            zip.write(infoPlist)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("Payload/Example.app/Example"))
            zip.write(
                ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(0xFEEDFACF.toInt())
                    .putInt(0x0100000C.toInt())
                    .array()
            )
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("Payload/Example.app/embedded.mobileprovision"))
            zip.write("signed-blob".toByteArray() + provisioning)
            zip.closeEntry()
        }
        return file
    }
}
