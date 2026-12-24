package com.nuvio.app.features.telegram

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.posix.FILE
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko
import platform.posix.ftello
import platform.posix.fwrite
import platform.posix.remove
import platform.posix.rename

internal actual object TgPlatform {
    private fun dir(kind: platform.Foundation.NSSearchPathDirectory): String =
        (NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).firstOrNull() as? String).orEmpty()

    // Profile 1 keeps "tdlib" (as on AsafNuvio TV), the others "tdlib-p<id>".
    actual fun databaseDir(profile: Int): String =
        dir(NSApplicationSupportDirectory) + "/" + (if (profile == 1) "tdlib" else "tdlib-p$profile")

    actual fun filesDir(profile: Int): String =
        dir(NSCachesDirectory) + "/" + (if (profile == 1) "tdlib-files" else "tdlib-files-p$profile")

    actual fun fileExists(path: String): Boolean = path.startsWith("/") && NSFileManager.defaultManager.fileExistsAtPath(path)

    @OptIn(ExperimentalForeignApi::class)
    actual fun readText(path: String): String? {
        val f = fopen(path, "rb") ?: return null
        try {
            if (fseeko(f, 0, SEEK_END) != 0) return null
            val size = ftello(f)
            if (size <= 0L) return ""
            if (fseeko(f, 0, SEEK_SET) != 0) return null
            val buffer = ByteArray(size.toInt())
            val n = buffer.usePinned { pinned -> fread(pinned.addressOf(0), 1u, size.toULong(), f) }
            return buffer.decodeToString(0, n.toInt())
        } finally {
            fclose(f)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun writeText(path: String, text: String): Boolean {
        val tmp = "$path.tmp"
        val f = fopen(tmp, "wb") ?: return false
        val bytes = text.encodeToByteArray()
        val n = if (bytes.isEmpty()) 0uL else bytes.usePinned { pinned -> fwrite(pinned.addressOf(0), 1u, bytes.size.toULong(), f) }
        fclose(f)
        if (n != bytes.size.toULong()) { remove(tmp); return false }
        return rename(tmp, path) == 0
    }

    actual fun deleteFile(path: String) {
        remove(path)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun freeCacheBytes(): Long = runCatching {
        val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(dir(NSCachesDirectory), null)
        (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L
    }.getOrDefault(0L)

    actual fun memory(): TgMemory? = null

    actual fun deviceModel(): String = UIDevice.currentDevice.model

    actual fun systemVersion(): String = "iOS ${UIDevice.currentDevice.systemVersion}"

    actual fun appVersion(): String =
        (NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String).orEmpty()

    actual fun openLink(url: String): Boolean {
        val target = NSURL.URLWithString(url) ?: return false
        UIApplication.sharedApplication.openURL(target, options = emptyMap<Any?, Any?>(), completionHandler = null)
        return true
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual class TgFileReader actual constructor(path: String) {
    private val file: kotlinx.cinterop.CPointer<FILE>? = fopen(path, "rb")

    actual fun read(position: Long, buffer: ByteArray, length: Int): Int {
        val f = file ?: return -1
        if (length <= 0) return 0
        if (fseeko(f, position, SEEK_SET) != 0) return -1
        val n = buffer.usePinned { pinned -> fread(pinned.addressOf(0), 1u, length.toULong(), f) }
        return if (n == 0uL) -1 else n.toInt()
    }

    actual fun close() {
        file?.let { fclose(it) }
    }
}
