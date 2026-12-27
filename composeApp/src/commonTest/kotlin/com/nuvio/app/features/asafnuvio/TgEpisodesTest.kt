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
}
