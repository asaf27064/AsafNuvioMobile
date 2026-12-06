// From up9cloud/android-libtdjson v1.8.65 (MIT, https://github.com/up9cloud/android-libtdjson): the JNI bridge of the
// prebuilt libtdjson.so, the same one AsafNuvio TV uses. Package, class and method names must stay exactly as they
// are: the native symbols are bound to them (static methods of io.github.up9cloud.td.JsonClient).
@file:Suppress("FunctionName")

package io.github.up9cloud.td

object JsonClient {
    /** False when this build has no libtdjson.so (the Play Store build, or a local build without it). */
    val loaded: Boolean = runCatching { System.loadLibrary("tdjson") }.isSuccess

    @JvmStatic external fun td_create_client_id(): Int
    @JvmStatic external fun td_send(client_id: Int, request: String)
    @JvmStatic external fun td_receive(timeout: Double): String?
    @JvmStatic external fun td_execute(request: String): String?
}
