package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.addons.httpPostJson
import com.nuvio.app.features.streams.StreamItem
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * AsafNuvio (Asaf, 2026-12-29): a file that turns out to have Hebrew subtitles inside is told to the site, so from then on
 * its row says "built-in" for everyone and the best pick counts it. Kodi's players fill the same list, and AsafNuvio TV does the same.
 * Only a file from the site's own sources list that has no such mark yet, once each, and only its name and movie or
 * series: nothing about the viewer. Never Telegram, a download, a home server or live TV (those are not in that list).
 */
object BuiltInHebrew {
    private const val URL = "https://asafnuvio.asaf27064.workers.dev/api/app/embedded"
    private val HEBREW = setOf("he", "heb", "iw")

    /** A whole Hebrew subtitle, by its language or, when it has none, by its name. Forced ones hold only a few lines. */
    fun isHebrew(language: String?, name: String?, forced: Boolean): Boolean {
        if (forced) return false
        val code = language?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_').orEmpty()
        if (code in HEBREW) return true
        return code in setOf("", "und", "unknown") && name != null && (name.contains("hebrew", ignoreCase = true) || name.contains("עברית"))
    }

    private val told = HashSet<String>()

    /** The name to tell for [stream], once each; null when there is nothing to tell. */
    fun nameToTell(stream: StreamItem?, hasHebrew: Boolean): String? {
        val hints = stream?.behaviorHints ?: return null
        val name = hints.filename?.takeIf { it.isNotBlank() } ?: return null
        if (!hasHebrew || hints.subMatch == null || hints.subMatch.embedded) return null
        return name.takeIf { told.add(it) }
    }

    suspend fun tell(name: String, contentType: String?) {
        val body = buildJsonObject {
            put("name", name)
            put("type", if (contentType == "movie") "movie" else "tv")
        }.toString()
        runCatching { httpPostJson(URL, body) }
    }
}
