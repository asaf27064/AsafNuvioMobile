package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_ai_done
import nuvio.composeapp.generated.resources.asafnuvio_ai_progress
import nuvio.composeapp.generated.resources.asafnuvio_ai_queued
import nuvio.composeapp.generated.resources.asafnuvio_sub_builtin
import nuvio.composeapp.generated.resources.asafnuvio_sub_chosen
import nuvio.composeapp.generated.resources.asafnuvio_sub_chosen_ai
import nuvio.composeapp.generated.resources.asafnuvio_sub_match
import nuvio.composeapp.generated.resources.asafnuvio_sub_none
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * AsafNuvio: subtitles made clearer, on phones and iPhones (the same as AsafNuvio TV; Asaf, 2026-12-06).
 * - The match percentage the site writes in a row ("[92%] [Ktuvit] release") becomes a coloured badge.
 * - A tapped AI row is the translation at once: the app tells the site about the tap first (/ai/pick/...), so no
 *   second pick; rows the player loads by itself never do this.
 * - While an AI translation runs, a small label shows how far it is, and the subtitle reloads as it grows.
 * - At the start of each episode, a short line says which subtitle was chosen.
 * Nothing here changes what the site sends; the official Nuvio app is untouched.
 */
internal object AsafNuvioSubs {
    private const val SITE = "https://asafnuvio.asaf27064.workers.dev"
    private val PERCENT = Regex("""\[(\d{1,3})%]""")
    private val AI_PATH = Regex("""/subs/[^/]+/ai/(new|pool)/""")

    fun matchPercent(text: String?): Int? = text?.let { PERCENT.find(it)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100) }

    fun withoutPercent(text: String?): String? = text?.replace(PERCENT, "")?.replace(Regex("""\s{2,}"""), " ")?.trim()?.ifBlank { null }

    fun isAiRow(url: String?): Boolean = url != null && url.startsWith(SITE) && AI_PATH.containsMatchIn(url)

    fun isNewAiRow(url: String?): Boolean = isAiRow(url) && url!!.contains("/ai/new/")

    private fun pickUrl(url: String) = url.substringBefore('?').replace("/ai/new/", "/ai/pick/new/").replace("/ai/pool/", "/ai/pick/pool/")
    private fun statusUrl(url: String) = url.substringBefore('?').replace("/ai/new/", "/ai/status/new/")

    /** The viewer tapped this AI row: tell the site before the row loads (at most 3 s; the row loads either way). */
    suspend fun tapped(url: String) {
        if (!isAiRow(url)) return
        withTimeoutOrNull(3_000) { runCatching { httpGetText(pickUrl(url)) } }
    }

    data class AiStatus(val status: String, val pct: Int)

    suspend fun status(url: String): AiStatus? = runCatching {
        val body = httpGetText(statusUrl(url))
        val status = Regex(""""status":"(\w+)"""").find(body)?.groupValues?.get(1) ?: return@runCatching null
        AiStatus(status, Regex(""""pct":(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
    }.getOrNull()
}

/** "התאמה 92%" in green (80+), yellow (50-79) or red (below 50). */
@Composable
internal fun AsafNuvioMatchBadge(percent: Int, modifier: Modifier = Modifier) {
    val color = when {
        percent >= 80 -> Color(0xFF2E9E5B)
        percent >= 50 -> Color(0xFFC7951C)
        else -> Color(0xFFC2413A)
    }
    Box(modifier.background(color, RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(
            text = stringResource(Res.string.asafnuvio_sub_match, "$percent%"),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * The two notices on the player: the AI translation's progress (while the chosen subtitle is a running AI translation,
 * reloading it as it grows), and, at the start of each episode, which subtitle was chosen.
 */
@Composable
internal fun PlayerScreenRuntime.AsafNuvioSubtitleNotices(modifier: Modifier = Modifier) {
    val runtime = this
    val selected = addonSubtitles.firstOrNull { it.selectionKey == selectedAddonSubtitleId }
    var aiText by remember { mutableStateOf<String?>(null) }

    // The AI translation's progress, every 15 s while it runs.
    LaunchedEffect(selected?.url) {
        aiText = null
        val sub = selected ?: return@LaunchedEffect
        if (!AsafNuvioSubs.isNewAiRow(sub.url)) return@LaunchedEffect
        var shownPct = -1
        var reloadedAt = 0
        var misses = 0 // one lost answer (a network hiccup) must not end the follow-up: the finished translation would never load
        repeat(240) { // an hour at most
            val s = AsafNuvioSubs.status(sub.url)
            if (s == null && ++misses <= 4) { delay(15_000); return@repeat }
            if (s != null) misses = 0
            when (s?.status) {
                "queued" -> aiText = getString(Res.string.asafnuvio_ai_queued)
                "running" -> {
                    aiText = getString(Res.string.asafnuvio_ai_progress, "${s.pct}%")
                    // The translated part grew: load it, so it shows without picking again.
                    if (shownPct >= 0 && s.pct - reloadedAt >= 15) {
                        reloadedAt = s.pct
                        runtime.playerController?.setSubtitleUri(sub.url)
                    }
                    shownPct = s.pct
                }
                "done" -> {
                    if (shownPct >= 0) {
                        runtime.playerController?.setSubtitleUri(sub.url)
                        aiText = getString(Res.string.asafnuvio_ai_done)
                        delay(5_000)
                    }
                    aiText = null
                    return@LaunchedEffect
                }
                else -> {
                    aiText = null
                    return@LaunchedEffect
                }
            }
            delay(15_000)
        }
        aiText = null
    }

    // Which subtitle was chosen, once per episode, a few seconds after it starts playing.
    var startText by remember { mutableStateOf<String?>(null) }
    var shownFor by remember { mutableStateOf<String?>(null) }
    val episodeKey = activeVideoId ?: args.title
    val playing = playbackSnapshot.isPlaying
    val current by rememberUpdatedState(this)
    LaunchedEffect(episodeKey, playing) {
        if (!playing || episodeKey.isBlank() || shownFor == episodeKey) return@LaunchedEffect
        delay(4_000) // the player's own choice settles first
        val now = current
        if ((now.activeVideoId ?: now.args.title) != episodeKey) return@LaunchedEffect
        shownFor = episodeKey
        val addon = now.addonSubtitles.firstOrNull { it.selectionKey == now.selectedAddonSubtitleId }
        startText = when {
            addon != null && AsafNuvioSubs.isAiRow(addon.url) -> getString(Res.string.asafnuvio_sub_chosen_ai)
            addon != null -> {
                val pct = AsafNuvioSubs.matchPercent(addon.label ?: addon.display)
                val parts = listOfNotNull(addon.addonName?.ifBlank { null }, pct?.let { getString(Res.string.asafnuvio_sub_match, "$it%") })
                getString(Res.string.asafnuvio_sub_chosen, parts.joinToString(" · ").ifBlank { addon.display })
            }
            now.selectedSubtitleIndex >= 0 -> getString(Res.string.asafnuvio_sub_chosen, getString(Res.string.asafnuvio_sub_builtin))
            now.addonSubtitles.isNotEmpty() || now.subtitleTracks.isNotEmpty() -> getString(Res.string.asafnuvio_sub_none)
            else -> null
        }
    }
    // Hidden by its own timer: the one above restarts when playback pauses, and a pause in those 5 seconds used to
    // cancel the hiding, so the line stayed on screen (a viewer, 2026-12-09).
    LaunchedEffect(startText) {
        if (startText != null) { delay(5_000); startText = null }
    }

    val text = aiText ?: startText
    AnimatedVisibility(visible = text != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Box(
            Modifier
                .widthIn(max = 420.dp)
                .background(Color(0xCC10131C), RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = text.orEmpty(),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
