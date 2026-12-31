package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartNoHdrTest {
    private val sdr = SmartStreamSettings(filters = SmartStreamFilters(hdr = setOf(SmartHdrFilter.SDR)))

    private fun regular(file: String): Boolean {
        val stream = StreamParser.parse("""{"streams":[{"name":"x","url":"https://host.example/f","behaviorHints":{"filename":"$file"}}]}""", addonName = "a", addonId = "a").single()
        return SmartStreamRanking.matches(SmartStreamQuality.read(stream), sdr.filters)
    }

    @Test
    fun anUnmarked4kDiscFileIsNotSdr() {
        assertTrue(regular("Dune.Part.Two.2024.2160p.AMZN.WEB-DL.DDP5.1.H.265-FLUX.mkv"))
        assertTrue(regular("Dune.Part.Two.2024.1080p.BluRay.REMUX.AVC.mkv"))
        assertTrue(regular("Film.2010.2160p.SDR.BluRay.x265.mkv"))
        assertFalse(regular("Film.2010.2160p.BluRay.REMUX.HEVC.mkv"))
        assertFalse(regular("Film.2010.2160p.WEB-DL.H.265-HQMUX.mkv"))
        assertFalse(regular("Film.2010.2160p.WEB-DL.HDR10.H.265.mkv"))
    }

    @Test
    fun onlySdrAloneAsksForTheNoHdrList() {
        assertTrue(sdr.noHdrList)
        assertFalse(SmartStreamSettings().noHdrList)
        assertFalse(sdr.copy(smartSorting = false).noHdrList)
        assertFalse(SmartStreamSettings(filters = SmartStreamFilters(hdr = setOf(SmartHdrFilter.SDR, SmartHdrFilter.HDR10))).noHdrList)
    }

    private val site = "https://asafnuvio.asaf27064.workers.dev/streams/u1~a/p"
    private fun addon(name: String, url: String) = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(id = name, name = name, description = "", version = "1", resources = emptyList(), types = emptyList(), transportUrl = url),
    )

    @Test
    fun theMainRowKeepsItsNameAndIdWhileItsNoHdrListIsAsked() {
        val rows = listOf(addon("Main", "$site/manifest.json"), addon("Main no HDR", "$site/sdr/manifest.json"), addon("Other", "https://x.example/manifest.json"))
        assertEquals(listOf("Main", "Other"), rows.siteRowsAsked(SmartStreamSettings()).map { it.displayTitle })
        assertEquals(rows[0], rows.siteRowsAsked(SmartStreamSettings())[0])
        val asked = rows.siteRowsAsked(sdr)
        assertEquals(listOf("Main", "Other"), asked.map { it.displayTitle })
        assertEquals("$site/sdr/manifest.json", asked[0].manifest?.transportUrl)
        assertEquals(rows[0].streamAddonInstanceId("Main"), asked[0].streamAddonInstanceId("Main"))
        assertEquals(rows, rows.siteRowsAsked(SmartStreamSettings(smartSorting = false)))
    }
}
