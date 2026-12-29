package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.StreamBadge
import kotlin.test.Test
import kotlin.test.assertEquals

class SubMatchTextTest {
    @Test
    fun `what the badge says is not said twice`() {
        assertEquals("⚡ 1080p", SubMatchText.without("⚡ 1080p · 💬 92%"))
        assertEquals("⚡ 1080p", SubMatchText.without("⚡ 1080p · 💬 מוטמע"))
        assertEquals("a\nb", SubMatchText.without("a\n💬 כתוביות עברית: 92% [כתובית]\nb"))
        assertEquals("a", SubMatchText.without("a\n💬 כתוביות עברית: מוטמע · חיצונית 80%"))
        assertEquals("", SubMatchText.without("💬 Hebrew subtitles: embedded"))
        assertEquals("a 💬 b", SubMatchText.without("a 💬 b"))
    }

    @Test
    fun `only the build's subtitle pills step aside`() {
        val pill = StreamBadge(name = "s", imageURL = "https://site.example/badges/hebsub-90.png")
        val quality = StreamBadge(name = "q", imageURL = "https://site.example/badges/4k.png")
        assertEquals(listOf(quality), SubMatchText.without(listOf(pill, quality)))
    }
}
