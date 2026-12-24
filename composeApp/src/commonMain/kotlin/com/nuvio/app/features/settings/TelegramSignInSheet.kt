package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.servers.ServerConnection
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.telegram.TdClient
import com.nuvio.app.features.telegram.TdException
import com.nuvio.app.features.telegram.TelegramServerProvider
import com.nuvio.app.features.telegram.TgAuth
import com.nuvio.app.features.telegram.TgLive
import com.nuvio.app.features.telegram.TgPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_tg_blocked
import nuvio.composeapp.generated.resources.asafnuvio_tg_code
import nuvio.composeapp.generated.resources.asafnuvio_tg_code_by_sms
import nuvio.composeapp.generated.resources.asafnuvio_tg_code_in_app
import nuvio.composeapp.generated.resources.asafnuvio_tg_confirm_in_app
import nuvio.composeapp.generated.resources.asafnuvio_tg_continue
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_banned
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_code
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_code_expired
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_other
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_password
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_phone
import nuvio.composeapp.generated.resources.asafnuvio_tg_err_wait
import nuvio.composeapp.generated.resources.asafnuvio_tg_retry
import nuvio.composeapp.generated.resources.asafnuvio_tg_slow
import nuvio.composeapp.generated.resources.asafnuvio_tg_first_name
import nuvio.composeapp.generated.resources.asafnuvio_tg_last_name
import nuvio.composeapp.generated.resources.asafnuvio_tg_new_account
import nuvio.composeapp.generated.resources.asafnuvio_tg_no_app
import nuvio.composeapp.generated.resources.asafnuvio_tg_open_app
import nuvio.composeapp.generated.resources.asafnuvio_tg_password
import nuvio.composeapp.generated.resources.asafnuvio_tg_password_hint
import nuvio.composeapp.generated.resources.asafnuvio_tg_phone
import nuvio.composeapp.generated.resources.asafnuvio_tg_phone_hint
import nuvio.composeapp.generated.resources.asafnuvio_tg_send_code
import nuvio.composeapp.generated.resources.asafnuvio_tg_sign_in_subtitle
import nuvio.composeapp.generated.resources.asafnuvio_tg_sign_in_title
import nuvio.composeapp.generated.resources.asafnuvio_tg_start_over
import nuvio.composeapp.generated.resources.asafnuvio_tg_starting
import nuvio.composeapp.generated.resources.asafnuvio_tg_unavailable
import nuvio.composeapp.generated.resources.asafnuvio_tg_first_subtitle
import nuvio.composeapp.generated.resources.asafnuvio_tg_first_title
import nuvio.composeapp.generated.resources.asafnuvio_tg_later
import nuvio.composeapp.generated.resources.asafnuvio_tg_use_phone
import org.jetbrains.compose.resources.stringResource

/**
 * AsafNuvio: signing in to Telegram on a phone. A phone cannot scan its own screen, so instead of the TV's QR it signs
 * in the way Telegram's own apps do on a phone: the phone number, the code Telegram sends (to the Telegram app, or by
 * SMS), the two-step password if there is one. (Telegram does not accept its QR sign-in link opened from another app.)
 * Signed in, the Telegram connection is saved (this device only) and its page opens, to choose groups and channels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramSignInSheet(
    provider: TelegramServerProvider,
    onConnected: (ServerConnection) -> Unit,
    onDismiss: () -> Unit,
    firstRun: Boolean = false, // AsafNuvio: the one-time offer after a profile is chosen (with "later")
) {
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val auth by TdClient.auth.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var wantApp by remember { mutableStateOf(false) }
    var appFailed by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var last by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (_: TimeoutCancellationException) {
                error = "" // no answer at all: said in words (before, the button only came back and nothing was written)
                TgLive.report("signin_slow", mapOf("connection" to TdClient.connection, "at" to TdClient.step()))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message.orEmpty()
                if (failure is TdException) TgLive.report("signin_error", mapOf("step" to TdClient.step(), "error" to "${failure.code} ${failure.message}"))
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(auth) {
        when (val a = auth) {
            TgAuth.Idle -> TdClient.start()
            is TgAuth.Qr -> if (wantApp && a.link.isNotBlank()) appFailed = !TgPlatform.openLink(a.link)
            else -> Unit
        }
    }
    // Waiting for Telegram for long (no internet, a filter or a VPN that blocks it): say so and offer another try.
    val waiting = auth == TgAuth.Starting || auth == TgAuth.Idle
    var attempt by remember { mutableStateOf(0) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(waiting, attempt) {
        slow = false
        if (!waiting) return@LaunchedEffect
        delay(15_000)
        slow = true
        TgLive.report("signin_slow", mapOf("connection" to TdClient.connection, "at" to "start"))
    }
    // Signed in: save the connection once. Keyed on "signed in" itself, not on the state: Ready("") turns into
    // Ready(name) a moment later, and keying on the state cancelled the save half-way and never retried it (the sheet
    // then said "connecting to Telegram" forever; Asaf, 2026-12-06).
    val signedIn = auth is TgAuth.Ready
    LaunchedEffect(signedIn) {
        if (!signedIn || saving) return@LaunchedEffect
        saving = true
        try {
            val connection = ServerRepository.connect(provider) { TelegramServerProvider.signInOfThisDevice() }
            dismissNuvioBottomSheet(sheetState) { onConnected(connection) }
        } catch (cancelled: CancellationException) {
            saving = false
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message
            saving = false
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = tokens.spacing.sheetPadding, end = tokens.spacing.sheetPadding, bottom = tokens.spacing.sheetPadding),
        ) {
            SheetHeader(
                title = stringResource(if (firstRun) Res.string.asafnuvio_tg_first_title else Res.string.asafnuvio_tg_sign_in_title),
                subtitle = stringResource(if (firstRun) Res.string.asafnuvio_tg_first_subtitle else Res.string.asafnuvio_tg_sign_in_subtitle),
            )
            Spacer(modifier = Modifier.height(NuvioTokens.Space.s20))
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12)) {
                when (val a = auth) {
                    TgAuth.Unavailable -> SignInStatusLine(stringResource(Res.string.asafnuvio_tg_unavailable), error = true)
                    TgAuth.NeedPhone -> {
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { phone = it; error = null },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(stringResource(Res.string.asafnuvio_tg_phone)) },
                            placeholder = { Text(stringResource(Res.string.asafnuvio_tg_phone_hint)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                            shape = tokens.shapes.button,
                            colors = sheetFieldColors(),
                        )
                        SignInPrimaryButton(
                            text = stringResource(Res.string.asafnuvio_tg_send_code),
                            enabled = !busy && phone.count { it.isDigit() } >= 7,
                            loading = busy,
                        ) { run { TdClient.submitPhone(normalizePhone(phone)) } }
                    }
                    is TgAuth.Qr -> {
                        SignInStatusLine(stringResource(if (appFailed) Res.string.asafnuvio_tg_no_app else Res.string.asafnuvio_tg_confirm_in_app), loading = !appFailed)
                        SignInPrimaryButton(stringResource(Res.string.asafnuvio_tg_open_app)) {
                            appFailed = !TgPlatform.openLink(a.link)
                        }
                        SignInTextButton(stringResource(Res.string.asafnuvio_tg_use_phone)) {
                            wantApp = false
                            TdClient.restartSignIn()
                        }
                    }
                    is TgAuth.Code -> {
                        val shown = a.phone.ifBlank { phone }
                        SignInStatusLine(stringResource(if (a.viaApp) Res.string.asafnuvio_tg_code_in_app else Res.string.asafnuvio_tg_code_by_sms, shown))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.filter(Char::isDigit).take(8); error = null },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(stringResource(Res.string.asafnuvio_tg_code)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                            shape = tokens.shapes.button,
                            colors = sheetFieldColors(),
                        )
                        SignInPrimaryButton(stringResource(Res.string.asafnuvio_tg_continue), enabled = !busy && code.length >= 4, loading = busy) {
                            run { TdClient.submitCode(code) }
                        }
                        SignInTextButton(stringResource(Res.string.asafnuvio_tg_start_over), enabled = !busy) { code = ""; TdClient.restartSignIn() }
                    }
                    is TgAuth.Password -> {
                        if (a.hint.isNotBlank()) SignInStatusLine(stringResource(Res.string.asafnuvio_tg_password_hint, a.hint))
                        SettingsSecretTextField(
                            value = password,
                            onValueChange = { password = it; error = null },
                            label = stringResource(Res.string.asafnuvio_tg_password),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            shape = tokens.shapes.button,
                            colors = sheetFieldColors(),
                            imeAction = ImeAction.Done,
                        )
                        SignInPrimaryButton(stringResource(Res.string.asafnuvio_tg_continue), enabled = !busy && password.isNotEmpty(), loading = busy) {
                            run {
                                TdClient.submitPassword(password)
                                password = ""
                            }
                        }
                        SignInTextButton(stringResource(Res.string.asafnuvio_tg_start_over), enabled = !busy) { password = ""; TdClient.restartSignIn() }
                    }
                    TgAuth.NeedName -> {
                        SignInStatusLine(stringResource(Res.string.asafnuvio_tg_new_account))
                        OutlinedTextField(
                            value = first, onValueChange = { first = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(Res.string.asafnuvio_tg_first_name)) }, shape = tokens.shapes.button, colors = sheetFieldColors(),
                        )
                        OutlinedTextField(
                            value = last, onValueChange = { last = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(Res.string.asafnuvio_tg_last_name)) }, shape = tokens.shapes.button, colors = sheetFieldColors(),
                        )
                        SignInPrimaryButton(stringResource(Res.string.asafnuvio_tg_continue), enabled = !busy && first.isNotBlank(), loading = busy) {
                            run { TdClient.submitName(first.trim(), last.trim()) }
                        }
                    }
                    TgAuth.Blocked -> {
                        SignInStatusLine(stringResource(Res.string.asafnuvio_tg_blocked), error = true)
                        SignInTextButton(stringResource(Res.string.asafnuvio_tg_start_over)) { TdClient.restartSignIn() }
                    }
                    is TgAuth.Error -> {
                        SignInStatusLine(tgErrorText(a.message), error = true)
                        SignInTextButton(stringResource(Res.string.asafnuvio_tg_retry)) { TdClient.retry() }
                    }
                    is TgAuth.Ready, TgAuth.Idle, TgAuth.Starting -> {
                        SignInStatusLine(stringResource(Res.string.asafnuvio_tg_starting), loading = true)
                        if (slow && waiting) {
                            SignInStatusLine(stringResource(Res.string.asafnuvio_tg_slow))
                            SignInTextButton(stringResource(Res.string.asafnuvio_tg_retry)) { attempt++; TdClient.retry() }
                        }
                    }
                }
            }
            SignInErrorText(error?.let { tgErrorText(it) })
            if (firstRun) {
                Spacer(modifier = Modifier.height(NuvioTokens.Space.s8))
                SignInTextButton(stringResource(Res.string.asafnuvio_tg_later), enabled = !busy) {
                    scope.launch { dismissNuvioBottomSheet(sheetState) { onDismiss() } }
                }
            }
        }
    }
}

/** Telegram's refusal in words; [message] is TDLib's (a code such as PHONE_CODE_INVALID), empty when none came. */
@Composable
private fun tgErrorText(message: String): String {
    val wait = Regex("""retry after (\d+)|FLOOD_WAIT_(\d+)""", RegexOption.IGNORE_CASE).find(message)
        ?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toLongOrNull() }
    return when {
        message.isBlank() -> stringResource(Res.string.asafnuvio_tg_slow)
        "PHONE_NUMBER_INVALID" in message -> stringResource(Res.string.asafnuvio_tg_err_phone)
        "PHONE_NUMBER_BANNED" in message -> stringResource(Res.string.asafnuvio_tg_err_banned)
        "PHONE_CODE_INVALID" in message || "PHONE_CODE_EMPTY" in message -> stringResource(Res.string.asafnuvio_tg_err_code)
        "PHONE_CODE_EXPIRED" in message -> stringResource(Res.string.asafnuvio_tg_err_code_expired)
        "PASSWORD_HASH_INVALID" in message -> stringResource(Res.string.asafnuvio_tg_err_password)
        wait != null -> stringResource(Res.string.asafnuvio_tg_err_wait, ((wait + 59) / 60).toInt())
        else -> stringResource(Res.string.asafnuvio_tg_err_other, message)
    }
}

/** A local Israeli number (050...) becomes +97250...; anything already international stays as typed. */
internal fun normalizePhone(raw: String): String {
    val digits = raw.filter { it.isDigit() || it == '+' }
    return when {
        digits.startsWith("+") -> digits
        digits.startsWith("00") -> "+" + digits.drop(2)
        digits.startsWith("0") && digits.length == 10 -> "+972" + digits.drop(1)
        else -> digits
    }
}
