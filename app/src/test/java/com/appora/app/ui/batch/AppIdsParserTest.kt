package com.appora.app.ui.batch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Apps IDs tab runs on this parser: every accepted shape must produce
 * the right id, and `appId:versionId` must pin the version for an exact
 * external download. A wrong parse here downloads the wrong app.
 */
class AppIdsParserTest {

    @Test
    fun commasSpacesAndNewLinesAllSeparate() {
        val parsed = parseAppIds("123456789, 987654321\n333")
        assertEquals(listOf(123456789L, 987654321L, 333L), parsed.map { it.first })
    }

    @Test
    fun semicolonsAndTabsSeparateToo() {
        val parsed = parseAppIds("1;2\t3")
        assertEquals(listOf(1L, 2L, 3L), parsed.map { it.first })
    }

    @Test
    fun anIdWithAPinnedVersionKeepsBoth() {
        val parsed = parseAppIds("123456789:8843112")
        assertEquals(123456789L to "8843112", parsed.single())
    }

    @Test
    fun trailingAndLeadingPunctuationIsTolerated() {
        val parsed = parseAppIds(" 123456789. ,")
        assertEquals(listOf(123456789L), parsed.map { it.first })
    }

    @Test
    fun garbageIsDroppedNotParsed() {
        val parsed = parseAppIds("not-an-id, 12a34, , 42")
        assertEquals(listOf(42L), parsed.map { it.first })
    }

    @Test
    fun emptyInputYieldsNothing() {
        assertTrue(parseAppIds("").isEmpty())
        assertTrue(parseAppIds("   \n ,, ").isEmpty())
    }
}
