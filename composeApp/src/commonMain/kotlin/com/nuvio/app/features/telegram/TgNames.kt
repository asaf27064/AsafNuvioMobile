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

    /** What a channel's name may hold beside its series' name, and still be that series' own channel. */
    private val CHANNEL_WORDS = setOf(
        "עונה", "עונות", "פרק", "פרקים", "כל", "הפרקים", "העונות", "סדרה", "הסדרה", "סדרת", "ערוץ", "קבוצת", "קבוצה", "מלא", "מלאה", "המלאה", "מלאים",
        "לצפייה", "ישירה", "תרגום", "מובנה", "מתורגם", "מתורגמת", "מדובב", "מדובבת", "עברית", "בעברית", "איכות", "באיכות", "גבוהה", "חדש", "חדשה", "עד",
        "ראשונה", "שנייה", "שניה", "שלישית", "רביעית", "חמישית", "שישית", "א", "ב", "ג", "ד", "ה", "ו",
        "season", "seasons", "episode", "episodes", "series", "complete", "full", "all", "official", "hebsub", "hebdub", "heb", "sub", "hebrew",
        "hd", "fhd", "uhd", "4k", "web", "dl", "tv", "vod", "כאן", "קשת", "רשת", "הוט", "יס", "hot", "yes"
    )
    private val CHANNEL_NUMBER = Regex("""[0-9]{1,4}p?|s[0-9]{1,2}|ע[0-9]{1,2}|(?:עונה|season)[0-9]{1,2}""")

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

    /**
     * What a title's videos are recognized by; made once per title. [others] are names of other titles: one that holds
     * this title's name in it ("Law & Order: Special Victims Unit") is not this title.
     */
    class Known(names: List<String>, private val year: Int?, others: List<String> = emptyList()) {
        val full: List<String> = full(names)
        private val longer: List<String> = others.flatMap(::forms).distinct().filter { o ->
            full.any { " $it " in " $o " && extra(o, it).let { e -> "season" !in e && "עונה" !in e && e.any { w -> w !in CHANNEL_WORDS && !YEAR.matches(w) } } } &&
                full.none { " $o " in " $it " }
        }.sortedByDescending { it.length }
        /** "Mission Impossible 7 Dead Reckoning": a film's number put in the middle of its name. */
        private val numbered: List<Regex> = full.map { it.split(' ') }.filter { it.size >= 4 }.flatMap { w ->
            (2..w.size - 2).map { i -> Regex(" " + Regex.escape(w.take(i).joinToString(" ")) + " [1-9][0-9]? " + Regex.escape(w.drop(i).joinToString(" ")) + " ") }
        }
        private val seconds: List<String> = names.mapNotNull(::secondPart).flatMap(::forms).distinct() - full.toSet()
        private val words: List<List<String>> = full.map { it.split(' ') }.filter { it.size >= 3 }

        /** True when [raw] (a file's name and caption) carries the title's name. */
        fun isIn(raw: String, series: Boolean): Boolean {
            val texts = forms(raw).map { text -> longer.fold(" $text ") { t, other -> t.replace(" $other ", " ") } }
            fun has(name: String) = texts.any { " $name " in it }
            if (full.any(::has)) return true
            // An episode is also known by its number, so a looser name is enough: the second part, or all the words in any order.
            if (series) return seconds.any(::has) || words.any { all -> texts.any { t -> all.all { " $it " in t } } }
            if (numbered.any { r -> texts.any { r.containsMatchIn(it) } }) return true
            // A film by its second part: only a long one, next to the film's own year.
            return year != null && YEAR.findAll(raw).any { it.value.toInt() == year } && seconds.any { it.count { c -> c == ' ' } >= 2 && has(it) }
        }

        /** True for a series' own channel: its name, and nothing else but words such as "עונה 2" or "כל הפרקים". */
        fun isOwnChannel(channel: String): Boolean = forms(channel).any { form ->
            val words = form.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            full.any { name -> " $name " in " $words " && extra(words, name).all { it in CHANNEL_WORDS || CHANNEL_NUMBER.matches(it) || it in full } }
        }
    }

    private fun extra(longer: String, name: String): List<String> =
        " $longer ".replaceFirst(" $name ", " ").split(' ').filter { it.isNotEmpty() }

    /** What to ask for inside a series' own channel, where a file is often only "פרק 1". */
    fun inChannel(season: Int, episode: Int): List<String> {
        val s = season.toString().padStart(2, '0')
        val e = episode.toString().padStart(2, '0')
        return listOf("פרק $episode", "פרק $e", "פרק$episode", "פרק$e", "S${s}E$e", "פ$episode", "ע${season}פ$episode", "Episode $episode").distinct()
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
                out += "$n עונה$season פרק$episode"
                out += "$n ע$season פ$episode"
                out += "$n ע${season}פ$episode"
                if (season < 10 || episode < 10) out += "$n ע${season.toString().padStart(2, '0')} פ${episode.toString().padStart(2, '0')}"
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
