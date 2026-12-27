package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.telegram.TelegramStreams
import com.nuvio.app.features.telegram.TgEpisodes
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class TgEpisodesTest {
    private fun reads(name: String, season: Int, episode: Int) =
        TgEpisodes.matches(" ${TelegramStreams.normalize(name)} ", season, episode)

    @Test
    fun everyWayTheFirstEpisodeOfSeasonTwoIsWritten() {
        for (n in listOf(
            "לא.קרה.כלום.S02E01.1080p.mkv", "לא קרה כלום עונה 2 פרק 1", "לא קרה כלום ע2 פ1", "לא קרה כלום ע02פ01",
            "לא קרה כלום פרק 1 עונה 2", "לא קרה כלום - פרק 1 - עונה 2", "פרק 1 של עונה 2 לא קרה כלום", "לא קרה כלום S02.EP01",
            "Nothing Happened Season 2 Episode 1", "לא קרה כלום 2x01", "לא קרה כלום עונה 2 פ1", "לא קרה כלום ע2 פרק 1",
            "לא קרה כלום עונה שנייה פרק 1", "לא קרה כלום עונה שניה פרק ראשון", "לא קרה כלום עונה ב' פרק א'",
            "לא קרה כלום עונה 2 פרקים 1-2", "לא קרה כלום עונה 2 פרקים 1+2", "לא קרה כלום S02E01-E02 1080p", "לא קרה כלום S02E01E02",
            "לא קרה כלום פרק 1 עונה 2.mp4\nלא קרה כלום פרק 1 עונה 2"
        )) assertTrue(reads(n, 2, 1), n)
    }

    @Test
    fun aRunHoldsEachOfItsEpisodesAndNoOther() {
        for (n in listOf("לא קרה כלום עונה 2 פרקים 1-3", "Show S02E01-E03 720p")) {
            for (e in 1..3) assertTrue(reads(n, 2, e), "$n $e")
            assertFalse(reads(n, 2, 4), n)
        }
    }

    @Test
    fun otherEpisodesAndSeasonsStayOut() {
        assertFalse(reads("לא קרה כלום עונה 2 פרק 10", 2, 1))
        assertFalse(reads("לא קרה כלום עונה 2 פרק 11", 2, 1))
        assertFalse(reads("לא קרה כלום S02E05", 2, 1))
        assertFalse(reads("לא קרה כלום S01E01", 2, 1))
        assertFalse(reads("לא קרה כלום S12E01", 2, 1))
        assertFalse(reads("לא קרה כלום עונה 12 פרק 1", 2, 1))
        assertFalse(reads("לא קרה כלום פרק 1", 2, 1))
        assertFalse(reads("לא קרה כלום פרק 1 עונה 3", 2, 1))
        assertFalse(reads("לא קרה כלום פרק 12 עונה 2", 2, 1))
        assertFalse(reads("עונה 1 פרק 2 עונה 2 פרק 3", 2, 2))
        assertTrue(reads("עונה 1 פרק 2 עונה 2 פרק 3", 2, 3))
        assertFalse(reads("עונה 2 פרק 5 פרק 1", 2, 1))
        assertFalse(reads("Show S02E05 1080p", 2, 10))
        assertFalse(reads("Show S02E05 5 1", 2, 1))
        assertFalse(reads("Show 1920x1080 S02E05", 2, 1080))
    }

    @Test
    fun aBareEpisodeIsSeasonOneOnly() {
        assertTrue(reads("לא קרה כלום פרק 5", 1, 5))
        assertTrue(reads("Show Episode 5", 1, 5))
        assertFalse(reads("Show Season 2 Episode 5", 1, 5))
        assertFalse(reads("לא קרה כלום עונה שנייה פרק 5", 1, 5))
        assertFalse(reads("לא קרה כלום פרק 5 עונה 2", 1, 5))
        assertTrue(reads("לא קרה כלום עונה 1 פרק 5", 1, 5))
    }

    @Test
    fun aFilmIsNotAnEpisode() {
        for (n in listOf("x s02e01", "x עונה 2 פרק 1", "x season 2 episode 1", "x פרק 1 עונה 2", "x s02 ep01")) assertTrue(TgEpisodes.isEpisode(n), n)
        for (n in listOf("dune part two 2024 1080p", "חולית חלק 2 2024", "ocean s 11", "se7en 1995")) assertFalse(TgEpisodes.isEpisode(n), n)
    }

    @Test
    fun aFileThatOnlyTheChannelExplains() {
        assertTrue(TgEpisodes.matchesInChannel("לא קרה כלום עונה 2", "פרק 1 mp4", 2, 1))
        assertFalse(TgEpisodes.matchesInChannel("לא קרה כלום עונה 2", "פרק 1 mp4", 1, 1))
        assertFalse(TgEpisodes.matchesInChannel("לא קרה כלום עונה 2", "פרק 10 mp4", 2, 1))
        assertTrue(TgEpisodes.matchesInChannel("לא קרה כלום", "פרק 1", 1, 1))
        assertFalse(TgEpisodes.matchesInChannel("לא קרה כלום", "פרק 1", 2, 1))
        assertTrue(TgEpisodes.matchesInChannel("לא קרה כלום", "s02e01 1080p", 2, 1))
        assertFalse(TgEpisodes.matchesInChannel("לא קרה כלום עונה 2", "עונה 3 פרק 1", 2, 1))
        assertFalse(TgEpisodes.matchesInChannel("לא קרה כלום עונות 1 2", "פרק 1", 1, 1))
        assertTrue(TgEpisodes.matchesInChannel("לא קרה כלום עונה 2", "פרקים 1 2", 2, 2))
    }

    /** The same episode in the ways people name files; and never read as another one. */
    @Test
    fun everyWayOfWritingSeasonOneEpisodeOne() {
        val ways = listOf(
            "עונה1_פרק1", "עונה_1_פרק_1", "עונה1פרק1", "עונה_01_פרק_01", "עונה01_פרק01", "עונה-1-פרק-1", "עונה.1.פרק.1", "עונה 1, פרק 1",
            "עונה: 1 | פרק: 1", "(עונה 1) [פרק 1]", "ע1פ1", "ע1_פ1", "ע_1_פ_1", "ע01פ01", "ע.1 פ.1", "ע'1 פ'1", "עונה1 פ1", "ע1 פרק 1",
            "עונה א' פרק א'", "עונה_ראשונה_פרק_ראשון", "פרק1_עונה1", "פרק_1_עונה_1", "פ1 ע1", "פ1ע1", "S01E01", "S1E1", "S01_E01", "s01 - e01",
            "S01.EP.01", "1x01", "Season1Episode1", "Season_1_Episode_1", "Episode 1 Season 1", "E01 S01", "פרק_1", "פרק1", "EP01", "#עונה1 #פרק1"
        )
        for (way in ways) {
            val text = " ${TelegramStreams.normalize("הבורר_${way}_1080p.mp4")} "
            assertTrue(TgEpisodes.matches(text, 1, 1), way)
            for ((s, e) in listOf(1 to 2, 2 to 1, 1 to 10, 1 to 11)) assertFalse(TgEpisodes.matches(text, s, e), "$way as $s/$e")
        }
    }
}
