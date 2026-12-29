package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class MpvStartPositionTest {
    @Test
    fun `a position is written in seconds`() {
        assertEquals("+1234.056", mpvStartPosition(1_234_056L, null))
        assertEquals("+0.005", mpvStartPosition(5L, 0.5f))
    }

    @Test
    fun `a share of the length is used only without a position`() {
        assertEquals("50.00%", mpvStartPosition(null, 0.5f))
        assertEquals("7.25%", mpvStartPosition(0L, 0.0725f))
    }

    @Test
    fun `the beginning is empty`() {
        assertEquals("", mpvStartPosition(null, null))
        assertEquals("", mpvStartPosition(0L, 0f))
        assertEquals("", mpvStartPosition(0L, 1f))
        assertEquals("", mpvStartPosition(-1L, null))
    }
}
