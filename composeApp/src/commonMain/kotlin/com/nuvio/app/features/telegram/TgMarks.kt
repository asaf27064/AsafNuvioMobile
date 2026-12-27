package com.nuvio.app.features.telegram

/**
 * What a Telegram file says about its Hebrew: dubbed, or with the subtitles in the picture. Shown in the source's line;
 * the order of the sources does not change by it.
 */
internal object TgMarks {
    const val DUBBED = "🎙️ מדובב"
    const val SUBTITLED = "💬 תרגום מובנה"

    /** Read on the normalized text. "מדובבים" is left out: it is how a channel speaks of all it has. */
    private val DUB = Regex("""(?<!לא )(?<![א-ת])(?:מדובב|מדובבת|דיבוב עברי|דיבוב לעברית)(?![א-ת])|(?<![a-z])(?:hebdub|heb dub|hebrew dub|hebdubbed|heb dubbed|hebrew dubbed)(?![a-z])""")
    private val SUB = Regex("""(?<!ללא )(?<!בלי )(?<!אין )(?<![א-ת])(?:תרגום מובנה|כתוביות מובנות|מתורגם לעברית|מתורגמת לעברית)(?![א-ת])|(?<![a-z])(?:hebsubs?|heb subs?|hebrew subs?)(?![a-z])""")
    /** "ת.מ", with its dot: without one these are two letters of anything. */
    private val SUB_SHORT = Regex("""(?<![א-ת.])ת\.\s?מ(?![א-ת])""")

    /** The marks of a file, or an empty text. Only the caption's first lines: the last ones are often the channel's own advert. */
    fun of(fileName: String, caption: String): String {
        val raw = (listOf(fileName) + caption.lines().filter { it.isNotBlank() }.take(3))
        val texts = raw.map(TelegramStreams::normalize)
        return listOfNotNull(
            DUBBED.takeIf { texts.any(DUB::containsMatchIn) },
            SUBTITLED.takeIf { texts.any(SUB::containsMatchIn) || raw.any(SUB_SHORT::containsMatchIn) }
        ).joinToString(" · ")
    }
}
