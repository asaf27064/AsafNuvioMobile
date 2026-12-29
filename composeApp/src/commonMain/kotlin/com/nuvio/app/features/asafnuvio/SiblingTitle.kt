package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.StreamItem

/** The title in front of the year or the episode of a file's name, and its words as they are compared. */
internal class FileTitle(val words: List<String>) {
    val joined = words.joinToString("")
    /** The words that tell titles apart; all of them when there are no others ("It", "Up"). */
    val telling = words.filter { it.length > 1 && it !in SMALL_WORDS }.ifEmpty { words }
    val initials = words.joinToString("") { it.take(1) }

    companion object {
        private val SMALL_WORDS = ("the a an and of in on to for at by with from or is it la le les l el los las de del di da do das der die " +
            "den dem des du un une una uno il lo gli i y et und e o en og och van het een").split(' ').toSet()

        /** A pack is named after the collection, not after what is in it. */
        private val PACK = "collection collections complete pack saga trilogy quadrilogy anthology boxset box filmography movies films series".split(' ').toSet()
        private const val EDGE = "[\\p{L}\\p{N}]"
        private val ANCHOR = Regex(
            "(?<!$EDGE)(?:(?:19|20)[0-9][0-9]|s[0-9]{1,2}(?:[ ._-]?e[0-9]{1,4})?|[0-9]{1,2}x[0-9]{2,3}|season[ ._-]?[0-9]{1,2})(?!$EDGE)",
            RegexOption.IGNORE_CASE,
        )
        private val YEARS = Regex("(?:19|20)[0-9][0-9][ ._)]*[-–][ ._(]*(?:19|20)[0-9][0-9]")
        private val TECH = Regex(
            "(?<![a-z0-9])(?:2160p|1080[pi]|720p|576p|480p|web[ ._-]?dl|web[ ._-]?rip|blu-?ray|bdrip|remux|dvdrip|hdtv|[xh][ ._]?26[45]|hevc|xvid)(?![a-z0-9])",
            RegexOption.IGNORE_CASE,
        )
        /** "[SubsPlease]" and "www.site.org - " in front of the title. */
        private val LEADING = Regex("^(?:\\s*(?:\\[[^\\]]*\\]|【[^】]*】|www\\.[a-z0-9_.]+\\s*-\\s*))+", RegexOption.IGNORE_CASE)
        private val APOSTROPHES = Regex("['’`´]")
        private val ACCENTS = mapOf(
            'a' to "àáâãäåā", 'c' to "çćč", 'e' to "èéêëēę", 'i' to "ìíîïī", 'n' to "ñń", 'o' to "òóôõöøō", 's' to "śš",
            'u' to "ùúûüū", 'y' to "ýÿ", 'z' to "źżž", 'l' to "ł",
        ).flatMap { (plain, accented) -> accented.map { it to plain } }.toMap()

        /** The title a file's name begins with, or null when it has none that can be read. */
        fun read(name: String): FileTitle? {
            val text = LEADING.replace(name, "")
            if (YEARS.containsMatchIn(text)) return null
            for (anchor in ANCHOR.findAll(text)) {
                val before = text.substring(0, anchor.range.first).substringAfterLast('/').substringAfterLast('\\')
                val title = of(before)
                if (title.words.isEmpty()) continue
                if (title.words.any { it in PACK } || !title.isLatin || TECH.containsMatchIn(before)) return null
                return title
            }
            return null
        }

        fun of(text: String): FileTitle {
            val plain = APOSTROPHES.replace(text, "").lowercase().replace("ß", "ss").replace("æ", "ae").replace("&", " and ")
            val words = ArrayList<String>()
            val letters = StringBuilder()
            val word = StringBuilder()
            // "S.W.A.T." and "9-1-1" are one word.
            fun closeLetters() { if (letters.isNotEmpty()) words += letters.toString(); letters.clear() }
            fun closeWord() {
                if (word.length == 1) letters.append(word) else if (word.isNotEmpty()) { closeLetters(); words += word.toString() }
                word.clear()
            }
            for (char in plain) if (char.isLetterOrDigit()) word.append(ACCENTS[char] ?: char) else closeWord()
            closeWord()
            closeLetters()
            return FileTitle(words)
        }
    }

    val isLatin: Boolean get() = words.any { word -> word.any { it in 'a'..'z' } }
}

/**
 * AsafNuvio (Asaf, 2026-12-29): "The Wonderfully Weird World of Gumball" was offered as the best link of "The Amazing World
 * of Gumball". A file that shares words with the title, misses some of them and has words of its own is most likely a
 * sequel or a sister show: it is not picked while a file with the whole title is there. The list itself stays as it is.
 * The same rule as AsafNuvio TV.
 */
internal object SiblingTitle {
    /**
     * [items] to pick the best link from, never empty when [items] is not. [names] are the title's names; a file in one of
     * [dubs] may carry a translated name that is not among them, so it is left alone.
     */
    fun <T> stepBack(items: List<T>, names: Collection<String>, dubs: Set<String> = emptySet(), languages: (T) -> Set<String> = { emptySet() }, stream: (T) -> StreamItem): List<T> {
        if (items.size < 2) return items
        val known = names.map { FileTitle.of(it) }.filter { it.isLatin }
        if (known.isEmpty()) return items
        var whole = 0
        val sibling = items.map { item ->
            val file = titleOf(stream(item)) ?: return@map false
            if (known.any { isWhole(file, it) }) {
                whole++
                false
            } else {
                known.any { title -> file.telling.any { it in title.telling } } && (dubs.isEmpty() || languages(item).none { it in dubs })
            }
        }
        if (whole == 0 || true !in sibling) return items
        return items.filterIndexed { index, _ -> !sibling[index] }
    }

    /** The title in the file's own name, else in its torrent's. A Telegram file was found by the title's own names already. */
    private fun titleOf(stream: StreamItem): FileTitle? {
        if (stream.addonId == TELEGRAM_ID) return null
        return sequenceOf(stream.behaviorHints.filename, stream.clientResolve?.filename, stream.clientResolve?.torrentName)
            .filterNotNull().firstNotNullOfOrNull { FileTitle.read(it) }
    }

    /** One title holds the other, as "The Office US" and "The Office" do, or it is the title's initials. */
    private fun isWhole(file: FileTitle, known: FileTitle): Boolean =
        file.telling.containsAll(known.telling) || known.telling.containsAll(file.telling) ||
            known.joined in file.joined || file.joined in known.joined ||
            file.words.size == 1 && file.joined == known.initials || known.words.size == 1 && known.joined == file.initials

    private const val TELEGRAM_ID = com.nuvio.app.features.telegram.TelegramStreams.ADDON_ID
}
