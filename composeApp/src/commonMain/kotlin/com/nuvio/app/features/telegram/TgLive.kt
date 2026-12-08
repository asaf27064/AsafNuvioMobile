package com.nuvio.app.features.telegram

import com.nuvio.app.features.addons.httpPostJson
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * AsafNuvio: live broadcasts of the viewer's Telegram channels and groups (the same design as AsafNuvio TV). A
 * broadcast (a group call that streams, or a video chat) is read the way Telegram's own apps read it as a listener:
 * getGroupCallStreams says where the stream is now, getGroupCallStreamSegment gives one segment (1000/2^scale ms).
 * Each segment is Telegram's header (tgcalls VideoStreamingPart: signature 0xa12e810d, the container's name, an active
 * mask, events) followed by a whole file in that container. [TgStreamServer] serves them as a live HLS list.
 *
 * What a channel's broadcast really holds is only seen live, so the app tells the site (anonymously: container name,
 * sizes, errors; no chat, no user) the first time it plays one.
 */
object TgLive {
    const val WINDOW = 5
    private const val SITE = "https://asafnuvio.asaf27064.workers.dev"

    data class LiveChat(val chatId: Long, val title: String, val groupCallId: Int, val rtmp: Boolean)
    data class Stream(val channel: Int, val scale: Int, val endMs: Long)

    private val lock = SynchronizedObject()
    private val containers = mutableMapOf<Int, String>()
    private val reported = mutableSetOf<String>()
    private val joined = mutableSetOf<Int>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun container(groupCallId: Int): String? = synchronized(lock) { containers[groupCallId] }

    /** The viewer's chats that are broadcasting right now. */
    suspend fun liveNow(): List<LiveChat> {
        val ids = TdClient.allChatIds()
        return ids.mapNotNull { chatId -> liveChat(chatId) }
    }

    /** The chat's broadcast, when it has one going now. */
    suspend fun liveChat(chatId: Long): LiveChat? {
        val chat = runCatching { TdClient.request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) }) }.getOrNull() ?: return null
        val gc = chat["video_chat"]?.jsonObject?.get("group_call_id").str()?.toIntOrNull() ?: 0
        if (gc == 0) return null
        val call = runCatching { TdClient.request(buildJsonObject { put("@type", "getGroupCall"); put("group_call_id", gc) }) }.getOrNull() ?: return null
        if (call["is_active"].str() != "true") return null
        return LiveChat(chatId, chat["title"].str().orEmpty().ifBlank { "Telegram" }, gc, call["is_rtmp_stream"].str() == "true")
    }

    /** Where the call's stream is now; joins as a listener once if Telegram asks for it. */
    suspend fun stream(groupCallId: Int): Stream? {
        suspend fun ask(): List<Stream> = TdClient.request(buildJsonObject { put("@type", "getGroupCallStreams"); put("group_call_id", groupCallId) })["streams"]
            ?.jsonArray?.mapNotNull { s ->
                val o = s.jsonObject
                Stream(o["channel_id"].str()?.toIntOrNull() ?: return@mapNotNull null, o["scale"].str()?.toIntOrNull() ?: 0, o["time_offset"].str()?.toLongOrNull() ?: return@mapNotNull null)
            }.orEmpty()
        val first = runCatching { ask() }
        val streams = first.getOrNull() ?: run {
            report("streams_error", mapOf("error" to (first.exceptionOrNull()?.message ?: "?")))
            if (!synchronized(lock) { joined.add(groupCallId) }) return null
            val join = runCatching {
                TdClient.request(buildJsonObject {
                    put("@type", "joinVideoChat"); put("group_call_id", groupCallId)
                    put("join_parameters", buildJsonObject {
                        val ssrc = kotlin.random.Random.nextInt(100_000, 900_000)
                        put("@type", "groupCallJoinParameters"); put("audio_source_id", ssrc)
                        put("payload", joinPayload(ssrc))
                        put("is_muted", true); put("is_my_video_enabled", false)
                    })
                    put("invite_hash", "")
                })
            }
            report("join", mapOf("ok" to join.isSuccess.toString(), "error" to (join.exceptionOrNull()?.message ?: ""),
                "stream" to (join.getOrNull()?.get("text").str()?.contains("\"stream\":true") == true).toString()))
            runCatching { ask() }.getOrNull() ?: return null
        }
        if (streams.isNotEmpty()) report("streams", mapOf("count" to streams.size.toString(), "channels" to streams.joinToString(",") { "${it.channel}/${it.scale}" }))
        return streams.firstOrNull()
    }

    /**
     * A listener's join: Telegram wants a WebRTC-shaped payload whose ssrc is the audio source id. The old empty one
     * (ssrc 0) was refused as GROUPCALL_SSRC_DUPLICATE_MUCH (2026-12-06, a user's channel broadcast). A stream-only
     * listener never opens the connection, so random credentials are enough to be let in.
     */
    private fun joinPayload(ssrc: Int): String {
        val abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        fun word(n: Int) = (1..n).map { abc[kotlin.random.Random.nextInt(abc.length)] }.joinToString("")
        val fp = (1..32).joinToString(":") { kotlin.random.Random.nextInt(256).toString(16).padStart(2, '0').uppercase() }
        return "{\"ufrag\":\"${word(4)}\",\"pwd\":\"${word(24)}\",\"fingerprints\":[{\"hash\":\"sha-256\",\"setup\":\"active\",\"fingerprint\":\"$fp\"}],\"ssrc\":$ssrc}"
    }

    /** One segment, Telegram's header taken off: the container's name and the file. */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun segment(groupCallId: Int, channel: Int, scale: Int, offsetMs: Long): Pair<String, ByteArray>? {
        val data = runCatching {
            TdClient.request(buildJsonObject {
                put("@type", "getGroupCallStreamSegment"); put("group_call_id", groupCallId); put("time_offset", offsetMs)
                put("scale", scale); put("channel_id", channel)
                put("video_quality", buildJsonObject { put("@type", "groupCallVideoQualityFull") })
            }, timeoutMs = 15_000)
        }.getOrElse { report("segment_error", mapOf("error" to (it.message ?: "?"))); return null }
        val raw = data["data"].str()?.let { runCatching { Base64.Default.decode(it) }.getOrNull() } ?: return null
        val parsed = strip(raw)
        if (parsed == null) {
            report("header_unknown", mapOf("size" to raw.size.toString(), "head" to raw.take(16).joinToString("") { hex(it) }))
            return "raw" to raw
        }
        synchronized(lock) { containers[groupCallId] = parsed.first }
        report("segment", mapOf("container" to parsed.first, "size" to parsed.second.size.toString(),
            "head" to parsed.second.take(12).joinToString("") { hex(it) }, "boxes" to boxes(parsed.second)))
        return parsed
    }

    /** tgcalls consumeVideoStreamInfo, every event read (little-endian). */
    internal fun strip(data: ByteArray): Pair<String, ByteArray>? {
        var p = 0
        fun int(): Int? {
            if (data.size - p < 4) return null
            val v = (data[p].toInt() and 0xff) or ((data[p + 1].toInt() and 0xff) shl 8) or
                ((data[p + 2].toInt() and 0xff) shl 16) or ((data[p + 3].toInt() and 0xff) shl 24)
            p += 4
            return v
        }
        fun str(): String? {
            if (data.size - p < 1) return null
            val first = data[p++].toInt() and 0xff
            val len: Int
            val pad: Int
            if (first == 254) {
                if (data.size - p < 3) return null
                len = (data[p].toInt() and 0xff) or ((data[p + 1].toInt() and 0xff) shl 8) or ((data[p + 2].toInt() and 0xff) shl 16)
                p += 3
                pad = (4 - len % 4) % 4
            } else {
                len = first
                pad = (4 - (len + 1) % 4) % 4
            }
            if (data.size - p < len + pad) return null
            val text = data.copyOfRange(p, p + len).decodeToString()
            p += len + pad
            return text
        }
        if (int() != 0xa12e810d.toInt()) return null
        val container = str() ?: return null
        int() ?: return null // active mask
        val events = int() ?: return null
        repeat(events.coerceIn(0, 64)) { int() ?: return null; str() ?: return null; int() ?: return null; int() ?: return null }
        return container to data.copyOfRange(p, data.size)
    }

    /** The file's top-level MP4 boxes and those inside moov/moof/traf (whether it is fragmented, where time starts). */
    private fun boxes(d: ByteArray): String {
        fun u32(p: Int): Long = ((d[p].toLong() and 0xff) shl 24) or ((d[p + 1].toLong() and 0xff) shl 16) or
            ((d[p + 2].toLong() and 0xff) shl 8) or (d[p + 3].toLong() and 0xff)
        fun walk(from: Int, to: Int, depth: Int): String {
            val out = mutableListOf<String>()
            var p = from
            while (p + 8 <= to && out.size < 12) {
                val size = u32(p)
                val type = (0 until 4).map { d[p + 4 + it].toInt().toChar() }.joinToString("")
                val end = if (size < 8) to else minOf(to.toLong(), p + size).toInt()
                out += when {
                    (type == "moov" || type == "moof" || type == "traf") && depth < 3 -> "$type(${walk(p + 8, end, depth + 1)})"
                    type == "tfdt" && p + 16 <= end -> "tfdt=" + (if (d[p + 8].toInt() == 1 && p + 20 <= end) (u32(p + 12) shl 32) or u32(p + 16) else u32(p + 12))
                    else -> type
                }
                if (size < 8) break
                p = end
            }
            return out.joinToString(",")
        }
        return runCatching { walk(0, d.size, 0) }.getOrDefault("?").take(280)
    }

    private fun hex(b: Byte): String = (b.toInt() and 0xff).toString(16).padStart(2, '0')

    /** Anonymous, once per kind and value: what a broadcast looks like (container, sizes, errors). */
    fun report(kind: String, info: Map<String, String>) {
        val key = kind + info.entries.joinToString { "${it.key}=${it.value.take(40)}" }
        val fresh = synchronized(lock) { reported.size < 50 && reported.add(key) }
        if (!fresh) return
        val body = buildJsonObject {
            put("kind", "tglive.$kind")
            put("info", JsonObject(info.mapValues { JsonPrimitive(it.value.take(300)) }))
        }.toString()
        scope.launch { runCatching { httpPostJson("$SITE/api/app/diag", body) } }
    }
}
