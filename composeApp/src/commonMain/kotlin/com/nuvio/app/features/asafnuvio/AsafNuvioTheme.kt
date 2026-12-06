package com.nuvio.app.features.asafnuvio

import com.nuvio.app.core.sync.decodeSyncString
import com.nuvio.app.core.sync.encodeSyncString
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.settings.ThemeSettingsStorage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * AsafNuvio: our theme (Asaf, 2026-12-06: "צריך לוודא שהיא הברירת מחדל"), without touching the official Nuvio.
 *
 * - Once per profile, the first time it opens after this update, the theme becomes AsafNuvio (a custom theme stays).
 * - The theme is synced with the Nuvio account, which the official Nuvio app reads too. Our theme is never uploaded:
 *   the account keeps the theme it held. And the account's own theme, coming back unchanged, does not undo ours; a
 *   theme changed on the account (chosen in another app) is taken as the viewer's choice.
 */
object AsafNuvioTheme {
    private const val THEME_KEY = "selected_theme"
    private val json = Json

    private fun accountKey() = "asafnuvio.theme.account.${ProfileRepository.activeProfileId}"
    private fun onceKey() = "asafnuvio.theme.once.${ProfileRepository.activeProfileId}"

    /** The active profile's one-time switch to our theme. */
    fun once() {
        if (runCatching { ServerStorage.read(onceKey()) }.getOrNull() != null) return
        if (ThemeSettingsStorage.loadSelectedTheme() != AppTheme.CUSTOM.name) ThemeSettingsRepository.setTheme(AppTheme.ASAFNUVIO)
        runCatching { ServerStorage.write(onceKey(), "1") }
    }

    /** What goes up to the account: our theme replaced by the theme the account held (or left out). */
    fun forAccount(payload: JsonObject): JsonObject {
        if (payload.decodeSyncString(THEME_KEY) != AppTheme.ASAFNUVIO.name) return payload
        val kept = runCatching { ServerStorage.read(accountKey()) }.getOrNull()
            ?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        return JsonObject(payload.filterKeys { it != THEME_KEY } + (kept?.let { mapOf(THEME_KEY to it) } ?: emptyMap()))
    }

    /** What comes down from the account: remembered as the account's theme; ours kept while the account's is unchanged. */
    fun fromAccount(payload: JsonObject): JsonObject {
        val incoming = payload[THEME_KEY]
        val previous = runCatching { ServerStorage.read(accountKey()) }.getOrNull()
        runCatching { ServerStorage.write(accountKey(), incoming?.toString()) }
        val ours = ThemeSettingsStorage.loadSelectedTheme() == AppTheme.ASAFNUVIO.name
        val unchanged = incoming == null || previous == null || incoming.toString() == previous
        if (!ours || !unchanged) return payload
        return JsonObject(payload + (THEME_KEY to encodeSyncString(AppTheme.ASAFNUVIO.name)))
    }
}
