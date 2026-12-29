package com.nuvio.app.features.asafnuvio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.features.streams.StreamBadge
import com.nuvio.app.features.streams.StreamBadgeChipDefaults
import com.nuvio.app.features.streams.StreamBadgeChipSize
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.asafnuvio_subs_embedded
import nuvio.composeapp.generated.resources.asafnuvio_subs_none
import nuvio.composeapp.generated.resources.asafnuvio_subs_percent
import org.jetbrains.compose.resources.stringResource

/** What the badge says already is not said again in the card's text and pills. */
internal object SubMatchText {
    private val WHOLE_LINE = Regex("(?:^|\\n)💬 (?:כתוביות עברית|Hebrew subtitles): [^\\n]*")
    private val ON_NAME = Regex(" · 💬 (?:[0-9]{1,3}%|מוטמע|embedded)(?=\\n|$)")

    fun without(text: String): String = text.replace(WHOLE_LINE, "").replace(ON_NAME, "").trim('\n').trimEnd()

    /** The build's own subtitle pills say the same in tens: not beside the exact number. */
    fun without(badges: List<StreamBadge>): List<StreamBadge> = badges.filterNot { "/hebsub-" in it.imageURL }
}

/** On a source's card, before its quality badges and as high as they are. The colours of AsafNuvio TV. */
@Composable
internal fun SubMatchBadge(match: SubMatch, modifier: Modifier = Modifier) {
    val words = when {
        match.embedded -> stringResource(Res.string.asafnuvio_subs_embedded)
        !match.found || match.percent <= 0 -> stringResource(Res.string.asafnuvio_subs_none)
        else -> stringResource(Res.string.asafnuvio_subs_percent, "${match.percent}%")
    }
    val color = if (match.embedded) Color(0xFF6B47B8) else when (match.level) {
        SubMatch.Level.GOOD -> Color(0xFF26854C)
        SubMatch.Level.FAIR -> Color(0xFF94690B)
        SubMatch.Level.LOW -> Color(0xFF4A4F58)
    }
    Box(
        modifier = modifier
            .height(StreamBadgeChipSize.STREAM.containerHeight)
            .clip(StreamBadgeChipDefaults.shape)
            .background(color)
            .padding(horizontal = StreamBadgeChipDefaults.fileSizeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = words,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = StreamBadgeChipDefaults.fileSizeFontSize,
                lineHeight = StreamBadgeChipDefaults.fileSizeLineHeight,
                fontWeight = FontWeight.Bold,
                letterSpacing = StreamBadgeChipDefaults.fileSizeLetterSpacing,
            ),
            color = Color.White,
            maxLines = 1,
        )
    }
}
