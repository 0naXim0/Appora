package com.appora.app.data.plist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XmlPlistReaderTest {

    @Test
    fun parsesNestedDictionaryArrayAndData() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <dict>
                <key>CFBundleIdentifier</key>
                <string>com.example.app</string>
                <key>MinimumOSVersion</key>
                <string>16.1</string>
                <key>UIDeviceFamily</key>
                <array>
                    <integer>1</integer>
                    <integer>2</integer>
                </array>
                <key>Enabled</key>
                <true/>
                <key>Payload</key>
                <data>AQID</data>
            </dict>
            </plist>
        """.trimIndent()

        val dict = XmlPlistReader.parse(xml.toByteArray())
        assertEquals("com.example.app", dict.string("CFBundleIdentifier"))
        assertEquals("16.1", dict.string("MinimumOSVersion"))
        assertEquals(listOf(1L, 2L), dict["UIDeviceFamily"]?.array()?.mapNotNull { it.long() })
        assertEquals(true, dict.bool("Enabled"))
        assertTrue(
            (dict["Payload"] as PlistValue.DataValue).value.contentEquals(byteArrayOf(1, 2, 3))
        )
    }
}
