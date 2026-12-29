package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.StreamItem

/**
 * AsafNuvio (Asaf, 2026-12-29): how well the Hebrew subtitles fit a source. The site sends it as data with every source;
 * from a site that doesn't, it is read from the line it writes in the text (70 and up). As on AsafNuvio TV.
 */
data class SubMatch(val percent: Int, val embedded: Boolean = false, val found: Boolean = true) {
    enum class Level { GOOD, FAIR, LOW }

    val level: Level get() = if (embedded || percent >= 80) Level.GOOD else if (percent >= 70) Level.FAIR else Level.LOW

    companion object {
        private const val LINE = "💬 (?:כתוביות עברית|Hebrew subtitles): "
        private val SAID = Regex("$LINE(מוטמע|embedded)?[^\\n0-9]*(?:([0-9]{1,3})%)?")

        fun of(stream: StreamItem): SubMatch? {
            stream.behaviorHints.subMatch?.let { return it }
            val said = SAID.find(stream.description ?: return null) ?: return null
            val embedded = said.groupValues[1].isNotEmpty()
            val percent = said.groupValues[2].toIntOrNull()
            return if (percent == null && !embedded) null else SubMatch(percent ?: 0, embedded)
        }
    }
}
