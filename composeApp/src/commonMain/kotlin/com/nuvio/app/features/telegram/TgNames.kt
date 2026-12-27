package com.nuvio.app.features.telegram

/**
 * A title's names as people write them on Telegram: what to search for, and whether a video carries one of them. A name
 * differs there by its punctuation ("Grey's Anatomy" / "Greys.Anatomy", "Law & Order" / "Law and Order"), and one of two
 * parts is often posted by its second part alone ("Star Trek: The Next Generation").
 */
internal object TgNames {
    private val QUOTES = Regex("""['"`´‘’“”׳״]""")
    private val PARTS = Regex("""\s*[:–—]\s*|\s+-\s+""")
    private val YEAR = Regex("""(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])""")

    /** A second part made only of these says nothing about which title it is ("The Series", "Part Two", "העונה האחרונה"). */
    private val GENERIC = setOf(
        "the", "a", "an", "of", "and", "series", "movie", "film", "animated", "final", "last", "new", "season", "part", "chapter",
        "volume", "vol", "book", "story", "beginning", "end", "one", "two", "three", "four", "i", "ii", "iii", "iv", "1", "2", "3", "4", "5",
        "הסדרה", "הסרט", "העונה", "עונה", "חלק", "פרק", "האחרונה", "האחרון", "החדשה", "החדש", "הסיפור", "ההתחלה", "הסוף",
        "ראשון", "ראשונה", "שני", "שנייה", "שניה", "שלישי", "שלישית", "א", "ב", "ג"
    )

    private fun hebrew(s: String) = s.any { it in 'א'..'ת' }
    private fun latin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }

    /** Without quotes, and "&" in words: the other way the same name is written. */
    private fun plain(s: String) = s.replace(QUOTES, "").replace("&", " and ")

    private fun forms(s: String): List<String> =
        listOf(TelegramStreams.normalize(s), TelegramStreams.normalize(plain(s))).filter { it.length >= 2 }.distinct()

    /** The second part of a two part name, when it can stand alone. */
    private fun secondPart(name: String): String? {
        val part = PARTS.split(name, 2).getOrNull(1)?.trim() ?: return null
        val words = TelegramStreams.normalize(part).split(' ')
        return part.takeIf { words.size >= 2 && words.any { w -> w !in GENERIC } }
    }

    /** Every written form of the full names (for the local index and [Known]). */
    fun full(names: List<String>): List<String> = names.flatMap(::forms).distinct()

    /** What a title's videos are recognized by; made once per title. */
    class Known(names: List<String>, private val year: Int?) {
        val full: List<String> = full(names)
        private val seconds: List<String> = names.mapNotNull(::secondPart).flatMap(::forms).distinct() - full.toSet()
        private val words: List<List<String>> = full.map { it.split(' ') }.filter { it.size >= 3 }

        /** True when [raw] (a file's name and caption) carries the title's name. */
        fun isIn(raw: String, series: Boolean): Boolean {
            val texts = forms(raw).map { " $it " }
            fun has(name: String) = texts.any { " $name " in it }
            if (full.any(::has)) return true
            // An episode is also known by its number, so a looser name is enough: the second part, or all the words in any order.
            if (series) return seconds.any(::has) || words.any { all -> texts.any { t -> all.all { " $it " in t } } }
            // A film by its second part: only a long one, next to the film's own year.
            return year != null && YEAR.findAll(raw).any { it.value.toInt() == year } && seconds.any { it.count { c -> c == ' ' } >= 2 && has(it) }
        }
    }

    /** The names to ask Telegram for by themselves, the best first. */
    fun queries(names: List<String>): List<String> {
        val best = best(names)
        return (best +
            best.map { clean(it) } +
            best.mapNotNull { n -> PARTS.split(n, 2).first().trim().takeIf { it.length >= 3 && it != n } } +
            best.mapNotNull(::secondPart)).distinctBy { it.lowercase() }.take(6)
    }

    /** A film's name with its year: a common name alone brings the newest hundred of anything. */
    fun withYear(names: List<String>, year: Int?): List<String> =
        if (year == null) emptyList() else listOfNotNull(names.firstOrNull(::hebrew), names.firstOrNull(::latin)).map { "${clean(it)} $year" }.distinct()

    /**
     * One episode, in the ways it is written. Telegram finds a message that has all the words, in any order, so each
     * way of writing the numbers needs its own question ("ע2" does not find "עונה 2").
     */
    fun episode(names: List<String>, season: Int, episode: Int): List<String> {
        val code = "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
        val out = ArrayList<String>()
        names.filter(::hebrew).distinctBy(::clean).take(2).forEachIndexed { i, name ->
            val n = clean(name)
            for (written in both(name)) {
                out += "$written עונה $season פרק $episode"
                out += "$written $code"
            }
            if (i == 0) {
                out += "$n ע$season פ$episode"
                out += "$n ע${season}פ$episode"
                if (season == 1) out += "$n פרק $episode"
            }
        }
        names.filter(::latin).firstOrNull()?.let { n ->
            both(n).forEach { out += "$it $code" }
            secondPart(n)?.let { out += "${clean(it)} $code" }
        }
        return out.distinct()
    }

    private fun best(names: List<String>): List<String> = names.filter(::hebrew).take(2) + names.filter { !hebrew(it) }.take(2)

    /** For a question: no quotes, and the marks between words as spaces. */
    private fun clean(name: String): String = spaced(name.replace(QUOTES, ""))
    private fun spaced(name: String): String = name.replace(Regex("""[\s:._–—()\[\]|/,!?]+"""), " ").trim()

    /** With its quotes too, when it has any: "Grey's" is posted both ways, and a question finds only its own words. */
    private fun both(name: String): List<String> = listOf(clean(name), spaced(name)).distinct()
}
