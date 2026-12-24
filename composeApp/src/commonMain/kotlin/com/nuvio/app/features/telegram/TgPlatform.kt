package com.nuvio.app.features.telegram

/**
 * AsafNuvio: what the Telegram connection needs from each platform. Everything else (sign-in, search, the streaming
 * server, the rows) is shared code, the same on Android phones and iPhones.
 */

/** TDLib's JSON interface (td_json_client.h): the same four calls on every platform. */
internal expect object TdJson {
    /** True when TDLib is in this build and loads. */
    fun loaded(): Boolean
    fun createClientId(): Int
    fun send(clientId: Int, request: String)
    /** Blocks up to [timeoutSeconds]; null when nothing arrived. */
    fun receive(timeoutSeconds: Double): String?
    fun execute(request: String): String?
}

internal expect object TgPlatform {
    /** Where a profile's Telegram session lives (TDLib's database), kept until the viewer disconnects. */
    fun databaseDir(profile: Int): String
    /** Where a profile's downloaded Telegram files live (a cache the system may clear). */
    fun filesDir(profile: Int): String
    fun fileExists(path: String): Boolean
    /** A whole small text file (the local index); null when it is not there. */
    fun readText(path: String): String?
    /** Writes a text file whole (through a temporary file, so a crash never leaves half of it). */
    fun writeText(path: String, text: String): Boolean
    fun deleteFile(path: String)
    fun freeCacheBytes(): Long
    /** What the app's native heap and the device's memory look like now; null where it is not known (iPhone). */
    fun memory(): TgMemory?
    fun deviceModel(): String
    fun systemVersion(): String
    fun appVersion(): String
    /** Opens a link in the app that handles it (the Telegram app for tg:// links); false when nothing could. */
    fun openLink(url: String): Boolean
}

/** In bytes; [low] is the free memory at which the system starts closing apps. */
internal class TgMemory(val nativeHeap: Long, val total: Long, val available: Long, val low: Long)

/** Random-access reads of a file TDLib is downloading. */
internal expect class TgFileReader(path: String) {
    /** Reads up to [length] bytes at [position] into [buffer]; the number read, or -1 at the end. */
    fun read(position: Long, buffer: ByteArray, length: Int): Int
    fun close()
}
