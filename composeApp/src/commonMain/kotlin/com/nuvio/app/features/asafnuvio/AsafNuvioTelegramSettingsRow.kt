package com.nuvio.app.features.asafnuvio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.servers.ServerProviders
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.settings.MediaServerSelection
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.TelegramSignInSheet
import com.nuvio.app.features.telegram.TdClient
import com.nuvio.app.features.telegram.TelegramServerProvider
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_tg_add_description
import nuvio.composeapp.generated.resources.asafnuvio_tg_settings_connected
import nuvio.composeapp.generated.resources.asafnuvio_tg_sign_in_title
import org.jetbrains.compose.resources.stringResource

/**
 * AsafNuvio: Telegram on the main Settings page (Asaf, 2026-12-06: under Content & Discovery, Media servers, nobody
 * found it). Not connected: the row opens the Telegram sign-in at once. Connected: it opens the Telegram page (groups,
 * channels, rows on Home). Only where this build carries Telegram.
 */
@Composable
internal fun AsafNuvioTelegramSettingsRow(isTablet: Boolean, onOpenServer: () -> Unit) {
    if (!TdClient.available()) return
    val uiState by remember {
        ServerRepository.ensureLoaded()
        ServerRepository.uiState
    }.collectAsStateWithLifecycle()
    val connection = uiState.connections.firstOrNull { it.providerId == TelegramServerProvider.ID }
    var signIn by remember { mutableStateOf(false) }
    SettingsNavigationRow(
        title = stringResource(Res.string.asafnuvio_tg_sign_in_title),
        description = stringResource(if (connection != null) Res.string.asafnuvio_tg_settings_connected else Res.string.asafnuvio_tg_add_description),
        icon = Icons.AutoMirrored.Rounded.Send,
        isTablet = isTablet,
        onClick = {
            if (connection != null) {
                MediaServerSelection.connectionId = connection.id
                onOpenServer()
            } else {
                signIn = true
            }
        },
    )
    if (signIn) {
        val provider = remember { ServerProviders.forId(TelegramServerProvider.ID) as? TelegramServerProvider }
        if (provider == null) { signIn = false; return }
        TelegramSignInSheet(
            provider = provider,
            onConnected = { connected ->
                signIn = false
                MediaServerSelection.connectionId = connected.id
                onOpenServer()
            },
            onDismiss = { signIn = false },
        )
    }
}
