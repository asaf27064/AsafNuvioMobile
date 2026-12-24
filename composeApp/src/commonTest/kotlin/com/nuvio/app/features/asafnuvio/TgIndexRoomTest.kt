package com.nuvio.app.features.telegram

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Telegram index stops before it fills a small device (as on the TV, 2026-12-24). */
class TgIndexRoomTest {
    private val mb = 1024L * 1024

    @Test
    fun stopsByWhatItAddedAndByWhatIsLeft() {
        assertTrue(TgIndex.hasRoom(60 * mb, 1917 * mb, 600 * mb, 144 * mb))
        assertFalse(TgIndex.hasRoom(120 * mb, 1917 * mb, 600 * mb, 144 * mb))
        assertFalse(TgIndex.hasRoom(0, 1917 * mb, 250 * mb, 144 * mb))
        assertFalse(TgIndex.hasRoom(256 * mb, 8000 * mb, 3000 * mb, 200 * mb))
    }
}
