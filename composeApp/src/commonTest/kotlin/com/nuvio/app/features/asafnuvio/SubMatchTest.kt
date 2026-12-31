package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.SmartDeviceProfile
import com.nuvio.app.features.streams.SmartReason
import com.nuvio.app.features.streams.SmartScreenInfo
import com.nuvio.app.features.streams.SmartStreamRanking
import com.nuvio.app.features.streams.SmartStreamSettings
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.StreamsUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubMatchTest {
    private fun parse(vararg rows: String): List<StreamItem> =
        StreamParser.parse("""{"streams":[${rows.joinToString(",")}]}""", addonName = "a", addonId = "a")

    private fun row(file: String, gb: Double, hints: String = "", text: String = "x") =
        """{"name":"⚡ $file","description":"$text","url":"https://host.example/$file",
            "behaviorHints":{"filename":"$file.mkv","videoSize":${(gb * 1_000_000_000).toLong()}$hints}}"""

    private fun subs(percent: Int, embedded: Boolean = false, found: Int = 9) =
        ""","hebSubs":{"percent":$percent,"source":null,"embedded":$embedded,"found":$found}"""

    private val phone = SmartDeviceProfile(
        SmartScreenInfo(2400, 1080, emptySet(), hevcHardware = true, av1Hardware = false, decodes4k = true, externalDisplay = false, isTablet = false),
        onWifi = true, memoryMb = 8000,
    )

    private fun best(vararg rows: String, titles: Set<String> = emptySet()) = StreamsUiState(
        groups = listOf(AddonStreamGroup(addonName = "a", addonId = "a", streams = parse(*rows))),
    ).let { SmartStreamRanking.compute(it, SmartStreamSettings(), phone, debridEnabled = false, runtimeSeconds = 7200, titles = titles).best!! }

    @Test
    fun `the match is read from the data or else from the text`() {
        assertEquals(SubMatch(63), SubMatch.of(parse(row("a", 5.0, subs(63))).single()))
        assertEquals(SubMatch(0, embedded = true), SubMatch.of(parse(row("a", 5.0, subs(0, embedded = true))).single()))
        assertEquals(SubMatch(0, found = false), SubMatch.of(parse(row("a", 5.0, subs(0, found = 0))).single()))
        assertEquals(SubMatch(92), SubMatch.of(parse(row("a", 5.0, text = "y\\n💬 כתוביות עברית: 92% [כתובית]")).single()))
        assertEquals(SubMatch(0, embedded = true), SubMatch.of(parse(row("a", 5.0, text = "💬 Hebrew subtitles: embedded")).single()))
        assertNull(SubMatch.of(parse(row("a", 5.0)).single()))
        assertNull(SubMatch.of(parse(row("a", 5.0, ""","hebSubs":"broken"""")).single()))
    }

    @Test
    fun `between files that are alike the one whose subtitles fit is the best`() {
        val plain = row("Film.2020.1080p.WEB-DL.H264-A", 6.0, subs(40))
        val fits = row("Film.2020.1080p.WEB-DL.H264-B", 6.0, subs(92))
        val pick = best(plain, fits)
        assertEquals("Film.2020.1080p.WEB-DL.H264-B.mkv", pick.stream.behaviorHints.filename)
        assertEquals(SmartReason.HebrewSubtitles(embedded = false, percent = 92), pick.reasons.filterIsInstance<SmartReason.HebrewSubtitles>().single())
        assertEquals("Film.2020.1080p.WEB-DL.H264-A.mkv", best(plain, row("Film.2020.480p.WEB-DL.H264-B", 6.0, subs(92))).stream.behaviorHints.filename)
    }

    @Test
    fun `a file nothing is known about comes after a fitting one and before one that has none`() {
        val unknown = row("Film.2020.1080p.WEB-DL.H264-A", 6.0)
        assertEquals("Film.2020.1080p.WEB-DL.H264-A.mkv", best(row("Film.2020.1080p.WEB-DL.H264-B", 6.0, subs(0, found = 0)), unknown).stream.behaviorHints.filename)
        assertEquals("Film.2020.1080p.WEB-DL.H264-B.mkv", best(unknown, row("Film.2020.1080p.WEB-DL.H264-B", 6.0, subs(72))).stream.behaviorHints.filename)
    }

    @Test
    fun `a file too heavy gets nothing for its subtitles`() {
        val heavy = row("Film.2020.1080p.WEB-DL.H264-B", 30.0, subs(95))
        assertEquals("Film.2020.1080p.WEB-DL.H264-A.mkv", best(row("Film.2020.1080p.WEB-DL.H264-A", 6.0, subs(40)), heavy).stream.behaviorHints.filename)
    }

    @Test
    fun `the best link is never a sister show's while the title's own file is there`() {
        val sister = row("The.Wonderfully.Weird.World.of.Gumball.S01E01.1080p.WEB-DL.H264-A", 6.0, subs(95))
        val show = row("The.Amazing.World.of.Gumball.S01E01.720p.WEB-DL.H264-B", 2.0, subs(10))
        assertEquals("The.Amazing.World.of.Gumball.S01E01.720p.WEB-DL.H264-B.mkv", best(sister, show, titles = setOf("The Amazing World of Gumball")).stream.behaviorHints.filename)
    }

    @Test
    fun `a bigger file that is not too heavy keeps what its subtitles are worth`() {
        val bigger = row("Film.2020.1080p.WEB-DL.H264-B", 12.0, subs(95))
        assertEquals("Film.2020.1080p.WEB-DL.H264-B.mkv", best(row("Film.2020.1080p.WEB-DL.H264-A", 9.0, subs(40)), bigger).stream.behaviorHints.filename)
    }
}
