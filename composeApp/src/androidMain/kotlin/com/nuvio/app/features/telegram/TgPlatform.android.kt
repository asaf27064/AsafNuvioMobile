package com.nuvio.app.features.telegram

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import io.github.up9cloud.td.JsonClient
import java.io.File
import java.io.RandomAccessFile

internal actual object TdJson {
    actual fun loaded(): Boolean = JsonClient.loaded
    actual fun createClientId(): Int = JsonClient.td_create_client_id()
    actual fun send(clientId: Int, request: String) = JsonClient.td_send(clientId, request)
    actual fun receive(timeoutSeconds: Double): String? = JsonClient.td_receive(timeoutSeconds)
    actual fun execute(request: String): String? = JsonClient.td_execute(request)
}

internal actual object TgPlatform {
    private lateinit var appContext: Context

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    // Profile 1 keeps "tdlib" (as on AsafNuvio TV), the others "tdlib-p<id>".
    actual fun databaseDir(profile: Int): String = if (!::appContext.isInitialized) "" else
        File(appContext.filesDir, if (profile == 1) "tdlib" else "tdlib-p$profile").absolutePath

    actual fun filesDir(profile: Int): String = if (!::appContext.isInitialized) "" else
        File(appContext.cacheDir, if (profile == 1) "tdlib-files" else "tdlib-files-p$profile").absolutePath

    actual fun fileExists(path: String): Boolean = ::appContext.isInitialized && path.startsWith("/") && File(path).exists()

    actual fun readText(path: String): String? = runCatching { File(path).takeIf { it.exists() }?.readText() }.getOrNull()

    actual fun writeText(path: String, text: String): Boolean = runCatching {
        val file = File(path)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file) || (file.delete() && tmp.renameTo(file))
    }.getOrDefault(false)

    actual fun deleteFile(path: String) {
        runCatching { File(path).delete() }
    }

    actual fun freeCacheBytes(): Long = runCatching { appContext.cacheDir.usableSpace }.getOrDefault(0L)

    actual fun memory(): TgMemory? = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        (appContext.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(info)
        TgMemory(android.os.Debug.getNativeHeapAllocatedSize(), info.totalMem, info.availMem, info.threshold)
    }.getOrNull()

    actual fun deviceModel(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    actual fun systemVersion(): String = "Android ${Build.VERSION.RELEASE}"

    actual fun appVersion(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull().orEmpty()

    actual fun openLink(url: String): Boolean = try {
        appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal actual class TgFileReader actual constructor(path: String) {
    private val file = RandomAccessFile(File(path), "r")

    actual fun read(position: Long, buffer: ByteArray, length: Int): Int {
        file.seek(position)
        return file.read(buffer, 0, length)
    }

    actual fun close() = file.close()
}
