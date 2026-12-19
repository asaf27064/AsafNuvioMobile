package com.nuvio.app.features.telegram

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.servers.ServerCandidate
import com.nuvio.app.features.servers.ServerCapability
import com.nuvio.app.features.servers.ServerException
import com.nuvio.app.features.servers.ServerFailure
import com.nuvio.app.features.servers.ServerItemDetails
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.servers.ServerLibrary
import com.nuvio.app.features.servers.ServerMediaKind
import com.nuvio.app.features.servers.ServerPage
import com.nuvio.app.features.servers.ServerPlayMethod
import com.nuvio.app.features.servers.ServerPlaybackRequest
import com.nuvio.app.features.servers.ServerPlaybackSession
import com.nuvio.app.features.servers.ServerPlaybackTarget
import com.nuvio.app.features.servers.ServerProvider
import com.nuvio.app.features.servers.ServerSession
import com.nuvio.app.features.servers.ServerSignIn
import com.nuvio.app.features.servers.ServerTitle
import com.nuvio.app.features.tracking.TrackingExternalIds
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/**
 * AsafNuvio: the viewer's Telegram as a media server (the same design as AsafNuvio TV). Its folders, groups and
 * channels are libraries the viewer switches on (each one a row on Home), plus one library of the broadcasts that are
 * live now. Each video is a title that plays through [TgStreamServer]. The connection lives on this device only: it is
 * never uploaded to the Nuvio account, since the Telegram session is this device's.
 */
class TelegramServerProvider : ServerProvider {
    override val id: String = ID
    override val displayName: String = "Telegram"
    // SEARCH: the app's search asks Telegram with exactly what was typed.
    override val capabilities: Set<ServerCapability> = setOf(ServerCapability.SEARCH)
    override val minimumVersion: String = "0"

    private class Item(val chatId: Long, val messageId: Long, val fileId: Int, val name: String, val caption: String,
                       val size: Long, val durationS: Int, val date: Long, val thumbFileId: Int?, val height: Int)

    /** Per chat, the videos read so far, newest first, and where TDLib's search goes on from. */
    private class ChatList(val items: MutableList<Item> = mutableListOf(), var fromVideo: Long = 0, var fromDoc: Long = 0,
                           var videoDone: Boolean = false, var docDone: Boolean = false, val at: Long = now(),
                           var live: TgLive.LiveChat? = null)

    private val lock = SynchronizedObject()
    private val lists = mutableMapOf<Long, ChatList>()

    private suspend fun ready() {
        if (!TdClient.ensureReady(20_000)) throw ServerException(ServerFailure.AUTH_REQUIRED, "Telegram is not signed in")
    }

    override suspend fun libraries(session: ServerSession): List<ServerLibrary> {
        ready()
        val chats = TdClient.allChatIds()
        // Live now first (on from the start: every broadcast in one row, a viewer asked, 2026-12-11), then the viewer's
        // Telegram folders, then each group and channel, which start off.
        val live = ServerLibrary(id = LIVE_LIBRARY, name = "🔴 שידורים חיים עכשיו", kind = ServerMediaKind.MOVIE, selected = true)
        val folders = TdClient.folders().map { (id, name) -> ServerLibrary(id = "f$id", name = "📁 $name", kind = ServerMediaKind.MOVIE, selected = false) }
        return listOf(live) + folders + chats.mapNotNull { chatId ->
            val chat = runCatching { TdClient.request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) }) }.getOrNull() ?: return@mapNotNull null
            val type = chat["type"]?.jsonObject?.get("@type").str()
            // Groups and channels; private chats and bots stay out.
            if (type != "chatTypeSupergroup" && type != "chatTypeBasicGroup") return@mapNotNull null
            ServerLibrary(id = chatId.toString(), name = chat["title"].str().orEmpty().ifBlank { "Telegram" }, kind = ServerMediaKind.MOVIE, selected = false)
        }
    }

    override suspend fun libraryPage(session: ServerSession, library: ServerLibrary, start: Int, limit: Int): ServerPage<ServerTitle> {
        ready()
        if (library.id == LIVE_LIBRARY) {
            val live = if (start == 0) TgLive.liveNow() else emptyList()
            return ServerPage(live.map { liveTitle(session, it) }, live.size)
        }
        if (library.id.startsWith("f")) {
            return folderPage(session, library.id.drop(1).toIntOrNull() ?: throw ServerException(ServerFailure.NOT_FOUND), start, limit)
        }
        val chatId = library.id.toLongOrNull() ?: throw ServerException(ServerFailure.NOT_FOUND)
        val list = synchronized(lock) {
            val known = lists[chatId]
            if (known == null || (start == 0 && now() - known.at > REFRESH_MS)) ChatList().also { lists[chatId] = it } else known
        }
        // A channel's broadcast stands first in its own row (D Av, 2026-12-08: the sports channels he switched on in
        // the Home layout never showed on Home: they broadcast and post few videos, so their rows were empty and
        // Home hides an empty row). Asked again at the row's first page; later pages keep the same count.
        if (start == 0) list.live = runCatching { TgLive.liveChat(chatId) }.getOrNull()
        val shift = if (list.live != null) 1 else 0
        val from = (start - shift).coerceAtLeast(0)
        val want = if (start == 0) limit - shift else limit
        while (list.items.size < from + want && !(list.videoDone && list.docDone)) more(chatId, list)
        val page = list.items.drop(from).take(want).map { title(session, it) }
        val head = if (start == 0) listOfNotNull(list.live?.let { liveTitle(session, it) }) else emptyList()
        // A channel with no broadcast now and no videos still shows on Home, as one tile that says so: Home drops an
        // empty row, and the viewer saw the channel switched on in the layout and nowhere else.
        if (start == 0 && head.isEmpty() && page.isEmpty()) {
            return ServerPage(listOf(idleTitle(session, chatId, library.name)), 1)
        }
        return ServerPage(head + page, if (list.videoDone && list.docDone) list.items.size + shift else null)
    }

    /**
     * A folder's videos, newest first: one search over the folder's chats, else its chats one by one.
     * The folder's broadcasts going now stand first (D Av, 2026-12-19: a folder of the sports channels he picked is then a live
     * row of those channels only, where the "live now" row holds every broadcast of every chat). Asked again at the first page.
     */
    private suspend fun folderPage(session: ServerSession, folderId: Int, start: Int, limit: Int): ServerPage<ServerTitle> {
        val key = -1_000_000L - folderId
        if (start == 0) {
            val now = runCatching { folderChatIds(folderId).mapNotNull { TgLive.liveChat(it) } }.getOrDefault(emptyList())
            synchronized(lock) { folderLive[folderId] = now }
        }
        val live = synchronized(lock) { folderLive[folderId].orEmpty() }
        val known = synchronized(lock) { lists[key] }
        val list = if (known == null || (start == 0 && now() - known.at > REFRESH_MS)) {
            val items = runCatching { globalSearch("", 100, buildJsonObject { put("@type", "chatListFolder"); put("chat_folder_id", folderId) }) }
                .getOrNull()?.takeIf { it.isNotEmpty() }
                ?: run {
                    val chats = folderChatIds(folderId, 30)
                    chats.flatMap { c -> runCatching { search(c, "searchMessagesFilterVideo", 0) + search(c, "searchMessagesFilterDocument", 0) }.getOrDefault(emptyList()) }
                        .mapNotNull(::item).sortedByDescending { it.date }
                }
            ChatList(items.toMutableList(), videoDone = true, docDone = true).also { synchronized(lock) { lists[key] = it } }
        } else known
        val head = if (start == 0) live.map { liveTitle(session, it) } else emptyList()
        val page = list.items.drop((start - live.size).coerceAtLeast(0)).take((limit - head.size).coerceAtLeast(0)).map { title(session, it) }
        return ServerPage(head + page, list.items.size + live.size)
    }

    /** The groups and channels in one of the viewer's Telegram folders. */
    private suspend fun folderChatIds(folderId: Int, limit: Int = 100): List<Long> = TdClient.request(buildJsonObject {
        put("@type", "getChats"); put("chat_list", buildJsonObject { put("@type", "chatListFolder"); put("chat_folder_id", folderId) }); put("limit", limit)
    })["chat_ids"]?.jsonArray.orEmpty().mapNotNull { it.str()?.toLongOrNull() }

    /** Per folder, its broadcasts going now, read at the folder row's first page. */
    private val folderLive = mutableMapOf<Int, List<TgLive.LiveChat>>()

    /** Telegram's own message search over [chatList] (all chats when null): videos and video files. */
    private suspend fun globalSearch(query: String, limit: Int, chatList: JsonObject? = null): List<Item> {
        val seen = HashSet<Long>()
        return listOf("searchMessagesFilterVideo", "searchMessagesFilterDocument").flatMap { filter ->
            TdClient.request(buildJsonObject {
                put("@type", "searchMessages")
                put("chat_list", chatList ?: kotlinx.serialization.json.JsonNull)
                put("query", query)
                put("offset", "")
                put("limit", limit)
                put("filter", buildJsonObject { put("@type", filter) })
                put("chat_type_filter", JsonNull)
                put("min_date", 0)
                put("max_date", 0)
            })["messages"]?.jsonArray.orEmpty().mapNotNull { item(it.jsonObject) }
        }.filter { seen.add(it.chatId * 1_000_003L + it.messageId) }.sortedByDescending { it.date }
    }

    override suspend fun search(session: ServerSession, kind: ServerMediaKind, libraries: List<ServerLibrary>, query: String, limit: Int): List<ServerTitle> {
        if (kind != ServerMediaKind.MOVIE || query.isBlank()) return emptyList()
        ready()
        return globalSearch(query.trim(), 50).take(limit).map { title(session, it) }
    }

    /** One more batch of the chat's videos and video files, merged newest first. */
    private suspend fun more(chatId: Long, list: ChatList) {
        val got = mutableListOf<Item>()
        if (!list.videoDone) {
            val msgs = search(chatId, "searchMessagesFilterVideo", list.fromVideo)
            if (msgs.isEmpty()) list.videoDone = true else list.fromVideo = msgs.last()["id"].str()?.toLongOrNull() ?: 0
            got += msgs.mapNotNull(::item)
        }
        if (!list.docDone) {
            val msgs = search(chatId, "searchMessagesFilterDocument", list.fromDoc)
            if (msgs.isEmpty()) list.docDone = true else list.fromDoc = msgs.last()["id"].str()?.toLongOrNull() ?: 0
            got += msgs.mapNotNull(::item)
        }
        val seen = list.items.map { it.messageId }.toHashSet()
        list.items += got.filter { seen.add(it.messageId) }
        list.items.sortByDescending { it.messageId }
    }

    private suspend fun search(chatId: Long, filter: String, from: Long): List<JsonObject> =
        TdClient.request(buildJsonObject {
            put("@type", "searchChatMessages")
            put("chat_id", chatId)
            put("query", "")
            put("from_message_id", from)
            put("offset", 0)
            put("limit", 50)
            put("filter", buildJsonObject { put("@type", filter) })
        })["messages"]?.jsonArray.orEmpty().map { it.jsonObject }

    private fun item(message: JsonObject): Item? {
        val content = message["content"]?.jsonObject ?: return null
        val chatId = message["chat_id"].str()?.toLongOrNull() ?: return null
        val messageId = message["id"].str()?.toLongOrNull() ?: return null
        val caption = content["caption"]?.jsonObject?.get("text").str().orEmpty()
        val media: JsonObject
        val file: JsonObject
        when (content.type()) {
            "messageVideo" -> {
                media = content["video"]?.jsonObject ?: return null
                file = media["video"]?.jsonObject ?: return null
            }
            "messageDocument" -> {
                media = content["document"]?.jsonObject ?: return null
                val mime = media["mime_type"].str().orEmpty()
                val ext = media["file_name"].str().orEmpty().substringAfterLast('.', "").lowercase()
                if (!mime.startsWith("video/") && ext !in VIDEO_EXT) return null
                file = media["document"]?.jsonObject ?: return null
            }
            else -> return null
        }
        val size = file["size"].str()?.toLongOrNull()?.takeIf { it > 0 } ?: file["expected_size"].str()?.toLongOrNull() ?: 0L
        if (size in 1 until MIN_BYTES) return null
        return Item(
            chatId = chatId,
            messageId = messageId,
            fileId = file["id"].str()?.toIntOrNull() ?: return null,
            name = media["file_name"].str().orEmpty(),
            caption = caption,
            size = size,
            durationS = media["duration"].str()?.toIntOrNull() ?: 0,
            date = message["date"].str()?.toLongOrNull() ?: 0L,
            thumbFileId = media["thumbnail"]?.jsonObject?.get("file")?.jsonObject?.get("id").str()?.toIntOrNull(),
            height = media["height"].str()?.toIntOrNull() ?: 0,
        )
    }

    private fun shownName(it: Item): String =
        it.caption.lineSequence().map { l -> l.trim() }.firstOrNull { l -> l.isNotEmpty() }?.take(90)
            ?: it.name.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim().ifBlank { "Telegram" }

    private fun thumb(it: Item): String? = it.thumbFileId?.let { id -> TgStreamServer.thumbUrlFor(id) }

    private fun title(session: ServerSession, it: Item): ServerTitle = ServerTitle(
        MetaPreview(
            id = ServerItemRef(session.connection.id, "${it.chatId}_${it.messageId}").encode(),
            type = "movie",
            name = shownName(it),
            poster = thumb(it),
            posterShape = PosterShape.Landscape,
            description = it.caption.ifBlank { null },
            releaseInfo = isoDate(it.date)?.take(4),
            landscapePoster = thumb(it),
        )
    )

    private fun liveTitle(session: ServerSession, chat: TgLive.LiveChat): ServerTitle = ServerTitle(
        MetaPreview(
            id = ServerItemRef(session.connection.id, "live_${chat.chatId}").encode(),
            type = "movie",
            name = "🔴 ${chat.title}",
            posterShape = PosterShape.Landscape,
            description = "שידור חי בטלגרם",
        )
    )

    private fun idleTitle(session: ServerSession, chatId: Long, name: String): ServerTitle = ServerTitle(
        MetaPreview(
            id = ServerItemRef(session.connection.id, "live_$chatId").encode(),
            type = "movie",
            name = name,
            posterShape = PosterShape.Landscape,
            description = IDLE_TEXT,
        )
    )

    private suspend fun message(itemId: String): Item {
        val chatId = itemId.substringBefore('_').toLongOrNull()
        val messageId = itemId.substringAfter('_', "").toLongOrNull()
        if (chatId == null || messageId == null) throw ServerException(ServerFailure.NOT_FOUND)
        ready()
        val msg = runCatching { TdClient.request(buildJsonObject { put("@type", "getMessage"); put("chat_id", chatId); put("message_id", messageId) }) }
            .getOrElse { throw ServerException(ServerFailure.NOT_FOUND) }
        return item(msg) ?: throw ServerException(ServerFailure.NOT_FOUND)
    }

    private suspend fun chatTitle(itemId: String): String {
        val chatId = itemId.removePrefix("live_").toLongOrNull() ?: return "Telegram"
        return runCatching { TdClient.request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) })["title"].str() }
            .getOrNull().orEmpty().ifBlank { "Telegram" }
    }

    private suspend fun live(itemId: String): TgLive.LiveChat {
        val chatId = itemId.removePrefix("live_").toLongOrNull() ?: throw ServerException(ServerFailure.NOT_FOUND)
        ready()
        return TgLive.liveChat(chatId) ?: throw ServerException(ServerFailure.NOT_FOUND, "The broadcast has ended")
    }

    override suspend fun details(session: ServerSession, itemId: String): ServerItemDetails {
        val id = ServerItemRef(session.connection.id, itemId).encode()
        if (itemId.startsWith("live_")) {
            val chat = runCatching { live(itemId) }.getOrNull()
                ?: return ServerItemDetails(MetaDetails(id = id, type = "movie", name = chatTitle(itemId), description = IDLE_TEXT), TrackingExternalIds())
            return ServerItemDetails(MetaDetails(id = id, type = "movie", name = "🔴 ${chat.title}", description = "שידור חי בטלגרם"), TrackingExternalIds())
        }
        val it = message(itemId)
        val meta = MetaDetails(
            id = id,
            type = "movie",
            name = shownName(it),
            poster = thumb(it),
            background = thumb(it),
            description = listOf(it.caption, it.name).filter { s -> s.isNotBlank() }.distinct().joinToString("\n\n").ifBlank { null },
            releaseInfo = isoDate(it.date)?.take(4),
            runtime = it.durationS.takeIf { d -> d > 0 }?.let { d -> "${(d / 60).coerceAtLeast(1)} min" },
        )
        return ServerItemDetails(meta, TrackingExternalIds())
    }

    override suspend fun candidates(session: ServerSession, itemId: String): List<ServerCandidate> {
        if (itemId.startsWith("live_")) {
            val chat = runCatching { live(itemId) }.getOrNull() ?: return emptyList()
            return listOf(ServerCandidate(
                target = ServerPlaybackTarget(ServerItemRef(session.connection.id, itemId), "live:${chat.groupCallId}"),
                title = "🔴 Telegram",
                description = chat.title,
                filename = null,
                sizeBytes = null,
            ))
        }
        val it = message(itemId)
        return listOf(ServerCandidate(
            target = ServerPlaybackTarget(ServerItemRef(session.connection.id, itemId), it.fileId.toString()),
            title = listOfNotNull("Telegram", quality(it)).joinToString(" "),
            description = it.name.ifBlank { null },
            filename = it.name.ifBlank { null },
            sizeBytes = it.size.takeIf { s -> s > 0 },
        ))
    }

    private fun quality(it: Item): String? {
        val t = "${it.name} ${it.caption}".lowercase()
        return when {
            it.height >= 1800 || "2160p" in t -> "4K"
            it.height >= 1000 || "1080p" in t -> "1080p"
            it.height >= 700 || "720p" in t -> "720p"
            else -> null
        }
    }

    override suspend fun preparePlayback(session: ServerSession, request: ServerPlaybackRequest): ServerPlaybackSession {
        val itemId = request.target.item.itemId
        if (itemId.startsWith("live_")) {
            val chat = live(itemId)
            return ServerPlaybackSession(
                target = request.target,
                mediaSourceId = "live:${chat.groupCallId}",
                url = TgStreamServer.liveUrlFor(chat.groupCallId),
                headers = emptyMap(),
                subtitles = emptyList(),
                playSessionId = null,
                playMethod = ServerPlayMethod.DIRECT_PLAY,
            )
        }
        val it = message(itemId)
        return ServerPlaybackSession(
            target = request.target,
            mediaSourceId = it.fileId.toString(),
            url = TgStreamServer.urlFor(it.fileId, it.name.ifBlank { "video.mp4" }, it.chatId, it.messageId),
            headers = emptyMap(),
            subtitles = emptyList(),
            playSessionId = null,
            playMethod = ServerPlayMethod.DIRECT_PLAY,
        )
    }

    /** Removing the Telegram connection signs this device out of Telegram. */
    override suspend fun signOut(session: ServerSession) {
        TdClient.logOut()
    }

    companion object {
        const val ID = "asafnuvio-telegram"
        // "live-now" since 2026-12-11 (was "live"): a new id, so the row starts on once for everyone who had it off.
        private const val LIVE_LIBRARY = "live-now"
        private const val IDLE_TEXT = "הערוץ לא משדר כרגע. כשיתחיל שידור, הוא יופיע כאן ראשון."
        private const val REFRESH_MS = 10 * 60_000L
        private const val MIN_BYTES = 20L * 1024 * 1024
        private val VIDEO_EXT = setOf("mkv", "mp4", "avi", "m4v", "ts", "webm", "mov", "wmv")

        /** The connection the viewer's own signed-in Telegram makes (one per profile). */
        suspend fun signInOfThisDevice(): ServerSignIn {
            val me = TdClient.request(buildJsonObject { put("@type", "getMe") })
            val id = me["id"].str().orEmpty().ifBlank { "me" }
            val name = listOfNotNull(me["first_name"].str(), me["last_name"].str()).joinToString(" ").trim()
            return ServerSignIn(address = "telegram://device", serverName = "Telegram", serverId = "tg-$id", userId = id,
                userName = name.ifBlank { "Telegram" }, token = "tg")
        }

        private fun now(): Long = Clock.System.now().toEpochMilliseconds()

        /** yyyy-MM-dd of a Unix time (UTC), without a date library. */
        internal fun isoDate(epochSeconds: Long): String? {
            if (epochSeconds <= 0) return null
            // Howard Hinnant's days-to-civil.
            val z = epochSeconds / 86_400 + 719_468
            val era = (if (z >= 0) z else z - 146_096) / 146_097
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = doy - (153 * mp + 2) / 5 + 1
            val m = if (mp < 10) mp + 3 else mp - 9
            val y = yoe + era * 400 + if (m <= 2) 1 else 0
            return "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
        }
    }
}
