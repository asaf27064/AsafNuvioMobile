package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.telegram.TelegramStreams
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Telegram's results for a film leave out clips of under 40 minutes (Asaf, 2026-12-25). */
class TgFilmLengthTest {
    @Test
    fun clipIsNotTheFilm() {
        assertFalse(TelegramStreams.longEnough(12 * 60, 155))
        assertFalse(TelegramStreams.longEnough(39 * 60, null))
        assertTrue(TelegramStreams.longEnough(40 * 60, 155))
    }

    @Test
    fun unknownLengthPasses() = assertTrue(TelegramStreams.longEnough(0, 155))

    @Test
    fun shortFilmKeepsItsOwnLength() {
        assertTrue(TelegramStreams.longEnough(26 * 60, 26))
        assertFalse(TelegramStreams.longEnough(2 * 60, 26))
    }
}
