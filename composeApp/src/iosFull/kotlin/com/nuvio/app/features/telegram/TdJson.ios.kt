package com.nuvio.app.features.telegram

import com.nuvio.app.features.telegram.tdjson.td_create_client_id
import com.nuvio.app.features.telegram.tdjson.td_execute
import com.nuvio.app.features.telegram.tdjson.td_receive
import com.nuvio.app.features.telegram.tdjson.td_send
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString

/** TDLib linked into the app (Swiftgram/TDLibFramework, MIT; TDLib itself under the Boost Software License 1.0). */
@OptIn(ExperimentalForeignApi::class)
internal actual object TdJson {
    actual fun loaded(): Boolean = true
    actual fun createClientId(): Int = td_create_client_id()
    actual fun send(clientId: Int, request: String) = td_send(clientId, request)
    actual fun receive(timeoutSeconds: Double): String? = td_receive(timeoutSeconds)?.toKString()
    actual fun execute(request: String): String? = td_execute(request)?.toKString()
}
