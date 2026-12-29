package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A title's English and original names (files are named by them, the screen shows the Hebrew one), for [SiblingTitle]. */
internal object KnownTitles {
    private const val KEPT = 64
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = SynchronizedObject()
    private val names = LinkedHashMap<String, Set<String>>()

    private val _current = MutableStateFlow<Set<String>>(emptySet())
    /** The names of the title whose sources are on the screen. */
    val current: StateFlow<Set<String>> = _current.asStateFlow()
    private var opening: Job? = null

    /** The sources of this title are being opened. */
    fun open(type: String, id: String) {
        opening?.cancel()
        _current.value = synchronized(lock) { names[keyOf(type, id)] }.orEmpty()
        if (_current.value.isEmpty()) opening = scope.launch { load(type, id).let { if (isActive) _current.value = it } }
    }

    /** What is known now; asked for in the background when nothing is. */
    fun peek(type: String, id: String): Set<String> {
        synchronized(lock) { names[keyOf(type, id)] }?.let { return it }
        scope.launch { load(type, id) }
        return emptySet()
    }

    suspend fun load(type: String, id: String): Set<String> {
        val key = keyOf(type, id)
        synchronized(lock) { names[key] }?.let { return it }
        val title = parentOf(id)
        if (!title.startsWith("tt") && !title.startsWith("tmdb:")) return emptySet()
        val meta = MetaDetailsRepository.peek(type, title)
        val movie = type == "movie"
        val found = try {
            val tmdbId = TmdbService.ensureTmdbId(id, type, meta?.imdbId)?.toIntOrNull() ?: return emptySet()
            parse(httpGetText(buildTmdbUrl(
                (if (movie) "movie/" else "tv/") + tmdbId,
                TmdbSettingsRepository.effectiveApiKey(),
                mapOf("language" to "en-US", "append_to_response" to "alternative_titles"),
            )))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return emptySet() // Asked again the next time.
        }
        val all = found + listOfNotNull(meta?.name)
        synchronized(lock) {
            names[key] = all
            if (names.size > KEPT) names.remove(names.keys.first())
        }
        return all
    }

    internal fun parse(answer: String): Set<String> {
        val details = json.parseToJsonElement(answer).jsonObject
        val other = details["alternative_titles"] as? JsonObject
        val others = ((other?.get("titles") ?: other?.get("results")) as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            // TMDB keeps "The Wonderfully Weird World of Gumball", a show of its own, as "season 7" of "The Amazing World of Gumball".
            .filterNot { it.text("type").orEmpty().contains("season", ignoreCase = true) }
            .mapNotNull { it.text("title") }
        return (listOf("title", "name", "original_title", "original_name").mapNotNull { details.text(it) } + others).toSet()
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun keyOf(type: String, id: String) = "$type:${parentOf(id)}"

    private fun parentOf(id: String): String = id.split(':').let { if (it[0] == "tmdb") it.take(2).joinToString(":") else it[0] }
}
