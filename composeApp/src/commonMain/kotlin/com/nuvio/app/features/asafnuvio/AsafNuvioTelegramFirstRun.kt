package com.nuvio.app.features.asafnuvio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.servers.ServerProviders
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.settings.TelegramSignInSheet
import com.nuvio.app.features.telegram.TdClient
import com.nuvio.app.features.telegram.TelegramServerProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_tg_first_done
import nuvio.composeapp.generated.resources.compose_settings_page_content_discovery
import nuvio.composeapp.generated.resources.compose_settings_page_media_servers
import org.jetbrains.compose.resources.getString

/**
 * AsafNuvio: Telegram offered once per profile (Asaf, 2026-12-06: "אחרי שבוחרים פרופיל זה ישר יקפיץ גם את החיבור
 * לטלגרם"). A few seconds after a profile opens, if this build has Telegram, the profile has no Telegram yet and it was
 * never offered to this profile on this device, the Telegram sign-in opens with a "Later" button. Shown once, whatever
 * the answer; Telegram stays in Settings for later.
 */
@Composable
internal fun AsafNuvioTelegramFirstRun(profileId: Int) {
    var show by remember(profileId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(profileId) {
        delay(2_500) // the profile's home settles first
        val key = "asafnuvio.tg.offered.$profileId"
        if (!TdClient.available() || TdClient.hasSession()) return@LaunchedEffect
        if (runCatching { ServerStorage.read(key) }.getOrNull() != null) return@LaunchedEffect
        ServerRepository.ensureLoaded()
        if (ServerRepository.uiState.value.connections.any { it.providerId == TelegramServerProvider.ID }) return@LaunchedEffect
        runCatching { ServerStorage.write(key, "1") }
        show = true
    }
    if (!show) return
    val provider = remember { ServerProviders.forId(TelegramServerProvider.ID) as? TelegramServerProvider } ?: return
    TelegramSignInSheet(
        provider = provider,
        firstRun = true,
        onConnected = {
            show = false
            scope.launch {
                val path = getString(Res.string.compose_settings_page_content_discovery) + ", " + getString(Res.string.compose_settings_page_media_servers)
                NuvioToastController.show(getString(Res.string.asafnuvio_tg_first_done, path), durationMillis = 6_000L)
            }
        },
        onDismiss = { show = false },
    )
}
