package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.StreamParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuiltInHebrewTest {
    private fun stream(file: String, hints: String) = StreamParser.parse(
        """{"streams":[{"name":"a","url":"https://host.example/a","behaviorHints":{"filename":"$file"$hints}}]}""",
        addonName = "a", addonId = "a",
    ).single()

    @Test
    fun aWholeHebrewSubtitleCountsAForcedOneOrAnotherLanguageDoesNot() {
        assertTrue(BuiltInHebrew.isHebrew("he", null, false))
        assertTrue(BuiltInHebrew.isHebrew("heb", "SDH", false))
        assertTrue(BuiltInHebrew.isHebrew("iw-IL", null, false))
        assertTrue(BuiltInHebrew.isHebrew("und", "Hebrew", false))
        assertTrue(BuiltInHebrew.isHebrew(null, "עברית", false))
        assertFalse(BuiltInHebrew.isHebrew("he", null, true))
        assertFalse(BuiltInHebrew.isHebrew("en", "Hebrew parts", false))
        assertFalse(BuiltInHebrew.isHebrew(null, null, false))
    }

    @Test
    fun aFileFromTheSitesListWithoutTheMarkIsToldOnce() {
        val row = stream("One.S01E01.mkv", ""","hebSubs":{"percent":60,"embedded":false,"found":3}""")
        assertNull(BuiltInHebrew.nameToTell(row, hasHebrew = false))
        assertEquals("One.S01E01.mkv", BuiltInHebrew.nameToTell(row, hasHebrew = true))
        assertNull(BuiltInHebrew.nameToTell(row, hasHebrew = true))
    }

    @Test
    fun nothingIsToldOfAMarkedFileOrOneThatIsNotInTheSitesList() {
        assertNull(BuiltInHebrew.nameToTell(stream("Two.S01E01.mkv", ""","hebSubs":{"percent":0,"embedded":true,"found":3}"""), hasHebrew = true))
        assertNull(BuiltInHebrew.nameToTell(stream("Three.S01E01.mkv", ""), hasHebrew = true))
        assertNull(BuiltInHebrew.nameToTell(null, hasHebrew = true))
    }
}
