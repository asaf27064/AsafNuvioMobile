package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.telegram.TgNames
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class TgNamesTest {
    private fun known(vararg names: String, year: Int? = null) = TgNames.Known(names.toList(), year)

    @Test
    fun theSameNameWithOtherPunctuation() {
        assertTrue(known("Grey's Anatomy").isIn("Greys.Anatomy.S01E01.mkv", true))
        assertTrue(known("Grey's Anatomy").isIn("Grey's Anatomy S01E01", true))
        assertTrue(known("Greys Anatomy").isIn("Grey’s Anatomy S01E01", true))
        assertTrue(known("Law & Order").isIn("Law.and.Order.S01E01", true))
        assertTrue(known("Law and Order").isIn("Law & Order S01E01", true))
        assertTrue(known("צ'רנוביל").isIn("צרנוביל עונה 1 פרק 1", true))
        assertTrue(known("צ'רנוביל").isIn("צ׳רנוביל עונה 1 פרק 1", true))
        assertTrue(known("Ocean's Eleven", year = 2001).isIn("Oceans.Eleven.2001.1080p", false))
    }

    @Test
    fun aSeriesByItsSecondPartOrItsWordsInAnotherOrder() {
        val trek = known("Star Trek: The Next Generation")
        assertTrue(trek.isIn("The.Next.Generation.S02E01", true))
        assertFalse(trek.isIn("Star Trek Voyager S02E01", true))
        assertTrue(known("לא קרה כלום").isIn("כלום לא קרה עונה 2 פרק 1", true))
        assertFalse(known("לא קרה כלום").isIn("לא קרה עונה 2 פרק 1", true))
        // Nothing but general words, or one word alone, is not a name.
        assertFalse(known("Hamster: The Series").isIn("The Series S01E01", true))
        assertFalse(known("CSI: Vegas").isIn("Vegas S01E01", true))
        assertFalse(known("הבורר").isIn("הבוררים עונה 1 פרק 1", true))
    }

    @Test
    fun aFilmByItsSecondPartOnlyWithItsYear() {
        val film = known("Mission: Impossible – Dead Reckoning Part One", year = 2023)
        assertTrue(film.isIn("Impossible Dead Reckoning Part One 2023 1080p", false))
        assertFalse(film.isIn("Impossible Dead Reckoning Part One 1080p", false))
        assertFalse(known("Dune: Part Two", year = 2024).isIn("Horizon Part Two 2024", false))
        assertFalse(known("The Lord of War", year = 2005).isIn("War of the Lord 2005", false))
    }

    @Test
    fun everyWayOfWritingAnEpisodeIsAskedFor() {
        assertEquals(
            listOf(
                "לא קרה כלום עונה 2 פרק 1", "לא קרה כלום S02E01", "לא קרה כלום עונה2 פרק1", "לא קרה כלום ע2 פ1", "לא קרה כלום ע2פ1", "לא קרה כלום ע02 פ01", "Nothing Happened S02E01"
            ),
            TgNames.episode(listOf("לא קרה כלום", "Nothing Happened"), 2, 1)
        )
        assertTrue("הבורר פרק 3" in TgNames.episode(listOf("הבורר"), 1, 3))
        assertEquals(
            listOf("Star Trek The Next Generation S01E10", "The Next Generation S01E10"),
            TgNames.episode(listOf("Star Trek: The Next Generation"), 1, 10)
        )
    }

    @Test
    fun aNameWithAnApostropheIsAskedForBothWays() =
        assertEquals(listOf("Greys Anatomy S02E03", "Grey's Anatomy S02E03"), TgNames.episode(listOf("Grey's Anatomy"), 2, 3))

    @Test
    fun anotherTitleWithThisNameInItIsNotThisOne() {
        val law = TgNames.Known(listOf("Law & Order"), null, listOf("Law & Order: Special Victims Unit", "Law & Order", "Law & Order Season 2"))
        assertFalse(law.isIn("Law.and.Order.Special.Victims.Unit.S01E01", true))
        assertTrue(law.isIn("Law.and.Order.S01E01", true))
        assertTrue(law.isIn("Law and Order season 2 episode 1", true))
        assertTrue(law.isIn("Law & Order S01E01 from the makers of Law & Order: Special Victims Unit", true))
        val unit = TgNames.Known(listOf("Law & Order: Special Victims Unit"), null, listOf("Law & Order"))
        assertTrue(unit.isIn("Law.and.Order.Special.Victims.Unit.S01E01", true))
        assertFalse(TgNames.Known(listOf("Frozen"), 2013, listOf("Frozen II", "Frozen 2")).isIn("Frozen 2 1080p", false))
    }

    @Test
    fun aFilmWithItsNumberInTheMiddle() {
        val film = known("Mission: Impossible - Dead Reckoning", year = 2023)
        assertTrue(film.isIn("Mission.Impossible.7.Dead.Reckoning.1080p", false))
        assertFalse(film.isIn("Mission.Impossible.2.1080p", false))
    }

    @Test
    fun aSeriesOwnChannel() {
        val show = known("לא קרה כלום", "Nothing Happened")
        assertTrue(show.isOwnChannel("לא קרה כלום"))
        assertTrue(show.isOwnChannel("📺 לא קרה כלום | עונה 2 - כל הפרקים HD"))
        assertTrue(show.isOwnChannel("לא_קרה_כלום_עונה2"))
        assertFalse(show.isOwnChannel("לא קרה כלום בחדשות"))
        assertFalse(show.isOwnChannel("סדרות ישראליות"))
        assertFalse(known("Law & Order").isOwnChannel("Law & Order SVU"))
    }

    @Test
    fun theNamesToAskFor() {
        assertEquals(listOf("חולית: חלק שני", "Dune: Part Two", "חולית חלק שני", "Dune Part Two", "חולית", "Dune"),
            TgNames.queries(listOf("חולית: חלק שני", "Dune: Part Two")))
        assertEquals(listOf("חולית חלק שני 2024", "Dune Part Two 2024"), TgNames.withYear(listOf("חולית: חלק שני", "Dune: Part Two"), 2024))
        assertEquals(emptyList<String>(), TgNames.withYear(listOf("Dune"), null))
    }
}
