package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_tg_clear_all
import nuvio.composeapp.generated.resources.asafnuvio_tg_count
import nuvio.composeapp.generated.resources.asafnuvio_tg_search_groups
import nuvio.composeapp.generated.resources.asafnuvio_tg_select_all
import org.jetbrains.compose.resources.stringResource

/** AsafNuvio: the search and select all / clear all above the Telegram connection's groups and channels. */
@Composable
internal fun TelegramLibraryTools(
    query: String,
    onQuery: (String) -> Unit,
    selected: Int,
    total: Int,
    enabled: Boolean,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = NuvioTokens.Space.s10),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = enabled,
            label = { Text(stringResource(Res.string.asafnuvio_tg_search_groups)) },
            shape = tokens.shapes.button,
            colors = sheetFieldColors(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(Res.string.asafnuvio_tg_count, selected, total),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            Row {
                TextButton(onClick = onSelectAll, enabled = enabled) {
                    Text(stringResource(Res.string.asafnuvio_tg_select_all), color = tokens.colors.accent)
                }
                TextButton(onClick = onClearAll, enabled = enabled) {
                    Text(stringResource(Res.string.asafnuvio_tg_clear_all), color = tokens.colors.accent)
                }
            }
        }
    }
}
