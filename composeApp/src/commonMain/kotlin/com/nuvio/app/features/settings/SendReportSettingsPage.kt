package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.auth.currentDeviceClientMetadata
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.sync.SyncClientIdentity
import com.nuvio.app.features.addons.httpPostJson
import com.nuvio.app.features.simkl.SimklPkceCrypto
import com.nuvio.app.isIos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * AsafNuvio: a problem report sent straight to Asaf (2026-12-08, Asaf: "דוח שגיאות ואיטיות שיוכלו ממש לשלוח דוחות
 * כמו שיש בקודי"). The viewer writes what happened; the app adds its own log (the same lines as Settings > Advanced >
 * Debug logs), the version and the device, and posts it to the AsafNuvio site, which keeps it and tells Asaf. Stream
 * addresses and keys are cut there before anything is stored. Nothing is sent until the viewer presses send.
 */
private const val REPORT_URL = "https://asafnuvio.asaf27064.workers.dev/api/app/report"
private const val LOG_MAX_CHARS = 400_000

internal object AppProblemReport {
    suspend fun send(note: String): Result<String> = runCatching {
        val meta = runCatching { currentDeviceClientMetadata() }.getOrNull()
        val install = runCatching {
            SimklPkceCrypto.sha256(("asafnuvio-report:" + SyncClientIdentity.currentClientId()).encodeToByteArray())
                .take(12).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }.getOrDefault("")
        val log = InAppLogger.dump().takeLast(LOG_MAX_CHARS)
        val body = buildJsonObject {
            put("platform", if (isIos) "ios" else "android")
            put("version", AppVersionConfig.VERSION_NAME)
            put("device", listOfNotNull(meta?.deviceName, meta?.platform).joinToString(" · "))
            put("install", install)
            put("kind", "report")
            put("note", note.trim().take(1000))
            put("log", log)
        }.toString()
        val answer = httpPostJson(REPORT_URL, body)
        Regex("\"id\"\\s*:\\s*\"([A-Z0-9]+)\"").find(answer)?.groupValues?.get(1) ?: error(answer.take(120))
    }
}

internal fun LazyListScope.sendReportSettingsContent(isTablet: Boolean) {
    item(key = "send_report") { SendReportSection(isTablet) }
}

@Composable
private fun SendReportSection(isTablet: Boolean) {
    var note by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var sending by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsSection(title = "שליחת דוח", isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    "משהו לא עובד, איטי או נתקע? כתבו בקצרה מה קרה ומתי, ולחצו שליחה. הדוח מגיע ישר אליי, עם הרישום הטכני של האפליקציה, הגרסה וסוג המכשיר. קישורים ומפתחות מוסרים ממנו, ושום דבר לא נשלח בלי שתלחצו.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(1000) },
                    label = { Text("מה קרה?") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(top = 12.dp),
                )
                if (status.isNotEmpty()) {
                    Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
                }
            }
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = if (sending) "שולח…" else "שליחת הדוח",
                description = "כדאי לשלוח מיד אחרי שהבעיה קרתה, כשהרישום עוד טרי",
                enabled = !sending,
                isTablet = isTablet,
                onClick = {
                    sending = true
                    status = ""
                    scope.launch {
                        val result = try { AppProblemReport.send(note) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
                        sending = false
                        status = result.fold(
                            onSuccess = { id -> note = ""; "הדוח נשלח. תודה! מספר הדוח: $id" },
                            onFailure = { "השליחה לא הצליחה. בדקו את החיבור לאינטרנט ונסו שוב." },
                        )
                    }
                },
            )
        }
    }
}
