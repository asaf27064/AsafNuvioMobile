package com.nuvio.app.features.player

import kotlin.math.roundToInt

/** mpv's `start` value for a resume position, or for a share of the length when only that is known. Empty for the beginning. */
internal fun mpvStartPosition(positionMs: Long?, fraction: Float?): String {
    if (positionMs != null && positionMs > 0L) {
        return "+${positionMs / 1000}.${(positionMs % 1000).toString().padStart(3, '0')}"
    }
    if (fraction == null || !(fraction > 0f && fraction < 1f)) return ""
    val hundredths = (fraction * 10_000f).roundToInt().coerceIn(1, 9_999)
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}%"
}
