package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import com.nuvio.app.features.servers.ServerStorage
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock

/**
 * AsafNuvio: plays a Telegram file in the ordinary player (the same design as AsafNuvio TV).
 *
 * A small HTTP server on 127.0.0.1 answers Range requests from TDLib: it asks TDLib to download from the requested
 * byte (top priority, to the end of the file, so it reads ahead by itself) and hands bytes to the player as soon as
 * they are on disk. A seek opens a new request and moves TDLib's download there. Only this app can use it: every
 * address carries a random key kept on this device.
 */
object TgStreamServer {
    private val log = Logger.withTag("AsafNuvioTgStream")
    private const val PREFERRED_PORT = 47913
    private const val CHUNK = 512 * 1024
    private const val IDLE_CANCEL_MS = 30_000L
    private const val IDLE_TIDY_MS = 20 * 60_000L
    private const val WAIT_STEP_MS = 400L
    private const val STALL_LIMIT_MS = 60_000L
    private const val KEY_STORAGE = "asafnuvio.telegram.stream_key"

    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var port = 0
    private var key = ""
    private val readers = mutableMapOf<Int, Int>()
    private val idleCancels = mutableMapOf<Int, Job>()
    private val ticks = mutableMapOf<Int, MutableStateFlow<Long>>()
    /** The newest reader of each file: an older one that is still waiting for bytes leaves (see [pump]). */
    private val generations = mutableMapOf<Int, Int>()
    @Volatile private var lastTidy = 0L
    private var idleTidy: Job? = null
    @Volatile private var lastRead = 0L
    @Volatile private var lastFileId = 0
    /** The readers of each file that are still open (see [pump]). */
    private val liveReaders = mutableMapOf<Int, MutableSet<Int>>()

    /** Wakes readers waiting for bytes when TDLib reports progress. */
    internal fun onFileUpdate(file: JsonObject) {
        val id = file["id"].str()?.toIntOrNull() ?: return
        synchronized(lock) { ticks[id] }?.let { it.value = it.value + 1 }
    }

    /** The player's address for a Telegram file. */
    fun urlFor(fileId: Int, fileName: String, chatId: Long = 0, messageId: Long = 0): String =
        "http://127.0.0.1:${ensureStarted()}/tg/$key/$fileId/${encode(fileName.ifBlank { "video.mp4" })}" +
            if (chatId != 0L && messageId != 0L) "?c=$chatId&m=$messageId" else ""

    /**
     * The file's id now (2026-12-12): an address saved for Continue watching can hold an id from an earlier Telegram
     * session, which TDLib no longer knows (a film on a TV box would not start after a resume). With the chat and the
     * message in the address, the message is read again for its file.
     */
    private suspend fun currentFileId(fileId: Int, chatId: Long?, messageId: Long?): Int {
        if (chatId == null || messageId == null || chatId == 0L || messageId == 0L) return fileId
        val message = runCatching {
            TdClient.request(buildJsonObject { put("@type", "getMessage"); put("chat_id", chatId); put("message_id", messageId) })
        }.getOrNull() ?: return fileId
        val content = message["content"]?.jsonObject ?: return fileId
        val file = when (content["@type"].str()) {
            "messageVideo" -> content["video"]?.jsonObject?.get("video")?.jsonObject
            "messageDocument" -> content["document"]?.jsonObject?.get("document")?.jsonObject
            else -> null
        }
        return file?.get("id").str()?.toIntOrNull() ?: fileId
    }

    /** A video's cover image (its Telegram thumbnail). */
    fun thumbUrlFor(fileId: Int): String = "http://127.0.0.1:${ensureStarted()}/tg/$key/thumb/$fileId.jpg"

    /** A live broadcast (a group call's stream) as a live HLS list, see [TgLive]. */
    fun liveUrlFor(groupCallId: Int): String = "http://127.0.0.1:${ensureStarted()}/tg/$key/live/$groupCallId/index.m3u8"

    private fun ensureStarted(): Int {
        synchronized(lock) {
            if (server != null) return port
            if (key.isEmpty()) {
                key = runCatching { ServerStorage.read(KEY_STORAGE) }.getOrNull()?.takeIf { it.length >= 16 }
                    ?: Random.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                        .also { runCatching { ServerStorage.write(KEY_STORAGE, it) } }
            }
            val selector = SelectorManager(Dispatchers.IO)
            // A steady port keeps addresses saved for resuming valid after the app restarts.
            val bound = runBlocking {
                runCatching { aSocket(selector).tcp().bind("127.0.0.1", PREFERRED_PORT) }
                    .getOrElse { aSocket(selector).tcp().bind("127.0.0.1", 0) }
            }
            server = bound
            port = (bound.localAddress as? InetSocketAddress)?.port ?: PREFERRED_PORT
            scope.launch {
                while (true) {
                    val client = try { bound.accept() } catch (e: CancellationException) { throw e } catch (_: Throwable) { break }
                    scope.launch { handle(client) }
                }
                // The listening socket failed: the next address asked for opens a new one.
                synchronized(lock) { if (server === bound) server = null }
            }
            return port
        }
    }

    private suspend fun handle(client: Socket) {
        val input = client.openReadChannel()
        val out = client.openWriteChannel(autoFlush = false)
        try {
            val requestLine = input.readUTF8Line(8192) ?: return
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = input.readUTF8Line(8192) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().substringBefore('?').split('/').filter { it.isNotEmpty() }
            when {
                method != "GET" && method != "HEAD" -> status(out, 405, "Method Not Allowed")
                path.size < 3 || path[0] != "tg" || path[1] != key -> status(out, 404, "Not Found")
                path[2] == "live" -> {
                    val gc = path.getOrNull(3)?.toIntOrNull()
                    when {
                        gc == null -> status(out, 404, "Not Found")
                        path.getOrNull(4) == "index.m3u8" -> serveLiveList(gc, out)
                        path.getOrNull(4) == "init.mp4" -> serveLiveInit(gc, out)
                        else -> serveLiveSegment(gc, path.getOrNull(4)?.toIntOrNull(), path.getOrNull(5)?.toIntOrNull(),
                            path.getOrNull(6)?.substringBefore('.')?.toLongOrNull(), path.getOrNull(6)?.substringAfter('.', "") == "m4s", out)
                    }
                }
                path[2] == "thumb" -> {
                    val thumbId = path.getOrNull(3)?.substringBefore('.')?.toIntOrNull()
                    if (thumbId == null) status(out, 404, "Not Found") else serveThumb(thumbId, method == "HEAD", out)
                }
                else -> {
                    val query = parts.getOrNull(1).orEmpty().substringAfter('?', "").split('&')
                        .mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
                    val savedId = path[2].toIntOrNull()
                    if (savedId == null) status(out, 404, "Not Found")
                    else serve(currentFileId(savedId, query["c"]?.toLongOrNull(), query["m"]?.toLongOrNull()),
                        path.getOrNull(3).orEmpty(), headers["range"], method == "HEAD", out, query["c"]?.toLongOrNull() ?: 0L)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Mostly the player closing the connection (a seek, or playback stopped).
            log.d { "stream ended: ${t::class.simpleName}" }
        } finally {
            runCatching { out.flushAndClose() }
            runCatching { client.close() }
        }
    }

    private suspend fun serve(fileId: Int, name: String, range: String?, headOnly: Boolean, out: ByteWriteChannel, chatId: Long = 0L) {
        val info = TdClient.request(buildJsonObject { put("@type", "getFile"); put("file_id", fileId) })
        val size = info.long("size").takeIf { it > 0 } ?: info.long("expected_size")
        if (size <= 0) return status(out, 404, "Not Found")

        var start = 0L
        var end = size - 1
        val ranged = range?.startsWith("bytes=") == true
        if (ranged) {
            val spec = range!!.removePrefix("bytes=").substringBefore(',').trim()
            val a = spec.substringBefore('-').trim()
            val b = spec.substringAfter('-', "").trim()
            if (a.isEmpty()) {
                start = (size - (b.toLongOrNull() ?: 0L)).coerceAtLeast(0)
            } else {
                start = a.toLongOrNull() ?: 0L
                b.toLongOrNull()?.let { end = minOf(it, size - 1) }
            }
            if (start >= size || start > end) {
                return write(out, "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            }
        }
        val length = end - start + 1
        val head = buildString {
            append(if (ranged) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(mimeOf(name)).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (ranged) append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        write(out, head)
        if (headOnly) return

        val onDisk = (info["local"]?.jsonObject?.get("downloaded_size").str()?.toLongOrNull() ?: 0L) > 0L
        beginReading(fileId, chatId, onDisk)
        try {
            pump(fileId, start, end, out)
        } finally {
            endReading(fileId)
        }
    }

    private suspend fun pump(fileId: Int, start: Long, end: Long, out: ByteWriteChannel) {
        val tick = synchronized(lock) { ticks.getOrPut(fileId) { MutableStateFlow(0L) } }
        val gen = synchronized(lock) {
            ((generations[fileId] ?: 0) + 1).also { generations[fileId] = it; liveReaders.getOrPut(fileId) { mutableSetOf() }.add(it) }
        }
        var file = download(fileId, start)
        var pos = start
        var reader: TgFileReader? = null
        val buffer = ByteArray(CHUNK)
        // Real time (2026-12-21): progress ticks wake the wait early, so counting wake-ups ended a "60 s" wait in far less.
        var waitingSince: kotlin.time.TimeSource.Monotonic.ValueTimeMark? = null
        var lastAsk: kotlin.time.TimeSource.Monotonic.ValueTimeMark? = null
        suspend fun waitForBytes(askAgain: Boolean) {
            val since = waitingSince ?: kotlin.time.TimeSource.Monotonic.markNow().also { waitingSince = it; lastAsk = it }
            if (since.elapsedNow().inWholeMilliseconds >= STALL_LIMIT_MS) throw IllegalStateException("Telegram download stalled")
            // TDLib may have moved to another reader's offset or stopped: ask again for ours.
            if (askAgain && (lastAsk?.elapsedNow()?.inWholeMilliseconds ?: 0L) >= 4_000L) {
                file = download(fileId, pos); lastAsk = kotlin.time.TimeSource.Monotonic.markNow()
            }
            val seen = tick.value
            withTimeoutOrNull(WAIT_STEP_MS) { tick.first { it != seen } }
        }
        suspend fun fileAgain() { file = TdClient.request(buildJsonObject { put("@type", "getFile"); put("file_id", fileId) }) }
        try {
            while (pos <= end) {
                val ready = TdClient.request(buildJsonObject {
                    put("@type", "getFileDownloadedPrefixSize"); put("file_id", fileId); put("offset", pos)
                }).long("size")
                if (ready <= 0) {
                    // A newer reader that is still open (the player seeked and opened another connection): this one's
                    // player is gone, and asking TDLib for this offset again would pull the download away from it
                    // (2026-12-09). One that already closed (a short probe) does not count.
                    if (synchronized(lock) { liveReaders[fileId]?.any { it > gen } == true }) throw IllegalStateException("a newer reader took over")
                    waitForBytes(askAgain = true)
                    continue
                }
                var r = reader
                if (r == null) {
                    var path = file.localPath()
                    if (path.isEmpty()) { fileAgain(); path = file.localPath() }
                    r = if (path.isEmpty()) null else runCatching { TgFileReader(path) }.getOrNull()
                    if (r == null) { fileAgain(); waitForBytes(askAgain = false); continue }
                    reader = r
                }
                val want = minOf(ready, end - pos + 1, CHUNK.toLong()).toInt()
                val n = r.read(pos, buffer, want)
                if (n <= 0) {
                    // The open file is not the one TDLib is writing any more (moved, replaced, or never opened): open it again.
                    runCatching { r.close() }
                    reader = null
                    fileAgain()
                    waitForBytes(askAgain = false)
                    continue
                }
                waitingSince = null
                out.writeFully(buffer, 0, n)
                out.flush()
                pos += n
            }
        } finally {
            synchronized(lock) { liveReaders[fileId]?.remove(gen) }
            runCatching { reader?.close() }
        }
    }

    /** Starts (or moves) TDLib's download of [fileId] to [offset], to the end of the file. */
    private suspend fun download(fileId: Int, offset: Long): JsonObject = TdClient.request(buildJsonObject {
        put("@type", "downloadFile")
        put("file_id", fileId)
        put("priority", 32)
        put("offset", offset)
        put("limit", 0)
        put("synchronous", false)
    })

    /**
     * A new viewing (nothing read for [IDLE_TIDY_MS], say the app was closed before its idle tidy) tidies the cache,
     * sparing the chat of the film about to play, so that film cannot be the one removed.
     */
    private fun beginReading(fileId: Int, chatId: Long, onDisk: Boolean) {
        val now = Clock.System.now().toEpochMilliseconds()
        val tidy = synchronized(lock) {
            idleCancels.remove(fileId)?.cancel()
            idleTidy?.cancel(); idleTidy = null
            val newViewing = readers.values.all { it <= 0 } && now - lastRead > IDLE_TIDY_MS
            val newFile = fileId != lastFileId
            lastFileId = fileId
            lastRead = now
            readers[fileId] = (readers[fileId] ?: 0) + 1
            newViewing || newFile
        }
        // A new film (or a new viewing) tidies too, so back-to-back films do not fill the phone. The film about to play
        // is spared by its chat when part of it is already on disk; one not downloaded yet has nothing to lose.
        if (tidy) tidyCache(spareChat = if (onDisk) chatId else 0L)
    }

    /**
     * When nobody has read a file for a while (playback stopped), stop downloading it; once nothing at all has been
     * read for [IDLE_TIDY_MS], tidy the cache. Never while a film plays (2026-12-21): Telegram's cleanup removes any
     * file not written for an hour once the cache is over its limit, and a 4 GB film fully downloaded early on is
     * exactly that, so a seek after the first hour deleted the film under the player (seen on a TV box).
     */
    private fun endReading(fileId: Int) {
        synchronized(lock) {
            lastRead = Clock.System.now().toEpochMilliseconds()
            val left = ((readers[fileId] ?: 1) - 1).coerceAtLeast(0)
            readers[fileId] = left
            if (left > 0) return
            idleCancels[fileId] = scope.launch {
                delay(IDLE_CANCEL_MS)
                val idle = synchronized(lock) { (readers[fileId] ?: 0) == 0 }
                if (idle) {
                    TdClient.send(buildJsonObject { put("@type", "cancelDownloadFile"); put("file_id", fileId); put("only_if_pending", false) })
                    val allIdle = synchronized(lock) {
                        idleCancels.remove(fileId); ticks.remove(fileId)
                        readers.values.all { it <= 0 }
                    }
                    if (allIdle) synchronized(lock) {
                        idleTidy?.cancel()
                        idleTidy = scope.launch {
                            delay(IDLE_TIDY_MS)
                            // Checked again when it fires: a reader that began and ended meanwhile must not count as idle.
                            if (synchronized(lock) { readers.values.all { it <= 0 } } &&
                                Clock.System.now().toEpochMilliseconds() - lastRead >= IDLE_TIDY_MS) tidyCache()
                        }
                    }
                }
            }
        }
    }

    /** Keeps Telegram's video cache within a third of the free space (0.5 to 3 GB), oldest files first; only when idle. */
    private fun tidyCache(spareChat: Long = 0L) {
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - lastTidy < 10 * 60_000L) return
        lastTidy = now
        val free = runCatching { TgPlatform.freeCacheBytes() }.getOrDefault(0L)
        val limit = (free / 3).coerceIn(500L * 1024 * 1024, 3L * 1024 * 1024 * 1024)
        TdClient.send(buildJsonObject {
            put("@type", "optimizeStorage")
            put("size", limit)
            put("ttl", 3 * 24 * 3600)
            put("count", -1)
            put("immunity_delay", 3600)
            put("file_types", JsonArray(listOf(
                buildJsonObject { put("@type", "fileTypeVideo") },
                buildJsonObject { put("@type", "fileTypeDocument") },
            )))
            put("chat_ids", JsonArray(emptyList()))
            put("exclude_chat_ids", JsonArray(if (spareChat != 0L) listOf(kotlinx.serialization.json.JsonPrimitive(spareChat)) else emptyList()))
            put("return_deleted_file_statistics", false)
            put("chat_limit", 0)
        })
    }

    /** The last [TgLive.WINDOW] segments before where the broadcast is now, as a live HLS list. */
    private suspend fun serveLiveList(groupCallId: Int, out: ByteWriteChannel) {
        val stream = TgLive.stream(groupCallId) ?: return status(out, 404, "Not Found")
        val durMs = (1000L shr stream.scale.coerceIn(0, 6)).coerceAtLeast(1)
        val last = (stream.endMs / durMs) - 1 // the segment that ends where the stream is now
        val first = last - TgLive.WINDOW + 1
        // An ordinary MP4 per second (what channels' broadcasts send) is rewritten as fragmented MP4 behind one init
        // file (Mp4Frag); anything else is listed as it comes.
        val fragmented = liveInit(groupCallId, stream, first * durMs) != null
        val ext = if (fragmented) "m4s" else if (TgLive.container(groupCallId) == "mp4") "mp4" else "ts"
        val seconds = "${durMs / 1000}.${(durMs % 1000).toString().padStart(3, '0')}"
        val list = buildString {
            append(if (fragmented) "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-MAP:URI=\"init.mp4\"\n" else "#EXTM3U\n#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:").append(((durMs + 999) / 1000).coerceAtLeast(1)).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:").append(first).append('\n')
            for (i in first..last) {
                append("#EXTINF:").append(seconds).append(",\n")
                append(stream.channel).append('/').append(stream.scale).append('/').append(i * durMs).append('.').append(ext).append('\n')
            }
        }
        val bytes = list.encodeToByteArray()
        write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n")
        out.writeFully(bytes, 0, bytes.size)
    }

    /** The init file of a broadcast, made once from one of its seconds (the tracks and codecs do not change). */
    private val liveInits = mutableMapOf<Int, ByteArray>()

    private suspend fun liveInit(groupCallId: Int, stream: TgLive.Stream, offsetMs: Long): ByteArray? {
        synchronized(lock) { liveInits[groupCallId] }?.let { return it }
        val seg = TgLive.segment(groupCallId, stream.channel, stream.scale, offsetMs) ?: return null
        if (seg.first != "mp4" && seg.first != "mov") return null
        val movie = Mp4Frag.parse(seg.second) ?: return null
        return Mp4Frag.init(movie).also { synchronized(lock) { liveInits[groupCallId] = it } }
    }

    private suspend fun serveLiveInit(groupCallId: Int, out: ByteWriteChannel) {
        val init = synchronized(lock) { liveInits[groupCallId] } ?: return status(out, 404, "Not Found")
        write(out, "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${init.size}\r\nCache-Control: max-age=3600\r\nConnection: close\r\n\r\n")
        out.writeFully(init, 0, init.size)
    }

    private suspend fun serveLiveSegment(groupCallId: Int, channel: Int?, scale: Int?, offsetMs: Long?, fragmented: Boolean, out: ByteWriteChannel) {
        if (channel == null || scale == null || offsetMs == null) return status(out, 404, "Not Found")
        val got = TgLive.segment(groupCallId, channel, scale, offsetMs) ?: return status(out, 404, "Not Found")
        val seg = if (!fragmented) got else {
            val movie = Mp4Frag.parse(got.second) ?: return status(out, 404, "Not Found")
            val durMs = (1000L shr scale.coerceIn(0, 6)).coerceAtLeast(1)
            "fmp4" to Mp4Frag.fragment(got.second, movie, (offsetMs / durMs % Int.MAX_VALUE).toInt(), offsetMs)
        }
        val type = when (seg.first) { "mpegts" -> "video/mp2t"; "mp4", "mov", "fmp4" -> "video/mp4"; else -> "application/octet-stream" }
        write(out, "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${seg.second.size}\r\nCache-Control: max-age=60\r\nConnection: close\r\n\r\n")
        out.writeFully(seg.second, 0, seg.second.size)
    }

    /** A small image file: downloaded whole (low priority), then sent as it is. */
    private suspend fun serveThumb(fileId: Int, headOnly: Boolean, out: ByteWriteChannel) {
        val file = TdClient.request(buildJsonObject {
            put("@type", "downloadFile"); put("file_id", fileId); put("priority", 1)
            put("offset", 0); put("limit", 0); put("synchronous", true)
        }, timeoutMs = 20_000)
        val path = file.localPath()
        val size = file.long("size").toInt().takeIf { it in 1..(4 * 1024 * 1024) } ?: return status(out, 404, "Not Found")
        if (path.isEmpty()) return status(out, 404, "Not Found")
        val bytes = ByteArray(size)
        val part = ByteArray(64 * 1024)
        val reader = TgFileReader(path)
        var got = 0
        try {
            while (got < size) {
                val n = reader.read(got.toLong(), part, minOf(part.size, size - got)).takeIf { it > 0 } ?: break
                part.copyInto(bytes, got, 0, n)
                got += n
            }
        } finally {
            reader.close()
        }
        if (got <= 0) return status(out, 404, "Not Found")
        val type = if (got > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "image/png"
            else if (got > 11 && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()) "image/webp" else "image/jpeg"
        write(out, "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: $got\r\nCache-Control: max-age=86400\r\nConnection: close\r\n\r\n")
        if (!headOnly) out.writeFully(bytes, 0, got)
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "ts" -> "video/mp2t"
        "mov" -> "video/quicktime"
        else -> "video/mp4"
    }

    private suspend fun status(out: ByteWriteChannel, code: Int, text: String) =
        write(out, "HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")

    private suspend fun write(out: ByteWriteChannel, text: String) {
        val bytes = text.encodeToByteArray()
        out.writeFully(bytes, 0, bytes.size)
        out.flush()
    }

    private fun encode(name: String): String = buildString {
        for (b in name.encodeToByteArray()) {
            val c = b.toInt() and 0xff
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) || c == '.'.code || c == '-'.code || c == '_'.code) {
                append(c.toChar())
            } else {
                append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }

    private fun JsonObject.long(name: String): Long = this[name].str()?.toLongOrNull() ?: 0L
    private fun JsonObject.localPath(): String = this["local"]?.jsonObject?.get("path").str().orEmpty()
}
