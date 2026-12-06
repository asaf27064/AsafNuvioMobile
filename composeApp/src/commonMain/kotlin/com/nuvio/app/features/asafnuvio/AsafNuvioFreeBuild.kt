package com.nuvio.app.features.asafnuvio

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.servers.ServerStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * AsafNuvio: the free build inside the app, as on AsafNuvio TV. Used without a Nuvio account (as a guest), the app
 * installs the AsafNuvio free build by itself: the add-ons in order and the collections of the site's template
 * account (/api/app/free-build). A newer build version replaces them while the viewer is still a guest and has not
 * changed the list; signing in brings the account's own build instead. Until the site has the template ready it
 * answers "not_ready" and nothing happens.
 */
object AsafNuvioFreeBuild {
    private const val URL_FREE = "https://asafnuvio.asaf27064.workers.dev/api/app/free-build"
    private const val KEY_ADDONS = "asafnuvio.free_build.addons"
    private const val KEY_VERSION = "asafnuvio.free_build.version"
    private val log = Logger.withTag("AsafNuvioFreeBuild")
    private val json = Json { ignoreUnknownKeys = true }
    private var started = false

    fun start() {
        if (started) return
        started = true
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            runCatching { run() }.onFailure { log.w { "free build not applied: ${it::class.simpleName}" } }
        }
    }

    private suspend fun run() {
        // Wait until the saved session is known: a signed-in viewer gets the account's build, never this one.
        val state = withTimeoutOrNull(20_000) { AuthRepository.state.first { it !is AuthState.Loading } } ?: return
        if (state !is AuthState.Authenticated || !state.isAnonymous) return
        AddonRepository.initialize()
        delay(1_500) // the add-on list is read from disk at start
        val applied = ServerStorage.read(KEY_ADDONS)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        val current = AddonRepository.uiState.value.addons.map { it.manifestUrl.trimEnd('/').lowercase() }
        val untouched = current.isEmpty() || (applied.isNotEmpty() && current == applied.map { it.trimEnd('/').lowercase() })
        if (!untouched) return
        val obj = json.parseToJsonElement(httpGetText(URL_FREE)).jsonObject
        val version = obj["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (applied.isNotEmpty() && version.isNotEmpty() && version == ServerStorage.read(KEY_VERSION)) return
        val urls = (obj["addons"] as? JsonArray).orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { u -> u.startsWith("https://") } }
        if (urls.isEmpty()) return
        // A newer version: the previous free build goes, the new one comes in its order.
        applied.forEach { AddonRepository.removeAddon(it) }
        val installed = mutableListOf<String>()
        for (url in urls) {
            if (AddonRepository.addAddon(url) is AddAddonResult.Success) {
                AddonRepository.uiState.value.addons.lastOrNull()?.manifestUrl?.let(installed::add)
            }
        }
        obj["collections"]?.let { collections ->
            CollectionRepository.importFromJson(collections.toString()).getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let(CollectionRepository::setCollections)
        }
        ServerStorage.write(KEY_ADDONS, installed.joinToString("\n"))
        ServerStorage.write(KEY_VERSION, version)
        log.i { "free build $version applied: ${installed.size} add-ons" }
    }
}
