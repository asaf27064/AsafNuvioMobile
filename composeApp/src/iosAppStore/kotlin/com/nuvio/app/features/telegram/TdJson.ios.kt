package com.nuvio.app.features.telegram

/** The App Store build carries no Telegram. */
internal actual object TdJson {
    actual fun loaded(): Boolean = false
    actual fun createClientId(): Int = error("Telegram is not in this build")
    actual fun send(clientId: Int, request: String): Unit = error("Telegram is not in this build")
    actual fun receive(timeoutSeconds: Double): String? = null
    actual fun execute(request: String): String? = null
}
