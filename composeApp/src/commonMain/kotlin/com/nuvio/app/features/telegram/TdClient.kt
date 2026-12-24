package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

/** Where the viewer's Telegram sign-in stands. */
sealed class TgAuth {
    data object Unavailable : TgAuth()                       // this build has no Telegram
    data object Idle : TgAuth()                              // not started
    data object Starting : TgAuth()
    data object NeedPhone : TgAuth()                         // signed out: phone number, or a link from another device
    data class Qr(val link: String) : TgAuth()               // confirm this link in Telegram (this phone or another)
    data class Code(val phone: String, val viaApp: Boolean) : TgAuth() // the code Telegram sent
    data class Password(val hint: String) : TgAuth()         // the account's two-step password
    data object NeedName : TgAuth()                          // a new Telegram account: its name
    data object Blocked : TgAuth()                           // a step only Telegram's own app can do (e-mail, Premium)
    data class Ready(val name: String) : TgAuth()
    data class Error(val message: String) : TgAuth()         // TDLib refused to start: said, not "connecting" forever
}

class TdException(val code: Int, message: String) : Exception(message)

/**
 * AsafNuvio: TDLib (Telegram's official library) through its JSON interface, one client and one session per Nuvio
 * profile, the same design as AsafNuvio TV. The active profile's client answers [request]; [auth] is its sign-in.
 * The session stays on this device only.
 */
object TdClient {
    private val log = Logger.withTag("AsafNuvioTd")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val clients = mutableMapOf<Int, Int>()          // profile -> TDLib client
    private val profileOfClient = mutableMapOf<Int, Int>()  // TDLib client -> profile
    private val authOf = mutableMapOf<Int, TgAuth>()        // profile -> its sign-in
    private val foldersOf = mutableMapOf<Int, List<Pair<Int, String>>>()
    private val pending = mutableMapOf<String, CompletableDeferred<JsonObject>>()
    private val nextExtra = atomic(1L)
    @Volatile private var receiving = false
    @Volatile private var profile = 0
    /** TDLib's own word on the way to Telegram's servers ("connectionStateReady"...), for a sign-in that does not move. */
    @Volatile var connection: String = ""
        private set

    private val _auth = MutableStateFlow<TgAuth>(if (available()) TgAuth.Idle else TgAuth.Unavailable)
    val auth: StateFlow<TgAuth> = _auth.asStateFlow()

    private val _updates = MutableSharedFlow<JsonObject>(extraBufferCapacity = 512)
    /** Every TDLib update, for the parts that follow files and messages. */
    val updates: SharedFlow<JsonObject> = _updates.asSharedFlow()

    /** True when this build carries TDLib and our Telegram app id. */
    fun available(): Boolean = TelegramConfig.API_ID != 0 && TelegramConfig.API_HASH.isNotEmpty() && runCatching { TdJson.loaded() }.getOrDefault(false)

    private fun activeProfile(): Int = ProfileRepository.activeProfileId.coerceAtLeast(1)

    /** The active profile's Telegram folders (id, name), as TDLib last sent them. */
    fun folders(): List<Pair<Int, String>> = synchronized(lock) { foldersOf[activeProfile()].orEmpty() }

    private fun clientId(): Int = synchronized(lock) { clients[activeProfile()] ?: -1 }

    /** A file kept next to the active profile's Telegram session (the local index), and whose it is. */
    internal fun profileFile(name: String): Pair<Int, String> = activeProfile().let { p -> p to TgPlatform.databaseDir(p) + "/" + name }

    /** True when the active profile has signed in to Telegram on this device before. */
    fun hasSession(): Boolean = TelegramConfig.API_ID != 0 &&
        TgPlatform.fileExists(TgPlatform.databaseDir(activeProfile()) + "/td.binlog") && available()

    /** The active Nuvio profile changed: [auth] and every request move to that profile's Telegram. */
    fun onProfileChanged() {
        val p = activeProfile()
        if (p == profile) return
        profile = p
        _auth.value = synchronized(lock) { authOf[p] } ?: if (available()) TgAuth.Idle else TgAuth.Unavailable
        if (hasSession()) start()
    }

    /** Starts the active profile's saved session if needed and waits until it is signed in; false when there is none. */
    suspend fun ensureReady(timeoutMs: Long = 8_000): Boolean {
        if (!available()) return false
        onProfileChanged()
        if (auth.value is TgAuth.Ready) return true
        if (!hasSession()) return false
        start()
        val settled = withTimeoutOrNull(timeoutMs) {
            auth.first { it is TgAuth.Ready || it == TgAuth.NeedPhone || it is TgAuth.Qr || it is TgAuth.Code || it is TgAuth.Password || it is TgAuth.Error }
        }
        return settled is TgAuth.Ready
    }

    /** Starts the active profile's TDLib client once; the sign-in state follows in [auth]. Safe to call again. */
    fun start() {
        if (!available()) return
        val p = activeProfile()
        profile = p
        val id = synchronized(lock) {
            if (clients.containsKey(p)) return
            authOf[p] = TgAuth.Starting
            runCatching { TdJson.execute("""{"@type":"setLogVerbosityLevel","new_verbosity_level":1}""") }
            TdJson.createClientId().also { clients[p] = it; profileOfClient[it] = p }
        }
        _auth.value = TgAuth.Starting
        startReceiving()
        // Any request wakes the client; the authorization updates drive the rest.
        TdJson.send(id, buildJsonObject { put("@type", "getOption"); put("name", "version") }.toString())
    }

    private fun startReceiving() {
        synchronized(lock) {
            if (receiving) return
            receiving = true
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            while (true) {
                val raw = try { TdJson.receive(1.0) } catch (t: Throwable) { log.w { "receive failed: ${t.message}" }; null } ?: continue
                val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                val extra = obj["@extra"].str()
                if (extra != null) {
                    synchronized(lock) { pending.remove(extra) }?.complete(obj)
                    continue
                }
                val client = obj["@client_id"].str()?.toIntOrNull()
                // An answer in a shape never seen must not end this loop: Telegram, and the app with it, would stop.
                runCatching { when (obj.type()) {
                    "updateAuthorizationState" -> if (client != null) obj["authorization_state"]?.jsonObject?.let { onAuthorizationState(client, it) }
                    "updateConnectionState" -> if (client != null && client == clientId()) connection = obj["state"]?.jsonObject?.type().orEmpty()
                    "updateFile" -> obj["file"]?.jsonObject?.let(TgStreamServer::onFileUpdate)
                    "updateChatFolders" -> client?.let { c -> synchronized(lock) { profileOfClient[c] } }?.let { p ->
                        val folders = (obj["chat_folders"] as? JsonArray).orEmpty().mapNotNull { f ->
                            val o = f.jsonObject
                            val id = o["id"].str()?.toIntOrNull() ?: return@mapNotNull null
                            val name = o["name"]?.jsonObject?.get("text")?.jsonObject?.get("text").str().orEmpty()
                            id to name.ifBlank { "Telegram" }
                        }
                        synchronized(lock) { foldersOf[p] = folders }
                    }
                } }.onFailure { log.w { "update ${obj.type()} not read: ${it::class.simpleName}" } }
                _updates.tryEmit(obj)
            }
        }
    }

    private fun setAuth(p: Int, value: TgAuth) {
        synchronized(lock) { authOf[p] = value }
        if (p == activeProfile()) _auth.value = value
    }

    private fun onAuthorizationState(client: Int, state: JsonObject) {
        val p = synchronized(lock) { profileOfClient[client] } ?: return
        when (state.type()) {
            "authorizationStateWaitTdlibParameters" -> scope.launch {
                try {
                    requestOn(client, tdlibParameters(p))
                } catch (e: TdException) {
                    // Moved on meanwhile (signed in, closed): an old refusal must not cover it.
                    if (synchronized(lock) { profileOfClient[client] != p || authOf[p] != TgAuth.Starting }) return@launch
                    TgLive.report("signin_error", mapOf("step" to "parameters", "error" to "${e.code} ${e.message}"))
                    setAuth(p, TgAuth.Error(e.message.orEmpty()))
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    // No answer yet: the sheet says so by itself.
                }
            }
            "authorizationStateWaitPhoneNumber" -> setAuth(p, TgAuth.NeedPhone)
            "authorizationStateWaitOtherDeviceConfirmation" -> setAuth(p, TgAuth.Qr(state["link"].str().orEmpty()))
            "authorizationStateWaitCode" -> {
                val info = state["code_info"]?.jsonObject
                val viaApp = info?.get("type")?.jsonObject?.type() == "authenticationCodeTypeTelegramMessage"
                setAuth(p, TgAuth.Code(info?.get("phone_number").str().orEmpty(), viaApp))
            }
            "authorizationStateWaitPassword" -> setAuth(p, TgAuth.Password(state["password_hint"].str().orEmpty()))
            "authorizationStateWaitRegistration" -> setAuth(p, TgAuth.NeedName)
            "authorizationStateWaitEmailAddress", "authorizationStateWaitEmailCode", "authorizationStateWaitPremiumPurchase" ->
                setAuth(p, TgAuth.Blocked)
            "authorizationStateReady" -> {
                setAuth(p, TgAuth.Ready(""))
                scope.launch {
                    runCatching { requestOn(client, buildJsonObject { put("@type", "getMe") }) }.onSuccess { me ->
                        val name = listOf(me["first_name"].str().orEmpty(), me["last_name"].str().orEmpty()).joinToString(" ").trim()
                        setAuth(p, TgAuth.Ready(name))
                    }
                }
            }
            "authorizationStateLoggingOut", "authorizationStateClosing" -> setAuth(p, TgAuth.Starting)
            "authorizationStateClosed" -> {
                synchronized(lock) {
                    if (clients[p] == client) clients.remove(p)
                    profileOfClient.remove(client)
                }
                setAuth(p, TgAuth.Idle)
            }
        }
    }

    private fun tdlibParameters(p: Int): JsonObject = buildJsonObject {
        put("@type", "setTdlibParameters")
        put("use_test_dc", false)
        put("database_directory", TgPlatform.databaseDir(p))
        put("files_directory", TgPlatform.filesDir(p))
        put("database_encryption_key", "")
        put("use_file_database", true)
        put("use_chat_info_database", true)
        put("use_message_database", true)
        put("use_secret_chats", false)
        put("api_id", TelegramConfig.API_ID)
        put("api_hash", TelegramConfig.API_HASH)
        put("system_language_code", "he")
        put("device_model", TgPlatform.deviceModel())
        put("system_version", TgPlatform.systemVersion())
        put("application_version", "AsafNuvio ${TgPlatform.appVersion()}")
    }

    /** Fire and forget. */
    fun send(request: JsonObject) {
        val id = clientId()
        if (id < 0) return
        TdJson.send(id, request.toString())
    }

    /** The viewer's chats: the main list, then the archive (where Telegram puts many channels by itself). */
    suspend fun allChatIds(limit: Int = 500): List<Long> = listOf("chatListMain", "chatListArchive").flatMap { list ->
        runCatching {
            request(buildJsonObject { put("@type", "getChats"); put("chat_list", buildJsonObject { put("@type", list) }); put("limit", limit) })["chat_ids"]
                ?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() }
        }.getOrDefault(emptyList())
    }.distinct()

    /** A request and its answer; an "error" answer throws [TdException]. */
    suspend fun request(request: JsonObject, timeoutMs: Long = 30_000): JsonObject = requestOn(clientId(), request, timeoutMs)

    private suspend fun requestOn(id: Int, request: JsonObject, timeoutMs: Long = 30_000): JsonObject {
        if (id < 0) throw TdException(0, "Telegram is not started")
        val extra = nextExtra.getAndIncrement().toString()
        val waiter = CompletableDeferred<JsonObject>()
        synchronized(lock) { pending[extra] = waiter }
        TdJson.send(id, JsonObject(request + ("@extra" to JsonPrimitive(extra))).toString())
        val answer = try {
            withTimeout(timeoutMs) { waiter.await() }
        } finally {
            synchronized(lock) { pending.remove(extra) }
        }
        if (answer.type() == "error") {
            throw TdException(answer["code"].str()?.toIntOrNull() ?: 0, answer["message"].str() ?: "Telegram error")
        }
        return answer
    }

    // ------------------------------------------------------------------ sign-in

    /** Asks for a sign-in link; [auth] turns into [TgAuth.Qr]. */
    fun startQrLogin() = send(buildJsonObject {
        put("@type", "requestQrCodeAuthentication")
        put("other_user_ids", JsonArray(emptyList()))
    })

    suspend fun submitPhone(phone: String) {
        request(buildJsonObject {
            put("@type", "setAuthenticationPhoneNumber")
            put("phone_number", phone.filter { it.isDigit() || it == '+' })
        })
    }

    suspend fun submitCode(code: String) {
        request(buildJsonObject { put("@type", "checkAuthenticationCode"); put("code", code.filter { it.isDigit() }) })
    }

    suspend fun submitPassword(password: String) {
        request(buildJsonObject { put("@type", "checkAuthenticationPassword"); put("password", password) })
    }

    suspend fun submitName(first: String, last: String) {
        request(buildJsonObject { put("@type", "registerUser"); put("first_name", first); put("last_name", last) })
    }

    /** The sign-in step on screen, by a name of its own (class names are shortened in a release). */
    internal fun step(): String = when (auth.value) {
        is TgAuth.Code -> "code"
        is TgAuth.Password -> "password"
        is TgAuth.Error -> "error"
        is TgAuth.Qr -> "qr"
        TgAuth.NeedPhone -> "phone"
        TgAuth.NeedName -> "name"
        else -> "start"
    }

    /** A new attempt after an error or a long silence: closes the client (never signs out); [start] opens a new one. */
    fun retry() {
        val id = clientId()
        if (id < 0) start() else TdJson.send(id, buildJsonObject { put("@type", "close") }.toString())
    }

    /** Back from the code or password step to the start. */
    fun restartSignIn() {
        val p = activeProfile()
        val id = synchronized(lock) { clients[p] } ?: return
        TdJson.send(id, buildJsonObject { put("@type", "logOut") }.toString())
    }

    /** Signs out and deletes the session from this device. */
    fun logOut() = send(buildJsonObject { put("@type", "logOut") })
}

internal fun JsonObject.type(): String? = this["@type"].str()

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

internal fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
