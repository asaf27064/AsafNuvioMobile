package com.nuvio.app.features.telegram

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.servers.ServerStreamSource
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * AsafNuvio: sources from the viewer's own Telegram (the same design as AsafNuvio TV).
 *
 * Searches every chat, group and channel the viewer is in for videos and video files named after the title (Hebrew,
 * English and original names), keeps the ones that really are this movie or this episode, and offers them as sources
 * that play through [TgStreamServer]. A reply "/tag tt0137523" (or "/tag tmdb:550", "/tag tt0108778:1:1") to a video
 * pins that video to the title: found by the id, always first.
 */
internal object TelegramStreams {
    const val SOURCE_NAME = "Telegram"
    const val ADDON_ID = "asafnuvio-telegram"
    private const val SEARCH_BUDGET_MS = 15_000L
    private const val MAX_RESULTS = 40
    private const val MIN_SIZE_BYTES = 40L * 1024 * 1024
    private val FILTERS = listOf("searchMessagesFilterVideo", "searchMessagesFilterDocument")
    private val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "avi", "m4v", "ts", "webm", "mov", "wmv")
    private val YEAR = Regex("""(?<![0-9])(19|20)[0-9]{2}(?![0-9])""")
    private val HEBREW = Regex("""[א-ת]""")
    private val LATIN = Regex("""[A-Za-z]""")
    private val NIQQUD = Regex("""[֑-ׇ]""")
    private val SEPARATORS = Regex("""[\s._\-–—\[\](){}+,:;'"!?/\\|׳״`~@#&*=<>]+""")
    private val json = Json { ignoreUnknownKeys = true }

    private val lock = SynchronizedObject()
    private val chatTitles = mutableMapOf<Long, String>()
    private val names = LinkedHashMap<String, TitleNames>()

    /** One "Telegram" source when this device is signed in to Telegram; none otherwise. */
    fun sources(type: String, videoId: String, season: Int?, episode: Int?): List<ServerStreamSource> {
        if (!TdClient.hasSession()) return emptyList()
        if (!videoId.startsWith("tt") && !videoId.startsWith("tmdb:")) return emptyList()
        TgIndex.kick()
        // First and on its own among the sources, not after the add-ons (a viewer, 2026-12-11).
        return listOf(ServerStreamSource(ADDON_ID, SOURCE_NAME, preferred = true) { search(type, videoId, season, episode) })
    }

    private suspend fun search(type: String, videoId: String, season: Int?, episode: Int?): List<StreamItem> {
        if (!TdClient.ensureReady()) return emptyList()
        val series = type == "series" || type == "tv"
        val position = videoId.split(':').let { parts ->
            if (parts.size >= 3) parts[parts.size - 2].toIntOrNull() to parts.last().toIntOrNull() else null to null
        }
        val s = season ?: position.first
        val e = episode ?: position.second
        if (series && (s == null || e == null)) return emptyList()
        val title = titleNames(type, videoId) ?: return emptyList()

        val ids = buildList {
            val parent = parentOf(videoId)
            add(if (series) "$parent:$s:$e" else parent)
            title.tmdbId?.let { add(if (series) "tmdb:$it:$s:$e" else "tmdb:$it") }
        }
        // A series' own channels ("הבורר עונה 2"), where the files often carry only "פרק 1".
        val own = mutableMapOf<Long, String>()
        val (found, tagged) = withTimeoutOrNull(SEARCH_BUDGET_MS) {
            coroutineScope {
                val byName = title.queries.flatMapIndexed { i, q -> FILTERS.map { f -> async { bounded { searchAll(q, f, if (series && i < 2) 2 else 1) } } } }
                // This very episode, or the film with its year: Telegram answers newest first, so a season's first episode is
                // behind all that was posted since. Few answers fit an episode's words, so it needs no filter (half the requests).
                val exact = if (series) TgNames.episode(title.names, s ?: 0, e ?: 0).map { q -> async { bounded { searchAll(q, null, 1) } } }
                else TgNames.withYear(title.names, title.year).flatMap { q -> FILTERS.map { f -> async { bounded { searchAll(q, f, 1) } } } }
                val byTag = ids.map { id -> async { bounded { taggedVideos(id) } } }
                // The local index (TgIndex): videos Telegram's search does not find by their words.
                val byIndex = async { bounded { fromIndex(title, series, s, e) } }
                val inOwn = async {
                    if (!series) emptyList() else bounded {
                        TdClient.allChatIds().map { it to chatTitle(it) }.filter { (_, name) -> title.known.isOwnChannel(name) }.take(3).toMap(own)
                        // Its own scope: when the time is up these stop too, and nothing holds the other searches back.
                        coroutineScope {
                            own.keys.toList().flatMap { chat -> TgNames.inChannel(s ?: 0, e ?: 0).map { q -> async { runCatching { searchChat(chat, q) }.getOrDefault(emptyList()) } } }
                                .awaitAll().flatten()
                        }
                    }
                }
                (inOwn.await() + byIndex.await() + exact.awaitAll().flatten() + byName.awaitAll().flatten()) to byTag.awaitAll().flatten()
            }
        } ?: (emptyList<JsonObject>() to emptyList())

        val seen = HashSet<String>()
        val pinned = tagged.mapNotNull { candidate(it, minSize = 0) }.filter { c -> seen.add(c.uniqueId) }
        val matched = found
            .mapNotNull { message -> candidate(message) }
            .filter { c -> seen.add(c.uniqueId) }
            .filter { c -> (matches(c.text, title, series, s, e) || own[c.chatId]?.let { TgEpisodes.matchesInChannel(normalize(it), normalize(c.text), s ?: 0, e ?: 0) } == true) && (series || longEnough(c.seconds, title.minutes)) }
            .sortedWith(compareByDescending<Candidate> { it.qualityValue }.thenByDescending { it.size })
        return (pinned + matched).take(MAX_RESULTS).mapIndexed { i, c -> toStream(c, tagged = i < pinned.size) }
    }

    private fun parentOf(videoId: String): String = videoId.split(':').let { if (it[0] == "tmdb") it.take(2).joinToString(":") else it[0] }

    /** One search of the several: given up before the whole budget ends, so a slow one never throws away what the others found. */
    private suspend fun bounded(search: suspend () -> List<JsonObject>): List<JsonObject> =
        withTimeoutOrNull(SEARCH_BUDGET_MS - 2_000L) { runCatching { search() }.getOrDefault(emptyList()) } ?: emptyList()

    /** Videos a "/tag <id>" reply points to (the reply's text names exactly [id]). */
    private suspend fun taggedVideos(id: String): List<JsonObject> {
        val replies = TdClient.request(buildJsonObject {
            put("@type", "searchMessages")
            put("chat_list", kotlinx.serialization.json.JsonNull)
            put("query", id.substringBefore(':').let { if (it == "tmdb") id.split(':').take(2).joinToString(":") else it })
            put("offset", "")
            put("limit", 100)
            put("filter", JsonNull)
            put("chat_type_filter", JsonNull)
            put("min_date", 0)
            put("max_date", 0)
        }, timeoutMs = SEARCH_BUDGET_MS)["messages"]?.jsonArray.orEmpty()
        val want = Regex("(?:^|\\s)/tag\\s+" + Regex.escape(id) + "(?![:0-9])", RegexOption.IGNORE_CASE)
        return replies.mapNotNull { m ->
            val msg = m.jsonObject
            val text = msg["content"]?.jsonObject?.get("text")?.jsonObject?.get("text").str().orEmpty()
            if (!want.containsMatchIn(text)) return@mapNotNull null
            val reply = msg["reply_to"]?.jsonObject ?: return@mapNotNull null
            val chat = reply["chat_id"].str()?.toLongOrNull()?.takeIf { it != 0L } ?: msg["chat_id"].str()?.toLongOrNull() ?: return@mapNotNull null
            val target = reply["message_id"].str()?.toLongOrNull() ?: return@mapNotNull null
            runCatching { TdClient.request(buildJsonObject { put("@type", "getMessage"); put("chat_id", chat); put("message_id", target) }) }.getOrNull()
        }
    }

    /** The index's videos that are this movie or episode, read back as messages (deleted ones drop out). */
    private suspend fun fromIndex(title: TitleNames, series: Boolean, season: Int?, episode: Int?): List<JsonObject> = coroutineScope {
        TgIndex.find(title.known.full, limit = 60) { text -> matches(text, title, series, season, episode) }
            .map { entry ->
                async {
                    runCatching {
                        TdClient.request(buildJsonObject { put("@type", "getMessage"); put("chat_id", entry.chatId); put("message_id", entry.messageId) }, timeoutMs = 8_000)
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
    }

    /** One chat's messages for [query]; the first hundred. */
    private suspend fun searchChat(chatId: Long, query: String): List<JsonObject> = TdClient.request(buildJsonObject {
        put("@type", "searchChatMessages")
        put("chat_id", chatId)
        put("query", query)
        put("from_message_id", 0)
        put("offset", 0)
        put("limit", 100)
        put("filter", JsonNull)
    }, timeoutMs = SEARCH_BUDGET_MS)["messages"]?.jsonArray.orEmpty().map { it.jsonObject }

    private suspend fun searchAll(query: String, filter: String?, pages: Int): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var offset = ""
        repeat(pages) {
            val answer = TdClient.request(buildJsonObject {
                put("@type", "searchMessages")
                put("chat_list", kotlinx.serialization.json.JsonNull)
                put("query", query)
                put("offset", offset)
                put("limit", 100)
                put("filter", if (filter == null) JsonNull else buildJsonObject { put("@type", filter) })
                put("chat_type_filter", JsonNull)
                put("min_date", 0)
                put("max_date", 0)
            }, timeoutMs = SEARCH_BUDGET_MS)
            answer["messages"]?.jsonArray?.forEach { out += it.jsonObject }
            offset = answer["next_offset"].str().orEmpty()
            if (offset.isEmpty()) return out
        }
        return out
    }

    // ------------------------------------------------------------------ what a message holds

    private class Candidate(
        val chatId: Long,
        val messageId: Long,
        val fileId: Int,
        val uniqueId: String,
        val fileName: String,
        val text: String,
        val size: Long,
        val quality: String?,
        val qualityValue: Int,
        val seconds: Int,
    )

    private fun candidate(message: JsonObject, minSize: Long = MIN_SIZE_BYTES): Candidate? {
        val content = message["content"]?.jsonObject ?: return null
        val chatId = message["chat_id"].str()?.toLongOrNull() ?: return null
        val caption = content["caption"]?.jsonObject?.get("text").str().orEmpty()
        val media: JsonObject
        val file: JsonObject
        var height = 0
        var seconds = 0
        when (content.type()) {
            "messageVideo" -> {
                media = content["video"]?.jsonObject ?: return null
                file = media["video"]?.jsonObject ?: return null
                height = media["height"].str()?.toIntOrNull() ?: 0
                seconds = media["duration"].str()?.toIntOrNull() ?: 0
            }
            "messageDocument" -> {
                media = content["document"]?.jsonObject ?: return null
                file = media["document"]?.jsonObject ?: return null
                val mime = media["mime_type"].str().orEmpty()
                val ext = media["file_name"].str().orEmpty().substringAfterLast('.', "").lowercase()
                if (!mime.startsWith("video/") && ext !in VIDEO_EXTENSIONS) return null
            }
            else -> return null
        }
        val fileName = media["file_name"].str().orEmpty()
        val fileId = file["id"].str()?.toIntOrNull() ?: return null
        val size = file["size"].str()?.toLongOrNull()?.takeIf { it > 0 } ?: file["expected_size"].str()?.toLongOrNull() ?: 0L
        if (size in 1 until minSize) return null // trailers, clips and samples
        val uniqueId = file["remote"]?.jsonObject?.get("unique_id").str().orEmpty().ifEmpty { "$chatId:$fileId" }
        val text = "$fileName\n$caption"
        val (quality, value) = qualityOf(text, height)
        val messageId = message["id"].str()?.toLongOrNull() ?: 0L
        return Candidate(chatId, messageId, fileId, uniqueId, fileName, text, size, quality, value, seconds)
    }

    private suspend fun toStream(c: Candidate, tagged: Boolean): StreamItem {
        val chat = chatTitle(c.chatId)
        val name = c.fileName.ifBlank { c.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(80) }
        return StreamItem(
            name = listOfNotNull(if (tagged) "📌 $SOURCE_NAME" else SOURCE_NAME, c.quality).joinToString(" "),
            description = listOf(TgMarks.of(c.fileName, c.text.substringAfter('\n', "")), name, chat).filter { it.isNotBlank() }.joinToString("\n"),
            url = TgStreamServer.urlFor(c.fileId, c.fileName.ifBlank { "video.mp4" }, c.chatId, c.messageId),
            sourceName = SOURCE_NAME,
            addonName = SOURCE_NAME,
            addonId = ADDON_ID,
            behaviorHints = StreamBehaviorHints(
                bingeGroup = "asafnuvio-telegram-${c.quality ?: "sd"}",
                videoSize = c.size.takeIf { it > 0 },
                // The site's mark for a Telegram play (src/tele.ts TELE_HASH_MARK): its AI translation row never starts by itself.
                videoHash = "asafnuvio-telegram",
                filename = c.fileName.ifBlank { null },
            ),
        )
    }

    private suspend fun chatTitle(chatId: Long): String {
        synchronized(lock) { chatTitles[chatId] }?.let { return it }
        val title = runCatching {
            TdClient.request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) })["title"].str().orEmpty()
        }.getOrDefault("")
        synchronized(lock) { chatTitles[chatId] = title }
        return title
    }

    // ------------------------------------------------------------------ the title's names

    private class TitleNames(val names: List<String>, val year: Int?, val tmdbId: Int? = null, val minutes: Int? = null, others: List<String> = emptyList()) {
        val queries: List<String> = TgNames.queries(names)
        val known = TgNames.Known(names, year, others)
    }

    private suspend fun titleNames(type: String, videoId: String): TitleNames? {
        val parentId = parentOf(videoId)
        val key = "$type:$parentId"
        synchronized(lock) { names[key] }?.let { return it }
        val meta = MetaDetailsRepository.peek(type, parentId)
        val collected = LinkedHashSet<String>()
        var minutes: Int? = null
        var year: Int? = meta?.releaseInfo?.let { YEAR.find(it)?.value?.toIntOrNull() }
        val tmdbId = runCatching { TmdbService.ensureTmdbId(videoId, type, meta?.imdbId) }.getOrNull()?.toIntOrNull()
        if (tmdbId != null) {
            val apiKey = TmdbSettingsRepository.effectiveApiKey()
            val path = if (type == "movie") "movie/$tmdbId" else "tv/$tmdbId"
            // The name a title got in Israel, when TMDB keeps it only among the other names.
            val local = runCatching {
                val all = json.parseToJsonElement(httpGetText(buildTmdbUrl("$path/alternative_titles", apiKey, emptyMap()))).jsonObject
                (all["titles"] ?: all["results"])?.jsonArray.orEmpty().map { it.jsonObject }
                    .filter { it["iso_3166_1"].str() == "IL" }.mapNotNull { it["title"].str() }.filter { HEBREW.containsMatchIn(it) }
            }.getOrDefault(emptyList())
            for (language in listOf("he-IL", "en-US")) {
                val details = runCatching {
                    json.parseToJsonElement(httpGetText(buildTmdbUrl(path, apiKey, mapOf("language" to language)))).jsonObject
                }.getOrNull() ?: continue
                (details["title"].str() ?: details["name"].str())?.let(collected::add)
                if (language == "en-US") (details["original_title"].str() ?: details["original_name"].str())?.let(collected::add)
                minutes = minutes ?: details["runtime"].str()?.toIntOrNull()?.takeIf { it > 0 }
                year = year ?: (details["release_date"].str() ?: details["first_air_date"].str())?.take(4)?.toIntOrNull()
            }
            collected += local.take(2)
        }
        meta?.name?.let(collected::add)
        val usable = collected.map { it.trim() }.filter { it.length >= 2 && (HEBREW.containsMatchIn(it) || LATIN.containsMatchIn(it)) }
        if (usable.isEmpty()) return null
        // Other titles whose name holds this one's ("Law & Order: Special Victims Unit"): their videos are not this title's.
        val others = if (tmdbId == null) emptyList() else withTimeoutOrNull(4_000L) {
            listOfNotNull(usable.firstOrNull(HEBREW::containsMatchIn)?.to("he-IL"), usable.firstOrNull { !HEBREW.containsMatchIn(it) }?.to("en-US")).flatMap { (name, language) ->
                runCatching {
                    val url = buildTmdbUrl(if (type == "movie") "search/movie" else "search/tv", TmdbSettingsRepository.effectiveApiKey(), mapOf("query" to name, "language" to language))
                    json.parseToJsonElement(httpGetText(url)).jsonObject["results"]?.jsonArray.orEmpty().map { it.jsonObject }
                        .filter { it["id"].str() != tmdbId.toString() }.mapNotNull { it["title"].str() ?: it["name"].str() }
                }.getOrDefault(emptyList())
            }
        }.orEmpty()
        val found = TitleNames(usable.distinctBy(::normalize), year, tmdbId, minutes, others)
        synchronized(lock) {
            names[key] = found
            if (names.size > 64) names.remove(names.keys.first())
        }
        return found
    }

    // ------------------------------------------------------------------ is it this movie / episode?

    private fun matches(rawText: String, title: TitleNames, series: Boolean, season: Int?, episode: Int?): Boolean {
        val text = " ${normalize(rawText)} "
        if (!title.known.isIn(rawText, series)) return false
        if (series) return TgEpisodes.matches(text, season ?: return false, episode ?: return false)
        if (TgEpisodes.isEpisode(text)) return false
        val year = title.year ?: return true
        val years = YEAR.findAll(text).mapNotNull { it.value.toIntOrNull() }.filter { it in 1920..2100 }.toList()
        return years.isEmpty() || years.any { kotlin.math.abs(it - year) <= 1 }
    }

    private fun qualityOf(text: String, height: Int): Pair<String?, Int> {
        val t = text.lowercase()
        return when {
            height >= 1800 || "2160p" in t || Regex("""(?<![a-z0-9])4k(?![a-z0-9])""").containsMatchIn(t) -> "4K" to 2160
            height >= 1000 || "1080p" in t -> "1080p" to 1080
            height >= 700 || "720p" in t -> "720p" to 720
            height >= 460 || "480p" in t -> "480p" to 480
            else -> null to -1
        }
    }

    /**
     * A film is not a video of under 40 minutes (Asaf, 2026-12-25): trailers, reviews and chat clips that only name
     * it came first as "4K". A length Telegram does not tell (0) passes, and so does a short film's own length.
     */
    internal fun longEnough(seconds: Int, filmMinutes: Int?): Boolean {
        if (seconds <= 0) return true
        val fewest = if (filmMinutes != null && filmMinutes in 1..49) filmMinutes / 2 else 40
        return seconds >= fewest * 60
    }

    internal fun normalize(s: String): String =
        NIQQUD.replace(s.lowercase(), "")
            .replace(SEPARATORS, " ")
            .trim()
}
