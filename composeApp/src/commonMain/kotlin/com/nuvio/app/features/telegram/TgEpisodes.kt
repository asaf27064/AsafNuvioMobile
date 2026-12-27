package com.nuvio.app.features.telegram

/**
 * Which episode a Telegram video is, from its file name and caption (already normalized: lowercase, every separator a
 * space). What to ask Telegram for is in [TgNames].
 *
 * A viewer (2026-12-27): an Israeli series' season 2 episode 1 had no Telegram source, and later episodes had fewer than
 * another add-on found. The search asked by the series' name alone, and Telegram answers newest first, so a season's
 * first episode was behind everything posted since; and names such as "פרק 1 עונה 2", "S02 EP01" or "עונה 2 פרקים 1-2"
 * were not read.
 */
internal object TgEpisodes {
    private val LETTERS = listOf("א", "ב", "ג", "ד", "ה", "ו", "ז", "ח", "ט", "י")
    private val SEASON_WORDS = listOf(
        "ראשונה", "שני?יה", "שלישית", "רביעית", "חמישית", "שי?שית", "שביעית", "שמינית", "תשיעית", "עשירית"
    )
    private val EPISODE_WORDS = listOf(
        "ראשון", "שני", "שלישי", "רביעי", "חמישי", "שי?שי", "שביעי", "שמיני", "תשיעי", "עשירי"
    )

    private const val SEASON_NAME = """(?:(?<![א-ת])עונה\s*|(?<![א-ת])ע\s*|(?<![a-z0-9])season\s*|(?<![a-z0-9])s)"""
    private const val EPISODE_NAME = """(?:(?<![א-ת])פרק\s*|(?<![א-ת])פ\s*|(?<![a-z])(?:episode|ep|e)\s*)"""

    /** A season named in any of the ways read here (a digit, or a Hebrew word or letter). */
    private val ANY_SEASON = Regex(
        """$SEASON_NAME[0-9]{1,2}(?![0-9])|(?<![0-9])[0-9]{1,2}x[0-9]{1,3}(?![0-9])""" +
            """|(?<![א-ת])עונה\s+(?:${SEASON_WORDS.joinToString("|")}|[א-י])(?![א-ת])"""
    )

    /** A season and an episode, one after the other: what a series' video has and a film's does not. */
    private val MARK = Regex(
        """(?<![a-z0-9])s[0-9]{1,2}\s*ep?\s*[0-9]{1,3}(?![0-9])""" +
            """|(?<![א-ת])עונה\s*[0-9]+.{0,20}?פרק|(?<![a-z])season\s*[0-9]+.{0,20}?episode""" +
            """|(?<![א-ת])פרק\s*[0-9]+.{0,6}?עונה\s*[0-9]"""
    )

    fun isEpisode(text: String): Boolean = MARK.containsMatchIn(text)

    /** True when [text] (normalized, with a space at each end) names exactly this episode, or a run of episodes with it. */
    fun matches(text: String, season: Int, episode: Int): Boolean {
        val s = seasonOf(season)
        val e = episodeOf(episode)
        // "s02e01", "s02 ep01", "ע2 פ1", "עונה 2 פרק 1", "season 2 episode 1", "עונה שנייה פרק ראשון".
        if (Regex("$s.{0,20}?$e").findAll(text).any { m -> !otherSeasonInside(m.value) }) return true
        if (Regex("""(?<![0-9a-z])0*${season}x0*$episode(?![0-9])""").containsMatchIn(text)) return true
        if (inRun(text, s, episode)) return true
        // "פרק 1 עונה 2": only where no episode follows a season, or "עונה 1 פרק 2 עונה 2 פרק 3" would be read crosswise.
        if (!SEASON_THEN_EPISODE.containsMatchIn(text) &&
            Regex("""(?:(?<![א-ת])פרק\s*0*$episode(?![0-9])${word("פרק", episode, EPISODE_WORDS)}).{0,6}?$s""").containsMatchIn(text)
        ) return true
        // "פרק 5" / "episode 5" with no season named: only for season 1.
        return season == 1 && !ANY_SEASON.containsMatchIn(text) && Regex(e).containsMatchIn(text)
    }

    /**
     * The same for a file in a series' own channel ([channel] and [text] normalized): the channel may be what names the
     * season ("הבורר עונה 2" with files "פרק 1"). A file that names a season is read by itself.
     */
    fun matchesInChannel(channel: String, text: String, season: Int, episode: Int): Boolean {
        if (ANY_SEASON.containsMatchIn(text)) return matches(" $text ", season, episode)
        val named = ANY_SEASON.findAll(" $channel ").count()
        // Several seasons in one channel and a file that does not say which: not known.
        if (named > 1 || Regex("""(?<![א-ת])ה?עונות(?![א-ת])|(?<![a-z])seasons(?![a-z])""").containsMatchIn(channel)) return false
        if (if (named == 1) !Regex(seasonOf(season)).containsMatchIn(" $channel ") else season != 1) return false
        return Regex(episodeOf(episode)).containsMatchIn(" $text ") || inRun(" עונה $season $text ", seasonOf(season), episode)
    }

    private val SEASON_THEN_EPISODE = Regex("""$SEASON_NAME[0-9]{1,2}(?![0-9]).{0,20}?$EPISODE_NAME[0-9]""")

    /** The Hebrew word or letter for a number up to ten, after a space ("פרק ראשון", "עונה ב"); nothing above it. */
    private fun word(noun: String, n: Int, words: List<String>): String =
        if (n !in 1..10) "" else """|(?<![א-ת])$noun\s+(?:${words[n - 1]}|${LETTERS[n - 1]})(?![א-ת])"""

    private fun seasonOf(n: Int) = """(?:${SEASON_NAME}0*$n(?![0-9])${word("עונה", n, SEASON_WORDS)})"""
    private fun episodeOf(n: Int) = """(?:${EPISODE_NAME}0*$n(?![0-9])${word("פרק", n, EPISODE_WORDS)})"""

    /** Between a season and its episode no second season or episode may stand ("עונה 2 פרק 5 עונה 3 פרק 1"). */
    private fun otherSeasonInside(found: String): Boolean = EPISODE_NUMBER.findAll(found).count() > 1

    private val EPISODE_NUMBER = Regex("""$EPISODE_NAME[0-9]{1,3}(?![0-9])""")

    /** Several episodes in one file: "עונה 2 פרקים 1-2", "s02e01-e03", "s02e01e02". */
    private fun inRun(text: String, s: String, episode: Int): Boolean {
        val runs = Regex("""$s.{0,20}?(?<![א-ת])פרקים\s*([0-9]{1,3})(?:\s*(?:עד|ו)?\s*([0-9]{1,3}))?(?![0-9a-z])""").findAll(text) +
            Regex("""$s\s*ep?\s*([0-9]{1,3})\s*ep?\s*([0-9]{1,3})(?![0-9a-z])""").findAll(text)
        return runs.any { m ->
            val first = m.groupValues[1].toInt()
            val last = m.groupValues[2].toIntOrNull()?.takeIf { it in first..first + 30 } ?: first
            episode in first..last
        }
    }
}
